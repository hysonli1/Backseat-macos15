import AppKit
import ApplicationServices

/// 记住最后一次在用的输入框；光标丢了（点到别处、切到别的 App）时，输入前把焦点拉回去。
/// 需要「辅助功能」权限。Electron 应用（如 Claude 桌面版）要先打开 AXManualAccessibility 才会暴露输入框。
enum Focus {
    private static var remembered: (pid: pid_t, element: AXUIElement)?
    private static var enabledPIDs = Set<pid_t>()

    /// 只认真正的文本输入控件。网页区域（AXWebArea）、分组（AXGroup）的值也可能「可写」，不能算输入框
    private static let editableRoles: Set<String> = ["AXTextArea", "AXTextField", "AXComboBox", "AXSearchField"]

    /// 输入前调用：光标在输入框就记住它；不在就把光标放回输入框。返回日志说明。
    /// 找输入框的顺序：上次记住的（仍然有效）→ 在目标窗口里搜索最靠下的文本框（聊天输入框都在底部）。
    /// 最近一次确认「光标在输入框」的时间。连续按键（比如按住退格）时不必每次都查一遍，查一次要几十毫秒
    private static var lastOK: (pid: pid_t, at: Date)?

    // MARK: - 目标应用：空 = 跟随 Mac 的前台应用；设了就总是输入到这个应用（不在前台会先切过去）

    private static let targetFile = FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent(".backseat/target")
    static var targetBundleID: String = (try? String(contentsOf: targetFile, encoding: .utf8))?
        .trimmingCharacters(in: .whitespacesAndNewlines) ?? "" {
        didSet {
            try? targetBundleID.write(to: targetFile, atomically: true, encoding: .utf8)
            lastOK = nil
            remembered = nil
        }
    }

    private static var targetApp: NSRunningApplication? {
        targetBundleID.isEmpty ? nil : NSRunningApplication.runningApplications(withBundleIdentifier: targetBundleID).first
    }

    /// 正在运行的普通应用（名字 + bundle id），按名字排序
    static func runningApps() -> [[String: String]] {
        var list: [[String: String]] = []
        for app in NSWorkspace.shared.runningApplications where app.activationPolicy == .regular {
            guard let bundle = app.bundleIdentifier else { continue }
            list.append(["name": app.localizedName ?? bundle, "bundle": bundle])
        }
        return list.sorted { ($0["name"] ?? "") < ($1["name"] ?? "") }
    }

    /// 设了目标应用且它不在前台：切过去
    static func activateTarget() {
        guard let t = targetApp, !t.isActive else { return }
        t.activate()
        Thread.sleep(forTimeInterval: 0.25)
        lastOK = nil
    }

    @discardableResult
    static func ensureInput(fresh: Bool = false) -> String {
        activateTarget()
        if !fresh, let ok = lastOK, Date().timeIntervalSince(ok.at) < 1.5,
           NSWorkspace.shared.frontmostApplication?.processIdentifier == ok.pid {
            return "光标在输入框"
        }
        let cur = current()
        let curRole = cur.map { role($0.1) } ?? "无"
        if let (pid, el) = cur, editableRoles.contains(curRole) {
            remembered = (pid, el)
            lastOK = (pid, Date())
            return "光标在输入框"
        }

        // 目标 App：上次用过的输入框所在 App；没有就用当前前台 App
        let pid = targetApp?.processIdentifier ?? remembered?.pid
            ?? NSWorkspace.shared.frontmostApplication?.processIdentifier ?? 0
        guard let app = NSRunningApplication(processIdentifier: pid) else { return "找不到目标 App" }
        if !app.isActive {
            app.activate()
            Thread.sleep(forTimeInterval: 0.2)
        }

        var tried: [AXUIElement] = []
        if let r = remembered, r.pid == pid { tried.append(r.element) }
        if let found = searchInput(pid: pid) { tried.append(found) }
        for el in tried {
            AXUIElementSetAttributeValue(el, kAXFocusedAttribute as CFString, kCFBooleanTrue)
            Thread.sleep(forTimeInterval: 0.08)
            if let (_, now) = current(), editableRoles.contains(role(now)) {
                remembered = (pid, now)
                lastOK = (pid, Date())
                return "已把光标拉回输入框（原来在 \(curRole)）"
            }
        }
        remembered = nil
        return "拉回失败（原来在 \(curRole)，找到 \(tried.count) 个候选）"
    }

    /// 在 App 的当前窗口里找最靠下的文本输入框（广度优先，限制节点数，避免网页太大卡住）
    private static func searchInput(pid: pid_t) -> AXUIElement? {
        let axApp = axApplication(pid)
        var w: CFTypeRef?
        guard AXUIElementCopyAttributeValue(axApp, kAXFocusedWindowAttribute as CFString, &w) == .success,
              let w, CFGetTypeID(w) == AXUIElementGetTypeID() else { return nil }
        var queue: [AXUIElement] = [w as! AXUIElement]
        var best: (el: AXUIElement, y: CGFloat)?
        var visited = 0
        while !queue.isEmpty, visited < 4000 {
            let el = queue.removeFirst()
            visited += 1
            if editableRoles.contains(role(el)) {
                let y = position(el)?.y ?? 0
                if best == nil || y > best!.y { best = (el, y) }
                continue
            }
            var kids: CFTypeRef?
            if AXUIElementCopyAttributeValue(el, kAXChildrenAttribute as CFString, &kids) == .success,
               let arr = kids as? [AXUIElement] {
                queue.append(contentsOf: arr)
            }
        }
        return best?.el
    }

    private static func position(_ el: AXUIElement) -> CGPoint? {
        var v: CFTypeRef?
        var p = CGPoint.zero
        guard AXUIElementCopyAttributeValue(el, kAXPositionAttribute as CFString, &v) == .success, let v,
              AXValueGetValue(v as! AXValue, .cgPoint, &p) else { return nil }
        return p
    }

    /// 当前聚焦输入框里的全部文字；焦点不在输入框或读不到时返回 nil
    static func focusedText() -> String? {
        guard let (_, el) = current(), editableRoles.contains(role(el)) else { return nil }
        var v: CFTypeRef?
        guard AXUIElementCopyAttributeValue(el, kAXValueAttribute as CFString, &v) == .success else { return nil }
        return v as? String
    }

    /// 统一输入框文本换行与零宽字符，纯空白（如空 contenteditable 返回的 "\n"）归一化为空串。
    static func normalizeInputText(_ s: String) -> String {
        let unified = s
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .replacingOccurrences(of: "\u{200B}", with: "")
        return unified.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "" : unified
    }

    /// 仅在原生 AppKit 可编辑控件（不支持 AXTextMarkerRangeForUIElement，排除 Chromium/Electron）
    /// 且 kAXValueAttribute 可写时直接写入文本，避免破坏 React/contenteditable 状态。
    @discardableResult
    static func setNativeValueFallback(_ text: String) -> Bool {
        guard let (_, el) = current(), editableRoles.contains(role(el)) else { return false }
        guard elementMarkerRange(el) == nil else { return false }
        var settable: DarwinBoolean = false
        guard AXUIElementIsAttributeSettable(el, kAXValueAttribute as CFString, &settable) == .success,
              settable.boolValue else {
            return false
        }
        return AXUIElementSetAttributeValue(el, kAXValueAttribute as CFString, text as CFString) == .success
    }

    private static func isIgnorableUTF16(_ u: UInt16) -> Bool {
        u == 0x200B || u == 0x000D
    }

    private static func isOnlyIgnorableUTF16(_ units: [UInt16], from: Int, to: Int) -> Bool {
        guard from >= 0, to >= from, to <= units.count else { return false }
        for idx in from..<to where !isIgnorableUTF16(units[idx]) {
            return false
        }
        return true
    }

    private static func forwardAlignUTF16(text: [UInt16], prefix: [UInt16]) -> Int? {
        var ti = 0
        var pi = 0
        while pi < prefix.count {
            if ti < text.count && text[ti] == prefix[pi] {
                ti += 1
                pi += 1
            } else if ti < text.count && isIgnorableUTF16(text[ti]) {
                ti += 1
            } else if isIgnorableUTF16(prefix[pi]) {
                pi += 1
            } else {
                return nil
            }
        }
        return ti
    }

    private static func backwardAlignUTF16(text: [UInt16], suffix: [UInt16]) -> Int? {
        var ti = text.count
        var si = suffix.count
        while si > 0 {
            if ti > 0 && text[ti - 1] == suffix[si - 1] {
                ti -= 1
                si -= 1
            } else if ti > 0 && isIgnorableUTF16(text[ti - 1]) {
                ti -= 1
            } else if isIgnorableUTF16(suffix[si - 1]) {
                si -= 1
            } else {
                return nil
            }
        }
        return ti
    }

    /// 将元素作用域内的 prefix/suffix 文本与 AXValue 对齐成 UTF-16 光标偏移（纯函数，便于单测）。
    /// Chromium 多行 contenteditable 在空行 `<p><br></p>` / `\u200b` 处常出现 `rawLoc == 0` 或漂移，
    /// 此处优先信任双向对齐结果；遇到无法消歧的连续空行则返回 nil，避免误跳到第一行开头。
    static func alignCursorOffset(
        text: String,
        prefix: String?,
        suffix: String?,
        lineRange: CFRange?,
        rawLoc: Int?,
        atElStart: Bool?,
        atElEnd: Bool?
    ) -> Int? {
        let textUnits = Array(text.utf16)
        let utf16Len = textUnits.count
        if utf16Len == 0 { return 0 }
        if atElStart == true { return 0 }
        if atElEnd == true { return utf16Len }

        // 1. 精确双向拼接
        if let p = prefix, let s = suffix,
           text.hasPrefix(p), text.hasSuffix(s),
           p.utf16.count + s.utf16.count == utf16Len {
            return p.utf16.count
        }

        // 2. 精确前缀 + 可选后缀/空隙校验
        if let p = prefix, !p.isEmpty, text.hasPrefix(p) {
            let pLen = p.utf16.count
            if let s = suffix, text.hasSuffix(s) {
                let sStart = utf16Len - s.utf16.count
                if pLen == sStart { return pLen }
                if pLen < sStart {
                    if let lr = lineRange, lr.location >= pLen, lr.location <= sStart {
                        return lr.location
                    }
                    if let r = rawLoc, r > 0, r >= pLen, r <= sStart {
                        return r
                    }
                    return isOnlyIgnorableUTF16(textUnits, from: pLen, to: sStart) ? pLen : nil
                }
            } else if suffix == nil {
                return pLen
            }
        }

        // 3. 前缀为空但后缀非空且不在元素开头（空行被 Chromium 省略前缀）
        if (prefix == nil || prefix!.isEmpty), let s = suffix, !s.isEmpty, text.hasSuffix(s) {
            let pos = utf16Len - s.utf16.count
            if pos > 0 { return pos }
        }

        // 4. 容忍 ZWSP / CR 的双向 UTF-16 对齐
        let fPos = prefix.flatMap { forwardAlignUTF16(text: textUnits, prefix: Array($0.utf16)) }
        let bPos = suffix.flatMap { backwardAlignUTF16(text: textUnits, suffix: Array($0.utf16)) }
        if let f = fPos, let b = bPos {
            if f == b { return f }
            if f < b {
                if let lr = lineRange, lr.location >= f, lr.location <= b {
                    return lr.location
                }
                if let r = rawLoc, r > 0, r >= f, r <= b {
                    return r
                }
                return isOnlyIgnorableUTF16(textUnits, from: f, to: b) ? f : nil
            }
            return (prefix?.isEmpty ?? true) ? b : f
        }
        if let f = fPos, f > 0 { return f }
        if let b = bPos, b > 0 { return b }

        if atElStart == false {
            return nil
        }
        return rawLoc.map { min($0, utf16Len) }
    }

    private static func readRawSelectedLoc(_ el: AXUIElement) -> Int? {
        var v: CFTypeRef?
        guard AXUIElementCopyAttributeValue(el, kAXSelectedTextRangeAttribute as CFString, &v) == .success,
              let v else { return nil }
        var range = CFRange(location: 0, length: 0)
        guard AXValueGetValue(v as! AXValue, .cfRange, &range), range.location >= 0 else { return nil }
        return range.location
    }

    private static func elementMarkerRange(_ el: AXUIElement) -> (start: AXTextMarker, end: AXTextMarker)? {
        var ref: CFTypeRef?
        guard AXUIElementCopyParameterizedAttributeValue(
            el,
            "AXTextMarkerRangeForUIElement" as CFString,
            el,
            &ref
        ) == .success, let ref, CFGetTypeID(ref) == AXTextMarkerRangeGetTypeID() else {
            return nil
        }
        let range = ref as! AXTextMarkerRange
        return (AXTextMarkerRangeCopyStartMarker(range), AXTextMarkerRangeCopyEndMarker(range))
    }

    private static func markerRangeString(_ el: AXUIElement, from: AXTextMarker, to: AXTextMarker) -> String? {
        if CFEqual(from, to) { return "" }
        let range = AXTextMarkerRangeCreate(kCFAllocatorDefault, from, to)
        var sRef: CFTypeRef?
        guard AXUIElementCopyParameterizedAttributeValue(
            el,
            "AXStringForTextMarkerRange" as CFString,
            range,
            &sRef
        ) == .success else { return nil }
        return sRef as? String
    }

    private static func readLineRange(_ el: AXUIElement, caret: AXTextMarker?) -> (lineNum: Int?, range: CFRange?) {
        var lineNum: Int? = nil
        var lnRef: CFTypeRef?
        if AXUIElementCopyAttributeValue(el, "AXInsertionPointLineNumber" as CFString, &lnRef) == .success,
           let n = lnRef as? NSNumber, n.intValue >= 0 {
            lineNum = n.intValue
        } else if let caret {
            var mLnRef: CFTypeRef?
            if AXUIElementCopyParameterizedAttributeValue(
                el,
                "AXLineForTextMarker" as CFString,
                caret,
                &mLnRef
            ) == .success, let n = mLnRef as? NSNumber, n.intValue >= 0 {
                lineNum = n.intValue
            }
        }
        guard let lineNum else { return (nil, nil) }
        var rRef: CFTypeRef?
        if AXUIElementCopyParameterizedAttributeValue(
            el,
            "AXRangeForLine" as CFString,
            lineNum as CFNumber,
            &rRef
        ) == .success, let rRef {
            var r = CFRange(location: 0, length: 0)
            if AXValueGetValue(rRef as! AXValue, .cfRange, &r), r.location >= 0 {
                return (lineNum, r)
            }
        }
        return (lineNum, nil)
    }

    private static func markerBounds(_ el: AXUIElement, range: AXTextMarkerRange) -> CGRect? {
        var bRef: CFTypeRef?
        guard AXUIElementCopyParameterizedAttributeValue(
            el,
            "AXBoundsForTextMarkerRange" as CFString,
            range,
            &bRef
        ) == .success, let bRef else { return nil }
        var rect = CGRect.zero
        guard AXValueGetValue(bRef as! AXValue, .cgRect, &rect), rect.height > 0 else { return nil }
        return rect
    }

    /// 读取光标偏移；Chromium/Electron 中必须使用元素作用域的 AXTextMarkerRangeForUIElement(el)
    /// （AXStartTextMarker 实测指向整个网页顶部而非当前输入框），并对多行空行与 ZWSP 做双向对齐。
    private static func readCursor(_ el: AXUIElement, text: String) -> Int? {
        let utf16Len = text.utf16.count
        let rawLoc = readRawSelectedLoc(el)
        if utf16Len == 0 { return 0 }

        // Priority 1: 元素作用域 AXTextMarkerRangeForUIElement(el) + AXSelectedTextMarkerRange
        if let elMarkers = elementMarkerRange(el) {
            var selRef: CFTypeRef?
            if AXUIElementCopyAttributeValue(el, "AXSelectedTextMarkerRange" as CFString, &selRef) == .success,
               let selRef, CFGetTypeID(selRef) == AXTextMarkerRangeGetTypeID() {
                let selRange = selRef as! AXTextMarkerRange
                let caret = AXTextMarkerRangeCopyStartMarker(selRange)
                let atStart = CFEqual(caret, elMarkers.start)
                let atEnd = CFEqual(caret, elMarkers.end)
                if atStart { return 0 }
                if atEnd { return utf16Len }

                let prefix = markerRangeString(el, from: elMarkers.start, to: caret)
                let suffix = markerRangeString(el, from: caret, to: elMarkers.end)
                if let p = prefix, let s = suffix,
                   text.hasPrefix(p), text.hasSuffix(s),
                   p.utf16.count + s.utf16.count == utf16Len {
                    return p.utf16.count
                }

                let lineInfo = readLineRange(el, caret: caret)
                let rawLoc = readRawSelectedLoc(el)
                if let aligned = alignCursorOffset(
                    text: text,
                    prefix: prefix,
                    suffix: suffix,
                    lineRange: lineInfo.range,
                    rawLoc: rawLoc,
                    atElStart: atStart,
                    atElEnd: atEnd
                ) {
                    return aligned
                }

                // 视觉 bounds 兜底：只要 caret 不在首行，绝不退回假 0。
                let startRange = AXTextMarkerRangeCreate(kCFAllocatorDefault, elMarkers.start, elMarkers.start)
                if let caretRect = markerBounds(el, range: selRange),
                   let startRect = markerBounds(el, range: startRange),
                   caretRect.minY > startRect.minY + 4 {
                    return nil
                }
                return nil
            }
        }

        // Priority 2: 原生 AppKit（不支持 AXTextMarkerRangeForUIElement）
        return readRawSelectedLoc(el).map { min($0, utf16Len) }
    }

    /// 读取当前聚焦输入框的光标偏移（UTF-16 索引）；读不到或遇到无法消歧的空行假 0 返回 nil。
    static func focusedCursor() -> Int? {
        let snap = inputSnapshot()
        guard snap.ok, snap.cursor >= 0 else { return nil }
        return snap.cursor
    }

    /// 一次 AX 查询同时读取当前聚焦输入框的文字与光标偏移（给 /api/input 和实时推送共用）。
    static func inputSnapshot() -> (ok: Bool, text: String, cursor: Int) {
        guard let (_, el) = current() else {
            return (false, "", -1)
        }
        return inputSnapshot(element: el)
    }

    /// 复用已查询的聚焦元素读取文字与光标，避免 InputWatcher 轮询时重复发起 kAXFocusedUIElementAttribute IPC。
    static func inputSnapshot(element: AXUIElement?) -> (ok: Bool, text: String, cursor: Int) {
        guard let el = element, editableRoles.contains(role(el)) else {
            return (false, "", -1)
        }
        var val: CFTypeRef?
        guard AXUIElementCopyAttributeValue(el, kAXValueAttribute as CFString, &val) == .success,
              let text = val as? String else {
            return (false, "", -1)
        }
        let cursor = readCursor(el, text: text) ?? -1
        return (true, text, cursor)
    }

    /// 只读诊断信息（仅 GET /api/input?debug=1 使用）。
    static func cursorDiagnostics() -> [String: Any] {
        guard let (_, el) = current(), editableRoles.contains(role(el)) else {
            return ["ok": false, "reason": "no_editable_focus"]
        }
        var val: CFTypeRef?
        guard AXUIElementCopyAttributeValue(el, kAXValueAttribute as CFString, &val) == .success,
              let text = val as? String else {
            return ["ok": false, "reason": "no_value"]
        }
        let rawLoc = readRawSelectedLoc(el) ?? -1
        let elMarkers = elementMarkerRange(el)
        var atElStart: Any = NSNull()
        var atElEnd: Any = NSNull()
        var prefixLen = -1
        var suffixLen = -1
        var lineNum = -1
        var caret: AXTextMarker? = nil
        if let elMarkers {
            var selRef: CFTypeRef?
            if AXUIElementCopyAttributeValue(el, "AXSelectedTextMarkerRange" as CFString, &selRef) == .success,
               let selRef, CFGetTypeID(selRef) == AXTextMarkerRangeGetTypeID() {
                let selRange = selRef as! AXTextMarkerRange
                let c = AXTextMarkerRangeCopyStartMarker(selRange)
                caret = c
                atElStart = CFEqual(c, elMarkers.start)
                atElEnd = CFEqual(c, elMarkers.end)
                prefixLen = markerRangeString(el, from: elMarkers.start, to: c)?.utf16.count ?? -1
                suffixLen = markerRangeString(el, from: c, to: elMarkers.end)?.utf16.count ?? -1
            }
        }
        lineNum = readLineRange(el, caret: caret).lineNum ?? -1
        let resolved = readCursor(el, text: text) ?? -1
        return [
            "rawLoc": rawLoc,
            "utf16Len": text.utf16.count,
            "hasElRange": elMarkers != nil,
            "atElStart": atElStart,
            "atElEnd": atElEnd,
            "prefixLen": prefixLen,
            "suffixLen": suffixLen,
            "lineNum": lineNum,
            "resolvedCursor": resolved,
        ]
    }

    /// 返回当前前台应用及聚焦元素（给 InputWatcher 挂载 AXObserver 复用，不重复开 AXManualAccessibility）。
    static func frontmostAXElement() -> (pid: pid_t, app: AXUIElement, element: AXUIElement?)? {
        guard let app = NSWorkspace.shared.frontmostApplication else { return nil }
        let pid = app.processIdentifier
        let axApp = axApplication(pid)
        var f: CFTypeRef?
        let focused: AXUIElement?
        if AXUIElementCopyAttributeValue(axApp, kAXFocusedUIElementAttribute as CFString, &f) == .success,
           let f, CFGetTypeID(f) == AXUIElementGetTypeID() {
            focused = (f as! AXUIElement)
        } else {
            focused = nil
        }
        return (pid, axApp, focused)
    }

    /// 尝试通过 AX 直接定位光标并回读校验；原生 App 通常毫秒级生效，Electron/网页可能返回 false。
    @discardableResult
    private static func stepTextMarker(_ el: AXUIElement, from marker: AXTextMarker, forward: Bool) -> AXTextMarker? {
        let attr = forward ? "AXNextTextMarkerForTextMarker" : "AXPreviousTextMarkerForTextMarker"
        var ref: CFTypeRef?
        guard AXUIElementCopyParameterizedAttributeValue(el, attr as CFString, marker, &ref) == .success,
              let ref, CFGetTypeID(ref) == AXTextMarkerGetTypeID() else {
            return nil
        }
        return (ref as! AXTextMarker)
    }

    private static func setMarkerRange(_ el: AXUIElement, at marker: AXTextMarker) -> Bool {
        let range = AXTextMarkerRangeCreate(kCFAllocatorDefault, marker, marker)
        return AXUIElementSetAttributeValue(el, "AXSelectedTextMarkerRange" as CFString, range) == .success
    }

    static func setCursor(_ offset: Int) -> Bool {
        guard let (_, el) = current(), editableRoles.contains(role(el)) else { return false }
        var val: CFTypeRef?
        let text: String
        if AXUIElementCopyAttributeValue(el, kAXValueAttribute as CFString, &val) == .success,
           let s = val as? String {
            text = s
        } else {
            text = ""
        }
        let utf16Len = text.utf16.count
        let target = max(0, min(offset, utf16Len))

        // 1. 优先尝试标准 AXSelectedTextRange（原生 App 毫秒级生效）
        var range = CFRange(location: target, length: 0)
        if let axVal = AXValueCreate(.cfRange, &range),
           AXUIElementSetAttributeValue(el, kAXSelectedTextRangeAttribute as CFString, axVal) == .success {
            if let actual = readCursor(el, text: text), actual == target {
                return true
            }
        }

        // 2. Chromium/Electron：直接设置元素作用域的 AXSelectedTextMarkerRange
        var markerSettable: DarwinBoolean = false
        guard let elMarkers = elementMarkerRange(el),
              AXUIElementIsAttributeSettable(el, "AXSelectedTextMarkerRange" as CFString, &markerSettable) == .success,
              markerSettable.boolValue else {
            return false
        }
        if target == 0 {
            return setMarkerRange(el, at: elMarkers.start)
        }
        if target >= utf16Len {
            return setMarkerRange(el, at: elMarkers.end)
        }

        // 选取距离目标最近的起点（当前光标 / 开头 / 末尾）步进逼近
        var candidates: [(marker: AXTextMarker, off: Int)] = [
            (elMarkers.start, 0),
            (elMarkers.end, utf16Len),
        ]
        var selRef: CFTypeRef?
        if AXUIElementCopyAttributeValue(el, "AXSelectedTextMarkerRange" as CFString, &selRef) == .success,
           let selRef, CFGetTypeID(selRef) == AXTextMarkerRangeGetTypeID(),
           let curOff = readCursor(el, text: text) {
            let curMarker = AXTextMarkerRangeCopyStartMarker(selRef as! AXTextMarkerRange)
            candidates.append((curMarker, curOff))
        }
        guard let startCand = candidates.min(by: { abs($0.off - target) < abs($1.off - target) }) else {
            return false
        }
        let forward = target >= startCand.off
        var bestMarker = startCand.marker
        var bestDist = abs(startCand.off - target)
        var cur = startCand.marker
        let maxSteps = 220

        for _ in 0..<maxSteps {
            guard let next = stepTextMarker(el, from: cur, forward: forward) else { break }
            if CFEqual(next, cur) { break }
            cur = next
            guard let prefix = markerRangeString(el, from: elMarkers.start, to: cur) else { continue }
            let suffix = markerRangeString(el, from: cur, to: elMarkers.end)
            let atS = CFEqual(cur, elMarkers.start)
            let atE = CFEqual(cur, elMarkers.end)
            guard let curOff = alignCursorOffset(
                text: text,
                prefix: prefix,
                suffix: suffix,
                lineRange: nil,
                rawLoc: nil,
                atElStart: atS,
                atElEnd: atE
            ) else { continue }
            let dist = abs(curOff - target)
            if dist < bestDist {
                bestDist = dist
                bestMarker = cur
            }
            if curOff == target {
                break
            }
            if (forward && curOff > target) || (!forward && curOff < target) {
                break
            }
        }
        guard setMarkerRange(el, at: bestMarker) else { return false }
        if let actual = readCursor(el, text: text) {
            return abs(actual - target) <= 1
        }
        return true
    }

    /// 优先用 AX 精准定位光标；若目标 App 忽略 AX 设光标，安全降级为方向键定位（超长文不狂发按键）。
    @discardableResult
    static func positionCursor(_ offset: Int, totalLength: Int, alreadyAtEnd: Bool) -> String {
        if setCursor(offset) { return "ax" }
        let len = max(0, totalLength)
        let clamped = max(0, min(offset, len))
        if clamped >= len {
            if !alreadyAtEnd {
                _ = Keyboard.press("cmd+down")
                _ = Keyboard.press("cmd+right")
            }
            return "key-end"
        }
        if clamped == 0 {
            _ = Keyboard.press("cmd+up")
            _ = Keyboard.press("cmd+left")
            return "key-start"
        }
        let fromEnd = len - clamped
        let fromStart = clamped
        if (alreadyAtEnd || fromEnd <= fromStart) && fromEnd <= 200 {
            if !alreadyAtEnd {
                _ = Keyboard.press("cmd+down")
                _ = Keyboard.press("cmd+right")
                Thread.sleep(forTimeInterval: 0.003)
            }
            for _ in 0..<fromEnd {
                _ = Keyboard.press("left")
                Thread.sleep(forTimeInterval: 0.003)
            }
            return "key-left"
        }
        if fromStart <= 200 {
            _ = Keyboard.press("cmd+up")
            _ = Keyboard.press("cmd+left")
            Thread.sleep(forTimeInterval: 0.003)
            for _ in 0..<fromStart {
                _ = Keyboard.press("right")
                Thread.sleep(forTimeInterval: 0.003)
            }
            return "key-right"
        }
        return "unsupported"
    }

    /// 滚动应该落在哪：输入框正上方的对话区（聊天类 App 的输出内容都在输入框上面）。
    /// 不能用窗口正中：Claude 右边开着设计稿 / 文件面板时，正中会落到右侧面板里
    static func scrollTarget() -> CGPoint? {
        activateTarget()
        guard let win = frontWindowFrame() else { return nil }
        let pid = NSWorkspace.shared.frontmostApplication?.processIdentifier ?? 0
        var input: CGRect?
        if let r = remembered, r.pid == pid { input = frame(r.element) }
        if input == nil, let el = searchInput(pid: pid) { input = frame(el) }
        if let f = input, f.width > 40, win.contains(CGPoint(x: f.midX, y: f.midY)) {
            return CGPoint(x: f.midX, y: max(win.minY + 90, f.minY - 220))
        }
        // 找不到输入框：退回窗口偏左上的位置
        return CGPoint(x: win.minX + win.width * 0.35, y: win.minY + win.height * 0.38)
    }

    private static func frame(_ el: AXUIElement) -> CGRect? {
        guard let p = position(el) else { return nil }
        var v: CFTypeRef?
        var s = CGSize.zero
        guard AXUIElementCopyAttributeValue(el, kAXSizeAttribute as CFString, &v) == .success, let v,
              AXValueGetValue(v as! AXValue, .cgSize, &s) else { return nil }
        return CGRect(origin: p, size: s)
    }

    /// 前台 App 当前窗口在屏幕上的位置（全局坐标，左上角原点），拿不到返回 nil
    static func frontWindowFrame() -> CGRect? {
        guard let app = NSWorkspace.shared.frontmostApplication else { return nil }
        let axApp = axApplication(app.processIdentifier)
        var w: CFTypeRef?
        guard AXUIElementCopyAttributeValue(axApp, kAXFocusedWindowAttribute as CFString, &w) == .success,
              let w, CFGetTypeID(w) == AXUIElementGetTypeID() else { return nil }
        let win = w as! AXUIElement
        var pos: CFTypeRef?, size: CFTypeRef?
        AXUIElementCopyAttributeValue(win, kAXPositionAttribute as CFString, &pos)
        AXUIElementCopyAttributeValue(win, kAXSizeAttribute as CFString, &size)
        var p = CGPoint.zero, s = CGSize.zero
        guard let pos, let size,
              AXValueGetValue(pos as! AXValue, .cgPoint, &p),
              AXValueGetValue(size as! AXValue, .cgSize, &s) else { return nil }
        return CGRect(origin: p, size: s)
    }

    private static func axApplication(_ pid: pid_t) -> AXUIElement {
        let axApp = AXUIElementCreateApplication(pid)
        if !enabledPIDs.contains(pid) {
            AXUIElementSetAttributeValue(axApp, "AXManualAccessibility" as CFString, kCFBooleanTrue)
            enabledPIDs.insert(pid)
        }
        return axApp
    }

    private static func current() -> (pid_t, AXUIElement)? {
        guard let app = NSWorkspace.shared.frontmostApplication else { return nil }
        let pid = app.processIdentifier
        var f: CFTypeRef?
        guard AXUIElementCopyAttributeValue(axApplication(pid), kAXFocusedUIElementAttribute as CFString, &f) == .success,
              let f, CFGetTypeID(f) == AXUIElementGetTypeID() else { return nil }
        return (pid, f as! AXUIElement)
    }

    private static func role(_ el: AXUIElement) -> String {
        var r: CFTypeRef?
        AXUIElementCopyAttributeValue(el, kAXRoleAttribute as CFString, &r)
        return r as? String ?? "未知"
    }
}
