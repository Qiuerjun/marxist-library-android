package app.marxistlibrary.reader

import app.marxistlibrary.reader.reader.SpeechCue
import app.marxistlibrary.reader.reader.SpokenText
import app.marxistlibrary.reader.reader.cue
import app.marxistlibrary.reader.reader.speechSentenceEnd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeechTest {
    @Test fun fallbackKeepsQuotesAndDecimalNumbersTogether() {
        val text = "“增长了3.5%。”第二句！"
        val end = speechSentenceEnd(text, 0)
        assertEquals("“增长了3.5%。”", text.substring(0, end))
        assertEquals(text.length, speechSentenceEnd(text, end))
    }

    @Test fun longSentenceNeverSplitsASurrogatePair() {
        val text = "文".repeat(119) + "𠮷。"
        val end = speechSentenceEnd(text, 0)
        assertEquals(119, end)
        assertEquals(text.length, speechSentenceEnd(text, end))
    }

    @Test fun rangeUsesChunkOffsetAndPreservesSupplementaryCharacters() {
        val piece = SpokenText("甲𠮷乙", 7, 1400)
        assertEquals(SpeechCue(7, 1401, 1403), piece.cue(1, 2))
        assertEquals(SpeechCue(7, 1401, 1403), piece.cue(2, 3))
        assertNull(piece.cue(4, 4))
        assertNull(piece.cue(-1, 3))
        assertNull(piece.cue(1, 5))
    }
}
