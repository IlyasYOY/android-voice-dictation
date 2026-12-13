import AVFoundation
import Accelerate
import Foundation

// An M4A cannot be decoded until AVAudioFile closes. Keep just the mono 24 kHz
// Int16 stream in the private history directory while that container is open.
// The ledger owns all three filenames, including across an interrupted repair.
final class AudioRecovery {
    static func pcm(_ url: URL) -> URL { url.appendingPathExtension("pcm") }
    static func pending(_ url: URL) -> URL { url.appendingPathExtension("repair.m4a") }
    static func files(_ url: URL) -> [URL] { [url, pcm(url), pending(url)] }
    static func encoder(_ url: URL) throws -> AVAudioFile {
        try AVAudioFile(forWriting:url,settings:[AVFormatIDKey:kAudioFormatMPEG4AAC,
            AVSampleRateKey:24000,AVNumberOfChannelsKey:1,AVEncoderBitRateKey:48000])
    }

    private let url: URL
    private let handle: FileHandle
    private var samples = [Int16]()
    private var normalized = [Float]()
    init(_ audio: URL) throws {
        url = Self.pcm(audio)
        let fd = open(url.path,O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC | O_NOFOLLOW,0o600)
        guard fd >= 0 else { throw CocoaError(.fileWriteUnknown) }
        handle = FileHandle(fileDescriptor:fd,closeOnDealloc:true)
        var file = url
        var flags = URLResourceValues()
        flags.isExcludedFromBackup = true
        try? file.setResourceValues(flags)
    }
    func append(_ buffer: UnsafePointer<Float>, count: Int) throws {
        if samples.count < count {
            samples = Array(repeating:0,count:count)
            normalized = Array(repeating:0,count:count)
        }
        var scale: Float = 32767
        vDSP_vsmul(buffer,1,&scale,&normalized,1,vDSP_Length(count))
        vDSP_vfix16(normalized,1,&samples,1,vDSP_Length(count))
        try samples.withUnsafeBytes { bytes in
            try handle.write(contentsOf:bytes.prefix(count * 2))
        }
    }
    func close(finalized: Bool) {
        try? handle.close()
        if finalized { try? FileManager.default.removeItem(at:url) }
    }

    // Only the startup path for an interrupted row may enter here. No model,
    // microphone, editor connection or network operation is involved.
    static func restore(_ url: URL) throws -> Double? {
        let input = pcm(url), temporary = pending(url)
        let fm = FileManager.default
        guard fm.fileExists(atPath:input.path) else { return nil }
        let fd = open(input.path,O_RDONLY | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK)
        guard fd >= 0 else { throw CocoaError(.fileReadUnknown) }
        let source = FileHandle(fileDescriptor:fd,closeOnDealloc:true)
        defer { try? source.close() }
        var info = stat()
        guard fstat(fd,&info) == 0, info.st_mode & S_IFMT == S_IFREG,
              info.st_size <= 2 * 24000 * 1800 else { throw CocoaError(.fileReadCorruptFile) }
        let frames = Int(info.st_size) / 2
        if frames == 0 { try fm.removeItem(at:input); return nil }
        let duration = Double(frames) / 24000
        func usable(_ file: URL) -> Bool {
            guard let audio = try? AVAudioFile(forReading:file), audio.length > 0 else { return false }
            return abs(Double(audio.length)/audio.processingFormat.sampleRate - duration) < 0.1
        }
        if fm.fileExists(atPath:temporary.path) { try fm.removeItem(at:temporary) }
        if !usable(url) {
            defer { try? fm.removeItem(at:temporary) }
            try encode(source, frames:frames, to:temporary)
            guard usable(temporary), rename(temporary.path,url.path) == 0 else {
                throw CocoaError(.fileWriteUnknown)
            }
        }
        try fm.removeItem(at:input)
        return duration
    }
    private static func encode(_ source: FileHandle, frames: Int, to destination: URL) throws {
        let output = try encoder(destination)
        guard let buffer = AVAudioPCMBuffer(pcmFormat:output.processingFormat,frameCapacity:8192),
              let data = buffer.floatChannelData?[0] else { throw CocoaError(.fileWriteUnknown) }
        var remaining = frames
        while remaining > 0 {
            let count = min(8192,remaining)
            guard let chunk = try source.read(upToCount:count*2), chunk.count == count*2 else {
                throw CocoaError(.fileReadCorruptFile)
            }
            chunk.withUnsafeBytes { bytes in
                for i in 0..<count {
                    data[i] = Float(bytes.loadUnaligned(fromByteOffset:i*2,as:Int16.self))/32767
                }
            }
            buffer.frameLength = AVAudioFrameCount(count)
            try output.write(from:buffer)
            remaining -= count
        }
    }
}
