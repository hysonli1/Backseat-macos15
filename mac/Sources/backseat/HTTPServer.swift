import Foundation
import Network

struct HTTPRequest {
    let method: String
    let path: String
    let query: [String: String]
    let headers: [String: String]
    let body: Data
    let isLoopback: Bool
    let peer: String
    let keepAlive: Bool

    func json() -> [String: Any] {
        (try? JSONSerialization.jsonObject(with: body)) as? [String: Any] ?? [:]
    }
}

/// 一次请求的应答句柄。可以立即回复，也可以挂起（长轮询 / 等待审批）稍后回复。
final class HTTPResponder: @unchecked Sendable {
    private let connection: NWConnection
    private let allowKeepAlive: Bool
    private let onReuse: (() -> Void)?
    private var done = false
    private let lock = NSLock()
    /// 对端提前断开时回调（比如 hook 被 Claude Code 杀掉）
    var onClose: (() -> Void)?

    init(connection: NWConnection, allowKeepAlive: Bool = false, onReuse: (() -> Void)? = nil) {
        self.connection = connection
        self.allowKeepAlive = allowKeepAlive
        self.onReuse = onReuse
    }

    var isDone: Bool { lock.lock(); defer { lock.unlock() }; return done }

    func send(_ status: Int = 200, json: Any) {
        let data = (try? JSONSerialization.data(withJSONObject: json, options: [])) ?? Data("{}".utf8)
        send(status, body: data, contentType: "application/json")
    }

    func send(_ status: Int, body: Data, contentType: String = "text/plain") {
        lock.lock()
        if done { lock.unlock(); return }
        done = true
        lock.unlock()
        let reason = [200: "OK", 204: "No Content", 400: "Bad Request", 401: "Unauthorized",
                      403: "Forbidden", 404: "Not Found", 422: "Unprocessable Entity",
                      500: "Internal Server Error"][status] ?? "OK"
        let keepAlive = allowKeepAlive && status < 400
        var head = "HTTP/1.1 \(status) \(reason)\r\n"
        head += "Content-Type: \(contentType); charset=utf-8\r\n"
        head += "Content-Length: \(body.count)\r\n"
        if keepAlive {
            head += "Connection: keep-alive\r\nKeep-Alive: timeout=40\r\n\r\n"
        } else {
            head += "Connection: close\r\n\r\n"
        }
        var out = Data(head.utf8)
        out.append(body)
        let reuse = keepAlive ? onReuse : nil
        connection.send(content: out, completion: .contentProcessed { [connection] error in
            if error == nil, let reuse {
                reuse()
            } else {
                connection.cancel()
            }
        })
    }

    fileprivate func markClosed() {
        lock.lock()
        let wasDone = done
        done = true
        lock.unlock()
        if !wasDone { onClose?() }
    }
}

final class HTTPServer: @unchecked Sendable {
    private let listener: NWListener
    private let queue = DispatchQueue(label: "backseat.http")
    private let handler: (HTTPRequest, HTTPResponder) -> Void

    init(port: UInt16, handler: @escaping (HTTPRequest, HTTPResponder) -> Void) throws {
        let tcp = NWProtocolTCP.Options()
        tcp.noDelay = true
        let params = NWParameters(tls: nil, tcp: tcp)
        params.allowLocalEndpointReuse = true
        listener = try NWListener(using: params, on: NWEndpoint.Port(rawValue: port)!)
        self.handler = handler
    }

    /// onFailure：端口被占用等监听失败时调用（只调一次）
    func start(onFailure: @escaping @Sendable () -> Void) {
        listener.newConnectionHandler = { [weak self] conn in self?.accept(conn) }
        listener.stateUpdateHandler = { state in
            if case .failed(let err) = state {
                FileHandle.standardError.write(Data("监听失败: \(err)\n".utf8))
                onFailure()
            }
        }
        listener.start(queue: queue)
    }

    private func accept(_ conn: NWConnection) {
        conn.start(queue: queue)
        read(conn, buffer: Data())
    }

    private enum ParseResult {
        case incomplete
        case invalid
        case ok(HTTPRequest, Int)
    }

    private func read(_ conn: NWConnection, buffer: Data) {
        switch Self.parse(buffer, conn: conn) {
        case .ok(let req, let consumed):
            let remainder = consumed < buffer.count ? Data(buffer[consumed...]) : Data()
            dispatch(req, conn: conn, remainder: remainder)
            return
        case .invalid:
            conn.cancel()
            return
        case .incomplete:
            break
        }

        let timeoutItem = DispatchWorkItem { [weak conn] in
            conn?.cancel()
        }
        queue.asyncAfter(deadline: .now() + 40, execute: timeoutItem)

        conn.receive(minimumIncompleteLength: 1, maximumLength: 1 << 20) { [weak self] data, _, isComplete, error in
            timeoutItem.cancel()
            guard let self else { return }
            var buf = buffer
            if let data { buf.append(data) }
            switch Self.parse(buf, conn: conn) {
            case .ok(let req, let consumed):
                let remainder = consumed < buf.count ? Data(buf[consumed...]) : Data()
                self.dispatch(req, conn: conn, remainder: remainder)
                return
            case .invalid:
                conn.cancel()
                return
            case .incomplete:
                break
            }
            if isComplete || error != nil || buf.count > 4 << 20 { conn.cancel(); return }
            self.read(conn, buffer: buf)
        }
    }

    private func dispatch(_ req: HTTPRequest, conn: NWConnection, remainder: Data) {
        if Self.supportsKeepAlive(req) {
            let responder = HTTPResponder(connection: conn, allowKeepAlive: true) { [weak self, weak conn] in
                guard let self, let conn else { return }
                self.queue.async { self.read(conn, buffer: remainder) }
            }
            handler(req, responder)
        } else {
            let responder = HTTPResponder(connection: conn, allowKeepAlive: false)
            watchForClose(conn, responder: responder)
            handler(req, responder)
        }
    }

    private static func supportsKeepAlive(_ req: HTTPRequest) -> Bool {
        guard req.keepAlive else { return false }
        if req.path.hasPrefix("/hook/") { return false }
        if req.path == "/api/state", (Double(req.query["wait"] ?? "0") ?? 0) > 0 { return false }
        return true
    }

    /// 请求读完后继续读：读到 EOF/错误 说明客户端走了。
    private func watchForClose(_ conn: NWConnection, responder: HTTPResponder) {
        conn.receive(minimumIncompleteLength: 1, maximumLength: 1024) { [weak self] data, _, isComplete, error in
            if isComplete || error != nil || data == nil {
                responder.markClosed()
            } else {
                self?.watchForClose(conn, responder: responder)
            }
        }
    }

    private static func parse(_ buf: Data, conn: NWConnection) -> ParseResult {
        guard let sep = buf.range(of: Data("\r\n\r\n".utf8)) else { return .incomplete }
        guard let head = String(data: buf[..<sep.lowerBound], encoding: .utf8) else { return .invalid }
        var lines = head.components(separatedBy: "\r\n")
        guard !lines.isEmpty else { return .invalid }
        let first = lines.removeFirst().split(separator: " ")
        guard first.count >= 2 else { return .invalid }
        var headers: [String: String] = [:]
        for line in lines {
            guard let idx = line.firstIndex(of: ":") else { continue }
            headers[line[..<idx].lowercased()] = line[line.index(after: idx)...].trimmingCharacters(in: .whitespaces)
        }
        let length: Int
        if let rawLength = headers["content-length"] {
            guard let parsedLength = Int(rawLength), parsedLength >= 0 else { return .invalid }
            length = parsedLength
        } else {
            length = 0
        }
        let bodyStart = sep.upperBound
        let consumed = bodyStart + length
        guard buf.count >= consumed else { return .incomplete }
        let body = buf[bodyStart..<consumed]

        let version = first.count >= 3 ? String(first[2]) : "HTTP/1.0"
        let connTokens = (headers["connection"] ?? "")
            .split(separator: ",")
            .map { $0.trimmingCharacters(in: .whitespaces).lowercased() }
        let keepAlive: Bool
        if version == "HTTP/1.1" {
            keepAlive = !connTokens.contains("close")
        } else {
            keepAlive = connTokens.contains("keep-alive")
        }

        let target = String(first[1])
        let comps = URLComponents(string: target)
        var query: [String: String] = [:]
        comps?.queryItems?.forEach { query[$0.name] = $0.value ?? "" }

        var loopback = false
        var peer = "?"
        if case .hostPort(let host, _) = conn.endpoint {
            peer = "\(host)"
            loopback = peer == "127.0.0.1" || peer == "::1" || peer.hasPrefix("::ffff:127.")
        }
        let req = HTTPRequest(method: String(first[0]), path: comps?.path ?? target, query: query,
                              headers: headers, body: Data(body), isLoopback: loopback, peer: peer,
                              keepAlive: keepAlive)
        return .ok(req, consumed)
    }
}
