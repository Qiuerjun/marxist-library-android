package app.marxistlibrary.reader.catalog

import app.marxistlibrary.reader.DirectoryLink
import app.marxistlibrary.reader.ReadingPosition
import app.marxistlibrary.reader.sources.ArchiveRef

val LibraryDirectory = Chapter(ArchiveRef("/chinese/"), "文库")

// One document can be linked from several collections. Give the path the reader opened precedence.
internal fun directoryAncestors(
    path: String, visitedFrom: List<String>, parents: (String) -> List<DirectoryLink>
): List<DirectoryLink> {
    var child = path
    val visited = mutableSetOf(child)
    val trail = mutableListOf<DirectoryLink>()
    val opened = visitedFrom.filter(String::isNotBlank).distinct().asReversed().iterator()
    while (child != LibraryDirectory.ref.path && trail.size < 12) {
        val known = parents(child).filter { it.parent !in visited }
        val preferred = if (opened.hasNext()) opened.next().takeUnless { it in visited } else null
        val link = if (preferred != null) known.firstOrNull { it.parent == preferred } ?: DirectoryLink(child, preferred, "")
            else known.firstOrNull()
        if (link == null) break
        trail += link
        child = link.parent
        visited += child
    }
    return trail.asReversed()
}

// Directory links point to section starts, while a saved position points to a
// paragraph inside one of them. Follow document order, including old <a name> anchors.
internal fun List<Chapter>.chapterAt(saved: ReadingPosition, body: () -> String?): Chapter? {
    val entries = filter { it.ref.path == saved.path }
    entries.singleOrNull()?.let { return it }
    if (entries.isEmpty()) return null
    entries.firstOrNull { it.ref.anchor == saved.anchor }?.let { return it }
    if (saved.anchor.isNotEmpty()) body()?.let { html ->
        val starts = entries.associateBy { it.ref.anchor }
        var section = starts[""]
        for (node in ArchiveMarkup.readingBody(html).select("[id], a[name]")) {
            val id = node.id()
            val name = node.attr("name")
            if (name.isNotEmpty()) section = starts[name] ?: section
            if (id.isNotEmpty()) section = starts[id] ?: section
            if (id == saved.anchor || name == saved.anchor) return section
        }
    }
    return entries.singleOrNull { it.title == saved.title }
}

internal fun List<Chapter>.containingVolume(path: String, parents: (String) -> List<DirectoryLink>): Chapter? {
    val listed = mapTo(mutableSetOf()) { it.ref.path }
    val visited = mutableSetOf(path, LibraryDirectory.ref.path)
    var level = listOf(path)
    repeat(12) {
        level = level.flatMap { parents(it) }.map { it.parent }.filter { visited.add(it) }
        val matches = level.filter { it in listed }
        if (matches.isNotEmpty()) return singleOrNull { it.ref.path in matches }
        if (level.isEmpty() || visited.size > 64) return null
    }
    return null
}
