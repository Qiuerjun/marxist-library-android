package app.marxistlibrary.reader.catalog

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

// Old editions use text and BR in place of paragraphs. Reading and offline search must generate the same anchors.
internal object LegacyParagraphs {
    private const val Flow = "body, article, section, div, td"
    private const val Skip = "blockquote, li, dd, aside, .source-credit, [role=doc-footnote], [role=doc-endnote], [align=center], [align=right]"
    private const val NoteTargets = "a[id^=_ftn]:not([id^=_ftnref]), [role=doc-footnote], [role=doc-endnote]"
    private val inline = setOf("a", "abbr", "b", "cite", "code", "del", "em", "i", "small", "span", "strong", "sub", "sup", "u")
    private val whitespace = Regex("[\\s\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]+")
    private val prose = Regex("^[\\u3400-\\u9fff\\uf900-\\ufaff“‘《〈（【［\\[].{19}")
    private val block = Regex("article|blockquote|div|figure|h[1-6]|hr|ol|p|section|table|ul")

    fun wrap(body: Element) {
        if (body.selectFirst("br") == null) return
        val layoutTables = body.select("table").filter { table ->
            val row = table.select("tr").filter { it.closest("table") === table }.singleOrNull()
            val cell = row?.children()?.singleOrNull()
            cell?.tagName() == "td" && cell.wholeText().length > 500 &&
                cell.selectFirst("h1,h2,h3,h4,h5,h6") != null
        }.toHashSet()
        fun inFlow(node: Element) = node.closest(Skip) == null &&
            node.closest("table")?.let(layoutTables::contains) != false

        // Keep inline emphasis on both sides of a line break in a long formatting span.
        body.select("span").asReversed().forEach { span ->
            val parent = generateSequence(span.parent()) { it.parent() }.firstOrNull { it.tagName() != "span" }
            if (parent == null || !parent.`is`(Flow) || !inFlow(span) ||
                span.id().isNotEmpty() || span.hasAttr("role") || span.selectFirst(NoteTargets) != null ||
                span.children().count { it.tagName() == "br" } < 2 || span.wholeText().length < 200) return@forEach
            fun line() = Element("span").also { it.attributes().addAll(span.attributes()) }
            var part = line()
            for (child in span.childNodes().toList()) {
                if (child.nodeName() == "br") {
                    if (part.childNodeSize() > 0) span.before(part)
                    span.before(child)
                    part = line()
                } else part.appendChild(child)
            }
            span.replaceWith(part)
        }

        val ids = body.select("[id]").mapTo(mutableSetOf(), Element::id)
        for (container in body.select(Flow)) {
            if (!inFlow(container) || container.children().none { it.tagName() == "br" }) continue
            val group = mutableListOf<Node>()
            var wrapped = false
            for (node in container.childNodes().toList()) {
                when {
                    node.nodeName() == "br" -> {
                        wrapped = wrapLine(group, ids) || wrapped
                        if (wrapped) node.remove()
                        group.clear()
                    }
                    node is Element && node.tagName() !in inline -> {
                        wrapLine(group, ids)
                        group.clear()
                        wrapped = false
                    }
                    node.words().isNotBlank() || !wrapped -> {
                        group += node
                        wrapped = false
                    }
                }
            }
            wrapLine(group, ids)
            for (line in container.children().filter { it.tagName() == "br" }) {
                if (nextContent(line, Node::previousSibling)?.nodeName()?.matches(block) == true ||
                    nextContent(line, Node::nextSibling)?.nodeName()?.matches(block) == true) line.remove()
            }
        }
    }

    private fun wrapLine(nodes: List<Node>, ids: MutableSet<String>): Boolean {
        if (nodes.isEmpty()) return false
        val plain = nodes.filterNot { it.nodeName() == "a" }
        val text = nodes.joinToString("") { it.words() }.replace(whitespace, " ").trim()
        val unlinked = plain.joinToString("") { it.words() }.replace(whitespace, " ").trim()
        val links = nodes.size - plain.size >= 2 && unlinked.length < 18 &&
            nodes.none { it is Element && it.tagName() == "a" && it.attr("href").startsWith('#') }
        if (nodes.any { it is Element && (it.`is`(NoteTargets) || it.selectFirst("$NoteTargets, img") != null) }) return false
        val isParagraph = prose.containsMatchIn(text) && unlinked.length >= 18
        if (!links && !isParagraph && (unlinked.length < 2 || nodes.size != plain.size)) return false
        val paragraph = Element(if (links) "div" else if (isParagraph) "p" else "span")
        if (links) {
            paragraph.addClass("reader-source-links")
            plain.filterIsInstance<TextNode>().forEach { it.text(it.wholeText.replace(Regex("[\\u3000\\u00a0]{2,}"), " ")) }
        } else {
            // Preserve the same FNV-1a anchors written by the previous WebView layout script.
            val hash = text.take(250).fold(0x811c9dc5.toInt()) { value, character -> (value xor character.code) * 16777619 }
            val prefix = "reader-paragraph-" + Integer.toUnsignedString(hash, 16)
            var id = prefix
            var suffix = 2
            while (!ids.add(id)) id = "$prefix-${suffix++}"
            paragraph.attr("id", id).attr("data-reading-anchor", id)
        }
        nodes.first().before(paragraph)
        nodes.forEach(paragraph::appendChild)
        // Keep short lines inline so their original poem or transcription line breaks stay visible.
        return links || isParagraph
    }

    private fun nextContent(line: Node, adjacent: (Node) -> Node?): Node? =
        generateSequence(adjacent(line), adjacent).firstOrNull {
            when {
                it is TextNode -> !it.isBlank
                it is Element -> it.tagName() != "br" && (it.tagName() != "a" || it.hasText() || it.childNodeSize() > 0)
                else -> false
            }
        }

    private fun Node.words(): String = when (this) {
        is TextNode -> wholeText
        is Element -> wholeText()
        else -> ""
    }
}
