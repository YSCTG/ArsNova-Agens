import Foundation
import UIKit

/// 文档转 PDF —— 用系统 UIGraphicsPDFRenderer，不需要任何外部工具。
///
/// 对齐安卓版 `office_pdf`：docx / xlsx 画成 PDF。
/// 安卓那边是"先把文档渲染成位图再切页"，得到**图片式 PDF**；
/// iOS 这边用 CoreText 真画文字和表格，所以是**矢量 PDF**——能选字、能搜。
///
/// 边界：只做 docx / xlsx 的正文与表格，不管页眉页脚、图片、合并单元格的复杂排版；
/// 版式是"能读、能打印"的水平，不是 Office 的还原度。
public enum OfficePdf {

    public static func all() -> [any Tool] {
        [Convert()]
    }

    // MARK: - 版面参数

    private static let pageW: CGFloat = 595   // A4 @72dpi
    private static let pageH: CGFloat = 842
    private static let margin: CGFloat = 48
    private static let bodyFont = UIFont.systemFont(ofSize: 11)
    private static let titleFont = UIFont.boldSystemFont(ofSize: 18)
    private static let monoFont = UIFont.monospacedSystemFont(ofSize: 9, weight: .regular)

    /// 一行要画的内容（draw 之前先排版，才知道要不要换页）。
    private struct Line {
        let text: String
        let font: UIFont
        let indent: CGFloat
        let spaceBefore: CGFloat
    }

    struct Convert: Tool {
        let name = "office_pdf"
        let description = "把 docx / xlsx 转成 PDF（矢量，可选中文字）。纯本地，不用 LibreOffice。"
        var parameters: JSONSchema {
            JSONSchema(properties: [
                .init("path", "string", "docx / xlsx 路径"),
                .init("out", "string", "输出 PDF 路径（默认同名 .pdf）"),
            ], required: ["path"])
        }

        func run(_ args: JSONValue, in ctx: ToolContext) async throws -> String {
            guard let rel = args["path"]?.stringValue else {
                throw ToolError.badArgument("缺少 path")
            }
            let src = try ctx.resolve(rel)
            guard let data = try? Data(contentsOf: src) else {
                throw ToolError.failed("读不到 \(rel)")
            }

            let lower = rel.lowercased()
            var title = (rel as NSString).lastPathComponent
            var lines: [Line] = []

            if lower.hasSuffix(".docx") {
                let (t, body) = try parseDocx(data)
                title = t.isEmpty ? title : t
                lines = body
            } else if lower.hasSuffix(".xlsx") {
                let (t, body) = try parseXlsx(data)
                title = t.isEmpty ? title : t
                lines = body
            } else {
                throw ToolError.badArgument("只支持 docx / xlsx")
            }

            let outName: String
            if let given = args["out"]?.stringValue, !given.isEmpty {
                outName = given
            } else {
                outName = (rel as NSString).deletingPathExtension + ".pdf"
            }
            let out = try ctx.resolve(outName)

            let pages = try render(title: title, lines: lines, to: out)
            ctx.audit("office_pdf", rel)
            let attrs = try? FileManager.default.attributesOfItem(atPath: out.path)
            let bytes = (attrs?[.size] as? NSNumber)?.intValue ?? 0
            return "已生成 \(outName)（\(pages) 页，\(bytes / 1024) KB）。这是矢量 PDF，文字可选中。"
        }
    }

    // MARK: - 渲染

    private static func render(title: String, lines: [Line], to out: URL) throws -> Int {
        let bounds = CGRect(x: 0, y: 0, width: pageW, height: pageH)
        let renderer = UIGraphicsPDFRenderer(bounds: bounds, format: {
            let f = UIGraphicsPDFRendererFormat()
            f.documentInfo = [kCGPDFContextTitle as String: title]
            return f
        }())

        var pageCount = 0
        try renderer.writePDF(to: out) { ctx in
            var y = margin
            func newPage() {
                ctx.beginPage()
                pageCount += 1
                y = margin
            }
            newPage()

            // 标题
            let titleAttrs: [NSAttributedString.Key: Any] = [.font: titleFont]
            let th = title.size(withAttributes: titleAttrs).height
            title.draw(at: CGPoint(x: margin, y: y), withAttributes: titleAttrs)
            y += th + 16

            let usable = pageW - margin * 2
            for line in lines {
                let attrs: [NSAttributedString.Key: Any] = [.font: line.font]
                y += line.spaceBefore
                // 长行折行
                let words = line.text.isEmpty ? [" "] : splitByWidth(line.text, font: line.font, width: usable - line.indent)
                for w in words {
                    let h = w.size(withAttributes: attrs).height + 2
                    if y + h > pageH - margin {
                        newPage()
                    }
                    w.draw(at: CGPoint(x: margin + line.indent, y: y), withAttributes: attrs)
                    y += h
                }
            }
        }
        return max(1, pageCount)
    }

    /// 按宽度断行（中文没有空格，用逐字累加）。
    private static func splitByWidth(_ text: String, font: UIFont, width: CGFloat) -> [String] {
        var out: [String] = []
        var current = ""
        for ch in text {
            let candidate = current + String(ch)
            if candidate.size(withAttributes: [.font: font]).width > width, !current.isEmpty {
                out.append(current)
                current = String(ch)
            } else {
                current = candidate
            }
        }
        if !current.isEmpty { out.append(current) }
        return out
    }

    // MARK: - docx

    private static func parseDocx(_ data: Data) throws -> (String, [Line]) {
        let zip = ZipReader(data: data)
        guard let doc = zip.read("word/document.xml") else {
            throw ToolError.failed("docx 里没有 word/document.xml")
        }
        let xml = String(decoding: doc, as: UTF8.self)
        var title = ""
        var lines: [Line] = []

        // <w:p> … </w:p> 里抓 <w:t>…</w:t>；带 pStyle 的当标题
        let paras = xml.components(separatedBy: "<w:p ")
        for (i, para) in paras.enumerated() where i > 0 {
            var text = ""
            var pos = para.startIndex
            while let a = para.range(of: "<w:t", range: pos..<para.endIndex),
                  let gt = para.range(of: ">", range: a.upperBound..<para.endIndex),
                  let close = para.range(of: "</w:t>", range: gt.upperBound..<para.endIndex) {
                text += String(para[gt.upperBound..<close.lowerBound])
                pos = close.upperBound
            }
            text = decodeEntities(text)
            guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { continue }
            let isHeading = para.contains("w:val=\"Heading") || para.contains("w:pStyle")
            if title.isEmpty && isHeading {
                title = text
                continue
            }
            lines.append(Line(text: text,
                              font: isHeading ? UIFont.boldSystemFont(ofSize: 13) : bodyFont,
                              indent: 0,
                              spaceBefore: isHeading ? 10 : 4))
        }
        return (title, lines)
    }

    // MARK: - xlsx

    private static func parseXlsx(_ data: Data) throws -> (String, [Line]) {
        let zip = ZipReader(data: data)
        var shared: [String] = []
        if let sst = zip.read("xl/sharedStrings.xml") {
            let xml = String(decoding: sst, as: UTF8.self)
            var pos = xml.startIndex
            while let a = xml.range(of: "<t", range: pos..<xml.endIndex),
                  let gt = xml.range(of: ">", range: a.upperBound..<xml.endIndex),
                  let close = xml.range(of: "</t>", range: gt.upperBound..<xml.endIndex) {
                shared.append(decodeEntities(String(xml[gt.upperBound..<close.lowerBound])))
                pos = close.upperBound
            }
        }

        // 第一张表
        let sheetNames = zip.entries().map(\.name).filter { $0.hasPrefix("xl/worksheets/sheet") }.sorted()
        guard let sheetKey = sheetNames.first, let sheetData = zip.read(sheetKey) else {
            throw ToolError.failed("xlsx 里没有工作表")
        }
        let xml = String(decoding: sheetData, as: UTF8.self)
        var lines: [Line] = []
        var pos = xml.startIndex
        while let r = xml.range(of: "<row", range: pos..<xml.endIndex),
              let close = xml.range(of: "</row>", range: r.upperBound..<xml.endIndex) {
            let rowXml = String(xml[r.upperBound..<close.lowerBound])
            var cells: [String] = []
            var cpos = rowXml.startIndex
            while let c = rowXml.range(of: "<c ", range: cpos..<rowXml.endIndex),
                  let cend = rowXml.range(of: "</c>", range: c.upperBound..<rowXml.endIndex) {
                let one = String(rowXml[c.upperBound..<cend.lowerBound])
                var value = ""
                if let v = one.range(of: "<v>"), let ve = one.range(of: "</v>", range: v.upperBound..<one.endIndex) {
                    value = String(one[v.upperBound..<ve.lowerBound])
                }
                if one.contains("t=\"s\""), let idx = Int(value), idx >= 0, idx < shared.count {
                    value = shared[idx]
                }
                cells.append(decodeEntities(value))
                cpos = cend.upperBound
            }
            if !cells.isEmpty {
                lines.append(Line(text: cells.joined(separator: "  |  "),
                                  font: monoFont, indent: 0, spaceBefore: 2))
            }
            pos = close.upperBound
        }
        let title = (sheetKey as NSString).lastPathComponent
        return (title, lines)
    }

    private static func decodeEntities(_ s: String) -> String {
        s.replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&apos;", with: "'")
            .replacingOccurrences(of: "&amp;", with: "&")
    }
}
