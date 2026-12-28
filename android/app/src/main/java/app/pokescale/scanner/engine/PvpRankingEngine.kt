package app.pokescale.scanner.engine

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class PvpLeagueRank(
    val league: String, // "G", "U", or "M"
    val leagueName: String,
    val cpCap: Int,
    val rank: Int,
    val statProduct: Long,
    val statProductPct: Double,
    val targetCp: Int,
    val targetLevel: Double,
    val effectiveAttack: Double,
    val effectiveDefense: Double,
    val effectiveHp: Int
)

data class PvpEvolutionStageResult(
    val species: PokemonSpeciesEntry,
    val evolvedNowCp: Int?,
    val maxLv50Cp: Int,
    val leagues: List<PvpLeagueRank>,
    val skippedNotes: List<String>
)

data class PvpEvaluation(
    val inferredLevel: Double?,
    val cpUsed: Int?,
    val stages: List<PvpEvolutionStageResult>
)

data class PurifiedPvpEvaluation(
    val purifiedAtk: Int,
    val purifiedDef: Int,
    val purifiedHp: Int,
    val purifiedLevel: Double,
    val purifiedCurrentCp: Int?,
    val evaluation: PvpEvaluation
)

data class MoveDetectionResult(
    val movesSectionVisible: Boolean,
    val hasSecondMove: Boolean?,
    val hasLegacyMove: Boolean,
    val detectedLegacyMoves: List<String>,
    val detectedMoveNames: List<String> = emptyList(),
    val moveOrderReliable: Boolean = false
)

/**
 * 100% Offline Pokémon GO PvP Stat-Product Ranker (Great League 1500, Ultra League 2500, and Level 50 Master League for >93% IVs).
 * Computes exact #1-#4096 IV ranks across all reachable forward evolutionary stages below CP limit,
 * auto-detects Dual Move (2) and Legacy Move (+) from OCR text, and formats 12-char PvP / XXL strings.
 */
object PvpRankingEngine {

    const val GREAT_LEAGUE_CAP = 1500
    const val ULTRA_LEAGUE_CAP = 2500
    const val MASTER_LEAGUE_CAP = 10000

    private val cpMultipliers = doubleArrayOf(
        0.094, 0.1351374318, 0.16639787, 0.192650919, 0.21573247, 0.2365726613, 0.25572005,
        0.2735303812, 0.29024988, 0.3060573775, 0.3210876, 0.3354450362, 0.34921268, 0.3624577511,
        0.3752356, 0.387592416, 0.39956728, 0.4111935514, 0.4225, 0.4329264091, 0.44310755,
        0.4530599591, 0.4627984, 0.472336093, 0.48168495, 0.4908558003, 0.49985844, 0.508701765,
        0.51739395, 0.5259425113, 0.5343543, 0.5426357375, 0.5507927, 0.5588305862, 0.5667545,
        0.5745691333, 0.5822789, 0.5898879072, 0.5974, 0.6048236651, 0.6121573, 0.6194041216,
        0.6265671, 0.6336491432, 0.64065295, 0.6475809666, 0.65443563, 0.6612192524, 0.667934,
        0.6745818959, 0.6811649, 0.6876849038, 0.69414365, 0.70054287, 0.7068842, 0.7131691091,
        0.7193991, 0.7255756136, 0.7317, 0.7347410093, 0.7377695, 0.7407855938, 0.74378943,
        0.7467812109, 0.74976104, 0.7527290867, 0.7556855, 0.7586303683, 0.76156384, 0.7644860647,
        0.76739717, 0.7702972656, 0.7731865, 0.7760649616, 0.77893275, 0.7817900548, 0.784637,
        0.7874736075, 0.7903, 0.792803968, 0.79530001, 0.797800015, 0.8003, 0.802799995, 0.8053,
        0.8078, 0.81029999, 0.812799985, 0.81529999, 0.81779999, 0.82029999, 0.82279999,
        0.82529999, 0.82779999, 0.83029999, 0.83279999, 0.83529999, 0.83779999, 0.84029999
    )

    private data class CachedLeagueTable(
        val maxStatProduct: Double,
        val sortedDesc: DoubleArray
    )

    private val tableCache = HashMap<String, CachedLeagueTable>()

    private val speciesLegacyMoves: Map<String, List<String>> = mapOf(
        "venusaur" to listOf("Frenzy Plant"),
        "charizard" to listOf("Blast Burn", "Dragon Breath", "Wing Attack", "Ember", "Flamethrower"),
        "blastoise" to listOf("Hydro Cannon"),
        "butterfree" to listOf("Bug Bite"),
        "beedrill" to listOf("Drill Run", "Bug Bite"),
        "pidgeot" to listOf("Wing Attack", "Gust", "Air Cutter"),
        "fearow" to listOf("Twister"),
        "pikachu" to listOf("Surf", "Present", "Thunder", "Quick Attack"),
        "raichu" to listOf("Thunder Shock"),
        "sandslash" to listOf("Night Slash", "Shadow Claw"),
        "clefable" to listOf("Pound"),
        "ninetales" to listOf("Ember", "Flamethrower", "Fire Blast"),
        "wigglytuff" to listOf("Play Rough"),
        "venomoth" to listOf("Poison Fang", "Bug Bite"),
        "primeape" to listOf("Karate Chop", "Cross Chop", "Rage Fist"),
        "poliwrath" to listOf("Counter", "Mud Shot", "Submission"),
        "alakazam" to listOf("Counter", "Psychic", "Dazzling Gleam"),
        "machamp" to listOf("Karate Chop", "Payback", "Stone Edge", "Submission"),
        "victreebel" to listOf("Magical Leaf"),
        "golem" to listOf("Rollout", "Mud Shot", "Ancient Power"),
        "rapidash" to listOf("Wild Charge"),
        "slowbro" to listOf("Surf"),
        "magneton" to listOf("Thunder Shock", "Discharge"),
        "dewgong" to listOf("Ice Shard", "Icy Wind", "Aqua Jet"),
        "muk" to listOf("Lick"),
        "cloyster" to listOf("Blizzard"),
        "haunter" to listOf("Lick", "Shadow Ball"),
        "gengar" to listOf("Lick", "Shadow Claw", "Shadow Punch", "Sludge Wave", "Psychic", "Dark Pulse"),
        "hypno" to listOf("Psyshock", "Shadow Ball"),
        "kingler" to listOf("Mud Shot"),
        "exeggutor" to listOf("Confusion", "Zen Headbutt"),
        "marowak" to listOf("Shadow Bone"),
        "hitmonchan" to listOf("Brick Break"),
        "lickitung" to listOf("Body Slam"),
        "weezing" to listOf("Acid"),
        "rhydon" to listOf("Megahorn"),
        "seaking" to listOf("Poison Jab", "Icy Wind", "Drill Run"),
        "starmie" to listOf("Quick Attack", "Psybeam"),
        "jynx" to listOf("Ice Punch"),
        "gyarados" to listOf("Aqua Tail", "Dragon Tail", "Dragon Breath", "Dragon Pulse", "Twister"),
        "lapras" to listOf("Ice Shard", "Ice Beam", "Dragon Pulse"),
        "vaporeon" to listOf("Scald", "Last Resort"),
        "jolteon" to listOf("Zap Cannon", "Last Resort"),
        "flareon" to listOf("Superpower", "Last Resort", "Heat Wave"),
        "omastar" to listOf("Rock Throw", "Rock Slide"),
        "kabutops" to listOf("Fury Cutter"),
        "snorlax" to listOf("Yawn"),
        "articuno" to listOf("Hurricane"),
        "zapdos" to listOf("Thunder Shock"),
        "moltres" to listOf("Sky Attack"),
        "dragonite" to listOf("Draco Meteor", "Dragon Pulse"),
        "mewtwo" to listOf("Psystrike", "Shadow Ball", "Hyper Beam"),
        "meganium" to listOf("Frenzy Plant"),
        "typhlosion" to listOf("Blast Burn"),
        "feraligatr" to listOf("Hydro Cannon", "Water Gun"),
        "noctowl" to listOf("Night Shade"),
        "ampharos" to listOf("Dragon Pulse"),
        "politoed" to listOf("Earthquake"),
        "jumpluff" to listOf("Acrobatics"),
        "quagsire" to listOf("Aqua Tail"),
        "espeon" to listOf("Shadow Ball", "Last Resort"),
        "umbreon" to listOf("Last Resort", "Psychic"),
        "slowking" to listOf("Surf"),
        "steelix" to listOf("Psychic Fangs"),
        "scizor" to listOf("Night Slash"),
        "ursaring" to listOf("High Horsepower"),
        "piloswine" to listOf("Ancient Power"),
        "kingdra" to listOf("Water Gun"),
        "tyranitar" to listOf("Smack Down"),
        "lugia" to listOf("Aeroblast"),
        "ho-oh" to listOf("Sacred Fire", "Earthquake"),
        "sceptile" to listOf("Frenzy Plant"),
        "blaziken" to listOf("Blast Burn", "Stone Edge"),
        "swampert" to listOf("Hydro Cannon"),
        "shiftry" to listOf("Bullet Seed"),
        "gardevoir" to listOf("Synchronoise"),
        "slaking" to listOf("Body Slam"),
        "breloom" to listOf("Grass Knot"),
        "hariyama" to listOf("Force Palm"),
        "delcatty" to listOf("Charm"),
        "sableye" to listOf("Return"),
        "aggron" to listOf("Meteor Beam"),
        "altaria" to listOf("Moonblast"),
        "flygon" to listOf("Earth Power"),
        "milotic" to listOf("Surf"),
        "walrein" to listOf("Powder Snow", "Icicle Spear"),
        "salamence" to listOf("Outrage"),
        "metagross" to listOf("Meteor Mash"),
        "regirock" to listOf("Earthquake"),
        "regice" to listOf("Thunder"),
        "registeel" to listOf("Zap Cannon"),
        "latias" to listOf("Mist Ball"),
        "latios" to listOf("Luster Purge"),
        "kyogre" to listOf("Origin Pulse"),
        "groudon" to listOf("Precipice Blades", "Fire Punch"),
        "rayquaza" to listOf("Breaking Swipe", "Hurricane", "Dragon Ascent"),
        "torterra" to listOf("Frenzy Plant"),
        "infernape" to listOf("Blast Burn"),
        "empoleon" to listOf("Hydro Cannon"),
        "staraptor" to listOf("Gust"),
        "luxray" to listOf("Psychic Fangs"),
        "roserade" to listOf("Bullet Seed", "Weather Ball"),
        "garchomp" to listOf("Earth Power"),
        "lucario" to listOf("Force Palm"),
        "abomasnow" to listOf("Weather Ball"),
        "electivire" to listOf("Flamethrower"),
        "magmortar" to listOf("Thunderbolt"),
        "togekiss" to listOf("Aura Sphere"),
        "leafeon" to listOf("Bullet Seed", "Last Resort"),
        "glaceon" to listOf("Water Pulse", "Last Resort"),
        "mamoswine" to listOf("Ancient Power"),
        "porygon2" to listOf("Tri Attack"),
        "porygon-z" to listOf("Tri Attack"),
        "gallade" to listOf("Synchronoise"),
        "dusknoir" to listOf("Shadow Ball"),
        "dialga" to listOf("Roar of Time"),
        "palkia" to listOf("Spacial Rend"),
        "heatran" to listOf("Magma Storm"),
        "giratina" to listOf("Shadow Force"),
        "cresselia" to listOf("Grass Knot"),
        "serperior" to listOf("Frenzy Plant"),
        "emboar" to listOf("Blast Burn"),
        "samurott" to listOf("Hydro Cannon"),
        "gigalith" to listOf("Meteor Beam"),
        "conkeldurr" to listOf("Brutal Swing"),
        "leavanny" to listOf("Shadow Claw"),
        "krookodile" to listOf("Outrage"),
        "cofagrigus" to listOf("Shadow Claw"),
        "chandelure" to listOf("Poltergeist"),
        "haxorus" to listOf("Breaking Swipe"),
        "hydreigon" to listOf("Brutal Swing"),
        "cobalion" to listOf("Sacred Sword"),
        "terrakion" to listOf("Sacred Sword"),
        "virizion" to listOf("Sacred Sword"),
        "reshiram" to listOf("Fusion Flare"),
        "zekrom" to listOf("Fusion Bolt"),
        "kyurem" to listOf("Glaciate"),
        "chesnaught" to listOf("Frenzy Plant"),
        "delphox" to listOf("Blast Burn"),
        "greninja" to listOf("Hydro Cannon"),
        "talonflame" to listOf("Incinerate"),
        "sylveon" to listOf("Psyshock", "Last Resort"),
        "goodra" to listOf("Thunder Punch"),
        "noivern" to listOf("Boomburst"),
        "xerneas" to listOf("Geomancy"),
        "yveltal" to listOf("Oblivion Wing"),
        "decidueye" to listOf("Frenzy Plant"),
        "incineroar" to listOf("Blast Burn"),
        "primarina" to listOf("Hydro Cannon"),
        "vikavolt" to listOf("Volt Switch"),
        "bewear" to listOf("Drain Punch"),
        "tsareena" to listOf("High Jump Kick"),
        "kommo" to listOf("Clanging Scales"),
        "kommo-o" to listOf("Clanging Scales"),
        "obstagoon" to listOf("Obstruct"),
        "annihilape" to listOf("Rage Fist"),
        "clodsire" to listOf("Megahorn"),
        "ursaluna" to listOf("High Horsepower"),
        "meowscarada" to listOf("Frenzy Plant"),
        "skeledirge" to listOf("Blast Burn"),
        "quaquaval" to listOf("Hydro Cannon"),
        "pawmot" to listOf("Brick Break"),
        "tinkaton" to listOf("Gigaton Hammer")
    )

    private val fastMoveRegex = Regex(
        "\\b(?:INCINERATE|EXTRASENSORY|STEEL\\s+WING|HIDDEN\\s+POWER|MAGICAL\\s+LEAF|VINE\\s+WHIP|RAZOR\\s+LEAF|BULLET\\s+SEED|LEAFAGE|WING\\s+ATTACK|DRAGON\\s+BREATH|FIRE\\s+SPIN|FIRE\\s+FANG|EMBER|WATER\\s+GUN|WATERFALL|BUBBLE(?!\\s+BEAM)|WATER\\s+SHURIKEN|MUD\\s+SHOT|MUD[- ]SLAP|SAND\\s+ATTACK|POWDER\\s+SNOW|ICE\\s+SHARD|FROST\\s+BREATH|ICE\\s+FANG|COUNTER|KARATE\\s+CHOP|DOUBLE\\s+KICK|FORCE\\s+PALM|LOW\\s+KICK|ROCK\\s+SMASH|SHADOW\\s+CLAW|HEX|LICK|ASTONISH|SNARL|BITE|SUCKER\\s+PUNCH|FEINT\\s+ATTACK|POISON\\s+JAB|POISON\\s+STING|ACID(?!\\s+SPRAY)|ROCK\\s+THROW|SMACK\\s+DOWN|ROLLOUT|METAL\\s+CLAW|BULLET\\s+PUNCH|IRON\\s+TAIL|METAL\\s+SOUND|THUNDER\\s+SHOCK|VOLT\\s+SWITCH|SPARK|CHARGE\\s+BEAM|THUNDER\\s+FANG|CONFUSION|PSYCHO\\s+CUT|ZEN\\s+HEADBUTT|PSYWAVE|CHARM|FAIRY\\s+WIND|GEOMANCY|DRAGON\\s+TAIL|TACKLE|QUICK\\s+ATTACK|SCRATCH|POUND|LOCK[- ]ON|TAKE\\s+DOWN|YAWN|PRESENT|BUG\\s+BITE|FURY\\s+CUTTER|INFESTATION|STRUGGLE\\s+BUG|AIR\\s+SLASH|GUST|PECK)\\b",
        RegexOption.IGNORE_CASE
    )

    private val chargedMoveRegex = Regex(
        "\\b(?:BRAVE\\s+BIRD|SACRED\\s+FIRE|EARTHQUAKE|FIRE\\s+BLAST|SOLAR\\s+BEAM|FRENZY\\s+PLANT|SLUDGE\\s+BOMB|SLUDGE\\s+WAVE|SLUDGE(?!\\s+(?:BOMB|WAVE))|PETAL\\s+BLIZZARD|SEED\\s+BOMB|POWER\\s+WHIP|LEAF\\s+BLADE|LEAF\\s+STORM|GRASS\\s+KNOT|ENERGY\\s+BALL|TRAILBLAZE|FLOWER\\s+TRICK|SEED\\s+FLARE|BLAST\\s+BURN|FLAMETHROWER|OVERHEAT|FLAME\\s+CHARGE|FLAME\\s+WHEEL|HEAT\\s+WAVE|MYSTICAL\\s+FIRE|BLAZE\\s+KICK|FUSION\\s+FLARE|MAGMA\\s+STORM|TORCH\\s+SONG|V[- ]CREATE|HYDRO\\s+CANNON|HYDRO\\s+PUMP|SURF|SCALD|AQUA\\s+TAIL|AQUA\\s+JET|LIQUIDATION|MUDDY\\s+WATER|ORIGIN\\s+PULSE|WATER\\s+PULSE|BUBBLE\\s+BEAM|RAZOR\\s+SHELL|CRABHAMMER|OCTAZOOKA|BRINE|CHILLING\\s+WATER|ICE\\s+BEAM|ICE\\s+PUNCH|ICY\\s+WIND|AVALANCHE|ICICLE\\s+SPEAR|BLIZZARD|TRIPLE\\s+AXEL|GLACIATE|AURORA\\s+BEAM|FREEZE[- ]DRY|FREEZE\\s+SHOCK|ICE\\s+BURN|CROSS\\s+CHOP|DYNAMIC\\s+PUNCH|CLOSE\\s+COMBAT|SUPERPOWER|AURA\\s+SPHERE|BRICK\\s+BREAK|SACRED\\s+SWORD|DRAIN\\s+PUNCH|POWER[- ]UP\\s+PUNCH|FOCUS\\s+BLAST|LOW\\s+SWEEP|HIGH\\s+JUMP\\s+KICK|SUBMISSION|FLYING\\s+PRESS|RAGE\\s+FANG|RAGE\\s+FIST|SHADOW\\s+BALL|SHADOW\\s+PUNCH|SHADOW\\s+BONE|SHADOW\\s+FORCE|SHADOW\\s+SNEAK|POLTERGEIST|OMINOUS\\s+WIND|NIGHT\\s+SHADE|MOONGEIST\\s+BEAM|SPIRIT\\s+SHACKLE|FOUL\\s+PLAY|CRUNCH|DARK\\s+PULSE|NIGHT\\s+SLASH|BRUTAL\\s+SWING|PAYBACK|OBSTRUCT|THROAT\\s+CHOP|DARKEST\\s+LARIAT|POISON\\s+FANG|ACID\\s+SPRAY|GUNK\\s+SHOT|CROSS\\s+POISON|VENOSHOCK|EARTH\\s+POWER|DRILL\\s+RUN|BULLDOZE|SCORCHING\\s+SANDS|HIGH\\s+HORSEPOWER|SAND\\s+TOMB|PRECIPICE\\s+BLADES|MUD\\s+BOMB|BONE\\s+CLUB|DIG|SANDSEAR\\s+STORM|ROCK\\s+SLIDE|STONE\\s+EDGE|ROCK\\s+BLAST|ROCK\\s+WRECKER|POWER\\s+GEM|METEOR\\s+BEAM|ANCIENT\\s+POWER|ROCK\\s+TOMB|IRON\\s+HEAD|METEOR\\s+MASH|FLASH\\s+CANNON|HEAVY\\s+SLAM|GYRO\\s+BALL|MAGNET\\s+BOMB|MIRROR\\s+SHOT|DOOM\\s+DESIRE|DOUBLE\\s+IRON\\s+BASH|SUNSTEEL\\s+STRIKE|BEHEMOTH\\s+BLADE|BEHEMOTH\\s+BASH|GIGATON\\s+HAMMER|WILD\\s+CHARGE|THUNDERBOLT|DISCHARGE|ZAP\\s+CANNON|THUNDER\\s+PUNCH|FUSION\\s+BOLT|THUNDER\\s+CAGE|THUNDER(?!\\s+(?:SHOCK|PUNCH|FANG|CAGE))|AURA\\s+WHEEL|WILDBOLT\\s+STORM|PARABOLIC\\s+CHARGE|PSYCHIC\\s+FANGS|PSYCHIC(?!\\s+FANGS)|PSYSHOCK|PSYBEAM|FUTURE\\s+SIGHT|PSYSTRIKE|SYNCHRONOISE|MIST\\s+BALL|LUSTER\\s+PURGE|PSYCHO\\s+BOOST|MIRROR\\s+COAT|PLAY\\s+ROUGH|MOONBLAST|DAZZLING\\s+GLEAM|DISARMING\\s+VOICE|DRAINING\\s+KISS|NATURE'?S\\s+MADNESS|SPRINGTIDE\\s+STORM|DRAGON\\s+CLAW|OUTRAGE|DRACO\\s+METEOR|BREAKING\\s+SWIPE|DRAGON\\s+PULSE|SPACIAL\\s+REND|ROAR\\s+OF\\s+TIME|CLANGING\\s+SCALES|DRAGON\\s+ENERGY|TWISTER|BODY\\s+SLAM|HYPER\\s+BEAM|HYPER\\s+FANG|RETURN|FRUSTRATION|LAST\\s+RESORT|TRI\\s+ATTACK|SWIFT|STOMP|HEADBUTT|GIGA\\s+IMPACT|WEATHER\\s+BALL|BOOMBURST|SKULL\\s+BASH|TECHNO\\s+BLAST|CRUSH\\s+GRIP|X[- ]SCISSOR|MEGAHORN|SIGNAL\\s+BEAM|BUG\\s+BUZZ|LUNGE|SKY\\s+ATTACK|HURRICANE|DRILL\\s+PECK|AERIAL\\s+ACE|ACROBATICS|FLY|OBLIVION\\s+WING|AEROBLAST|DRAGON\\s+ASCENT|AIR\\s+CUTTER|FEATHER\\s+DANCE|BLEAKWIND\\s+STORM)\\b",
        RegexOption.IGNORE_CASE
    )

    private val dualTypeRegex = Regex(
        "\\b(?:NORMAL|FIRE|WATER|GRASS|ELECTRIC|ICE|FIGHTING|POISON|GROUND|FLYING|PSYCHIC|BUG|ROCK|GHOST|DRAGON|DARK|STEEL|FAIRY)\\s*/\\s*(?:NORMAL|FIRE|WATER|GRASS|ELECTRIC|ICE|FIGHTING|POISON|GROUND|FLYING|PSYCHIC|BUG|ROCK|GHOST|DRAGON|DARK|STEEL|FAIRY)\\b",
        RegexOption.IGNORE_CASE
    )

    private val moveOcrGlitchRegex = Regex(
        "\\b[l1|](ncinerate|ce\\s+(?:beam|shard|punch|fang|burn)|cy\\s+wind|cicle\\s+spear|ron\\s+(?:head|tail)|nfestation)\\b",
        RegexOption.IGNORE_CASE
    )

    private fun normalizeMoveOcrGlitches(text: String): String =
        moveOcrGlitchRegex.replace(text) { m -> "I${m.groupValues[1]}" }

    private fun isFastMoveName(moveName: String): Boolean {
        val clean = moveName.replace(Regex("\\s+"), " ").trim()
        return clean.isNotEmpty() && fastMoveRegex.matchEntire(clean) != null
    }

    private fun isChargedMoveName(moveName: String): Boolean {
        val clean = moveName.replace(Regex("\\s+"), " ").trim()
        return clean.isNotEmpty() && chargedMoveRegex.matchEntire(clean) != null
    }

    fun hasLegacyMoveForSpecies(
        speciesName: String,
        moves: List<String>,
        eliteMoves: List<String> = emptyList()
    ): Boolean {
        if (moves.isEmpty()) return false
        val baseKey = speciesName.substringBefore(" (").trim().lowercase(Locale.US)
        val pool = LinkedHashSet<String>()
        for (m in eliteMoves) {
            val clean = m.replace(Regex("\\s+"), " ").trim().lowercase(Locale.US)
            if (clean.isNotEmpty()) pool.add(clean)
        }
        for (m in speciesLegacyMoves[baseKey].orEmpty()) {
            val clean = m.replace(Regex("\\s+"), " ").trim().lowercase(Locale.US)
            if (clean.isNotEmpty()) pool.add(clean)
        }
        if (pool.isEmpty()) return false
        return moves.any { m -> pool.contains(m.replace(Regex("\\s+"), " ").trim().lowercase(Locale.US)) }
    }

    fun normalizeMoveOrder(moves: List<String>): List<String> {
        if (moves.isEmpty()) return emptyList()
        val fastMoves = ArrayList<String>(1)
        val chargedMoves = ArrayList<String>(2)
        val seenFast = HashSet<String>()
        val seenCharged = HashSet<String>()
        for (raw in moves) {
            val clean = raw.replace(Regex("\\s+"), " ").trim()
            if (clean.isEmpty()) continue
            val key = clean.lowercase(Locale.US)
            val isFast = isFastMoveName(clean)
            val isCharged = isChargedMoveName(clean)
            if (isFast && !isCharged) {
                if (seenFast.add(key)) fastMoves.add(clean)
            } else {
                if (seenCharged.add(key)) chargedMoves.add(clean)
            }
        }
        return fastMoves + chargedMoves
    }

    fun inferDualMovedFromMoves(moves: List<String>): Boolean {
        val uniqueLower = LinkedHashSet<String>()
        val chargedLower = LinkedHashSet<String>()
        for (raw in moves) {
            val clean = raw.replace(Regex("\\s+"), " ").trim()
            if (clean.isEmpty()) continue
            val key = clean.lowercase(Locale.US)
            uniqueLower.add(key)
            if (isChargedMoveName(clean) && !isFastMoveName(clean)) {
                chargedLower.add(key)
            }
        }
        return uniqueLower.size >= 3 || chargedLower.size >= 2
    }

    fun calculatePokemonCp(
        baseAttack: Int,
        baseDefense: Int,
        baseStamina: Int,
        ivAttack: Int,
        ivDefense: Int,
        ivHp: Int,
        cpm: Double
    ): Int {
        val atk = (baseAttack + ivAttack).toDouble()
        val def = (baseDefense + ivDefense).toDouble()
        val sta = (baseStamina + ivHp).toDouble()
        val raw = floor((atk * sqrt(def) * sqrt(sta) * cpm * cpm) / 10.0).toInt()
        return max(10, raw)
    }

    fun calculatePokemonCpAtLevel(
        baseAttack: Int,
        baseDefense: Int,
        baseStamina: Int,
        ivAttack: Int,
        ivDefense: Int,
        ivHp: Int,
        level: Double
    ): Int {
        val idx = ((level - 1.0) * 2.0).roundToInt().coerceIn(0, cpMultipliers.lastIndex)
        return calculatePokemonCp(baseAttack, baseDefense, baseStamina, ivAttack, ivDefense, ivHp, cpMultipliers[idx])
    }

    private fun getLeagueTable(
        baseAttack: Int,
        baseDefense: Int,
        baseStamina: Int,
        cpCap: Int
    ): CachedLeagueTable {
        val key = "$baseAttack:$baseDefense:$baseStamina:$cpCap"
        synchronized(tableCache) {
            tableCache[key]?.let { return it }
        }

        val products = DoubleArray(4096)
        var cursor = 0
        var maxSp = 0.0

        for (a in 0..15) {
            val atk = (baseAttack + a).toDouble()
            for (d in 0..15) {
                val def = (baseDefense + d).toDouble()
                val sqrtDef = sqrt(def)
                for (h in 0..15) {
                    val sta = (baseStamina + h).toDouble()
                    val sqrtSta = sqrt(sta)

                    var chosenIdx = 0
                    for (idx in cpMultipliers.lastIndex downTo 0) {
                        val cpm = cpMultipliers[idx]
                        val cp = max(10, floor((atk * sqrtDef * sqrtSta * cpm * cpm) / 10.0).toInt())
                        if (cp <= cpCap) {
                            chosenIdx = idx
                            break
                        }
                    }
                    val cpm = cpMultipliers[chosenIdx]
                    val effHp = max(10, floor(sta * cpm).toInt())
                    val sp = (atk * cpm) * (def * cpm) * effHp.toDouble()
                    products[cursor++] = sp
                    if (sp > maxSp) maxSp = sp
                }
            }
        }

        products.sort()
        // Reverse into descending order
        var left = 0
        var right = products.lastIndex
        while (left < right) {
            val tmp = products[left]
            products[left] = products[right]
            products[right] = tmp
            left++
            right--
        }

        val built = CachedLeagueTable(maxSp, products)
        synchronized(tableCache) {
            tableCache[key] = built
        }
        return built
    }

    fun calculatePvpLeagueRank(
        species: PokemonSpeciesEntry,
        ivAttack: Int,
        ivDefense: Int,
        ivHp: Int,
        league: String
    ): PvpLeagueRank? {
        if (species.baseAttack <= 0 || species.baseDefense <= 0 || species.baseStamina <= 0) return null
        val a = ivAttack.coerceIn(0, 15)
        val d = ivDefense.coerceIn(0, 15)
        val h = ivHp.coerceIn(0, 15)
        val cpCap = when (league) {
            "G" -> GREAT_LEAGUE_CAP
            "U" -> ULTRA_LEAGUE_CAP
            "M" -> MASTER_LEAGUE_CAP
            else -> return null
        }

        var chosenIdx = 0
        var chosenCp = 10
        for (idx in cpMultipliers.lastIndex downTo 0) {
            val cp = calculatePokemonCp(
                species.baseAttack,
                species.baseDefense,
                species.baseStamina,
                a,
                d,
                h,
                cpMultipliers[idx]
            )
            if (cp <= cpCap) {
                chosenIdx = idx
                chosenCp = cp
                break
            }
        }

        val cpm = cpMultipliers[chosenIdx]
        val effAtk = (species.baseAttack + a) * cpm
        val effDef = (species.baseDefense + d) * cpm
        val effHp = max(10, floor((species.baseStamina + h) * cpm).toInt())
        val statProd = effAtk * effDef * effHp.toDouble()

        val table = getLeagueTable(species.baseAttack, species.baseDefense, species.baseStamina, cpCap)
        var lo = 0
        var hi = table.sortedDesc.size
        val target = statProd + 1e-6
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (table.sortedDesc[mid] > target) {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        val rank = min(4096, lo + 1)
        val pct = if (table.maxStatProduct > 0.0) {
            ((statProd / table.maxStatProduct) * 10000.0).roundToInt() / 100.0
        } else {
            0.0
        }

        return PvpLeagueRank(
            league = league,
            leagueName = when (league) {
                "G" -> "Great League"
                "U" -> "Ultra League"
                else -> "Master League"
            },
            cpCap = cpCap,
            rank = rank,
            statProduct = statProd.toLong(),
            statProductPct = pct,
            targetCp = chosenCp,
            targetLevel = 1.0 + chosenIdx * 0.5,
            effectiveAttack = (effAtk * 10.0).roundToInt() / 10.0,
            effectiveDefense = (effDef * 10.0).roundToInt() / 10.0,
            effectiveHp = effHp
        )
    }

    fun inferPokemonLevelFromCp(
        species: PokemonSpeciesEntry,
        ivAttack: Int,
        ivDefense: Int,
        ivHp: Int,
        observedCp: Int?
    ): Double? {
        if (observedCp == null || observedCp < 10) return null
        if (species.baseAttack <= 0 || species.baseDefense <= 0 || species.baseStamina <= 0) return null

        val a = ivAttack.coerceIn(0, 15)
        val d = ivDefense.coerceIn(0, 15)
        val h = ivHp.coerceIn(0, 15)

        var closestIdx = -1
        var closestDiff = Int.MAX_VALUE
        for (idx in cpMultipliers.indices) {
            val cp = calculatePokemonCp(
                species.baseAttack,
                species.baseDefense,
                species.baseStamina,
                a,
                d,
                h,
                cpMultipliers[idx]
            )
            if (cp == observedCp) {
                return 1.0 + idx * 0.5
            }
            val diff = abs(cp - observedCp)
            if (diff < closestDiff) {
                closestDiff = diff
                closestIdx = idx
            }
        }
        return if (closestIdx != -1 && closestDiff <= max(6, (observedCp * 0.03).roundToInt())) {
            1.0 + closestIdx * 0.5
        } else {
            null
        }
    }

    private fun statTotal(sp: PokemonSpeciesEntry): Int =
        sp.baseAttack + sp.baseDefense + sp.baseStamina

    fun formatPvpStageLabel(speciesName: String): String {
        val trimmed = speciesName.trim()
        if (trimmed.isEmpty()) return ""
        if (Regex("\\(male\\)", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) {
            return Regex("\\s*\\(male\\)\\s*", RegexOption.IGNORE_CASE).replace(trimmed, " ♂").trim()
        }
        if (Regex("\\(female\\)", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) {
            return Regex("\\s*\\(female\\)\\s*", RegexOption.IGNORE_CASE).replace(trimmed, " ♀").trim()
        }
        return trimmed
    }

    private fun isBurmyCloakCompatible(source: PokemonSpeciesEntry, cand: PokemonSpeciesEntry): Boolean {
        if (source.dexNumber == 412 && cand.dexNumber == 413) {
            return source.form.trim().uppercase(Locale.US) == cand.form.trim().uppercase(Locale.US)
        }
        return true
    }

    fun isGenderSensitivePvpSpecies(
        species: PokemonSpeciesEntry,
        catalog: List<PokemonSpeciesEntry>
    ): Boolean {
        if (species.dexNumber == 415 || species.dexNumber == 757) return true
        if (catalog.any { it.dexNumber == species.dexNumber && ShowcaseEngine.requiredGenderForSpecies(it) != PokemonGender.UNKNOWN }) {
            return true
        }
        val stages = getReachableEvolutionStages(species, catalog, PokemonGender.UNKNOWN)
        return stages.any { ShowcaseEngine.requiredGenderForSpecies(it) != PokemonGender.UNKNOWN }
    }

    fun getReachableEvolutionStages(
        species: PokemonSpeciesEntry,
        catalog: List<PokemonSpeciesEntry>,
        gender: PokemonGender = PokemonGender.UNKNOWN
    ): List<PokemonSpeciesEntry> {
        if (gender == PokemonGender.MALE && (species.dexNumber == 415 || species.dexNumber == 757)) {
            return listOf(species)
        }
        if (species.evolveCandyCost == null && !species.freeTradeEvolve && species.evolvesTo.isEmpty()) {
            return listOf(species)
        }

        val regionalForms = setOf("ALOLA", "GALARIAN", "HISUIAN", "PALDEA")

        if (species.evolvesTo.isNotEmpty()) {
            val visited = LinkedHashMap<String, PokemonSpeciesEntry>()
            val queue = ArrayDeque<PokemonSpeciesEntry>()
            val rootKey = "${species.dexNumber}:${species.name.lowercase(Locale.US)}"
            visited[rootKey] = species
            queue.addLast(species)

            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                val curForm = cur.form.uppercase(Locale.US)
                val curIsRegional = curForm in regionalForms
                for (targetKey in cur.evolvesTo) {
                    val lower = targetKey.lowercase(Locale.US)
                    val directMatches = catalog.filter {
                        it.name.lowercase(Locale.US) == lower || it.baseSpeciesName.lowercase(Locale.US) == lower
                    }
                    val compatibleMatches = directMatches.filter { cand ->
                        if (!ShowcaseEngine.isGenderCompatible(cand, gender)) return@filter false
                        if (!isBurmyCloakCompatible(cur, cand)) return@filter false
                        val candForm = cand.form.uppercase(Locale.US)
                        if (curIsRegional) {
                            candForm == curForm || (candForm.isEmpty() && cand.dexNumber > cur.dexNumber && cand.dexNumber >= 862)
                        } else {
                            candForm !in regionalForms
                        }
                    }
                    for (match in compatibleMatches) {
                        val mKey = "${match.dexNumber}:${match.name.lowercase(Locale.US)}"
                        if (!visited.containsKey(mKey)) {
                            visited[mKey] = match
                            queue.addLast(match)
                        }
                    }
                }
            }
            return visited.values.sortedByDescending { statTotal(it) }
        }

        if (species.familyId.isBlank()) return listOf(species)

        val family = catalog.filter {
            it.familyId == species.familyId && it.baseAttack > 0 && it.baseDefense > 0 && it.baseStamina > 0
        }
        if (family.size <= 1) return listOf(species)

        val curForm = species.form.uppercase(Locale.US)
        val isRegional = curForm in regionalForms
        val curCost = species.evolveCandyCost
        val curStats = statTotal(species)

        val formCompatible = family.filter { cand ->
            if (cand.name == species.name && cand.dexNumber == species.dexNumber) return@filter true
            val candForm = cand.form.uppercase(Locale.US)
            if (isRegional) {
                candForm == curForm || (candForm.isEmpty() && cand.dexNumber > species.dexNumber && cand.dexNumber >= 862)
            } else {
                candForm !in regionalForms
            }
        }

        val reachable = ArrayList<PokemonSpeciesEntry>()
        reachable.add(species)
        for (cand in formCompatible) {
            if (cand.dexNumber == species.dexNumber) continue
            if (!ShowcaseEngine.isGenderCompatible(cand, gender)) continue
            if (!isBurmyCloakCompatible(species, cand)) continue
            val candCost = cand.evolveCandyCost
            val candStats = statTotal(cand)

            if (curCost != null && candCost != null) {
                if (candCost <= curCost && candStats <= curStats) continue
                if (curCost >= 50 && candCost <= 25) continue
            }
            if (candStats < (curStats * 0.92).roundToInt() && candCost != null) continue
            if (curCost != null && curCost >= 100 && candCost != null && !cand.freeTradeEvolve) continue

            reachable.add(cand)
        }

        return reachable.sortedWith(
            compareByDescending<PokemonSpeciesEntry> { if (it.evolveCandyCost == null) 1 else 0 }
                .thenByDescending { statTotal(it) }
        )
    }

    fun evaluatePvpStages(
        species: PokemonSpeciesEntry,
        ivAttack: Int,
        ivDefense: Int,
        ivHp: Int,
        catalog: List<PokemonSpeciesEntry>,
        observedCp: Int?,
        gender: PokemonGender = PokemonGender.UNKNOWN
    ): PvpEvaluation {
        val inferredLevel = inferPokemonLevelFromCp(species, ivAttack, ivDefense, ivHp, observedCp)
        val cpmNow = inferredLevel?.let { lvl ->
            val idx = ((lvl - 1.0) * 2.0).roundToInt().coerceIn(0, cpMultipliers.lastIndex)
            cpMultipliers[idx]
        }
        val maxCpm = cpMultipliers.last()
        val reachable = getReachableEvolutionStages(species, catalog, gender)

        val stageResults = ArrayList<PvpEvolutionStageResult>()
        for (stageSp in reachable) {
            if (stageSp.baseAttack <= 0 || stageSp.baseDefense <= 0 || stageSp.baseStamina <= 0) continue

            val maxLv50Cp = calculatePokemonCp(
                stageSp.baseAttack,
                stageSp.baseDefense,
                stageSp.baseStamina,
                ivAttack,
                ivDefense,
                ivHp,
                maxCpm
            )
            val evolvedNowCp = cpmNow?.let {
                calculatePokemonCp(
                    stageSp.baseAttack,
                    stageSp.baseDefense,
                    stageSp.baseStamina,
                    ivAttack,
                    ivDefense,
                    ivHp,
                    it
                )
            }

            val leagues = ArrayList<PvpLeagueRank>(2)
            val skipped = ArrayList<String>(2)

            if (evolvedNowCp != null && evolvedNowCp > GREAT_LEAGUE_CAP) {
                skipped.add("${stageSp.baseSpeciesName} GL hidden (CP $evolvedNowCp >1500)")
            } else {
                calculatePvpLeagueRank(stageSp, ivAttack, ivDefense, ivHp, "G")?.let { leagues.add(it) }
            }

            if (maxLv50Cp > GREAT_LEAGUE_CAP) {
                if (evolvedNowCp != null && evolvedNowCp > ULTRA_LEAGUE_CAP) {
                    skipped.add("${stageSp.baseSpeciesName} UL hidden (CP $evolvedNowCp >2500)")
                } else {
                    calculatePvpLeagueRank(stageSp, ivAttack, ivDefense, ivHp, "U")?.let { leagues.add(it) }
                }
            }

            if (leagues.isNotEmpty() || skipped.isNotEmpty()) {
                stageResults.add(
                    PvpEvolutionStageResult(
                        species = stageSp,
                        evolvedNowCp = evolvedNowCp,
                        maxLv50Cp = maxLv50Cp,
                        leagues = leagues,
                        skippedNotes = skipped
                    )
                )
            }
        }

        return PvpEvaluation(
            inferredLevel = inferredLevel,
            cpUsed = if (inferredLevel != null) observedCp else null,
            stages = stageResults
        )
    }

    fun computePurifiedIvs(ivAttack: Int, ivDefense: Int, ivHp: Int): Triple<Int, Int, Int> = Triple(
        min(15, ivAttack.coerceIn(0, 15) + 2),
        min(15, ivDefense.coerceIn(0, 15) + 2),
        min(15, ivHp.coerceIn(0, 15) + 2)
    )

    fun evaluatePurifiedPvpStages(
        species: PokemonSpeciesEntry,
        shadowIvAttack: Int,
        shadowIvDefense: Int,
        shadowIvHp: Int,
        catalog: List<PokemonSpeciesEntry>,
        observedShadowCp: Int?,
        gender: PokemonGender = PokemonGender.UNKNOWN
    ): PurifiedPvpEvaluation {
        val (pAtk, pDef, pHp) = computePurifiedIvs(shadowIvAttack, shadowIvDefense, shadowIvHp)
        val shadowLevel = inferPokemonLevelFromCp(species, shadowIvAttack, shadowIvDefense, shadowIvHp, observedShadowCp)
        val purifiedLevel = max(25.0, shadowLevel ?: 25.0)
        val cpmIdx = ((purifiedLevel - 1.0) * 2.0).roundToInt().coerceIn(0, cpMultipliers.lastIndex)
        val cpmPurified = cpMultipliers[cpmIdx]
        val purifiedCurrentCp = if (species.baseAttack > 0 && species.baseDefense > 0 && species.baseStamina > 0) {
            calculatePokemonCp(species.baseAttack, species.baseDefense, species.baseStamina, pAtk, pDef, pHp, cpmPurified)
        } else {
            null
        }
        val maxCpm = cpMultipliers.last()
        val reachable = getReachableEvolutionStages(species, catalog, gender)
        val stageResults = ArrayList<PvpEvolutionStageResult>()
        for (stageSp in reachable) {
            if (stageSp.baseAttack <= 0 || stageSp.baseDefense <= 0 || stageSp.baseStamina <= 0) continue
            val maxLv50Cp = calculatePokemonCp(stageSp.baseAttack, stageSp.baseDefense, stageSp.baseStamina, pAtk, pDef, pHp, maxCpm)
            val evolvedNowCp = calculatePokemonCp(stageSp.baseAttack, stageSp.baseDefense, stageSp.baseStamina, pAtk, pDef, pHp, cpmPurified)

            val leagues = ArrayList<PvpLeagueRank>(2)
            val skipped = ArrayList<String>(2)
            if (evolvedNowCp > GREAT_LEAGUE_CAP) {
                skipped.add("${stageSp.baseSpeciesName} Purified GL hidden (Lv${purifiedLevel} CP $evolvedNowCp >1500)")
            } else {
                calculatePvpLeagueRank(stageSp, pAtk, pDef, pHp, "G")?.let { leagues.add(it) }
            }
            if (maxLv50Cp > GREAT_LEAGUE_CAP) {
                if (evolvedNowCp > ULTRA_LEAGUE_CAP) {
                    skipped.add("${stageSp.baseSpeciesName} Purified UL hidden (Lv${purifiedLevel} CP $evolvedNowCp >2500)")
                } else {
                    calculatePvpLeagueRank(stageSp, pAtk, pDef, pHp, "U")?.let { leagues.add(it) }
                }
            }
            if (leagues.isNotEmpty() || skipped.isNotEmpty()) {
                stageResults.add(
                    PvpEvolutionStageResult(
                        species = stageSp,
                        evolvedNowCp = evolvedNowCp,
                        maxLv50Cp = maxLv50Cp,
                        leagues = leagues,
                        skippedNotes = skipped
                    )
                )
            }
        }
        return PurifiedPvpEvaluation(
            purifiedAtk = pAtk,
            purifiedDef = pDef,
            purifiedHp = pHp,
            purifiedLevel = purifiedLevel,
            purifiedCurrentCp = purifiedCurrentCp,
            evaluation = PvpEvaluation(
                inferredLevel = purifiedLevel,
                cpUsed = purifiedCurrentCp,
                stages = stageResults
            )
        )
    }

    fun resolveFinalEvolutionStage(
        species: PokemonSpeciesEntry,
        catalog: List<PokemonSpeciesEntry>,
        gender: PokemonGender = PokemonGender.UNKNOWN
    ): PokemonSpeciesEntry {
        val reachable = getReachableEvolutionStages(species, catalog, gender)
        return reachable.firstOrNull() ?: species
    }

    fun calculateMasterLeagueCandidate(
        species: PokemonSpeciesEntry,
        ivAttack: Int,
        ivDefense: Int,
        ivHp: Int,
        catalog: List<PokemonSpeciesEntry>,
        gender: PokemonGender = PokemonGender.UNKNOWN
    ): Pair<PokemonSpeciesEntry, PvpLeagueRank>? {
        val targetStage = resolveFinalEvolutionStage(species, catalog, gender)
        val rankEntry = calculatePvpLeagueRank(targetStage, ivAttack, ivDefense, ivHp, "M") ?: return null
        return targetStage to rankEntry
    }

    fun formatPvpNickname(
        speciesName: String,
        league: String,
        rank: Int,
        dualMoved: Boolean = false,
        legacyMove: Boolean = false,
        isShadow: Boolean = false,
        isPurified: Boolean = false,
        shadowPrefix: String = "Ⓢ",
        purifiedPrefix: String = "Ⓟ",
        xxlScore: Int? = null,
        xxlSymbol: String = "X",
        scoreDigits: Int = 4,
        maxLength: Int = 12,
        greatPrefix: String = "G",
        ultraPrefix: String = "U",
        dualMoveSymbol: String = "2",
        legacyMoveSymbol: String = "+",
        rankDigits: Int = 0
    ): String {
        val maxLen = maxLength.coerceIn(4, 20)
        val suffix = (if (dualMoved) dualMoveSymbol else "") + (if (legacyMove) legacyMoveSymbol else "")
        val withoutParens = speciesName.replace(Regex("\\s*\\([^)]*\\)\\s*"), " ").trim()
        val cleanName = withoutParens
            .split(Regex("[^A-Za-zÀ-ÖØ-öø-ÿ0-9]+"))
            .filter { it.isNotEmpty() }
            .joinToString("") { part ->
                part.first().uppercase() + part.drop(1).lowercase()
            }

        val scorePad = scoreDigits.coerceIn(0, 5)
        val xxlPrefix = if (xxlScore != null && xxlScore > 0) {
            "$xxlSymbol${xxlScore.coerceIn(0, 99999).toString().padStart(scorePad, '0')}"
        } else {
            ""
        }
        val leagueTag = when (league) {
            "G" -> greatPrefix.ifEmpty { "G" }
            "U" -> ultraPrefix.ifEmpty { "U" }
            else -> "M"
        }
        val statusPrefix = when {
            isPurified -> ShowcaseEngine.takeCodePoints(purifiedPrefix, 2)
            isShadow -> ShowcaseEngine.takeCodePoints(shadowPrefix, 2)
            else -> ""
        }
        val rankRaw = max(1, rank).toString()
        val rankPad = rankDigits.coerceIn(0, 4)
        val rankStr = if (rankPad > 0) rankRaw.padStart(rankPad, '0') else rankRaw
        val prefix = "$xxlPrefix$leagueTag$statusPrefix$rankStr"
        val avail = max(0, maxLen - ShowcaseEngine.codePointCountOf(prefix) - ShowcaseEngine.codePointCountOf(suffix))
        return ShowcaseEngine.takeCodePoints(
            prefix + ShowcaseEngine.takeCodePoints(cleanName, avail) + suffix,
            maxLen
        )
    }

    fun detectMovesFromOcrText(
        rawText: String,
        species: PokemonSpeciesEntry?,
        ocrLines: List<OcrLineBox> = emptyList(),
        frameHeight: Int = 0
    ): MoveDetectionResult {
        val normalized = rawText.replace("\r", "\n")
        val hasNewAttack = Regex("\\bNEW\\s+ATTACK\\b", RegexOption.IGNORE_CASE).containsMatchIn(normalized)
        val hasMoveTabs = Regex("\\b(?:GYMS\\s*(?:[&8+]\\s*)?RAIDS|TRAINER\\s*BATTLES)\\b", RegexOption.IGNORE_CASE)
            .containsMatchIn(normalized)

        val anchorRegex = Regex(
            "\\b(?:GYMS\\s*(?:[&8+]\\s*)?RAIDS|TRAINER\\s*BATTLES|POWER\\s+UP|NEW\\s+ATTACK)\\b",
            RegexOption.IGNORE_CASE
        )
        val resourceRegex = Regex("\\b(?:CANDY(?:\\s*XL)?|STARDUST)\\b", RegexOption.IGNORE_CASE)

        var hasMoveAnchor = hasMoveTabs || hasNewAttack
        val rawMoveSlice = if (ocrLines.isNotEmpty()) {
            val sortedLines = ocrLines.sortedWith(compareBy<OcrLineBox> { it.top }.thenBy { it.left })
            val anchorTop = sortedLines
                .filter { anchorRegex.containsMatchIn(it.text) }
                .minOfOrNull { it.top }
            if (anchorTop != null) {
                hasMoveAnchor = true
                sortedLines
                    .filter { it.bottom >= anchorTop - 16 }
                    .joinToString("\n") { it.text }
            } else {
                val resourceBottom = sortedLines
                    .filter { resourceRegex.containsMatchIn(it.text) }
                    .maxOfOrNull { it.bottom }
                if (resourceBottom != null) {
                    hasMoveAnchor = true
                    sortedLines
                        .filter { it.top >= resourceBottom - 8 }
                        .joinToString("\n") { it.text }
                } else {
                    sortedLines.joinToString("\n") { it.text }
                }
            }
        } else {
            val primaryZoneMatch = Regex(
                "\\b(?:GYMS\\s*(?:[&8+]\\s*)?RAIDS|POWER\\s+UP|NEW\\s+ATTACK)\\b",
                RegexOption.IGNORE_CASE
            ).find(normalized)
            if (primaryZoneMatch != null) {
                hasMoveAnchor = true
                normalized.substring(primaryZoneMatch.range.first)
            } else {
                val trainerMatch = Regex("\\bTRAINER\\s*BATTLES\\b", RegexOption.IGNORE_CASE).find(normalized)
                if (trainerMatch != null) {
                    hasMoveAnchor = true
                    val resourceMatch = resourceRegex.find(normalized)
                    if (resourceMatch != null && resourceMatch.range.first < trainerMatch.range.first) {
                        normalized.substring(resourceMatch.range.last + 1)
                    } else {
                        normalized.substring(trainerMatch.range.first)
                    }
                } else {
                    normalized
                }
            }
        }

        var moveSlice = dualTypeRegex.replace(normalizeMoveOcrGlitches(rawMoveSlice), " ")
        if (!hasMoveAnchor && Regex("\\b(?:WEIGHT|HEIGHT)\\b", RegexOption.IGNORE_CASE).containsMatchIn(moveSlice)) {
            moveSlice = Regex("\\bPSYCHIC\\b", RegexOption.IGNORE_CASE).replace(moveSlice, " ")
        }

        val detectedDisplayMoves = LinkedHashSet<String>()
        val detectedLowerMoves = LinkedHashSet<String>()
        val detectedChargedLower = LinkedHashSet<String>()
        fun recordDetectedMove(rawMove: String, isCharged: Boolean) {
            val clean = rawMove.replace(Regex("\\s+"), " ").trim()
            if (clean.isEmpty()) return
            val key = clean.lowercase(Locale.US)
            if (detectedLowerMoves.add(key)) {
                val formatted = clean.split(" ").joinToString(" ") { word ->
                    word.split("-").joinToString("-") { seg ->
                        if (seg.isEmpty()) seg else seg.first().uppercase() + seg.drop(1).lowercase(Locale.US)
                    }
                }
                detectedDisplayMoves.add(formatted)
            }
            if (isCharged) {
                detectedChargedLower.add(key)
            }
        }

        data class MoveSpanCandidate(
            val start: Int,
            val end: Int,
            val text: String,
            val isCharged: Boolean,
            val isElite: Boolean = false
        )
        val spanCandidates = ArrayList<MoveSpanCandidate>()
        for (m in fastMoveRegex.findAll(moveSlice)) {
            spanCandidates.add(MoveSpanCandidate(m.range.first, m.range.last + 1, m.value, false))
        }
        for (m in chargedMoveRegex.findAll(moveSlice)) {
            spanCandidates.add(MoveSpanCandidate(m.range.first, m.range.last + 1, m.value, true))
        }

        val baseKey = species?.baseSpeciesName?.lowercase(Locale.US).orEmpty()
        val elitePool = LinkedHashSet<String>()
        species?.eliteMoves?.forEach { elitePool.add(it) }
        speciesLegacyMoves[baseKey]?.forEach { elitePool.add(it) }

        val eliteLowerSet = elitePool.map {
            it.replace(Regex("\\s+"), " ").trim().lowercase(Locale.US)
        }.toSet()

        for (move in elitePool) {
            val escapedTokens = move.trim().split(Regex("\\s+")).joinToString("\\s+") { Regex.escape(it) }
            val pattern = Regex("\\b$escapedTokens\\b", RegexOption.IGNORE_CASE)
            for (m in pattern.findAll(moveSlice)) {
                spanCandidates.add(
                    MoveSpanCandidate(
                        start = m.range.first,
                        end = m.range.last + 1,
                        text = move,
                        isCharged = !isFastMoveName(move),
                        isElite = true
                    )
                )
            }
        }

        // Longest-first overlap resolution so "Weather Ball" or "Shadow Ball" wins over shorter substrings
        spanCandidates.sortWith(
            compareByDescending<MoveSpanCandidate> { it.end - it.start }
                .thenBy { if (it.isElite) 0 else 1 }
                .thenBy { it.start }
        )

        val acceptedCandidates = ArrayList<MoveSpanCandidate>()
        for (cand in spanCandidates) {
            if (acceptedCandidates.any { acc -> cand.start < acc.end && cand.end > acc.start }) continue
            acceptedCandidates.add(cand)
        }

        // Sort accepted spans by screen order (top-to-bottom / left-to-right), then partition Fast first / Charged after
        acceptedCandidates.sortBy { it.start }

        val detectedLegacy = ArrayList<String>()
        val seenLegacy = HashSet<String>()
        val orderedFast = ArrayList<String>(1)
        val orderedCharged = ArrayList<String>(2)

        for (cand in acceptedCandidates) {
            val clean = cand.text.replace(Regex("\\s+"), " ").trim()
            if (clean.isEmpty()) continue
            val key = clean.lowercase(Locale.US)
            val beforeSize = detectedDisplayMoves.size
            recordDetectedMove(clean, cand.isCharged)
            if (detectedDisplayMoves.size > beforeSize) {
                val formatted = detectedDisplayMoves.last()
                if (cand.isCharged) {
                    orderedCharged.add(formatted)
                } else {
                    orderedFast.add(formatted)
                }
            }
            if ((cand.isElite || eliteLowerSet.contains(key)) && seenLegacy.add(key)) {
                detectedLegacy.add(clean)
            }
        }

        val orderedMoves = orderedFast + orderedCharged
        val movesVisible = hasMoveTabs || hasNewAttack || detectedLowerMoves.size >= 2 || detectedChargedLower.size >= 2
        val hasSecondMove = when {
            hasNewAttack -> false
            movesVisible && (detectedLowerMoves.size >= 3 || detectedChargedLower.size >= 2) -> true
            else -> null
        }

        return MoveDetectionResult(
            movesSectionVisible = movesVisible,
            hasSecondMove = hasSecondMove,
            hasLegacyMove = detectedLegacy.isNotEmpty(),
            detectedLegacyMoves = detectedLegacy,
            detectedMoveNames = orderedMoves,
            moveOrderReliable = movesVisible && orderedCharged.size >= 2
        )
    }
}
