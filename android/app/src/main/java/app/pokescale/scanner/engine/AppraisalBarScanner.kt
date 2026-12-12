package app.pokescale.scanner.engine

import android.graphics.Bitmap
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Spatial OCR line bounding box captured from on-device ML Kit Text Recognition.
 */
data class OcrLineBox(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
    val height: Int get() = max(1, bottom - top)
}

/**
 * 100% On-Device Pixel Geometry Scanner for Pokémon GO Appraisal IV Bars (Attack / Defense / HP 0-15).
 *
 * Optimized for Android 14+ Single-App Screen Share Mode (no overlay HUD masking needed):
 * 1. Auto-detects non-black content bounds in case single-app projection briefly pads edges.
 * 2. Uses ML Kit `ATTACK` / `DEFENSE` / `HP` label bounding boxes when present to locate the exact
 *    3 stat bar strips, with full pure-pixel geometric fallback.
 * 3. Bridges Pokémon GO's two white 5/15 and 10/15 segment dividers and measures horizontal fill span
 *    (`lastFilledX - barLeft + 1`) + crimson-pink `15/15` bar color so 0-15 IVs never under-count.
 */
object AppraisalBarScanner {

    data class Result(
        val detected: Boolean,
        val ivAttack: Int,
        val ivDefense: Int,
        val ivHp: Int
    )

    data class ContentBounds(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) {
        val width: Int get() = max(1, right - left)
        val height: Int get() = max(1, bottom - top)
    }

    private data class BarSpan(
        val y: Int,
        val left: Int,
        val right: Int,
        val lastFilledX: Int,
        val filledPixels: Int,
        val crimsonPixels: Int,
        val trackPixels: Int
    ) {
        val totalWidth: Int get() = right - left + 1

        fun toIvValue(referenceLeft: Int = left, referenceWidth: Double = totalWidth.toDouble()): Int {
            if (filledPixels <= 1 || lastFilledX < referenceLeft) return 0
            if (crimsonPixels >= max(4, (filledPixels * 0.55).toInt())) return 15
            val span = (lastFilledX - referenceLeft + 1).coerceAtLeast(0).toDouble()
            val denom = max(1.0, referenceWidth)
            // Non-crimson orange bars in Pokémon GO represent 1..14 IVs (15/15 is always crimson-pink)
            return ((span / denom) * 15.0).roundToInt().coerceIn(1, 14)
        }
    }

    /**
     * Detects active Pokémon GO viewport bounds inside [bitmap], trimming pure-black letterbox/pillarbox
     * bars if single-app projection is mid-resize.
     */
    fun findContentBounds(bitmap: Bitmap): ContentBounds {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 64 || h < 64) return ContentBounds(0, 0, w, h)

        val midX = w / 2
        val midY = h / 2

        var left = 0
        while (left < w / 4 && isPureBlack(bitmap.getPixel(left, midY)) && isPureBlack(bitmap.getPixel(left, h / 3))) {
            left += 2
        }
        var right = w - 1
        while (right > (w * 3) / 4 && isPureBlack(bitmap.getPixel(right, midY)) && isPureBlack(bitmap.getPixel(right, h / 3))) {
            right -= 2
        }
        var top = 0
        while (top < h / 5 && isPureBlack(bitmap.getPixel(midX, top)) && isPureBlack(bitmap.getPixel(w / 3, top))) {
            top += 2
        }
        var bottom = h - 1
        while (bottom > (h * 4) / 5 && isPureBlack(bitmap.getPixel(midX, bottom)) && isPureBlack(bitmap.getPixel(w / 3, bottom))) {
            bottom -= 2
        }

        return if (right - left >= w / 2 && bottom - top >= h / 2) {
            ContentBounds(left, top, right + 1, bottom + 1)
        } else {
            ContentBounds(0, 0, w, h)
        }
    }

    private fun isPureBlack(argb: Int): Boolean {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return r <= 6 && g <= 6 && b <= 6
    }

    /**
     * Computes a 32x32 luma signature over the Pokémon GO info & card region (8%..95% height)
     * so opening the Appraisal overlay on top of the Summary card always registers a clear delta.
     */
    fun computeFrameSignature(bitmap: Bitmap, grid: Int = 32): IntArray {
        val sig = IntArray(grid * grid)
        val bounds = findContentBounds(bitmap)
        val w = bounds.width
        val h = bounds.height
        if (w <= 8 || h <= 8) return sig

        val yTop = bounds.top + (h * 0.08).toInt()
        val ySpan = max(1, (h * 0.87).toInt())

        for (gy in 0 until grid) {
            val py = (yTop + (gy * ySpan) / grid).coerceIn(0, bitmap.height - 1)
            for (gx in 0 until grid) {
                val px = (bounds.left + (gx * w) / grid).coerceIn(0, bitmap.width - 1)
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

    fun analyze(bitmap: Bitmap, ocrLines: List<OcrLineBox> = emptyList()): Result {
        if (bitmap.width < 100 || bitmap.height < 100) {
            return Result(false, 10, 10, 10)
        }
        val bounds = findContentBounds(bitmap)

        // 1. Try ML Kit label-anchored bar measurement first when ATTACK / DEFENSE / HP labels are visible
        if (ocrLines.isNotEmpty()) {
            analyzeUsingLabelAnchors(bitmap, bounds, ocrLines)?.let { anchored ->
                if (anchored.detected) return anchored
            }
        }

        // 2. Pure pixel-geometry scan across lower 65% of Pokémon GO's left-half Appraisal card
        return analyzePureGeometry(bitmap, bounds)
    }

    private fun analyzeUsingLabelAnchors(
        bitmap: Bitmap,
        bounds: ContentBounds,
        ocrLines: List<OcrLineBox>
    ): Result? {
        val minY = bounds.top + (bounds.height * 0.52).toInt()
        val maxLabelLeft = bounds.left + (bounds.width * 0.30).toInt()
        var atkBox: OcrLineBox? = null
        var defBox: OcrLineBox? = null
        var hpBox: OcrLineBox? = null

        for (line in ocrLines) {
            if (line.top < minY || line.left > maxLabelLeft) continue
            val cleaned = line.text.trim().uppercase()
            when {
                (cleaned == "ATTACK" || cleaned.startsWith("ATTACK ")) && !cleaned.contains("FAST") && !cleaned.contains("CHARGED") && !cleaned.contains("NEW") -> {
                    if (atkBox == null || line.top > atkBox.top) atkBox = line
                }
                cleaned == "DEFENSE" || cleaned == "DEFENCE" || cleaned.startsWith("DEFENSE ") -> {
                    if (defBox == null || line.top > defBox.top) defBox = line
                }
                cleaned == "HP" -> {
                    if (hpBox == null || line.top > hpBox.top) hpBox = line
                }
            }
        }

        val a = atkBox ?: return null
        val d = defBox ?: return null
        val h = hpBox ?: return null

        // Labels must be stacked in order Attack -> Defense -> HP with aligned left margins
        if (!(a.bottom < d.top && d.bottom < h.top)) return null
        if (abs(a.left - d.left) > bounds.width * 0.10 || abs(d.left - h.left) > bounds.width * 0.10) {
            return null
        }

        val step1 = d.top - a.bottom
        val step2 = h.top - d.bottom
        val searchBandH = max(12, min((bounds.height * 0.055).toInt(), max(step1, step2)))

        // Pokémon GO's white Appraisal IV card sits strictly on the left half (~7%..51.3% width,
        // with bars at ~11.8%..46.5%). Clamping xSearchEnd to 52.5% physically excludes Team Leader
        // Spark/Candela/Blanche on the right half so jacket colors can NEVER bleed into partial IV bars!
        val xSearchStart = max(bounds.left + 4, min(a.left, min(d.left, h.left)) - (bounds.width * 0.03).toInt())
        val xSearchEnd = min(bounds.right - 4, bounds.left + (bounds.width * 0.525).toInt())
        val maxBarStartX = bounds.left + (bounds.width * 0.26).toInt()
        val minBarW = max(40, (bounds.width * 0.26).toInt())
        val maxBarW = (bounds.width * 0.44).toInt()
        val maxDividerGap = max(4, (bounds.width * 0.013).toInt())

        val bar1 = scanBandForBestBar(bitmap, Rect(xSearchStart, a.bottom + 1, xSearchEnd, min(d.top - 1, a.bottom + searchBandH)), maxBarStartX, minBarW, maxBarW, maxDividerGap)
        val bar2 = scanBandForBestBar(bitmap, Rect(xSearchStart, d.bottom + 1, xSearchEnd, min(h.top - 1, d.bottom + searchBandH)), maxBarStartX, minBarW, maxBarW, maxDividerGap)
        val bar3 = scanBandForBestBar(bitmap, Rect(xSearchStart, h.bottom + 1, xSearchEnd, min(bounds.bottom - 4, h.bottom + searchBandH)), maxBarStartX, minBarW, maxBarW, maxDividerGap)

        if (bar1 == null || bar2 == null || bar3 == null) return null

        val consensusLeft = medianOf3(bar1.left, bar2.left, bar3.left)
        val consensusRight = medianOf3(bar1.right, bar2.right, bar3.right)
        val consensusWidth = (consensusRight - consensusLeft + 1).toDouble()
        if (consensusWidth < minBarW) return null

        return Result(
            detected = true,
            ivAttack = bar1.toIvValue(consensusLeft, consensusWidth),
            ivDefense = bar2.toIvValue(consensusLeft, consensusWidth),
            ivHp = bar3.toIvValue(consensusLeft, consensusWidth)
        )
    }

    private fun scanBandForBestBar(
        bitmap: Bitmap,
        region: Rect,
        maxBarStartX: Int,
        minBarWidth: Int,
        maxBarWidth: Int,
        maxDividerGap: Int
    ): BarSpan? {
        if (region.bottom <= region.top || region.right <= region.left) return null
        val rowWidth = bitmap.width
        val rowPixels = IntArray(rowWidth)
        val rows = ArrayList<BarSpan>()

        for (y in region.top.coerceAtLeast(0) until region.bottom.coerceAtMost(bitmap.height)) {
            bitmap.getPixels(rowPixels, 0, rowWidth, 0, y, rowWidth, 1)
            scanRowForBestSpan(
                rowPixels = rowPixels,
                y = y,
                xStart = region.left.coerceAtLeast(0),
                xEnd = region.right.coerceAtMost(rowWidth),
                maxBarStartX = maxBarStartX,
                minBarWidth = minBarWidth,
                maxBarWidth = maxBarWidth,
                maxDividerGap = maxDividerGap
            )?.let { rows.add(it) }
        }

        if (rows.size < 2) return null
        return mergeCluster(rows)
    }

    private fun analyzePureGeometry(bitmap: Bitmap, bounds: ContentBounds): Result {
        val yStart = bounds.top + (bounds.height * 0.52).toInt()
        val yEnd = min(bitmap.height, bounds.top + (bounds.height * 0.94).toInt())
        val xStart = max(0, bounds.left + (bounds.width * 0.05).toInt())
        val xEnd = min(bitmap.width, bounds.left + (bounds.width * 0.525).toInt())
        val maxBarStartX = bounds.left + (bounds.width * 0.26).toInt()
        val minBarWidth = max(40, (bounds.width * 0.26).toInt())
        val maxBarWidth = (bounds.width * 0.44).toInt()
        val maxDividerGap = max(4, (bounds.width * 0.013).toInt())

        val rowPixels = IntArray(bitmap.width)
        val candidates = ArrayList<BarSpan>()

        for (y in yStart until yEnd) {
            bitmap.getPixels(rowPixels, 0, bitmap.width, 0, y, bitmap.width, 1)
            scanRowForBestSpan(
                rowPixels = rowPixels,
                y = y,
                xStart = xStart,
                xEnd = xEnd,
                maxBarStartX = maxBarStartX,
                minBarWidth = minBarWidth,
                maxBarWidth = maxBarWidth,
                maxDividerGap = maxDividerGap
            )?.let { candidates.add(it) }
        }

        if (candidates.size < 6) {
            return Result(false, 10, 10, 10)
        }

        val merged = ArrayList<BarSpan>()
        var cluster = mutableListOf(candidates[0])
        for (i in 1 until candidates.size) {
            val prev = candidates[i - 1]
            val cur = candidates[i]
            if (cur.y - prev.y <= 4 && abs(cur.left - cluster[0].left) <= max(12, (bounds.width * 0.04).toInt())) {
                cluster.add(cur)
            } else {
                if (cluster.size >= 2) merged.add(mergeCluster(cluster))
                cluster = mutableListOf(cur)
            }
        }
        if (cluster.size >= 2) merged.add(mergeCluster(cluster))

        if (merged.size < 3) {
            return Result(false, 10, 10, 10)
        }

        val leftTol = max(12, (bounds.width * 0.04).toInt())
        val widthTol = max(18, (bounds.width * 0.06).toInt())

        for (i in 0..(merged.size - 3)) {
            val b1 = merged[i]
            val b2 = merged[i + 1]
            val b3 = merged[i + 2]
            val leftAligned = abs(b1.left - b2.left) <= leftTol && abs(b2.left - b3.left) <= leftTol
            val widthAligned = abs(b1.totalWidth - b2.totalWidth) <= widthTol &&
                abs(b2.totalWidth - b3.totalWidth) <= widthTol
            val gap1 = b2.y - b1.y
            val gap2 = b3.y - b2.y
            val spacingAligned = gap1 > 8 && gap2 > 8 && abs(gap1 - gap2) <= max(18, (gap1 * 0.40).toInt())

            if (leftAligned && widthAligned && spacingAligned) {
                val consensusLeft = medianOf3(b1.left, b2.left, b3.left)
                val consensusRight = medianOf3(b1.right, b2.right, b3.right)
                val consensusWidth = (consensusRight - consensusLeft + 1).toDouble()
                return Result(
                    detected = true,
                    ivAttack = b1.toIvValue(consensusLeft, consensusWidth),
                    ivDefense = b2.toIvValue(consensusLeft, consensusWidth),
                    ivHp = b3.toIvValue(consensusLeft, consensusWidth)
                )
            }
        }

        return Result(false, 10, 10, 10)
    }

    private fun scanRowForBestSpan(
        rowPixels: IntArray,
        y: Int,
        xStart: Int,
        xEnd: Int,
        maxBarStartX: Int,
        minBarWidth: Int,
        maxBarWidth: Int,
        maxDividerGap: Int
    ): BarSpan? {
        var best: BarSpan? = null

        var curStart = -1
        var curEnd = -1
        var curLastFilled = -1
        var curFilled = 0
        var curCrimson = 0
        var curTrack = 0
        var dividerGap = 0

        fun flushCurrent() {
            if (curStart != -1 && curEnd >= curStart) {
                val spanW = curEnd - curStart + 1
                if (spanW in minBarWidth..maxBarWidth && curTrack >= spanW * 0.78) {
                    val candidate = BarSpan(
                        y = y,
                        left = curStart,
                        right = curEnd,
                        lastFilledX = curLastFilled,
                        filledPixels = curFilled,
                        crimsonPixels = curCrimson,
                        trackPixels = curTrack
                    )
                    if (best == null || candidate.totalWidth > best!!.totalWidth) {
                        best = candidate
                    }
                }
            }
            curStart = -1
            curEnd = -1
            curLastFilled = -1
            curFilled = 0
            curCrimson = 0
            curTrack = 0
            dividerGap = 0
        }

        for (x in xStart until xEnd) {
            val pk = classifyPixel(rowPixels[x])
            when (pk) {
                1, 2, 3 -> {
                    if (curStart == -1) {
                        if (x > maxBarStartX) continue
                        curStart = x
                    }
                    curEnd = x
                    curTrack += 1 + dividerGap
                    dividerGap = 0
                    if (pk == 1 || pk == 2) {
                        curFilled++
                        curLastFilled = x
                        if (pk == 2) curCrimson++
                    }
                }
                4, 5 -> {
                    // Pure white segment divider (4) or anti-aliased pastel edge (5) at 5/15 and 10/15 inside an active bar
                    if (curStart != -1 && dividerGap < maxDividerGap) {
                        dividerGap++
                    } else if (curStart != -1) {
                        flushCurrent()
                    }
                }
                else -> {
                    if (curStart != -1 && dividerGap < 2) {
                        dividerGap++
                    } else if (curStart != -1) {
                        flushCurrent()
                    }
                }
            }
        }
        flushCurrent()
        return best
    }

    private fun medianInt(values: List<Int>): Int {
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    private fun medianOf3(a: Int, b: Int, c: Int): Int {
        return max(min(a, b), min(max(a, b), c))
    }

    private fun mergeCluster(rows: List<BarSpan>): BarSpan {
        val mid = rows[rows.size / 2]
        val medLeft = medianInt(rows.map { it.left })
        val medRight = medianInt(rows.map { it.right })
        val medLastFilled = medianInt(rows.map { it.lastFilledX })
        val medFilled = medianInt(rows.map { it.filledPixels })
        val medCrimson = medianInt(rows.map { it.crimsonPixels })
        val medTrack = medianInt(rows.map { it.trackPixels })
        return BarSpan(
            y = mid.y,
            left = medLeft,
            right = medRight,
            lastFilledX = medLastFilled,
            filledPixels = medFilled,
            crimsonPixels = medCrimson,
            trackPixels = medTrack
        )
    }

    /**
     * 1 = orange/amber partial IV bar (Pokémon GO ~RGB(242,166,75); rejects Spark yellow via r - g >= 48)
     * 2 = crimson/magenta-red 15-IV max bar (Pokémon GO ~RGB(222,125,128))
     * 3 = unfilled bar track gray (Pokémon GO ~RGB(226,226,224))
     * 4 = card-white divider / background (#F5F5F5 .. #FFFFFF)
     * 5 = anti-aliased pastel transition pixel between orange/crimson/gray and white segment dividers
     * 0 = other UI element / text
     */
    private fun classifyPixel(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF

        if (r >= 200 && g in 105..188 && b <= 105 && (r - b) >= 105 && (r - g) >= 48) {
            return 1
        }
        if (r >= 190 && g in 45..145 && b in 60..168 && (r - g) >= 68) {
            return 2
        }
        if (r >= 245 && g >= 245 && b >= 245) {
            return 4
        }
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        if (r in 180..244 && g in 180..246 && b in 180..249 && (maxC - minC) <= 22) {
            return 3
        }
        if (r >= 215 && g >= 120 && b >= 70 && (r >= g || (maxC - minC) <= 30)) {
            return 5
        }
        return 0
    }

    /**
     * Detects the Pokémon GO gender symbol (`♂` Male vs `♀` Female) printed in muted slate-teal
     * (~RGB 190,206,211) on the right edge of the Pokémon info card (~82%..95% X, ~34%..56% Y).
     *
     * Runs in <1ms using 8-connected component clustering + aspect/quadrant/corner geometry:
     * - Male (`♂`): square aspect (~0.98), arrow in top-right (TR ~44% vs TL ~16%, top-right corner ~22% vs top-left ~0%).
     * - Female (`♀`): tall narrow aspect (~0.66), horizontally symmetric (|TR - TL| <= 0.12), bottom cross stem.
     * - Works on standard white cards, Lucky warm-cream cards, and Purified cards alike.
     */
    fun detectGenderIcon(bitmap: Bitmap): PokemonGender {
        if (bitmap.width < 120 || bitmap.height < 180) return PokemonGender.UNKNOWN
        val bounds = findContentBounds(bitmap)
        val bwTotal = bounds.width
        val bhTotal = bounds.height
        if (bwTotal < 100 || bhTotal < 150) return PokemonGender.UNKNOWN

        val x0 = (bounds.left + (bwTotal * 0.82f).toInt()).coerceIn(0, bitmap.width - 1)
        val x1 = (bounds.left + (bwTotal * 0.95f).toInt()).coerceIn(x0 + 1, bitmap.width)
        val y0 = (bounds.top + (bhTotal * 0.34f).toInt()).coerceIn(0, bitmap.height - 1)
        val y1 = (bounds.top + (bhTotal * 0.56f).toInt()).coerceIn(y0 + 1, bitmap.height)
        val rw = x1 - x0
        val rh = y1 - y0
        if (rw < 12 || rh < 20) return PokemonGender.UNKNOWN

        val pixels = IntArray(rw * rh)
        bitmap.getPixels(pixels, 0, rw, x0, y0, rw, rh)

        val mask = BooleanArray(rw * rh)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            if (maxC <= 228 && minC >= 85 && abs(r - g) <= 38 && abs(g - b) <= 38 && b >= r - 18) {
                mask[i] = true
            }
        }

        val minH = max(10, (bhTotal * 0.015f).toInt())
        val maxH = max(minH + 4, (bhTotal * 0.050f).toInt())
        val minW = max(8, (bwTotal * 0.020f).toInt())
        val maxW = max(minW + 4, (bwTotal * 0.088f).toInt())

        val visited = BooleanArray(rw * rh)
        val queueX = IntArray(rw * rh)
        val queueY = IntArray(rw * rh)

        var bestPtsX: IntArray? = null
        var bestPtsY: IntArray? = null
        var bestCount = 0
        var bestMinX = 0
        var bestMaxX = 0
        var bestMinY = 0
        var bestMaxY = 0

        for (sy in 0 until rh) {
            for (sx in 0 until rw) {
                val startIdx = sy * rw + sx
                if (!mask[startIdx] || visited[startIdx]) continue

                var qHead = 0
                var qTail = 0
                queueX[qTail] = sx
                queueY[qTail] = sy
                qTail++
                visited[startIdx] = true

                var cMinX = sx
                var cMaxX = sx
                var cMinY = sy
                var cMaxY = sy

                while (qHead < qTail) {
                    val cx = queueX[qHead]
                    val cy = queueY[qHead]
                    qHead++

                    if (cx < cMinX) cMinX = cx
                    if (cx > cMaxX) cMaxX = cx
                    if (cy < cMinY) cMinY = cy
                    if (cy > cMaxY) cMaxY = cy

                    for (dy in -1..1) {
                        val ny = cy + dy
                        if (ny < 0 || ny >= rh) continue
                        for (dx in -1..1) {
                            if (dx == 0 && dy == 0) continue
                            val nx = cx + dx
                            if (nx < 0 || nx >= rw) continue
                            val nIdx = ny * rw + nx
                            if (mask[nIdx] && !visited[nIdx]) {
                                visited[nIdx] = true
                                queueX[qTail] = nx
                                queueY[qTail] = ny
                                qTail++
                            }
                        }
                    }
                }

                val compCount = qTail
                val compW = cMaxX - cMinX + 1
                val compH = cMaxY - cMinY + 1
                if (compCount < 24 || compH !in minH..maxH || compW !in minW..maxW) continue

                // Confirm component sits cleanly on the bright white/Lucky Pokémon card background
                var brightHits = 0
                var borderChecks = 0
                val topBorderY = max(0, cMinY - 3)
                val botBorderY = min(rh - 1, cMaxY + 3)
                val stepX = max(1, compW / 4)
                val bxStart = max(0, cMinX - 3)
                val bxEnd = min(rw - 1, cMaxX + 3)
                for (by in intArrayOf(topBorderY, botBorderY)) {
                    var bx = bxStart
                    while (bx <= bxEnd) {
                        val c = pixels[by * rw + bx]
                        val r = (c shr 16) and 0xFF
                        val g = (c shr 8) and 0xFF
                        val b = c and 0xFF
                        val luma = (r * 77 + g * 150 + b * 29) shr 8
                        borderChecks++
                        if (luma >= 220 && max(r, max(g, b)) >= 228) {
                            brightHits++
                        }
                        bx += stepX
                    }
                }

                if (borderChecks > 0 && brightHits.toDouble() / borderChecks.toDouble() >= 0.65 && compCount > bestCount) {
                    bestCount = compCount
                    bestPtsX = queueX.copyOf(compCount)
                    bestPtsY = queueY.copyOf(compCount)
                    bestMinX = cMinX
                    bestMaxX = cMaxX
                    bestMinY = cMinY
                    bestMaxY = cMaxY
                }
            }
        }

        val ptsX = bestPtsX ?: return PokemonGender.UNKNOWN
        val ptsY = bestPtsY ?: return PokemonGender.UNKNOWN
        if (bestCount < 24) return PokemonGender.UNKNOWN

        val compW = (bestMaxX - bestMinX + 1).toDouble()
        val compH = (bestMaxY - bestMinY + 1).toDouble()
        val aspect = compW / compH
        val midX = (bestMinX + bestMaxX) * 0.5
        val midY = (bestMinY + bestMaxY) * 0.5

        var tl = 0
        var tr = 0
        var bl = 0
        var br = 0
        var tlCorner = 0
        var trCorner = 0

        val tlLimitX = bestMinX + compW * 0.35
        val tlLimitY = bestMinY + compH * 0.25
        val trLimitX = bestMinX + compW * 0.70
        val trLimitY = bestMinY + compH * 0.30

        for (i in 0 until bestCount) {
            val px = ptsX[i].toDouble()
            val py = ptsY[i].toDouble()
            if (px <= midX && py <= midY) tl++
            else if (px > midX && py <= midY) tr++
            else if (px <= midX && py > midY) bl++
            else br++

            if (px <= tlLimitX && py <= tlLimitY) tlCorner++
            if (px >= trLimitX && py <= trLimitY) trCorner++
        }

        val tot = bestCount.toDouble()
        val tlFrac = tl / tot
        val trFrac = tr / tot
        val blFrac = bl / tot
        val brFrac = br / tot
        val tlCornerFrac = tlCorner / tot
        val trCornerFrac = trCorner / tot

        return when {
            aspect >= 0.82 && (trFrac - tlFrac) >= 0.10 && trCornerFrac > tlCornerFrac + 0.05 -> PokemonGender.MALE
            aspect <= 0.82 && abs(trFrac - tlFrac) <= 0.12 && abs(blFrac - brFrac) <= 0.12 -> PokemonGender.FEMALE
            (trFrac - tlFrac) >= 0.14 && trCornerFrac >= 0.14 -> PokemonGender.MALE
            else -> PokemonGender.UNKNOWN
        }
    }

    private val tealPillDecimalHeightRegex = Regex(
        "(?<![0-9])([0-9]{1,3}\\.[0-9]{1,3}|\\.[0-9]{2})\\s*m(?![a-zA-Z])",
        RegexOption.IGNORE_CASE
    )
    private val tealPillWholeHeightRegex = Regex(
        "(?<![0-9.])([1-9][0-9]{0,2})\\s*m(?![a-zA-Z])",
        RegexOption.IGNORE_CASE
    )
    private val tealPillHeightLabelRegex = Regex(
        "\\b(?:HEIGHT|TALLEST|SHORTEST)\\b",
        RegexOption.IGNORE_CASE
    )

    /**
     * Detects Pokémon GO's bright teal size pill (#7CD5D3) directly above the right-column
     * Summary height readout (`0.25m`, `2.47m`), which visually distinguishes `XXS`/`XXL`
     * from un-tinted gray `XS`/`XL` pills even when ML Kit misses tiny stylized pill text.
     */
    fun detectHeightTealSizePill(bitmap: Bitmap, ocrLines: List<OcrLineBox>): Boolean {
        if (bitmap.width < 100 || bitmap.height < 100 || ocrLines.isEmpty()) return false

        val minRightX = (bitmap.width * 0.55f).toInt()
        val minY = bitmap.height * 0.25f
        val maxY = bitmap.height * 0.78f

        val hasIntactHeightLabel = ocrLines.any { line ->
            line.right >= minRightX &&
                line.centerY in minY..maxY &&
                tealPillHeightLabelRegex.containsMatchIn(line.text)
        }

        val heightLine = ocrLines.firstOrNull { line ->
            line.right >= minRightX &&
                line.centerY in minY..maxY &&
                !line.text.contains("kg", ignoreCase = true) &&
                (tealPillDecimalHeightRegex.containsMatchIn(line.text) ||
                    (hasIntactHeightLabel && tealPillWholeHeightRegex.containsMatchIn(line.text)))
        } ?: return false

        val cx = (heightLine.left + heightLine.right) / 2
        val halfW = max(
            (bitmap.width * 0.09f).toInt(),
            (heightLine.right - heightLine.left) / 2 + (bitmap.width * 0.03f).toInt()
        )
        val x0 = (cx - halfW).coerceAtLeast((bitmap.width * 0.62f).toInt())
        val x1 = (cx + halfW).coerceAtMost(bitmap.width - 2)
        val lineH = max(12, heightLine.bottom - heightLine.top)
        val y1 = (heightLine.top - 1).coerceAtLeast(0)
        val y0 = (heightLine.top - min((lineH * 1.9f).toInt(), (bitmap.height * 0.032f).toInt())).coerceAtLeast(0)

        if (x1 <= x0 + 6 || y1 <= y0 + 4) return false

        val boxW = x1 - x0
        val rowPixels = IntArray(boxW)
        val minRowPixels = max(8, (bitmap.width * 0.035f).toInt())
        var tealRows = 0
        var totalTealPixels = 0

        for (y in y0 until y1) {
            bitmap.getPixels(rowPixels, 0, boxW, x0, y, boxW, 1)
            var rowCount = 0
            for (x in 0 until boxW) {
                val c = rowPixels[x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (g >= 180 && b >= 180 && r in 75..165 && (g - r) >= 45 && (b - r) >= 42 && abs(g - b) <= 25) {
                    rowCount++
                    totalTealPixels++
                }
            }
            if (rowCount >= minRowPixels) {
                tealRows++
            }
        }

        val minRows = max(5, (bitmap.height * 0.008f).toInt())
        val minTotal = max(60, (bitmap.width * bitmap.height * 0.00025f).toInt())
        return tealRows >= minRows && totalTealPixels >= minTotal
    }
}

enum class PokemonGender {
    MALE,
    FEMALE,
    UNKNOWN
}

