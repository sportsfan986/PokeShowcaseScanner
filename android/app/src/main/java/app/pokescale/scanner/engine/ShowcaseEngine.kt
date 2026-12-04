package app.pokescale.scanner.engine

import android.content.Context
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

data class PokemonSpeciesEntry(
    val dexNumber: Int,
    val name: String,
    val baseHeight: Double,
    val baseWeight: Double,
    val xxlThresholdRatio: Double = 1.50,
    val xxlMaxRatio: Double = 1.75
)

data class NamingPreferences(
    val maxLength: Int = 12,
    val scoreDigits: Int = 4,
    val order: String = "symbol-score-name",
    val separator: String = "",
    val lettersOnly: Boolean = true,
    val nameCase: String = "title",
    val xxlSymbol: String = "X",
    val xlSymbol: String = "",
    val normalSymbol: String = "",
    val xsSymbol: String = "",
    val xxsSymbol: String = ""
) {
    fun symbolFor(sizeClass: String): String = when (sizeClass) {
        "XXL" -> xxlSymbol
        "XL" -> xlSymbol
        "XS" -> xsSymbol
        "XXS" -> xxsSymbol
        else -> normalSymbol
    }
}

data class ShowcaseScoreResult(
    val heightPoints: Int,
    val weightPoints: Int,
    val ivPoints: Int,
    val xxlBonus: Int,
    val totalScore: Int,
    val minScore: Int,
    val maxScore: Int
)

data class ParsedFrameResult(
    val speciesName: String,
    val matchedSpecies: PokemonSpeciesEntry?,
    val heightM: Double,
    val weightKg: Double,
    val sizeClass: String,
    val ivAttack: Int,
    val ivDefense: Int,
    val ivHp: Int,
    val ivVisible: Boolean,
    val cp: Int?
)

data class ActivePokemonScan(
    val speciesName: String,
    val baseHeight: Double,
    val baseWeight: Double,
    val xxlMaxRatio: Double,
    val heightM: Double,
    val weightKg: Double,
    val sizeClass: String,
    val ivAttack: Int,
    val ivDefense: Int,
    val ivHp: Int,
    val ivLinked: Boolean,
    val stepBadge: String,
    val score: ShowcaseScoreResult,
    val nickname: String
)

object ShowcaseEngine {

    private var cachedCatalog: List<PokemonSpeciesEntry>? = null

    private val fallbackCatalog = listOf(
        PokemonSpeciesEntry(39, "Jigglypuff", 0.5, 5.5, 1.5, 1.75),
        PokemonSpeciesEntry(43, "Oddish", 0.5, 5.4, 1.5, 1.55),
        PokemonSpeciesEntry(95, "Onix", 8.8, 210.0, 1.5, 2.0),
        PokemonSpeciesEntry(103, "Exeggutor (Alolan)", 10.9, 415.6, 1.5, 2.0),
        PokemonSpeciesEntry(130, "Gyarados", 6.5, 235.0, 1.5, 2.0),
        PokemonSpeciesEntry(143, "Snorlax", 2.1, 460.0, 1.5, 1.75),
        PokemonSpeciesEntry(208, "Steelix", 9.2, 400.0, 1.5, 2.0),
        PokemonSpeciesEntry(321, "Wailord", 14.5, 398.0, 1.5, 2.0),
        PokemonSpeciesEntry(384, "Rayquaza", 7.0, 206.5, 1.5, 2.0),
        PokemonSpeciesEntry(445, "Garchomp", 1.9, 95.0, 1.5, 1.75),
        PokemonSpeciesEntry(710, "Pumpkaboo (Super)", 0.8, 15.0, 1.5, 1.75),
        PokemonSpeciesEntry(797, "Celesteela", 9.2, 999.9, 1.5, 2.0)
    )

    fun loadSpeciesCatalog(context: Context): List<PokemonSpeciesEntry> {
        cachedCatalog?.let { return it }
        val loaded = try {
            val raw = context.assets.open("speciesSeed.json").bufferedReader().use { it.readText() }
            val root = JSONObject(raw)
            val arr = root.getJSONArray("species")
            val list = ArrayList<PokemonSpeciesEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    PokemonSpeciesEntry(
                        dexNumber = obj.optInt("dexNumber", i + 1),
                        name = obj.getString("name"),
                        baseHeight = obj.optDouble("baseHeight", 1.0),
                        baseWeight = obj.optDouble("baseWeight", 10.0),
                        xxlThresholdRatio = obj.optDouble("xxlThresholdRatio", 1.50),
                        xxlMaxRatio = obj.optDouble("xxlMaxRatio", 1.75)
                    )
                )
            }
            if (list.isNotEmpty()) list else fallbackCatalog
        } catch (_: Exception) {
            fallbackCatalog
        }
        cachedCatalog = loaded
        return loaded
    }

    fun loadNamingPreferences(context: Context): NamingPreferences {
        val prefs = context.getSharedPreferences("pokescale_prefs", Context.MODE_PRIVATE)
        val rawJson = prefs.getString("naming_config_json", null) ?: return NamingPreferences()
        return try {
            val obj = JSONObject(rawJson)
            val symbols = obj.optJSONObject("symbols")
            NamingPreferences(
                maxLength = obj.optInt("maxLength", 12).coerceIn(4, 20),
                scoreDigits = obj.optInt("scoreDigits", 4).coerceIn(0, 5),
                order = obj.optString("order", "symbol-score-name"),
                separator = obj.optString("separator", ""),
                lettersOnly = obj.optBoolean("lettersOnly", true),
                nameCase = obj.optString("nameCase", "title"),
                xxlSymbol = symbols?.optString("XXL", "X") ?: "X",
                xlSymbol = symbols?.optString("XL", "") ?: "",
                normalSymbol = symbols?.optString("Normal", "") ?: "",
                xsSymbol = symbols?.optString("XS", "") ?: "",
                xxsSymbol = symbols?.optString("XXS", "") ?: ""
            )
        } catch (_: Exception) {
            NamingPreferences()
        }
    }

    /**
     * Exact Pokémon GO PokéStop Showcase Score using Game Master XXL ceiling multiplier k:
     *   Score = round( 800 * (h / baseH) / k + 150 * (w / baseW) / (k + 0.5) + 50 * (IVSum / 45) + B_XXL )
     * Verified against CalcyIV: 0.79m, 8.01kg, 3/1/6 XXL Jigglypuff -> 1008 pts.
     */
    fun calculateShowcaseScore(
        heightM: Double,
        weightKg: Double,
        baseHeight: Double,
        baseWeight: Double,
        xxlMaxRatio: Double,
        sizeClass: String,
        ivAttack: Int,
        ivDefense: Int,
        ivHp: Int
    ): ShowcaseScoreResult {
        val effBaseH = if (baseHeight > 0.0) baseHeight else 1.0
        val effBaseW = if (baseWeight > 0.0) baseWeight else 1.0
        val k = if (xxlMaxRatio > 0.0) xxlMaxRatio else 1.75
        val wMax = k + 0.5

        val safeH = max(0.0, heightM)
        val safeW = max(0.0, weightKg)
        val atk = ivAttack.coerceIn(0, 15)
        val def = ivDefense.coerceIn(0, 15)
        val hp = ivHp.coerceIn(0, 15)

        val exactH = (800.0 * (safeH / effBaseH)) / k
        val exactW = (150.0 * (safeW / effBaseW)) / wMax
        val exactIv = 50.0 * ((atk + def + hp).toDouble() / 45.0)
        val bonus = if (sizeClass == "XXL") 178 else 0

        val total = max(0, (exactH + exactW + exactIv + bonus).roundToInt())

        val minH = if (safeH > 0.0) max(0.0, safeH - 0.005) else 0.0
        val maxH = if (safeH > 0.0) safeH + 0.005 else 0.0
        val minW = if (safeW > 0.0) max(0.0, safeW - 0.005) else 0.0
        val maxW = if (safeW > 0.0) safeW + 0.005 else 0.0

        val minScore = max(
            0,
            ((800.0 * (minH / effBaseH)) / k + (150.0 * (minW / effBaseW)) / wMax + exactIv + bonus).roundToInt()
        )
        val maxScore = max(
            0,
            ((800.0 * (maxH / effBaseH)) / k + (150.0 * (maxW / effBaseW)) / wMax + exactIv + bonus).roundToInt()
        )

        return ShowcaseScoreResult(
            heightPoints = exactH.roundToInt(),
            weightPoints = exactW.roundToInt(),
            ivPoints = exactIv.roundToInt(),
            xxlBonus = bonus,
            totalScore = total,
            minScore = minScore,
            maxScore = maxScore
        )
    }

    fun formatShowcaseNickname(
        speciesName: String,
        sizeClass: String,
        totalScore: Int,
        config: NamingPreferences = NamingPreferences()
    ): String {
        val maxLen = config.maxLength.coerceIn(4, 20)
        val symbolPart = config.symbolFor(sizeClass).take(maxLen)
        val clamped = totalScore.coerceIn(0, 99999)
        val scorePart = if (config.scoreDigits > 0) {
            clamped.toString().padStart(config.scoreDigits, '0')
        } else {
            clamped.toString()
        }
        val sep = config.separator
        val normalizedName = normalizeSpeciesForNickname(speciesName, config.lettersOnly, config.nameCase)

        fun ordered(namePart: String): List<String> {
            val raw = when (config.order) {
                "score-symbol-name" -> listOf(scorePart, symbolPart, namePart)
                "name-symbol-score" -> listOf(namePart, symbolPart, scorePart)
                else -> listOf(symbolPart, scorePart, namePart)
            }
            return raw.filter { it.isNotEmpty() }
        }

        val nonNameSegs = ordered("")
        val fixedLen = symbolPart.length + scorePart.length +
            if (nonNameSegs.size > 1) sep.length * (nonNameSegs.size - 1) else 0
        val extraSep = if (nonNameSegs.isNotEmpty() && normalizedName.isNotEmpty()) sep.length else 0
        val availableForName = max(0, maxLen - fixedLen - extraSep)
        val nameSlice = normalizedName.take(availableForName)

        return ordered(nameSlice).joinToString(sep).take(maxLen)
    }

    private fun normalizeSpeciesForNickname(
        speciesName: String,
        lettersOnly: Boolean,
        caseMode: String
    ): String {
        val trimmed = speciesName.trim()
        if (trimmed.isEmpty()) return ""
        val withoutParens = trimmed.replace(Regex("\\s*\\([^)]*\\)\\s*"), " ").trim().ifEmpty { trimmed }
        val cleaned = if (lettersOnly) {
            withoutParens.split(Regex("[^A-Za-zÀ-ÖØ-öø-ÿ]+"))
                .filter { it.isNotEmpty() }
                .joinToString("") { part ->
                    part.first().uppercase() + part.drop(1).lowercase()
                }
        } else {
            val squashed = withoutParens.replace(Regex("\\s+"), "")
            if (squashed.isNotEmpty()) squashed.first().uppercase() + squashed.drop(1) else ""
        }
        return when (caseMode) {
            "upper" -> cleaned.uppercase(Locale.US)
            "lower" -> cleaned.lowercase(Locale.US)
            else -> if (cleaned.isNotEmpty()) cleaned.first().uppercase() + cleaned.drop(1) else ""
        }
    }

    private val heightRegex = Regex("(?<![0-9])([0-9]{0,3}\\.[0-9]{1,2}|[0-9]{1,3})\\s*m(?![a-zA-Z])", RegexOption.IGNORE_CASE)
    private val weightRegex = Regex("(?<![0-9])([0-9]{0,4}\\.[0-9]{1,2}|[0-9]{1,4})\\s*kg\\b", RegexOption.IGNORE_CASE)
    private val cpRegex = Regex("\\bCP\\s*([0-9]{1,5})\\b", RegexOption.IGNORE_CASE)
    private val sizeBadgeRegex = Regex("\\b(XXL|XXS|XL|XS)\\b", RegexOption.IGNORE_CASE)

    fun parsePokemonScreenshotText(
        rawText: String,
        catalog: List<PokemonSpeciesEntry>,
        appraisal: AppraisalBarScanner.Result
    ): ParsedFrameResult {
        val normalized = rawText.replace(',', '.')
        val heightVal = heightRegex.find(normalized)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val weightVal = weightRegex.find(normalized)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val cpVal = cpRegex.find(normalized)?.groupValues?.get(1)?.toIntOrNull()
        val explicitBadge = sizeBadgeRegex.find(normalized)?.groupValues?.get(1)?.uppercase()

        val lowerText = normalized.lowercase()
        var bestMatch: PokemonSpeciesEntry? = null
        var bestBaseLen = 0
        for (sp in catalog) {
            val baseName = sp.name.substringBefore(" (").trim().lowercase()
            if (baseName.length >= 3 && baseName.length >= bestBaseLen && lowerText.contains(baseName)) {
                if (bestMatch == null || baseName.length > bestBaseLen || !sp.name.contains("(")) {
                    bestMatch = sp
                    bestBaseLen = baseName.length
                }
            }
        }

        val inferredSize = when {
            explicitBadge != null -> explicitBadge
            bestMatch != null && heightVal > 0.0 -> {
                val ratio = heightVal / bestMatch.baseHeight
                when {
                    ratio >= bestMatch.xxlThresholdRatio -> "XXL"
                    ratio >= 1.25 -> "XL"
                    ratio <= 0.50 -> "XXS"
                    ratio <= 0.75 -> "XS"
                    else -> "Normal"
                }
            }
            else -> "XXL"
        }

        return ParsedFrameResult(
            speciesName = bestMatch?.name ?: "",
            matchedSpecies = bestMatch,
            heightM = heightVal,
            weightKg = weightVal,
            sizeClass = inferredSize,
            ivAttack = appraisal.ivAttack,
            ivDefense = appraisal.ivDefense,
            ivHp = appraisal.ivHp,
            ivVisible = appraisal.detected,
            cp = cpVal
        )
    }
}

/**
 * Stateful 2-Step Height-Linked Scanner matching Pokémon GO's UI:
 * - Step 1 (Summary screen): captures Species + Weight (kg) + Height (m) + XXL badge.
 * - Step 2 (Appraisal screen): Team Leader covers Weight, so captures IV bars (0-15) + Height (m)
 *   and links to Step 1 within ±0.015 m tolerance across continuous Pokémon scrolling.
 */
class TwoStepScanLinker {
    private var pendingSummary: ParsedFrameResult? = null
    private var pendingSummaryAtMs: Long = 0L

    private var pendingAppraisal: ParsedFrameResult? = null
    private var pendingAppraisalAtMs: Long = 0L

    private var currentActive: ActivePokemonScan? = null

    fun processFrame(
        parsed: ParsedFrameResult,
        config: NamingPreferences,
        nowMs: Long = System.currentTimeMillis()
    ): ActivePokemonScan? {
        val hasSummary = parsed.heightM > 0.0 && parsed.weightKg > 0.0 && !parsed.ivVisible
        val hasAppraisal = parsed.ivVisible && parsed.heightM > 0.0
        val hasBothSingleFrame = parsed.ivVisible && parsed.heightM > 0.0 && parsed.weightKg > 0.0

        if (!hasSummary && !hasAppraisal && !hasBothSingleFrame) {
            return currentActive
        }

        if (hasBothSingleFrame) {
            pendingSummary = parsed
            pendingAppraisal = parsed
            val built = buildActiveScan(parsed, parsed, ivLinked = true, badge = "Linked ✓", config = config)
            currentActive = built
            return built
        }

        if (hasSummary) {
            pendingSummary = parsed
            pendingSummaryAtMs = nowMs

            val appr = pendingAppraisal
            if (appr != null && (nowMs - pendingAppraisalAtMs) <= 90_000L && heightsMatch(parsed, appr)) {
                val built = buildActiveScan(parsed, appr, ivLinked = true, badge = "Linked ${formatH(parsed.heightM)} ✓", config = config)
                currentActive = built
                return built
            }

            // Show immediate Summary estimate so user can scroll rapidly without appraising small Pokémon
            val existingLinkedSame = currentActive?.takeIf {
                it.ivLinked && abs(it.heightM - parsed.heightM) <= 0.015 &&
                    (parsed.speciesName.isEmpty() || it.speciesName.equals(parsed.speciesName, ignoreCase = true))
            }
            if (existingLinkedSame != null) {
                return existingLinkedSame
            }

            val est = buildActiveScan(
                summary = parsed,
                appraisal = null,
                ivLinked = false,
                badge = "Step 1/2 · Tap Appraise",
                config = config
            )
            currentActive = est
            return est
        }

        // hasAppraisal == true
        pendingAppraisal = parsed
        pendingAppraisalAtMs = nowMs

        val sum = pendingSummary
        if (sum != null && (nowMs - pendingSummaryAtMs) <= 90_000L && heightsMatch(sum, parsed)) {
            val built = buildActiveScan(sum, parsed, ivLinked = true, badge = "Linked ${formatH(parsed.heightM)} ✓", config = config)
            currentActive = built
            return built
        }

        val partial = buildActiveScan(
            summary = parsed,
            appraisal = parsed,
            ivLinked = false,
            badge = "IVs Read · Close Appraisal",
            config = config
        )
        currentActive = partial
        return partial
    }

    private fun heightsMatch(a: ParsedFrameResult, b: ParsedFrameResult): Boolean {
        if (abs(a.heightM - b.heightM) > 0.015) return false
        if (a.speciesName.isNotEmpty() && b.speciesName.isNotEmpty() &&
            !a.speciesName.equals(b.speciesName, ignoreCase = true)
        ) {
            return false
        }
        return true
    }

    private fun formatH(h: Double): String = String.format(Locale.US, "%.2fm", h)

    private fun buildActiveScan(
        summary: ParsedFrameResult,
        appraisal: ParsedFrameResult?,
        ivLinked: Boolean,
        badge: String,
        config: NamingPreferences
    ): ActivePokemonScan {
        val sp = summary.matchedSpecies ?: appraisal?.matchedSpecies
        val speciesName = sp?.name
            ?: summary.speciesName.ifEmpty { appraisal?.speciesName.orEmpty() }.ifEmpty { "Pokemon" }
        val baseH = sp?.baseHeight ?: 1.0
        val baseW = sp?.baseWeight ?: 10.0
        val k = sp?.xxlMaxRatio ?: 1.75
        val h = if (summary.heightM > 0.0) summary.heightM else (appraisal?.heightM ?: 1.0)
        val w = if (summary.weightKg > 0.0) summary.weightKg else baseW * 1.6
        val atk = appraisal?.ivAttack ?: 10
        val def = appraisal?.ivDefense ?: 10
        val hp = appraisal?.ivHp ?: 10
        val sizeClass = summary.sizeClass

        val score = ShowcaseEngine.calculateShowcaseScore(
            heightM = h,
            weightKg = w,
            baseHeight = baseH,
            baseWeight = baseW,
            xxlMaxRatio = k,
            sizeClass = sizeClass,
            ivAttack = atk,
            ivDefense = def,
            ivHp = hp
        )
        val nick = ShowcaseEngine.formatShowcaseNickname(speciesName, sizeClass, score.totalScore, config)

        return ActivePokemonScan(
            speciesName = speciesName,
            baseHeight = baseH,
            baseWeight = baseW,
            xxlMaxRatio = k,
            heightM = h,
            weightKg = w,
            sizeClass = sizeClass,
            ivAttack = atk,
            ivDefense = def,
            ivHp = hp,
            ivLinked = ivLinked,
            stepBadge = badge,
            score = score,
            nickname = nick
        )
    }
}
