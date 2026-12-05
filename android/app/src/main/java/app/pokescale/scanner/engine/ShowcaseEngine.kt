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
        PokemonSpeciesEntry(454, "Toxicroak", 1.3, 44.4, 1.5, 1.55),
        PokemonSpeciesEntry(710, "Pumpkaboo (Super)", 0.8, 15.0, 1.5, 1.75),
        PokemonSpeciesEntry(722, "Rowlet", 0.3, 1.5, 1.5, 1.55),
        PokemonSpeciesEntry(797, "Celesteela", 9.2, 999.9, 1.5, 2.0)
    )

    private val uiStopWords = setOf(
        "weight", "height", "tallest", "shortest", "heaviest", "lightest",
        "power", "candy", "stardust", "evolve", "lucky", "mighty",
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

    // Converts European decimal commas ONLY immediately before m/kg (e.g. "0,79 m" -> "0.79 m")
    private val euroDecimalUnitRegex = Regex(
        "([0-9]),([0-9]{1,2})(?=\\s*(?:m|kg)(?![a-zA-Z])|\\s*m\\s*(?:XXL|XXS|XL|XS))",
        RegexOption.IGNORE_CASE
    )

    // Summary decimal height (e.g. "0.46m", ".79m", "14.52 m", "0.79mXXL")
    private val summaryDecimalHeightRegex = Regex(
        "(?<![0-9])([0-9]{1,3}\\.[0-9]{1,3}|\\.[0-9]{2})\\s*m(?:(?=\\s*(?:XXL|XXS|XL|XS)(?![a-zA-Z]))|(?![a-zA-Z]))",
        RegexOption.IGNORE_CASE
    )

    // Summary whole-meter fallback for tall Pokémon whose height lands on .00 ( Pokémon GO prints "2m", "9m", "15m").
    // ONLY evaluated when isAppraisalMode == false AND intact "HEIGHT" label is visible, and checked against baseHeight!
    private val summaryWholeMeterHeightRegex = Regex(
        "(?<![0-9.])([1-9][0-9]{0,2})\\s*m(?:(?=\\s*(?:XXL|XXS|XL|XS)(?![a-zA-Z]))|(?![a-zA-Z]))",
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

    // Pokémon GO replaces HEIGHT with TALLEST/SHORTEST and WEIGHT with HEAVIEST/LIGHTEST on Pokédex size records
    private val intactHeightLabelRegex = Regex("\\b(?:HEIGHT|TALLEST|SHORTEST)\\b", RegexOption.IGNORE_CASE)
    private val intactWeightLabelRegex = Regex("\\b(?:WEIGHT|HEAVIEST|LIGHTEST)\\b", RegexOption.IGNORE_CASE)

    // Detects Team Leader Appraisal intro/outro speech bubble even before the 3 IV bars appear
    private val appraisalDialogueRegex = Regex(
        "\\b(?:check\\s+out\\s+your|want\\s+me\\s+to\\s+check|take\\s+a\\s+look|overall,\\s+your|size\\s+of\\s+your|biggest\\s+ones|in\\s+the\\s+world|colossal|whopper|teeny|tiny\\s+for|caught\\s+on)\\b",
        RegexOption.IGNORE_CASE
    )

    // Summary-only controls that are covered by the Appraisal card + Team Leader during Appraisal
    private val summaryBottomControlsRegex = Regex(
        "\\b(?:GYMS\\s*&\\s*RAIDS|TRAINER\\s*BATTLES|NEW\\s*ATTACK|POWER\\s+UP)\\b",
        RegexOption.IGNORE_CASE
    )

    // Matches Team Leader appraisal speech ("check out your Rowlet" / "Overall, your Steelix")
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

        // CP is intentionally ignored: tall Pokémon 3D sprites stand directly across the top CP arc,
        // causing fluctuating OCR digits across animation frames.

        // 1. Detect whether Pokémon GO is currently in Appraisal mode (either IV bars card OR Team Leader speech)
        val isAppraisalMode = detectAppraisalScreen(
            text = unitNormalized,
            appraisalBarsDetected = appraisal.detected,
            ocrLines = ocrLines,
            frameWidth = frameWidth,
            frameHeight = frameHeight
        )

        // 2. Mask out the right-side Height zone completely whenever Appraisal is active!
        //    (Team Leader Spark/Blanche/Candela stands on the right and clips "0.46m" into "46m".)
        //    On Summary (!isAppraisalMode), allow decimal heights from the right column even if a tall
        //    Pokémon's wing/tail touches a letter of "HEIGHT", while restricting whole-meter heights ("9m", "18m")
        //    strictly to frames with an intact "HEIGHT" label.
        val hasIntactHeightLabel = if (ocrLines.isNotEmpty() && frameWidth > 0 && frameHeight > 0) {
            ocrLines.any { line ->
                line.right >= (frameWidth * 0.55f).toInt() &&
                    line.centerY in (frameHeight * 0.25f)..(frameHeight * 0.85f) &&
                    intactHeightLabelRegex.containsMatchIn(line.text)
            }
        } else {
            intactHeightLabelRegex.containsMatchIn(unitNormalized)
        }

        val heightEffectiveText = if (isAppraisalMode) {
            ""
        } else if (ocrLines.isNotEmpty() && frameWidth > 0 && frameHeight > 0) {
            val rightColumnLines = ocrLines.filter { line ->
                line.right >= (frameWidth * 0.55f).toInt() &&
                    line.centerY in (frameHeight * 0.25f)..(frameHeight * 0.85f)
            }.joinToString("\n") { it.text }
            if (summaryDecimalHeightRegex.containsMatchIn(rightColumnLines) ||
                (hasIntactHeightLabel && summaryWholeMeterHeightRegex.containsMatchIn(rightColumnLines))
            ) {
                rightColumnLines
            } else {
                unitNormalized
            }
        } else {
            unitNormalized
        }

        val rawHeightVal = if (heightEffectiveText.isNotEmpty()) {
            summaryDecimalHeightRegex.find(heightEffectiveText)?.groupValues?.get(1)?.toDoubleOrNull()
                ?: if (hasIntactHeightLabel) {
                    summaryWholeMeterHeightRegex.find(heightEffectiveText)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                } else {
                    0.0
                }
        } else {
            0.0
        }

        // 3. Extract Weight from left column (remains uncovered during Appraisal intro and on tall/tagged cards!)
        val weightSourceText = if (ocrLines.isNotEmpty() && frameWidth > 0 && frameHeight > 0) {
            ocrLines.filter { line ->
                line.left <= (frameWidth * 0.45f).toInt() &&
                    line.centerY in (frameHeight * 0.25f)..(frameHeight * 0.85f)
            }.joinToString("\n") { it.text }.ifBlank { unitNormalized }
        } else {
            unitNormalized
        }
        val weightRaw = decimalWeightRegex.find(weightSourceText)?.groupValues?.get(1)
            ?: integerWeightRegex.find(weightSourceText)?.groupValues?.get(1)
            ?: decimalWeightRegex.find(unitNormalized)?.groupValues?.get(1)
            ?: integerWeightRegex.find(unitNormalized)?.groupValues?.get(1)
        val weightVal = weightRaw?.replace(",", "")?.toDoubleOrNull() ?: 0.0

        // 4. Extract explicit XXL / XL / XS / XXS badge (masking out right-column clipped badges during Appraisal)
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

        // 5. Match Species (supporting tall Pokémon whose 3D sprites overlap the upper card)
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

        // Plausibility guard: reject impossible OCR height spikes (> 3.6x or < 0.20x species base height)
        val heightVal = if (rawHeightVal > 0.0 && matched != null && matched.baseHeight > 0.0) {
            val ratio = rawHeightVal / matched.baseHeight
            if (ratio in 0.20..3.60) rawHeightVal else 0.0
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
            cp = null
        )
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
                it.left <= (frameWidth * 0.45f).toInt() &&
                    it.centerY in (frameHeight * 0.25f)..(frameHeight * 0.85f) &&
                    intactWeightLabelRegex.containsMatchIn(it.text)
            }
            val hasRightHeight = ocrLines.any {
                it.right >= (frameWidth * 0.55f).toInt() &&
                    it.centerY in (frameHeight * 0.25f)..(frameHeight * 0.85f) &&
                    intactHeightLabelRegex.containsMatchIn(it.text)
            }
            if (hasLeftWeight && !hasRightHeight && !summaryBottomControlsRegex.containsMatchIn(text)) {
                return true
            }
        } else {
            if (intactWeightLabelRegex.containsMatchIn(text) &&
                !intactHeightLabelRegex.containsMatchIn(text) &&
                !summaryBottomControlsRegex.containsMatchIn(text)
            ) {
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

        // 1. Spatial Name-Band Lines (widened to 14%..60% height for tall Pokémon / Mega / tagged cards)
        if (ocrLines.isNotEmpty() && frameHeight > 0 && frameWidth > 0) {
            val nameBandText = ocrLines.filter { line ->
                val yRel = line.centerY / frameHeight.toFloat()
                val xRel = line.centerX / frameWidth.toFloat()
                yRel in 0.14f..0.60f && xRel in 0.15f..0.85f &&
                    !line.text.contains("CANDY", ignoreCase = true)
            }.joinToString("\n") { stripTrailingPencilNoise(it.text) }

            findWholeWordSpecies(nameBandText, catalog)?.let { baseMatch ->
                return selectBestFormVariant(baseMatch, catalog, textWithoutCandy, heightM, weightKg, explicitBadge)
            }
        }

        // 2. Team Leader Appraisal Speech ("check out your Rowlet?" / "Overall, your Steelix")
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

        // 4. 1-Edit-Distance Fuzzy Token Fallback on Name lines (handles tall 3D sprite overlap on 1 character)
        val rawLines = if (ocrLines.isNotEmpty() && frameHeight > 0) {
            ocrLines
                .filter { (it.centerY / frameHeight.toFloat()) in 0.14f..0.62f }
                .map { stripTrailingPencilNoise(it.text) }
        } else {
            textWithoutCandy.lines().map { stripTrailingPencilNoise(it) }
        }
        fuzzyMatchSpeciesFromLines(rawLines, catalog)?.let { fuzzy ->
            return selectBestFormVariant(fuzzy, catalog, textWithoutCandy, heightM, weightKg, explicitBadge)
        }

        // 5. Last-Resort Candy Family Fallback (only when height is plausible for that base candy species)
        if (!candyHintToken.isNullOrBlank() && candyHintToken.length >= 3) {
            findWholeWordSpecies(candyHintToken, catalog)?.let { candySpecies ->
                val bestVariant = selectBestFormVariant(candySpecies, catalog, text, heightM, weightKg, explicitBadge)
                if (heightM <= 0.0 || (heightM / bestVariant.baseHeight) in 0.35..2.45) {
                    return bestVariant
                }
            }
        }

        return null
    }

    private fun stripTrailingPencilNoise(line: String): String =
        line.trim().replace(Regex("\\s+[ilI1/\\\\|✎]{1,2}$"), "").trim()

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
            "XXL" -> 1.62
            "XL" -> 1.35
            "XS" -> 0.65
            "XXS" -> 0.48
            else -> 1.00
        }

        if (heightM > 0.0) {
            val initialRatio = heightM / max(0.05, initial.baseHeight)
            val isSizeFormFamily = initial.dexNumber == 710 || initial.dexNumber == 711
            val maxExpectedForInitial = if (explicitBadge == "XXL") 2.25 else expectedRatio * 1.32
            if (!isSizeFormFamily && initialRatio in (expectedRatio * 0.68)..maxExpectedForInitial) {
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
            if (cleanedToken.length < 4 || cleanedToken in uiStopWords) continue

            for (sp in catalog) {
                if (sp.name.contains("(")) continue
                val target = sp.baseSpeciesName.replace(Regex("[^A-Za-zÀ-ÖØ-öø-ÿ]"), "").lowercase(Locale.US)
                val maxDist = if (target.length >= 7 && cleanedToken.length >= 5) 2 else 1
                if (abs(target.length - cleanedToken.length) > maxDist) continue
                val dist = levenshtein(cleanedToken, target)
                if (dist <= maxDist && dist < bestDist) {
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
 * Fresh-First 2-Step Scanner Linker:
 * 1. Ignores CP completely (tall Pokémon sprites stand directly across the top CP arc).
 * 2. Never caches previous scans once a new Weight is detected (`abs(newWeight - lastSeenWeightKg) > 0.01`):
 *    immediately wipes `pendingSummary`, `pendingAppraisal`, and `currentActive` so every Pokémon gets
 *    a 100% fresh scan!
 * 3. Masks out Height on Appraisal and links Summary -> Appraisal via Weight (when visible) + Species.
 */
class TwoStepScanLinker {
    private var lastSeenWeightKg: Double = 0.0
    private var pendingSummary: ParsedFrameResult? = null
    private var pendingSummaryAtMs: Long = 0L
    private var pendingAppraisal: ParsedFrameResult? = null
    private var pendingAppraisalAtMs: Long = 0L
    private var currentActive: ActivePokemonScan? = null

    @Volatile
    var didResetForNewWeight: Boolean = false
        private set

    fun processFrame(
        parsed: ParsedFrameResult,
        config: NamingPreferences,
        nowMs: Long = System.currentTimeMillis()
    ): ActivePokemonScan? {
        didResetForNewWeight = false

        // CRITICAL: The instant a new Weight is detected on screen, discard ALL cached previous scans!
        if (parsed.weightKg > 0.0) {
            if (lastSeenWeightKg > 0.0 && abs(parsed.weightKg - lastSeenWeightKg) > 0.01) {
                pendingSummary = null
                pendingAppraisal = null
                currentActive = null
                didResetForNewWeight = true
            }
            lastSeenWeightKg = parsed.weightKg
        }

        val isSummaryFrame = !parsed.isAppraisalScreen && !parsed.ivVisible &&
            parsed.heightM > 0.0 && parsed.weightKg > 0.0
        val isAppraisalBarsFrame = parsed.ivVisible
        val isAppraisalIntroWithoutBars = parsed.isAppraisalScreen && !parsed.ivVisible

        // Appraisal intro speech bubble (before user taps once to show the 3 IV bars):
        // Height is masked out; never overwrite pendingSummary's exact height!
        if (isAppraisalIntroWithoutBars) {
            val active = currentActive ?: return null
            if (!active.ivLinked && active.heightM > 0.0) {
                return active.copy(stepBadge = "Tap Screen for IV Bars")
            }
            return active
        }

        if (!isSummaryFrame && !isAppraisalBarsFrame) {
            return currentActive
        }

        if (isSummaryFrame) {
            // 1. Keep linked IVs if trainer just closed Appraisal back onto the EXACT same Summary
            val existing = currentActive
            if (existing != null && existing.ivLinked && isExactSameSummaryAfterAppraisal(existing, parsed)) {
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

            // 2. If trainer scanned Appraisal FIRST on this exact weight (e.g. swiped while Appraisal was open)
            //    and just closed Appraisal onto Summary, link those exact IVs immediately!
            val waitingApp = pendingAppraisal
            if (waitingApp != null && (nowMs - pendingAppraisalAtMs) <= 90_000L && canLinkByWeight(parsed, waitingApp)) {
                pendingAppraisal = null
                val badge = formatWeightLinkBadge(parsed, waitingApp)
                val linkedFromAppraisalFirst = buildActiveScan(
                    summary = parsed,
                    appraisal = waitingApp,
                    ivLinked = true,
                    badge = badge,
                    config = config
                )
                currentActive = linkedFromAppraisalFirst
                return linkedFromAppraisalFirst
            }

            // 3. Normal Step 1 Summary scan
            val freshSummaryScan = buildActiveScan(
                summary = parsed,
                appraisal = null,
                ivLinked = false,
                badge = "Step 1/2 · Tap Appraise",
                config = config
            )
            currentActive = freshSummaryScan
            return freshSummaryScan
        }

        // Step 2: Appraisal IV Bars Frame (Height is masked out; CP is ignored; match via Weight!)
        val sum = pendingSummary
        if (sum != null && (nowMs - pendingSummaryAtMs) <= 90_000L && canLinkByWeight(sum, parsed)) {
            pendingAppraisal = null
            val badge = formatWeightLinkBadge(sum, parsed)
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

        // Appraisal opened BEFORE Summary (e.g. trainer swiped while Appraisal was open):
        // Save pendingAppraisal for this weight and prompt to Close Appraisal WITHOUT fabricating a fake height/score!
        pendingAppraisal = parsed
        pendingAppraisalAtMs = nowMs
        val sp = parsed.matchedSpecies
        val speciesName = sp?.name ?: parsed.speciesName.ifEmpty { "Pokemon" }
        val waitingForHeight = ActivePokemonScan(
            speciesName = speciesName,
            cp = null,
            baseHeight = sp?.baseHeight ?: 1.0,
            baseWeight = sp?.baseWeight ?: 10.0,
            xxlMaxRatio = sp?.xxlMaxRatio ?: 1.75,
            heightM = 0.0,
            weightKg = parsed.weightKg,
            sizeClass = parsed.sizeClass,
            ivAttack = parsed.ivAttack,
            ivDefense = parsed.ivDefense,
            ivHp = parsed.ivHp,
            ivLinked = false,
            stepBadge = "IVs ${parsed.ivAttack}/${parsed.ivDefense}/${parsed.ivHp} · Close Appraisal",
            score = ShowcaseScoreResult(0, 0, 0, 0, 0, 0, 0),
            nickname = ""
        )
        currentActive = waitingForHeight
        return waitingForHeight
    }

    private fun isExactSameSummaryAfterAppraisal(
        active: ActivePokemonScan,
        summary: ParsedFrameResult
    ): Boolean {
        if (active.heightM <= 0.0) return false
        if (abs(active.weightKg - summary.weightKg) > 0.01) return false
        if (abs(active.heightM - summary.heightM) > 0.01) return false
        val sumBase = summary.matchedSpecies?.baseSpeciesName ?: summary.speciesName.substringBefore(" (").trim()
        val actBase = active.speciesName.substringBefore(" (").trim()
        if (sumBase.isNotEmpty() && actBase.isNotEmpty() && !sumBase.equals(actBase, ignoreCase = true)) {
            return false
        }
        return true
    }

    /**
     * Matches Summary and Appraisal using Weight (plus Species if visible),
     * completely ignoring CP and masking Appraisal height!
     */
    private fun canLinkByWeight(summary: ParsedFrameResult, appraisal: ParsedFrameResult): Boolean {
        if (summary.heightM <= 0.0 || summary.weightKg <= 0.0) return false

        // 1. Weight check (if visible on Appraisal — new weight already wiped pending state above!)
        if (appraisal.weightKg > 0.0 && abs(summary.weightKg - appraisal.weightKg) > 0.02) {
            return false
        }

        // 2. Species check (only if clearly detected on both)
        val sumBase = summary.matchedSpecies?.baseSpeciesName
            ?: summary.speciesName.substringBefore(" (").trim()
        val appBase = appraisal.matchedSpecies?.baseSpeciesName
            ?: appraisal.speciesName.substringBefore(" (").trim()
        if (sumBase.isNotEmpty() && appBase.isNotEmpty() && !sumBase.equals(appBase, ignoreCase = true)) {
            return false
        }

        return true
    }

    private fun formatWeightLinkBadge(summary: ParsedFrameResult, appraisal: ParsedFrameResult): String {
        return if (appraisal.weightKg > 0.0 && abs(summary.weightKg - appraisal.weightKg) <= 0.02) {
            String.format(Locale.US, "Linked %.2fkg ✓", summary.weightKg)
        } else {
            "IVs Linked ✓"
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
        val h = summary.heightM
        val w = if (summary.weightKg > 0.0) {
            summary.weightKg
        } else if (appraisal != null && appraisal.weightKg > 0.0) {
            appraisal.weightKg
        } else {
            baseW * 1.6
        }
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
            cp = null,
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
