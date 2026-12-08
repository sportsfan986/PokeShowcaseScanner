package app.pokescale.scanner.sync

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import app.pokescale.scanner.engine.ShowcaseEngine
import app.pokescale.scanner.pvp.PvpCandidateRecord
import app.pokescale.scanner.pvp.PvpCandidateStore
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

data class DriveSyncStatusSnapshot(
    val configured: Boolean,
    val connected: Boolean,
    val connectedEmail: String?,
    val lastSyncedAtMs: Long?,
    val statusText: String
)

/**
 * $0-cost Google Drive (`drive.file` scope only) cross-device sync for PokeScale_PvP_Scans_v1.json.
 *
 * Primary Android flow: Native in-app Google Play Services bottom-sheet authorization
 * (`Identity.getAuthorizationClient`) — zero external Chrome browser tabs, zero redirect loops,
 * silent background token renewal, and verified account email confirmation via `/drive/v3/about`.
 *
 * Fallback flow (devices without Google Play Services): OAuth 2.0 + PKCE using Google's required
 * Reverse Client ID custom URI scheme (`com.googleusercontent.apps.<id>:/oauth2redirect`).
 */
object GoogleDrivePvpSync {

    const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    const val SYNC_FILE_NAME = "PokeScale_PvP_Scans_v1.json"
    const val LEGACY_REDIRECT_URI = "app.pokescale.scanner:/oauth2redirect"
    const val DEFAULT_ANDROID_CLIENT_ID =
        "236324788978-uhd0gdang6li7j6533lefo2kb0li6ncm.apps.googleusercontent.com"

    private const val PREFS_NAME = "pokescale_drive_sync"
    private const val KEY_CLIENT_ID = "drive_oauth_client_id"
    private const val KEY_ACCESS_TOKEN = "drive_access_token"
    private const val KEY_REFRESH_TOKEN = "drive_refresh_token"
    private const val KEY_EXPIRES_AT_MS = "drive_token_expires_ms"
    private const val KEY_GMS_AUTHORIZED = "drive_gms_authorized"
    private const val KEY_CONNECTED_EMAIL = "drive_connected_email"
    private const val KEY_FILE_ID = "drive_sync_file_id"
    private const val KEY_LAST_SYNC_MS = "drive_last_sync_ms"
    private const val KEY_PKCE_VERIFIER = "drive_pkce_verifier"
    private const val KEY_OAUTH_STATE = "drive_oauth_state"
    private const val KEY_REDIRECT_URI = "drive_oauth_redirect_uri"

    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var debouncedRunnable: Runnable? = null

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun buildAuthorizationRequest(): AuthorizationRequest =
        AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_SCOPE)))
            .build()

    fun buildReverseClientIdRedirectUri(clientId: String): String {
        val clean = clientId.trim()
        val suffix = ".apps.googleusercontent.com"
        return if (clean.endsWith(suffix, ignoreCase = true)) {
            val prefix = clean.substring(0, clean.length - suffix.length)
            "com.googleusercontent.apps.$prefix:/oauth2redirect"
        } else {
            LEGACY_REDIRECT_URI
        }
    }

    fun getCustomSavedClientId(context: Context): String =
        prefs(context).getString(KEY_CLIENT_ID, "").orEmpty().trim()

    fun getClientId(context: Context): String {
        val saved = getCustomSavedClientId(context)
        if (saved.isNotEmpty()) return saved
        val resId = context.resources.getIdentifier(
            "default_drive_android_client_id",
            "string",
            context.packageName
        )
        val fromRes = if (resId != 0) context.getString(resId).trim() else ""
        return fromRes.ifEmpty { DEFAULT_ANDROID_CLIENT_ID }
    }

    fun saveClientId(context: Context, clientId: String) {
        val clean = clientId.trim()
        if (clean.isEmpty()) {
            prefs(context).edit().remove(KEY_CLIENT_ID).apply()
        } else {
            prefs(context).edit().putString(KEY_CLIENT_ID, clean).apply()
        }
    }

    fun getConnectedEmail(context: Context): String? =
        prefs(context).getString(KEY_CONNECTED_EMAIL, null)?.trim()?.ifEmpty { null }

    fun isConnected(context: Context): Boolean {
        val p = prefs(context)
        val hasGms = p.getBoolean(KEY_GMS_AUTHORIZED, false)
        val hasRefresh = !p.getString(KEY_REFRESH_TOKEN, "").isNullOrBlank()
        val hasAccess = !p.getString(KEY_ACCESS_TOKEN, "").isNullOrBlank()
        return getClientId(context).isNotEmpty() && (hasGms || hasRefresh || hasAccess)
    }

    fun disconnect(context: Context) {
        val oldToken = prefs(context).getString(KEY_ACCESS_TOKEN, "").orEmpty()
        prefs(context).edit()
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_EXPIRES_AT_MS)
            .remove(KEY_GMS_AUTHORIZED)
            .remove(KEY_CONNECTED_EMAIL)
            .remove(KEY_FILE_ID)
            .remove(KEY_PKCE_VERIFIER)
            .remove(KEY_OAUTH_STATE)
            .remove(KEY_REDIRECT_URI)
            .apply()

        if (oldToken.isNotBlank()) {
            syncScope.launch {
                runCatching { GoogleAuthUtil.clearToken(context.applicationContext, oldToken) }
            }
        }
        runCatching {
            Identity.getSignInClient(context.applicationContext).signOut()
        }
    }

    fun getStatusSnapshot(context: Context): DriveSyncStatusSnapshot {
        val clientId = getClientId(context)
        if (clientId.isEmpty()) {
            return DriveSyncStatusSnapshot(
                configured = false,
                connected = false,
                connectedEmail = null,
                lastSyncedAtMs = null,
                statusText = "Not signed in — Local Only"
            )
        }
        val connected = isConnected(context)
        val email = getConnectedEmail(context)
        val lastMs = prefs(context).getLong(KEY_LAST_SYNC_MS, 0L).takeIf { it > 0L }
        val accountLabel = if (!email.isNullOrBlank()) "Connected: $email" else "Google Drive Connected"
        val statusText = when {
            !connected -> "Not signed in — Local Only · Tap Sign in & Sync Drive"
            lastMs == null -> "✓ $accountLabel · Tap Sync Now"
            else -> {
                val mins = ((System.currentTimeMillis() - lastMs) / 60_000L).coerceAtLeast(0L)
                val rel = when {
                    mins < 1L -> "Synced just now"
                    mins < 60L -> "Synced ${mins}m ago"
                    else -> "Synced ${mins / 60L}h ago"
                }
                "✓ $accountLabel · $rel"
            }
        }
        return DriveSyncStatusSnapshot(
            configured = true,
            connected = connected,
            connectedEmail = email,
            lastSyncedAtMs = lastMs,
            statusText = statusText
        )
    }

    /**
     * Primary native in-app Google Drive authorization via Google Play Services Identity API.
     * Shows a native bottom sheet inside PokeScale (no browser redirect), or silently returns
     * an access token if the user already granted `drive.file`. Falls back to browser PKCE only
     * if Google Play Services is unavailable on the device.
     */
    fun beginNativeAuthorization(
        activity: Activity,
        onPendingResolution: (IntentSender) -> Unit,
        onAuthorized: (List<PvpCandidateRecord>, String?) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        val authClient = runCatching { Identity.getAuthorizationClient(activity) }.getOrElse {
            startOAuthSignIn(activity).onFailure(onError)
            return
        }
        authClient.authorize(buildAuthorizationRequest())
            .addOnSuccessListener(activity) { authResult ->
                val pending = authResult.pendingIntent
                if (authResult.hasResolution() && pending != null) {
                    onPendingResolution(pending.intentSender)
                } else {
                    val token = authResult.accessToken
                    if (!token.isNullOrBlank()) {
                        completeNativeAuthorization(activity.applicationContext, token, onAuthorized, onError)
                    } else {
                        onError(IllegalStateException("Google authorization returned an empty access token."))
                    }
                }
            }
            .addOnFailureListener(activity) { err ->
                val msg = err.message.orEmpty()
                val playServicesMissing =
                    msg.contains("API_UNAVAILABLE", ignoreCase = true) ||
                        msg.contains("SERVICE_MISSING", ignoreCase = true) ||
                        msg.contains("SERVICE_DISABLED", ignoreCase = true)
                if (playServicesMissing) {
                    startOAuthSignIn(activity).onFailure(onError)
                } else {
                    onError(err)
                }
            }
    }

    fun handleNativeAuthorizationActivityResult(
        activity: Activity,
        resultCode: Int,
        data: Intent?,
        onAuthorized: (List<PvpCandidateRecord>, String?) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        if (resultCode != Activity.RESULT_OK && data == null) {
            onError(IllegalStateException("Google Drive sign-in cancelled."))
            return
        }
        try {
            val authResult = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
            val token = authResult.accessToken
            if (token.isNullOrBlank()) {
                onError(IllegalStateException("Google Drive authorization did not return an access token."))
                return
            }
            completeNativeAuthorization(activity.applicationContext, token, onAuthorized, onError)
        } catch (err: Exception) {
            onError(err)
        }
    }

    private fun completeNativeAuthorization(
        appContext: Context,
        accessToken: String,
        onAuthorized: (List<PvpCandidateRecord>, String?) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        prefs(appContext).edit()
            .putString(KEY_ACCESS_TOKEN, accessToken)
            .putLong(KEY_EXPIRES_AT_MS, System.currentTimeMillis() + 50L * 60_000L)
            .putBoolean(KEY_GMS_AUTHORIZED, true)
            .apply()

        syncScope.launch {
            try {
                val email = fetchAndPersistDriveUserEmail(appContext, accessToken)
                val merged = syncNowInternal(appContext)
                withContext(Dispatchers.Main) {
                    onAuthorized(merged, email)
                }
            } catch (err: Exception) {
                withContext(Dispatchers.Main) {
                    onError(err)
                }
            }
        }
    }

    /**
     * Fallback browser OAuth 2.0 + PKCE flow (for devices without Google Play Services).
     * Uses Google's required Reverse Client ID custom URI scheme so redirect returns directly to PokeScale.
     */
    fun startOAuthSignIn(context: Context): Result<Unit> {
        val clientId = getClientId(context)
        if (clientId.isEmpty()) {
            return Result.failure(
                IllegalStateException("Google OAuth Client ID is missing.")
            )
        }

        val redirectUri = buildReverseClientIdRedirectUri(clientId)
        val rnd = ByteArray(48)
        SecureRandom().nextBytes(rnd)
        val verifier = Base64.encodeToString(rnd, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val state = UUID.randomUUID().toString()

        prefs(context).edit()
            .putString(KEY_PKCE_VERIFIER, verifier)
            .putString(KEY_OAUTH_STATE, state)
            .putString(KEY_REDIRECT_URI, redirectUri)
            .apply()

        val authUri = Uri.parse("https://accounts.google.com/o/oauth2/v2/auth").buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", redirectUri)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", DRIVE_SCOPE)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .build()

        return try {
            val intent = Intent(Intent.ACTION_VIEW, authUri).apply {
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
            Result.success(Unit)
        } catch (err: Exception) {
            Result.failure(err)
        }
    }

    suspend fun handleAuthRedirectIntent(context: Context, uri: Uri): Result<List<PvpCandidateRecord>> =
        withContext(Dispatchers.IO) {
            val error = uri.getQueryParameter("error")
            if (!error.isNullOrBlank()) {
                return@withContext Result.failure(IllegalStateException("Google sign-in declined ($error)"))
            }
            val code = uri.getQueryParameter("code")
                ?: return@withContext Result.failure(IllegalStateException("Missing authorization code"))
            val p = prefs(context)
            val expectedState = p.getString(KEY_OAUTH_STATE, "").orEmpty()
            val actualState = uri.getQueryParameter("state").orEmpty()
            if (expectedState.isNotEmpty() && actualState != expectedState) {
                return@withContext Result.failure(IllegalStateException("OAuth state mismatch"))
            }
            val clientId = getClientId(context)
            val verifier = p.getString(KEY_PKCE_VERIFIER, "").orEmpty()
            val redirectUri = p.getString(KEY_REDIRECT_URI, "").orEmpty()
                .ifEmpty { buildReverseClientIdRedirectUri(clientId) }
            if (clientId.isEmpty() || verifier.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("Missing PKCE session — try signing in again"))
            }

            try {
                val form = listOf(
                    "client_id" to clientId,
                    "code" to code,
                    "code_verifier" to verifier,
                    "redirect_uri" to redirectUri,
                    "grant_type" to "authorization_code"
                ).joinToString("&") { (k, v) ->
                    "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
                }

                val tokenResp = postForm("https://oauth2.googleapis.com/token", form)
                val accessToken = tokenResp.optString("access_token", "")
                if (accessToken.isBlank()) {
                    return@withContext Result.failure(
                        IllegalStateException(tokenResp.optString("error_description", "Token exchange failed"))
                    )
                }
                val refreshToken = tokenResp.optString("refresh_token", "")
                val expiresInSec = tokenResp.optLong("expires_in", 3600L)
                val edit = p.edit()
                    .putString(KEY_ACCESS_TOKEN, accessToken)
                    .putLong(KEY_EXPIRES_AT_MS, System.currentTimeMillis() + maxOf(60L, expiresInSec - 60L) * 1000L)
                    .remove(KEY_PKCE_VERIFIER)
                    .remove(KEY_OAUTH_STATE)
                    .remove(KEY_REDIRECT_URI)
                if (refreshToken.isNotBlank()) {
                    edit.putString(KEY_REFRESH_TOKEN, refreshToken)
                }
                edit.apply()

                fetchAndPersistDriveUserEmail(context, accessToken)
                val merged = syncNowInternal(context)
                Result.success(merged)
            } catch (err: Exception) {
                Result.failure(err)
            }
        }

    fun scheduleSync(context: Context, onComplete: ((Result<List<PvpCandidateRecord>>) -> Unit)? = null) {
        if (!isConnected(context)) return
        val appCtx = context.applicationContext
        debouncedRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            syncScope.launch {
                val res = syncNow(appCtx)
                if (onComplete != null) {
                    withContext(Dispatchers.Main) {
                        onComplete(res)
                    }
                }
            }
        }
        debouncedRunnable = runnable
        mainHandler.postDelayed(runnable, 2000L)
    }

    suspend fun syncNow(context: Context): Result<List<PvpCandidateRecord>> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(syncNowInternal(context.applicationContext))
            } catch (err: Exception) {
                Result.failure(err)
            }
        }

    private fun requestSilentPlayServicesToken(context: Context): String? {
        return try {
            val authRes = Tasks.await(
                Identity.getAuthorizationClient(context.applicationContext)
                    .authorize(buildAuthorizationRequest())
            )
            if (!authRes.hasResolution() && !authRes.accessToken.isNullOrBlank()) {
                val fresh = authRes.accessToken!!
                prefs(context).edit()
                    .putString(KEY_ACCESS_TOKEN, fresh)
                    .putLong(KEY_EXPIRES_AT_MS, System.currentTimeMillis() + 50L * 60_000L)
                    .putBoolean(KEY_GMS_AUTHORIZED, true)
                    .apply()
                fresh
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun ensureValidAccessToken(context: Context, forceRefresh: Boolean = false): String {
        val p = prefs(context)
        val cached = p.getString(KEY_ACCESS_TOKEN, "").orEmpty()
        val expiresAt = p.getLong(KEY_EXPIRES_AT_MS, 0L)
        if (!forceRefresh && cached.isNotBlank() && System.currentTimeMillis() < expiresAt) {
            return cached
        }
        if (forceRefresh && cached.isNotBlank()) {
            p.edit().remove(KEY_ACCESS_TOKEN).putLong(KEY_EXPIRES_AT_MS, 0L).apply()
            runCatching { GoogleAuthUtil.clearToken(context.applicationContext, cached) }
        }

        // 1. Silent Play Services token renewal (works automatically once user authorized in-app)
        if (p.getBoolean(KEY_GMS_AUTHORIZED, false)) {
            val gmsToken = requestSilentPlayServicesToken(context)
            if (!gmsToken.isNullOrBlank()) {
                return gmsToken
            }
        }

        // 2. Refresh-token renewal for PKCE fallback sessions
        val refresh = p.getString(KEY_REFRESH_TOKEN, "").orEmpty()
        val clientId = getClientId(context)
        if (refresh.isBlank() || clientId.isBlank()) {
            throw IllegalStateException("Google Drive session expired — tap Sign in & Sync Drive to reconnect.")
        }
        val form = listOf(
            "client_id" to clientId,
            "refresh_token" to refresh,
            "grant_type" to "refresh_token"
        ).joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        val resp = postForm("https://oauth2.googleapis.com/token", form)
        val nextAccess = resp.optString("access_token", "")
        if (nextAccess.isBlank()) {
            throw IllegalStateException(resp.optString("error_description", "Token refresh failed"))
        }
        val expiresIn = resp.optLong("expires_in", 3600L)
        p.edit()
            .putString(KEY_ACCESS_TOKEN, nextAccess)
            .putLong(KEY_EXPIRES_AT_MS, System.currentTimeMillis() + maxOf(60L, expiresIn - 60L) * 1000L)
            .apply()
        return nextAccess
    }

    private fun syncNowInternal(context: Context): List<PvpCandidateRecord> {
        return try {
            executeSyncWithToken(context, ensureValidAccessToken(context, forceRefresh = false))
        } catch (_: UnauthorizedDriveException401) {
            executeSyncWithToken(context, ensureValidAccessToken(context, forceRefresh = true))
        }
    }

    private data class RemoteDriveBackup(
        val candidates: List<PvpCandidateRecord>,
        val namingConfigJson: String?,
        val namingConfigUpdatedAtMs: Long
    )

    private fun executeSyncWithToken(context: Context, token: String): List<PvpCandidateRecord> {
        if (getConnectedEmail(context).isNullOrBlank()) {
            fetchAndPersistDriveUserEmail(context, token)
        }

        var fileId = prefs(context).getString(KEY_FILE_ID, "").orEmpty()
        if (fileId.isBlank()) {
            fileId = findExistingSyncFileId(token).orEmpty()
        }

        val remoteBackup = if (fileId.isNotBlank()) {
            try {
                downloadRemoteBackup(token, fileId)
            } catch (_: FileNotFoundException404) {
                fileId = findExistingSyncFileId(token).orEmpty()
                if (fileId.isNotBlank()) downloadRemoteBackup(token, fileId) else RemoteDriveBackup(emptyList(), null, 0L)
            }
        } else {
            RemoteDriveBackup(emptyList(), null, 0L)
        }

        val localNamingTs = ShowcaseEngine.loadNamingPreferencesUpdatedAtMs(context)
        if (!remoteBackup.namingConfigJson.isNullOrBlank() && remoteBackup.namingConfigUpdatedAtMs > localNamingTs) {
            val remotePrefs = ShowcaseEngine.parseNamingPreferencesJson(remoteBackup.namingConfigJson)
            if (remotePrefs != null) {
                ShowcaseEngine.saveNamingPreferences(context, remotePrefs, remoteBackup.namingConfigUpdatedAtMs)
            }
        }

        val effectivePrefs = ShowcaseEngine.loadNamingPreferences(context)
        val effectiveNamingTs = ShowcaseEngine.loadNamingPreferencesUpdatedAtMs(context)
        val effectiveNamingJson = ShowcaseEngine.serializeNamingPreferencesToJsonObject(effectivePrefs)

        val mergedAll = PvpCandidateStore.mergeWithRemote(context, remoteBackup.candidates)
        val uploadPayload = PvpCandidateStore.buildExportPayloadJson(
            records = mergedAll,
            includeDeletedTombstones = true,
            pretty = false,
            namingConfigJson = effectiveNamingJson,
            namingConfigUpdatedAtMs = effectiveNamingTs
        )

        val savedFileId = if (fileId.isNotBlank()) {
            patchDriveFileMedia(token, fileId, uploadPayload)
        } else {
            createDriveMultipartFile(token, uploadPayload)
        }

        prefs(context).edit()
            .putString(KEY_FILE_ID, savedFileId)
            .putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
            .apply()

        return mergedAll.filter { it.deletedAtMs == null }.sortedByDescending { it.updatedAtMs }
    }

    private class FileNotFoundException404 : Exception()
    private class UnauthorizedDriveException401 : Exception()

    /**
     * Queries `/drive/v3/about?fields=user(emailAddress,displayName)` using the existing `drive.file`
     * token (zero extra OAuth scopes required) so the user can unmistakably see which Google account is synced.
     */
    private fun fetchAndPersistDriveUserEmail(context: Context, accessToken: String): String? {
        return try {
            val url = URL("https://www.googleapis.com/drive/v3/about?fields=user(emailAddress,displayName)")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 10000
                setRequestProperty("Authorization", "Bearer $accessToken")
            }
            val code = conn.responseCode
            val body = readConnStream(conn, code in 200..299)
            if (code !in 200..299) return getConnectedEmail(context)
            val userObj = JSONObject(body).optJSONObject("user") ?: return getConnectedEmail(context)
            val email = userObj.optString("emailAddress", "").trim()
                .ifEmpty { userObj.optString("displayName", "").trim() }
            if (email.isNotEmpty()) {
                prefs(context).edit().putString(KEY_CONNECTED_EMAIL, email).apply()
                email
            } else {
                getConnectedEmail(context)
            }
        } catch (_: Exception) {
            getConnectedEmail(context)
        }
    }

    private fun findExistingSyncFileId(accessToken: String): String? {
        val q = URLEncoder.encode("name = '$SYNC_FILE_NAME' and trashed = false", "UTF-8")
        val url = URL("https://www.googleapis.com/drive/v3/files?q=$q&spaces=drive&fields=files(id,name,modifiedTime)&pageSize=5")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        val code = conn.responseCode
        if (code == 401) throw UnauthorizedDriveException401()
        val body = readConnStream(conn, code in 200..299)
        if (code !in 200..299) {
            throw IllegalStateException("Drive query HTTP $code: $body")
        }
        val files = JSONObject(body).optJSONArray("files") ?: return null
        return if (files.length() > 0) files.getJSONObject(0).optString("id", "").ifBlank { null } else null
    }

    private fun downloadRemoteBackup(accessToken: String, fileId: String): RemoteDriveBackup {
        val url = URL("https://www.googleapis.com/drive/v3/files/${URLEncoder.encode(fileId, "UTF-8")}?alt=media")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 15000
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        val code = conn.responseCode
        if (code == 401) throw UnauthorizedDriveException401()
        if (code == 404) throw FileNotFoundException404()
        val body = readConnStream(conn, code in 200..299)
        if (code !in 200..299) {
            throw IllegalStateException("Drive download HTTP $code: $body")
        }
        val candidates = PvpCandidateStore.parseCandidatesJson(body)
        var namingJson: String? = null
        var namingUpdatedAtMs = 0L
        try {
            val root = JSONObject(body)
            val cfgObj = root.optJSONObject("namingConfig")
            if (cfgObj != null) {
                namingJson = cfgObj.toString()
                namingUpdatedAtMs = root.optLong("namingConfigUpdatedAtMs", 0L).coerceAtLeast(0L)
            }
        } catch (_: Exception) {
        }
        return RemoteDriveBackup(
            candidates = candidates,
            namingConfigJson = namingJson,
            namingConfigUpdatedAtMs = namingUpdatedAtMs
        )
    }

    private fun patchDriveFileMedia(accessToken: String, fileId: String, jsonBody: String): String {
        val url = URL("https://www.googleapis.com/upload/drive/v3/files/${URLEncoder.encode(fileId, "UTF-8")}?uploadType=media")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "PATCH"
            doOutput = true
            connectTimeout = 12000
            readTimeout = 15000
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(jsonBody) }
        val code = conn.responseCode
        if (code == 401) throw UnauthorizedDriveException401()
        val resp = readConnStream(conn, code in 200..299)
        if (code !in 200..299) {
            throw IllegalStateException("Drive update HTTP $code: $resp")
        }
        return JSONObject(resp).optString("id", fileId).ifBlank { fileId }
    }

    private fun createDriveMultipartFile(accessToken: String, jsonBody: String): String {
        val boundary = "pokescale_${UUID.randomUUID().toString().replace("-", "")}"
        val metadata = JSONObject().apply {
            put("name", SYNC_FILE_NAME)
            put("mimeType", "application/json")
            put("appProperties", JSONObject().apply {
                put("app", PvpCandidateStore.SCHEMA_VERSION)
            })
        }.toString()

        val multipartBody = buildString {
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(metadata).append("\r\n")
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(jsonBody).append("\r\n")
            append("--").append(boundary).append("--")
        }

        val url = URL("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 12000
            readTimeout = 15000
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
        }
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(multipartBody) }
        val code = conn.responseCode
        if (code == 401) throw UnauthorizedDriveException401()
        val resp = readConnStream(conn, code in 200..299)
        if (code !in 200..299) {
            throw IllegalStateException("Drive create HTTP $code: $resp")
        }
        return JSONObject(resp).optString("id", "")
    }

    private fun postForm(urlString: String, formEncoded: String): JSONObject {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        }
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(formEncoded) }
        val code = conn.responseCode
        val resp = readConnStream(conn, code in 200..299)
        return try {
            JSONObject(resp)
        } catch (_: Exception) {
            JSONObject().apply { put("error_description", "HTTP $code: $resp") }
        }
    }

    private fun readConnStream(conn: HttpURLConnection, ok: Boolean): String {
        val stream = if (ok) conn.inputStream else (conn.errorStream ?: conn.inputStream)
        return stream?.use {
            BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText()
        }.orEmpty()
    }
}
