package app.binary.overlay

import android.content.Context
import android.media.Image
import kotlin.math.max

/**
 * Experimental screen-structure scan. It counts color pixels and groups adjacent
 * red/green columns. Groups are NOT confirmed candles and are never trading signals.
 */
internal object FrameAnalyzer {
    data class Summary(
        val redPercent: Int,
        val greenPercent: Int,
        val redGroups: Int,
        val greenGroups: Int,
        val lastGroup: String
    )

    fun summarize(context: Context, image: Image): Summary {
        val prefs = context.getSharedPreferences("binary_overlay", Context.MODE_PRIVATE)
        val region = prefs.getString("chart_region", "standard") ?: "standard"
        val defaults = when (region) {
            "upper" -> listOf(0.10f, 0.90f, 0.12f, 0.65f)
            "lower" -> listOf(0.10f, 0.90f, 0.35f, 0.90f)
            else -> listOf(0.12f, 0.88f, 0.20f, 0.82f)
        }
        val leftRatio = if (region == "custom") prefs.getFloat("region_left", defaults[0]) else defaults[0]
        val rightRatio = if (region == "custom") prefs.getFloat("region_right", defaults[1]) else defaults[1]
        val topRatio = if (region == "custom") prefs.getFloat("region_top", defaults[2]) else defaults[2]
        val bottomRatio = if (region == "custom") prefs.getFloat("region_bottom", defaults[3]) else defaults[3]

        val plane = image.planes.firstOrNull() ?: return Summary(0, 0, 0, 0, "нет")
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val left = (image.width * leftRatio).toInt().coerceIn(0, image.width - 1)
        val right = (image.width * rightRatio).toInt().coerceIn(left + 1, image.width)
        val top = (image.height * topRatio).toInt().coerceIn(0, image.height - 1)
        val bottom = (image.height * bottomRatio).toInt().coerceIn(top + 1, image.height)
        val stepX = max(2, (right - left) / 180)
        val stepY = max(2, (bottom - top) / 120)
        var red = 0
        var green = 0
        var sampled = 0
        val columns = ArrayList<Int>()

        var x = left
        while (x < right) {
            var columnRed = 0
            var columnGreen = 0
            var y = top
            while (y < bottom) {
                val index = y * rowStride + x * pixelStride
                if (index >= 0 && index + 2 < buffer.limit()) {
                    val r = buffer.get(index).toInt() and 0xFF
                    val g = buffer.get(index + 1).toInt() and 0xFF
                    val b = buffer.get(index + 2).toInt() and 0xFF
                    val maxChannel = max(r, max(g, b))
                    val minChannel = minOf(r, g, b)
                    if (maxChannel - minChannel > 55 && maxChannel > 90) {
                        if (r > g * 1.25 && r > b * 1.2) {
                            red++
                            columnRed++
                        }
                        if (g > r * 1.2 && g > b * 1.15) {
                            green++
                            columnGreen++
                        }
                    }
                    sampled++
                }
                y += stepY
            }
            // Ignore isolated color noise; retain columns with repeated color evidence.
            columns.add(when {
                columnRed >= 2 && columnRed > columnGreen * 1.3 -> 1
                columnGreen >= 2 && columnGreen > columnRed * 1.3 -> 2
                else -> 0
            })
            x += stepX
        }
        if (sampled == 0) return Summary(0, 0, 0, 0, "нет")

        var redGroups = 0
        var greenGroups = 0
        var previous = 0
        var last = 0
        for (kind in columns) {
            if (kind != previous) {
                if (kind == 1) redGroups++
                if (kind == 2) greenGroups++
            }
            if (kind != 0) last = kind
            previous = kind
        }
        val lastLabel = when (last) {
            1 -> "красная группа справа"
            2 -> "зелёная группа справа"
            else -> "нет"
        }
        return Summary(
            red * 100 / sampled,
            green * 100 / sampled,
            redGroups,
            greenGroups,
            lastLabel
        )
    }
}
