package app.marxistlibrary.reader.excerpt

import android.graphics.Bitmap
import app.marxistlibrary.reader.Bookmark
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.ReadingPosition
import app.marxistlibrary.reader.catalog.OpenPage
import app.marxistlibrary.reader.catalog.PageFormat
import app.marxistlibrary.reader.export.exportable
import app.marxistlibrary.reader.sources.ArchiveRef
import app.marxistlibrary.reader.ui.resumeInfo

internal suspend fun LibraryModel.quote(position: ReadingPosition, words: String, page: OpenPage? = null,
    note: String = "", image: Bitmap? = null): Excerpt {
    val entry = archive.entry(position.path)
    val info = resumeInfo(position, entry, archive.bookParent(position.path, position.edition))
    val epub = page?.format == PageFormat.EPUB || position.path.endsWith(".epub", true)
    val title = if (epub) page?.title ?: position.title.substringBefore(" · ") else info.title
    val chapter = when {
        epub -> position.title.removePrefix(title).removePrefix(" · ")
        page?.format == PageFormat.PDF -> position.quote
        info.chapter -> position.title
        else -> ""
    }
    return Excerpt(words, title, info.author, chapter, ArchiveRef(position.path).original, note,
        page?.details?.attribution.orEmpty().takeUnless { it == info.author }.orEmpty(), image)
}

internal fun LibraryModel.makeExcerpt(position: ReadingPosition, text: String, page: OpenPage,
    note: String = "", image: Bitmap? = null) = action {
    page.exportable()
    require(text.length <= ExcerptLimit) { "选文过长，请分段选取" }
    excerpt.value = quote(position, text, page, note, image)
}

internal fun LibraryModel.makeExcerpt(mark: Bookmark) = action {
    val position = ReadingPosition(mark.edition, mark.path, mark.title, mark.digest, mark.anchor,
        mark.quote, mark.offset, mark.updatedAt)
    val page = archive.open(ArchiveRef(mark.path), localOnly = true)
    page.exportable()
    excerpt.value = quote(position, mark.selection, page, mark.note)
}
