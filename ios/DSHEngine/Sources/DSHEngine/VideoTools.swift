import AVFoundation
import Foundation
import UIKit

/// 视频工具：取帧 / 扫描 / 抽音轨（对齐安卓版 video_frame / video_scan / video_audio）。
///
/// 安卓那边一开始也没有这些工具，模型只好去 shell 里找 ffmpeg（没装），
/// 退化成"看标题猜内容"。iOS 更没有 ffmpeg——但 AVFoundation 本来就能做这三件事，
/// 所以这里用系统框架实现，不依赖任何外部二进制。
///
/// 能力边界（和安卓版一致，如实写在工具描述里）：
///  - 能取画面、能让模型看到画面
///  - **听不了音频内容**（没有语音转写），只能把音轨抽出来交给用户
public enum VideoTools {

    public static func all() -> [any Tool] {
        [Frame(), Scan(), Audio()]
    }

    // MARK: - 共用

    /// 把工作区相对路径解析成绝对 URL，并确认是文件。
    static func videoURL(_ ctx: ToolContext, _ rel: String) throws -> URL {
        let url = try ctx.resolve(rel)
        var isDir: ObjCBool = false
        guard FileManager.default.fileExists(atPath: url.path, isDirectory: &isDir), !isDir.boolValue else {
            throw ToolError.failed("找不到视频 \(rel)")
        }
        return url
    }

    /// 帧输出目录：工作区 frames/。
    static func framesDir(_ ctx: ToolContext) throws -> URL {
        let dir = ctx.workspace.appendingPathComponent("frames", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    static func seconds(_ url: URL) async -> Double {
        let asset = AVURLAsset(url: url)
        let d = (try? await asset.load(.duration))?.seconds ?? 0
        return d.isFinite ? max(0, d) : 0
    }

    /// 取一帧（异步 API，包成 async）。
    static func image(_ url: URL, at seconds: Double) async -> UIImage? {
        let asset = AVURLAsset(url: url)
        let gen = AVAssetImageGenerator(asset: asset)
        gen.appliesPreferredTrackTransform = true
        gen.requestedTimeToleranceBefore = .zero
        gen.requestedTimeToleranceAfter = CMTime(seconds: 0.5, preferredTimescale: 600)
        let time = CMTime(seconds: max(0, seconds), preferredTimescale: 600)
        return await withCheckedContinuation { cont in
            gen.generateCGImagesAsynchronously(forTimes: [NSValue(time: time)]) { _, cg, _, _, _ in
                cont.resume(returning: cg.map { UIImage(cgImage: $0) })
            }
        }
    }

    static func writePNG(_ image: UIImage, to url: URL) throws {
        guard let data = image.pngData() else {
            throw ToolError.failed("PNG 编码失败")
        }
        try data.write(to: url)
    }

    /// 便宜的"画面差异"：缩到 16×16 比平均通道差。
    static func signature(_ image: UIImage) -> [UInt8] {
        let side = 16
        var pixels = [UInt8](repeating: 0, count: side * side * 3)
        guard let cg = image.cgImage else { return pixels }
        var raw = [UInt8](repeating: 0, count: side * side * 4)
        let cs = CGColorSpaceCreateDeviceRGB()
        guard let ctx = CGContext(data: &raw, width: side, height: side,
                                  bitsPerComponent: 8, bytesPerRow: side * 4,
                                  space: cs,
                                  bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
            return pixels
        }
        ctx.draw(cg, in: CGRect(x: 0, y: 0, width: side, height: side))
        for i in 0..<(side * side) {
            pixels[i * 3] = raw[i * 4]
            pixels[i * 3 + 1] = raw[i * 4 + 1]
            pixels[i * 3 + 2] = raw[i * 4 + 2]
        }
        return pixels
    }

    static func diff(_ a: [UInt8], _ b: [UInt8]) -> Int {
        guard a.count == b.count else { return 0 }
        var sum = 0
        for i in 0..<a.count {
            sum += abs(Int(a[i]) - Int(b[i]))
        }
        return sum / max(1, a.count)
    }

    // MARK: - video_frame

    struct Frame: Tool {
        let name = "video_frame"
        let description = "从视频里取某一时刻的画面，存成 frames/ 下的 PNG。用系统 AVFoundation，不需要 ffmpeg。注意：iOS 版**还不能把图直接喂给模型**（安卓可以），取到的图要人自己打开看。"
        var parameters: JSONSchema {
            JSONSchema(properties: [
                .init("path", "string", "视频文件路径"),
                .init("at", "number", "第几秒（省略取中间）"),
            ], required: ["path"])
        }

        func run(_ args: JSONValue, in ctx: ToolContext) async throws -> String {
            guard let rel = args["path"]?.stringValue else {
                throw ToolError.badArgument("缺少 path")
            }
            let url = try VideoTools.videoURL(ctx, rel)
            let duration = await VideoTools.seconds(url)
            guard duration > 0 else {
                throw ToolError.failed("读不出时长（这个容器系统可能解不了）")
            }
            let at = Double(args["at"]?.intValue ?? Int(duration / 2))
            guard let image = await VideoTools.image(url, at: at) else {
                throw ToolError.failed("这一帧取不到")
            }
            let dir = try VideoTools.framesDir(ctx)
            let stem = (rel as NSString).lastPathComponent.replacingOccurrences(
                of: "[^A-Za-z0-9._-]", with: "_", options: .regularExpression)
            let out = dir.appendingPathComponent("frame-\(stem)-\(Int(at))s.png")
            try VideoTools.writePNG(image, to: out)
            ctx.audit("video_frame", rel)
            return "视频 \(Int(image.size.width))x\(Int(image.size.height))，时长 \(String(format: "%.1f", duration)) 秒。\n"
                + "取了第 \(String(format: "%.1f", at)) 秒的画面 → frames/\(out.lastPathComponent)\n"
                + "（iOS 版图不进模型上下文，请你打开文件看。）"
        }
    }

    // MARK: - video_scan

    struct Scan: Tool {
        let name = "video_scan"
        let description = "扫一遍视频，挑出画面变化明显的 1–8 帧（廉价镜头切换检测），存成 PNG。同样：图不会进模型上下文（iOS 限制），只是给你看的。"
        var parameters: JSONSchema {
            JSONSchema(properties: [
                .init("path", "string", "视频文件路径"),
                .init("count", "number", "最多几帧（1–8，默认 6）"),
            ], required: ["path"])
        }

        func run(_ args: JSONValue, in ctx: ToolContext) async throws -> String {
            guard let rel = args["path"]?.stringValue else {
                throw ToolError.badArgument("缺少 path")
            }
            let url = try VideoTools.videoURL(ctx, rel)
            let want = min(8, max(1, args["count"]?.intValue ?? 6))
            let duration = await VideoTools.seconds(url)
            guard duration > 0 else {
                throw ToolError.failed("读不出时长（这个容器系统可能解不了）")
            }

            // 粗采样，再按差异挑
            let samples = min(24, max(want * 3, 8))
            var cands: [(Double, UIImage, [UInt8])] = []
            for i in 0..<samples {
                let at = duration * (Double(i) + 0.5) / Double(samples)
                if let img = await VideoTools.image(url, at: at) {
                    cands.append((at, img, VideoTools.signature(img)))
                }
            }
            guard !cands.isEmpty else {
                throw ToolError.failed("一帧都没解出来")
            }

            var scored: [(Int, Int)] = [(0, Int.max)]
            for i in 1..<cands.count {
                scored.append((i, VideoTools.diff(cands[i - 1].2, cands[i].2)))
            }
            let picked = scored.sorted { $0.1 > $1.1 }.prefix(want).map { $0.0 }.sorted()

            let dir = try VideoTools.framesDir(ctx)
            let stem = (rel as NSString).lastPathComponent.replacingOccurrences(
                of: "[^A-Za-z0-9._-]", with: "_", options: .regularExpression)
            var lines: [String] = []
            for i in picked {
                let (at, img, _) = cands[i]
                let out = dir.appendingPathComponent("scan-\(stem)-\(Int(at))s.png")
                try VideoTools.writePNG(img, to: out)
                    lines.append("· \(String(format: "%.1f", at)) 秒 → \(out.lastPathComponent)")
            }
            ctx.audit("video_scan", rel)
            return "扫出 \(picked.count) 帧：\n" + lines.joined(separator: "\n")
                + "\n（iOS 版图不进模型上下文。）"
        }
    }

    // MARK: - video_audio

    struct Audio: Tool {
        let name = "video_audio"
        let description = "把视频里的音轨抽成 .m4a，并报时长。**不能识别语音内容**（iOS 没有语音转写），要听内容得自己听。"
        var parameters: JSONSchema {
            JSONSchema(properties: [
                .init("path", "string", "视频文件路径"),
                .init("out", "string", "输出文件名（默认同名 .m4a）"),
            ], required: ["path"])
        }

        func run(_ args: JSONValue, in ctx: ToolContext) async throws -> String {
            guard let rel = args["path"]?.stringValue else {
                throw ToolError.badArgument("缺少 path")
            }
            let url = try VideoTools.videoURL(ctx, rel)

            // 有没有音轨
            let asset = AVURLAsset(url: url)
            let tracks = (try? await asset.loadTracks(withMediaType: .audio)) ?? []
            guard !tracks.isEmpty else {
                return "这个文件里没有音轨（只有画面）。"
            }

            let outName: String
            if let given = args["out"]?.stringValue, !given.isEmpty {
                outName = given
            } else {
                let base = (rel as NSString).deletingPathExtension
                outName = base + ".m4a"
            }
            let out = try ctx.resolve(outName)
            try? FileManager.default.removeItem(at: out)

            guard let session = AVAssetExportSession(asset: asset,
                                                     presetName: AVAssetExportPresetAppleM4A) else {
                throw ToolError.failed("系统不支持导出 m4a")
            }
            session.outputURL = out
            session.outputFileType = .m4a
            await session.export()

            let duration = await VideoTools.seconds(url)
            ctx.audit("video_audio", rel)
            guard session.status == .completed else {
                throw ToolError.failed("导出失败：\(session.error?.localizedDescription ?? "未知原因")")
            }
            return "音轨已抽出 → \(outName)\n时长 \(String(format: "%.1f", duration)) 秒。\n"
                + "注意：我听不了音频内容（没有语音转写），只能把音轨交给你自己听。"
        }
    }
}
