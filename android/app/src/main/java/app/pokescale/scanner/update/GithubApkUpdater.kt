package app.pokescale.scanner.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import app.pokescale.scanner.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Self-contained GitHub Releases Update Checker & In-Place APK Installer for sideloaded Android builds.
 *
 * What Android allows for non-Play-Store (GitHub) apps:
 * 1. Silent automatic check on launch against `https://api.github.com/repos/<owner>/<repo>/releases/latest`
 *    (zero extra permissions beyond `INTERNET`; repo slug is baked in automatically by GitHub Actions).
 * 2. Direct in-app HTTPS streaming download of `PokeScale.apk` into `cacheDir/updates/` with live progress.
 * 3. Launching Android's native Package Installer (`ACTION_VIEW` + `FileProvider` + `REQUEST_INSTALL_PACKAGES`)
 *    for a 1-tap in-place "Update" confirmation — preserving all Overlay & Accessibility permissions because
 *    all builds from the same GitHub owner share the same signing certificate.
 */
object GithubApkUpdater {

    private const val PREFS_NAME = "pokescale_prefs"
    private const val KEY_REPO_OVERRIDE = "github_repo_override"
    private const val KEY_AUTO_CHECK_STARTUP = "github_auto_check_startup"
    private const val KEY_LAST_AUTO_CHECK_MS = "github_last_auto_check_ms"
    private const val AUTO_CHECK_COOLDOWN_MS = 15 * 60 * 1000L // 15 minutes to respect GitHub unauthenticated rate limits

    private val repoSlugRegex = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")

    data class ReleaseUpdateInfo(
        val repoSlug: String,
        val tagName: String,
        val releaseTitle: String,
        val releaseNotes: String,
        val htmlUrl: String,
        val apkDownloadUrl: String?,
        val apkFileName: String?,
        val apkSizeBytes: Long,
        val remoteVersionName: String,
        val remoteVersionCode: Long?,
        val isUpdateAvailable: Boolean
    )

    enum class InstallResult {
        LAUNCHED_SYSTEM_INSTALLER,
        NEEDS_UNKNOWN_SOURCES_PERMISSION,
        ERROR
    }

    @Volatile
    var pendingDownloadedApk: File? = null
        private set

    fun normalizeRepoSlug(rawInput: String): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ""
        var candidate = trimmed
            .replace(Regex("^git@github\\.com:", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^https?://(?:www\\.)?github\\.com/", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\.git$", RegexOption.IGNORE_CASE), "")
            .trim('/')

        val parts = candidate.split("/").filter { it.isNotBlank() }
        if (parts.size >= 2) {
            candidate = "${parts[0]}/${parts[1]}"
        }
        return if (repoSlugRegex.matches(candidate)) candidate else ""
    }

    fun getDefaultBakedRepo(context: Context): String {
        return try {
            normalizeRepoSlug(context.getString(R.string.default_github_repo))
        } catch (_: Exception) {
            ""
        }
    }

    fun getEffectiveRepo(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val override = normalizeRepoSlug(prefs.getString(KEY_REPO_OVERRIDE, "").orEmpty())
        return if (override.isNotEmpty()) override else getDefaultBakedRepo(context)
    }

    fun saveRepoOverride(context: Context, rawInput: String): String {
        val normalized = normalizeRepoSlug(rawInput)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_REPO_OVERRIDE, normalized)
            .apply()
        return normalized
    }

    fun isAutoCheckEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_AUTO_CHECK_STARTUP, true)
    }

    fun setAutoCheckEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_CHECK_STARTUP, enabled)
            .apply()
    }

    fun shouldRunStartupAutoCheck(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!isAutoCheckEnabled(context)) return false
        if (getEffectiveRepo(context).isEmpty()) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastMs = prefs.getLong(KEY_LAST_AUTO_CHECK_MS, 0L)
        return (nowMs - lastMs) >= AUTO_CHECK_COOLDOWN_MS
    }

    fun markAutoChecked(context: Context, nowMs: Long = System.currentTimeMillis()) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_AUTO_CHECK_MS, nowMs)
            .apply()
    }

    fun isTrustedGithubUrl(rawUrl: String): Boolean {
        return try {
            val u = URL(rawUrl)
            if (!u.protocol.equals("https", ignoreCase = true)) return false
            val host = u.host.lowercase(Locale.US)
            host == "github.com" ||
                host.endsWith(".github.com") ||
                host == "githubusercontent.com" ||
                host.endsWith(".githubusercontent.com")
        } catch (_: Exception) {
            false
        }
    }

    fun parseTagVersionMetadata(tagName: String, fallbackText: String = ""): Pair<String, Long?> {
        val combined = "$tagName $fallbackText"
        val semver = Regex("\\bv?(\\d+\\.\\d+\\.\\d+)\\b", RegexOption.IGNORE_CASE)
            .find(combined)?.groupValues?.get(1)
            ?: tagName.removePrefix("v").removePrefix("V").trim().ifEmpty { "0.0.0" }
        val vCode = Regex("(?:-b|build\\s*#?)(\\d{5,10})\\b", RegexOption.IGNORE_CASE)
            .find(combined)?.groupValues?.get(1)?.toLongOrNull()
        return semver to vCode
    }

    fun compareSemver(a: String, b: String): Int {
        val partsA = (Regex("\\d+\\.\\d+\\.\\d+").find(a)?.value ?: "0.0.0")
            .split(".").map { it.toIntOrNull() ?: 0 }
        val partsB = (Regex("\\d+\\.\\d+\\.\\d+").find(b)?.value ?: "0.0.0")
            .split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until 3) {
            val diff = partsA.getOrElse(i) { 0 } - partsB.getOrElse(i) { 0 }
            if (diff != 0) return if (diff > 0) 1 else -1
        }
        return 0
    }

    suspend fun checkLatestRelease(
        repoSlugInput: String,
        installedVersionName: String,
        installedVersionCode: Long
    ): Result<ReleaseUpdateInfo> = withContext(Dispatchers.IO) {
        val repoSlug = normalizeRepoSlug(repoSlugInput)
        if (repoSlug.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Enter your GitHub repo as owner/repo first.")
            )
        }

        var conn: HttpURLConnection? = null
        try {
            val url = URL("https://api.github.com/repos/$repoSlug/releases/latest")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "PokeScale-Android/$installedVersionName")
            }

            val status = conn.responseCode
            if (status == HttpURLConnection.HTTP_NOT_FOUND) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "No public Release found for $repoSlug (if your repo is private, tap 'Releases Page' to download in browser)."
                    )
                )
            }
            if (status !in 200..299) {
                return@withContext Result.failure(
                    IllegalStateException("GitHub API HTTP $status while checking $repoSlug.")
                )
            }

            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tagName = json.optString("tag_name", "").trim()
            val title = json.optString("name", "").trim().ifEmpty { tagName.ifEmpty { "Latest Release" } }
            val notes = json.optString("body", "").trim()
            val rawHtmlUrl = json.optString("html_url", "").trim()
            val htmlUrl = if (rawHtmlUrl.startsWith("https://github.com/")) {
                rawHtmlUrl
            } else {
                "https://github.com/$repoSlug/releases"
            }

            var chosenApkUrl: String? = null
            var chosenApkName: String? = null
            var chosenApkSize = 0L

            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    val dlUrl = asset.optString("browser_download_url", "")
                    val size = asset.optLong("size", 0L)
                    if (!name.lowercase(Locale.US).endsWith(".apk") || !isTrustedGithubUrl(dlUrl)) {
                        continue
                    }
                    if (chosenApkUrl == null || name.equals("PokeScale.apk", ignoreCase = true)) {
                        chosenApkUrl = dlUrl
                        chosenApkName = name
                        chosenApkSize = size
                        if (name.equals("PokeScale.apk", ignoreCase = true)) break
                    }
                }
            }

            val (remoteVerName, remoteVerCode) = parseTagVersionMetadata(
                tagName,
                "$title ${chosenApkName.orEmpty()}"
            )

            val updateAvailable = if (remoteVerCode != null && installedVersionCode > 0L) {
                remoteVerCode > installedVersionCode
            } else {
                compareSemver(remoteVerName, installedVersionName) > 0
            }

            Result.success(
                ReleaseUpdateInfo(
                    repoSlug = repoSlug,
                    tagName = tagName,
                    releaseTitle = title,
                    releaseNotes = notes,
                    htmlUrl = htmlUrl,
                    apkDownloadUrl = chosenApkUrl,
                    apkFileName = chosenApkName,
                    apkSizeBytes = chosenApkSize,
                    remoteVersionName = remoteVerName,
                    remoteVersionCode = remoteVerCode,
                    isUpdateAvailable = updateAvailable
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun downloadReleaseApk(
        context: Context,
        apkUrl: String,
        onProgressPercent: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!isTrustedGithubUrl(apkUrl)) {
            return@withContext Result.failure(
                SecurityException("Refusing APK download from untrusted URL.")
            )
        }

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val partFile = File(updatesDir, "PokeScale-update.apk.part")
        val destFile = File(updatesDir, "PokeScale-update.apk")

        var conn: HttpURLConnection? = null
        try {
            var currentUrl = apkUrl
            var redirects = 0
            while (redirects < 5) {
                if (!isTrustedGithubUrl(currentUrl)) {
                    return@withContext Result.failure(
                        SecurityException("Redirected outside trusted GitHub domain.")
                    )
                }
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    setRequestProperty("Accept", "application/octet-stream")
                    setRequestProperty("User-Agent", "PokeScale-Android-Updater")
                }
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val nextLoc = conn.getHeaderField("Location").orEmpty()
                    conn.disconnect()
                    if (nextLoc.isBlank()) break
                    currentUrl = nextLoc
                    redirects++
                } else {
                    break
                }
            }

            val finalConn = conn ?: return@withContext Result.failure(
                IllegalStateException("Could not open GitHub APK connection.")
            )
            if (finalConn.responseCode !in 200..299) {
                return@withContext Result.failure(
                    IllegalStateException("APK download failed with HTTP ${finalConn.responseCode}.")
                )
            }

            val totalBytes = finalConn.contentLengthLong
            var downloadedBytes = 0L
            var lastReportedPct = -1

            finalConn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloadedBytes += read
                        if (totalBytes > 0L) {
                            val pct = ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            if (pct != lastReportedPct) {
                                lastReportedPct = pct
                                withContext(Dispatchers.Main) {
                                    onProgressPercent(pct)
                                }
                            }
                        }
                    }
                    output.flush()
                }
            }

            // Verify valid PKZIP / APK magic bytes (0x50 0x4B)
            if (partFile.length() < 1024L) {
                partFile.delete()
                return@withContext Result.failure(
                    IllegalStateException("Downloaded file was incomplete (${partFile.length()} bytes).")
                )
            }
            val header = ByteArray(2)
            partFile.inputStream().use { it.read(header) }
            if (header[0] != 0x50.toByte() || header[1] != 0x4B.toByte()) {
                partFile.delete()
                return@withContext Result.failure(
                    IllegalStateException("Downloaded file is not a valid signed APK archive.")
                )
            }

            if (destFile.exists()) destFile.delete()
            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }
            pendingDownloadedApk = destFile
            Result.success(destFile)
        } catch (e: Exception) {
            partFile.delete()
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    fun launchPackageInstaller(activity: Activity, apkFile: File): InstallResult {
        if (!apkFile.exists()) return InstallResult.ERROR

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            pendingDownloadedApk = apkFile
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}")
            )
            activity.startActivity(permIntent)
            return InstallResult.NEEDS_UNKNOWN_SOURCES_PERMISSION
        }

        return try {
            val contentUri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apkFile
            )
            @Suppress("DEPRECATION")
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            pendingDownloadedApk = null
            activity.startActivity(installIntent)
            InstallResult.LAUNCHED_SYSTEM_INSTALLER
        } catch (_: Exception) {
            InstallResult.ERROR
        }
    }
}
