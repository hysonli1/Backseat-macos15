import AVFoundation
import Foundation
import Speech

/// 兼容 macOS 15 的系统语音识别（SFSpeechRecognizer），手表录音上传后在这里转成文字。
/// 原版用的是 macOS 26 才有的 SpeechAnalyzer / SpeechTranscriber。
enum Transcriber {
    static let locale = Locale(identifier: "zh-CN")

    private static func requestAuthorization() async -> SFSpeechRecognizerAuthorizationStatus {
        await withCheckedContinuation { cont in
            SFSpeechRecognizer.requestAuthorization { status in
                cont.resume(returning: status)
            }
        }
    }

    /// 启动时预先请求语音识别权限（旧版 Speech 没有模型下载接口，首次识别时系统会按需准备）
    static func prepare() async {
        let status = await requestAuthorization()
        if status != .authorized {
            print("⚠️  没有「语音识别」权限（系统设置 → 隐私与安全性 → 语音识别），Mac 内置识别不可用；请安装微信输入法 / 豆包输入法")
        }
    }

    static func transcribe(_ audio: Data, ext: String) async throws -> String {
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("backseat-\(UUID().uuidString).\(ext)")
        try audio.write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }

        let status = await requestAuthorization()
        guard status == .authorized else {
            throw NSError(domain: "backseat", code: 2, userInfo: [NSLocalizedDescriptionKey: "没有语音识别权限"])
        }
        guard let recognizer = SFSpeechRecognizer(locale: locale), recognizer.isAvailable else {
            throw NSError(domain: "backseat", code: 1, userInfo: [NSLocalizedDescriptionKey: "当前不可用中文识别"])
        }
        let local = recognizer.supportsOnDeviceRecognition
        do {
            let text = try await recognize(recognizer, url: url, onDevice: local)
            return tidy(text)
        } catch {
            guard local else { throw error }
            // 有些机器 supportsOnDeviceRecognition 为 true，但本地模型实际不可用
            // （例如黑苹果或未启用听写时会报 kAFAssistantErrorDomain 1101）。
            // 这种情况下退回系统在线识别，避免整个兜底直接失败。
            print("本地语音识别失败，改用在线识别：\(error.localizedDescription)")
            let text = try await recognize(recognizer, url: url, onDevice: false)
            return tidy(text)
        }
    }

    private static func recognize(_ recognizer: SFSpeechRecognizer, url: URL, onDevice: Bool) async throws -> String {
        let request = SFSpeechURLRecognitionRequest(url: url)
        request.shouldReportPartialResults = false
        request.requiresOnDeviceRecognition = onDevice
        return try await withCheckedThrowingContinuation { cont in
            var resumed = false
            let task = recognizer.recognitionTask(with: request) { result, error in
                if resumed { return }
                if let error {
                    resumed = true
                    cont.resume(throwing: error)
                    return
                }
                if let result, result.isFinal {
                    resumed = true
                    cont.resume(returning: result.bestTranscription.formattedString)
                }
            }
            _ = task
        }
    }

    /// 去掉识别结果里中文之间、中文标点前多余的空格，保留英文单词间的空格
    static func tidy(_ s: String) -> String {
        var t = s.trimmingCharacters(in: .whitespacesAndNewlines)
        let cjk = "\\p{Han}"
        let punct = "[，。！？、；：,.!?]"
        t = t.replacingOccurrences(of: "\\s+(?=\(punct))", with: "", options: .regularExpression)
        t = t.replacingOccurrences(of: "(?<=\(cjk))\\s+(?=\(cjk))", with: "", options: .regularExpression)
        return t
    }
}
