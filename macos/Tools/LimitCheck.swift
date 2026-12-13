import AVFoundation
import Foundation

enum CloudError: Error { case invalid }

@main struct LimitCheck {
    static func main() {
        do { try run() }
        catch { print("FAIL long recording", (error as NSError).code); exit(1) }
    }
    static func run() throws {
        let folder = URL(fileURLWithPath:CommandLine.arguments[1])
        let history = try History(location:folder)
        let entry = Entry(id:UUID(),date:Date(),text:nil)
        try history.begin(entry)
        let url = history.audio(entry.id)
        let source = AVAudioFormat(standardFormatWithSampleRate:48000,channels:2)!
        let buffer = AVAudioPCMBuffer(pcmFormat:source,frameCapacity:4800)!
        buffer.frameLength = 4800
        for i in 0..<4800 {
            let value = Float(0.10 * sin(2 * Double.pi * 370 * Double(i)/48000))
            buffer.floatChannelData![0][i] = value
            buffer.floatChannelData![1][i] = value
        }
        let writer = try CaptureWriter(url:url,source:source)
        var reached: Int?
        for chunk in 1...18020 {
            autoreleasepool { writer.accept(buffer) }
            let (_,failed,capped) = writer.state
            guard !failed else { throw CloudError.invalid }
            if capped && reached == nil { reached = chunk }
            if !capped && reached != nil { throw CloudError.invalid }
        }
        let pcmSize = try AudioRecovery.pcm(url).resourceValues(forKeys:[.fileSizeKey]).fileSize ?? -1
        guard let reached, (18000...18001).contains(reached),pcmSize == 24000*1800*2, writer.finish() else {
            print("FAIL cap at",reached ?? -1,"PCM bytes",pcmSize)
            throw CloudError.invalid
        }
        let bytes = try url.resourceValues(forKeys:[.fileSizeKey]).fileSize ?? 0
        let file = try AVAudioFile(forReading:url)
        let seconds = Double(file.length)/file.processingFormat.sampleRate
        print("input seconds=1802 stereo 48 kHz, first capped buffer=\(reached), PCM bytes=\(pcmSize)")
        print("saved seconds=\(seconds), bytes=\(bytes), sample rate=\(file.processingFormat.sampleRate), channels=\(file.processingFormat.channelCount)")
        guard abs(seconds-1800) < 0.05, file.processingFormat.sampleRate == 24000,
              file.processingFormat.channelCount == 1, bytes > 0, bytes < 19_950_000,
              !FileManager.default.fileExists(atPath:AudioRecovery.pcm(url).path) else { throw CloudError.invalid }
        let tail = AVAudioPCMBuffer(pcmFormat:file.processingFormat,frameCapacity:24000)!
        file.framePosition = file.length-24000
        try file.read(into:tail)
        guard tail.frameLength > 23000,
              UnsafeBufferPointer(start:tail.floatChannelData![0],count:Int(tail.frameLength)).contains(where:{abs($0)>0.01}) else { throw CloudError.invalid }
        try history.delete(entry.id)
        guard AudioRecovery.files(url).allSatisfy({ !FileManager.default.fileExists(atPath:$0.path) }) else { throw CloudError.invalid }
        print("PASS 30 minute cap, decodable final second, temporary file cleanup and deletion")
    }
}
