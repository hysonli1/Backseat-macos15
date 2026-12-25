import AppKit
import ApplicationServices
import Foundation

/// 仅在有 WebSocket 订阅者（watch_input）时运行的输入框实时监听。
/// - 优先通过 AXObserver 监听原生 App 的 kAXValueChanged / kAXSelectedTextChanged / kAXFocusedUIElementChanged（毫秒级）；
/// - 辅以 100ms 轻量差分轮询兜底 Electron / 网页 / 输入法候选等不发 AX 通知的编辑场景；
/// - 无人订阅时完全停止定时器与观察者，零 CPU 消耗。
final class InputWatcher: @unchecked Sendable {
    struct Snapshot: Equatable {
        let ok: Bool
        let text: String
        let cursor: Int
    }

    private var onChange: ((Snapshot) -> Void)?
    private var running = false
    private var lastSnapshot: Snapshot?
    private var timer: Timer?
    private var workspaceObserver: NSObjectProtocol?
    private var axObserver: AXObserver?
    private var observedPID: pid_t = 0
    private var observedElement: AXUIElement?
    private var pollScheduled = false
    private var lastActivityAt = Date.distantPast
    private var writeSuppressedCount = 0

    func start(onChange: @escaping (Snapshot) -> Void) {
        DispatchQueue.main.async {
            self.onChange = onChange
            guard !self.running else {
                self.pollNow(forceEmit: true)
                return
            }
            self.running = true
            self.lastSnapshot = nil
            self.lastActivityAt = Date()
            self.workspaceObserver = NSWorkspace.shared.notificationCenter.addObserver(
                forName: NSWorkspace.didActivateApplicationNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                guard let self, self.running else { return }
                self.lastActivityAt = Date()
                _ = self.reattachIfNeeded()
                self.scheduleCoalescedPoll()
            }
            self.pollNow(forceEmit: true)
            self.scheduleNextPoll()
        }
    }

    func stop() {
        DispatchQueue.main.async {
            self.running = false
            self.onChange = nil
            self.lastSnapshot = nil
            self.pollScheduled = false
            self.timer?.invalidate()
            self.timer = nil
            if let ws = self.workspaceObserver {
                NSWorkspace.shared.notificationCenter.removeObserver(ws)
                self.workspaceObserver = nil
            }
            self.detachAXObserver()
        }
    }

    func nudge(after delay: TimeInterval = 0.04) {
        DispatchQueue.main.asyncAfter(deadline: .now() + max(0, delay)) { [weak self] in
            guard let self, self.running else { return }
            self.lastActivityAt = Date()
            self.pollNow(forceEmit: false)
            self.scheduleNextPoll()
        }
    }

    /// 写入输入框（cmd+a -> cmd+v）期间临时抑制轮询广播，防止向客户端推送中间态。
    func setWriteSuppressed(_ suppressed: Bool) {
        let apply = {
            if suppressed {
                self.writeSuppressedCount += 1
            } else {
                self.writeSuppressedCount = max(0, self.writeSuppressedCount - 1)
                if self.writeSuppressedCount == 0, self.running {
                    self.lastActivityAt = Date()
                    self.scheduleCoalescedPoll()
                }
            }
        }
        if Thread.isMainThread {
            apply()
        } else {
            DispatchQueue.main.async(execute: apply)
        }
    }

    fileprivate func scheduleCoalescedPoll() {
        DispatchQueue.main.async {
            guard self.running, !self.pollScheduled else { return }
            self.lastActivityAt = Date()
            self.pollScheduled = true
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.015) { [weak self] in
                guard let self else { return }
                self.pollScheduled = false
                guard self.running else { return }
                self.pollNow(forceEmit: false)
                self.scheduleNextPoll()
            }
        }
    }

    private func scheduleNextPoll() {
        timer?.invalidate()
        timer = nil
        guard running else { return }
        let interval: TimeInterval = Date().timeIntervalSince(lastActivityAt) < 3.0 ? 0.10 : 0.40
        let t = Timer(timeInterval: interval, repeats: false) { [weak self] _ in
            guard let self, self.running else { return }
            self.pollNow(forceEmit: false)
            self.scheduleNextPoll()
        }
        t.tolerance = interval * 0.2
        RunLoop.main.add(t, forMode: .common)
        timer = t
    }

    @discardableResult
    private func reattachIfNeeded() -> AXUIElement? {
        guard Keyboard.isTrusted(prompt: false) else {
            detachAXObserver()
            return nil
        }
        guard let info = Focus.frontmostAXElement() else {
            detachAXObserver()
            return nil
        }
        if info.pid != observedPID {
            attachAXObserver(pid: info.pid, app: info.app, focused: info.element)
            return info.element
        }
        // 同一 App 内切换了焦点输入框：补挂新元素的通知
        if let el = info.element, observedElement == nil || !CFEqual(observedElement!, el) {
            registerElementNotifications(el)
        }
        return info.element
    }

    private func attachAXObserver(pid: pid_t, app: AXUIElement, focused: AXUIElement?) {
        detachAXObserver()
        var obs: AXObserver?
        guard AXObserverCreate(pid, inputWatcherAXCallback, &obs) == .success, let obs else {
            return
        }
        let refcon = Unmanaged.passUnretained(self).toOpaque()
        _ = AXObserverAddNotification(obs, app, kAXFocusedUIElementChangedNotification as CFString, refcon)
        _ = AXObserverAddNotification(obs, app, kAXValueChangedNotification as CFString, refcon)
        _ = AXObserverAddNotification(obs, app, kAXSelectedTextChangedNotification as CFString, refcon)
        CFRunLoopAddSource(CFRunLoopGetMain(), AXObserverGetRunLoopSource(obs), .commonModes)
        axObserver = obs
        observedPID = pid
        if let focused {
            registerElementNotifications(focused)
        }
    }

    private func registerElementNotifications(_ el: AXUIElement) {
        guard let obs = axObserver else { return }
        let refcon = Unmanaged.passUnretained(self).toOpaque()
        if let prev = observedElement {
            _ = AXObserverRemoveNotification(obs, prev, kAXValueChangedNotification as CFString)
            _ = AXObserverRemoveNotification(obs, prev, kAXSelectedTextChangedNotification as CFString)
        }
        _ = AXObserverAddNotification(obs, el, kAXValueChangedNotification as CFString, refcon)
        _ = AXObserverAddNotification(obs, el, kAXSelectedTextChangedNotification as CFString, refcon)
        observedElement = el
    }

    private func detachAXObserver() {
        if let obs = axObserver {
            CFRunLoopRemoveSource(CFRunLoopGetMain(), AXObserverGetRunLoopSource(obs), .commonModes)
            axObserver = nil
        }
        observedPID = 0
        observedElement = nil
    }

    private func pollNow(forceEmit: Bool) {
        guard running, writeSuppressedCount == 0 else { return }
        let focused = reattachIfNeeded()
        let raw = Focus.inputSnapshot(element: focused)
        let snap = Snapshot(ok: raw.ok, text: raw.text, cursor: raw.cursor)
        if forceEmit || snap != lastSnapshot {
            lastSnapshot = snap
            lastActivityAt = Date()
            onChange?(snap)
        }
    }
}

private func inputWatcherAXCallback(
    _ observer: AXObserver,
    _ element: AXUIElement,
    _ notification: CFString,
    _ refcon: UnsafeMutableRawPointer?
) {
    guard let refcon else { return }
    let watcher = Unmanaged<InputWatcher>.fromOpaque(refcon).takeUnretainedValue()
    watcher.scheduleCoalescedPoll()
}
