package app.marxistlibrary.reader.export

import java.io.File
import java.io.Writer
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private fun String.xml() = filter { it == '\n' || it == '\t' || it >= ' ' && it < '\uFFFE' }
    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

internal fun writeDocument(book: ExportBook, file: File, check: () -> Unit = {}) {
    file.outputStream().buffered().use { stream ->
        when (book.options.format) {
            Format.WORD -> ZipOutputStream(stream).use { it.word(book, check) }
            Format.EPUB -> ZipOutputStream(stream).use { it.epub(book, check) }
            Format.PDF -> writePdf(book, stream, check)
            Format.TEXT, Format.MARKDOWN -> stream.bufferedWriter().use { it.text(book, check) }
            Format.ORIGINAL -> error("原始文件不需要转换")
        }
    }
}

private fun Writer.text(book: ExportBook, check: () -> Unit) {
    val markdown = book.options.format == Format.MARKDOWN
    fun line(value: String, level: Int = 0) {
        if (value.isBlank()) return
        if (markdown && level > 0) write("#".repeat(level.coerceAtMost(6)) + " ")
        write(if (markdown) value.replace("&", "&amp;").replace("<", "&lt;").replace("[", "\\[") else value)
        write("\n\n")
    }
    line(book.title, 1)
    line(book.author)
    if (book.parts.size > 1 && book.options.contents) {
        line("目录", 2)
        book.parts.forEachIndexed { i, part -> line("${i + 1}. ${part.title}") }
    }
    for (chapter in book.sections()) {
        if (chapter.title != book.title) line(chapter.title, 2)
        for (block in chapter.blocks) {
            check()
            line(block.cells?.joinToString("\t") ?: block.text, if (block.heading > 0) block.heading + 2 else 0)
        }
    }
}

private const val Xml = """<?xml version="1.0" encoding="UTF-8"?>"""
private const val Office = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val Relationships = "http://schemas.openxmlformats.org/package/2006/relationships"
private const val Word = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
private const val WordType = "application/vnd.openxmlformats-officedocument.wordprocessingml"
private const val Drawing = "http://schemas.openxmlformats.org/drawingml/2006"

private fun ZipOutputStream.put(name: String, content: String) {
    putNextEntry(ZipEntry(name))
    write((Xml + content).toByteArray())
    closeEntry()
}

private fun ExportBook.pictures() = parts.flatMap { part -> part.blocks.mapNotNull { it.picture } }
    .distinct().withIndex().associate { it.value to "img${it.index}" }

private fun ZipOutputStream.media(pictures: Map<Picture, String>, base: String, check: () -> Unit) {
    for ((picture, id) in pictures) {
        check()
        putNextEntry(ZipEntry("$base$id.png"))
        picture.file.inputStream().use { it.copyTo(this) }
        closeEntry()
    }
}

private fun ZipOutputStream.word(book: ExportBook, check: () -> Unit) {
    val pictures = book.pictures()
    put("[Content_Types].xml", """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
        <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
        <Default Extension="xml" ContentType="application/xml"/><Default Extension="png" ContentType="image/png"/>
        <Override PartName="/word/document.xml" ContentType="$WordType.document.main+xml"/>
        <Override PartName="/word/styles.xml" ContentType="$WordType.styles+xml"/>
        <Override PartName="/word/footer1.xml" ContentType="$WordType.footer+xml"/></Types>""")
    put("_rels/.rels", """<Relationships xmlns="$Relationships"><Relationship Id="doc" Type="$Office/officeDocument" Target="word/document.xml"/></Relationships>""")
    put("word/_rels/document.xml.rels", """<Relationships xmlns="$Relationships">
        <Relationship Id="styles" Type="$Office/styles" Target="styles.xml"/>
        <Relationship Id="foot" Type="$Office/footer" Target="footer1.xml"/>""" +
        pictures.values.joinToString("") { """<Relationship Id="$it" Type="$Office/image" Target="media/$it.png"/>""" } +
        "</Relationships>")
    val pt = book.options.points
    val styles = (1..3).joinToString("") {
        """<w:style w:type="paragraph" w:styleId="Heading$it"><w:name w:val="heading $it"/><w:basedOn w:val="Normal"/>
            <w:pPr><w:keepNext/><w:outlineLvl w:val="${it - 1}"/></w:pPr>
            <w:rPr><w:b/><w:sz w:val="${(pt + 6 - it) * 2}"/></w:rPr></w:style>"""
    }
    put("word/styles.xml", """<w:styles xmlns:w="$Word">
        <w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/>
        <w:pPr><w:spacing w:after="100" w:line="${(book.options.leading * 240).toInt()}" w:lineRule="auto"/></w:pPr>
        <w:rPr><w:rFonts w:ascii="Times New Roman" w:hAnsi="Times New Roman" w:eastAsia="宋体"/><w:sz w:val="${pt * 2}"/></w:rPr>
        </w:style>$styles</w:styles>""")
    put("word/footer1.xml", """<w:ftr xmlns:w="$Word"><w:p><w:pPr><w:jc w:val="center"/></w:pPr><w:fldSimple w:instr="PAGE"/></w:p></w:ftr>""")
    putNextEntry(ZipEntry("word/document.xml"))
    val out = bufferedWriter()
    fun emit(value: String) = out.write(value)
    fun line(text: String, level: Int = 0, center: Boolean = false, page: Boolean = false, indent: Boolean = false) {
        emit("<w:p><w:pPr>")
        if (level > 0) emit("""<w:pStyle w:val="Heading${level.coerceAtMost(3)}"/>""")
        if (page) emit("<w:pageBreakBefore/>")
        if (indent) emit("""<w:ind w:firstLineChars="200"/>""")
        emit("""<w:jc w:val="${if (center) "center" else "both"}"/></w:pPr><w:r>""")
        if (center && level > 0) emit("""<w:rPr><w:b/><w:sz w:val="44"/></w:rPr>""")
        emit("""<w:t xml:space="preserve">${text.xml()}</w:t></w:r></w:p>""")
    }
    emit("""$Xml<w:document xmlns:w="$Word" xmlns:r="$Office" xmlns:wp="$Drawing/wordprocessingDrawing" xmlns:a="$Drawing/main" xmlns:pic="$Drawing/picture"><w:body>""")
    line(book.title, 1, center = true)
    if (book.author.isNotBlank()) line(book.author, center = true)
    if (book.options.contents && book.parts.size > 1) {
        line("目录", 1)
        book.parts.forEach { line(it.title) }
    }
    var imageNo = 0
    for ((i, part) in book.sections().withIndex()) {
        if (part.title != book.title) line(part.title, 1, page = book.options.newPage && (i > 0 || book.options.contents && book.parts.size > 1))
        for (b in part.blocks) {
            check()
            val picture = b.picture
            if (picture != null) {
                val scale = minOf(9525.0, 5_500_000.0 / picture.width, 7_900_000.0 / picture.height)
                val size = """cx="${(picture.width * scale).toInt()}" cy="${(picture.height * scale).toInt()}"""".trim()
                val name = pictures.getValue(picture)
                imageNo++
                emit("""<w:p><w:r><w:drawing><wp:inline><wp:extent $size/><wp:docPr id="$imageNo" name="$name" descr="${b.text.xml()}"/>
                    <a:graphic><a:graphicData uri="$Drawing/picture"><pic:pic><pic:nvPicPr><pic:cNvPr id="$imageNo" name="$name"/><pic:cNvPicPr/></pic:nvPicPr>
                    <pic:blipFill><a:blip r:embed="$name"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>
                    <pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext $size/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr>
                    </pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>""")
            } else if (b.cells != null) {
                emit("<w:tbl><w:tblGrid>" + "<w:gridCol/>".repeat(b.cells.size) + "</w:tblGrid><w:tr>")
                for (cell in b.cells) {
                    emit("<w:tc>")
                    line(cell)
                    emit("</w:tc>")
                }
                emit("</w:tr></w:tbl><w:p/>")
            } else line(b.text, if (b.heading > 0) b.heading + 1 else 0, indent = b.heading == 0)
        }
    }
    emit("""<w:sectPr><w:footerReference w:type="default" r:id="foot"/><w:pgSz w:w="11906" w:h="16838"/>
        <w:pgMar w:top="1417" w:right="1417" w:bottom="1417" w:left="1417" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr></w:body></w:document>""")
    out.flush()
    closeEntry()
    media(pictures, "word/media/", check)
}

private fun ZipOutputStream.epub(book: ExportBook, check: () -> Unit) {
    val type = Format.EPUB.mime.toByteArray()
    putNextEntry(ZipEntry("mimetype").apply {
        method = ZipEntry.STORED
        size = type.size.toLong()
        crc = CRC32().apply { update(type) }.value
    })
    write(type)
    closeEntry()
    put("META-INF/container.xml", """<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>
        <rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
    val pics = book.pictures()
    val manifest = StringBuilder()
    val spine = StringBuilder()
    val links = StringBuilder()
    val start = """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="zh"><head>"""
    for ((i, part) in book.sections().withIndex()) {
        check()
        manifest.append("""<item id="p$i" href="p$i.xhtml" media-type="application/xhtml+xml"/>""")
        spine.append("""<itemref idref="p$i"/>""")
        links.append("""<li><a href="p$i.xhtml">${part.title.xml()}</a></li>""")
        val page = buildString {
            append(start).append("<title>").append(part.title.xml()).append("</title>")
            append("<style>body{line-height:${book.options.leading};font-size:${book.options.points / 12.0}em} p{text-indent:2em} img{max-width:100%}</style></head><body>")
            if (i == 0) append("<h1>${book.title.xml()}</h1><p>${book.author.xml()}</p>")
            if (i > 0 || part.title != book.title) append("<h2>${part.title.xml()}</h2>")
            for (b in part.blocks) {
                check()
                when {
                    b.picture != null -> append("""<img src="${pics.getValue(b.picture)}.png" alt="${b.text.xml()}"/>""")
                    b.cells != null -> append(b.cells.joinToString("", "<table><tbody><tr>", "</tr></tbody></table>") { "<td>${it.xml()}</td>" })
                    b.heading > 0 -> append("<h3>${b.text.xml()}</h3>")
                    b.text.startsWith("https://www.marxists.org/") -> append("""<p><a href="${b.text.xml()}">${b.text.xml()}</a></p>""")
                    else -> append("<p>${b.text.xml()}</p>")
                }
            }
            append("</body></html>")
        }
        require(page.toByteArray().size < 7 * 1024 * 1024) { "单章内容过长，建议导出 Word" }
        put("p$i.xhtml", page)
    }
    for (id in pics.values) manifest.append("""<item id="$id" href="$id.png" media-type="image/png"/>""")
    put("nav.xhtml", """$start<title>目录</title></head><body><nav epub:type="toc"><h1>目录</h1><ol>$links</ol></nav></body></html>""")
    put("book.opf", """<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
        <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="uid">urn:uuid:${UUID.randomUUID()}</dc:identifier>
        <dc:title>${book.title.xml()}</dc:title><dc:creator>${book.author.xml()}</dc:creator><dc:language>zh</dc:language>
        <meta property="dcterms:modified">${Instant.now().truncatedTo(ChronoUnit.SECONDS)}</meta></metadata>
        <manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>$manifest</manifest>
        <spine>$spine</spine></package>""")
    media(pics, "", check)
}
