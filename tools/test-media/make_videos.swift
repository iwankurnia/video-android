// Makes synthetic test videos (moving colour scene + a soft tone) for the Video app on the emulator:
// wide and upright clips in several folders, plus a longer one for resume and seeking.
//
//     swift tools/test-media/make_videos.swift test-media/out
//
// H.264 + AAC in .mp4, 30 fps. No real footage, nothing downloaded.
import AVFoundation
import CoreGraphics
import Foundation

func makeVideo(url: URL, seconds: Int, hue: CGFloat, size: CGSize = CGSize(width: 1280, height: 720)) throws {
    try? FileManager.default.removeItem(at: url)
    let writer = try AVAssetWriter(outputURL: url, fileType: .mp4)
    let video = AVAssetWriterInput(mediaType: .video, outputSettings: [
        AVVideoCodecKey: AVVideoCodecType.h264,
        AVVideoWidthKey: Int(size.width),
        AVVideoHeightKey: Int(size.height),
    ])
    let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: video, sourcePixelBufferAttributes: [
        kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32ARGB,
        kCVPixelBufferWidthKey as String: Int(size.width),
        kCVPixelBufferHeightKey as String: Int(size.height),
    ])
    let audio = AVAssetWriterInput(mediaType: .audio, outputSettings: [
        AVFormatIDKey: kAudioFormatMPEG4AAC,
        AVSampleRateKey: 44100,
        AVNumberOfChannelsKey: 1,
        AVEncoderBitRateKey: 96000,
    ])
    writer.add(video)
    writer.add(audio)
    writer.startWriting()
    writer.startSession(atSourceTime: .zero)

    let fps = 30
    // Audio setup: a quiet 440 Hz tone, written interleaved with the frames (the writer stalls if
    // one track runs far ahead of the other).
    let rate = 44100.0
    var format = AudioStreamBasicDescription(mSampleRate: rate, mFormatID: kAudioFormatLinearPCM,
                                             mFormatFlags: kAudioFormatFlagIsSignedInteger | kAudioFormatFlagIsPacked,
                                             mBytesPerPacket: 2, mFramesPerPacket: 1, mBytesPerFrame: 2, mChannelsPerFrame: 1,
                                             mBitsPerChannel: 16, mReserved: 0)
    var desc: CMAudioFormatDescription?
    CMAudioFormatDescriptionCreate(allocator: nil, asbd: &format, layoutSize: 0, layout: nil, magicCookieSize: 0,
                                   magicCookie: nil, extensions: nil, formatDescriptionOut: &desc)
    let totalSamples = Int(rate) * seconds
    var written = 0
    func appendAudio(upTo target: Int) {
        while written < min(target, totalSamples) {
            let n = min(1024, min(target, totalSamples) - written)
            var samples = [Int16](repeating: 0, count: n)
            for i in 0..<n { samples[i] = Int16(3000 * sin(2 * Double.pi * 440 * Double(written + i) / rate)) }
            var block: CMBlockBuffer?
            CMBlockBufferCreateWithMemoryBlock(allocator: nil, memoryBlock: nil, blockLength: n * 2, blockAllocator: nil,
                                               customBlockSource: nil, offsetToData: 0, dataLength: n * 2, flags: 0, blockBufferOut: &block)
            samples.withUnsafeBytes { _ = CMBlockBufferReplaceDataBytes(with: $0.baseAddress!, blockBuffer: block!, offsetIntoDestination: 0, dataLength: n * 2) }
            var sample: CMSampleBuffer?
            CMAudioSampleBufferCreateReadyWithPacketDescriptions(allocator: nil, dataBuffer: block!, formatDescription: desc!,
                                                                 sampleCount: n, presentationTimeStamp: CMTime(value: CMTimeValue(written), timescale: CMTimeScale(rate)),
                                                                 packetDescriptions: nil, sampleBufferOut: &sample)
            audio.append(sample!)
            written += n
        }
    }

    // Each input pulls data on its own queue when the writer is ready, so neither track can block
    // the other.
    var frame = 0
    let frames = seconds * fps
    let group = DispatchGroup()
    group.enter()
    video.requestMediaDataWhenReady(on: DispatchQueue(label: "video")) {
        while video.isReadyForMoreMediaData {
            if frame >= frames { video.markAsFinished(); group.leave(); return }
            var pb: CVPixelBuffer?
            CVPixelBufferPoolCreatePixelBuffer(nil, adaptor.pixelBufferPool!, &pb)
            guard let buffer = pb else { continue }
            CVPixelBufferLockBaseAddress(buffer, [])
            let ctx = CGContext(data: CVPixelBufferGetBaseAddress(buffer), width: Int(size.width), height: Int(size.height),
                                bitsPerComponent: 8, bytesPerRow: CVPixelBufferGetBytesPerRow(buffer),
                                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue)!
            let t = CGFloat(frame) / CGFloat(frames)
            let top = CGColor(red: 0.95, green: 0.6 + 0.3 * t, blue: 0.4 * hue, alpha: 1)
            let bottom = CGColor(red: 0.15, green: 0.25, blue: 0.35 + 0.4 * hue, alpha: 1)
            let gradient = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: [top, bottom] as CFArray, locations: [0, 1])!
            ctx.drawLinearGradient(gradient, start: CGPoint(x: 0, y: size.height), end: CGPoint(x: 0, y: 0), options: [])
            let r: CGFloat = 70
            let x = size.width * (0.15 + 0.7 * t)
            ctx.setFillColor(CGColor(red: 1, green: 0.95, blue: 0.8, alpha: 1))
            ctx.fillEllipse(in: CGRect(x: x - r, y: size.height * 0.6 - r, width: 2 * r, height: 2 * r))
            // A square per elapsed second, so trimming is easy to check by eye.
            let second = frame / fps
            ctx.setFillColor(CGColor(red: 1, green: 1, blue: 1, alpha: 0.85))
            for s in 0...second { ctx.fill(CGRect(x: 40 + s * 36, y: 40, width: 26, height: 26)) }
            CVPixelBufferUnlockBaseAddress(buffer, [])
            adaptor.append(buffer, withPresentationTime: CMTime(value: CMTimeValue(frame), timescale: CMTimeScale(fps)))
            frame += 1
        }
    }
    group.enter()
    audio.requestMediaDataWhenReady(on: DispatchQueue(label: "audio")) {
        while audio.isReadyForMoreMediaData {
            if written >= totalSamples { audio.markAsFinished(); group.leave(); return }
            appendAudio(upTo: written + 1024)
        }
    }
    group.wait()

    let done = DispatchSemaphore(value: 0)
    writer.finishWriting { done.signal() }
    done.wait()
    if writer.status != .completed { throw writer.error ?? NSError(domain: "video", code: 1) }
}

let root = URL(fileURLWithPath: CommandLine.arguments.count > 1 ? CommandLine.arguments[1] : "test-media/out")
let wide = CGSize(width: 1280, height: 720), upright = CGSize(width: 720, height: 1280)
// (folder, file, seconds, hue, size)
let clips: [(String, String, Int, CGFloat, CGSize)] = [
    ("DCIM/Camera", "VID_20261130_074200.mp4", 14, 0.3, upright),
    ("DCIM/Camera", "VID_20261128_171500.mp4", 20, 0.2, wide),
    ("DCIM/Camera", "VID_20261114_053000.mp4", 9, 0.8, wide),
    ("Movies", "Harbour Lights Live at the Pier.mp4", 150, 0.5, wide),
    ("Movies", "Diving at Menjangan.mp4", 90, 0.9, wide),
    ("Download", "Monsoon Static official video.mp4", 30, 0.6, wide),
    ("Movies/Screen recordings", "Screen recording 2026-11-29 21.14.mp4", 8, 0.1, upright),
    ("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video", "VID-20261124-WA0031.mp4", 7, 0.7, upright),
]
for (folder, name, seconds, hue, size) in clips {
    let dir = root.appendingPathComponent(folder)
    try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    try makeVideo(url: dir.appendingPathComponent(name), seconds: seconds, hue: hue, size: size)
    print("wrote \(folder)/\(name)")
}
