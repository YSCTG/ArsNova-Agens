import Foundation

/// 富文本 docx 生成器（iOS 版）。
///
/// 对齐 Android 的 `DocxRich`：同样的规格、同样的 XML。
/// 那些坑是 Android 版在真机上逐个渲染验证出来的，这里只是把结论照搬：
///
///   · 页眉页脚的根元素是 `w:hdr` / `w:ftr`，写成 `w:header` 会被 Word 和
///     LibreOffice 整块忽略；
///   · `sectPr` 里顺序必须是 headerReference → pgSz → pgMar → cols → titlePg，
///     顺序错阅读器会丢弃整段；
///   · 段落间距单位是 pt，默认值不能写成 twip 的数量级（曾多出 120pt 空白）；
///   · 并排图不给宽度时按原始像素铺开，会挤成一团——默认按栏宽算。
///
/// 规格（office_write 的 spec.doc）：
/// ```
/// {"page":{"size":"A4","margin":[2,2,2,2]},
///  "header":"内部资料", "footer":{"pageNumber":true,"text":"DSH Native"},
///  "styles":{"title":{...},"h1":{...},"body":{...}},
///  "blocks":[{"style":"h1","text":"一、数据"},
///            {"p":{"runs":[{"t":"金额 "},{"t":"12800","bold":true}]},"align":"both"},
///            {"table":{"widths":[0.4,0.3,0.3],"header":true,"rows":[[...]]}},
///            {"list":{"type":"number","items":["a","b"]}},
///            {"image":{"path":"out/a.png","width":7,"caption":"图 1"}},
///            {"images":{"cols":2,"items":[...],"captions":[...]}},
///            {"divider":true},{"pagebreak":true}]}
/// ```
public enum RichDocx {

    // MARK: - 常量

    private static let a4W = 11906
    private static let a4H = 16838
    private static let emuPerCm = 360000.0

    // MARK: - 入口

    /// 生成 docx 字节。`baseDir` 用来解析图片的相对路径。
    public static func build(doc: JSONValue, baseDir: URL) -> Data {
        var zip = ZipWriter()
        var media = Media()
        var extras = Extras()

        let page = doc["page"]
        let styles = doc["styles"]
        let headerText = doc["header"]?.stringValue ?? ""
        let hasHeader = !headerText.isEmpty
        let footer = doc["footer"]
        let hasFooter = footer != nil
        let firstHeader = doc["headerFirst"]?["text"]?.stringValue ?? ""
        let hasFirstHeader = doc["headerFirst"] != nil
        let columns = doc["columns"]?.intValue ?? 1

        let bodyXML = body(doc, styles: styles, media: &media, extras: &extras, baseDir: baseDir)

        let documentXML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>\
        <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" \
        xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" \
        xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" \
        xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" \
        xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture">\
        <w:body>\(bodyXML)\(sectPr(page: page, hasHeader: hasHeader, hasFooter: hasFooter,
                                    titlePage: hasFirstHeader, columns: columns))</w:body></w:document>
        """

        zip.add("[Content_Types].xml", contentTypes(hasHeader: hasHeader, hasFooter: hasFooter, media: media))
        zip.add("_rels/.rels", XML.rootRels(target: "word/document.xml"))
        zip.add("word/document.xml", documentXML)
        zip.add("word/styles.xml", stylesXML(styles))
        zip.add("word/numbering.xml", numberingXML())
        zip.add("word/_rels/document.xml.rels",
                documentRels(hasHeader: hasHeader, hasFooter: hasFooter,
                             media: media, extras: extras, hasFirstHeader: hasFirstHeader))
        if hasHeader { zip.add("word/header1.xml", headerXML(headerText)) }
        if hasFirstHeader { zip.add("word/header2.xml", headerXML(firstHeader)) }
        if hasFooter { zip.add("word/footer1.xml", footerXML(footer)) }
        if !extras.footnotes.isEmpty {
            zip.add("word/footnotes.xml", footnotesXML(extras.footnotes))
        }
        for entry in media.entries {
            zip.add("word/media/\(entry.name)", entry.bytes)
        }
        return zip.finish()
    }

    // MARK: - 收集器

    struct MediaEntry {
        let name: String
        let bytes: Data
        let rid: String
        let ext: String
    }

    struct Media {
        var entries: [MediaEntry] = []
        var pictureID = 1

        mutating func add(_ path: String, baseDir: URL) throws -> MediaEntry {
            let url = path.hasPrefix("/") ? URL(fileURLWithPath: path)
                                          : baseDir.appendingPathComponent(path)
            guard let data = try? Data(contentsOf: url) else {
                throw NSError(domain: "RichDocx", code: 1,
                              userInfo: [NSLocalizedDescriptionKey: "找不到图片：\(url.path)"])
            }
            let ext = (url.path as NSString).pathExtension.lowercased()
            let index = entries.count + 1
            let entry = MediaEntry(name: "image\(index).\(ext.isEmpty ? "png" : ext)",
                                   bytes: data,
                                   rid: "rIdImg\(index)",
                                   ext: ext.isEmpty ? "png" : ext)
            entries.append(entry)
            return entry
        }
    }

    struct Link { let rid: String; let url: String }

    struct Extras {
        var links: [Link] = []
        var footnotes: [String] = []

        mutating func addLink(_ url: String) -> String {
            if let hit = links.first(where: { $0.url == url }) { return hit.rid }
            let rid = "rIdL\(links.count + 1)"
            links.append(Link(rid: rid, url: url))
            return rid
        }

        mutating func addFootnote(_ text: String) -> Int {
            footnotes.append(text)
            return footnotes.count
        }
    }

    // MARK: - 正文

    static func body(_ doc: JSONValue, styles: JSONValue?, media: inout Media,
                     extras: inout Extras, baseDir: URL) -> String {
        guard case .array(let blocks)? = doc["blocks"] else { return "" }
        var out = ""
        for block in blocks {
            if let spec = block["table"] {
                out += table(spec)
            } else if let spec = block["list"] {
                out += list(spec, styles: styles, extras: &extras)
            } else if let spec = block["image"] {
                out += image(spec, media: &media, baseDir: baseDir)
                let caption = spec["caption"]?.stringValue ?? ""
                if !caption.isEmpty { out += captionParagraph(caption) }
            } else if let spec = block["images"] {
                out += imageGrid(spec, media: &media, baseDir: baseDir)
            } else if block["divider"]?.boolValue == true {
                out += """
                <w:p><w:pPr><w:pBdr><w:bottom w:val="single" w:sz="4" w:space="1" \
                w:color="D8D8D8"/></w:pBdr><w:spacing w:before="6" w:after="10"/></w:pPr></w:p>
                """
            } else if block["pagebreak"]?.boolValue == true {
                out += "<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>"
            } else {
                out += paragraph(block, styles: styles, numID: -1, extras: &extras)
            }
        }
        return out
    }

    static func paragraph(_ block: JSONValue, styles: JSONValue?, numID: Int,
                          extras: inout Extras) -> String {
        // {"p":{...}, "align":...} 与扁平写法都认
        let src = block["p"] ?? block
        let styleName = src["style"]?.stringValue ?? ""
        let style = styleDef(styles, name: styleName)

        var pPr = "<w:pPr>"
        if let style, let id = style["id"]?.stringValue {
            pPr += "<w:pStyle w:val=\"\(id)\"/>"
        }
        if numID >= 0 {
            pPr += "<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"\(numID)\"/></w:numPr>"
        }
        let align = src["align"]?.stringValue ?? style?["align"]?.stringValue ?? ""
        if !align.isEmpty { pPr += "<w:jc w:val=\"\(jc(align))\"/>" }

        let before = src["before"]?.intValue ?? style?["before"]?.intValue ?? 0
        let after = src["after"]?.intValue ?? style?["after"]?.intValue ?? 10
        let line = src["line"]?.doubleValue ?? style?["line"]?.doubleValue ?? 1.35
        pPr += "<w:spacing w:before=\"\(pt2twip(before))\" w:after=\"\(pt2twip(after))\" "
        pPr += "w:line=\"\(Int((line * 240).rounded()))\" w:lineRule=\"auto\"/>"

        let indent = src["indent"]?.intValue ?? 0
        let firstLine = src["firstLine"]?.intValue ?? 0
        if indent != 0 || firstLine != 0 {
            pPr += "<w:ind"
            if indent != 0 { pPr += " w:left=\"\(pt2twip(indent))\"" }
            if firstLine != 0 { pPr += " w:firstLine=\"\(pt2twip(firstLine))\"" }
            pPr += "/>"
        }
        pPr += "</w:pPr>"

        var runs = ""
        if case .array(let list)? = src["runs"] {
            for r in list { runs += runExt(r, style: style, extras: &extras) }
        } else {
            runs += runExt(src, style: style, extras: &extras)
        }
        return "<w:p>\(pPr)\(runs)</w:p>"
    }

    static func list(_ spec: JSONValue, styles: JSONValue?, extras: inout Extras) -> String {
        let numbered = (spec["type"]?.stringValue ?? "bullet") == "number"
        let numID = numbered ? 2 : 1
        guard case .array(let items)? = spec["items"] else { return "" }
        var out = ""
        for item in items {
            var block = JSONValue.object([:])
            if case .object = item {
                block = .object(["p": item, "style": .string(spec["style"]?.stringValue ?? "body")])
            } else {
                block = .object(["text": .string(item.stringValue ?? ""),
                                 "style": .string(spec["style"]?.stringValue ?? "body")])
            }
            out += paragraph(block, styles: styles, numID: numID, extras: &extras)
        }
        return out
    }

    /// 一个 run：纯文本 / 带格式 / 超链接 / 脚注。
    static func runExt(_ r: JSONValue, style: JSONValue?, extras: inout Extras) -> String {
        // 纯文本块用 text，runs 里用 t —— 两种都认，漏一个就会整段文字消失
        let text = r["t"]?.stringValue ?? r["text"]?.stringValue ?? ""
        let link = r["link"]?.stringValue ?? ""
        let note = r["footnote"]?.stringValue ?? ""

        if !note.isEmpty {
            let id = extras.addFootnote(note)
            return run(text, spec: r, style: style)
                + "<w:r><w:rPr><w:vertAlign w:val=\"superscript\"/></w:rPr>"
                + "<w:footnoteReference w:id=\"\(id)\"/></w:r>"
        }
        if !link.isEmpty {
            let rid = extras.addLink(link)
            var inner = run(text, spec: r, style: style)
            if (r["color"]?.stringValue ?? "").isEmpty {
                inner = inner.replacingOccurrences(
                    of: "<w:rPr>",
                    with: "<w:rPr><w:color w:val=\"2F6FBF\"/><w:u w:val=\"single\"/>")
            }
            return "<w:hyperlink r:id=\"\(rid)\">\(inner)</w:hyperlink>"
        }
        return run(text, spec: r, style: style)
    }

    static func run(_ text: String, spec: JSONValue, style: JSONValue?) -> String {
        let bold = spec["bold"]?.boolValue ?? style?["bold"]?.boolValue ?? false
        let italic = spec["italic"]?.boolValue ?? false
        let underline = spec["underline"]?.boolValue ?? false
        let size = spec["size"]?.intValue ?? style?["size"]?.intValue ?? 11
        let color = hexColor(spec["color"]?.stringValue ?? style?["color"]?.stringValue ?? "")
        let font = spec["font"]?.stringValue ?? style?["font"]?.stringValue ?? ""

        var rPr = "<w:rPr>"
        if bold { rPr += "<w:b/>" }
        if italic { rPr += "<w:i/>" }
        if underline { rPr += "<w:u w:val=\"single\"/>" }
        if !font.isEmpty {
            let f = XML.escape(font)
            rPr += "<w:rFonts w:ascii=\"\(f)\" w:hAnsi=\"\(f)\" w:eastAsia=\"\(f)\"/>"
        }
        rPr += "<w:sz w:val=\"\(size * 2)\"/><w:szCs w:val=\"\(size * 2)\"/>"
        if !color.isEmpty { rPr += "<w:color w:val=\"\(color)\"/>" }
        rPr += "</w:rPr>"

        // 换行拆成 <w:br/>：Word 里软换行必须这样写，直接塞 \n 不会断行
        let escaped = XML.escape(text)
            .replacingOccurrences(of: "\n",
                                  with: "</w:t></w:r><w:r><w:br/></w:r><w:r><w:t xml:space=\"preserve\">")
        return "<w:r>\(rPr)<w:t xml:space=\"preserve\">\(escaped)</w:t></w:r>"
    }

    // MARK: - 表格

    static func table(_ spec: JSONValue) -> String {
        guard case .array(let rows)? = spec["rows"], !rows.isEmpty else { return "" }
        let header = spec["header"]?.boolValue ?? true
        let zebra = spec["zebra"]?.boolValue ?? false
        let size = spec["size"]?.intValue ?? 10
        let headerFill = nonEmpty(hexColor(spec["headerFill"]?.stringValue ?? ""), fallback: "F2F3F5")
        let zebraFill = nonEmpty(hexColor(spec["zebraFill"]?.stringValue ?? ""), fallback: "FAFAFB")
        let border = nonEmpty(hexColor(spec["border"]?.stringValue ?? ""), fallback: "BFC4C9")

        var cols = 0
        for row in rows {
            if case .array(let cells) = row { cols = max(cols, cells.count) }
        }
        guard cols > 0 else { return "" }

        let totalW = a4W - 2268
        // widths 是数组（[0.4, 0.3, 0.3]），不是字典——按下标取，缺省平均分
        var widthValues: [Double] = []
        if case .array(let arr)? = spec["widths"] {
            widthValues = arr.map { $0.doubleValue ?? (1.0 / Double(cols)) }
        }
        var colW: [Int] = []
        for i in 0..<cols {
            let pct = i < widthValues.count ? widthValues[i] : 1.0 / Double(cols)
            colW.append(Int((Double(totalW) * pct).rounded()))
        }

        var out = "<w:tbl><w:tblPr><w:tblW w:w=\"\(totalW)\" w:type=\"dxa\"/><w:tblBorders>"
        for edge in ["top", "left", "bottom", "right", "insideH", "insideV"] {
            out += "<w:\(edge) w:val=\"single\" w:sz=\"4\" w:color=\"\(border)\"/>"
        }
        out += "</w:tblBorders><w:tblCellMar>"
        out += "<w:top w:w=\"60\" w:type=\"dxa\"/><w:left w:w=\"90\" w:type=\"dxa\"/>"
        out += "<w:bottom w:w=\"60\" w:type=\"dxa\"/><w:right w:w=\"90\" w:type=\"dxa\"/>"
        out += "</w:tblCellMar></w:tblPr><w:tblGrid>"
        for w in colW { out += "<w:gridCol w:w=\"\(w)\"/>" }
        out += "</w:tblGrid>"

        var alignValues: [String] = []
        if case .array(let arr)? = spec["aligns"] {
            alignValues = arr.map { $0.stringValue ?? "" }
        }
        for (i, row) in rows.enumerated() {
            guard case .array(let cells) = row else { continue }
            let isHead = header && i == 0
            let zebraRow = zebra && !isHead && ((i - (header ? 1 : 0)) % 2 == 1)
            out += "<w:tr>"
            // 表头跨页重复
            if isHead { out += "<w:trPr><w:tblHeader/></w:trPr>" }
            for c in 0..<cols {
                let value = c < cells.count ? (cells[c].stringValue ?? "") : ""
                out += "<w:tc><w:tcPr><w:tcW w:w=\"\(colW[c])\" w:type=\"dxa\"/>"
                if isHead {
                    out += "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"\(headerFill)\"/>"
                } else if zebraRow {
                    out += "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"\(zebraFill)\"/>"
                }
                out += "</w:tcPr>"
                let colAlign = c < alignValues.count ? alignValues[c] : ""
                out += "<w:p><w:pPr>"
                if !colAlign.isEmpty { out += "<w:jc w:val=\"\(jc(colAlign))\"/>" }
                out += "<w:spacing w:before=\"1\" w:after=\"1\" w:line=\"264\" w:lineRule=\"auto\"/>"
                out += "</w:pPr>"
                out += run(value, spec: .object(["bold": .bool(isHead), "size": .number(Double(size))]),
                           style: nil)
                out += "</w:p></w:tc>"
            }
            out += "</w:tr>"
        }
        out += "</w:tbl><w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"6\"/></w:pPr></w:p>"
        return out
    }

    // MARK: - 图片

    static func captionParagraph(_ text: String) -> String {
        """
        <w:p><w:pPr><w:jc w:val="center"/><w:spacing w:before="2" w:after="10"/></w:pPr>\
        <w:r><w:rPr><w:sz w:val="18"/><w:color w:val="8A8A8E"/></w:rPr>\
        <w:t xml:space="preserve">\(XML.escape(text))</w:t></w:r></w:p>
        """
    }

    static func image(_ spec: JSONValue, media: inout Media, baseDir: URL) -> String {
        let path = spec["path"]?.stringValue ?? ""
        guard !path.isEmpty, let entry = try? media.add(path, baseDir: baseDir) else {
            return "<w:p><w:r><w:t>（图片插入失败）</w:t></w:r></w:p>"
        }
        let pixel = ImageSize.of(entry.bytes)
        let widthCm = spec["width"]?.doubleValue ?? 0
        let cx: Int
        if widthCm > 0 {
            cx = Int((widthCm * emuPerCm).rounded())
        } else {
            cx = pixel.width * 9525          // 96dpi
        }
        let cy = Int((Double(cx) * Double(pixel.height) / Double(max(1, pixel.width))).rounded())
        let id = media.pictureID
        media.pictureID += 1

        let borderColor = hexColor(spec["border"]?.stringValue ?? "")
        let borderXML = borderColor.isEmpty ? "" :
            "<a:ln w=\"12700\"><a:solidFill><a:srgbClr val=\"\(borderColor)\"/></a:solidFill></a:ln>"
        let align = spec["align"]?.stringValue ?? "center"

        return """
        <w:p><w:pPr><w:jc w:val="\(jc(align))"/><w:spacing w:before="\(pt2twip(spec["before"]?.intValue ?? 6))" \
        w:after="\(pt2twip(spec["after"]?.intValue ?? 10))"/></w:pPr>\
        <w:r><w:drawing><wp:inline distT="0" distB="0" distL="0" distR="0">\
        <wp:extent cx="\(cx)" cy="\(cy)"/><wp:docPr id="\(id)" name="Picture \(id)"/>\
        <a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture">\
        <pic:pic><pic:nvPicPr><pic:cNvPr id="\(id)" name="\(XML.escape(entry.name))"/><pic:cNvPicPr/></pic:nvPicPr>\
        <pic:blipFill><a:blip r:embed="\(entry.rid)"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>\
        <pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="\(cx)" cy="\(cy)"/></a:xfrm>\
        <a:prstGeom prst="rect"><a:avLst/></a:prstGeom>\(borderXML)</pic:spPr></pic:pic>\
        </a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>
        """
    }

    /// 并排图：无边框表格，每格一张图，下面可选一行题注。
    static func imageGrid(_ spec: JSONValue, media: inout Media, baseDir: URL) -> String {
        guard case .array(let items)? = spec["items"], !items.isEmpty else { return "" }
        let cols = max(1, min(4, spec["cols"]?.intValue ?? min(2, items.count)))
        let totalW = a4W - 2268
        let cellW = totalW / cols
        let captions = spec["captions"]

        var out = "<w:tbl><w:tblPr><w:tblW w:w=\"\(totalW)\" w:type=\"dxa\"/><w:tblBorders>"
        for edge in ["top", "left", "bottom", "right", "insideH", "insideV"] {
            out += "<w:\(edge) w:val=\"none\"/>"
        }
        out += "</w:tblBorders><w:tblCellMar>"
        out += "<w:top w:w=\"40\" w:type=\"dxa\"/><w:left w:w=\"110\" w:type=\"dxa\"/>"
        out += "<w:bottom w:w=\"40\" w:type=\"dxa\"/><w:right w:w=\"110\" w:type=\"dxa\"/>"
        out += "</w:tblCellMar></w:tblPr><w:tblGrid>"
        for _ in 0..<cols { out += "<w:gridCol w:w=\"\(cellW)\"/>" }
        out += "</w:tblGrid>"

        var index = 0
        while index < items.count {
            out += "<w:tr>"
            for c in 0..<cols {
                out += "<w:tc><w:tcPr><w:tcW w:w=\"\(cellW)\" w:type=\"dxa\"/></w:tcPr>"
                let itemIndex = index + c
                if itemIndex < items.count, case .object(let dict) = items[itemIndex] {
                    var copy = dict
                    if copy["width"] == nil {
                        // 不给宽度就按栏宽算：用原始像素铺开会超过半页
                        let cellCm = Double(cellW) / 567.0
                        copy["width"] = .number(max(2.0, cellCm - 0.4))
                    }
                    out += image(.object(copy), media: &media, baseDir: baseDir)
                } else {
                    out += "<w:p/>"
                }
                out += "</w:tc>"
            }
            out += "</w:tr>"

            if let captions, case .array(let caps) = captions {
                out += "<w:tr>"
                for c in 0..<cols {
                    let capIndex = index + c
                    let text = capIndex < caps.count ? (caps[capIndex].stringValue ?? "") : ""
                    out += "<w:tc><w:tcPr><w:tcW w:w=\"\(cellW)\" w:type=\"dxa\"/></w:tcPr>"
                    out += "<w:p><w:pPr><w:jc w:val=\"center\"/><w:spacing w:before=\"0\" w:after=\"60\"/></w:pPr>"
                    out += "<w:r><w:rPr><w:sz w:val=\"16\"/><w:color w:val=\"8A8A8E\"/></w:rPr>"
                    out += "<w:t xml:space=\"preserve\">\(XML.escape(text))</w:t></w:r></w:p></w:tc>"
                }
                out += "</w:tr>"
            }
            index += cols
        }
        out += "</w:tbl><w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"6\"/></w:pPr></w:p>"
        return out
    }

    // MARK: - 页面与页眉页脚

    static func sectPr(page: JSONValue?, hasHeader: Bool, hasFooter: Bool,
                       titlePage: Bool, columns: Int) -> String {
        var width = a4W, height = a4H
        var top = 1134, right = 1134, bottom = 1134, left = 1134
        if let page {
            if (page["size"]?.stringValue ?? "A4").uppercased() == "A5" {
                width = 8391; height = 11906
            }
            if case .array(let m)? = page["margin"] {
                let values = m.map { $0.doubleValue ?? 2 }
                if values.count >= 1 { top = cm2twip(values[0]) }
                if values.count >= 2 { right = cm2twip(values[1]) }
                if values.count >= 3 { bottom = cm2twip(values[2]) }
                if values.count >= 4 { left = cm2twip(values[3]) }
            }
        }
        var out = "<w:sectPr>"
        // 顺序有讲究：schema 要求 headerReference → pgSz → pgMar → cols → titlePg
        if hasHeader { out += "<w:headerReference w:type=\"default\" r:id=\"rIdH1\"/>" }
        if titlePage { out += "<w:headerReference w:type=\"first\" r:id=\"rIdH2\"/>" }
        if hasFooter { out += "<w:footerReference w:type=\"default\" r:id=\"rIdF1\"/>" }
        out += "<w:pgSz w:w=\"\(width)\" w:h=\"\(height)\"/>"
        out += "<w:pgMar w:top=\"\(top)\" w:right=\"\(right)\" w:bottom=\"\(bottom)\" "
        out += "w:left=\"\(left)\" w:header=\"567\" w:footer=\"567\" w:gutter=\"0\"/>"
        if columns > 1 { out += "<w:cols w:num=\"\(columns)\" w:space=\"425\"/>" }
        if titlePage { out += "<w:titlePg/>" }
        out += "</w:sectPr>"
        return out
    }

    static func headerXML(_ text: String) -> String {
        wrapPart("""
        <w:p><w:pPr><w:jc w:val="right"/><w:pBdr><w:bottom w:val="single" w:sz="4" w:space="1" \
        w:color="D8D8D8"/></w:pBdr></w:pPr>\
        <w:r><w:rPr><w:sz w:val="18"/><w:color w:val="8A8A8E"/></w:rPr>\
        <w:t xml:space="preserve">\(XML.escape(text))</w:t></w:r></w:p>
        """, root: "hdr")
    }

    static func footerXML(_ footer: JSONValue?) -> String {
        let text = footer?["text"]?.stringValue ?? ""
        let pageNumber = footer?["pageNumber"]?.boolValue ?? true
        var body = "<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr>"
        if !text.isEmpty {
            body += "<w:r><w:rPr><w:sz w:val=\"18\"/><w:color w:val=\"8A8A8E\"/></w:rPr>"
            body += "<w:t xml:space=\"preserve\">\(XML.escape(text))</w:t></w:r>"
            if pageNumber {
                body += "<w:r><w:rPr><w:sz w:val=\"18\"/><w:color w:val=\"8A8A8E\"/></w:rPr>"
                body += "<w:t xml:space=\"preserve\">  ·  </w:t></w:r>"
            }
        }
        if pageNumber {
            body += "<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r>"
            body += "<w:r><w:instrText xml:space=\"preserve\"> PAGE </w:instrText></w:r>"
            body += "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>"
            body += "<w:r><w:rPr><w:sz w:val=\"18\"/><w:color w:val=\"8A8A8E\"/></w:rPr><w:t>1</w:t></w:r>"
            body += "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r>"
        }
        body += "</w:p>"
        return wrapPart(body, root: "ftr")
    }

    /// 页眉根元素是 w:hdr，页脚是 w:ftr —— 写成 w:header/w:footer 会被整块忽略。
    static func wrapPart(_ inner: String, root: String) -> String {
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>\
        <w:\(root) xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" \
        xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">\(inner)</w:\(root)>
        """
    }

    // MARK: - 样式与编号

    static func styleDef(_ styles: JSONValue?, name: String) -> JSONValue? {
        guard !name.isEmpty, let styles, let base = styles[name] else { return nil }
        guard case .object(var dict) = base else { return nil }
        dict["id"] = .string(styleID(name))
        return .object(dict)
    }

    static func styleID(_ name: String) -> String {
        switch name {
        case "title": return "Title"
        case "h1": return "Heading1"
        case "h2": return "Heading2"
        case "h3": return "Heading3"
        default: return "BodyText"
        }
    }

    static func stylesXML(_ styles: JSONValue?) -> String {
        var out = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>\
        <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">\
        <w:docDefaults><w:rPrDefault><w:rPr>\
        <w:rFonts w:ascii="Calibri" w:eastAsia="Microsoft YaHei" w:hAnsi="Calibri"/>\
        <w:sz w:val="22"/><w:color w:val="1A1A1A"/></w:rPr></w:rPrDefault>\
        <w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="312" w:lineRule="auto"/>\
        </w:pPr></w:pPrDefault></w:docDefaults>\
        <w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style>
        """
        out += styleEntry(id: "BodyText", name: "Body Text", styles: styles, key: "body",
                          size: 11, bold: false, color: "1A1A1A")
        out += styleEntry(id: "Title", name: "Title", styles: styles, key: "title",
                          size: 24, bold: true, color: "121212")
        out += styleEntry(id: "Heading1", name: "heading 1", styles: styles, key: "h1",
                          size: 18, bold: true, color: "121212")
        out += styleEntry(id: "Heading2", name: "heading 2", styles: styles, key: "h2",
                          size: 14, bold: true, color: "1F2328")
        out += styleEntry(id: "Heading3", name: "heading 3", styles: styles, key: "h3",
                          size: 12, bold: true, color: "2A2F36")
        out += "</w:styles>"
        return out
    }

    static func styleEntry(id: String, name: String, styles: JSONValue?, key: String,
                           size: Int, bold: Bool, color: String) -> String {
        let spec = styles?[key]
        let fontSize = spec?["size"]?.intValue ?? size
        let isBold = spec?["bold"]?.boolValue ?? bold
        let specColor = nonEmpty(hexColor(spec?["color"]?.stringValue ?? ""), fallback: color)
        let font = spec?["font"]?.stringValue ?? ""
        let before = spec?["before"]?.intValue ?? 0
        let after = spec?["after"]?.intValue ?? 10
        let line = spec?["line"]?.doubleValue ?? 1.3

        var out = "<w:style w:type=\"paragraph\" w:styleId=\"\(id)\">"
        out += "<w:name w:val=\"\(name)\"/><w:basedOn w:val=\"Normal\"/>"
        out += "<w:next w:val=\"BodyText\"/><w:qFormat/>"
        out += "<w:pPr><w:spacing w:before=\"\(pt2twip(before))\" w:after=\"\(pt2twip(after))\" "
        out += "w:line=\"\(Int((line * 240).rounded()))\" w:lineRule=\"auto\"/></w:pPr><w:rPr>"
        if isBold { out += "<w:b/>" }
        out += "<w:sz w:val=\"\(fontSize * 2)\"/><w:szCs w:val=\"\(fontSize * 2)\"/>"
        out += "<w:color w:val=\"\(specColor)\"/>"
        if !font.isEmpty {
            let f = XML.escape(font)
            out += "<w:rFonts w:ascii=\"\(f)\" w:hAnsi=\"\(f)\" w:eastAsia=\"\(f)\"/>"
        }
        out += "</w:rPr></w:style>"
        return out
    }

    /// 编号定义：numId 1 = 圆点，numId 2 = 阿拉伯数字。
    static func numberingXML() -> String {
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>\
        <w:numbering xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">\
        <w:abstractNum w:abstractNumId="0"><w:multiLevelType w:val="singleLevel"/>\
        <w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="bullet"/><w:lvlText w:val="•"/>\
        <w:lvlJc w:val="left"/><w:pPr><w:ind w:left="420" w:hanging="240"/></w:pPr></w:lvl>\
        </w:abstractNum>\
        <w:abstractNum w:abstractNumId="1"><w:multiLevelType w:val="singleLevel"/>\
        <w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="decimal"/><w:lvlText w:val="%1."/>\
        <w:lvlJc w:val="left"/><w:pPr><w:ind w:left="420" w:hanging="240"/></w:pPr></w:lvl>\
        </w:abstractNum>\
        <w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num>\
        <w:num w:numId="2"><w:abstractNumId w:val="1"/></w:num></w:numbering>
        """
    }

    /// 脚注部件：分隔符（id -1 / 0）是规范要求，不能省。
    static func footnotesXML(_ notes: [String]) -> String {
        var out = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>\
        <w:footnotes xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">\
        <w:footnote w:type="separator" w:id="-1"><w:p><w:pPr>\
        <w:spacing w:after="0" w:line="240" w:lineRule="auto"/></w:pPr>\
        <w:r><w:separator/></w:r></w:p></w:footnote>\
        <w:footnote w:type="continuationSeparator" w:id="0"><w:p><w:pPr>\
        <w:spacing w:after="0" w:line="240" w:lineRule="auto"/></w:pPr>\
        <w:r><w:continuationSeparator/></w:r></w:p></w:footnote>
        """
        for (i, note) in notes.enumerated() {
            out += "<w:footnote w:id=\"\(i + 1)\"><w:p><w:pPr>"
            out += "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr>"
            out += "<w:r><w:rPr><w:vertAlign w:val=\"superscript\"/></w:rPr><w:footnoteRef/></w:r>"
            out += "<w:r><w:rPr><w:sz w:val=\"18\"/><w:color w:val=\"4A4A4E\"/></w:rPr>"
            out += "<w:t xml:space=\"preserve\"> \(XML.escape(note))</w:t></w:r></w:p></w:footnote>"
        }
        out += "</w:footnotes>"
        return out
    }

    // MARK: - 包结构

    static func contentTypes(hasHeader: Bool, hasFooter: Bool, media: Media) -> String {
        var out = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>\
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">\
        <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>\
        <Default Extension="xml" ContentType="application/xml"/>\
        <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>\
        <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>\
        <Override PartName="/word/numbering.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml"/>\
        <Override PartName="/word/footnotes.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.footnotes+xml"/>
        """
        if hasHeader {
            out += "<Override PartName=\"/word/header1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml\"/>"
        }
        if hasFooter {
            out += "<Override PartName=\"/word/footer1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml\"/>"
        }
        var seen = Set<String>()
        for entry in media.entries where !seen.contains(entry.ext) {
            seen.insert(entry.ext)
            out += "<Default Extension=\"\(entry.ext)\" ContentType=\"image/\(entry.ext)\"/>"
        }
        out += "</Types>"
        return out
    }

    static func documentRels(hasHeader: Bool, hasFooter: Bool, media: Media,
                             extras: Extras, hasFirstHeader: Bool) -> String {
        var out = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>\
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">\
        <Relationship Id="rIdS1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>\
        <Relationship Id="rIdN1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering" Target="numbering.xml"/>
        """
        if hasHeader {
            out += "<Relationship Id=\"rIdH1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/header\" Target=\"header1.xml\"/>"
        }
        if hasFirstHeader {
            out += "<Relationship Id=\"rIdH2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/header\" Target=\"header2.xml\"/>"
        }
        if hasFooter {
            out += "<Relationship Id=\"rIdF1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/footer\" Target=\"footer1.xml\"/>"
        }
        if !extras.footnotes.isEmpty {
            out += "<Relationship Id=\"rIdFn\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/footnotes\" Target=\"footnotes.xml\"/>"
        }
        for link in extras.links {
            out += "<Relationship Id=\"\(link.rid)\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink\" "
            out += "Target=\"\(XML.escape(link.url))\" TargetMode=\"External\"/>"
        }
        for entry in media.entries {
            out += "<Relationship Id=\"\(entry.rid)\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" "
            out += "Target=\"media/\(entry.name)\"/>"
        }
        out += "</Relationships>"
        return out
    }

    // MARK: - 小工具

    static func pt2twip(_ pt: Int) -> Int { pt * 20 }
    static func cm2twip(_ cm: Double) -> Int { Int((cm * 567).rounded()) }

    static func jc(_ align: String) -> String {
        switch align {
        case "center": return "center"
        case "right": return "right"
        case "both", "justify": return "both"
        default: return "left"
        }
    }

    static func hexColor(_ raw: String) -> String {
        var hex = raw.trimmingCharacters(in: .whitespaces)
        if hex.hasPrefix("#") { hex.removeFirst() }
        if hex.count == 8 { hex = String(hex.suffix(6)) }
        return hex.count == 6 ? hex.uppercased() : ""
    }

    static func nonEmpty(_ value: String, fallback: String) -> String {
        value.isEmpty ? fallback : value
    }
}

/// 图片像素尺寸：只读头部几个字节，不依赖 UIKit（引擎包在非 Apple 平台也要能编）。
enum ImageSize {
    static func of(_ data: Data) -> (width: Int, height: Int) {
        if let png = pngSize(data) { return png }
        if let jpeg = jpegSize(data) { return jpeg }
        return (640, 360)
    }

    private static func pngSize(_ data: Data) -> (Int, Int)? {
        // PNG: 8 字节签名 + IHDR（宽高各 4 字节大端）
        guard data.count > 24 else { return nil }
        let signature: [UInt8] = [0x89, 0x50, 0x4E, 0x47]
        guard Array(data.prefix(4)) == signature else { return nil }
        let bytes = [UInt8](data[16..<24])
        let w = bytes[0..<4].reduce(0) { $0 << 8 | Int($1) }
        let h = bytes[4..<8].reduce(0) { $0 << 8 | Int($1) }
        return (max(1, w), max(1, h))
    }

    private static func jpegSize(_ data: Data) -> (Int, Int)? {
        guard data.count > 4, data[0] == 0xFF, data[1] == 0xD8 else { return nil }
        let bytes = [UInt8](data)
        var i = 2
        while i + 9 < bytes.count {
            guard bytes[i] == 0xFF else { i += 1; continue }
            let marker = bytes[i + 1]
            guard marker != 0xD8, marker != 0xD9 else { i += 2; continue }
            let length = Int(bytes[i + 2]) << 8 | Int(bytes[i + 3])
            // SOF0..SOF3 / SOF5..SOF7 / SOF9..SOF11 / SOF13..SOF15 都带尺寸
            let isSOF = (marker >= 0xC0 && marker <= 0xC3) || (marker >= 0xC5 && marker <= 0xC7)
                || (marker >= 0xC9 && marker <= 0xCB) || (marker >= 0xCD && marker <= 0xCF)
            if isSOF {
                let h = Int(bytes[i + 5]) << 8 | Int(bytes[i + 6])
                let w = Int(bytes[i + 7]) << 8 | Int(bytes[i + 8])
                return (max(1, w), max(1, h))
            }
            i += 2 + length
        }
        return nil
    }
}
