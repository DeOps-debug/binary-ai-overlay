package app.binary.overlay

import org.junit.Assert.*
import org.junit.Test

class EconomicCalendarPolicyTest {
    private val now = 1_800_000_000_000L

    @Test fun onlyPairCurrenciesAreIncluded() {
        val events = listOf(
            EconomicEvent("US CPI", "USD", "High", now),
            EconomicEvent("Euro CPI", "EUR", "Medium", now),
            EconomicEvent("Japan CPI", "JPY", "High", now)
        )
        assertEquals(listOf("USD", "EUR"),
            EconomicCalendarPolicy.relevantEvents(events, "EUR/USD").map { it.currency })
    }

    @Test fun otcSuffixDoesNotBreakPairCurrencyFiltering() {
        assertEquals(setOf("EUR", "USD"), EconomicCalendarPolicy.relevantCurrencies("EUR/USD OTC"))
    }

    @Test fun highImpactWithinPlusMinus15MinutesBlocks() {
        assertNotNull(EconomicCalendarPolicy.blockingEvent(
            listOf(EconomicEvent("US CPI", "USD", "High", now + 14 * 60_000L)), now
        ))
        assertNotNull(EconomicCalendarPolicy.blockingEvent(
            listOf(EconomicEvent("US CPI", "USD", "High", now - 14 * 60_000L)), now
        ))
    }

    @Test fun mediumImpactDoesNotTriggerHighImpactBlock() {
        assertNull(EconomicCalendarPolicy.blockingEvent(
            listOf(EconomicEvent("Retail sales", "USD", "Medium", now)), now
        ))
    }

    @Test fun highImpactOutsideWindowDoesNotBlock() {
        assertNull(EconomicCalendarPolicy.blockingEvent(
            listOf(EconomicEvent("US CPI", "USD", "High", now + 16 * 60_000L)), now
        ))
    }

    @Test fun staleCalendarIsNotTrusted() {
        assertFalse(EconomicCalendarPolicy.isFresh(now - 11 * 60_000L, now, 10 * 60_000L))
        assertTrue(EconomicCalendarPolicy.isFresh(now - 9 * 60_000L, now, 10 * 60_000L))
    }
}
