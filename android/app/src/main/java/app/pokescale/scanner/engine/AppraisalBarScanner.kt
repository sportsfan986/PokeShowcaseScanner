package app.pokescale.scanner.engine

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 100% On-Device Pixel Geometry Scanner for Pokémon GO Appraisal IV Bars (Attack / Defense / HP 0-15)
 * plus ultra-lightweight 24x24 luma frame-change detection so OCR only runs when the screen settles.
 */
object AppraisalBarScanner {

    data class Result(
        val detected: Boolean,
        val ivAttack: Int,
        val ivDefense: Int,
        val ivHp: Int
    )

    private data class BarRow(
        val y: Int,
        val left: Int,
        val totalWidth: Int,
        val filledWidth: Int
    )

    fun computeFrameSignature(bitmap: Bitmap, grid: Int = 24): IntArray {
        val sig = IntArray(grid * grid)
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return sig
        for (gy in 0 until grid) {
            val py = min(h - 1, (gy * h) / grid)
            for (gx in 0 until grid) {
                val px = min(w - 1, (gx * w) / grid)
                val c = bitmap.getPixel(px, py)
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                sig[gy * grid + gx] = (r * 77 + g * 150 + b * 29) shr 8
            }
        }
        return sig
    }

    fun signatureDelta(a: IntArray?, b: IntArray): Double {
        if (a == null || a.size != b.size || b.isEmpty()) return 255.0
        var sum = 0L
        for (i in b.indices) {
            sum += abs(a[i] - b[i])
        }
        return sum.toDouble() / b.size.toDouble()
    }

    fun analyze(bitmap: Bitmap): Result {
        val width = bitmap.width
        val height = bitmap.height
        if (width < 120 || height < 120) {
            return Result(false, 10, 10, 10)
        }

        val yStart = (height * 0.35).toInt()
        val yEnd = (height * 0.94).toInt()
        val xStart = (width * 0.05).toInt()
        val xEnd = (width * 0.90).toInt()
        val minBarWidth = max(48, (width * 0.24).toInt())
        val maxBarWidth = (width * 0.76).toInt()

        val rowPixels = IntArray(width)
        val candidates = ArrayList<BarRow>()

        for (y in yStart until yEnd) {
            bitmap.getPixels(rowPixels, 0, width, 0, y, width, 1)
            var bestRow: BarRow? = null
            var x = xStart
            while (x < xEnd) {
                val kind = classifyPixel(rowPixels[x])
                if (kind == 0) {
                    x++
                    continue
                }
                val segStart = x
                var filledCount = 0
                var emptyCount = 0
                var gap = 0
                while (x < xEnd && gap <= 6) {
                    val pk = classifyPixel(rowPixels[x])
                    if (pk == 1 || pk == 2) {
                        filledCount++
                        gap = 0
                    } else if (pk == 3) {
                        emptyCount++
                        gap = 0
                    } else {
                        gap++
                    }
                    x++
                }
                val segEnd = x - gap
                val totalW = segEnd - segStart
                if (totalW in minBarWidth..maxBarWidth && (filledCount + emptyCount) > totalW * 0.72) {
                    val candidate = BarRow(y, segStart, totalW, min(totalW, filledCount))
                    if (bestRow == null || candidate.totalWidth > bestRow.totalWidth) {
                        bestRow = candidate
                    }
                }
            }
            if (bestRow != null) {
                candidates.add(bestRow)
            }
        }

        if (candidates.size < 3) {
            return Result(false, 10, 10, 10)
        }

        // Cluster adjacent scanlines into distinct horizontal bars
        val merged = ArrayList<BarRow>()
        var cluster = mutableListOf(candidates[0])
        for (i in 1 until candidates.size) {
            val prev = candidates[i - 1]
            val cur = candidates[i]
            if (cur.y - prev.y <= 5 && abs(cur.left - prev.left) <= 18) {
                cluster.add(cur)
            } else {
                if (cluster.size >= 2) merged.add(averageCluster(cluster))
                cluster = mutableListOf(cur)
            }
        }
        if (cluster.size >= 2) merged.add(averageCluster(cluster))

        if (merged.size < 3) {
            return Result(false, 10, 10, 10)
        }

        for (i in 0..(merged.size - 3)) {
            val b1 = merged[i]
            val b2 = merged[i + 1]
            val b3 = merged[i + 2]
            val leftAligned = abs(b1.left - b2.left) <= 18 && abs(b2.left - b3.left) <= 18
            val widthAligned = abs(b1.totalWidth - b2.totalWidth) <= 26 && abs(b2.totalWidth - b3.totalWidth) <= 26
            val gap1 = b2.y - b1.y
            val gap2 = b3.y - b2.y
            val spacingAligned = gap1 > 10 && gap2 > 10 && abs(gap1 - gap2) <= max(18.0, gap1 * 0.45).toInt()

            if (leftAligned && widthAligned && spacingAligned) {
                val avgW = (b1.totalWidth + b2.totalWidth + b3.totalWidth) / 3.0
                val atk = ((b1.filledWidth / avgW) * 15.0).roundToInt().coerceIn(0, 15)
                val def = ((b2.filledWidth / avgW) * 15.0).roundToInt().coerceIn(0, 15)
                val hp = ((b3.filledWidth / avgW) * 15.0).roundToInt().coerceIn(0, 15)
                return Result(true, atk, def, hp)
            }
        }

        return Result(false, 10, 10, 10)
    }

    private fun averageCluster(rows: List<BarRow>): BarRow {
        val mid = rows[rows.size / 2]
        val maxFilled = rows.maxOf { it.filledWidth }
        val maxTotal = rows.maxOf { it.totalWidth }
        return BarRow(mid.y, mid.left, maxTotal, min(maxTotal, maxFilled))
    }

    /**
     * 1 = orange partial IV bar (#EE9219)
     * 2 = crimson/red-pink 15-IV max bar (#E2556B)
     * 3 = light cool-gray unfilled track (#DCE2EA)
     * 0 = background / other
     */
    private fun classifyPixel(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF

        if (r > 205 && g in 115..185 && b < 85 && (r - b) > 130) {
            return 1
        }
        if (r > 195 && g in 55..130 && b in 75..155 && (r - g) > 80) {
            return 2
        }
        if (r in 204..244 && g in 210..247 && b in 216..250 && abs(r - g) <= 14 && (b - r) >= -4 && (b - r) <= 22) {
            return 3
        }
        return 0
    }
}
