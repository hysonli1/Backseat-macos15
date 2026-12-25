import CoreAudio
import Foundation
import os

/// 把 16kHz 单声道 Int16 PCM 直接写进回环声卡（Backseat Mic）的输出端，输入法从它的输入端收音。
/// 不用 AVAudioEngine：引擎把输出设到非默认设备、启动后约 0.2 秒，系统会发一次配置变更把引擎停掉，
/// 之后排进去的声音一个都播不出去（第一轮碰巧赶在通知前播上了，后面几轮就全没声）。
/// 直接挂 IOProc 不受默认设备和配置变更的影响。
final class LoopbackPlayer: @unchecked Sendable {
    private static let directWriteSelector: AudioObjectPropertySelector = 0x62735772 // 'bsWr'
    private static let directRemainSelector: AudioObjectPropertySelector = 0x6273526D // 'bsRm'
    private static let directChunkFrames = 16_384 // 每次 IPC 最多 64 KB（约 341ms @ 48kHz）

    static func supportsDirectInject(device: AudioDeviceID) -> Bool {
        var writeAddr = AudioObjectPropertyAddress(
            mSelector: directWriteSelector,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var remainAddr = AudioObjectPropertyAddress(
            mSelector: directRemainSelector,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var settable: DarwinBoolean = false
        let hasWrite = AudioObjectHasProperty(device, &writeAddr)
            && AudioObjectIsPropertySettable(device, &writeAddr, &settable) == noErr
            && settable.boolValue
        return hasWrite && AudioObjectHasProperty(device, &remainAddr)
    }

    private struct State {
        var samples: [Float] = []   // 设备采样率的单声道样本
        var read = 0
    }

    private let device: AudioDeviceID
    private let rate: Double
    private let state = OSAllocatedUnfairLock(initialState: State())
    private var prev: Float = 0     // 上一个输入样本，线性插值用（仅在 MicStream 串行 queue 上访问）
    private var phase: Double = 0
    private var procID: AudioDeviceIOProcID?
    private var useDirectInject: Bool
    private var directRunning = false

    var isDirectInject: Bool { useDirectInject && directRunning }

    init(device: AudioDeviceID) {
        self.device = device
        var addr = AudioObjectPropertyAddress(mSelector: kAudioDevicePropertyNominalSampleRate,
                                              mScope: kAudioObjectPropertyScopeGlobal,
                                              mElement: kAudioObjectPropertyElementMain)
        var r: Float64 = 0
        var size = UInt32(MemoryLayout<Float64>.size)
        AudioObjectGetPropertyData(device, &addr, 0, nil, &size, &r)
        rate = r > 0 ? r : 48_000
        useDirectInject = Self.supportsDirectInject(device: device)
    }

    private func writeDirectData(_ data: Data) -> OSStatus {
        var addr = AudioObjectPropertyAddress(
            mSelector: Self.directWriteSelector,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let cfData: CFData = data as CFData
        return withExtendedLifetime(cfData) {
            var raw = Unmanaged.passUnretained(cfData)
            return withUnsafePointer(to: &raw) { ptr in
                AudioObjectSetPropertyData(
                    device, &addr, 0, nil,
                    UInt32(MemoryLayout<Unmanaged<CFData>>.size),
                    ptr
                )
            }
        }
    }

    private func readDirectRemainingFrames() -> Int64 {
        var addr = AudioObjectPropertyAddress(
            mSelector: Self.directRemainSelector,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var raw: Unmanaged<CFTypeRef>? = nil
        var size = UInt32(MemoryLayout<Unmanaged<CFTypeRef>?>.size)
        let st = withUnsafeMutablePointer(to: &raw) { ptr in
            AudioObjectGetPropertyData(device, &addr, 0, nil, &size, ptr)
        }
        guard st == noErr, let unmanaged = raw else { return 0 }
        let cfObj = unmanaged.takeRetainedValue()
        guard let num = cfObj as? NSNumber else { return 0 }
        return max(0, num.int64Value)
    }

    func start() throws {
        if useDirectInject {
            if writeDirectData(Data()) == noErr {
                directRunning = true
                return
            }
            useDirectInject = false
        }
        var id: AudioDeviceIOProcID?
        let st = AudioDeviceCreateIOProcIDWithBlock(&id, device, nil) { [state] _, _, _, output, _ in
            let list = UnsafeMutableAudioBufferListPointer(output)
            state.withLock { s in
                for buf in list {
                    guard let data = buf.mData else { continue }
                    let ch = max(1, Int(buf.mNumberChannels))
                    let out = data.assumingMemoryBound(to: Float.self)
                    let frames = Int(buf.mDataByteSize) / (4 * ch)
                    for f in 0..<frames {
                        var v: Float = 0
                        if s.read < s.samples.count { v = s.samples[s.read]; s.read += 1 }
                        for c in 0..<ch { out[f * ch + c] = v }
                    }
                }
            }
        }
        guard st == noErr, let id else { throw NSError(domain: "loopback", code: Int(st)) }
        guard AudioDeviceStart(device, id) == noErr else {
            AudioDeviceDestroyIOProcID(device, id)
            throw NSError(domain: "loopback", code: 1, userInfo: [NSLocalizedDescriptionKey: "回环声卡启动失败"])
        }
        procID = id
    }

    func stop() {
        if directRunning {
            directRunning = false
            _ = writeDirectData(Data())
            return
        }
        guard let id = procID else { return }
        procID = nil
        AudioDeviceStop(device, id)
        AudioDeviceDestroyIOProcID(device, id)
    }

    /// 排一段 16kHz 单声道 Int16 小端 PCM，线性插值到设备采样率
    func schedule(_ pcm: Data) {
        let inCount = pcm.count / MemoryLayout<Int16>.size
        guard inCount > 0 else { return }
        let step = 16_000 / rate
        var resampled: [Float] = []
        resampled.reserveCapacity(Int(Double(inCount) * (rate / 16_000.0)) + 4)
        pcm.withUnsafeBytes { raw in
            for v in raw.bindMemory(to: Int16.self) {
                let x = Float(Int16(littleEndian: v)) / 32768
                while phase < 1 {
                    resampled.append(prev + (x - prev) * Float(phase))
                    phase += step
                }
                phase -= 1
                prev = x
            }
        }
        if useDirectInject && directRunning {
            let count = resampled.count
            var offset = 0
            while offset < count {
                let end = min(offset + Self.directChunkFrames, count)
                let chunk = resampled[offset..<end].withUnsafeBufferPointer { buf in
                    Data(buffer: buf)
                }
                if writeDirectData(chunk) != noErr {
                    break
                }
                offset = end
            }
            return
        }
        state.withLock { s in
            if s.read >= s.samples.count {
                s.samples.removeAll(keepingCapacity: true)
                s.read = 0
            } else if s.read >= 4096 {
                s.samples.removeFirst(s.read)
                s.read = 0
            }
            s.samples.append(contentsOf: resampled)
        }
    }

    /// 还没播出去的秒数
    var remaining: Double {
        if useDirectInject && directRunning {
            return Double(readDirectRemainingFrames()) / rate
        }
        return state.withLock { Double($0.samples.count - $0.read) / rate }
    }
}
