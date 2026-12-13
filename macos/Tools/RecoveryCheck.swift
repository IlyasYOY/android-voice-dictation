import AVFoundation
import Foundation

enum CloudError: Error { case invalid }

@main struct RecoveryCheck {
    static func main() {
        do { try run() }
        catch { print("FAIL AVFoundation or history", (error as NSError).code); exit(6) }
    }
    static func run() throws {
        let directory = URL(fileURLWithPath:CommandLine.arguments[2])
        let history = try History(location:directory)
        if ["interrupt","finish"].contains(CommandLine.arguments[1]) {
            let item = Entry(id:UUID(),date:Date(),text:nil)
            try history.begin(item)
            // Nine seconds of mono PCM, independent of voices and downloaded fixtures.
            let format = AVAudioFormat(standardFormatWithSampleRate:24000,channels:1)!
            let encoder = try CaptureWriter(url:history.audio(item.id),source:format)
            let buffer = AVAudioPCMBuffer(pcmFormat:format,frameCapacity:2400)!
            buffer.frameLength = 2400
            for i in 0..<2400 {
                buffer.floatChannelData![0][i] = Float(0.1 * sin(2 * Double.pi * 440 * Double(i)/24000))
            }
            for _ in 0..<90 { encoder.accept(buffer) }
            precondition(!encoder.state.1)
            if CommandLine.arguments[1] == "finish" { precondition(encoder.finish()) }
            withExtendedLifetime(encoder) { _exit(71) }
        }
        guard history.rows.count == 1, var entry = history.rows.first, entry.status == "interrupted" else {
            print("FAIL interrupted state")
            exit(1)
        }
        let companions = AudioRecovery.files(history.audio(entry.id)).dropFirst()
        precondition(companions.allSatisfy { !FileManager.default.fileExists(atPath:$0.path) })
        print("PASS recovered ledger and cleaned temporary audio")
        let path = history.audio(entry.id)
        let bytes = try path.resourceValues(forKeys:[.fileSizeKey]).fileSize ?? 0
        print("saved bytes",bytes)
        guard let file = try? AVAudioFile(forReading:path),file.length > 0 else {
            print("FAIL unplayable interrupted recording")
            exit(2)
        }
        let duration = Double(file.length)/file.processingFormat.sampleRate
        print("duration",duration)
        guard let data = AVAudioPCMBuffer(pcmFormat:file.processingFormat,frameCapacity:AVAudioFrameCount(file.length)) else { exit(3) }
        try file.read(into:data)
        precondition(duration > 8.9 && duration < 9.1 && data.frameLength > 0)
        entry.status = "working"
        try history.save(entry)
        let reopened = try History(location:directory)
        precondition(reopened.rows.first?.status == "interrupted")
        print("PASS interrupted audio decodes and retry state recovered")
        let cancelled = Entry(id:UUID(),date:Date(),text:nil)
        try reopened.begin(cancelled)
        let pending = AudioRecovery.files(reopened.audio(cancelled.id))
        for file in pending { try Data([1]).write(to:file) }
        try reopened.delete(cancelled.id)
        precondition(pending.allSatisfy { !FileManager.default.fileExists(atPath:$0.path) })
        precondition(FileManager.default.fileExists(atPath:path.path))
        print("PASS cancel removes audio and both recovery files, keeps prior recording")
    }
}
