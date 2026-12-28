package app.pokescale.scanner.engine

import android.content.Context
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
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
    val xxlMaxRatio: Double = 1.75,
    val types: List<String> = listOf("Normal"),
    val familyId: String = "",
    val candyName: String = "",
    val evolveCandyCost: Int? = null,
    val evolveCandyCostPurified: Int? = null,
    val freeTradeEvolve: Boolean = false,
    val baseAttack: Int = 0,
    val baseDefense: Int = 0,
    val baseStamina: Int = 0,
    val form: String = "",
    val eliteMoves: List<String> = emptyList(),
    val evolvesTo: List<String> = emptyList()
) {
    val baseSpeciesName: String
        get() = name.substringBefore(" (").trim()
}

data class NamingPreferences(
    val maxLength: Int = 12,
    val scoreDigits: Int = 4,
    val xxsScoreDigits: Int = 3,
    val order: String = "symbol-score-name",
    val separator: String = "",
    val lettersOnly: Boolean = true,
    val nameCase: String = "title",
    val appendHexIvs: Boolean = true,
    val ivFormat: String = "hex",
    val circledIvStyle: String = "15-black-rest-white",
    val perfectIvSymbol: String = "4*",
    val xxlSymbol: String = "X",
    val xlSymbol: String = "",
    val normalSymbol: String = "",
    val xsSymbol: String = "",
    val xxsSymbol: String = "x",
    val pvpGreatPrefix: String = "G",
    val pvpUltraPrefix: String = "U",
    val pvpDualMoveSymbol: String = "2",
    val pvpLegacyMoveSymbol: String = "+",
    val pvpShadowPrefix: String = "Ⓢ",
    val pvpPurifiedPrefix: String = "Ⓟ",
    val pvpRankDigits: Int = 0,
    val pvpDefaultXxlCombo: Boolean = true,
    val pvpDefaultXxsCombo: Boolean = true
) {
    fun symbolFor(sizeClass: String): String = when {
        sizeClass.equals("XXL", ignoreCase = true) -> xxlSymbol
        sizeClass.equals("XL", ignoreCase = true) -> xlSymbol
        sizeClass.equals("XS", ignoreCase = true) -> xsSymbol
        sizeClass.equals("XXS", ignoreCase = true) -> xxsSymbol
        else -> normalSymbol
    }

    fun digitsFor(sizeClass: String): Int =
        if (sizeClass.equals("XXS", ignoreCase = true)) xxsScoreDigits else scoreDigits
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
    val cp: Int?,
    val dualMoved: Boolean? = null,
    val legacyMove: Boolean = false,
    val isShadow: Boolean = false,
    val isPurified: Boolean = false,
    val isLucky: Boolean = false,
    val gender: PokemonGender = PokemonGender.UNKNOWN,
    val detectedMoves: List<String> = emptyList(),
    val moveOrderReliable: Boolean = false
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
    val ivsDetected: Boolean = ivLinked,
    val stepBadge: String,
    val score: ShowcaseScoreResult,
    val nickname: String,
    val dualMoved: Boolean = false,
    val legacyMove: Boolean = false,
    val isShadow: Boolean = false,
    val isPurified: Boolean = false,
    val isLucky: Boolean = false,
    val gender: PokemonGender = PokemonGender.UNKNOWN,
    val detectedMoves: List<String> = emptyList(),
    val confirmedSingleMoved: Boolean = false,
    val moveOrderReliable: Boolean = false
)

object ShowcaseEngine {

    private var cachedCatalog: List<PokemonSpeciesEntry>? = null

    private val fallbackCatalog = listOf(
        PokemonSpeciesEntry(13, "Weedle", 0.3, 3.2, 1.5, 1.75, listOf("Bug", "Poison"), "FAMILY_WEEDLE", "Weedle", 12, 10),
        PokemonSpeciesEntry(14, "Kakuna", 0.6, 10.0, 1.5, 1.75, listOf("Bug", "Poison"), "FAMILY_WEEDLE", "Weedle", 50, 45),
        PokemonSpeciesEntry(15, "Beedrill", 1.0, 29.5, 1.5, 1.75, listOf("Bug", "Poison"), "FAMILY_WEEDLE", "Weedle", null),
        PokemonSpeciesEntry(16, "Pidgey", 0.3, 1.8, 1.5, 1.75, listOf("Normal", "Flying"), "FAMILY_PIDGEY", "Pidgey", 12, 10),
        PokemonSpeciesEntry(17, "Pidgeotto", 1.1, 30.0, 1.5, 1.75, listOf("Normal", "Flying"), "FAMILY_PIDGEY", "Pidgey", 50, 45),
        PokemonSpeciesEntry(18, "Pidgeot", 1.5, 39.5, 1.5, 1.75, listOf("Normal", "Flying"), "FAMILY_PIDGEY", "Pidgey", null),
        PokemonSpeciesEntry(39, "Jigglypuff", 0.5, 5.5, 1.5, 1.75, listOf("Normal", "Fairy"), "FAMILY_JIGGLYPUFF", "Jigglypuff", 50),
        PokemonSpeciesEntry(43, "Oddish", 0.5, 5.4, 1.5, 1.55, listOf("Grass", "Poison"), "FAMILY_ODDISH", "Oddish", 25, 22),
        PokemonSpeciesEntry(95, "Onix", 8.8, 210.0, 1.5, 1.75, listOf("Rock", "Ground"), "FAMILY_ONIX", "Onix", 50, 45),
        PokemonSpeciesEntry(103, "Exeggutor (Alolan)", 10.9, 415.6, 1.5, 2.0, listOf("Grass", "Dragon"), "FAMILY_EXEGGCUTE", "Exeggcute", null),
        PokemonSpeciesEntry(130, "Gyarados", 6.5, 235.0, 1.5, 2.0, listOf("Water", "Flying"), "FAMILY_MAGIKARP", "Magikarp", null),
        PokemonSpeciesEntry(143, "Snorlax", 2.1, 460.0, 1.5, 1.75, listOf("Normal"), "FAMILY_SNORLAX", "Snorlax", null),
        PokemonSpeciesEntry(208, "Steelix", 9.2, 400.0, 1.5, 2.0, listOf("Steel", "Ground"), "FAMILY_ONIX", "Onix", null),
        PokemonSpeciesEntry(321, "Wailord", 14.5, 398.0, 1.5, 2.0, listOf("Water"), "FAMILY_WAILMER", "Wailmer", null),
        PokemonSpeciesEntry(384, "Rayquaza", 7.0, 206.5, 1.5, 2.0, listOf("Dragon", "Flying"), "FAMILY_RAYQUAZA", "Rayquaza", null),
        PokemonSpeciesEntry(445, "Garchomp", 1.9, 95.0, 1.5, 1.75, listOf("Dragon", "Ground"), "FAMILY_GIBLE", "Gible", null),
        PokemonSpeciesEntry(454, "Toxicroak", 1.3, 44.4, 1.5, 1.55, listOf("Poison", "Fighting"), "FAMILY_CROAGUNK", "Croagunk", null),
        PokemonSpeciesEntry(710, "Pumpkaboo (Super)", 0.8, 15.0, 1.5, 1.75, listOf("Ghost", "Grass"), "FAMILY_PUMPKABOO", "Pumpkaboo", 200, null, true),
        PokemonSpeciesEntry(722, "Rowlet", 0.3, 1.5, 1.5, 1.55, listOf("Grass", "Flying"), "FAMILY_ROWLET", "Rowlet", 25),
        PokemonSpeciesEntry(797, "Celesteela", 9.2, 999.9, 1.5, 2.0, listOf("Steel", "Flying"), "FAMILY_CELESTEELA", "Celesteela", null)
    )

    private val pokemonTypesSet = setOf(
        "normal", "fire", "water", "grass", "electric", "ice",
        "fighting", "poison", "ground", "flying", "psychic", "bug",
        "rock", "ghost", "dragon", "dark", "steel", "fairy"
    )

    private val uiStopWords = setOf(
        "weight", "height", "tallest", "shortest", "heaviest", "lightest",
        "power", "candy", "stardust", "evolve", "lucky", "mighty", "energy",
        "attack", "defense", "defence", "normal", "appraise", "purify",
        "charged", "fast", "transfer", "favorite", "trainer", "caught", "hatched",
        "pokemon", "pokémon", "overall", "stats", "colossal", "whopper",
        "teeny", "tiny", "massive", "mega", "primal", "fusion", "dynamax",
        "gigantamax", "showcase", "showcasexxl", "battles", "gyms", "raids"
    )

    // Strictly Male-only species (Dex #) — includes Nidoran♂ line, Mothim, Gallade, and single-gender species
    private val maleOnlyDexNumbers = setOf(
        32, 33, 34, // Nidoran♂, Nidorino, Nidoking
        106, 107, 128, 236, 237, 313, 381,
        414, // Mothim (Burmy candy branch)
        475, // Gallade (Ralts candy branch)
        538, 539, 627, 628, 641, 642, 645,
        859, 860, 861,
        1014, 1015, 1016
    )

    // Strictly Female-only species (Dex #) — includes Nidoran♀ line, Wormadam, Vespiquen, Froslass, Salazzle
    private val femaleOnlyDexNumbers = setOf(
        29, 30, 31, // Nidoran♀, Nidorina, Nidoqueen
        113, 115, 124, 238, 241, 242, 314, 380,
        413, // Wormadam (Burmy candy branch)
        416, // Vespiquen (Combee candy branch — Male Combee cannot evolve!)
        440,
        478, // Froslass (Snorunt candy branch)
        488, 548, 549, 629, 630, 669, 670, 671,
        758, // Salazzle (Salandit candy branch — Male Salandit cannot evolve!)
        761, 762, 763, 856, 857, 858, 868, 869, 905, 957, 958, 959, 1017
    )

    fun requiredGenderForSpecies(sp: PokemonSpeciesEntry): PokemonGender {
        if (sp.dexNumber in maleOnlyDexNumbers) return PokemonGender.MALE
        if (sp.dexNumber in femaleOnlyDexNumbers) return PokemonGender.FEMALE
        val formUpper = sp.form.trim().uppercase(Locale.US)
        if (formUpper == "MALE") return PokemonGender.MALE
        if (formUpper == "FEMALE") return PokemonGender.FEMALE
        val lowerName = sp.name.lowercase(Locale.US)
        if (lowerName.contains("♂") || lowerName.contains(" male") || lowerName.contains("(male)")) {
            return PokemonGender.MALE
        }
        if (lowerName.contains("♀") || lowerName.contains(" female") || lowerName.contains("(female)")) {
            return PokemonGender.FEMALE
        }
        return PokemonGender.UNKNOWN
    }

    fun isGenderCompatible(sp: PokemonSpeciesEntry, observedGender: PokemonGender): Boolean {
        if (observedGender == PokemonGender.UNKNOWN) return true
        val req = requiredGenderForSpecies(sp)
        return req == PokemonGender.UNKNOWN || req == observedGender
    }

    private fun inferGenderFromOcrText(text: String): PokemonGender {
        val hasMale = text.contains('♂')
        val hasFemale = text.contains('♀')
        return when {
            hasMale && !hasFemale -> PokemonGender.MALE
            hasFemale && !hasMale -> PokemonGender.FEMALE
            else -> PokemonGender.UNKNOWN
        }
    }

    fun loadSpeciesCatalog(context: Context): List<PokemonSpeciesEntry> {
        cachedCatalog?.let { return it }
        val loaded = try {
            val raw = context.assets.open("speciesSeed.json").bufferedReader().use { it.readText() }
            val root = JSONObject(raw)
            val arr = root.getJSONArray("species")
            val list = ArrayList<PokemonSpeciesEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val spName = obj.getString("name")
                val baseSpName = spName.substringBefore(" (").trim()
                val typesArr = obj.optJSONArray("types")
                val parsedTypes = ArrayList<String>(2)
                if (typesArr != null) {
                    for (t in 0 until typesArr.length()) {
                        val tv = typesArr.optString(t).trim()
                        if (tv.isNotEmpty()) parsedTypes.add(tv)
                    }
                }
                val evolveCost = if (!obj.isNull("evolveCandyCost") && obj.has("evolveCandyCost")) {
                    val v = obj.optInt("evolveCandyCost", -1)
                    if (v > 0) v else null
                } else {
                    null
                }
                val purifiedCost = if (!obj.isNull("evolveCandyCostPurified") && obj.has("evolveCandyCostPurified")) {
                    val v = obj.optInt("evolveCandyCostPurified", -1)
                    if (v > 0) v else null
                } else {
                    null
                }
                val eliteArr = obj.optJSONArray("eliteMoves")
                val parsedEliteMoves = ArrayList<String>()
                if (eliteArr != null) {
                    for (e in 0 until eliteArr.length()) {
                        val mv = eliteArr.optString(e).trim()
                        if (mv.isNotEmpty()) parsedEliteMoves.add(mv)
                    }
                }
                val evoArr = obj.optJSONArray("evolvesTo")
                val parsedEvolvesTo = ArrayList<String>()
                if (evoArr != null) {
                    for (e in 0 until evoArr.length()) {
                        val ev = evoArr.optString(e).trim()
                        if (ev.isNotEmpty()) parsedEvolvesTo.add(ev)
                    }
                }
                list.add(
                    PokemonSpeciesEntry(
                        dexNumber = obj.optInt("dexNumber", i + 1),
                        name = spName,
                        baseHeight = obj.optDouble("baseHeight", 1.0),
                        baseWeight = obj.optDouble("baseWeight", 10.0),
                        xxlThresholdRatio = obj.optDouble("xxlThresholdRatio", 1.50),
                        xxlMaxRatio = obj.optDouble("xxlMaxRatio", 1.75),
                        types = if (parsedTypes.isNotEmpty()) parsedTypes else listOf("Normal"),
                        familyId = obj.optString("familyId", ""),
                        candyName = obj.optString("candyName", baseSpName).ifBlank { baseSpName },
                        evolveCandyCost = evolveCost,
                        evolveCandyCostPurified = purifiedCost,
                        freeTradeEvolve = obj.optBoolean("freeTradeEvolve", false),
                        baseAttack = obj.optInt("baseAttack", 0),
                        baseDefense = obj.optInt("baseDefense", 0),
                        baseStamina = obj.optInt("baseStamina", 0),
                        form = obj.optString("form", ""),
                        eliteMoves = parsedEliteMoves,
                        evolvesTo = parsedEvolvesTo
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

    const val NAMING_CONFIG_JSON_KEY = "naming_config_json"
    const val NAMING_CONFIG_UPDATED_AT_MS_KEY = "naming_config_updated_at_ms"

    fun parseNamingPreferencesJson(rawJson: String?): NamingPreferences? {
        if (rawJson.isNullOrBlank()) return null
        return try {
            val obj = JSONObject(rawJson)
            val symbols = obj.optJSONObject("symbols")
            val pvpObj = obj.optJSONObject("pvpNaming")
            val hasXxsDigits = obj.has("xxsScoreDigits")
            val rawXxsSym = symbols?.optString("XXS", "x")
            val resolvedXxsSym = when {
                rawXxsSym == null -> "x"
                !hasXxsDigits && rawXxsSym.isEmpty() -> "x"
                else -> rawXxsSym
            }
            val rawIvFormat = obj.optString("ivFormat", "hex")
            val resolvedIvFormat = if (rawIvFormat == "circled") "circled" else "hex"
            val rawCircledStyle = obj.optString("circledIvStyle", "15-black-rest-white")
            val resolvedCircledStyle = when (rawCircledStyle) {
                "all-black", "all-white", "15-black-rest-white" -> rawCircledStyle
                else -> "15-black-rest-white"
            }
            val resolvedPerfectSym = if (obj.has("perfectIvSymbol")) {
                val migrated = obj.optString("perfectIvSymbol", "4*").replace("💯", "¹⁰⁰")
                takeCodePoints(migrated, 4)
            } else {
                "4*"
            }
            NamingPreferences(
                maxLength = obj.optInt("maxLength", 12).coerceIn(4, 20),
                scoreDigits = obj.optInt("scoreDigits", 4).coerceIn(0, 5),
                xxsScoreDigits = obj.optInt("xxsScoreDigits", 3).coerceIn(0, 5),
                order = obj.optString("order", "symbol-score-name"),
                separator = obj.optString("separator", ""),
                lettersOnly = obj.optBoolean("lettersOnly", true),
                nameCase = obj.optString("nameCase", "title"),
                appendHexIvs = obj.optBoolean("appendHexIvs", true),
                ivFormat = resolvedIvFormat,
                circledIvStyle = resolvedCircledStyle,
                perfectIvSymbol = resolvedPerfectSym,
                xxlSymbol = symbols?.optString("XXL", "X") ?: "X",
                xlSymbol = symbols?.optString("XL", "") ?: "",
                normalSymbol = symbols?.optString("Normal", "") ?: "",
                xsSymbol = symbols?.optString("XS", "") ?: "",
                xxsSymbol = resolvedXxsSym,
                pvpGreatPrefix = pvpObj?.optString("greatPrefix", "G")?.ifEmpty { "G" } ?: "G",
                pvpUltraPrefix = pvpObj?.optString("ultraPrefix", "U")?.ifEmpty { "U" } ?: "U",
                pvpDualMoveSymbol = pvpObj?.optString("dualMoveSymbol", "2") ?: "2",
                pvpLegacyMoveSymbol = pvpObj?.optString("legacyMoveSymbol", "+") ?: "+",
                pvpShadowPrefix = if (pvpObj != null && pvpObj.has("shadowPrefix")) {
                    takeCodePoints(pvpObj.optString("shadowPrefix", "Ⓢ"), 2)
                } else {
                    "Ⓢ"
                },
                pvpPurifiedPrefix = if (pvpObj != null && pvpObj.has("purifiedPrefix")) {
                    takeCodePoints(pvpObj.optString("purifiedPrefix", "Ⓟ"), 2)
                } else {
                    "Ⓟ"
                },
                pvpRankDigits = (pvpObj?.optInt("rankDigits", 0) ?: 0).coerceIn(0, 3),
                pvpDefaultXxlCombo = if (pvpObj != null && pvpObj.has("defaultXxsCombo")) {
                    pvpObj.optBoolean("defaultXxlCombo", true)
                } else {
                    true
                },
                pvpDefaultXxsCombo = pvpObj?.optBoolean("defaultXxsCombo", true) ?: true
            )
        } catch (_: Exception) {
            null
        }
    }

    fun serializeNamingPreferencesToJsonObject(prefs: NamingPreferences): JSONObject {
        val symbolsObj = JSONObject().apply {
            put("XXL", prefs.xxlSymbol)
            put("XL", prefs.xlSymbol)
            put("Normal", prefs.normalSymbol)
            put("XS", prefs.xsSymbol)
            put("XXS", prefs.xxsSymbol)
        }
        val pvpObj = JSONObject().apply {
            put("greatPrefix", prefs.pvpGreatPrefix)
            put("ultraPrefix", prefs.pvpUltraPrefix)
            put("dualMoveSymbol", prefs.pvpDualMoveSymbol)
            put("legacyMoveSymbol", prefs.pvpLegacyMoveSymbol)
            put("shadowPrefix", prefs.pvpShadowPrefix)
            put("purifiedPrefix", prefs.pvpPurifiedPrefix)
            put("rankDigits", prefs.pvpRankDigits)
            put("defaultXxlCombo", prefs.pvpDefaultXxlCombo)
            put("defaultXxsCombo", prefs.pvpDefaultXxsCombo)
        }
        return JSONObject().apply {
            put("maxLength", prefs.maxLength)
            put("scoreDigits", prefs.scoreDigits)
            put("xxsScoreDigits", prefs.xxsScoreDigits)
            put("order", prefs.order)
            put("separator", prefs.separator)
            put("lettersOnly", prefs.lettersOnly)
            put("nameCase", prefs.nameCase)
            put("appendHexIvs", prefs.appendHexIvs)
            put("ivFormat", prefs.ivFormat)
            put("circledIvStyle", prefs.circledIvStyle)
            put("perfectIvSymbol", prefs.perfectIvSymbol)
            put("symbols", symbolsObj)
            put("pvpNaming", pvpObj)
        }
    }

    fun saveNamingPreferences(
        context: Context,
        prefs: NamingPreferences,
        updatedAtMs: Long = System.currentTimeMillis()
    ) {
        val json = serializeNamingPreferencesToJsonObject(prefs).toString()
        context.getSharedPreferences("pokescale_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString(NAMING_CONFIG_JSON_KEY, json)
            .putLong(NAMING_CONFIG_UPDATED_AT_MS_KEY, updatedAtMs.coerceAtLeast(0L))
            .apply()
    }

    fun loadNamingPreferencesUpdatedAtMs(context: Context): Long {
        return context.getSharedPreferences("pokescale_prefs", Context.MODE_PRIVATE)
            .getLong(NAMING_CONFIG_UPDATED_AT_MS_KEY, 0L)
            .coerceAtLeast(0L)
    }

    fun loadNamingPreferences(context: Context): NamingPreferences {
        val prefs = context.getSharedPreferences("pokescale_prefs", Context.MODE_PRIVATE)
        val rawJson = prefs.getString(NAMING_CONFIG_JSON_KEY, null)
        return parseNamingPreferencesJson(rawJson) ?: NamingPreferences()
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

    private val whiteCircledIvs = arrayOf(
        "⓪", "①", "②", "③", "④", "⑤", "⑥", "⑦",
        "⑧", "⑨", "⑩", "⑪", "⑫", "⑬", "⑭", "⑮"
    )

    private val blackCircledIvs = arrayOf(
        "⓿", "❶", "❷", "❸", "❹", "❺", "❻", "❼",
        "❽", "❾", "❿", "⓫", "⓬", "⓭", "⓮", "⓯"
    )

    fun codePointCountOf(value: String): Int =
        if (value.isEmpty()) 0 else value.codePointCount(0, value.length)

    fun takeCodePoints(value: String, maxCodePoints: Int): String {
        if (maxCodePoints <= 0 || value.isEmpty()) return ""
        val totalCp = value.codePointCount(0, value.length)
        if (totalCp <= maxCodePoints) return value
        val endIdx = value.offsetByCodePoints(0, maxCodePoints)
        return value.substring(0, endIdx)
    }

    fun formatIvSuffix(
        ivAttack: Int,
        ivDefense: Int,
        ivHp: Int,
        ivFormat: String = "hex",
        circledIvStyle: String = "15-black-rest-white",
        perfectIvSymbol: String = "4*"
    ): String {
        val atk = ivAttack.coerceIn(0, 15)
        val def = ivDefense.coerceIn(0, 15)
        val hp = ivHp.coerceIn(0, 15)
        val trimmedPerfect = takeCodePoints(perfectIvSymbol.replace("💯", "¹⁰⁰"), 4)
        if (atk == 15 && def == 15 && hp == 15 && trimmedPerfect.isNotEmpty()) {
            return trimmedPerfect
        }
        if (ivFormat == "circled") {
            fun encodeCircled(v: Int): String = when (circledIvStyle) {
                "all-black" -> blackCircledIvs[v]
                "all-white" -> whiteCircledIvs[v]
                else -> if (v == 15) blackCircledIvs[15] else whiteCircledIvs[v]
            }
            return "${encodeCircled(atk)}${encodeCircled(def)}${encodeCircled(hp)}"
        }
        val hexChars = "0123456789ABCDEF"
        val a = hexChars[atk]
        val d = hexChars[def]
        val h = hexChars[hp]
        return "$a$d$h"
    }

    fun formatIvHexSuffix(ivAttack: Int, ivDefense: Int, ivHp: Int): String {
        val atk = ivAttack.coerceIn(0, 15)
        val def = ivDefense.coerceIn(0, 15)
        val hp = ivHp.coerceIn(0, 15)
        if (atk == 15 && def == 15 && hp == 15) {
            return "4*"
        }
        return formatIvSuffix(atk, def, hp, ivFormat = "hex", perfectIvSymbol = "4*")
    }

    fun getFormVariants(
        catalog: List<PokemonSpeciesEntry>,
        speciesName: String
    ): List<PokemonSpeciesEntry> {
        val baseName = speciesName.substringBefore(" (").trim().lowercase(Locale.US)
        if (baseName.isEmpty()) return emptyList()
        val matched = catalog.firstOrNull { it.name.equals(speciesName.trim(), ignoreCase = true) }
            ?: catalog.firstOrNull { it.baseSpeciesName.lowercase(Locale.US) == baseName }
        val siblings = catalog.filter { sp ->
            if (matched != null) {
                sp.dexNumber == matched.dexNumber || sp.baseSpeciesName.lowercase(Locale.US) == baseName
            } else {
                sp.baseSpeciesName.lowercase(Locale.US) == baseName
            }
        }
        if (siblings.size <= 1) return siblings
        val dex = matched?.dexNumber ?: siblings.first().dexNumber
        if ((dex == 710 || dex == 711 || dex == 718) && siblings.any { it.name.contains("(") }) {
            val namedOnly = siblings.filter { it.name.contains("(") }
            if (dex == 710 || dex == 711) {
                val sizeOrder = listOf("small", "average", "large", "super")
                return namedOnly.sortedBy {
                    sizeOrder.indexOf(formatFormChipLabel(it.name).lowercase(Locale.US))
                }
            }
            return namedOnly
        }
        return siblings
    }

    fun formatFormChipLabel(speciesName: String): String {
        val openIdx = speciesName.indexOf('(')
        val closeIdx = speciesName.indexOf(')', openIdx + 1)
        return if (openIdx >= 0 && closeIdx > openIdx + 1) {
            speciesName.substring(openIdx + 1, closeIdx).trim()
        } else {
            "Base"
        }
    }

    fun shouldPrependSizeInfo(sizeClass: String, forceIncludeXlSize: Boolean = false): Boolean {
        if (sizeClass.equals("XXL", ignoreCase = true) || sizeClass.equals("XXS", ignoreCase = true)) {
            return true
        }
        if (sizeClass.equals("XL", ignoreCase = true) && forceIncludeXlSize) {
            return true
        }
        return false
    }

    fun shouldShowShowcaseScore(sizeClass: String, includeXlScore: Boolean = false): Boolean {
        if (sizeClass.equals("Normal", ignoreCase = true) || sizeClass.equals("XS", ignoreCase = true)) {
            return false
        }
        if (sizeClass.equals("XXL", ignoreCase = true) || sizeClass.equals("XXS", ignoreCase = true)) {
            return true
        }
        if (sizeClass.equals("XL", ignoreCase = true)) {
            return includeXlScore
        }
        return false
    }

    fun formatShowcaseNickname(
        speciesName: String,
        sizeClass: String,
        totalScore: Int,
        config: NamingPreferences = NamingPreferences(),
        ivAttack: Int = 10,
        ivDefense: Int = 10,
        ivHp: Int = 10,
        includeHexIvs: Boolean = false,
        forceIncludeSize: Boolean = false,
        ivsOnly: Boolean = false,
        dualMoved: Boolean = false,
        legacyMove: Boolean = false,
        isShadow: Boolean = false,
        isPurified: Boolean = false
    ): String {
        val maxLen = config.maxLength.coerceIn(4, 20)
        val includeSize = !ivsOnly && shouldPrependSizeInfo(sizeClass, forceIncludeSize)
        val symbolPart = if (includeSize) takeCodePoints(config.symbolFor(sizeClass), maxLen) else ""
        val clamped = totalScore.coerceIn(0, 99999)
        val padDigits = config.digitsFor(sizeClass).coerceIn(0, 5)
        val scorePart = if (includeSize) {
            if (padDigits > 0) {
                clamped.toString().padStart(padDigits, '0')
            } else {
                clamped.toString()
            }
        } else {
            ""
        }
        val sep = config.separator
        val ivPart = if (includeHexIvs && config.appendHexIvs) {
            formatIvSuffix(
                ivAttack = ivAttack,
                ivDefense = ivDefense,
                ivHp = ivHp,
                ivFormat = config.ivFormat,
                circledIvStyle = config.circledIvStyle,
                perfectIvSymbol = config.perfectIvSymbol
            )
        } else {
            ""
        }
        val statusPrefix = when {
            isPurified -> takeCodePoints(config.pvpPurifiedPrefix, 2)
            isShadow -> takeCodePoints(config.pvpShadowPrefix, 2)
            else -> ""
        }
        val moveSuffix = (if (dualMoved) config.pvpDualMoveSymbol else "") +
            (if (legacyMove) config.pvpLegacyMoveSymbol else "")
        val normalizedName = normalizeSpeciesForNickname(speciesName, config.lettersOnly, config.nameCase)

        fun ordered(namePart: String): List<String> {
            val raw = when (config.order) {
                "score-symbol-name" -> listOf(scorePart, symbolPart, namePart, ivPart)
                "name-symbol-score" -> listOf(namePart, symbolPart, scorePart, ivPart)
                else -> listOf(symbolPart, scorePart, namePart, ivPart)
            }
            return raw.filter { it.isNotEmpty() }
        }

        val nonNameSegs = ordered("")
        val sepCpLen = codePointCountOf(sep)
        val fixedLen = nonNameSegs.sumOf { codePointCountOf(it) } +
            codePointCountOf(statusPrefix) +
            codePointCountOf(moveSuffix) +
            if (nonNameSegs.size > 1) sepCpLen * (nonNameSegs.size - 1) else 0
        val extraSep = if (nonNameSegs.isNotEmpty() && (normalizedName.isNotEmpty() || statusPrefix.isNotEmpty())) sepCpLen else 0
        val availableForName = max(0, maxLen - fixedLen - extraSep)
        val nameSlice = takeCodePoints(normalizedName, availableForName)

        return takeCodePoints(ordered(statusPrefix + nameSlice).joinToString(sep) + moveSuffix, maxLen)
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

    private val euroDecimalUnitRegex = Regex(
        "([0-9]),([0-9]{1,2})(?=\\s*(?:m|kg)(?![a-zA-Z])|\\s*m\\s*(?:XXL|XXS|XL|XS))",
        RegexOption.IGNORE_CASE
    )

    private val summaryDecimalHeightRegex = Regex(
        "(?<![0-9])([0-9]{1,3}\\.[0-9]{1,3}|\\.[0-9]{2})\\s*m(?:(?=\\s*(?:XXL|XXS|XL|XS)(?![a-zA-Z]))|(?![a-zA-Z]))",
        RegexOption.IGNORE_CASE
    )

    private val summaryWholeMeterHeightRegex = Regex(
        "(?<![0-9.])([1-9][0-9]{0,2})\\s*m(?:(?=\\s*(?:XXL|XXS|XL|XS)(?![a-zA-Z]))|(?![a-zA-Z]))",
        RegexOption.IGNORE_CASE
    )

    private val decimalWeightRegex = Regex(
        "(?<![0-9])([0-9]{1,4}(?:,[0-9]{3})*\\.[0-9]{1,3}|\\.[0-9]{1,3})\\s*kg(?![a-zA-Z])",
        RegexOption.IGNORE_CASE
    )
    private val integerWeightRegex = Regex(
        "(?<![0-9.])([0-9]{1,4}(?:,[0-9]{3})*)\\s*kg(?![a-zA-Z])",
        RegexOption.IGNORE_CASE
    )

    // Captures "<SPECIES> CANDY" / "<SPECIES> CANDY XL" (including 2-word species like MR. MIME CANDY and NIDORAN♂/♀ with possible OCR garbles)
    private val candyLineRegex = Regex(
        "\\b([A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:[°+*?09])?(?:\\s+[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:[°+*?09])?)?)\\s+CANDY(?:\\s*XL)?\\b",
        RegexOption.IGNORE_CASE
    )
    // Strips "<SPECIES> MEGA ENERGY" / "PRIMAL ENERGY" / "FUSION ENERGY" so e.g. "BEEDRILL MEGA ENERGY" never overrides Weedle!
    private val megaEnergyLineRegex = Regex(
        "\\b[A-Za-zÀ-ÖØ-öø-ÿ'.-]+(?:\\s+[A-Za-zÀ-ÖØ-öø-ÿ'.-]+)?\\s+(?:MEGA|PRIMAL|FUSION|SOLAR|LUNAR|CROWNED(?:\\s+SWORD|\\s+SHIELD)?)\\s+ENERGY\\b",
        RegexOption.IGNORE_CASE
    )
    private val candyXlPhraseRegex = Regex("\\b(?:CANDY\\s*XL|XL\\s*CANDY)\\b", RegexOption.IGNORE_CASE)

    private val sizeBadgeRegex = Regex(
        "(?:^|[^A-Za-z]|[0-9]\\s*m\\s*)(XXL|XXS|XX5|XL|XS)(?![A-Za-z0-9])",
        RegexOption.IGNORE_CASE
    )

    private fun sizeBadgePriority(token: String): Int = when (token.uppercase(Locale.US)) {
        "XXL" -> 4
        "XXS", "XX5" -> 3
        "XL" -> 2
        "XS" -> 1
        else -> 0
    }

    private fun normalizeSizeBadgeToken(token: String): String =
        if (token.equals("XX5", ignoreCase = true)) "XXS" else token.uppercase(Locale.US)

    private val badgeControlsTruncateRegex = Regex(
        "\\b(?:STARDUST|POWER\\s+UP|EVOLVE|GYMS\\s*&\\s*RAIDS|TRAINER\\s+BATTLES)\\b",
        RegexOption.IGNORE_CASE
    )
    private val badgeMeasurementPresenceRegex = Regex(
        "\\b(?:WEIGHT|HEIGHT|HEAVIEST|LIGHTEST|TALLEST|SHORTEST)\\b|[0-9]\\s*(?:kg|m)\\b",
        RegexOption.IGNORE_CASE
    )
    private val badgeCandyOrDustLineRegex = Regex(
        "\\b(?:CANDY|STARDUST)\\b",
        RegexOption.IGNORE_CASE
    )

    private fun cleanBadgeNoise(text: String): String {
        val truncated = if (badgeMeasurementPresenceRegex.containsMatchIn(text)) {
            val cutPositions = listOfNotNull(
                badgeControlsTruncateRegex.find(text)?.range?.first,
                candyLineRegex.find(text)?.range?.first
            )
            val minCut = cutPositions.minOrNull()
            if (minCut != null && minCut > 0) text.substring(0, minCut) else text
        } else {
            text
        }

        val lines = truncated.lines()
        val filteredLines = ArrayList<String>(lines.size)
        var linesSinceCandyOrDust = Int.MAX_VALUE
        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (badgeCandyOrDustLineRegex.containsMatchIn(trimmed)) {
                linesSinceCandyOrDust = 0
            } else if (linesSinceCandyOrDust < Int.MAX_VALUE) {
                linesSinceCandyOrDust++
            }
            if (linesSinceCandyOrDust in 1..3 && trimmed.equals("XL", ignoreCase = true)) {
                continue
            }
            filteredLines.add(rawLine)
        }
        val rejoined = filteredLines.joinToString("\n")

        return candyXlPhraseRegex.replace(
            candyLineRegex.replace(
                megaEnergyLineRegex.replace(rejoined, " "),
                " "
            ),
            " "
        )
            .replace(Regex("\\bShowcase(?:XXL|XXS|XL|XS)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\b(?:XXL|XXS|XL|XS)\\s+Size\\b", RegexOption.IGNORE_CASE), " ")
    }

    private fun extractExplicitSizeBadge(
        badgeCleaned: String,
        ocrLines: List<OcrLineBox>,
        frameWidth: Int,
        frameHeight: Int,
        hasSummaryHeight: Boolean = false
    ): String? {
        if (ocrLines.isNotEmpty() && frameWidth > 0 && frameHeight > 0) {
            val minRowY = frameHeight * 0.40f
            val candyRowTopY = ocrLines
                .filter { line ->
                    line.centerY >= minRowY &&
                        (badgeControlsTruncateRegex.containsMatchIn(line.text) ||
                            candyLineRegex.containsMatchIn(line.text) ||
                            candyXlPhraseRegex.containsMatchIn(line.text))
                }
                .minOfOrNull { it.top }

            val maxAllowedBottom = candyRowTopY ?: Int.MAX_VALUE
            val upperSummaryLines = ocrLines.filter { line ->
                line.centerY in (frameHeight * 0.20f)..(frameHeight * 0.85f) &&
                    line.bottom <= maxAllowedBottom + 4
            }

            val rightValX = (frameWidth * 0.55f).toInt()
            val heightValLine = upperSummaryLines.firstOrNull { line ->
                line.right >= rightValX &&
                    !line.text.contains("kg", ignoreCase = true) &&
                    (summaryDecimalHeightRegex.containsMatchIn(line.text) ||
                        summaryWholeMeterHeightRegex.containsMatchIn(line.text))
            }
            val heightLabelLine = upperSummaryLines.firstOrNull { line ->
                line.right >= rightValX && intactHeightLabelRegex.containsMatchIn(line.text)
            }

            val leftValMaxX = (frameWidth * 0.45f).toInt()
            val weightValLine = upperSummaryLines.firstOrNull { line ->
                line.left <= leftValMaxX &&
                    (decimalWeightRegex.containsMatchIn(line.text) ||
                        integerWeightRegex.containsMatchIn(line.text))
            }
            val weightLabelLine = upperSummaryLines.firstOrNull { line ->
                line.left <= leftValMaxX && intactWeightLabelRegex.containsMatchIn(line.text)
            }

            val rightCutY = if (candyRowTopY != null) candyRowTopY - 4 else Int.MAX_VALUE
            val heightAnchorCutY = if (heightLabelLine != null) min(rightCutY, heightLabelLine.top + 4) else rightCutY
            val heightWinMinTop = when {
                heightValLine != null -> heightValLine.top - max((heightValLine.height * 3.8f).toInt(), (frameHeight * 0.08f).toInt())
                heightLabelLine != null -> heightLabelLine.top - (frameHeight * 0.12f).toInt()
                else -> (frameHeight * 0.25f).toInt()
            }
            val heightWinMaxBottom = when {
                heightValLine != null -> heightValLine.bottom + (heightValLine.height * 0.5f).toInt()
                heightLabelLine != null -> heightLabelLine.top + 4
                else -> min(rightCutY, (frameHeight * 0.72f).toInt())
            }

            val bestHeightBadge = upperSummaryLines
                .filter { line ->
                    (line.centerX >= frameWidth * 0.55f || line.right >= (frameWidth * 0.62f).toInt()) &&
                        line.bottom <= heightAnchorCutY &&
                        line.top >= heightWinMinTop &&
                        line.bottom <= heightWinMaxBottom
                }
                .flatMap { line ->
                    val cleanedLine = cleanBadgeNoise(line.text)
                    val spansBothColumns = line.left < frameWidth * 0.50f && line.right >= (frameWidth * 0.62f).toInt()
                    val effectiveSegment = if (spansBothColumns) {
                        val kgIdx = Regex("\\bkg\\b", RegexOption.IGNORE_CASE).find(cleanedLine)?.range?.last
                        val afterKg = if (kgIdx != null) cleanedLine.substring(kgIdx + 1) else cleanedLine
                        val lineMatches = sizeBadgeRegex.findAll(afterKg).map { normalizeSizeBadgeToken(it.groupValues[1]) }.toList()
                        // If weight & height badges share one merged horizontal line, height is always on the right (last token)
                        if (lineMatches.size > 1) listOf(lineMatches.last()) else lineMatches
                    } else {
                        sizeBadgeRegex.findAll(cleanedLine).map { normalizeSizeBadgeToken(it.groupValues[1]) }.toList()
                    }
                    effectiveSegment
                }
                .maxByOrNull { sizeBadgePriority(it) }

            if (bestHeightBadge != null) {
                return bestHeightBadge
            }

            // When Summary Height is already readable, NEVER fall back to left-column Weight size badges!
            if (hasSummaryHeight) {
                return null
            }

            val weightAnchorCutY = if (weightLabelLine != null) min(rightCutY, weightLabelLine.top + 4) else rightCutY
            val weightWinMinTop = when {
                weightValLine != null -> weightValLine.top - max((weightValLine.height * 3.8f).toInt(), (frameHeight * 0.08f).toInt())
                weightLabelLine != null -> weightLabelLine.top - (frameHeight * 0.12f).toInt()
                else -> (frameHeight * 0.25f).toInt()
            }
            val weightWinMaxBottom = when {
                weightValLine != null -> weightValLine.bottom + (weightValLine.height * 0.5f).toInt()
                weightLabelLine != null -> weightLabelLine.top + 4
                else -> min(rightCutY, (frameHeight * 0.72f).toInt())
            }

            val bestWeightBadge = upperSummaryLines
                .filter { line ->
                    line.centerX <= frameWidth * 0.45f &&
                        line.bottom <= weightAnchorCutY &&
                        line.top >= weightWinMinTop &&
                        line.bottom <= weightWinMaxBottom
                }
                .flatMap { line ->
                    sizeBadgeRegex.findAll(cleanBadgeNoise(line.text))
                        .map { normalizeSizeBadgeToken(it.groupValues[1]) }
                }
                .maxByOrNull { sizeBadgePriority(it) }

            return bestWeightBadge
        }

        if (badgeCleaned.isBlank()) return null

        val heightAdjacent = Regex(
            "(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)\\s*m\\s*(XXL|XXS|XX5|XL|XS)(?![A-Za-z0-9])",
            RegexOption.IGNORE_CASE
        ).findAll(badgeCleaned)
            .map { normalizeSizeBadgeToken(it.groupValues[1]) }
            .maxByOrNull { sizeBadgePriority(it) }
        if (heightAdjacent != null) return heightAdjacent

        val sourceForFallback = if (hasSummaryHeight) {
            Regex(
                "(?:[0-9]{1,4}(?:,[0-9]{3})*(?:\\.[0-9]{1,3})?|\\.[0-9]{1,3})[ \\t]?kg[ \\t]?(?:XXL|XXS|XX5|XL|XS)(?![A-Za-z0-9])",
                RegexOption.IGNORE_CASE
            ).replace(badgeCleaned, " ")
        } else {
            badgeCleaned
        }

        return sizeBadgeRegex.findAll(sourceForFallback)
            .map { normalizeSizeBadgeToken(it.groupValues[1]) }
            .maxByOrNull { sizeBadgePriority(it) }
    }

    private val intactHeightLabelRegex = Regex("\\b(?:HEIGHT|TALLEST|SHORTEST)\\b", RegexOption.IGNORE_CASE)
    private val intactWeightLabelRegex = Regex("\\b(?:WEIGHT|HEAVIEST|LIGHTEST)\\b", RegexOption.IGNORE_CASE)

    private val appraisalDialogueRegex = Regex(
        "\\b(?:check\\s+out\\s+your|want\\s+me\\s+to\\s+check|take\\s+a\\s+look|overall,\\s+your|size\\s+of\\s+your|biggest\\s+ones|in\\s+the\\s+world|colossal|whopper|teeny|tiny\\s+for|caught\\s+on)\\b",
        RegexOption.IGNORE_CASE
    )

    private val summaryBottomControlsRegex = Regex(
        "\\b(?:GYMS\\s*&\\s*RAIDS|TRAINER\\s*BATTLES|NEW\\s*ATTACK|POWER\\s+UP)\\b",
        RegexOption.IGNORE_CASE
    )

    // Appraisal caught-location card ALWAYS prints the true species even when custom-nicknamed ("This Pidgey was caught on...")
    private val caughtBannerSpeciesRegex = Regex(
        "\\bThis\\s+([A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:\\s+[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+)?)\\s+was\\s+(?:caught|hatched|traded)\\b",
        RegexOption.IGNORE_CASE
    )

    private val leaderYourSpeciesRegex = Regex(
        "\\byour\\s+([A-Za-zÀ-ÖØ-öø-ÿ'.-]+(?:\\s+[A-Za-zÀ-ÖØ-öø-ÿ'.-]+)?)",
        RegexOption.IGNORE_CASE
    )

    private val dualTypeRegex = Regex(
        "\\b(NORMAL|FIRE|WATER|GRASS|ELECTRIC|ICE|FIGHTING|POISON|GROUND|FLYING|PSYCHIC|BUG|ROCK|GHOST|DRAGON|DARK|STEEL|FAIRY)\\s*(?:[/|Il1]|\\s)\\s*(NORMAL|FIRE|WATER|GRASS|ELECTRIC|ICE|FIGHTING|POISON|GROUND|FLYING|PSYCHIC|BUG|ROCK|GHOST|DRAGON|DARK|STEEL|FAIRY)\\b",
        RegexOption.IGNORE_CASE
    )

    private val signatureMoveTypePatterns: List<Pair<Regex, String>> = listOf(
        Regex("\\b(?:POWDER\\s+SNOW|ICE\\s+SHARD|FROST\\s+BREATH|ICE\\s+FANG|AVALANCHE|ICE\\s+BEAM|BLIZZARD|ICY\\s+WIND|AURORA\\s+BEAM|FREEZE[-\\s]?DRY|ICICLE\\s+SPEAR)\\b", RegexOption.IGNORE_CASE) to "Ice",
        Regex("\\b(?:METAL\\s+CLAW|BULLET\\s+PUNCH|STEEL\\s+WING|IRON\\s+TAIL|IRON\\s+HEAD|GYRO\\s+BALL|FLASH\\s+CANNON|HEAVY\\s+SLAM|METEOR\\s+MASH|MAGNET\\s+BOMB|MIRROR\\s+SHOT)\\b", RegexOption.IGNORE_CASE) to "Steel",
        Regex("\\b(?:POISON\\s+JAB|POISON\\s+STING|ACID|SLUDGE\\s+BOMB|SLUDGE\\s+WAVE|GUNK\\s+SHOT|CROSS\\s+POISON|ACID\\s+SPRAY)\\b", RegexOption.IGNORE_CASE) to "Poison",
        Regex("\\b(?:SNARL|FEINT\\s+ATTACK|SUCKER\\s+PUNCH|FOUL\\s+PLAY|DARK\\s+PULSE|CRUNCH|NIGHT\\s+SLASH|PAYBACK|OBSTRUCT|BRUTAL\\s+SWING)\\b", RegexOption.IGNORE_CASE) to "Dark",
        Regex("\\b(?:THUNDER\\s+SHOCK|SPARK|VOLT\\s+SWITCH|CHARGE\\s+BEAM|THUNDER\\s+FANG|WILD\\s+CHARGE|THUNDERBOLT|DISCHARGE|ZAP\\s+CANNON)\\b", RegexOption.IGNORE_CASE) to "Electric",
        Regex("\\b(?:CONFUSION|PSYCHO\\s+CUT|EXTRASENSORY|ZEN\\s+HEADBUTT|PSYCHIC|PSYSHOCK|PSYBEAM|FUTURE\\s+SIGHT|SYNCHRONOISE)\\b", RegexOption.IGNORE_CASE) to "Psychic",
        Regex("\\b(?:SHADOW\\s+CLAW|HEX|ASTONISH|LICK|SHADOW\\s+BALL|OMINOUS\\s+WIND|SHADOW\\s+BONE|SHADOW\\s+PUNCH|POLTERGEIST)\\b", RegexOption.IGNORE_CASE) to "Ghost",
        Regex("\\b(?:EMBER|FIRE\\s+SPIN|INCINERATE|FIRE\\s+FANG|FLAMETHROWER|FIRE\\s+BLAST|OVERHEAT|FLAME\\s+CHARGE|FLAME\\s+WHEEL|HEAT\\s+WAVE)\\b", RegexOption.IGNORE_CASE) to "Fire",
        Regex("\\b(?:DRAGON\\s+TAIL|DRAGON\\s+BREATH|DRAGON\\s+CLAW|OUTRAGE|DRACO\\s+METEOR|DRAGON\\s+PULSE|BREAKING\\s+SWIPE)\\b", RegexOption.IGNORE_CASE) to "Dragon",
        Regex("\\b(?:CHARM|FAIRY\\s+WIND|DAZZLING\\s+GLEAM|PLAY\\s+ROUGH|MOONBLAST|DISARMING\\s+VOICE)\\b", RegexOption.IGNORE_CASE) to "Fairy",
        Regex("\\b(?:COUNTER|KARATE\\s+CHOP|LOW\\s+KICK|ROCK\\s+SMASH|DOUBLE\\s+KICK|DYNAMIC\\s+PUNCH|CLOSE\\s+COMBAT|CROSS\\s+CHOP|SUPERPOWER|AURA\\s+SPHERE)\\b", RegexOption.IGNORE_CASE) to "Fighting",
        Regex("\\b(?:MUD\\s+SHOT|MUD[-\\s]?SLAP|EARTHQUAKE|EARTH\\s+POWER|DRILL\\s+RUN|BULLDOZE|SCORCHING\\s+SANDS|HIGH\\s+HORSEPOWER)\\b", RegexOption.IGNORE_CASE) to "Ground",
        Regex("\\b(?:WATER\\s+GUN|BUBBLE|WATERFALL|SURF|HYDRO\\s+PUMP|AQUA\\s+TAIL|SCALD|WATER\\s+PULSE|MUDDY\\s+WATER)\\b", RegexOption.IGNORE_CASE) to "Water"
    )

    private val validEvolveCosts = setOf(0, 10, 12, 22, 25, 45, 50, 90, 100, 180, 200, 360, 400)
    private val universalPurifiedDiscountEvolveCosts = setOf(10, 22, 45, 90, 180, 360)

    private data class PowerUpBracket(
        val minLevel: Double,
        val maxLevel: Double,
        val baseDust: Int,
        val baseCandy: Int
    )

    private val powerUpBrackets = listOf(
        PowerUpBracket(1.0, 2.5, 200, 1),
        PowerUpBracket(3.0, 4.5, 400, 1),
        PowerUpBracket(5.0, 6.5, 600, 1),
        PowerUpBracket(7.0, 8.5, 800, 1),
        PowerUpBracket(9.0, 10.5, 1000, 1),
        PowerUpBracket(11.0, 12.5, 1300, 2),
        PowerUpBracket(13.0, 14.5, 1600, 2),
        PowerUpBracket(15.0, 16.5, 1900, 2),
        PowerUpBracket(17.0, 18.5, 2200, 2),
        PowerUpBracket(19.0, 20.5, 2500, 2),
        PowerUpBracket(21.0, 22.5, 3000, 3),
        PowerUpBracket(23.0, 24.5, 3500, 3),
        PowerUpBracket(25.0, 25.5, 4000, 3),
        PowerUpBracket(26.0, 26.5, 4000, 4),
        PowerUpBracket(27.0, 28.5, 4500, 4),
        PowerUpBracket(29.0, 30.5, 5000, 4),
        PowerUpBracket(31.0, 32.5, 6000, 6),
        PowerUpBracket(33.0, 34.5, 7000, 8),
        PowerUpBracket(35.0, 36.5, 8000, 10),
        PowerUpBracket(37.0, 38.5, 9000, 12),
        PowerUpBracket(39.0, 39.5, 10000, 15),
        PowerUpBracket(40.0, 41.5, 10000, 10),
        PowerUpBracket(42.0, 43.5, 11000, 10),
        PowerUpBracket(44.0, 45.5, 12000, 12),
        PowerUpBracket(46.0, 47.5, 13000, 15),
        PowerUpBracket(48.0, 48.5, 14000, 17),
        PowerUpBracket(49.0, 49.5, 15000, 20)
    )

    private fun isCpPlausibleForBracket(
        bracket: PowerUpBracket,
        cp: Int?,
        species: PokemonSpeciesEntry?
    ): Boolean {
        if (cp == null || cp < 10 || species == null ||
            species.baseAttack <= 0 || species.baseDefense <= 0 || species.baseStamina <= 0
        ) {
            return true
        }
        val minCp = PvpRankingEngine.calculatePokemonCpAtLevel(
            species.baseAttack, species.baseDefense, species.baseStamina, 0, 0, 0, bracket.minLevel
        )
        val maxCp = PvpRankingEngine.calculatePokemonCpAtLevel(
            species.baseAttack, species.baseDefense, species.baseStamina, 15, 15, 15, bracket.maxLevel
        )
        return cp in (minCp - 2)..(maxCp + 2)
    }

    /**
     * Classifies a Pokémon GO Power-Up (stardust, candy) cost pair as "shadow", "purified", or null.
     * Accounts for Niantic's IEEE-754 float32 1.2f ceiling (e.g. 800 * 1.2f -> 961 Stardust & 2 Candy).
     */
    fun classifyPowerUpStardustCandy(
        stardust: Int,
        candy: Int,
        isLucky: Boolean = false,
        cp: Int? = null,
        species: PokemonSpeciesEntry? = null
    ): String? {
        if (stardust < 80 || candy < 1 || candy > 30) return null
        val f32Shadow = 1.2f.toDouble()
        val f32Purified = 0.9f.toDouble()

        var matchesNormal = false
        var matchesShadow = false
        var matchesPurified = false

        for (b in powerUpBrackets) {
            if (!isCpPlausibleForBracket(b, cp, species)) continue

            val normalDust = b.baseDust
            val luckyNormalDust = (b.baseDust * 0.5).roundToInt()
            if (candy == b.baseCandy) {
                if (!isLucky && stardust == normalDust) matchesNormal = true
                if (stardust == luckyNormalDust) matchesNormal = true
            }

            if (!isLucky) {
                val shDustExact = (b.baseDust * 1.2).roundToInt()
                val shDustCeilF32 = ceil(b.baseDust * f32Shadow).toInt()
                val shCandyExact = ceil(b.baseCandy * 1.2 - 1e-9).toInt()
                val shCandyCeilF32 = ceil(b.baseCandy * f32Shadow).toInt()
                val dustOk = stardust in min(shDustExact, shDustCeilF32)..max(shDustExact, shDustCeilF32)
                val candyOk = candy in min(shCandyExact, shCandyCeilF32)..max(shCandyExact, shCandyCeilF32)
                if (dustOk && candyOk) {
                    matchesShadow = true
                }
            }

            val purDustExact = (b.baseDust * 0.9).roundToInt()
            val purDustFloorF32 = floor(b.baseDust * f32Purified).toInt()
            val purDustCeilF32 = ceil(b.baseDust * f32Purified).toInt()
            val luckyPurDustMin = floor(b.baseDust * 0.45).toInt() - 1
            val luckyPurDustMax = ceil(b.baseDust * 0.45).toInt() + 1

            val purCandyMin = max(1, floor(b.baseCandy * 0.9).toInt())
            val purCandyMax = max(1, ceil(b.baseCandy * f32Purified).toInt())
            if (candy in purCandyMin..purCandyMax) {
                val nonLuckyPurDustOk = !isLucky &&
                    stardust in (min(purDustExact, purDustFloorF32) - 1)..(max(purDustExact, purDustCeilF32) + 1)
                val luckyPurDustOk = stardust in luckyPurDustMin..luckyPurDustMax
                if (nonLuckyPurDustOk || (isLucky && luckyPurDustOk)) {
                    matchesPurified = true
                }
            }
        }

        if (matchesShadow && !matchesNormal && !matchesPurified) return "shadow"
        if (matchesPurified && !matchesNormal && !matchesShadow) return "purified"
        return null
    }

    private fun extractPowerUpCost(
        text: String,
        ocrLines: List<OcrLineBox>,
        frameHeight: Int
    ): Pair<Int, Int>? {
        // 1. Spatial ML Kit OCR line row pairing: [ POWER UP ] on left, [ 961 ] and [ 2 ] on right sharing centerY
        if (ocrLines.isNotEmpty()) {
            val powerLines = ocrLines.filter { line ->
                Regex("\\bPOWER\\s+UP\\b", RegexOption.IGNORE_CASE).containsMatchIn(line.text)
            }
            for (pLine in powerLines) {
                val inlineMatch = Regex(
                    "\\bPOWER\\s+UP\\b[^0-9\\n]{0,16}([0-9]{1,2},[0-9]{3}|[0-9]{2,5})[^0-9\\n]{1,16}([0-9]{1,2})\\b",
                    RegexOption.IGNORE_CASE
                ).find(pLine.text)
                if (inlineMatch != null) {
                    val dust = inlineMatch.groupValues[1].replace(",", "").toIntOrNull()
                    val candy = inlineMatch.groupValues[2].toIntOrNull()
                    if (dust != null && candy != null && dust in 80..20000 && candy in 1..30) {
                        return dust to candy
                    }
                }

                val yTol = max((pLine.bottom - pLine.top) * 1.6f, if (frameHeight > 0) frameHeight * 0.035f else 28f)
                val sameRowRight = ocrLines.filter { other ->
                    other !== pLine &&
                        other.left >= pLine.right - 12 &&
                        abs(other.centerY - pLine.centerY) <= yTol
                }.sortedBy { it.left }

                val rowNums = ArrayList<Int>(3)
                for (rLine in sameRowRight) {
                    for (nm in Regex("\\b([0-9]{1,2},[0-9]{3}|[0-9]{1,5})\\b").findAll(rLine.text)) {
                        val v = nm.groupValues[1].replace(",", "").toIntOrNull()
                        if (v != null) rowNums.add(v)
                    }
                }
                if (rowNums.size >= 2) {
                    val dust = rowNums[0]
                    val candy = rowNums[1]
                    if (dust in 80..20000 && candy in 1..30) {
                        return dust to candy
                    }
                }
            }
        }

        // 2. Raw text inline / multiline fallback
        val inlineRe = Regex(
            "\\bPOWER\\s+UP\\b[^0-9\\n]{0,16}([0-9]{1,2},[0-9]{3}|[0-9]{2,5})[^0-9\\n]{1,16}([0-9]{1,2})\\b",
            RegexOption.IGNORE_CASE
        )
        for (m in inlineRe.findAll(text)) {
            val dust = m.groupValues[1].replace(",", "").toIntOrNull()
            val candy = m.groupValues[2].toIntOrNull()
            if (dust != null && candy != null && dust in 80..20000 && candy in 1..30) {
                return dust to candy
            }
        }
        val multi = Regex(
            "\\bPOWER\\s+UP\\b\\s*\\n\\s*([0-9]{1,2},[0-9]{3}|[0-9]{2,5})(?:[^0-9\\n]{1,16}|\\s*\\n\\s*)([0-9]{1,2})\\b",
            RegexOption.IGNORE_CASE
        ).find(text)
        if (multi != null) {
            val dust = multi.groupValues[1].replace(",", "").toIntOrNull()
            val candy = multi.groupValues[2].toIntOrNull()
            if (dust != null && candy != null && dust in 80..20000 && candy in 1..30) {
                return dust to candy
            }
        }
        return null
    }

    internal fun isPokeScaleHudNoiseLine(rawLine: String): Boolean {
        val line = rawLine.trim()
        if (line.isEmpty()) return false
        if (Regex("^PokeScale\\s*[·•-]", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (Regex("\\bCopy\\s+Active\\s+Nickname\\b", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (Regex("[0-9]+\\.[0-9]{2}\\s*m\\s*[·•]\\s*[0-9]+\\.[0-9]{2}\\s*kg\\s*[·•]\\s*(?:IVs|Est\\s+IVs)", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (line.contains('✦')) return true
        if (Regex("^Stats\\s*[▾▴▼▲]$", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (Regex("^[GU][^\\s0-9]{0,2}#[0-9]{1,4}\\b", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (Regex("@[0-9]{3,4}CP\\b", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (Regex("^Pur(?:ified)?\\s*\\(\\+2\\)", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (Regex("^Pur\\s+[0-9]{1,3}%\\s*[·•]\\s*ML(?:\\s*✓)?$", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (Regex("^Form:\\s+.*↻", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (Regex("^(?:XXL|XXS|XL|XS)\\s+Size(?:\\s*✓)?$", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (Regex("^IVs\\s+Only(?:\\s*✓)?$", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (Regex("^[A-Za-z][A-Za-z0-9' .♀♂-]+\\s+\\((?:XXL|XXS|XL|XS|Normal)\\)(?:\\s*[·•]|$)", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (Regex("^Close\\s+Appraisal$", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (Regex("^Copy(?:\\s*✓)?$", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (Regex("^[0-9]{1,3}%\\s*[·•]\\s*ML(?:\\s*✓)?$", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        return false
    }

    private data class EvolutionSignal(
        val evolveCost: Int?,
        val hasEvolveButton: Boolean,
        val confirmedNoEvolveButton: Boolean,
        val activeMegaSpeciesHint: String? = null
    )

    fun parsePokemonScreenshotText(
        rawText: String,
        catalog: List<PokemonSpeciesEntry>,
        appraisal: AppraisalBarScanner.Result,
        ocrLines: List<OcrLineBox> = emptyList(),
        frameWidth: Int = 0,
        frameHeight: Int = 0,
        detectedGender: PokemonGender = PokemonGender.UNKNOWN,
        heightTealPillDetected: Boolean = false
    ): ParsedFrameResult {
        val cleanedOcrLines = if (ocrLines.isNotEmpty()) {
            ocrLines.filterNot { isPokeScaleHudNoiseLine(it.text) }
        } else {
            emptyList()
        }
        val cleanedRawText = rawText.lines()
            .filterNot { isPokeScaleHudNoiseLine(it) }
            .joinToString("\n")

        val unitNormalized = euroDecimalUnitRegex.replace(cleanedRawText) { mr ->
            "${mr.groupValues[1]}.${mr.groupValues[2]}"
        }

        val isAppraisalMode = detectAppraisalScreen(
            text = unitNormalized,
            appraisalBarsDetected = appraisal.detected,
            ocrLines = cleanedOcrLines,
            frameWidth = frameWidth,
            frameHeight = frameHeight
        )

        val hasIntactHeightLabel = if (cleanedOcrLines.isNotEmpty() && frameWidth > 0 && frameHeight > 0) {
            cleanedOcrLines.any { line ->
                line.right >= (frameWidth * 0.55f).toInt() &&
                    line.centerY in (frameHeight * 0.25f)..(frameHeight * 0.85f) &&
                    intactHeightLabelRegex.containsMatchIn(line.text)
            }
        } else {
            intactHeightLabelRegex.containsMatchIn(unitNormalized)
        }

        val heightEffectiveText = if (isAppraisalMode) {
            ""
        } else if (cleanedOcrLines.isNotEmpty() && frameWidth > 0 && frameHeight > 0) {
            val rightColumnLines = cleanedOcrLines.filter { line ->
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

        val hasIntactWeightLabel = if (cleanedOcrLines.isNotEmpty() && frameWidth > 0 && frameHeight > 0) {
            cleanedOcrLines.any { line ->
                line.left <= (frameWidth * 0.48f).toInt() &&
                    line.centerY in (frameHeight * 0.25f)..(frameHeight * 0.85f) &&
                    intactWeightLabelRegex.containsMatchIn(line.text)
            }
        } else {
            intactWeightLabelRegex.containsMatchIn(unitNormalized)
        }

        val weightSourceText = if (cleanedOcrLines.isNotEmpty() && frameWidth > 0 && frameHeight > 0) {
            cleanedOcrLines.filter { line ->
                line.left <= (frameWidth * 0.45f).toInt() &&
                    line.centerY in (frameHeight * 0.25f)..(frameHeight * 0.85f)
            }.joinToString("\n") { it.text }.ifBlank { unitNormalized }
        } else {
            unitNormalized
        }
        val weightRaw = if (isAppraisalMode) {
            // When a Pokémon has >3 tags (2+ tag rows), the 3-star Appraisal Stamp Medallion overlaps
            // WEIGHT, covering "WEIGHT" ("'T") and clipping "141.66kg" -> "66kg". Mask clipped weights
            // on Appraisal so Secondary CP Linking pairs Summary + Appraisal without false resets.
            if (!hasIntactWeightLabel) {
                null
            } else {
                decimalWeightRegex.find(weightSourceText)?.groupValues?.get(1)
                    ?: decimalWeightRegex.find(unitNormalized)?.groupValues?.get(1)
                    ?: (integerWeightRegex.find(weightSourceText)?.groupValues?.get(1)
                        ?: integerWeightRegex.find(unitNormalized)?.groupValues?.get(1))
                        ?.takeIf { (it.replace(",", "").toDoubleOrNull() ?: 0.0) >= 1000.0 }
            }
        } else {
            decimalWeightRegex.find(weightSourceText)?.groupValues?.get(1)
                ?: integerWeightRegex.find(weightSourceText)?.groupValues?.get(1)
                ?: decimalWeightRegex.find(unitNormalized)?.groupValues?.get(1)
                ?: integerWeightRegex.find(unitNormalized)?.groupValues?.get(1)
        }
        val weightVal = weightRaw?.replace(",", "")?.toDoubleOrNull() ?: 0.0

        val badgeSourceText = if (isAppraisalMode) "" else unitNormalized
        // Strip custom tag "ShowcaseXXL", "<NAME> CANDY XL", and "CANDY XL" before reading XXL/XL/XS/XXS badge
        val badgeCleaned = cleanBadgeNoise(badgeSourceText)
        val explicitBadge = if (isAppraisalMode) {
            null
        } else {
            extractExplicitSizeBadge(
                badgeCleaned = badgeCleaned,
                ocrLines = cleanedOcrLines,
                frameWidth = frameWidth,
                frameHeight = frameHeight,
                hasSummaryHeight = rawHeightVal > 0.0
            )
        }

        val effectiveGender = if (detectedGender != PokemonGender.UNKNOWN) {
            detectedGender
        } else {
            inferGenderFromOcrText(unitNormalized)
        }

        val matched = resolveBestSpecies(
            text = unitNormalized,
            catalog = catalog,
            ocrLines = cleanedOcrLines,
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            heightM = rawHeightVal,
            weightKg = weightVal,
            explicitBadge = explicitBadge,
            isAppraisalMode = isAppraisalMode,
            detectedGender = effectiveGender
        )

        val heightVal = if (rawHeightVal > 0.0 && matched != null && matched.baseHeight > 0.0) {
            val ratio = rawHeightVal / matched.baseHeight
            if (ratio in 0.12..3.60) rawHeightVal else 0.0
        } else {
            rawHeightVal
        }

        val isPumpkabooFamily = matched != null && (matched.dexNumber == 710 || matched.dexNumber == 711)
        val heightRatio = if (matched != null && heightVal > 0.0 && matched.baseHeight > 0.0) {
            heightVal / matched.baseHeight
        } else {
            0.0
        }

        val inferredFromRatio = if (matched != null && heightVal > 0.0 && matched.baseHeight > 0.0) {
            when {
                heightRatio >= matched.xxlThresholdRatio -> "XXL"
                heightRatio >= 1.25 -> "XL"
                heightVal <= matched.baseHeight * 0.50 + 0.005 -> "XXS"
                heightRatio <= 0.75 -> "XS"
                else -> "Normal"
            }
        } else {
            "Normal"
        }

        val validatedBadge = if (!isPumpkabooFamily && heightRatio > 0.0 && explicitBadge != null && matched != null) {
            when {
                (explicitBadge == "XL" || explicitBadge == "XXL") && heightRatio < 1.05 -> null
                (explicitBadge == "XS" || explicitBadge == "XXS") && heightRatio > 0.95 -> null
                explicitBadge == "XXS" && heightVal > matched.baseHeight * 0.58 + 0.015 -> null
                else -> explicitBadge
            }
        } else {
            explicitBadge
        }

        val effectiveTealPill = !isAppraisalMode && heightTealPillDetected
        val tealPillAllowsXxs = effectiveTealPill &&
            matched != null &&
            heightVal > 0.0 &&
            heightVal <= matched.baseHeight * 0.55 + 0.015 &&
            (validatedBadge != "XS" || heightVal <= matched.baseHeight * 0.52 + 0.012)
        val inferredSize = when {
            validatedBadge == "XXL" || validatedBadge == "XXS" -> validatedBadge
            tealPillAllowsXxs -> "XXS"
            effectiveTealPill && heightRatio >= 1.15 -> "XXL"
            validatedBadge != null -> validatedBadge
            else -> inferredFromRatio
        }

        val parsedCp = Regex("\\bCP\\s*([0-9]{1,2},[0-9]{3}|[0-9]{2,5})\\b", RegexOption.IGNORE_CASE)
            .find(unitNormalized)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
        val moveDetection = if (isAppraisalMode) {
            MoveDetectionResult(
                movesSectionVisible = false,
                hasSecondMove = null,
                hasLegacyMove = false,
                detectedLegacyMoves = emptyList(),
                detectedMoveNames = emptyList()
            )
        } else {
            PvpRankingEngine.detectMovesFromOcrText(
                rawText = unitNormalized,
                species = matched,
                ocrLines = cleanedOcrLines,
                frameHeight = frameHeight
            )
        }
        val evoSignal = extractEvolutionSignal(
            text = unitNormalized,
            ocrLines = cleanedOcrLines,
            frameHeight = frameHeight,
            isAppraisalMode = isAppraisalMode
        )

        val isLucky = Regex("\\bLUCKY\\s+POK[EÉ]MON\\b", RegexOption.IGNORE_CASE).containsMatchIn(unitNormalized) ||
            Regex("(?m)^\\s*LUCKY\\s*$", RegexOption.IGNORE_CASE).containsMatchIn(unitNormalized)

        val hasPurifyButton = Regex("\\bP\\s*U\\s*R\\s*[I1l]\\s*F\\s*[YV]\\b", RegexOption.IGNORE_CASE)
            .containsMatchIn(unitNormalized) ||
            cleanedOcrLines.any { Regex("\\bP\\s*U\\s*R\\s*[I1l]\\s*F\\s*[YV]\\b", RegexOption.IGNORE_CASE).containsMatchIn(it.text) }
        val hasFrustrationMove = moveDetection.detectedMoveNames.any { it.equals("Frustration", ignoreCase = true) } ||
            Regex("\\bFRUSTRATION\\b", RegexOption.IGNORE_CASE).containsMatchIn(unitNormalized)
        val hasReturnMove = moveDetection.detectedMoveNames.any { it.equals("Return", ignoreCase = true) }
        val hasPurifiedDiscountEvolve = (
            matched?.evolveCandyCostPurified != null &&
                evoSignal.evolveCost != null &&
                evoSignal.evolveCost == matched.evolveCandyCostPurified &&
                evoSignal.evolveCost != matched.evolveCandyCost
            ) || (evoSignal.evolveCost != null && evoSignal.evolveCost in universalPurifiedDiscountEvolveCosts)
        val hasPurifiedWord = Regex("\\bPUR[I1l]F[I1l]ED\\b", RegexOption.IGNORE_CASE).containsMatchIn(unitNormalized)

        val powerUpCost = extractPowerUpCost(unitNormalized, cleanedOcrLines, frameHeight)
        val powerUpRatioClass = powerUpCost?.let { (dust, candy) ->
            classifyPowerUpStardustCandy(
                stardust = dust,
                candy = candy,
                isLucky = isLucky,
                cp = parsedCp,
                species = matched
            )
        }

        val isShadow: Boolean
        val isPurified: Boolean
        when {
            !isLucky && (hasPurifyButton || hasFrustrationMove) -> {
                isShadow = true
                isPurified = false
            }
            hasReturnMove || hasPurifiedDiscountEvolve || hasPurifiedWord -> {
                isShadow = false
                isPurified = true
            }
            powerUpRatioClass == "shadow" -> {
                isShadow = true
                isPurified = false
            }
            powerUpRatioClass == "purified" -> {
                isShadow = false
                isPurified = true
            }
            else -> {
                isShadow = false
                isPurified = false
            }
        }

        return ParsedFrameResult(
            speciesName = matched?.name ?: "",
            matchedSpecies = matched,
            heightM = heightVal,
            weightKg = weightVal,
            sizeClass = inferredSize,
            hasExplicitSizeBadge = validatedBadge != null ||
                (effectiveTealPill && (inferredSize == "XXS" || inferredSize == "XXL")),
            isAppraisalScreen = isAppraisalMode,
            ivAttack = appraisal.ivAttack,
            ivDefense = appraisal.ivDefense,
            ivHp = appraisal.ivHp,
            ivVisible = appraisal.detected,
            cp = parsedCp,
            dualMoved = moveDetection.hasSecondMove,
            legacyMove = moveDetection.hasLegacyMove,
            isShadow = isShadow,
            isPurified = isPurified,
            isLucky = isLucky,
            gender = effectiveGender,
            detectedMoves = moveDetection.detectedMoveNames,
            moveOrderReliable = moveDetection.moveOrderReliable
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

    private fun isNidoranCandyToken(rawToken: String): Boolean {
        val alphaOnly = rawToken.replace(Regex("[^A-Za-z0-9]"), "").lowercase(Locale.US)
        return alphaOnly == "nidoran" ||
            alphaOnly == "nidorano" ||
            alphaOnly == "nidoran0" ||
            alphaOnly == "nidorand" ||
            alphaOnly == "nidoran9" ||
            alphaOnly == "nidoranq"
    }

    private fun filterFamilyByGender(
        members: List<PokemonSpeciesEntry>,
        observedGender: PokemonGender
    ): List<PokemonSpeciesEntry> {
        if (observedGender == PokemonGender.UNKNOWN || members.size <= 1) return members
        val compatible = members.filter { isGenderCompatible(it, observedGender) }
        return if (compatible.isNotEmpty()) compatible else members
    }

    private fun extractCandyFamilyMembers(
        text: String,
        catalog: List<PokemonSpeciesEntry>,
        observedGender: PokemonGender = PokemonGender.UNKNOWN
    ): List<PokemonSpeciesEntry> {
        val matches = candyLineRegex.findAll(text).toList()
        for (m in matches) {
            val rawCandy = m.groupValues[1].trim()
            val cleanedTokens = rawCandy.split(Regex("\\s+"))
                .filter { tok ->
                    val low = tok.lowercase(Locale.US)
                    tok.length >= 2 &&
                        (!tok.any { it.isDigit() } || isNidoranCandyToken(tok)) &&
                        low !in setOf("stardust", "xl", "rare", "candy", "energy", "mega", "primal")
                }
            if (cleanedTokens.isEmpty()) continue
            val candidatesToTry = buildList {
                if (cleanedTokens.size >= 2) add(cleanedTokens.takeLast(2).joinToString(" "))
                add(cleanedTokens.last())
            }
            for (candToken in candidatesToTry) {
                // Gender-branching Nidoran♀ vs Nidoran♂ candy handling:
                // Never strip ♂/♀ and blindly lock onto Dex #29 Nidoran♀!
                if (isNidoranCandyToken(candToken)) {
                    val tokenGender = when {
                        observedGender != PokemonGender.UNKNOWN -> observedGender
                        candToken.contains('♂') || rawCandy.contains('♂') -> PokemonGender.MALE
                        candToken.contains('♀') || rawCandy.contains('♀') -> PokemonGender.FEMALE
                        else -> PokemonGender.UNKNOWN
                    }
                    val nidoPool = when (tokenGender) {
                        PokemonGender.MALE -> catalog.filter { it.familyId == "FAMILY_NIDORAN_MALE" }
                        PokemonGender.FEMALE -> catalog.filter { it.familyId == "FAMILY_NIDORAN_FEMALE" }
                        PokemonGender.UNKNOWN -> catalog.filter {
                            it.familyId == "FAMILY_NIDORAN_MALE" || it.familyId == "FAMILY_NIDORAN_FEMALE"
                        }
                    }
                    if (nidoPool.isNotEmpty()) return nidoPool
                }

                val normWithGender = candToken.replace(Regex("[^A-Za-z0-9♀♂]"), "").lowercase(Locale.US)
                val normTarget = candToken.replace(Regex("[^A-Za-z0-9]"), "").lowercase(Locale.US)
                if (normTarget.length < 3) continue
                val exactCandySp = catalog.firstOrNull { sp ->
                    sp.candyName.replace(Regex("[^A-Za-z0-9♀♂]"), "").lowercase(Locale.US) == normWithGender ||
                        sp.baseSpeciesName.replace(Regex("[^A-Za-z0-9♀♂]"), "").lowercase(Locale.US) == normWithGender
                } ?: catalog.firstOrNull { sp ->
                    sp.candyName.replace(Regex("[^A-Za-z0-9]"), "").lowercase(Locale.US) == normTarget ||
                        sp.baseSpeciesName.replace(Regex("[^A-Za-z0-9]"), "").lowercase(Locale.US) == normTarget
                } ?: catalog.firstOrNull { sp ->
                    val cNorm = sp.candyName.replace(Regex("[^A-Za-z0-9]"), "").lowercase(Locale.US)
                    cNorm.length >= 4 && abs(cNorm.length - normTarget.length) <= 1 &&
                        levenshtein(cNorm, normTarget) <= 1
                }
                if (exactCandySp != null) {
                    val famId = exactCandySp.familyId
                    val candyLower = exactCandySp.candyName.lowercase(Locale.US)
                    val rawFamily = catalog.filter { sp ->
                        (famId.isNotEmpty() && sp.familyId == famId) ||
                            (candyLower.isNotEmpty() && sp.candyName.lowercase(Locale.US) == candyLower)
                    }
                    return filterFamilyByGender(rawFamily, observedGender)
                }
            }
        }
        return emptyList()
    }

    private fun extractEvolutionSignal(
        text: String,
        ocrLines: List<OcrLineBox>,
        frameHeight: Int,
        isAppraisalMode: Boolean
    ): EvolutionSignal {
        if (isAppraisalMode) {
            return EvolutionSignal(null, hasEvolveButton = false, confirmedNoEvolveButton = false)
        }

        // Detect Pokémon GO's pink Mega Evolve / Primal Reversion section:
        // On phone screens the button wraps across 2 lines ("MEGA" on line 1, "EVOLVE  100" on line 2)
        // followed by "Mega Evolve your Pokémon for bonus Candy and boosted CP".
        val textHasMegaSection = Regex(
            "\\b(?:MEGA[\\s\\n0-9,./]{0,24}EVOLVE|PRIMAL[\\s\\n0-9,./]{0,24}REVERSION|(?:MEGA\\s+)?EVOLVE\\s+YOUR\\s+POK[EÉ]MON|BONUS\\s+CANDY\\s+AND\\s+BOOSTED\\s+CP)\\b",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)

        var spatialHasMegaButton = false
        var hasEvolveBtn = false
        var detectedCost: Int? = null

        if (!textHasMegaSection && ocrLines.isNotEmpty() && frameHeight > 0) {
            val megaHeaderLines = ocrLines.filter { line ->
                val up = line.text.uppercase(Locale.US)
                (Regex("\\bMEGA\\b").containsMatchIn(up) || Regex("\\bPRIMAL\\b").containsMatchIn(up)) &&
                    !up.contains("ENERGY")
            }

            val candidateEvolveLines = ocrLines.filter { line ->
                val up = line.text.uppercase(Locale.US)
                Regex("\\bEVOLVE\\b").containsMatchIn(up)
            }

            val realEvolveLines = candidateEvolveLines.filter { evLine ->
                val up = evLine.text.uppercase(Locale.US)
                val inlineMegaBanner = up.contains("MEGA") ||
                    up.contains("PRIMAL") ||
                    up.contains("YOUR POK") ||
                    up.contains("BONUS") ||
                    up.contains("BOOSTED")
                val stackedUnderMega = megaHeaderLines.any { mh ->
                    mh !== evLine &&
                        mh.left <= evLine.right + evLine.height * 3 &&
                        mh.right >= evLine.left - evLine.height * 3 &&
                        mh.top >= evLine.top - max((evLine.height * 3.4f).toInt(), (frameHeight * 0.08f).toInt()) &&
                        mh.bottom <= evLine.bottom + evLine.height
                }
                if (inlineMegaBanner || stackedUnderMega) {
                    spatialHasMegaButton = true
                    false
                } else {
                    true
                }
            }

            if (realEvolveLines.isNotEmpty()) {
                hasEvolveBtn = true
                val evLine = realEvolveLines.first()
                // Check inline cost on same OCR line first ("EVOLVE 12")
                val inlineNum = Regex("\\bEVOLVE\\b[^0-9]{0,12}([0-9]{1,3})\\b", RegexOption.IGNORE_CASE)
                    .find(evLine.text)?.groupValues?.get(1)?.toIntOrNull()
                if (inlineNum != null && inlineNum in validEvolveCosts) {
                    detectedCost = inlineNum
                } else {
                    val yTol = max((evLine.bottom - evLine.top) * 1.6f, frameHeight * 0.035f)
                    val sameRowNums = ocrLines.filter { other ->
                        other !== evLine &&
                            other.left >= evLine.right - 8 &&
                            abs(other.centerY - evLine.centerY) <= yTol
                    }.sortedBy { it.left }
                    for (numLine in sameRowNums) {
                        val n = Regex("\\b([0-9]{1,3})\\b").find(numLine.text)?.groupValues?.get(1)?.toIntOrNull()
                        if (n != null && n in validEvolveCosts) {
                            detectedCost = n
                            break
                        }
                    }
                }
            }
        }

        val withoutMegaEvolve = text
            .replace(Regex("\\b(?:MEGA\\s+)?EVOLVE\\s+YOUR\\s+POK[EÉ]MON[^\\n]*", RegexOption.IGNORE_CASE), " ")
            .replace(
                Regex("\\b(?:MEGA|PRIMAL)\\b[\\s\\n0-9,./]{0,24}\\b(?:EVOLVE|REVERSION)\\b(?:\\s*[0-9]{1,4})?", RegexOption.IGNORE_CASE),
                " "
            )
            .replace(megaEnergyLineRegex, " ")

        val upperControlsText = withoutMegaEvolve.split(
            Regex("\\b(?:GYMS\\s*&\\s*RAIDS|TRAINER\\s*BATTLES|NEW\\s*ATTACK|BONUS\\s+CANDY)\\b", RegexOption.IGNORE_CASE)
        ).firstOrNull().orEmpty()

        // Only fall back to raw-text EVOLVE scan when ocrLines wasn't provided (or didn't reject a stacked MEGA\nEVOLVE button)
        if (!hasEvolveBtn && ocrLines.isEmpty() &&
            Regex("\\bEVOLVE\\b", RegexOption.IGNORE_CASE).containsMatchIn(upperControlsText)
        ) {
            hasEvolveBtn = true
        }
        if (hasEvolveBtn && detectedCost == null) {
            val afterEvolve = Regex(
                "\\bEVOLVE\\b[^0-9A-Za-z]{0,20}([0-9]{1,3})\\b",
                RegexOption.IGNORE_CASE
            ).find(upperControlsText)?.groupValues?.get(1)?.toIntOrNull()
            if (afterEvolve != null && afterEvolve in validEvolveCosts) {
                detectedCost = afterEvolve
            }
        }

        val hasMegaSection = textHasMegaSection || spatialHasMegaButton
        val megaSpeciesHint = if (!hasEvolveBtn && hasMegaSection) {
            Regex(
                "\\b([A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:\\s+[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+)?)\\s+(?:MEGA|PRIMAL)\\s+ENERGY\\b",
                RegexOption.IGNORE_CASE
            ).find(text)?.groupValues?.get(1)
                ?.replace(Regex("^[0-9,./\\s]+"), "")
                ?.trim()
                ?.split(Regex("\\s+"))
                ?.lastOrNull()
                ?.lowercase(Locale.US)
        } else {
            null
        }

        val hasPowerUp = Regex("\\bPOWER\\s+UP\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val hasBottomTabs = Regex(
            "\\b(?:GYMS\\s*&\\s*RAIDS|TRAINER\\s*BATTLES|NEW\\s*ATTACK)\\b",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        val confirmedNoEvolve = !hasEvolveBtn && (hasMegaSection || (hasPowerUp && hasBottomTabs))

        return EvolutionSignal(
            evolveCost = detectedCost,
            hasEvolveButton = hasEvolveBtn,
            confirmedNoEvolveButton = confirmedNoEvolve,
            activeMegaSpeciesHint = megaSpeciesHint
        )
    }

    private fun extractObservedTypes(
        text: String,
        ocrLines: List<OcrLineBox>,
        frameWidth: Int,
        frameHeight: Int
    ): List<String> {
        dualTypeRegex.find(text)?.let { dm ->
            val t1 = dm.groupValues[1].lowercase(Locale.US).replaceFirstChar { it.uppercase() }
            val t2 = dm.groupValues[2].lowercase(Locale.US).replaceFirstChar { it.uppercase() }
            return if (t1.equals(t2, ignoreCase = true)) listOf(t1) else listOf(t1, t2)
        }

        if (ocrLines.isNotEmpty() && frameWidth > 0 && frameHeight > 0) {
            val spatialTypes = LinkedHashSet<String>()
            for (line in ocrLines) {
                val xRel = line.centerX / frameWidth.toFloat()
                val yRel = line.centerY / frameHeight.toFloat()
                if (xRel in 0.28f..0.72f && yRel in 0.26f..0.78f) {
                    dualTypeRegex.find(line.text)?.let { dm ->
                        spatialTypes.add(dm.groupValues[1].lowercase(Locale.US).replaceFirstChar { it.uppercase() })
                        spatialTypes.add(dm.groupValues[2].lowercase(Locale.US).replaceFirstChar { it.uppercase() })
                    }
                    val cleaned = line.text.trim().lowercase(Locale.US)
                    if (cleaned in pokemonTypesSet) {
                        spatialTypes.add(cleaned.replaceFirstChar { it.uppercase() })
                    }
                }
            }
            if (spatialTypes.isNotEmpty()) {
                return spatialTypes.take(2)
            }
        }

        val betweenStatsMatch = Regex(
            "\\b(?:WEIGHT|HEAVIEST|LIGHTEST)\\b\\s+([A-Za-z]+(?:\\s*[/|Il1\\s]\\s*[A-Za-z]+)?)\\s+\\b(?:HEIGHT|TALLEST|SHORTEST)\\b",
            RegexOption.IGNORE_CASE
        ).find(text)
        if (betweenStatsMatch != null) {
            val mid = betweenStatsMatch.groupValues[1].trim()
            dualTypeRegex.find(mid)?.let { dm ->
                val t1 = dm.groupValues[1].lowercase(Locale.US).replaceFirstChar { it.uppercase() }
                val t2 = dm.groupValues[2].lowercase(Locale.US).replaceFirstChar { it.uppercase() }
                return if (t1.equals(t2, ignoreCase = true)) listOf(t1) else listOf(t1, t2)
            }
            val cand = mid.lowercase(Locale.US)
            if (cand in pokemonTypesSet) {
                return listOf(cand.replaceFirstChar { it.uppercase() })
            }
        }

        val lineTypes = LinkedHashSet<String>()
        for (rawLine in text.lines()) {
            val cleaned = rawLine.trim().lowercase(Locale.US)
            if (cleaned in pokemonTypesSet) {
                lineTypes.add(cleaned.replaceFirstChar { it.uppercase() })
            }
        }
        if (lineTypes.isNotEmpty()) {
            return lineTypes.take(2)
        }
        return emptyList()
    }

    private fun inferMoveTypesFromText(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val found = LinkedHashSet<String>()
        for ((pattern, moveType) in signatureMoveTypePatterns) {
            if (pattern.containsMatchIn(text)) {
                found.add(moveType)
            }
        }
        return found.toList()
    }

    private fun extractCustomNameAlphaPrefixes(
        nameBandText: String
    ): List<String> {
        if (nameBandText.isBlank()) return emptyList()
        val result = ArrayList<String>()
        for (line in nameBandText.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.contains("HP", ignoreCase = true)) continue
            // Extract alphabetic chunks (e.g. "X1055Weed327", "⇑1077Pidg⑨⑭⑫", or "X1178Pidge4*" -> strip leading symbol+score and trailing 4*/100/¹⁰⁰/circled/hex IVs)
            val withoutLeadingScorePrefix = trimmed.replace(
                Regex("^[^0-9A-Za-z]*[A-Za-z]{0,3}[0-9]{2,5}"),
                ""
            ).replace(
                Regex("(?:4[*★xX]|100|¹⁰⁰|[★✪]|[\\u2460-\\u246E\\u24EA-\\u24EF\\u24FF\\u2776-\\u277F]{1,3}|[0-9A-Fa-f]{3})$"),
                ""
            )
            for (run in Regex("[A-Za-zÀ-ÖØ-öø-ÿ]{3,}").findAll(withoutLeadingScorePrefix)) {
                val low = run.value.lowercase(Locale.US)
                if (low !in uiStopWords && low !in pokemonTypesSet) {
                    result.add(low)
                }
            }
        }
        return result
    }

    private fun resolveBestSpecies(
        text: String,
        catalog: List<PokemonSpeciesEntry>,
        ocrLines: List<OcrLineBox>,
        frameWidth: Int,
        frameHeight: Int,
        heightM: Double,
        weightKg: Double,
        explicitBadge: String?,
        isAppraisalMode: Boolean,
        detectedGender: PokemonGender = PokemonGender.UNKNOWN
    ): PokemonSpeciesEntry? {
        if (catalog.isEmpty()) return null

        val textWithoutResources = candyLineRegex.replace(
            megaEnergyLineRegex.replace(text, " "),
            " "
        )
        // Strip move list below GYMS & RAIDS / TRAINER BATTLES so move words never trigger false species matches,
        // while keeping inferredMoveTypes as a fallback signal for regional form typing when OCR misses center Type text!
        val moveCutoffIdx = Regex("\\b(?:GYMS\\s*&\\s*RAIDS|TRAINER\\s*BATTLES)\\b", RegexOption.IGNORE_CASE)
            .find(textWithoutResources)?.range?.first ?: textWithoutResources.length
        val upperCardText = textWithoutResources.substring(0, moveCutoffIdx)

        val familyMembers = extractCandyFamilyMembers(text, catalog, detectedGender)
        val evoSignal = extractEvolutionSignal(text, ocrLines, frameHeight, isAppraisalMode)
        val observedTypes = extractObservedTypes(upperCardText, ocrLines, frameWidth, frameHeight)
        val inferredMoveTypes = inferMoveTypesFromText(textWithoutResources)

        // 1. Appraisal Caught/Hatched Banner ("This Pidgey was caught on...") — always prints true species even if nicknamed!
        val caughtBannerTarget = caughtBannerSpeciesRegex.find(text)?.groupValues?.get(1)?.trim()
        if (!caughtBannerTarget.isNullOrBlank()) {
            val pool = if (familyMembers.isNotEmpty()) familyMembers else catalog
            findWholeWordSpecies(caughtBannerTarget, pool)?.let { baseMatch ->
                return selectBestFormVariant(
                    baseMatch, catalog, upperCardText, heightM, weightKg, explicitBadge, observedTypes, evoSignal, inferredMoveTypes, detectedGender
                )
            }
        }

        // 2. Team Leader Appraisal Speech ("check out your Rowlet?")
        val leaderTarget = leaderYourSpeciesRegex.find(textWithoutResources)?.groupValues?.get(1)?.trim()
        if (!leaderTarget.isNullOrBlank()) {
            val pool = if (familyMembers.isNotEmpty()) familyMembers else catalog
            findWholeWordSpecies(leaderTarget, pool)?.let { baseMatch ->
                return selectBestFormVariant(
                    baseMatch, catalog, upperCardText, heightM, weightKg, explicitBadge, observedTypes, evoSignal, inferredMoveTypes, detectedGender
                )
            }
        }

        // Build spatial Name-Band text (strictly ABOVE Weight/Height row when OCR boxes are available)
        val nameBandText = if (ocrLines.isNotEmpty() && frameHeight > 0 && frameWidth > 0) {
            val statsRowMinY = ocrLines.filter {
                intactWeightLabelRegex.containsMatchIn(it.text) || intactHeightLabelRegex.containsMatchIn(it.text)
            }.minOfOrNull { it.top } ?: (frameHeight * 0.56f).toInt()
            ocrLines.filter { line ->
                val yRel = line.centerY / frameHeight.toFloat()
                val xRel = line.centerX / frameWidth.toFloat()
                yRel >= 0.14f && line.bottom <= statsRowMinY && xRel in 0.12f..0.88f &&
                    !line.text.contains("CANDY", ignoreCase = true) &&
                    !line.text.contains("ENERGY", ignoreCase = true)
            }.joinToString("\n") { stripTrailingPencilNoise(it.text) }
        } else {
            val weightIdx = Regex("\\b(?:[0-9.,]+\\s*kg|WEIGHT|HEAVIEST|LIGHTEST)\\b", RegexOption.IGNORE_CASE)
                .find(upperCardText)?.range?.first ?: upperCardText.length
            upperCardText.substring(0, weightIdx)
        }

        val alphaPrefixes = extractCustomNameAlphaPrefixes(nameBandText)

        // 3. When <SPECIES> CANDY is visible on screen, the Pokémon MUST belong to that Candy Family!
        //    Handles default names ("Kakuna"), custom nicknames ("X1055Weed327", "X1178Pidge4*"), AND
        //    evolved Pokémon still nicknamed after their pre-evolution (e.g. "↑↑Rattata" on an Alolan Raticate):
        //    never blindly trust a title word if it contradicts Evolution Cost/No-Evolve or physical Height/Weight!
        if (familyMembers.isNotEmpty()) {
            val exactInFamily = findWholeWordSpecies(nameBandText, familyMembers)
            if (exactInFamily != null && isSpeciesPlausibleForSummaryScreen(
                    candidate = exactInFamily,
                    familyMembers = familyMembers,
                    evoSignal = evoSignal,
                    heightM = heightM,
                    weightKg = weightKg,
                    observedGender = detectedGender
                )
            ) {
                return selectBestFormVariant(
                    exactInFamily,
                    familyMembers,
                    upperCardText,
                    heightM,
                    weightKg,
                    explicitBadge,
                    observedTypes,
                    evoSignal,
                    inferredMoveTypes,
                    detectedGender
                )
            }
            return rankBestCandidateInCandyFamily(
                familyMembers = familyMembers,
                evoSignal = evoSignal,
                observedTypes = observedTypes,
                inferredMoveTypes = inferredMoveTypes,
                fullText = upperCardText,
                heightM = heightM,
                weightKg = weightKg,
                explicitBadge = explicitBadge,
                alphaPrefixes = if (exactInFamily != null) emptyList() else alphaPrefixes,
                observedGender = detectedGender
            )
        }

        // 4. Whole-word match in Name Band or Upper Card (when Candy line is occluded, e.g. on Appraisal)
        val genderCompatibleCatalog = if (detectedGender != PokemonGender.UNKNOWN) {
            catalog.filter { isGenderCompatible(it, detectedGender) }.ifEmpty { catalog }
        } else {
            catalog
        }
        findWholeWordSpecies(nameBandText, genderCompatibleCatalog)?.let { baseMatch ->
            return selectBestFormVariant(
                baseMatch, genderCompatibleCatalog, upperCardText, heightM, weightKg, explicitBadge, observedTypes, evoSignal, inferredMoveTypes, detectedGender
            )
        }
        findWholeWordSpecies(upperCardText, genderCompatibleCatalog)?.let { baseMatch ->
            return selectBestFormVariant(
                baseMatch, genderCompatibleCatalog, upperCardText, heightM, weightKg, explicitBadge, observedTypes, evoSignal, inferredMoveTypes, detectedGender
            )
        }

        // 5. Pure-title OCR 1-char typo fallback (ignores custom nicknames with 2+ digits like "X1055Weed327" or "X1178Pidge4*")
        val rawTitleLines = nameBandText.lines().map { stripTrailingPencilNoise(it) }
        fuzzyMatchSpeciesFromLines(rawTitleLines, genderCompatibleCatalog)?.let { fuzzy ->
            return selectBestFormVariant(
                fuzzy, genderCompatibleCatalog, upperCardText, heightM, weightKg, explicitBadge, observedTypes, evoSignal, inferredMoveTypes, detectedGender
            )
        }

        return null
    }

    /**
     * Guards against custom nicknames that literally contain another evolution stage's name
     * (e.g. an evolved Alolan Raticate nicknamed "↑↑Rattata" with 1.18m / 42.17kg and NO EVOLVE button,
     * or a Male Nidoking nicknamed "Nidoqueen").
     * Returns false when ALL same-dex form siblings of [candidate] are contradicted by gender, screen
     * evolution controls, or physical size bounds, while another member of [familyMembers] exists.
     */
    private fun isSpeciesPlausibleForSummaryScreen(
        candidate: PokemonSpeciesEntry,
        familyMembers: List<PokemonSpeciesEntry>,
        evoSignal: EvolutionSignal,
        heightM: Double,
        weightKg: Double,
        observedGender: PokemonGender = PokemonGender.UNKNOWN
    ): Boolean {
        val siblings = familyMembers.filter {
            it.dexNumber == candidate.dexNumber ||
                it.baseSpeciesName.equals(candidate.baseSpeciesName, ignoreCase = true)
        }
        if (siblings.isEmpty() || siblings.size == familyMembers.size) return true

        if (observedGender != PokemonGender.UNKNOWN && siblings.none { isGenderCompatible(it, observedGender) }) {
            return false
        }

        val obsCost = evoSignal.evolveCost
        if (obsCost != null) {
            val anyMatchesCost = siblings.any { sib ->
                val c = sib.evolveCandyCost
                val p = sib.evolveCandyCostPurified ?: if (c != null) (c * 9) / 10 else null
                (c != null && c == obsCost) || (p != null && p == obsCost) || (obsCost == 0 && sib.freeTradeEvolve)
            }
            if (!anyMatchesCost) return false
        } else if (evoSignal.hasEvolveButton) {
            if (siblings.none { it.evolveCandyCost != null || it.freeTradeEvolve }) return false
        } else if (evoSignal.confirmedNoEvolveButton) {
            if (siblings.none { it.evolveCandyCost == null }) return false
        }

        if (heightM > 0.0) {
            val anyHeightPlausible = siblings.any { sib ->
                sib.baseHeight > 0.0 && (heightM / sib.baseHeight) in 0.25..2.80
            }
            if (!anyHeightPlausible) return false
        }

        if (weightKg > 0.0) {
            val anyWeightPlausible = siblings.any { sib ->
                sib.baseWeight > 0.0 && (weightKg / sib.baseWeight) in 0.15..4.50
            }
            if (!anyWeightPlausible) return false
        }

        return true
    }

    private fun rankBestCandidateInCandyFamily(
        familyMembers: List<PokemonSpeciesEntry>,
        evoSignal: EvolutionSignal,
        observedTypes: List<String>,
        inferredMoveTypes: List<String>,
        fullText: String,
        heightM: Double,
        weightKg: Double,
        explicitBadge: String?,
        alphaPrefixes: List<String>,
        observedGender: PokemonGender = PokemonGender.UNKNOWN
    ): PokemonSpeciesEntry? {
        if (familyMembers.isEmpty()) return null
        if (familyMembers.size == 1) return familyMembers.first()
        val fullTextLower = fullText.lowercase(Locale.US)

        return familyMembers.minByOrNull { cand ->
            scoreCandidateFit(
                cand = cand,
                evoSignal = evoSignal,
                observedTypes = observedTypes,
                inferredMoveTypes = inferredMoveTypes,
                fullTextLower = fullTextLower,
                heightM = heightM,
                weightKg = weightKg,
                explicitBadge = explicitBadge,
                alphaPrefixes = alphaPrefixes,
                observedGender = observedGender
            )
        }
    }

    private fun scoreCandidateFit(
        cand: PokemonSpeciesEntry,
        evoSignal: EvolutionSignal,
        observedTypes: List<String>,
        inferredMoveTypes: List<String>,
        fullTextLower: String,
        heightM: Double,
        weightKg: Double,
        explicitBadge: String?,
        alphaPrefixes: List<String>,
        observedGender: PokemonGender = PokemonGender.UNKNOWN
    ): Double {
        var score = 0.0

        // 0. Strict Gender Compatibility Check (eliminates Nidoqueen on Male, Gallade on Female,
        //    Vespiquen on Male Combee, Salazzle on Male Salandit, Wormadam vs Mothim, Froslass on Male)
        if (!isGenderCompatible(cand, observedGender)) {
            score += 24.0
        }

        // 1. Evolution Cost & Evolvability Signal (strongest stage & regional evo separator: e.g. Galarian Farfetch'd/Corsola/Mr. Mime 50 vs Kanto null)
        val obsCost = evoSignal.evolveCost
        val candCost = cand.evolveCandyCost
        val purifiedFallback = if (candCost != null) (candCost * 9) / 10 else null
        val candPurified = cand.evolveCandyCostPurified ?: purifiedFallback

        if (obsCost != null) {
            val matchesCost = (candCost != null && candCost == obsCost) ||
                (candPurified != null && candPurified == obsCost) ||
                (obsCost == 0 && cand.freeTradeEvolve)
            score += when {
                matchesCost -> -8.0
                candCost == null -> 8.0
                else -> 6.0
            }
        } else if (evoSignal.hasEvolveButton) {
            score += if (candCost != null) -3.5 else 5.5
        } else if (evoSignal.confirmedNoEvolveButton) {
            score += if (candCost == null) -4.0 else 5.5
        }

        // 2. Typing Signal (separates 100% of Alolan/Galarian/Hisuian/Paldean forms + Eeveelutions)
        val candTypeSet = cand.types.map { it.lowercase(Locale.US) }.toSet()
        if (observedTypes.isNotEmpty()) {
            val obsTypeSet = observedTypes.map { it.lowercase(Locale.US) }.toSet()
            if (obsTypeSet.size >= 2) {
                val overlap = obsTypeSet.count { it in candTypeSet }
                score += when {
                    overlap == obsTypeSet.size && candTypeSet.size == obsTypeSet.size -> -5.0
                    overlap >= 1 -> 1.5
                    else -> 6.0
                }
            } else {
                val single = obsTypeSet.first()
                score += when {
                    candTypeSet.size == 1 && single in candTypeSet -> -4.0
                    single in candTypeSet -> -1.5
                    else -> 5.0
                }
            }
        } else if (inferredMoveTypes.isNotEmpty()) {
            // Fallback STAB move type check when OCR missed the small center type text
            val moveTypeSet = inferredMoveTypes.map { it.lowercase(Locale.US) }.toSet()
            val matchesMoveType = moveTypeSet.any { it in candTypeSet }
            score += if (matchesMoveType) -2.4 else 1.8
        }

        // Explicit form/tag keyword match (e.g. "Alolan", "Galarian", "Hisuian", "Paldean", "Origin")
        if (cand.name.contains("(") && fullTextLower.isNotEmpty()) {
            val formWord = formatFormChipLabel(cand.name).lowercase(Locale.US)
            if (formWord.length >= 4 &&
                formWord !in setOf("small", "average", "large", "super") &&
                containsWholePhrase(fullTextLower, formWord)
            ) {
                score -= 6.0
            }
        }

        // Exact Pokémon GO Pumpkaboo (#710) & Gourgeist (#711) size-form badge mapping:
        // Super = XXL (baseHeight 0.80m, xxlMaxRatio 1.00), Large = XL, Small = XS/XXS, Average = unbadged
        val isPumpkabooFamily = cand.dexNumber == 710 || cand.dexNumber == 711
        if (isPumpkabooFamily) {
            if (!cand.name.contains("(")) {
                score += 4.0
            } else {
                val formLow = formatFormChipLabel(cand.name).lowercase(Locale.US)
                val expectedForm = when (explicitBadge) {
                    "XXL" -> "super"
                    "XL" -> "large"
                    "XS", "XXS" -> "small"
                    else -> "average"
                }
                score += if (formLow == expectedForm) -4.5 else 3.5
            }
        }

        if (evoSignal.activeMegaSpeciesHint != null &&
            cand.baseSpeciesName.equals(evoSignal.activeMegaSpeciesHint, ignoreCase = true)
        ) {
            score -= 5.0
        }

        // 3. Physical Height + Weight + Size Class Ratio + Game Master XXL Ceiling Signal
        val expectedRatio = if (isPumpkabooFamily) {
            0.95
        } else {
            when (explicitBadge) {
                "XXL" -> 1.62
                "XL" -> 1.35
                "XS" -> 0.65
                "XXS" -> 0.48
                else -> 1.00
            }
        }
        if (heightM > 0.0 && cand.baseHeight > 0.0) {
            val hRatio = heightM / cand.baseHeight
            score += abs(ln(max(0.05, hRatio) / expectedRatio)) * 2.5
            if (hRatio > cand.xxlMaxRatio * 1.06) {
                score += 4.5
            }
            if (!isPumpkabooFamily) {
                if (explicitBadge == "XXL" && hRatio < cand.xxlThresholdRatio * 0.92) {
                    score += 6.0
                } else if (explicitBadge == null && (hRatio >= cand.xxlThresholdRatio * 1.04 || hRatio <= 0.70)) {
                    score += 2.5
                }
            }
            if (hRatio < 0.25 || hRatio > 2.60) {
                score += 6.0
            }
        }
        if (weightKg > 0.0 && cand.baseWeight > 0.0) {
            val wRatio = weightKg / cand.baseWeight
            score += abs(ln(max(0.05, wRatio) / expectedRatio)) * 1.2
            if (wRatio < 0.15 || wRatio > 3.50) {
                score += 3.5
            }
        }

        // 4. Custom Nickname Prefix Hint ("X1055Weed327" -> "weed" matches "Weedle")
        if (alphaPrefixes.isNotEmpty()) {
            val baseNorm = cand.baseSpeciesName.replace(Regex("[^A-Za-z]"), "").lowercase(Locale.US)
            if (alphaPrefixes.any { pref -> baseNorm.startsWith(pref) }) {
                score -= 1.5
            }
        }

        // Slight default preference for canonical base form when all physical & type signals are identical
        if (cand.name.contains("(")) {
            score += 0.05
        }

        return score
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
        explicitBadge: String?,
        observedTypes: List<String> = emptyList(),
        evoSignal: EvolutionSignal = EvolutionSignal(null, false, false),
        inferredMoveTypes: List<String> = emptyList(),
        observedGender: PokemonGender = PokemonGender.UNKNOWN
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

        val isPumpkabooFamily = initial.dexNumber == 710 || initial.dexNumber == 711
        if (!isPumpkabooFamily &&
            observedGender == PokemonGender.UNKNOWN &&
            heightM <= 0.0 &&
            weightKg <= 0.0 &&
            observedTypes.isEmpty() &&
            inferredMoveTypes.isEmpty() &&
            evoSignal.evolveCost == null &&
            !evoSignal.hasEvolveButton &&
            !evoSignal.confirmedNoEvolveButton
        ) {
            return initial
        }

        return siblings.minByOrNull { cand ->
            scoreCandidateFit(
                cand = cand,
                evoSignal = evoSignal,
                observedTypes = observedTypes,
                inferredMoveTypes = inferredMoveTypes,
                fullTextLower = lowerText,
                heightM = heightM,
                weightKg = weightKg,
                explicitBadge = explicitBadge,
                alphaPrefixes = emptyList(),
                observedGender = observedGender
            )
        } ?: initial
    }

    private fun fuzzyMatchSpeciesFromLines(
        lines: List<String>,
        catalog: List<PokemonSpeciesEntry>
    ): PokemonSpeciesEntry? {
        var bestSpecies: PokemonSpeciesEntry? = null
        var bestDist = Int.MAX_VALUE

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            val digitCount = trimmed.count { it.isDigit() }
            // Reject custom formatted nicknames like "X1055Weed327" or "X1077Pidg9EC" or HP lines ("93 / 93 HP")
            if (digitCount >= 2 || trimmed.contains("/")) continue

            val cleanedToken = trimmed
                .replace(Regex("[^A-Za-zÀ-ÖØ-öø-ÿ01]"), "")
                .replace('0', 'o')
                .replace('1', 'l')
                .lowercase(Locale.US)
            if (cleanedToken.length < 4 || cleanedToken.length > 14 || cleanedToken in uiStopWords) continue

            for (sp in catalog) {
                if (sp.name.contains("(") && !sp.form.equals("MALE", ignoreCase = true) && !sp.form.equals("FEMALE", ignoreCase = true)) continue
                val target = sp.baseSpeciesName.replace(Regex("[^A-Za-zÀ-ÖØ-öø-ÿ]"), "").lowercase(Locale.US)
                val maxDist = if (target.length >= 7 && cleanedToken.length >= 6) 2 else 1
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
 * 4. Appends uppercase Hex IVs (e.g. 9/14/12 -> 9EC => X1077Pidg9EC) once Appraisal IVs are linked!
 */
class TwoStepScanLinker {
    private var lastSeenWeightKg: Double = 0.0
    private var pendingSummary: ParsedFrameResult? = null
    private var pendingSummaryAtMs: Long = 0L
    private var pendingAppraisal: ParsedFrameResult? = null
    private var pendingAppraisalAtMs: Long = 0L
    private var currentActive: ActivePokemonScan? = null
    private var manualFormOverride: PokemonSpeciesEntry? = null

    @Volatile
    var didResetForNewWeight: Boolean = false
        private set

    fun cycleFormOverride(
        catalog: List<PokemonSpeciesEntry>,
        config: NamingPreferences
    ): ActivePokemonScan? {
        val active = currentActive ?: return null
        val variants = ShowcaseEngine.getFormVariants(catalog, active.speciesName)
        if (variants.size <= 1) return active

        val curIdx = variants.indexOfFirst { it.name.equals(active.speciesName, ignoreCase = true) }
        val nextVariant = variants[(if (curIdx >= 0) curIdx + 1 else 0) % variants.size]
        manualFormOverride = nextVariant

        if (active.heightM <= 0.0) {
            val updatedWaiting = active.copy(
                speciesName = nextVariant.name,
                baseHeight = nextVariant.baseHeight,
                baseWeight = nextVariant.baseWeight,
                xxlMaxRatio = nextVariant.xxlMaxRatio
            )
            currentActive = updatedWaiting
            return updatedWaiting
        }

        val score = ShowcaseEngine.calculateShowcaseScore(
            heightM = active.heightM,
            weightKg = active.weightKg,
            baseHeight = nextVariant.baseHeight,
            baseWeight = nextVariant.baseWeight,
            xxlMaxRatio = nextVariant.xxlMaxRatio,
            sizeClass = active.sizeClass,
            ivAttack = active.ivAttack,
            ivDefense = active.ivDefense,
            ivHp = active.ivHp
        )
        val nick = ShowcaseEngine.formatShowcaseNickname(
            speciesName = nextVariant.name,
            sizeClass = active.sizeClass,
            totalScore = score.totalScore,
            config = config,
            ivAttack = active.ivAttack,
            ivDefense = active.ivDefense,
            ivHp = active.ivHp,
            includeHexIvs = active.ivLinked,
            dualMoved = active.dualMoved,
            legacyMove = active.legacyMove,
            isShadow = active.isShadow,
            isPurified = active.isPurified
        )
        val updated = active.copy(
            speciesName = nextVariant.name,
            baseHeight = nextVariant.baseHeight,
            baseWeight = nextVariant.baseWeight,
            xxlMaxRatio = nextVariant.xxlMaxRatio,
            score = score,
            nickname = nick
        )
        currentActive = updated
        return updated
    }

    fun processFrame(
        parsed: ParsedFrameResult,
        config: NamingPreferences,
        nowMs: Long = System.currentTimeMillis()
    ): ActivePokemonScan? {
        didResetForNewWeight = false

        val isSummaryFrame = !parsed.isAppraisalScreen && !parsed.ivVisible &&
            parsed.heightM > 0.0 && parsed.weightKg > 0.0
        val isAppraisalBarsFrame = parsed.ivVisible
        val isAppraisalIntroWithoutBars = parsed.isAppraisalScreen && !parsed.ivVisible
        val isAppraisalLikeFrame = parsed.isAppraisalScreen || parsed.ivVisible || parsed.heightM <= 0.0

        // CRITICAL: Discard cached previous scans when a new Weight appears, EXCEPT when transitioning
        // between Summary <-> Appraisal of the SAME Pokémon where >3 tags caused the 3-star Appraisal
        // medallion to clip WEIGHT while CP matches as a secondary link!
        if (parsed.weightKg > 0.0) {
            if (lastSeenWeightKg > 0.0 && abs(parsed.weightKg - lastSeenWeightKg) > 0.01) {
                val sum = pendingSummary
                val act = currentActive
                val waitApp = pendingAppraisal
                val matchesSummaryViaCp = isAppraisalLikeFrame && sum != null &&
                    (nowMs - pendingSummaryAtMs) <= 90_000L &&
                    cpsMatchForSecondaryLink(sum.cp, parsed.cp) &&
                    isSpeciesCompatibleForCpLink(sum.speciesName, sum.matchedSpecies, parsed.speciesName, parsed.matchedSpecies)
                val matchesActiveViaCp = isAppraisalLikeFrame && act != null &&
                    cpsMatchForSecondaryLink(act.cp, parsed.cp) &&
                    isSpeciesCompatibleForCpLink(act.speciesName, null, parsed.speciesName, parsed.matchedSpecies)
                val summaryRestoresTrueWeightForPendingAppraisal = isSummaryFrame &&
                    (act == null || !act.ivLinked) &&
                    waitApp != null &&
                    (nowMs - pendingAppraisalAtMs) <= 90_000L &&
                    cpsMatchForSecondaryLink(parsed.cp, waitApp.cp) &&
                    isSpeciesCompatibleForCpLink(parsed.speciesName, parsed.matchedSpecies, waitApp.speciesName, waitApp.matchedSpecies)

                if (!matchesSummaryViaCp && !matchesActiveViaCp && !summaryRestoresTrueWeightForPendingAppraisal) {
                    pendingSummary = null
                    pendingAppraisal = null
                    currentActive = null
                    manualFormOverride = null
                    didResetForNewWeight = true
                    lastSeenWeightKg = parsed.weightKg
                } else if (summaryRestoresTrueWeightForPendingAppraisal) {
                    lastSeenWeightKg = parsed.weightKg
                }
            } else {
                lastSeenWeightKg = parsed.weightKg
            }
        }

        if (isAppraisalIntroWithoutBars) {
            val active = currentActive ?: return null
            if (!active.ivLinked && active.heightM > 0.0) {
                return active.copy(stepBadge = "Tap Screen for IV Bars")
            }
            return active
        }

        if (!isSummaryFrame && !isAppraisalBarsFrame) {
            // Scrolled or HUD-occluded lower Summary view of the SAME Pokémon (e.g. user scrolled down to reveal
            // PURIFY, POWER UP 961 2, EVOLVE, or moves while WEIGHT/HEIGHT are off-screen or covered by the HUD):
            // merge newly detected modifiers & moves into currentActive (and pendingSummary) without resetting!
            val active = currentActive ?: return null
            val parsedBase = parsed.matchedSpecies?.baseSpeciesName
                ?: parsed.speciesName.substringBefore(" (").trim()
            val activeBase = active.speciesName.substringBefore(" (").trim()
            val speciesCompatible = parsedBase.isEmpty() ||
                activeBase.isEmpty() ||
                parsedBase.equals(activeBase, ignoreCase = true)
            val cpCompatible = parsed.cp == null || active.cp == null || parsed.cp == active.cp
            val hasModifierOrMoveUpdate = parsed.isShadow || parsed.isPurified || parsed.isLucky ||
                parsed.dualMoved != null || parsed.legacyMove || parsed.detectedMoves.isNotEmpty()

            if (speciesCompatible && cpCompatible && hasModifierOrMoveUpdate) {
                val mergedPurified = !parsed.isShadow && (active.isPurified || parsed.isPurified)
                val mergedShadow = !mergedPurified && (active.isShadow || parsed.isShadow)
                val mergedLucky = active.isLucky || parsed.isLucky
                val mergedMoves = PvpRankingEngine.normalizeMoveOrder(
                    LinkedHashSet<String>().apply {
                        addAll(active.detectedMoves)
                        addAll(parsed.detectedMoves)
                    }.toList()
                )
                val mergedOrderReliable = active.moveOrderReliable || parsed.moveOrderReliable
                val mergedConfirmedSingle = active.confirmedSingleMoved ||
                    parsed.dualMoved == false ||
                    pendingSummary?.dualMoved == false
                val mergedDualMoved = if (mergedConfirmedSingle) {
                    false
                } else {
                    active.dualMoved || (parsed.dualMoved == true) || PvpRankingEngine.inferDualMovedFromMoves(mergedMoves)
                }
                val mergedLegacyMove = active.legacyMove ||
                    parsed.legacyMove ||
                    PvpRankingEngine.hasLegacyMoveForSpecies(active.speciesName, mergedMoves)
                val refreshedNick = if (active.heightM > 0.0) {
                    ShowcaseEngine.formatShowcaseNickname(
                        speciesName = active.speciesName,
                        sizeClass = active.sizeClass,
                        totalScore = active.score.totalScore,
                        config = config,
                        ivAttack = active.ivAttack,
                        ivDefense = active.ivDefense,
                        ivHp = active.ivHp,
                        includeHexIvs = active.ivLinked,
                        dualMoved = mergedDualMoved,
                        legacyMove = mergedLegacyMove,
                        isShadow = mergedShadow,
                        isPurified = mergedPurified
                    )
                } else {
                    active.nickname
                }
                val mergedGender = mergeGender(active.gender, parsed.gender)
                val updated = active.copy(
                    cp = active.cp ?: parsed.cp,
                    nickname = refreshedNick,
                    isShadow = mergedShadow,
                    isPurified = mergedPurified,
                    isLucky = mergedLucky,
                    gender = mergedGender,
                    dualMoved = mergedDualMoved,
                    legacyMove = mergedLegacyMove,
                    detectedMoves = mergedMoves,
                    confirmedSingleMoved = mergedConfirmedSingle,
                    moveOrderReliable = mergedOrderReliable
                )
                currentActive = updated
                pendingSummary = pendingSummary?.let { ps ->
                    ps.copy(
                        cp = ps.cp ?: parsed.cp,
                        isShadow = mergedShadow,
                        isPurified = mergedPurified,
                        isLucky = mergedLucky,
                        dualMoved = if (mergedConfirmedSingle) false else if (mergedDualMoved) true else ps.dualMoved,
                        legacyMove = mergedLegacyMove,
                        detectedMoves = mergedMoves,
                        moveOrderReliable = mergedOrderReliable
                    )
                }
                return updated
            }
            return active
        }

        if (isSummaryFrame) {
            val existing = currentActive
            if (existing != null && existing.ivLinked && isExactSameSummaryAfterAppraisal(existing, parsed)) {
                val mergedPurified = !parsed.isShadow && (existing.isPurified || parsed.isPurified)
                val mergedShadow = !mergedPurified && (existing.isShadow || parsed.isShadow)
                val mergedLucky = existing.isLucky || parsed.isLucky
                val mergedMoves = PvpRankingEngine.normalizeMoveOrder(
                    LinkedHashSet<String>().apply {
                        addAll(existing.detectedMoves)
                        addAll(parsed.detectedMoves)
                    }.toList()
                )
                val mergedOrderReliable = existing.moveOrderReliable || parsed.moveOrderReliable
                val mergedConfirmedSingle = existing.confirmedSingleMoved ||
                    parsed.dualMoved == false ||
                    pendingSummary?.dualMoved == false
                val mergedDualMoved = if (mergedConfirmedSingle) {
                    false
                } else {
                    existing.dualMoved || (parsed.dualMoved == true) || PvpRankingEngine.inferDualMovedFromMoves(mergedMoves)
                }
                val mergedLegacyMove = existing.legacyMove ||
                    parsed.legacyMove ||
                    PvpRankingEngine.hasLegacyMoveForSpecies(existing.speciesName, mergedMoves)
                val upgradedSizeClass = when {
                    parsed.sizeClass == "XXS" || parsed.sizeClass == "XXL" -> parsed.sizeClass
                    existing.sizeClass == "Normal" && parsed.hasExplicitSizeBadge -> parsed.sizeClass
                    else -> existing.sizeClass
                }
                val updatedScore = if (upgradedSizeClass != existing.sizeClass) {
                    ShowcaseEngine.calculateShowcaseScore(
                        heightM = existing.heightM,
                        weightKg = existing.weightKg,
                        baseHeight = existing.baseHeight,
                        baseWeight = existing.baseWeight,
                        xxlMaxRatio = existing.xxlMaxRatio,
                        sizeClass = upgradedSizeClass,
                        ivAttack = existing.ivAttack,
                        ivDefense = existing.ivDefense,
                        ivHp = existing.ivHp
                    )
                } else {
                    existing.score
                }
                val refreshedNick = ShowcaseEngine.formatShowcaseNickname(
                    speciesName = existing.speciesName,
                    sizeClass = upgradedSizeClass,
                    totalScore = updatedScore.totalScore,
                    config = config,
                    ivAttack = existing.ivAttack,
                    ivDefense = existing.ivDefense,
                    ivHp = existing.ivHp,
                    includeHexIvs = true,
                    dualMoved = mergedDualMoved,
                    legacyMove = mergedLegacyMove,
                    isShadow = mergedShadow,
                    isPurified = mergedPurified
                )
                val mergedGender = mergeGender(existing.gender, parsed.gender)
                val updated = existing.copy(
                    cp = existing.cp ?: parsed.cp,
                    sizeClass = upgradedSizeClass,
                    score = updatedScore,
                    nickname = refreshedNick,
                    dualMoved = mergedDualMoved,
                    legacyMove = mergedLegacyMove,
                    isShadow = mergedShadow,
                    isPurified = mergedPurified,
                    isLucky = mergedLucky,
                    gender = mergedGender,
                    detectedMoves = mergedMoves,
                    confirmedSingleMoved = mergedConfirmedSingle,
                    moveOrderReliable = mergedOrderReliable
                )
                currentActive = updated
                pendingSummary = pendingSummary?.let { ps ->
                    ps.copy(
                        cp = ps.cp ?: parsed.cp,
                        sizeClass = upgradedSizeClass,
                        isShadow = mergedShadow,
                        isPurified = mergedPurified,
                        isLucky = mergedLucky,
                        dualMoved = if (mergedConfirmedSingle) false else if (mergedDualMoved) true else ps.dualMoved,
                        legacyMove = mergedLegacyMove,
                        detectedMoves = mergedMoves,
                        moveOrderReliable = mergedOrderReliable
                    )
                }
                return updated
            }

            pendingSummary = parsed
            pendingSummaryAtMs = nowMs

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

        pendingAppraisal = parsed
        pendingAppraisalAtMs = nowMs
        val rawSp = parsed.matchedSpecies
        val override = manualFormOverride
        val sp = if (override != null && rawSp != null &&
            (override.dexNumber == rawSp.dexNumber || override.baseSpeciesName.equals(rawSp.baseSpeciesName, ignoreCase = true))
        ) {
            override
        } else {
            rawSp
        }
        val speciesName = sp?.name ?: parsed.speciesName.ifEmpty { "Pokemon" }
        val waitingForHeight = ActivePokemonScan(
            speciesName = speciesName,
            cp = parsed.cp,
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
            ivsDetected = true,
            stepBadge = "IVs ${parsed.ivAttack}/${parsed.ivDefense}/${parsed.ivHp} · Close Appraisal",
            score = ShowcaseScoreResult(0, 0, 0, 0, 0, 0, 0),
            nickname = "",
            dualMoved = parsed.dualMoved == true,
            legacyMove = parsed.legacyMove,
            isShadow = !parsed.isPurified && parsed.isShadow,
            isPurified = parsed.isPurified,
            isLucky = parsed.isLucky,
            gender = parsed.gender,
            detectedMoves = PvpRankingEngine.normalizeMoveOrder(parsed.detectedMoves),
            moveOrderReliable = parsed.moveOrderReliable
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

    private fun cpsMatchForSecondaryLink(cpA: Int?, cpB: Int?): Boolean {
        return cpA != null && cpB != null && cpA >= 10 && cpA == cpB
    }

    private fun cpsClearlyConflictWhenWeightMissing(cpA: Int?, cpB: Int?): Boolean {
        if (cpA == null || cpB == null || cpA < 10 || cpB < 10) return false
        if (cpA == cpB) return false
        val sA = cpA.toString()
        val sB = cpB.toString()
        if (sA.contains(sB) || sB.contains(sA)) return false
        return true
    }

    private fun isSpeciesCompatibleForCpLink(
        nameA: String,
        matchedA: PokemonSpeciesEntry?,
        nameB: String,
        matchedB: PokemonSpeciesEntry?
    ): Boolean {
        val baseA = matchedA?.baseSpeciesName ?: nameA.substringBefore(" (").trim()
        val baseB = matchedB?.baseSpeciesName ?: nameB.substringBefore(" (").trim()
        if (baseA.isEmpty() || baseB.isEmpty()) return true
        if (baseA.equals(baseB, ignoreCase = true)) return true
        val famA = matchedA?.familyId
        val famB = matchedB?.familyId
        return !famA.isNullOrBlank() && famA == famB
    }

    private fun canLinkByWeight(summary: ParsedFrameResult, appraisal: ParsedFrameResult): Boolean {
        if (summary.heightM <= 0.0 || summary.weightKg <= 0.0) return false

        val primaryWeightMatches = appraisal.weightKg > 0.0 &&
            abs(summary.weightKg - appraisal.weightKg) <= 0.02
        val secondaryCpMatches = cpsMatchForSecondaryLink(summary.cp, appraisal.cp)

        val sumBase = summary.matchedSpecies?.baseSpeciesName
            ?: summary.speciesName.substringBefore(" (").trim()
        val appBase = appraisal.matchedSpecies?.baseSpeciesName
            ?: appraisal.speciesName.substringBefore(" (").trim()
        if (sumBase.isNotEmpty() && appBase.isNotEmpty() && !sumBase.equals(appBase, ignoreCase = true)) {
            val sameFamily = !summary.matchedSpecies?.familyId.isNullOrBlank() &&
                summary.matchedSpecies?.familyId == appraisal.matchedSpecies?.familyId
            if (!(sameFamily && (primaryWeightMatches || secondaryCpMatches))) {
                return false
            }
        }

        if (primaryWeightMatches) return true
        if (secondaryCpMatches) return true

        // Appraisal weight differed and CP did not match as secondary anchor -> different Pokémon
        if (appraisal.weightKg > 0.0) return false

        // Appraisal weight was occluded (0.0kg): reject if both CPs are visible and belong to different Pokémon
        if (cpsClearlyConflictWhenWeightMissing(summary.cp, appraisal.cp)) return false

        return true
    }

    private fun formatWeightLinkBadge(summary: ParsedFrameResult, appraisal: ParsedFrameResult): String {
        return when {
            appraisal.weightKg > 0.0 && abs(summary.weightKg - appraisal.weightKg) <= 0.02 ->
                String.format(Locale.US, "Linked %.2fkg ✓", summary.weightKg)
            cpsMatchForSecondaryLink(summary.cp, appraisal.cp) ->
                "Linked CP ${summary.cp} ✓"
            else ->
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
        // Prefer manual form override (if matching this species/Dex), else Summary's exact form, else Appraisal caught banner
        val autoSp = summary.matchedSpecies ?: appraisal?.matchedSpecies
        val override = manualFormOverride
        val sp = if (override != null && autoSp != null &&
            (override.dexNumber == autoSp.dexNumber || override.baseSpeciesName.equals(autoSp.baseSpeciesName, ignoreCase = true))
        ) {
            override
        } else {
            autoSp
        }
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
            summary.sizeClass == "XXS" || appraisal?.sizeClass == "XXS" -> "XXS"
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
        val resolvedMoves = PvpRankingEngine.normalizeMoveOrder(
            LinkedHashSet<String>().apply {
                addAll(summary.detectedMoves)
                appraisal?.detectedMoves?.let { addAll(it) }
            }.toList()
        )
        val resolvedOrderReliable = summary.moveOrderReliable || (appraisal?.moveOrderReliable == true)
        val resolvedConfirmedSingle = summary.dualMoved == false || appraisal?.dualMoved == false
        val resolvedDualMoved = when {
            resolvedConfirmedSingle -> false
            summary.dualMoved == true || appraisal?.dualMoved == true -> true
            else -> PvpRankingEngine.inferDualMovedFromMoves(resolvedMoves)
        }
        val resolvedLegacyMove = summary.legacyMove ||
            (appraisal?.legacyMove == true) ||
            PvpRankingEngine.hasLegacyMoveForSpecies(speciesName, resolvedMoves, sp?.eliteMoves ?: emptyList())
        val resolvedPurified = summary.isPurified || (appraisal?.isPurified == true)
        val resolvedShadow = !resolvedPurified && (summary.isShadow || (appraisal?.isShadow == true))
        val resolvedLucky = summary.isLucky || (appraisal?.isLucky == true)
        val resolvedGender = mergeGender(summary.gender, appraisal?.gender)

        val nick = ShowcaseEngine.formatShowcaseNickname(
            speciesName = speciesName,
            sizeClass = sizeClass,
            totalScore = score.totalScore,
            config = config,
            ivAttack = atk,
            ivDefense = def,
            ivHp = hp,
            includeHexIvs = ivLinked,
            dualMoved = resolvedDualMoved,
            legacyMove = resolvedLegacyMove,
            isShadow = resolvedShadow,
            isPurified = resolvedPurified
        )

        return ActivePokemonScan(
            speciesName = speciesName,
            cp = summary.cp ?: appraisal?.cp,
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
            nickname = nick,
            dualMoved = resolvedDualMoved,
            legacyMove = resolvedLegacyMove,
            isShadow = resolvedShadow,
            isPurified = resolvedPurified,
            isLucky = resolvedLucky,
            gender = resolvedGender,
            detectedMoves = resolvedMoves,
            confirmedSingleMoved = resolvedConfirmedSingle,
            moveOrderReliable = resolvedOrderReliable
        )
    }

    private fun mergeGender(primary: PokemonGender, secondary: PokemonGender?): PokemonGender {
        if (primary != PokemonGender.UNKNOWN) return primary
        if (secondary != null && secondary != PokemonGender.UNKNOWN) return secondary
        return PokemonGender.UNKNOWN
    }
}
