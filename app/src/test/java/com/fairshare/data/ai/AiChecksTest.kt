package com.fairshare.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** The checks around the models' answers (docs/ai.md), without calling any model. */
class AiChecksTest {
    @Test
    fun `item names from the model are cleaned and checked`() {
        assertEquals(
            1 to ItemPolisher.Named("Pomidory koktajlowe 0,5 kg", "WARZYWA"),
            ItemPolisher.accept(2, "  pomidory   koktajlowe 0,5 kg ", "warzywa", 3),
        )
        // a category outside the list is dropped, the name stays
        assertNull(ItemPolisher.accept(1, "Mleko", "NABIAŁ?", 1)?.second?.category)
        // a line that was not sent, a "name" without letters, an essay instead of a name
        assertNull(ItemPolisher.accept(4, "Mleko", "NABIAL", 3))
        assertNull(ItemPolisher.accept(1, "12,99", "INNE", 1))
        assertNull(ItemPolisher.accept(1, "x".repeat(61), "INNE", 1))
    }

    @Test
    fun `dictionary keys ignore case and spacing`() {
        assertEquals("POMKOKTAJL 0,5KG", ItemPolisher.key("  PomKoktajl   0,5kg "))
    }

    @Test
    fun `amounts are read from a tip`() {
        assertEquals(listOf(123450L, 5400L, 350L), InsightWriter.amountsIn("Wydałeś 1 234,50 zł, na kawę 54 zł i 3.5 PLN"))
    }

    @Test
    fun `a tip quoting an amount that is not in the data is dropped`() {
        val text = "Kup kawę w większym opakowaniu, wydałeś na nią 54,99 zł"
        assertEquals(InsightWriter.Tip(text, 1000), InsightWriter.acceptTip(text, 10.0, largestAmount = 31240, weekTotal = 31240))
        assertNull(InsightWriter.acceptTip("Wydałeś 900 zł na piwo", 20.0, largestAmount = 31240, weekTotal = 31240))
        // a saving bigger than the whole week is not shown
        assertNull(InsightWriter.acceptTip("Mniej przekąsek", 500.0, largestAmount = 31240, weekTotal = 31240)?.saving)
    }

    @Test
    fun `the weekly summary is due from Sunday 18 00`() {
        val zone = ZoneId.of("Europe/Warsaw")
        val sunday = ZonedDateTime.of(2026, 11, 29, 18, 0, 0, 0, zone)
        assertEquals(sunday, Insights.lastSundayEvening(ZonedDateTime.of(2026, 12, 2, 17, 0, 0, 0, zone)))
        assertEquals(sunday, Insights.lastSundayEvening(ZonedDateTime.of(2026, 12, 6, 17, 59, 0, 0, zone)))
        val next = ZonedDateTime.of(2026, 12, 6, 18, 0, 0, 0, zone)
        assertEquals(next, Insights.lastSundayEvening(next))
    }
}
