package app.marxistlibrary.reader.excerpt

import android.content.Context
import android.graphics.*
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.LineHeightSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.graphics.text.LineBreaker
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import androidx.core.graphics.withSave
import androidx.core.graphics.withClip
import app.marxistlibrary.reader.settings.ReaderFont
import io.nayuki.qrcodegen.QrCode
import java.time.LocalDate
import kotlin.math.roundToInt

// Layout in output pixels once. Preview and full-size PNG use exactly the same line breaks.
internal class PrintPages(context: Context, private val item: Excerpt, private val style: PrintStyle,
    private val personal: Personal) {
    private val paper = ("#" + style.paper).toColorInt()
    private val dark = ColorUtils.calculateLuminance(paper) < .18
    private val ink = listOf(if (dark) Color.rgb(255, 249, 233) else Color.rgb(32, 27, 23),
        Color.BLACK, Color.WHITE).first { ColorUtils.calculateContrast(it, paper) >= 4.5 }
    private val accent = (if (dark) Color.rgb(233, 192, 141) else Color.rgb(141, 41, 36))
        .takeIf { ColorUtils.calculateContrast(it, paper) >= 3.0 } ?: ink
    private val muted = ColorUtils.blendARGB(ink, paper, .18f)
        .takeIf { ColorUtils.calculateContrast(it, paper) >= 4.5 } ?: ink
    private val face = when (style.font) {
        ReaderFont.KAI -> Typeface.createFromAsset(context.assets, "fonts/LXGWWenKaiLite-Regular.ttf")
        ReaderFont.SERIF -> Typeface.SERIF
        ReaderFont.SANS -> Typeface.SANS_SERIF
    }
    private val credit = style.credit
    private val title = if (credit >= Credit.BOOK) item.title else ""
    private val author = if (credit != Credit.NONE) item.author else ""
    private val vertical = style.binding == Binding.VERTICAL && title.matches(Regex("[一-鿿]{2,10}"))
    private val plain = style.binding == Binding.PLAIN
    private val margin = 88
    private val width = 1080 - 2 * margin - if (vertical) 112 else 0
    private val qr = if (style.qr && item.url.startsWith("https://") && item.url.length <= 512)
        QrCode.encodeText(item.url, QrCode.Ecc.MEDIUM) else null

    private fun paint(size: Int, color: Int, font: Typeface) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size.toFloat()
        typeface = font
        this.color = color
    }

    // API 26 Layout exposes the same inlined constants as LineBreaker. The SDK 37
    // IntDef names the latter, although these builder options already work on Android 8.
    @android.annotation.SuppressLint("InlinedApi")
    private fun layout(value: CharSequence, size: Int, color: Int, font: Typeface, w: Int = width,
        line: Float = 1.22f, align: Int = 0): StaticLayout =
        StaticLayout.Builder.obtain(value, 0, value.length, paint(size, color, font), w)
            .setIncludePad(false).setLineSpacing(0f, line)
            .setAlignment(if (align == 2) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
            .setJustificationMode(if (align == 1) LineBreaker.JUSTIFICATION_MODE_INTER_WORD else LineBreaker.JUSTIFICATION_MODE_NONE)
            .setBreakStrategy(if (value.length < 100 && align != 1) LineBreaker.BREAK_STRATEGY_BALANCED
                else LineBreaker.BREAK_STRATEGY_SIMPLE).build()

    private val head = if (plain || vertical) emptyList() else buildList {
        val w = width - if (style.binding == Binding.RED) 78 else 0
        if (title.isNotBlank()) add(layout(title, 58, ink, Typeface.create(Typeface.SERIF, Typeface.BOLD), w))
        if (author.isNotBlank()) add(layout(author, 36, muted, Typeface.SANS_SERIF, w))
    }
    private val top = 94 + head.sumOf { it.height + 12 } + if (head.isEmpty()) 12 else 46
    private val footer = listOfNotNull(
        if (plain) item.credit(credit) else null,
        if (vertical) author else null,
        if (!plain && credit == Credit.FULL && item.chapter != title) item.chapter else null,
        if (style.source) item.source else null,
        listOfNotNull(personal.signature.takeIf { it.isNotBlank() }, if (style.date) LocalDate.now().toString() else null,
            if (style.brand) "中文马克思主义文库" else null).joinToString("    ")
    ).filter(String::isNotBlank).distinct().joinToString("\n")
    private val foot = layout(footer, 34, muted, Typeface.SANS_SERIF, width - if (qr != null) 212 else 0, 1.34f)
    private val bottom = maxOf(if (footer.isBlank()) 0 else foot.height, if (qr == null) 0 else 184) + 148
    private val limit = (style.ratio.height.takeIf { it != 0 } ?: 2100) - top - bottom
    private val body = SpannableString(item.text)
    private val marked = if (personal.focus.isBlank()) -1 else item.text.indexOf(personal.focus)
    private data class Slice(val text: StaticLayout?, val first: Int, val last: Int, val note: Boolean, val height: Int)
    private val pages = ArrayList<Slice>()
    val count get() = pages.size

    init {
        require(limit >= 260) { "出处较长，请使用自动高度、长图或精简出处" }
        require(body.length <= ExcerptLimit) { "请分段制作，每次最多 30000 个字符" }
        if (marked >= 0) {
            val span = when (personal.emphasis) {
                Emphasis.TINT -> BackgroundColorSpan(ColorUtils.blendARGB(paper, accent, .28f))
                Emphasis.BOLD -> StyleSpan(Typeface.BOLD)
                Emphasis.LINE -> UnderlineSpan()
                Emphasis.DOT -> null
            }
            if (span != null) body.setSpan(span, marked, marked + personal.focus.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (style.gap > 0) {
            body.forEachIndexed { i, c ->
                if (c == '\n' && i > 0) body.setSpan(LineHeightSpan { _, _, _, _, _, fm ->
                    fm.descent += style.size * style.gap / 100
                }, i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        item.image?.let { image ->
            pages.add(Slice(null, 0, 0, false, minOf(limit, (image.height.toFloat() * width / image.width).roundToInt().coerceAtLeast(1))))
        }
        if (body.isNotBlank()) split(layout(body, style.size, ink, face, line = style.leading / 100f, align = style.align), false)
        if (personal.note.isNotBlank()) split(layout(personal.note, 44, ink, face, line = 1.55f), true)
        require(pages.isNotEmpty()) { "没有可制作的内容" }
    }

    private fun split(text: StaticLayout, note: Boolean) {
        var first = 0
        while (first < text.lineCount) {
            var end = first
            var paragraph = first
            var sentence = first
            val start = text.getLineTop(first)
            while (end < text.lineCount && text.getLineBottom(end) - start <= limit - if (note) 74 else 0) {
                val last = text.text.getOrNull(text.getLineEnd(end) - 1)
                end++
                if (last == '\n') paragraph = end
                if (last != null && last in "。！？；”") sentence = end
            }
            require(end > first) { "请增加画幅高度或减小字号" }
            if (end < text.lineCount) {
                val minimum = first + (end - first + 1) / 2
                if (paragraph >= minimum) end = paragraph else if (sentence >= minimum) end = sentence
            }
            pages.add(Slice(text, first, end, note, text.getLineBottom(end - 1) - start + if (note) 74 else 0))
            first = end
        }
    }

    private fun Canvas.put(text: StaticLayout, x: Int, y: Int) {
        withSave {
            translate(x.toFloat(), y.toFloat())
            text.draw(this)
        }
    }

    fun draw(index: Int, pixels: Int): Bitmap {
        val page = pages[index]
        val height = style.ratio.height.takeUnless { it == 0 } ?:
            maxOf(1080, top + page.height + bottom, if (vertical) title.length * 76 + 220 else 0)
        val scale = pixels / 1080f
        val result = createBitmap(pixels, (height * scale).roundToInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.scale(scale, scale)
        canvas.drawColor(paper)
        val sign = paint(60, accent, Typeface.SERIF)
        if (style.binding == Binding.RED) {
            canvas.drawPath(Path().apply {
                moveTo(944f, 0f); lineTo(994f, 0f); lineTo(994f, 154f); lineTo(969f, 132f)
                lineTo(944f, 154f); close()
            }, sign)
        } else if (vertical) {
            title.forEachIndexed { i, char -> canvas.drawText(char.toString(), 938f, 155f + 76 * i, sign) }
        } else if (style.binding == Binding.JOURNAL || style.binding == Binding.SOURCE) {
            canvas.drawRect(88f, 56f, if (style.binding == Binding.JOURNAL) 156f else 992f, 61f, sign)
        }
        var y = 88
        for (line in head) {
            canvas.put(line, margin, y)
            y += line.height + 12
        }
        y = top + (height - top - bottom - page.height) / 2
        if (page.note) {
            canvas.drawText("我的批注", margin.toFloat(), y + 40f, paint(36, accent, Typeface.DEFAULT_BOLD))
            y += 74
        }
        val lines = page.text
        if (lines == null) {
            val crop = requireNotNull(item.image)
            val w = minOf(width, (crop.width.toFloat() * page.height / crop.height).roundToInt())
            val x = margin + (width - w) / 2
            canvas.drawBitmap(crop, null, Rect(x, y, x + w, y + page.height), Paint(Paint.FILTER_BITMAP_FLAG))
        } else {
            canvas.withClip(Rect(margin - 6, y, margin + width + 6, y + lines.getLineTop(page.last) - lines.getLineTop(page.first))) {
                canvas.translate(margin.toFloat(), (y - lines.getLineTop(page.first)).toFloat())
                lines.draw(canvas)
                if (!page.note && marked >= 0 && personal.emphasis == Emphasis.DOT) {
                    for (i in marked until marked + personal.focus.length) {
                        if (body[i].isLowSurrogate() || body[i].isWhitespace()) continue
                        val row = lines.getLineForOffset(i)
                        val x = (lines.getPrimaryHorizontal(i) + lines.getPrimaryHorizontal(i + Character.charCount(Character.codePointAt(body, i)))) / 2
                        canvas.drawCircle(x, lines.getLineBaseline(row) + style.size * .18f, 4f, sign)
                    }
                }
            }
        }
        val footY = height - bottom + 68
        if (footer.isNotBlank()) {
            if (!plain) canvas.drawRect(88f, footY - 34f, 155f, footY - 30f, sign)
            canvas.put(foot, if (plain && qr == null) margin + width - (0 until foot.lineCount).maxOf { foot.getLineWidth(it).toInt() } else margin, footY)
        }
        qr?.let {
            val unit = 184 / (it.size + 8)
            val left = margin + width - unit * (it.size + 8)
            val pixel = Paint().apply { color = Color.WHITE }
            canvas.drawRect(left.toFloat(), footY.toFloat(), (margin + width).toFloat(), (footY + unit * (it.size + 8)).toFloat(), pixel)
            pixel.color = Color.BLACK
            for (row in 0 until it.size) for (col in 0 until it.size) if (it.getModule(col, row)) {
                val x = (left + (col + 4) * unit).toFloat()
                val t = (footY + (row + 4) * unit).toFloat()
                canvas.drawRect(x, t, x + unit, t + unit, pixel)
            }
        }
        if (count > 1) canvas.drawText("${index + 1} / $count", 88f, height - 30f, paint(28, muted, Typeface.SANS_SERIF))
        return result
    }
}
