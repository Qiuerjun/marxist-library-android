package app.marxistlibrary.reader

import app.marxistlibrary.reader.ui.finishBack
import app.marxistlibrary.reader.ui.highlightedTab
import app.marxistlibrary.reader.ui.tabPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationTest {
    @Test fun directSwitchPassesOverSearchWithoutSelectingIt() {
        assertEquals(0, highlightedTab(.91f, crossing = true, dragging = false))
        assertEquals(2, highlightedTab(1.08f, crossing = true, dragging = false))
        assertEquals(1, highlightedTab(.91f, crossing = true, dragging = true))
        assertEquals(1, highlightedTab(1.08f, crossing = false, dragging = false))
    }

    @Test fun dragTracksTabCentersAndClampsOutsideTheBar() {
        assertEquals(0f, tabPosition(-30f, 720, 3, false), .001f)
        assertEquals(.5f, tabPosition(240f, 720, 3, false), .001f)
        assertEquals(1f, tabPosition(360f, 720, 3, false), .001f)
        assertEquals(2f, tabPosition(800f, 720, 3, false), .001f)
    }

    @Test fun mirroredLayoutUsesTheSameLogicalTabOrder() {
        assertEquals(2f, tabPosition(120f, 720, 3, true), .001f)
        assertEquals(0f, tabPosition(600f, 720, 3, true), .001f)
    }

    @Test fun shortDragsAndReversedFlingsKeepThePage() {
        assertFalse(finishBack(130f, 720f, 300f, 1700f))
        assertFalse(finishBack(25f, 720f, 3000f, 1700f))
        assertFalse(finishBack(335f, 720f, -2000f, 1700f))
    }

    @Test fun aDeliberateDragOrQuickFlingReturns() {
        assertTrue(finishBack(340f, 720f, 0f, 1700f))
        assertTrue(finishBack(130f, 720f, 1800f, 1700f))
    }
}
