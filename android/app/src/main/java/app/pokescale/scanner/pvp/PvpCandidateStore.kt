package app.pokescale.scanner.pvp

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.widget.Toast
import app.pokescale.scanner.engine.ActivePokemonScan
import app.pokescale.scanner.engine.NamingPreferences
import app.pokescale.scanner.engine.PokemonSpeciesEntry
import app.pokescale.scanner.engine.PvpLeagueRank
import app.pokescale.scanner.engine.PvpRankingEngine
import app.pokescale.scanner.engine.ShowcaseEngine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

data class PvpCandidateRecord(
    val id: String,
    val loggedAtMs: Long,
    val updatedAtMs: Long,
    val deletedAtMs: Long? = null,
    val scannedSpecies: String,
    val targetSpecies: String,
    val league: String, // "G" | "U" | "M"
    val cpCap: Int, // 1500 | 2500 | 10000
    val currentCp: Int? = null,
    val currentLevel: Double? = null,
    val targetLevel: Double,
    val targetCp: Int,
    val atkIv: Int,
    val defIv: Int,
    val staIv: Int,
    val ivPercent: Double,
    val rank: Int,
    val statProductPct: Double,
    val isShadow: Boolean = false,
    val isPurified: Boolean = false,
    val isLucky: Boolean = false,
    val dualMoved: Boolean = false,
    val legacyMove: Boolean = false,
    val detectedMoves: List<String> = emptyList(),
    val moveOrderReliable: Boolean = false,
    val evolveCandyCost: Int? = null,
    val pvpNickname: String,
    val sentToSilphScopeAtMs: Long? = null,
    val sourceDevice: String = "android-overlay"
)

data class SilphScopeSendResult(
    val launchedApp: Boolean,
    val copiedToClipboard: Boolean,
    val sentCount: Int,
    val message: String
)

data class ImportedCsvResult(
    val imported: List<PvpCandidateRecord>,
    val skippedLittleCup: Int,
    val skippedFiltered: Int,
    val totalRows: Int
)

/**
 * Local-first PvP Candidate Store using the canonical `pokescale_pvp_v1` JSON contract,
 * upsert deduplication, 30-day soft tombstones, SilphScope deep-link/clipboard exporter,
 * and PokéGenie/Calcy IV CSV importer.
 */
object PvpCandidateStore {

    const val SCHEMA_VERSION = "pokescale_pvp_v1"
    const val MASTER_LEAGUE_IV_TOTAL_MIN = 42 // >= 42/45 (93.3% - 100%, >93%)
    const val TOMBSTONE_TTL_MS = 30L * 24L * 60L * 60L * 1000L
    const val SILPHSCOPE_PACKAGE = "com.silphscopepvp.app"
    const val EXTRA_POKESCALE_PVP_JSON = "pokescale_pvp_json"
    const val MAX_DEEPLINK_CANDIDATES = 15
    const val MAX_INTENT_EXTRA_BYTES = 200_000
    const val MAX_WEB_HASH_URL_CHARS = 24_000

    private const val PREFS_NAME = "pokescale_prefs"
    private const val PREFS_KEY = "pokescale_pvp_candidates_v1"
    private const val FILE_NAME = "pokescale_pvp_candidates_v1.json"

    private val lock = Any()

    fun isMasterLeagueEligibleIv(ivAttack: Int, ivDefense: Int, ivHp: Int): Boolean {
        val sum = ivAttack.coerceIn(0, 15) + ivDefense.coerceIn(0, 15) + ivHp.coerceIn(0, 15)
        return sum >= MASTER_LEAGUE_IV_TOTAL_MIN
    }

    fun buildCandidateId(
        scannedSpecies: String,
        currentCp: Int?,
        atkIv: Int,
        defIv: Int,
        staIv: Int,
        targetSpecies: String,
        league: String
    ): String {
        val safeCp = currentCp?.takeIf { it >= 10 } ?: 0
        return "${scannedSpecies.trim().lowercase(Locale.US)}|$safeCp|$atkIv/$defIv/$staIv|${targetSpecies.trim().lowercase(Locale.US)}|${league.trim().uppercase(Locale.US)}"
    }

    fun resolveEffectiveEvolveCandyCost(
        species: PokemonSpeciesEntry?,
        isPurified: Boolean
    ): Int? {
        species ?: return null
        if (species.freeTradeEvolve) return 0
        if (isPurified) {
            if (species.evolveCandyCostPurified != null) return species.evolveCandyCostPurified
            if (species.evolveCandyCost != null) return floor((species.evolveCandyCost * 9.0) / 10.0).toInt()
        }
        return species.evolveCandyCost
    }

    private fun matchSpecies(speciesName: String, catalog: List<PokemonSpeciesEntry>): PokemonSpeciesEntry? {
        val cleaned = speciesName.trim()
        if (cleaned.isEmpty()) return null
        return catalog.firstOrNull { it.name.equals(cleaned, ignoreCase = true) }
            ?: catalog.firstOrNull { it.baseSpeciesName.equals(cleaned.substringBefore(" (").trim(), ignoreCase = true) }
    }

    fun buildFromPvpLeagueTap(
        scan: ActivePokemonScan,
        targetStageSpecies: PokemonSpeciesEntry,
        leagueEntry: PvpLeagueRank,
        pvpNickname: String,
        dualMoved: Boolean,
        legacyMove: Boolean,
        isShadow: Boolean,
        isPurified: Boolean,
        isLucky: Boolean,
        catalog: List<PokemonSpeciesEntry>,
        namingPrefs: NamingPreferences,
        sourceDevice: String = "android-overlay",
        nowMs: Long = System.currentTimeMillis()
    ): PvpCandidateRecord? {
        // Never log Little Cup or unsupported leagues
        if (leagueEntry.league != "G" && leagueEntry.league != "U") return null
        val atk = scan.ivAttack.coerceIn(0, 15)
        val def = scan.ivDefense.coerceIn(0, 15)
        val hp = scan.ivHp.coerceIn(0, 15)
        val ivPct = (((atk + def + hp) / 45.0) * 1000.0).roundToInt() / 10.0

        val baseSp = matchSpecies(scan.speciesName, catalog)
        val scannedName = (baseSp?.name ?: scan.speciesName).trim()
        if (scannedName.isEmpty()) return null

        val cleanPurified = isPurified
        val cleanShadow = !cleanPurified && isShadow
        val cp = scan.cp?.takeIf { it >= 10 }
        val inferredLevel = baseSp?.let { PvpRankingEngine.inferPokemonLevelFromCp(it, atk, def, hp, cp) }
        val candyCost = if (targetStageSpecies.name.equals(scannedName, ignoreCase = true)) {
            null
        } else {
            resolveEffectiveEvolveCandyCost(baseSp, cleanPurified)
        }

        return PvpCandidateRecord(
            id = buildCandidateId(
                scannedSpecies = scannedName,
                currentCp = cp,
                atkIv = atk,
                defIv = def,
                staIv = hp,
                targetSpecies = targetStageSpecies.name,
                league = leagueEntry.league
            ),
            loggedAtMs = nowMs,
            updatedAtMs = nowMs,
            deletedAtMs = null,
            scannedSpecies = scannedName,
            targetSpecies = targetStageSpecies.name,
            league = leagueEntry.league,
            cpCap = leagueEntry.cpCap,
            currentCp = cp,
            currentLevel = inferredLevel,
            targetLevel = leagueEntry.targetLevel,
            targetCp = leagueEntry.targetCp,
            atkIv = atk,
            defIv = def,
            staIv = hp,
            ivPercent = ivPct,
            rank = leagueEntry.rank,
            statProductPct = leagueEntry.statProductPct,
            isShadow = cleanShadow,
            isPurified = cleanPurified,
            isLucky = isLucky,
            dualMoved = dualMoved,
            legacyMove = legacyMove,
            detectedMoves = PvpRankingEngine.normalizeMoveOrder(scan.detectedMoves),
            moveOrderReliable = scan.moveOrderReliable,
            evolveCandyCost = candyCost,
            pvpNickname = ShowcaseEngine.takeCodePoints(pvpNickname, namingPrefs.maxLength),
            sentToSilphScopeAtMs = null,
            sourceDevice = sourceDevice
        )
    }

    fun buildFromIvsOnlyTap(
        scan: ActivePokemonScan,
        ivsOnlyNickname: String,
        dualMoved: Boolean,
        legacyMove: Boolean,
        isShadow: Boolean,
        isPurified: Boolean,
        isLucky: Boolean,
        catalog: List<PokemonSpeciesEntry>,
        namingPrefs: NamingPreferences,
        sourceDevice: String = "android-overlay",
        nowMs: Long = System.currentTimeMillis()
    ): PvpCandidateRecord? {
        val atk = scan.ivAttack.coerceIn(0, 15)
        val def = scan.ivDefense.coerceIn(0, 15)
        val hp = scan.ivHp.coerceIn(0, 15)
        if (!isMasterLeagueEligibleIv(atk, def, hp)) {
            return null
        }

        val baseSp = matchSpecies(scan.speciesName, catalog)
        val scannedName = (baseSp?.name ?: scan.speciesName).trim()
        if (scannedName.isEmpty()) return null

        val ivPct = (((atk + def + hp) / 45.0) * 1000.0).roundToInt() / 10.0
        val mlPair = baseSp?.let {
            PvpRankingEngine.calculateMasterLeagueCandidate(it, atk, def, hp, catalog, scan.gender)
        }
        val targetSpeciesName = mlPair?.first?.name ?: scannedName
        val targetLevel = mlPair?.second?.targetLevel ?: 50.0
        val targetCp = mlPair?.second?.targetCp ?: scan.cp ?: 0
        val rank = mlPair?.second?.rank ?: 1
        val statProdPct = mlPair?.second?.statProductPct ?: ivPct

        val cleanPurified = isPurified
        val cleanShadow = !cleanPurified && isShadow
        val cp = scan.cp?.takeIf { it >= 10 }
        val inferredLevel = baseSp?.let { PvpRankingEngine.inferPokemonLevelFromCp(it, atk, def, hp, cp) }
        val candyCost = if (targetSpeciesName.equals(scannedName, ignoreCase = true)) {
            null
        } else {
            resolveEffectiveEvolveCandyCost(baseSp, cleanPurified)
        }

        return PvpCandidateRecord(
            id = buildCandidateId(
                scannedSpecies = scannedName,
                currentCp = cp,
                atkIv = atk,
                defIv = def,
                staIv = hp,
                targetSpecies = targetSpeciesName,
                league = "M"
            ),
            loggedAtMs = nowMs,
            updatedAtMs = nowMs,
            deletedAtMs = null,
            scannedSpecies = scannedName,
            targetSpecies = targetSpeciesName,
            league = "M",
            cpCap = PvpRankingEngine.MASTER_LEAGUE_CAP,
            currentCp = cp,
            currentLevel = inferredLevel,
            targetLevel = targetLevel,
            targetCp = targetCp,
            atkIv = atk,
            defIv = def,
            staIv = hp,
            ivPercent = ivPct,
            rank = rank,
            statProductPct = statProdPct,
            isShadow = cleanShadow,
            isPurified = cleanPurified,
            isLucky = isLucky,
            dualMoved = dualMoved,
            legacyMove = legacyMove,
            detectedMoves = PvpRankingEngine.normalizeMoveOrder(scan.detectedMoves),
            moveOrderReliable = scan.moveOrderReliable,
            evolveCandyCost = candyCost,
            pvpNickname = ShowcaseEngine.takeCodePoints(ivsOnlyNickname, namingPrefs.maxLength),
            sentToSilphScopeAtMs = null,
            sourceDevice = sourceDevice
        )
    }

    fun loadAllRecords(context: Context): List<PvpCandidateRecord> {
        synchronized(lock) {
            val file = File(context.filesDir, FILE_NAME)
            val raw = when {
                file.exists() -> try {
                    file.readText(Charsets.UTF_8)
                } catch (_: Exception) {
                    null
                }
                else -> null
            } ?: context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(PREFS_KEY, null)

            if (raw.isNullOrBlank()) return emptyList()
            return parseCandidatesJson(raw)
        }
    }

    fun saveAllRecords(context: Context, records: List<PvpCandidateRecord>, nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            val pruned = pruneExpiredTombstones(records, nowMs)
            val json = serializeRecordArray(pruned).toString()
            try {
                val targetFile = File(context.filesDir, FILE_NAME)
                val tmpFile = File(context.filesDir, "$FILE_NAME.tmp")
                tmpFile.writeText(json, Charsets.UTF_8)
                if (!tmpFile.renameTo(targetFile)) {
                    targetFile.writeText(json, Charsets.UTF_8)
                    tmpFile.delete()
                }
            } catch (_: Exception) {
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(PREFS_KEY, json)
                .apply()
        }
    }

    fun getActiveCandidates(context: Context): List<PvpCandidateRecord> =
        loadAllRecords(context)
            .filter { it.deletedAtMs == null }
            .sortedByDescending { it.updatedAtMs }

    fun upsert(context: Context, incoming: PvpCandidateRecord): List<PvpCandidateRecord> {
        synchronized(lock) {
            val cur = loadAllRecords(context).toMutableList()
            val idx = cur.indexOfFirst { it.id == incoming.id }
            if (idx == -1) {
                cur.add(0, incoming)
            } else {
                val existing = cur[idx]
                cur[idx] = incoming.copy(
                    loggedAtMs = minOf(existing.loggedAtMs, incoming.loggedAtMs),
                    updatedAtMs = maxOf(existing.updatedAtMs, incoming.updatedAtMs),
                    deletedAtMs = null,
                    detectedMoves = incoming.detectedMoves.ifEmpty { existing.detectedMoves },
                    moveOrderReliable = if (incoming.detectedMoves.isNotEmpty()) incoming.moveOrderReliable else existing.moveOrderReliable,
                    sentToSilphScopeAtMs = incoming.sentToSilphScopeAtMs ?: existing.sentToSilphScopeAtMs
                )
            }
            saveAllRecords(context, cur, incoming.updatedAtMs)
            return cur.filter { it.deletedAtMs == null }.sortedByDescending { it.updatedAtMs }
        }
    }

    fun upsertAll(context: Context, items: List<PvpCandidateRecord>): List<PvpCandidateRecord> {
        if (items.isEmpty()) return getActiveCandidates(context)
        synchronized(lock) {
            var cur = loadAllRecords(context)
            for (item in items) {
                val mutable = cur.toMutableList()
                val idx = mutable.indexOfFirst { it.id == item.id }
                if (idx == -1) {
                    mutable.add(0, item)
                } else {
                    val existing = mutable[idx]
                    mutable[idx] = item.copy(
                        loggedAtMs = minOf(existing.loggedAtMs, item.loggedAtMs),
                        updatedAtMs = maxOf(existing.updatedAtMs, item.updatedAtMs),
                        deletedAtMs = null,
                        detectedMoves = item.detectedMoves.ifEmpty { existing.detectedMoves },
                        moveOrderReliable = if (item.detectedMoves.isNotEmpty()) item.moveOrderReliable else existing.moveOrderReliable,
                        sentToSilphScopeAtMs = item.sentToSilphScopeAtMs ?: existing.sentToSilphScopeAtMs
                    )
                }
                cur = mutable
            }
            saveAllRecords(context, cur)
            return cur.filter { it.deletedAtMs == null }.sortedByDescending { it.updatedAtMs }
        }
    }

    fun softDelete(context: Context, ids: Set<String>, nowMs: Long = System.currentTimeMillis()): List<PvpCandidateRecord> {
        if (ids.isEmpty()) return getActiveCandidates(context)
        synchronized(lock) {
            val next = loadAllRecords(context).map { rec ->
                if (rec.id in ids) {
                    rec.copy(
                        deletedAtMs = nowMs,
                        updatedAtMs = maxOf(rec.updatedAtMs, nowMs)
                    )
                } else {
                    rec
                }
            }
            saveAllRecords(context, next, nowMs)
            return next.filter { it.deletedAtMs == null }.sortedByDescending { it.updatedAtMs }
        }
    }

    fun markSentToSilphScope(
        context: Context,
        ids: Set<String>,
        nowMs: Long = System.currentTimeMillis()
    ): List<PvpCandidateRecord> {
        if (ids.isEmpty()) return getActiveCandidates(context)
        synchronized(lock) {
            val next = loadAllRecords(context).map { rec ->
                if (rec.id in ids) {
                    rec.copy(
                        sentToSilphScopeAtMs = nowMs,
                        updatedAtMs = maxOf(rec.updatedAtMs, nowMs)
                    )
                } else {
                    rec
                }
            }
            saveAllRecords(context, next, nowMs)
            return next.filter { it.deletedAtMs == null }.sortedByDescending { it.updatedAtMs }
        }
    }

    fun pruneSent(context: Context, nowMs: Long = System.currentTimeMillis()): Pair<List<PvpCandidateRecord>, Int> {
        synchronized(lock) {
            var count = 0
            val next = loadAllRecords(context).map { rec ->
                if (rec.deletedAtMs == null && rec.sentToSilphScopeAtMs != null) {
                    count++
                    rec.copy(
                        deletedAtMs = nowMs,
                        updatedAtMs = maxOf(rec.updatedAtMs, nowMs)
                    )
                } else {
                    rec
                }
            }
            saveAllRecords(context, next, nowMs)
            return next.filter { it.deletedAtMs == null }.sortedByDescending { it.updatedAtMs } to count
        }
    }

    fun pruneExpiredTombstones(
        records: List<PvpCandidateRecord>,
        nowMs: Long = System.currentTimeMillis()
    ): List<PvpCandidateRecord> {
        val cutoff = nowMs - TOMBSTONE_TTL_MS
        return records.filter { it.deletedAtMs == null || it.deletedAtMs >= cutoff }
    }

    private fun effectiveTimestamp(rec: PvpCandidateRecord): Long =
        maxOf(rec.updatedAtMs, rec.deletedAtMs ?: 0L)

    fun mergeCandidateLists(
        localList: List<PvpCandidateRecord>,
        remoteList: List<PvpCandidateRecord>,
        nowMs: Long = System.currentTimeMillis()
    ): List<PvpCandidateRecord> {
        val map = LinkedHashMap<String, PvpCandidateRecord>()
        for (raw in localList + remoteList) {
            if (raw.id.isBlank()) continue
            val item = raw.copy(isShadow = !raw.isPurified && raw.isShadow)
            val prev = map[item.id]
            if (prev == null) {
                map[item.id] = item
                continue
            }
            val prevTs = effectiveTimestamp(prev)
            val nextTs = effectiveTimestamp(item)
            if (nextTs > prevTs) {
                map[item.id] = item.copy(
                    loggedAtMs = minOf(prev.loggedAtMs, item.loggedAtMs),
                    sentToSilphScopeAtMs = item.sentToSilphScopeAtMs ?: prev.sentToSilphScopeAtMs
                )
            } else if (nextTs == prevTs && item.deletedAtMs == null && prev.deletedAtMs != null) {
                map[item.id] = item
            }
        }
        return pruneExpiredTombstones(map.values.toList(), nowMs)
            .sortedByDescending { it.updatedAtMs }
    }

    fun mergeWithRemote(
        context: Context,
        remoteList: List<PvpCandidateRecord>,
        nowMs: Long = System.currentTimeMillis()
    ): List<PvpCandidateRecord> {
        synchronized(lock) {
            val merged = mergeCandidateLists(loadAllRecords(context), remoteList, nowMs)
            saveAllRecords(context, merged, nowMs)
            return merged
        }
    }

    fun buildExportPayloadJson(
        records: List<PvpCandidateRecord>,
        includeDeletedTombstones: Boolean = false,
        pretty: Boolean = false,
        namingConfigJson: JSONObject? = null,
        namingConfigUpdatedAtMs: Long? = null
    ): String {
        val filtered = if (includeDeletedTombstones) {
            records.sortedByDescending { it.updatedAtMs }
        } else {
            records.filter { it.deletedAtMs == null }.sortedByDescending { it.updatedAtMs }
        }
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val root = JSONObject().apply {
            put("schema", SCHEMA_VERSION)
            put("exportedAt", isoFmt.format(Date()))
            put("candidates", serializeRecordArray(filtered))
            if (namingConfigJson != null) {
                put("namingConfig", namingConfigJson)
                put("namingConfigUpdatedAtMs", (namingConfigUpdatedAtMs ?: 0L).coerceAtLeast(0L))
            }
        }
        return if (pretty) root.toString(2) else root.toString()
    }

    private fun buildCompactDeepLinkJson(records: List<PvpCandidateRecord>): String {
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val arr = JSONArray()
        for (c in records) {
            val obj = JSONObject().apply {
                put("id", c.id)
                put("loggedAtMs", c.loggedAtMs)
                put("updatedAtMs", c.updatedAtMs)
                put("scannedSpecies", c.scannedSpecies)
                put("targetSpecies", c.targetSpecies)
                put("league", c.league)
                put("cpCap", c.cpCap)
                if (c.currentCp != null) put("currentCp", c.currentCp)
                if (c.currentLevel != null) put("currentLevel", c.currentLevel)
                put("targetLevel", c.targetLevel)
                put("targetCp", c.targetCp)
                put("atkIv", c.atkIv)
                put("defIv", c.defIv)
                put("staIv", c.staIv)
                put("ivPercent", c.ivPercent)
                put("rank", c.rank)
                put("statProductPct", c.statProductPct)
                if (c.isShadow) put("isShadow", true)
                if (c.isPurified) put("isPurified", true)
                if (c.isLucky) put("isLucky", true)
                if (c.dualMoved) put("dualMoved", true)
                if (c.legacyMove) put("legacyMove", true)
                if (c.detectedMoves.isNotEmpty()) put("detectedMoves", JSONArray(c.detectedMoves))
                if (c.moveOrderReliable) put("moveOrderReliable", true)
                if (c.evolveCandyCost != null) put("evolveCandyCost", c.evolveCandyCost)
                put("pvpNickname", c.pvpNickname)
                put("sourceDevice", c.sourceDevice)
            }
            arr.put(obj)
        }
        val root = JSONObject().apply {
            put("schema", SCHEMA_VERSION)
            put("exportedAt", isoFmt.format(Date()))
            put("candidates", arr)
        }
        return root.toString()
    }

    fun sendSelectedToSilphScope(
        context: Context,
        selected: List<PvpCandidateRecord>
    ): SilphScopeSendResult {
        val active = selected.filter { it.deletedAtMs == null }
        if (active.isEmpty()) {
            return SilphScopeSendResult(
                launchedApp = false,
                copiedToClipboard = false,
                sentCount = 0,
                message = "Select at least one candidate first."
            )
        }

        val fullJson = buildExportPayloadJson(active, includeDeletedTombstones = false, pretty = false)
        val compactJson = buildCompactDeepLinkJson(active)
        val encoded = Base64.encodeToString(
            compactJson.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )

        if (compactJson.toByteArray(Charsets.UTF_8).size <= MAX_INTENT_EXTRA_BYTES) {
            val deepLinkUri = if (active.size <= MAX_DEEPLINK_CANDIDATES) {
                Uri.parse("silphscope://ivlab?p=$encoded")
            } else {
                Uri.parse("silphscope://ivlab")
            }
            val launchIntent = Intent(Intent.ACTION_VIEW, deepLinkUri).apply {
                setPackage(SILPHSCOPE_PACKAGE)
                putExtra(EXTRA_POKESCALE_PVP_JSON, compactJson)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(launchIntent)
                markSentToSilphScope(context, active.map { it.id }.toSet())
                return SilphScopeSendResult(
                    launchedApp = true,
                    copiedToClipboard = false,
                    sentCount = active.size,
                    message = "Sent ${active.size} candidates to SilphScope PvP."
                )
            } catch (_: ActivityNotFoundException) {
                // Fallback to SilphScope Web IV Lab hash URL or clipboard JSON if SilphScope app is not installed
            } catch (_: Exception) {
                // Fallback to clipboard JSON on any Intent launch restriction
            }
        }

        copyToClipboard(context, "PokeScale PvP JSON", fullJson)
        val webHashUrl = "https://silphscopepvp.com/?view=ivlab#import=$encoded"
        if (webHashUrl.length <= MAX_WEB_HASH_URL_CHARS) {
            try {
                val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(webHashUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(webIntent)
                markSentToSilphScope(context, active.map { it.id }.toSet())
                return SilphScopeSendResult(
                    launchedApp = false,
                    copiedToClipboard = true,
                    sentCount = active.size,
                    message = "Opened SilphScope Web IV Lab with ${active.size} candidates (JSON copied as backup)."
                )
            } catch (_: Exception) {
                // Fall back to clipboard-only notification below
            }
        }
        markSentToSilphScope(context, active.map { it.id }.toSet())
        val toastMsg = "Copied ${active.size} candidates — open SilphScope IV Lab → Paste PokeScale JSON"
        Toast.makeText(context, toastMsg, Toast.LENGTH_LONG).show()
        return SilphScopeSendResult(
            launchedApp = false,
            copiedToClipboard = true,
            sentCount = active.size,
            message = toastMsg
        )
    }

    fun copyToClipboard(context: Context, label: String, text: String) {
        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cb?.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun csvSafeCell(value: Any?): String {
        val raw = value?.toString().orEmpty()
        val trimmedStart = raw.trimStart()
        val sanitized = if (trimmedStart.startsWith("=") || trimmedStart.startsWith("+") ||
            trimmedStart.startsWith("-") || trimmedStart.startsWith("@") ||
            trimmedStart.startsWith("\t") || trimmedStart.startsWith("\r")
        ) {
            "'$raw"
        } else {
            raw
        }
        return if (sanitized.contains(",") || sanitized.contains("\"") || sanitized.contains("\n")) {
            "\"${sanitized.replace("\"", "\"\"")}\""
        } else {
            sanitized
        }
    }

    fun buildPokegenieCsv(records: List<PvpCandidateRecord>): String {
        val active = records.filter { it.deletedAtMs == null }
        val headers = listOf(
            "Name",
            "CP",
            "Atk IV",
            "Def IV",
            "Sta IV",
            "IV%",
            "Level",
            "PvP League",
            "Target Pokemon",
            "Target CP",
            "Target Level",
            "Rank",
            "Stat Product%",
            "Shadow",
            "Purified",
            "Lucky",
            "Dual Moved",
            "Legacy Move",
            "Moves",
            "Nickname",
            "Scanned At"
        )
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val sb = StringBuilder()
        sb.append(headers.joinToString(",")).append("\n")
        for (c in active) {
            val leagueLabel = when (c.league) {
                "G" -> "Great"
                "U" -> "Ultra"
                else -> "Master"
            }
            val row = listOf(
                c.scannedSpecies,
                c.currentCp ?: "",
                c.atkIv,
                c.defIv,
                c.staIv,
                String.format(Locale.US, "%.1f%%", c.ivPercent),
                c.currentLevel?.let { String.format(Locale.US, "%.1f", it) } ?: "",
                leagueLabel,
                c.targetSpecies,
                c.targetCp,
                String.format(Locale.US, "%.1f", c.targetLevel),
                c.rank,
                String.format(Locale.US, "%.2f%%", c.statProductPct),
                if (c.isShadow) "Yes" else "No",
                if (c.isPurified) "Yes" else "No",
                if (c.isLucky) "Yes" else "No",
                if (c.dualMoved) "Yes" else "No",
                if (c.legacyMove) "Yes" else "No",
                c.detectedMoves.joinToString("; "),
                c.pvpNickname,
                isoFmt.format(Date(c.loggedAtMs))
            )
            sb.append(row.joinToString(",") { csvSafeCell(it) }).append("\n")
        }
        return sb.toString()
    }

    private fun parseCsvRow(line: String, delimiter: Char): List<String> {
        val cells = ArrayList<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < line.length && line[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    cur.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    delimiter -> {
                        cells.add(cur.toString().trim())
                        cur.setLength(0)
                    }
                    else -> cur.append(ch)
                }
            }
            i++
        }
        cells.add(cur.toString().trim())
        return cells
    }

    private fun normalizeHeader(s: String): String =
        s.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")

    private fun parseBooleanCell(raw: String): Boolean {
        val v = raw.trim().lowercase(Locale.US)
        return v == "1" || v == "true" || v == "yes" || v == "y" || v == "shadow" || v == "purified" || v == "lucky"
    }

    fun parseImportedPvpCsv(
        csvText: String,
        catalog: List<PokemonSpeciesEntry>,
        namingPrefs: NamingPreferences,
        filterMode: String = "pvp-marked", // "pvp-marked" | "top-50" | "all-valid"
        nowMs: Long = System.currentTimeMillis()
    ): ImportedCsvResult {
        val rawLines = csvText.replace("\r\n", "\n").replace("\r", "\n")
            .split("\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(5001)
        if (rawLines.size < 2) {
            return ImportedCsvResult(emptyList(), 0, 0, 0)
        }

        val headerLine = rawLines.first().removePrefix("\uFEFF")
        val delimiter = when {
            headerLine.contains("\t") -> '\t'
            headerLine.contains(";") -> ';'
            else -> ','
        }
        val headers = parseCsvRow(headerLine, delimiter).map { normalizeHeader(it) }
        fun findCol(vararg candidates: String): Int {
            for (c in candidates) {
                val idx = headers.indexOf(normalizeHeader(c))
                if (idx >= 0) return idx
            }
            for (c in candidates) {
                val needle = normalizeHeader(c)
                val idx = headers.indexOfFirst { it.contains(needle) }
                if (idx >= 0) return idx
            }
            return -1
        }

        val colName = findCol("name", "pokemon", "species")
        val colForm = findCol("form")
        val colCp = findCol("cp")
        val colAtk = findCol("atkiv", "atk", "attiv", "att")
        val colDef = findCol("defiv", "def")
        val colSta = findCol("staiv", "sta", "hpiv", "hp")
        val colShadowPur = findCol("shadowpurified", "shadow", "purified")
        val colLucky = findCol("lucky")
        val colPvp = findCol("pvp", "pvprank", "rank", "bestleague", "league")
        val colLeague = findCol("pvpleague", "league")
        val colRank = findCol("rank", "pvprank")
        val colFast = findCol("fastmove", "quickmove", "fast")
        val colCharge1 = findCol("chargedmove1", "chargemove", "chargemove1")
        val colCharge2 = findCol("chargedmove2", "chargemove2")

        val isCalcySource = headers.any { it.contains("attiv") } || headerLine.contains(";")
        val sourceDevice = if (isCalcySource) "import-calcyiv" else "import-pokegenie"

        if (colName < 0 || colAtk < 0 || colDef < 0 || colSta < 0) {
            return ImportedCsvResult(emptyList(), 0, 0, 0)
        }

        val imported = ArrayList<PvpCandidateRecord>()
        var skippedLittleCup = 0
        var skippedFiltered = 0
        var totalRows = 0

        for (lineIdx in 1 until rawLines.size) {
            val row = parseCsvRow(rawLines[lineIdx], delimiter)
            if (row.size <= colName) continue
            totalRows++

            val rawName = row.getOrNull(colName).orEmpty().trim()
            if (rawName.isEmpty()) continue
            val rawForm = row.getOrNull(colForm).orEmpty().trim()
            val formQuery = if (rawForm.isNotEmpty() && !rawForm.equals("Normal", true) && !rawForm.equals("Standard", true)) {
                "$rawName ($rawForm)"
            } else {
                rawName
            }
            val sp = matchSpecies(formQuery, catalog) ?: matchSpecies(rawName, catalog) ?: continue

            val atk = row.getOrNull(colAtk)?.toIntOrNull()?.coerceIn(0, 15) ?: continue
            val def = row.getOrNull(colDef)?.toIntOrNull()?.coerceIn(0, 15) ?: continue
            val sta = row.getOrNull(colSta)?.toIntOrNull()?.coerceIn(0, 15) ?: continue
            val cpVal = row.getOrNull(colCp)?.replace(",", "")?.toIntOrNull()?.takeIf { it >= 10 }

            val shPurCell = row.getOrNull(colShadowPur).orEmpty().lowercase(Locale.US)
            val isPurified = shPurCell.contains("purif") || shPurCell == "p"
            val isShadow = !isPurified && (shPurCell.contains("shad") || shPurCell == "s" || parseBooleanCell(shPurCell))
            val isLucky = colLucky >= 0 && parseBooleanCell(row.getOrNull(colLucky).orEmpty())

            val moves = ArrayList<String>(3)
            row.getOrNull(colFast)?.takeIf { it.isNotBlank() && it != "-" }?.let { moves.add(it.trim()) }
            row.getOrNull(colCharge1)?.takeIf { it.isNotBlank() && it != "-" }?.let { moves.add(it.trim()) }
            row.getOrNull(colCharge2)?.takeIf { it.isNotBlank() && it != "-" }?.let { moves.add(it.trim()) }
            val dualMoved = moves.size >= 3

            val pvpText = row.getOrNull(colPvp).orEmpty().trim()
            val leagueText = row.getOrNull(colLeague).orEmpty().trim()
            val explicitRank = row.getOrNull(colRank)?.replace("#", "")?.toIntOrNull()
            val combinedHint = "$leagueText $pvpText".trim()

            // Strictly skip Little Cup (500 CP) rows
            val mentionsLittle = Regex("\\b(?:LITTLE|LC|500)\\b|\\(L\\)", RegexOption.IGNORE_CASE).containsMatchIn(combinedHint)
            val mentionsGreat = Regex("\\b(?:GREAT|GL)\\b|\\(G\\)|^G[0-9#]", RegexOption.IGNORE_CASE).containsMatchIn(combinedHint)
            val mentionsUltra = Regex("\\b(?:ULTRA|UL)\\b|\\(U\\)|^U[0-9#]", RegexOption.IGNORE_CASE).containsMatchIn(combinedHint)
            val mentionsMaster = Regex("\\b(?:MASTER|ML)\\b|\\(M\\)|^M[0-9#]", RegexOption.IGNORE_CASE).containsMatchIn(combinedHint)

            if (mentionsLittle && !mentionsGreat && !mentionsUltra && !mentionsMaster) {
                skippedLittleCup++
                continue
            }

            val rowTs = nowMs + lineIdx
            val inferredLevel = PvpRankingEngine.inferPokemonLevelFromCp(sp, atk, def, sta, cpVal)
            val ivPct = (((atk + def + hpOrZero(sta)) / 45.0) * 1000.0).roundToInt() / 10.0

            val addedForRow = ArrayList<PvpCandidateRecord>()
            val eval = PvpRankingEngine.evaluatePvpStages(sp, atk, def, sta, catalog, cpVal)

            if (mentionsGreat || mentionsUltra || (filterMode != "pvp-marked" && (!mentionsMaster || eval.stages.isNotEmpty()))) {
                for (stage in eval.stages) {
                    for (entry in stage.leagues) {
                        if (mentionsGreat && !mentionsUltra && entry.league != "G") continue
                        if (mentionsUltra && !mentionsGreat && entry.league != "U") continue
                        if (filterMode == "top-50" && entry.rank > 50) continue
                        val nick = PvpRankingEngine.formatPvpNickname(
                            speciesName = stage.species.name,
                            league = entry.league,
                            rank = entry.rank,
                            dualMoved = dualMoved,
                            legacyMove = false,
                            isShadow = isShadow,
                            isPurified = isPurified,
                            shadowPrefix = namingPrefs.pvpShadowPrefix,
                            purifiedPrefix = namingPrefs.pvpPurifiedPrefix,
                            maxLength = namingPrefs.maxLength,
                            greatPrefix = namingPrefs.pvpGreatPrefix,
                            ultraPrefix = namingPrefs.pvpUltraPrefix,
                            dualMoveSymbol = namingPrefs.pvpDualMoveSymbol,
                            legacyMoveSymbol = namingPrefs.pvpLegacyMoveSymbol,
                            rankDigits = namingPrefs.pvpRankDigits
                        )
                        addedForRow.add(
                            PvpCandidateRecord(
                                id = buildCandidateId(sp.name, cpVal, atk, def, sta, stage.species.name, entry.league),
                                loggedAtMs = rowTs,
                                updatedAtMs = rowTs,
                                deletedAtMs = null,
                                scannedSpecies = sp.name,
                                targetSpecies = stage.species.name,
                                league = entry.league,
                                cpCap = entry.cpCap,
                                currentCp = cpVal,
                                currentLevel = inferredLevel,
                                targetLevel = entry.targetLevel,
                                targetCp = entry.targetCp,
                                atkIv = atk,
                                defIv = def,
                                staIv = sta,
                                ivPercent = ivPct,
                                rank = entry.rank,
                                statProductPct = entry.statProductPct,
                                isShadow = isShadow,
                                isPurified = isPurified,
                                isLucky = isLucky,
                                dualMoved = dualMoved,
                                legacyMove = false,
                                detectedMoves = moves,
                                moveOrderReliable = true,
                                evolveCandyCost = if (stage.species.name.equals(sp.name, true)) null else resolveEffectiveEvolveCandyCost(sp, isPurified),
                                pvpNickname = nick,
                                sentToSilphScopeAtMs = null,
                                sourceDevice = sourceDevice
                            )
                        )
                    }
                }
            }

            if ((mentionsMaster || isMasterLeagueEligibleIv(atk, def, sta)) && addedForRow.none { it.league == "M" }) {
                val mlOk = if (filterMode == "top-50") {
                    isMasterLeagueEligibleIv(atk, def, sta)
                } else {
                    mentionsMaster || isMasterLeagueEligibleIv(atk, def, sta)
                }
                if (mlOk) {
                    val mlPair = PvpRankingEngine.calculateMasterLeagueCandidate(sp, atk, def, sta, catalog)
                    val targetSp = mlPair?.first ?: sp
                    val mlEntry = mlPair?.second
                    val mlRank = mlEntry?.rank ?: explicitRank ?: 1
                    val mlNick = PvpRankingEngine.formatPvpNickname(
                        speciesName = targetSp.name,
                        league = "M",
                        rank = mlRank,
                        dualMoved = dualMoved,
                        legacyMove = false,
                        isShadow = isShadow,
                        isPurified = isPurified,
                        shadowPrefix = namingPrefs.pvpShadowPrefix,
                        purifiedPrefix = namingPrefs.pvpPurifiedPrefix,
                        maxLength = namingPrefs.maxLength,
                        greatPrefix = namingPrefs.pvpGreatPrefix,
                        ultraPrefix = namingPrefs.pvpUltraPrefix,
                        dualMoveSymbol = namingPrefs.pvpDualMoveSymbol,
                        legacyMoveSymbol = namingPrefs.pvpLegacyMoveSymbol,
                        rankDigits = namingPrefs.pvpRankDigits
                    )
                    addedForRow.add(
                        PvpCandidateRecord(
                            id = buildCandidateId(sp.name, cpVal, atk, def, sta, targetSp.name, "M"),
                            loggedAtMs = rowTs,
                            updatedAtMs = rowTs,
                            deletedAtMs = null,
                            scannedSpecies = sp.name,
                            targetSpecies = targetSp.name,
                            league = "M",
                            cpCap = PvpRankingEngine.MASTER_LEAGUE_CAP,
                            currentCp = cpVal,
                            currentLevel = inferredLevel,
                            targetLevel = mlEntry?.targetLevel ?: 50.0,
                            targetCp = mlEntry?.targetCp ?: cpVal ?: 0,
                            atkIv = atk,
                            defIv = def,
                            staIv = sta,
                            ivPercent = ivPct,
                            rank = mlRank,
                            statProductPct = mlEntry?.statProductPct ?: ivPct,
                            isShadow = isShadow,
                            isPurified = isPurified,
                            isLucky = isLucky,
                            dualMoved = dualMoved,
                            legacyMove = false,
                            detectedMoves = moves,
                            moveOrderReliable = true,
                            evolveCandyCost = if (targetSp.name.equals(sp.name, true)) null else resolveEffectiveEvolveCandyCost(sp, isPurified),
                            pvpNickname = mlNick,
                            sentToSilphScopeAtMs = null,
                            sourceDevice = sourceDevice
                        )
                    )
                }
            }

            if (addedForRow.isEmpty()) {
                skippedFiltered++
            } else {
                // Keep best rank per league for this row
                val bestByLeague = LinkedHashMap<String, PvpCandidateRecord>()
                for (cand in addedForRow) {
                    val prev = bestByLeague[cand.league]
                    if (prev == null || cand.rank < prev.rank) {
                        bestByLeague[cand.league] = cand
                    }
                }
                imported.addAll(bestByLeague.values)
            }
        }

        return ImportedCsvResult(
            imported = imported,
            skippedLittleCup = skippedLittleCup,
            skippedFiltered = skippedFiltered,
            totalRows = totalRows
        )
    }

    private fun hpOrZero(v: Int): Int = max(0, v)

    fun parseCandidatesJson(rawJson: String): List<PvpCandidateRecord> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        return try {
            val arr = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val obj = JSONObject(trimmed)
                obj.optJSONArray("candidates") ?: return emptyList()
            }
            val list = ArrayList<PvpCandidateRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                val scanned = o.optString("scannedSpecies", "").trim()
                val target = o.optString("targetSpecies", scanned).trim()
                val league = o.optString("league", "G").uppercase(Locale.US)
                if (id.isEmpty() || scanned.isEmpty() || league !in setOf("G", "U", "M")) continue

                val movesArr = o.optJSONArray("detectedMoves")
                val moves = ArrayList<String>()
                if (movesArr != null) {
                    for (m in 0 until movesArr.length()) {
                        val mv = movesArr.optString(m).trim()
                        if (mv.isNotEmpty()) moves.add(mv)
                    }
                }
                val isPur = o.optBoolean("isPurified", false)
                val isShd = !isPur && o.optBoolean("isShadow", false)

                list.add(
                    PvpCandidateRecord(
                        id = id,
                        loggedAtMs = o.optLong("loggedAtMs", System.currentTimeMillis()),
                        updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis()),
                        deletedAtMs = if (o.isNull("deletedAtMs") || !o.has("deletedAtMs")) null else o.optLong("deletedAtMs"),
                        scannedSpecies = scanned,
                        targetSpecies = target,
                        league = league,
                        cpCap = o.optInt("cpCap", if (league == "G") 1500 else if (league == "U") 2500 else 10000),
                        currentCp = if (o.isNull("currentCp") || !o.has("currentCp")) null else o.optInt("currentCp"),
                        currentLevel = if (o.isNull("currentLevel") || !o.has("currentLevel")) null else o.optDouble("currentLevel"),
                        targetLevel = o.optDouble("targetLevel", 40.0),
                        targetCp = o.optInt("targetCp", 0),
                        atkIv = o.optInt("atkIv", 0),
                        defIv = o.optInt("defIv", 0),
                        staIv = o.optInt("staIv", 0),
                        ivPercent = o.optDouble("ivPercent", 0.0),
                        rank = o.optInt("rank", 1),
                        statProductPct = o.optDouble("statProductPct", 0.0),
                        isShadow = isShd,
                        isPurified = isPur,
                        isLucky = o.optBoolean("isLucky", false),
                        dualMoved = o.optBoolean("dualMoved", false),
                        legacyMove = o.optBoolean("legacyMove", false),
                        detectedMoves = moves,
                        moveOrderReliable = o.optBoolean("moveOrderReliable", false),
                        evolveCandyCost = if (o.isNull("evolveCandyCost") || !o.has("evolveCandyCost")) null else o.optInt("evolveCandyCost"),
                        pvpNickname = o.optString("pvpNickname", ""),
                        sentToSilphScopeAtMs = if (o.isNull("sentToSilphScopeAtMs") || !o.has("sentToSilphScopeAtMs")) null else o.optLong("sentToSilphScopeAtMs"),
                        sourceDevice = o.optString("sourceDevice", "android-overlay")
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializeRecordArray(records: List<PvpCandidateRecord>): JSONArray {
        val arr = JSONArray()
        for (c in records) {
            val obj = JSONObject().apply {
                put("id", c.id)
                put("loggedAtMs", c.loggedAtMs)
                put("updatedAtMs", c.updatedAtMs)
                put("deletedAtMs", c.deletedAtMs ?: JSONObject.NULL)
                put("scannedSpecies", c.scannedSpecies)
                put("targetSpecies", c.targetSpecies)
                put("league", c.league)
                put("cpCap", c.cpCap)
                put("currentCp", c.currentCp ?: JSONObject.NULL)
                put("currentLevel", c.currentLevel ?: JSONObject.NULL)
                put("targetLevel", c.targetLevel)
                put("targetCp", c.targetCp)
                put("atkIv", c.atkIv)
                put("defIv", c.defIv)
                put("staIv", c.staIv)
                put("ivPercent", c.ivPercent)
                put("rank", c.rank)
                put("statProductPct", c.statProductPct)
                put("isShadow", c.isShadow)
                put("isPurified", c.isPurified)
                put("isLucky", c.isLucky)
                put("dualMoved", c.dualMoved)
                put("legacyMove", c.legacyMove)
                put("detectedMoves", JSONArray(c.detectedMoves))
                put("moveOrderReliable", c.moveOrderReliable)
                put("evolveCandyCost", c.evolveCandyCost ?: JSONObject.NULL)
                put("pvpNickname", c.pvpNickname)
                put("sentToSilphScopeAtMs", c.sentToSilphScopeAtMs ?: JSONObject.NULL)
                put("sourceDevice", c.sourceDevice)
            }
            arr.put(obj)
        }
        return arr
    }
}
