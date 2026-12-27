package app.binary.overlay

import android.media.Image
import kotlin.math.max

/**
 * Very preliminary visual diagnostic. It counts saturated red/green pixels in a
 * central screen region. It is NOT candle recognition and must never be treated
 * as a trading signal; chart controls and other UI can affect these counts.
 */
internal object FrameAnalyzer {
    data class Summary(val redPercent: Int, val greenPercent: Int)

    fun summarize(image: Image): Summary {
        val plane = image.planes.firstOrNull() ?: return Summary(0, 0)
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val left = image.width / 6
        val right = image.width * 5 / 6
        val top = image.height / 4
        val bottom = image.height * 5 / 6
        var red = 0
        var green = 0
        var sampled = 0
        val stepX = max(2, (right - left) / 160)
        val stepY = max(2, (bottom - top) / 100)

        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                val index = y * rowStride + x * pixelStride
                if (index >= 0 && index + 2 < buffer.limit()) {
                    val r = buffer.get(index).toInt() and 0xFF
                    val g = buffer.get(index + 1).toInt() and 0xFF
                    val b = buffer.get(index + 2).toInt() and 0xFF
                    val maxChannel = max(r, max(g, b))
                    val minChannel = minOf(r, g, b)
                    if (maxChannel - minChannel > 55 && maxChannel > 90) {
                        if (r > g * 1.25 && r > b * 1.2) red++
                        if (g > r * 1.2 && g > b * 1.15) green++
                    }
                    sampled++
                }
                x += stepX
            }
            y += stepY
        }
        if (sampled == 0) return Summary(0, 0)
        return Summary(red * 100 / sampled, green * 100 / sampled)
    }
}
