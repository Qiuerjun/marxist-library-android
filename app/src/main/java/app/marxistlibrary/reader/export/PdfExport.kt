package app.marxistlibrary.reader.export

import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.withTranslation
import java.io.OutputStream

// A4 in PostScript points. Draw text, never a full-page WebView screenshot.
internal fun writePdf(book: ExportBook, stream: OutputStream, check: () -> Unit) {
    val pdf = PdfDocument()
    try {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        val footer = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 10f }
        var pageNumber = 0
        var y = 0f
        var current: PdfDocument.Page? = null
        fun finish() {
            current?.let {
                it.canvas.drawText(pageNumber.toString(), 297f, 807f, footer)
                pdf.finishPage(it)
                current = null
            }
        }
        fun next() {
            check()
            finish()
            require(++pageNumber <= 250) { "单份 PDF 超过 250 页，请按章打包或选择 Word" }
            current = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNumber).create())
            y = 70f
        }
        val opts = book.options
        val pt = opts.points
        fun paragraph(text: String, size: Int = pt, center: Boolean = false, bold: Boolean = false, indent: Boolean = false) {
            if (text.isBlank()) return
            paint.textSize = size.toFloat()
            paint.typeface = Typeface.create(Typeface.SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
            val value = if (indent) "　　$text" else text
            val lines = StaticLayout.Builder.obtain(value, 0, value.length, paint, 455)
                .setAlignment(if (center) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(true).setLineSpacing(0f, opts.leading).build()
            if (bold && y + lines.height + pt * 2 > 770 && y > 70f) next()
            var first = 0
            while (first < lines.lineCount) {
                check()
                val top = lines.getLineTop(first)
                if (y + lines.getLineBottom(first) - top > 770) next()
                var last = first
                while (last + 1 < lines.lineCount && y + lines.getLineBottom(last + 1) - top <= 770) last++
                val height = lines.getLineBottom(last) - top
                val canvas = requireNotNull(current).canvas
                canvas.withTranslation(70f, y - top) {
                    clipRect(0, top, 455, top + height)
                    lines.draw(this)
                }
                y += height
                first = last + 1
            }
            y += if (bold) 12f else 5f
        }
        try {
            next()
            paragraph(book.title, 22, center = true, bold = true)
            paragraph(book.author, 14, center = true)
            if (opts.contents && book.parts.size > 1) {
                paragraph("目录", pt + 4, bold = true)
                book.parts.forEach { paragraph(it.title) }
            }
            for ((i, part) in book.sections().withIndex()) {
                if (opts.newPage && (i > 0 || opts.contents && book.parts.size > 1)) next()
                if (part.title != book.title) paragraph(part.title, pt + 4, bold = true)
                for (b in part.blocks) {
                    check()
                    val picture = b.picture
                    if (picture != null) {
                        val bitmap = requireNotNull(BitmapFactory.decodeFile(picture.file.path)) { "无法读取插图" }
                        val scale = minOf(455f / bitmap.width, 675f / bitmap.height, 1f)
                        val h = bitmap.height * scale
                        val left = (595 - bitmap.width * scale) / 2f
                        if (y + h > 770) next()
                        requireNotNull(current).canvas.drawBitmap(bitmap, null, RectF(left, y, 595 - left, y + h), null)
                        y += h + 8f
                    } else if (b.heading > 0) paragraph(b.text, pt + 2, bold = true)
                    else paragraph(b.text, indent = b.cells == null)
                }
            }
            finish()
            check()
            pdf.writeTo(stream)
        } finally {
            finish()
        }
    } finally {
        pdf.close()
    }
}
