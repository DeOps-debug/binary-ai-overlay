package app.binary.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairCatalogTest {
    @Test fun recognizesSlashAndOcrSpacing() {
        assertEquals("EUR/USD", PairCatalog.recognize("EUR / USD OTC"))
        assertEquals("GBP/JPY", PairCatalog.recognize("GBPJPY"))
    }

    @Test fun recognizesCommonMinorPairs() {
        assertEquals("EUR/SEK", PairCatalog.recognize("EUR/SEK"))
        assertEquals("USD/MXN", PairCatalog.recognize("USD-MXN"))
    }

    @Test fun unknownTextDoesNotInventPair() {
        assertNull(PairCatalog.recognize("Pocket Option balance 123"))
    }

    @Test fun catalogueContainsMoreThanOriginalTwentyEight() {
        org.junit.Assert.assertTrue(PairCatalog.PAIRS.size > 50)
    }
}
