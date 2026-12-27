package app.binary.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupScannerTest {
    private fun candles(count: Int): String =
        (0 until count).joinToString("\n") { i ->
            val base = 200 - i * 2
            " ${i + 1}: x=${i * 8}, color=${if (i % 2 == 0) "GREEN" else "RED"}, " +
                "highY=${base - 8}, lowY=${base + 8}, openY=${base + 4}, " +
                "closeY=${base - 3}, bodyPx=7"
        }

    @Test
    fun rejectsFramesWithFewerThanEightCandles() {
        val result = SetupScanner.scan(candles(7))
        assertFalse(result.candidate)
        assertEquals("WAIT", result.direction)
        assertTrue(result.summary.contains("7/8"))
    }

    @Test
    fun acceptsEightParsedCandlesWithoutCrashing() {
        val result = SetupScanner.scan(candles(8))
        assertFalse(result.summary.contains("недостаточно свечей"))
        assertTrue(result.summary.isNotBlank())
    }

    @Test
    fun malformedInputFailsClosed() {
        val result = SetupScanner.scan("no candle data at all")
        assertFalse(result.candidate)
        assertEquals("WAIT", result.direction)
    }

    @Test
    fun sameInputProducesSameOutput() {
        val input = candles(20)
        val first = SetupScanner.scan(input)
        val second = SetupScanner.scan(input)
        assertEquals(first, second)
    }
}
