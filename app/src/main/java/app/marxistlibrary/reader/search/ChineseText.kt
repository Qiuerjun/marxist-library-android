package app.marxistlibrary.reader.search

import java.text.Normalizer
import java.util.Locale

// Search folds variants for matching while returning the source's original text.
class ChineseText(private val variants: Map<Int, String>) {
    fun fold(text: String): String {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        return buildString {
            normalized.codePoints().forEach { point ->
                when {
                    Character.isLetterOrDigit(point) -> {
                        val variant = variants[point]
                        if (variant == null) appendCodePoint(point) else append(variant)
                    }
                    isNotEmpty() && last() != ' ' -> append(' ')
                }
            }
        }.trim()
    }

    fun terms(folded: String): List<String> {
        return folded.split(' ').flatMap { word ->
            val points = word.codePoints().toArray()
            if (points.any { Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN }) {
                if (points.size == 1) emptyList() else (0 until points.lastIndex).map { String(points, it, 2) }
            } else if (word.isNotEmpty()) {
                listOf(word)
            } else {
                emptyList()
            }
        }
    }

    fun matchQuery(folded: String): String = terms(folded).distinct().take(18).joinToString(" AND ") { "\"$it\"" }

    companion object {
        fun fromLines(lines: Sequence<String>): ChineseText {
            // The bundled dictionary is loaded on every process start. Avoid allocating a
            // list, a key substring and a pair for each mapping, including supplementary Han.
            val variants = HashMap<Int, String>()
            for (line in lines) {
                if (line.isEmpty()) continue
                val point = line.codePointAt(0)
                val tab = Character.charCount(point)
                if (line.getOrNull(tab) != '\t') continue
                val end = line.indexOf(' ', tab + 1)
                variants[point] = line.substring(tab + 1, if (end < 0) line.length else end)
            }
            return ChineseText(variants)
        }
    }
}
