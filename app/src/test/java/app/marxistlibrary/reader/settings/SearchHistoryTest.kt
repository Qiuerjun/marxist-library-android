package app.marxistlibrary.reader.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchHistoryTest {
    @Test fun repeatsMoveToFrontWithoutAddingExtraRecords() {
        val previous = listOf("资本论", "国家 与革命")
        assertEquals(previous.reversed(), recentTerms(previous, " 国家\r\n与革命  "))
        assertEquals(previous, recentTerms(previous, " \n  "))
    }

    @Test fun onlyTenMostRecentSearchesAreKept() {
        assertEquals((0..9).map(Int::toString), recentTerms((1..10).map(Int::toString), "0"))
    }
}
