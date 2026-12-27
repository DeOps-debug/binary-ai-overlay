package app.binary.overlay

import android.content.Context
import android.media.Image
import java.util.ArrayDeque
import kotlin.math.max
import kotlin.math.ceil

/**
 * Experimental color-mask component scan.
 * Components are candle-like candidates only; no OHLC values or trading signal are produced.
 */
internal object FrameAnalyzer {
    data class Summary(
        val redPercent: Int,
        val greenPercent: Int,
        val redCandidates: Int,
        val greenCandidates: Int,
        val rightmost: String,
        val wickHint: String,
        val rightmostSize: String,
        val rightmostBody: String,
        val rightmostWicks: String,
        val rightmostFill: String,
        val rightmostQuality: String,
        val componentCount: Int,
        val sampledPixels: Int
    )

    private data class Component(
        val color: Int,
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
        val coreTop: Int,
        val coreBottom: Int,
        val area: Int,
        val occupiedColumns: Int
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

        val plane = image.planes.firstOrNull() ?: return emptySummary()
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val left = (image.width * leftRatio).toInt().coerceIn(0, image.width - 1)
        val right = (image.width * rightRatio).toInt().coerceIn(left + 1, image.width)
        val top = (image.height * topRatio).toInt().coerceIn(0, image.height - 1)
        val bottom = (image.height * bottomRatio).toInt().coerceIn(top + 1, image.height)

        val stepX = max(2, (right - left) / 180)
        val stepY = max(2, (bottom - top) / 120)
        val gridW = ceil((right - left).toDouble() / stepX).toInt().coerceAtLeast(1)
        val gridH = ceil((bottom - top).toDouble() / stepY).toInt().coerceAtLeast(1)
        val mask = IntArray(gridW * gridH)
        var redPixels = 0
        var greenPixels = 0
        var sampled = 0

        for (gy in 0 until gridH) {
            val y = top + gy * stepY
            for (gx in 0 until gridW) {
                val x = left + gx * stepX
                val index = y * rowStride + x * pixelStride
                if (index < 0 || index + 2 >= buffer.limit()) continue
                val r = buffer.get(index).toInt() and 0xFF
                val g = buffer.get(index + 1).toInt() and 0xFF
                val b = buffer.get(index + 2).toInt() and 0xFF
                val hi = max(r, max(g, b))
                val lo = minOf(r, g, b)
                if (hi - lo > 55 && hi > 90) {
                    when {
                        r > g * 1.25 && r > b * 1.2 -> {
                            mask[gy * gridW + gx] = 1
                            redPixels++
                        }
                        g > r * 1.2 && g > b * 1.15 -> {
                            mask[gy * gridW + gx] = 2
                            greenPixels++
                        }
                    }
                }
                sampled++
            }
        }
        if (sampled == 0) return emptySummary()

        val visited = BooleanArray(mask.size)
        val components = ArrayList<Component>()
        val queue = ArrayDeque<Int>()
        for (start in mask.indices) {
            val color = mask[start]
            if (color == 0 || visited[start]) continue
            visited[start] = true
            queue.add(start)
            var minX = gridW
            var maxX = -1
            var minY = gridH
            var maxY = -1
            val rowCounts = IntArray(gridH)
            val columnCounts = IntArray(gridW)
            var area = 0
            while (queue.isNotEmpty()) {
                val p = queue.removeFirst()
                val px = p % gridW
                val py = p / gridW
                minX = minOf(minX, px)
                maxX = maxOf(maxX, px)
                minY = minOf(minY, py)
                maxY = maxOf(maxY, py)
                rowCounts[py]++
                columnCounts[px]++
                area++
                // Use 4-connectivity: diagonal-only touches should not merge
                // separate candle bodies, grid fragments or neighboring chart marks.
                val neighbors = intArrayOf(
                    if (px > 0) p - 1 else -1,
                    if (px + 1 < gridW) p + 1 else -1,
                    if (py > 0) p - gridW else -1,
                    if (py + 1 < gridH) p + gridW else -1
                )
                for (ni in neighbors) {
                    if (ni >= 0 && !visited[ni] && mask[ni] == color) {
                        visited[ni] = true
                        queue.add(ni)
                    }
                }
            }

            val width = maxX - minX + 1
            val height = maxY - minY + 1
            // Exclude broad chart lines, isolated speckles and large filled UI regions.
            if (width !in 1..16 || height < 3 || area < 3) continue
            val coreThreshold = max(1, ceil(width * 0.45).toInt())
            var coreTop = -1
            var coreBottom = -1
            for (row in minY..maxY) {
                if (rowCounts[row] >= coreThreshold) {
                    if (coreTop < 0) coreTop = row
                    coreBottom = row
                }
            }
            if (coreTop < 0) continue
            val occupiedColumns = columnCounts.count { it > 0 }
            components.add(Component(color, minX, maxX, minY, maxY, coreTop, coreBottom, area, occupiedColumns))
        }

        val red = components.filter { it.color == 1 }
        val green = components.filter { it.color == 2 }
        val rightCandidate = components.maxByOrNull { it.maxX }
        val rightLabel = when (rightCandidate?.color) {
            1 -> "красная"
            2 -> "зелёная"
            else -> "не определена"
        }
        val wickLabel = if (rightCandidate == null) {
            "не обнаружена"
        } else {
            val upper = rightCandidate.coreTop - rightCandidate.minY
            val lower = rightCandidate.maxY - rightCandidate.coreBottom
            when {
                upper > 0 && lower > 0 -> "сверху и снизу"
                upper > 0 -> "сверху"
                lower > 0 -> "снизу"
                else -> "не видна"
            }
        }
        val rightSize = if (rightCandidate == null) {
            "—"
        } else {
            "${rightCandidate.maxX - rightCandidate.minX + 1}×${rightCandidate.maxY - rightCandidate.minY + 1}"
        }
        val rightBody = if (rightCandidate == null) {
            "—"
        } else {
            "${rightCandidate.coreBottom - rightCandidate.coreTop + 1} яч."
        }
        val rightWicks = if (rightCandidate == null) {
            "—"
        } else {
            "В:${rightCandidate.coreTop - rightCandidate.minY} Н:${rightCandidate.maxY - rightCandidate.coreBottom}"
        }
        val rightFill = if (rightCandidate == null) {
            "—"
        } else {
            val boxArea = (rightCandidate.maxX - rightCandidate.minX + 1) *
                (rightCandidate.maxY - rightCandidate.minY + 1)
            "${rightCandidate.area * 100 / boxArea}%"
        }
        // Diagnostic heuristic only: not a candle probability or a trading confidence score.
        val rightQuality = if (rightCandidate == null) {
            "—"
        } else {
            val width = rightCandidate.maxX - rightCandidate.minX + 1
            val height = rightCandidate.maxY - rightCandidate.minY + 1
            val boxArea = width * height
            val fill = rightCandidate.area * 100 / boxArea
            val verticalCoverage = (rightCandidate.coreBottom - rightCandidate.coreTop + 1) * 100 / height
            val horizontalCoverage = rightCandidate.occupiedColumns * 100 / width
            val quality = (fill * 0.40 + verticalCoverage * 0.30 + horizontalCoverage * 0.30).toInt().coerceIn(0, 100)
            "$quality/100 (ширина $horizontalCoverage%)"
        }
        return Summary(
            redPixels * 100 / sampled,
            greenPixels * 100 / sampled,
            red.size,
            green.size,
            rightLabel,
            wickLabel,
            rightSize,
            rightBody,
            rightWicks,
            rightFill,
            rightQuality,
            components.size,
            sampled
        )
    }

    private fun emptySummary() = Summary(0, 0, 0, 0, "не определена", "не обнаружена", "—", "—", "—", "—", "—", 0, 0)
}
