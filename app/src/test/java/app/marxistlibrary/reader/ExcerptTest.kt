package app.marxistlibrary.reader

import app.marxistlibrary.reader.excerpt.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ExcerptTest {
    private val quote = Excerpt("原文第一行\n第二行", "国家与革命", "列宁", "第一版序言", "", "个人笔记")

    @Test fun quotationKeepsParagraphsAndOmitsPrivateNotes() {
        assertEquals("原文第一行\n第二行\n\n——列宁《国家与革命》，第一版序言", quote.citation(Credit.FULL))
        assertEquals("> 原文第一行\n> 第二行", quote.citation(Credit.NONE, markdown = true))
        assertEquals("《国家与革命》", quote.copy(author = "", chapter = quote.title).credit(Credit.FULL))
        assertEquals(quote.text, quote.copy(author = "").citation(Credit.AUTHOR))
    }

    @Test fun disjointExcerptsAreOrderedAndMarked() {
        assertEquals("甲\n乙\n……\n丁", excerpts(mapOf(4 to "丁", 2 to "乙", 1 to "甲")))
    }

    @Test fun stylesRoundTripWithoutSavingPersonalDetails() {
        Binding.entries.forEach {
            val style = PrintStyle().binding(it).copy(qr = true)
            val json = Json.encodeToString(style)
            assertEquals(style, Json.decodeFromString<PrintStyle>(json))
            assertFalse(json.contains("signature") || json.contains("note"))
        }
    }
}
