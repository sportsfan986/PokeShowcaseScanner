package app.pokescale.scanner.engine

import android.content.Context
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PokemonSpeciesEntry(
    val dexNumber: Int,
    val name: String,
    val baseHeight: Double,
    val baseWeight: Double,
    val xxlThresholdRatio: Double = 1.50,
    val xxlMaxRatio: Double = 1.75
) {
    val baseSpeciesName: String
        get() = name.substringBefore(" (").trim()
}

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
    val hasExplicitSizeBadge: Boolean,
    val isAppraisalScreen: Boolean,
    val ivAttack: Int,
    val ivDefense: Int,
    val ivHp: Int,
    val ivVisible: Boolean,
    val cp: Int?
)

data class ActivePokemonScan(
    val speciesName: String,
    val cp: Int?,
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
        PokemonSpeciesEntry(722, "Rowlet", 0.3, 1.5, 1.5, 1.55),
        PokemonSpeciesEntry(797, "Celesteela", 9.2, 999.9, 1.5, 2.0)
    )

    private val uiStopWords = setOf(
        "weight", "height", "power", "candy", "stardust", "evolve",
        "attack", "defense", "defence", "normal", "appraise", "purify",
        "charged", "fast", "transfer", "favorite", "trainer", "caught",
        "pokemon", "pokémon", "overall", "stats", "colossal", "whopper",
        "teeny", "tiny", "massive", "mega", "dynamax", "gigantamax"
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

    private val pastedNamesLock = Any()
    private var memoryPastedNames: LinkedHashSet<String>? = null

    fun isAutoPasteEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences("pokescale_prefs", Context.MODE_PRIVATE)
        return prefs.getBoolean("auto_paste_enabled", true)
    }

    fun setAutoPasteEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences("pokescale_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("auto_paste_enabled", enabled)
            .apply()
    }

    private fun getOrLoadPastedNames(context: Context): LinkedHashSet<String> {
        memoryPastedNames?.let { return it }
        val prefs = context.getSharedPreferences("pokescale_prefs", Context.MODE_PRIVATE)
        val raw = prefs.getString("auto_pasted_unique_names", "").orEmpty()
        val loaded = LinkedHashSet<String>()
        if (raw.isNotBlank()) {
            for (item in raw.split("\n")) {
                val trimmed = item.trim()
                if (trimmed.isNotEmpty()) loaded.add(trimmed)
            }
        }
        memoryPastedNames = loaded
        return loaded
    }

    fun hasAutoPastedUniqueName(context: Context, nickname: String): Boolean {
        if (nickname.isBlank()) return true
        synchronized(pastedNamesLock) {
            return getOrLoadPastedNames(context).contains(nickname)
        }
    }

    fun markUniqueNameAutoPasted(context: Context, nickname: String) {
        if (nickname.isBlank()) return
        synchronized(pastedNamesLock) {
            val set = getOrLoadPastedNames(context)
            if (!set.add(nickname)) return
            while (set.size > 500) {
                val first = set.iterator().next()
                set.remove(first)
            }
            context.getSharedPreferences("pokescale_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString("auto_pasted_unique_names", set.joinToString("\n"))
                .apply()
        }
    }

    /**
     * Exact Pokémon GO PokéStop Showcase Score using Game Master XXL ceiling multiplier k:
     *   Score = round( 800 * (h / baseH) / k + 150 * (w / baseW) / (k + 0.5) + 50 * (IVSum / 45) + B_XXL )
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

    // Preserves thousands commas in CP (e.g. "CP 2,941" or "CP881")
    private val cpRegex = Regex("\\bCP\\s*([0-9]{1,2},[0-9]{3}|[0-9]{1,5})\\b", RegexOption.IGNORE_CASE)
    private val digitsOnlyHeaderRegex = Regex("^(?:CP\\s*)?([0-9]{1,2},[0-9]{3}|[0-9]{2,5})$", RegexOption.IGNORE_CASE)

    // Converts European decimal commas ONLY immediately before m/kg (e.g. "0,79 m" -> "0.79 m")
    private val euroDecimalUnitRegex = Regex(
        "([0-9]),([0-9]{1,2})(?=\\s*(?:m|kg)(?![a-zA-Z])|\\s*m\\s*(?:XXL|XXS|XL|XS))",
        RegexOption.IGNORE_CASE
    )

    // Summary Height MUST have a decimal point (e.g. "0.46m", ".79m", "26.80 m", "0.79mXXL").
    // Never match integer-only "46m" caused by Team Leader Spark/Blanche/Candela occluding "0."!
    private val summaryDecimalHeightRegex = Regex(
        "(?<![0-9])([0-9]{1,3}\\.[0-9]{1,3}|\\.[0-9]{2})\\s*m(?:(?=\\s*(?:XXL|XXS|XL|XS)(?![a-zA-Z]))|(?![a-zA-Z]))",
        RegexOption.IGNORE_CASE
    )

    // Supports thousands commas on heavy species (e.g. "1,048.4 kg", "2.05kg", ".95 kg")
    private val decimalWeightRegex = Regex(
        "(?<![0-9])([0-9]{1,4}(?:,[0-9]{3})*\\.[0-9]{1,3}|\\.[0-9]{1,3})\\s*kg(?![a-zA-Z])",
        RegexOption.IGNORE_CASE
    )
    private val integerWeightRegex = Regex(
        "(?<![0-9.])([0-9]{1,4}(?:,[0-9]{3})*)\\s*kg(?![a-zA-Z])",
        RegexOption.IGNORE_CASE
    )

    // Strips "<SPECIES> CANDY" and "<SPECIES> CANDY XL" so evolved forms never lose to base candy
    private val candyLineRegex = Regex("\\b([A-Za-zÀ-ÖØ-öø-ÿ'.-]+)\\s+CANDY(?:\\s*XL)?\\b", RegexOption.IGNORE_CASE)
    // Strips standalone level 31+ "CANDY XL" / "XL CANDY" so it never triggers false XL badge detection
    private val candyXlPhraseRegex = Regex("\\b(?:CANDY\\s*XL|XL\\s*CANDY)\\b", RegexOption.IGNORE_CASE)

    // Matches XXL/XXS/XL/XS both standalone AND adjacent to meters ("0.46mXXL")
    private val sizeBadgeRegex = Regex(
        "(?:^|[^A-Za-z]|[0-9]\\s*m\\s*)(XXL|XXS|XL|XS)(?![A-Za-z])",
        RegexOption.IGNORE_CASE
    )

    private val intactHeightLabelRegex = Regex("\\bHEIGHT\\b", RegexOption.IGNORE_CASE)
    private val intactWeightLabelRegex = Regex("\\bWEIGHT\\b", RegexOption.IGNORE_CASE)

    // Detects Team Leader Appraisal intro/outro speech bubble even before the 3 IV bars appear
    private val appraisalDialogueRegex = Regex(
        "\\b(?:check\\s+out\\s+your|want\\s+me\\s+to\\s+check|take\\s+a\\s+look|overall,\\s+your|size\\s+of\\s+your|biggest\\s+ones|in\\s+the\\s+world|colossal|whopper|teeny|tiny\\s+for|caught\\s+on)\\b",
        RegexOption.IGNORE_CASE
    )

    // Matches Team Leader appraisal speech ("check out your Rowlet" / "Overall, your Jigglypuff")
    private val leaderYourSpeciesRegex = Regex(
        "\\byour\\s+([A-Za-zÀ-ÖØ-öø-ÿ'.-]+(?:\\s+[A-Za-zÀ-ÖØ-öø-ÿ'.-]+)?)",
        RegexOption.IGNORE_CASE
    )

    fun parsePokemonScreenshotText(
        rawText: String,
        catalog: List<PokemonSpeciesEntry>,
        appraisal: AppraisalBarScanner.Result,
        ocrLines: List<OcrLineBox> = emptyList(),
        frameWidth: Int = 0,
        frameHeight: Int = 0
    ): ParsedFrameResult {
        val unitNormalized = euroDecimalUnitRegex.replace(rawText) { mr ->
            "${mr.groupValues[1]}.${mr.groupValues[2]}"
        }

        // 1. Extract CP (inline "CP881" / "CP 2,941", or fallback to top-center CP header box)
        val cpVal = extractCp(unitNormalized, ocrLines, frameWidth, frameHeight)

        // 2. Detect whether Pokémon GO is currently in Appraisal mode (either IV bars card OR Team Leader speech)
        val isAppraisalMode = detectAppraisalScreen(
            text = unitNormalized,
            appraisalBarsDetected = appraisal.detected,
            ocrLines = ocrLines,
            frameWidth = frameWidth,
            frameHeight = frameHeight
        )

        // 3. Mask out the right-side Height zone completely whenever Appraisal is active!
        //    (Team Leader Spark/Blanche/Candela stands on the right and clips "0.46m" into "46m".)
        val heightEffectiveText = if (isAppraisalMode) {
            ""
        } else if (ocrLines.isNotEmpty() && frameWidth > 0 && frameHeight > 0) {
            // Require intact "HEIGHT" label on the right half of Summary before reading height
            val rightColumnHasIntactHeightLabel = ocrLines.any { line ->
                line.centerX >= frameWidth * 0.52f &&
                    line.centerY in (frameHeight * 0.35f)..(frameHeight * 0.82f) &&
                    intactHeightLabelRegex.containsMatchIn(line.text)
            }
            if (rightColumnHasIntactHeightLabel) {
                ocrLines.filter { line ->
                    line.centerX >= frameWidth * 0.52f &&
                        line.centerY in (frameHeight * 0.35f)..(frameHeight * 0.82f)
                }.joinToString("\n") { it.text }.ifBlank { unitNormalized }
            } else {
                ""
            }
        } else {
            if (intactHeightLabelRegex.containsMatchIn(unitNormalized) || !intactWeightLabelRegex.containsMatchIn(unitNormalized)) {
                unitNormalized
            } else {
                ""
            }
        }

        val rawHeightVal = if (heightEffectiveText.isNotEmpty()) {
            summaryDecimalHeightRegex.find(heightEffectiveText)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        } else {
            0.0
        }

        // 4. Extract Weight from left column (remains uncovered during Appraisal intro and on tall/tagged cards!)
        val weightSourceText = if (ocrLines.isNotEmpty() && frameWidth > 0 && frameHeight > 0) {
            ocrLines.filter { line ->
                line.centerX <= frameWidth * 0.48f &&
                    line.centerY in (frameHeight * 0.35f)..(frameHeight * 0.82f)
            }.joinToString("\n") { it.text }.ifBlank { unitNormalized }
        } else {
            unitNormalized
        }
        val weightRaw = decimalWeightRegex.find(weightSourceText)?.groupValues?.get(1)
            ?: integerWeightRegex.find(weightSourceText)?.groupValues?.get(1)
            ?: decimalWeightRegex.find(unitNormalized)?.groupValues?.get(1)
        val weightVal = weightRaw?.replace(",", "")?.toDoubleOrNull() ?: 0.0

        // 5. Extract explicit XXL / XL / XS / XXS badge (masking out right-column clipped badges during Appraisal)
        val badgeSourceText = if (isAppraisalMode) {
            ""
        } else {
            unitNormalized
        }
        val candyStrippedForBadge = candyLineRegex.replace(badgeSourceText, " ")
        val badgeSafeText = candyXlPhraseRegex.replace(candyStrippedForBadge, " ")
        val explicitBadge = if (badgeSafeText.isNotBlank()) {
            sizeBadgeRegex.find(badgeSafeText)?.groupValues?.get(1)?.uppercase(Locale.US)
        } else {
            null
        }

        // 6. Match Species (ignoring right-side clipped height noise)
        val matched = resolveBestSpecies(
            text = unitNormalized,
            catalog = catalog,
            ocrLines = ocrLines,
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            heightM = rawHeightVal,
            weightKg = weightVal,
            explicitBadge = explicitBadge
        )

        // Plausibility guard: reject impossible OCR height spikes (> 3.2x or < 0.22x species base height)
        val heightVal = if (rawHeightVal > 0.0 && matched != null && matched.baseHeight > 0.0) {
            val ratio = rawHeightVal / matched.baseHeight
            if (ratio in 0.22..3.20) rawHeightVal else 0.0
        } else {
            rawHeightVal
        }

        val inferredSize = when {
            explicitBadge != null -> explicitBadge
            matched != null && heightVal > 0.0 && matched.baseHeight > 0.0 -> {
                val ratio = heightVal / matched.baseHeight
                when {
                    ratio >= matched.xxlThresholdRatio -> "XXL"
                    ratio >= 1.25 -> "XL"
                    ratio <= 0.50 -> "XXS"
                    ratio <= 0.75 -> "XS"
                    else -> "Normal"
                }
            }
            else -> "Normal"
        }

        return ParsedFrameResult(
            speciesName = matched?.name ?: "",
            matchedSpecies = matched,
            heightM = heightVal,
            weightKg = weightVal,
            sizeClass = inferredSize,
            hasExplicitSizeBadge = explicitBadge != null,
            isAppraisalScreen = isAppraisalMode,
            ivAttack = appraisal.ivAttack,
            ivDefense = appraisal.ivDefense,
            ivHp = appraisal.ivHp,
            ivVisible = appraisal.detected,
            cp = cpVal
        )
    }

    private fun extractCp(
        text: String,
        ocrLines: List<OcrLineBox>,
        frameWidth: Int,
        frameHeight: Int
    ): Int? {
        cpRegex.find(text)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()?.let { return it }

        // Fallback if ML Kit split small "CP" label and large "881" digits in top-center header strip
        if (ocrLines.isNotEmpty() && frameWidth > 0 && frameHeight > 0) {
            val headerLines = ocrLines.filter { line ->
                line.centerY in (frameHeight * 0.045f)..(frameHeight * 0.155f) &&
                    line.centerX in (frameWidth * 0.30f)..(frameWidth * 0.72f) &&
                    !line.text.contains(":")
            }
            val combinedHeader = headerLines.sortedBy { it.left }.joinToString("") { it.text.trim() }
            cpRegex.find(combinedHeader)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()?.let { return it }

            val sawCpToken = headerLines.any { it.text.trim().equals("CP", ignoreCase = true) }
            if (sawCpToken) {
                for (line in headerLines) {
                    val m = digitsOnlyHeaderRegex.find(line.text.trim())
                    val parsed = m?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
                    if (parsed != null && parsed >= 10) return parsed
                }
            }
        }
        return null
    }

    private fun detectAppraisalScreen(
        text: String,
        appraisalBarsDetected: Boolean,
        ocrLines: List<OcrLineBox>,
        frameWidth: Int,
        frameHeight: Int
    ): Boolean {
        if (appraisalBarsDetected) return true
        if (appraisalDialogueRegex.containsMatchIn(text)) return true

        if (ocrLines.isNotEmpty() && frameWidth > 0 && frameHeight > 0) {
            // Check if ATTACK + DEFENSE + HP stat bar labels are present in lower half
            var hasAtk = false
            var hasDef = false
            var hasHp = false
            for (line in ocrLines) {
                if (line.centerY < frameHeight * 0.38f) continue
                val up = line.text.trim().uppercase(Locale.US)
                if (up == "ATTACK") hasAtk = true
                else if (up == "DEFENSE" || up == "DEFENCE") hasDef = true
                else if (up == "HP") hasHp = true
            }
            if (hasAtk && hasDef && hasHp) return true

            // Check if WEIGHT is intact on the left while HEIGHT on the right is occluded by Team Leader (e.g. "GHT")
            val hasLeftWeight = ocrLines.any {
                it.centerX < frameWidth * 0.45f &&
                    it.centerY in (frameHeight * 0.35f)..(frameHeight * 0.82f) &&
                    intactWeightLabelRegex.containsMatchIn(it.text)
            }
            val hasRightHeight = ocrLines.any {
                it.centerX > frameWidth * 0.55f &&
                    it.centerY in (frameHeight * 0.35f)..(frameHeight * 0.82f) &&
                    intactHeightLabelRegex.containsMatchIn(it.text)
            }
            if (hasLeftWeight && !hasRightHeight) {
                return true
            }
        } else {
            if (intactWeightLabelRegex.containsMatchIn(text) && !intactHeightLabelRegex.containsMatchIn(text)) {
                return true
            }
        }

        return false
    }

    private fun resolveBestSpecies(
        text: String,
        catalog: List<PokemonSpeciesEntry>,
        ocrLines: List<OcrLineBox>,
        frameWidth: Int,
        frameHeight: Int,
        heightM: Double,
        weightKg: Double,
        explicitBadge: String?
    ): PokemonSpeciesEntry? {
        if (catalog.isEmpty()) return null

        val candyHintToken = candyLineRegex.find(text)?.groupValues?.get(1)?.trim()
        val textWithoutCandy = candyLineRegex.replace(text, " ")

        // 1. Spatial Name-Band Lines (Pokémon GO displays Name centered at ~20%..55% screen height)
        if (ocrLines.isNotEmpty() && frameHeight > 0 && frameWidth > 0) {
            val nameBandText = ocrLines.filter { line ->
                val yRel = line.centerY / frameHeight.toFloat()
                val xRel = line.centerX / frameWidth.toFloat()
                yRel in 0.18f..0.54f && xRel in 0.20f..0.80f &&
                    !line.text.contains("CANDY", ignoreCase = true)
            }.joinToString("\n") { it.text }

            findWholeWordSpecies(nameBandText, catalog)?.let { baseMatch ->
                return selectBestFormVariant(baseMatch, catalog, textWithoutCandy, heightM, weightKg, explicitBadge)
            }
        }

        // 2. Team Leader Appraisal Speech ("check out your Rowlet?" / "Overall, your Jigglypuff")
        val leaderTarget = leaderYourSpeciesRegex.find(textWithoutCandy)?.groupValues?.get(1)
        if (!leaderTarget.isNullOrBlank()) {
            findWholeWordSpecies(leaderTarget, catalog)?.let { baseMatch ->
                return selectBestFormVariant(baseMatch, catalog, textWithoutCandy, heightM, weightKg, explicitBadge)
            }
        }

        // 3. Whole-word match anywhere outside "<NAME> CANDY" lines (longest name wins)
        findWholeWordSpecies(textWithoutCandy, catalog)?.let { baseMatch ->
            return selectBestFormVariant(baseMatch, catalog, textWithoutCandy, heightM, weightKg, explicitBadge)
        }

        // 4. 1-Edit-Distance Fuzzy Token Fallback on Name lines
        val rawLines = if (ocrLines.isNotEmpty() && frameHeight > 0) {
            ocrLines
                .filter { (it.centerY / frameHeight.toFloat()) in 0.18f..0.56f }
                .map { it.text }
        } else {
            textWithoutCandy.lines()
        }
        fuzzyMatchSpeciesFromLines(rawLines, catalog)?.let { fuzzy ->
            return selectBestFormVariant(fuzzy, catalog, textWithoutCandy, heightM, weightKg, explicitBadge)
        }

        // 5. Last-Resort Candy Family Fallback (when Pokémon already has a custom nickname)
        if (!candyHintToken.isNullOrBlank() && candyHintToken.length >= 3) {
            findWholeWordSpecies(candyHintToken, catalog)?.let { candySpecies ->
                if (heightM <= 0.0 || (heightM / candySpecies.baseHeight) in 0.35..2.45) {
                    return selectBestFormVariant(candySpecies, catalog, text, heightM, weightKg, explicitBadge)
                }
            }
        }

        return null
    }

    private fun findWholeWordSpecies(haystack: String, catalog: List<PokemonSpeciesEntry>): PokemonSpeciesEntry? {
        if (haystack.isBlank()) return null
        val lowerHaystack = haystack.lowercase(Locale.US)
        var best: PokemonSpeciesEntry? = null
        var bestLen = 0

        for (sp in catalog) {
            val fullLower = sp.name.lowercase(Locale.US)
            if (fullLower.length >= 3 && fullLower.length > bestLen && containsWholePhrase(lowerHaystack, fullLower)) {
                best = sp
                bestLen = fullLower.length
            }
        }
        if (best != null) return best

        for (sp in catalog) {
            val baseLower = sp.baseSpeciesName.lowercase(Locale.US)
            if (baseLower.length >= 3 && baseLower.length >= bestLen && containsWholePhrase(lowerHaystack, baseLower)) {
                if (best == null || baseLower.length > bestLen || !sp.name.contains("(")) {
                    best = sp
                    bestLen = baseLower.length
                }
            }
        }
        return best
    }

    private fun containsWholePhrase(lowerHaystack: String, lowerNeedle: String): Boolean {
        var startIdx = lowerHaystack.indexOf(lowerNeedle)
        while (startIdx != -1) {
            val beforeOk = startIdx == 0 || !lowerHaystack[startIdx - 1].isLetter()
            val endIdx = startIdx + lowerNeedle.length
            val afterOk = endIdx >= lowerHaystack.length || !lowerHaystack[endIdx].isLetter()
            if (beforeOk && afterOk) return true
            startIdx = lowerHaystack.indexOf(lowerNeedle, startIdx + 1)
        }
        return false
    }

    private fun selectBestFormVariant(
        initial: PokemonSpeciesEntry,
        catalog: List<PokemonSpeciesEntry>,
        fullText: String,
        heightM: Double,
        weightKg: Double,
        explicitBadge: String?
    ): PokemonSpeciesEntry {
        val siblings = catalog.filter {
            it.dexNumber == initial.dexNumber ||
                it.baseSpeciesName.equals(initial.baseSpeciesName, ignoreCase = true)
        }
        if (siblings.size <= 1) return initial

        val lowerText = fullText.lowercase(Locale.US)
        for (sib in siblings) {
            if (sib.name.contains("(") && lowerText.contains(sib.name.lowercase(Locale.US))) {
                return sib
            }
        }

        if (heightM <= 0.0 && weightKg <= 0.0) return initial

        val expectedRatio = when (explicitBadge) {
            "XXL" -> 1.60
            "XL" -> 1.35
            "XS" -> 0.65
            "XXS" -> 0.48
            else -> 1.00
        }

        if (heightM > 0.0) {
            val initialRatio = heightM / max(0.05, initial.baseHeight)
            val isSizeFormFamily = initial.dexNumber == 710 || initial.dexNumber == 711
            if (!isSizeFormFamily && initialRatio in 0.42..2.35) {
                if (weightKg <= 0.0 || (weightKg / max(0.05, initial.baseWeight)) in 0.25..2.95) {
                    return initial
                }
            }
        }

        return siblings.minByOrNull { cand ->
            val hErr = if (heightM > 0.0) {
                val hRatio = heightM / max(0.05, cand.baseHeight)
                val penalty = if (hRatio < 0.35 || hRatio > 2.45) 4.0 else 0.0
                abs(ln(max(0.05, hRatio) / expectedRatio)) + penalty
            } else {
                0.0
            }
            val wErr = if (weightKg > 0.0 && cand.baseWeight > 0.0) {
                val wRatio = weightKg / cand.baseWeight
                abs(ln(max(0.05, wRatio) / expectedRatio)) * 0.65
            } else {
                0.0
            }
            hErr + wErr
        } ?: initial
    }

    private fun fuzzyMatchSpeciesFromLines(
        lines: List<String>,
        catalog: List<PokemonSpeciesEntry>
    ): PokemonSpeciesEntry? {
        var bestSpecies: PokemonSpeciesEntry? = null
        var bestDist = Int.MAX_VALUE

        for (rawLine in lines) {
            val cleanedToken = rawLine.trim()
                .replace(Regex("[^A-Za-zÀ-ÖØ-öø-ÿ]"), "")
                .lowercase(Locale.US)
            if (cleanedToken.length < 5 || cleanedToken in uiStopWords) continue

            for (sp in catalog) {
                if (sp.name.contains("(")) continue
                val target = sp.baseSpeciesName.replace(Regex("[^A-Za-zÀ-ÖØ-öø-ÿ]"), "").lowercase(Locale.US)
                if (abs(target.length - cleanedToken.length) > 1) continue
                val dist = levenshtein(cleanedToken, target)
                if (dist <= 1 && dist < bestDist) {
                    bestDist = dist
                    bestSpecies = sp
                    if (dist == 0) return sp
                }
            }
        }
        return bestSpecies
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in a.indices) {
            curr[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                curr[j + 1] = min(min(curr[j] + 1, prev[j + 1] + 1), prev[j] + cost)
            }
            for (j in prev.indices) prev[j] = curr[j]
        }
        return prev[b.length]
    }
}

/**
 * Stateful 2-Step Scanner Linker matching Pokémon GO's real UI:
 * - Step 1 (Summary screen): captures Species + CP + Weight (kg) + Height (m) + XXL badge.
 * - Step 2 (Appraisal screen): Team Leader stands on the right and partially covers Height ("0.46m" -> "46m"),
 *   so Height is masked out on Appraisal (`heightM == 0.0`) and Step 2 matches Step 1 via Weight (kg)
 *   and CP (plus Species) whenever visible!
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
        val isSummaryFrame = !parsed.isAppraisalScreen && !parsed.ivVisible &&
            parsed.heightM > 0.0 && parsed.weightKg > 0.0
        val isAppraisalBarsFrame = parsed.ivVisible
        val isAppraisalIntroWithoutBars = parsed.isAppraisalScreen && !parsed.ivVisible

        // Appraisal intro speech bubble (before user taps once to show the 3 IV bars):
        // Height is masked out; never overwrite pendingSummary's exact height!
        if (isAppraisalIntroWithoutBars) {
            val active = currentActive ?: return null
            if (!active.ivLinked) {
                return active.copy(stepBadge = "Tap Screen for IV Bars")
            }
            return active
        }

        if (!isSummaryFrame && !isAppraisalBarsFrame) {
            return currentActive
        }

        if (isSummaryFrame) {
            // If returning from Appraisal back to the SAME Pokémon's Summary screen (to tap Rename),
            // preserve the already-linked exact IVs!
            val existing = currentActive
            if (existing != null && existing.ivLinked && isSameSummaryPokemon(existing, parsed)) {
                val refreshedNick = ShowcaseEngine.formatShowcaseNickname(
                    existing.speciesName,
                    existing.sizeClass,
                    existing.score.totalScore,
                    config
                )
                val updated = existing.copy(nickname = refreshedNick)
                currentActive = updated
                return updated
            }

            pendingSummary = parsed
            pendingSummaryAtMs = nowMs

            // Check if user scanned Appraisal first and just closed Appraisal back to Summary
            val appr = pendingAppraisal
            if (appr != null && (nowMs - pendingAppraisalAtMs) <= 120_000L && canLinkByWeightAndCp(parsed, appr)) {
                pendingAppraisal = null
                val badge = formatLinkBadge(parsed, appr)
                val built = buildActiveScan(
                    summary = parsed,
                    appraisal = appr,
                    ivLinked = true,
                    badge = badge,
                    config = config
                )
                currentActive = built
                return built
            }

            // Immediate Step 1 Summary readout so trainer can scroll rapidly through storage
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

        // Step 2: Appraisal IV Bars Frame (Height is masked out; match via Weight & CP!)
        pendingAppraisal = parsed
        pendingAppraisalAtMs = nowMs

        val sum = pendingSummary
        if (sum != null && (nowMs - pendingSummaryAtMs) <= 120_000L && canLinkByWeightAndCp(sum, parsed)) {
            val badge = formatLinkBadge(sum, parsed)
            val built = buildActiveScan(
                summary = sum,
                appraisal = parsed,
                ivLinked = true,
                badge = badge,
                config = config
            )
            currentActive = built
            return built
        }

        // Appraisal opened before Summary was scanned -> store IVs + visible Weight/CP and ask user to close Appraisal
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

    private fun isSameSummaryPokemon(active: ActivePokemonScan, summary: ParsedFrameResult): Boolean {
        if (active.cp != null && summary.cp != null && active.cp != summary.cp) return false
        if (abs(active.heightM - summary.heightM) > 0.015) return false
        if (abs(active.weightKg - summary.weightKg) > 0.05) return false
        val sumBase = summary.matchedSpecies?.baseSpeciesName ?: summary.speciesName.substringBefore(" (").trim()
        val actBase = active.speciesName.substringBefore(" (").trim()
        if (sumBase.isNotEmpty() && actBase.isNotEmpty() && !sumBase.equals(actBase, ignoreCase = true)) {
            return false
        }
        return true
    }

    /**
     * Matches Step 1 (Summary) and Step 2 (Appraisal) using Weight and CP (plus Species) whenever visible,
     * never relying on Appraisal height (which is occluded by the Team Leader on the right).
     */
    private fun canLinkByWeightAndCp(summary: ParsedFrameResult, appraisal: ParsedFrameResult): Boolean {
        if (summary.heightM <= 0.0 || summary.weightKg <= 0.0) return false

        // 1. Species check (if visible on both)
        val sumBase = summary.matchedSpecies?.baseSpeciesName
            ?: summary.speciesName.substringBefore(" (").trim()
        val appBase = appraisal.matchedSpecies?.baseSpeciesName
            ?: appraisal.speciesName.substringBefore(" (").trim()
        if (sumBase.isNotEmpty() && appBase.isNotEmpty() && !sumBase.equals(appBase, ignoreCase = true)) {
            return false
        }

        // 2. CP check (if visible on both — top center CP881 stays uncovered during Appraisal!)
        if (summary.cp != null && appraisal.cp != null && summary.cp != appraisal.cp) {
            return false
        }

        // 3. Weight check (if visible on Appraisal — left column 2.05kg stays uncovered by right-side Leader!)
        if (appraisal.weightKg > 0.0 && abs(summary.weightKg - appraisal.weightKg) > 0.05) {
            return false
        }

        return true
    }

    private fun formatLinkBadge(summary: ParsedFrameResult, appraisal: ParsedFrameResult): String {
        val matchedCp = if (summary.cp != null && appraisal.cp != null && summary.cp == appraisal.cp) {
            "CP${summary.cp}"
        } else {
            null
        }
        val matchedWeight = if (appraisal.weightKg > 0.0 && abs(summary.weightKg - appraisal.weightKg) <= 0.05) {
            String.format(Locale.US, "%.2fkg", summary.weightKg)
        } else {
            null
        }

        return when {
            matchedCp != null && matchedWeight != null -> "Linked $matchedCp · $matchedWeight ✓"
            matchedCp != null -> "Linked $matchedCp ✓"
            matchedWeight != null -> "Linked $matchedWeight ✓"
            else -> "IVs Linked ✓"
        }
    }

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
        // Always take height strictly from Summary (Appraisal height is masked out!)
        val h = if (summary.heightM > 0.0) summary.heightM else baseH * 1.55
        val w = if (summary.weightKg > 0.0) {
            summary.weightKg
        } else if (appraisal != null && appraisal.weightKg > 0.0) {
            appraisal.weightKg
        } else {
            baseW * 1.6
        }
        val cp = summary.cp ?: appraisal?.cp
        val atk = appraisal?.ivAttack ?: 10
        val def = appraisal?.ivDefense ?: 10
        val hp = appraisal?.ivHp ?: 10
        val sizeClass = when {
            summary.sizeClass == "XXL" || appraisal?.sizeClass == "XXL" -> "XXL"
            summary.hasExplicitSizeBadge -> summary.sizeClass
            appraisal?.hasExplicitSizeBadge == true -> appraisal.sizeClass
            else -> summary.sizeClass
        }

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
            cp = cp,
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
