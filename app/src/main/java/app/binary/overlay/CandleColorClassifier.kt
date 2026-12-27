package app.binary.overlay

import kotlin.math.max
import kotlin.math.min

/**
 * Classifies common chart candle colors in RGB space.
 * Returns 1 for bearish/red, 2 for bullish/green/teal, and 0 for background.
 * HSV hue ranges cover TradingView's common teal (#26A69A) and green (#089981).
 */
internal object CandleColorClassifier {
    fun classify(red: Int, green: Int, blue: Int): Int {
        val r = red.coerceIn(0, 255) / 255.0
        val g = green.coerceIn(0, 255) / 255.0
        val b = blue.coerceIn(0, 255) / 255.0
        val maximum = max(r, max(g, b))
        val minimum = min(r, min(g, b))
        val delta = maximum - minimum
        if (maximum < 0.20 || delta < 0.07) return 0
        val saturation = if (maximum == 0.0) 0.0 else delta / maximum
        if (saturation < 0.20) return 0

        var hue = when {
            delta == 0.0 -> 0.0
            maximum == r -> 60.0 * (((g - b) / delta) % 6.0)
            maximum == g -> 60.0 * (((b - r) / delta) + 2.0)
            else -> 60.0 * (((r - g) / delta) + 4.0)
        }
        if (hue < 0.0) hue += 360.0

        return when {
            hue <= 25.0 || hue >= 335.0 -> 1
            hue in 70.0..195.0 -> 2
            else -> 0
        }
    }
}
