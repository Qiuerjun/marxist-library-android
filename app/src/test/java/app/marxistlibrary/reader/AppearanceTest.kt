package app.marxistlibrary.reader

import app.marxistlibrary.reader.settings.*
import app.marxistlibrary.reader.ui.readerColors
import app.marxistlibrary.reader.ui.readingGroup
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class AppearanceTest {
    @Test fun oldSettingsKeepTheirLightOrDarkModeUntilOverridden() {
        assertEquals(DisplayMode.SYSTEM, displayMode(null, Appearance.SYSTEM))
        assertEquals(DisplayMode.DARK, displayMode(null, Appearance.DARK))
        assertEquals(DisplayMode.LIGHT, displayMode(null, Appearance.PAPER))
        assertEquals(DisplayMode.LIGHT, displayMode(null, Appearance.CUSTOM))
        assertEquals(DisplayMode.BLACK, displayMode("BLACK", Appearance.WHITE))
        assertEquals(DisplayMode.SYSTEM, displayMode("SYSTEM", Appearance.DARK))
    }

    @Test fun wallpaperAndAccentsNeverRecolorAnExplicitSheet() {
        for (choice in Appearance.entries - Appearance.SYSTEM) {
            val settings = ReadingSettings(appearance = choice, customPaper = 3, customInk = 2)
            val dark = settings.copy(display = DisplayMode.BLACK, dynamic = true, accent = Accent.BLUE)
            assertEquals(readerColors(settings, false), readerColors(dark, true))
        }
        assertEquals("#000000", readerColors(ReadingSettings(display = DisplayMode.BLACK), true).paper)
        assertTrue(readerColors(ReadingSettings(), true).dark)
        assertFalse(readerColors(ReadingSettings(), false).dark)
    }

    @Test fun reducedMotionKeepsOnlyBriefFeedback() {
        assertFalse(Motion.OFF.moves)
        assertFalse(Motion.REDUCED.moves)
        assertEquals(0, Motion.OFF.duration(300))
        assertEquals(100, Motion.REDUCED.duration(280))
        assertTrue(Motion.FULL.moves)
    }

    @Test fun shelfGroupsByLocalCalendarDate() {
        val today = LocalDate.of(2026, 1, 1)
        val zone = ZoneId.of("Asia/Singapore")
        val midnight = today.atStartOfDay(zone).toInstant().toEpochMilli()
        assertEquals("今天", readingGroup(midnight, today, zone))
        assertEquals("昨天", readingGroup(midnight - 1, today, zone))
        assertEquals("更早", readingGroup(midnight - 86_400_001, today, zone))
    }
}
