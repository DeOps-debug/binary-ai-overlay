package app.binary.overlay

import android.content.Context
import android.media.Image
import kotlin.math.max

/**
 * Preliminary diagnostic only. Counts saturated red/green pixels in a user-selected
 * screen region. This is not candle recognition and must never be treated as a signal.
 */
internal object FrameAnalyzer {
    data class Summary(val redPercent: Int, val greenPercent: Int)

    fun summarize(context: Context, image: Image): Summary {
        val prefs = context.getSharedPreferences("binary_overlay", Context.MODE_PRIVATE)
        val region = prefs.getString("chart_region", "standard") ?: "standard"
        val (leftRatio, rightRatio, topRatio, bottomRatio) = when (region) {
            "upper" -> listOf(0.10f, 0.90f, 0.12f, 0.65f)
            "lower" -> listOf(0.10f, 0.90f, 0.35f, 0.90f)
            else -> listOf(0.12f, 0.88f, 0.20f, 0.82f)
        }

        val plane = image.planes.firstOrNull() ?: return Summary(0, 0)
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val left = (image.width * leftRatio).toInt().coerceIn(0, image.width - 1)
        val right = (image.width * rightRatio).toInt().coerceIn(left + 1, image.width)
        val top = (image.height * topRatio).toInt().coerceIn(0, image.height - 1)
        val bottom = (image.height * bottomRatio).toInt().coerceIn(top + 1, image.height)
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
