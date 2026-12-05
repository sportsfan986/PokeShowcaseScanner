package app.pokescale.scanner.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.pokescale.scanner.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Lightweight GitHub Releases Link & Version Checker for PokeScale Android APK.
 *
 * Instead of running background auto-updates or requesting `REQUEST_INSTALL_PACKAGES`,
 * provides a direct HTTPS download link (`.../releases/latest/download/PokeScale.apk`)
 * plus an optional on-demand version check so the user downloads & installs via Android's
 * standard browser/Downloads flow whenever they choose.
 */
object GithubApkUpdater {

    private const val PREFS_NAME = "pokescale_prefs"
    private const val KEY_REPO_OVERRIDE = "github_repo_override"

    private val repoSlugRegex = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")

    data class ReleaseUpdateInfo(
        val repoSlug: String,
        val tagName: String,
        val releaseTitle: String,
        val releaseNotes: String,
        val htmlUrl: String,
        val apkDownloadUrl: String,
        val apkFileName: String,
        val apkSizeBytes: Long,
        val remoteVersionName: String,
        val remoteVersionCode: Long?,
        val isUpdateAvailable: Boolean
    )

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

    /**
     * Direct GitHub permalink that always resolves to the latest Release's `PokeScale.apk`.
     */
    fun buildDirectLatestApkUrl(rawRepoInput: String): String {
        val slug = normalizeRepoSlug(rawRepoInput)
        if (slug.isEmpty()) return ""
        return "https://github.com/$slug/releases/latest/download/PokeScale.apk"
    }

    fun buildReleasesPageUrl(rawRepoInput: String): String {
        val slug = normalizeRepoSlug(rawRepoInput)
        if (slug.isEmpty()) return ""
        return "https://github.com/$slug/releases/latest"
    }

    fun isTrustedGithubUrl(rawUrl: String): Boolean {
        return try {
            val uri = Uri.parse(rawUrl)
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
            val host = uri.host?.lowercase(Locale.US) ?: return false
            scheme == "https" && (
                host == "github.com" ||
                    host.endsWith(".github.com") ||
                    host == "githubusercontent.com" ||
                    host.endsWith(".githubusercontent.com")
                )
        } catch (_: Exception) {
            false
        }
    }

    fun openDirectApkDownload(activity: Activity, rawUrl: String): Boolean {
        if (!isTrustedGithubUrl(rawUrl)) return false
        return try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl)))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun parseReleaseTagMetadata(tagName: String, fallbackText: String = ""): Pair<String, Long?> {
        val combined = "$tagName $fallbackText"
        val verMatch = Regex("\\bv?(\\d+\\.\\d+\\.\\d+)\\b", RegexOption.IGNORE_CASE).find(combined)
        val versionName = verMatch?.groupValues?.get(1) ?: tagName.removePrefix("v").ifBlank { "0.0.0" }
        val codeMatch = Regex("(?:-b|build\\s*#?)(\\d{5,10})\\b", RegexOption.IGNORE_CASE).find(combined)
        val versionCode = codeMatch?.groupValues?.get(1)?.toLongOrNull()
        return versionName to versionCode
    }

    fun compareSemver(a: String, b: String): Int {
        val pa = (Regex("\\d+\\.\\d+\\.\\d+").find(a)?.value ?: "0.0.0")
            .split(".")
            .map { it.toIntOrNull() ?: 0 }
        val pb = (Regex("\\d+\\.\\d+\\.\\d+").find(b)?.value ?: "0.0.0")
            .split(".")
            .map { it.toIntOrNull() ?: 0 }
        for (i in 0 until 3) {
            val d = (pa.getOrElse(i) { 0 }) - (pb.getOrElse(i) { 0 })
            if (d != 0) return if (d > 0) 1 else -1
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
                IllegalArgumentException("Enter a valid GitHub repo in owner/repo format.")
            )
        }

        val apiUrl = "https://api.github.com/repos/$repoSlug/releases/latest"
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "PokeScale-Android")
            }
            val code = conn.responseCode
            if (code == 404) {
                return@withContext Result.failure(
                    IllegalStateException("No public GitHub Release found for $repoSlug — use Direct Download or Releases ↗ if private.")
                )
            }
            if (code !in 200..299) {
                return@withContext Result.failure(
                    IllegalStateException("GitHub returned HTTP $code. You can still use the direct APK link.")
                )
            }

            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tagName = json.optString("tag_name", "").trim()
            val title = json.optString("name", tagName).trim().ifEmpty { tagName }
            val notes = json.optString("body", "").trim()
            val htmlUrl = json.optString("html_url", "").takeIf { isTrustedGithubUrl(it) }
                ?: buildReleasesPageUrl(repoSlug)

            val assets = json.optJSONArray("assets")
            var chosenApkUrl: String? = null
            var chosenApkName: String? = null
            var chosenApkSize = 0L

            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    val dlUrl = asset.optString("browser_download_url", "")
                    if (name.endsWith(".apk", ignoreCase = true) && isTrustedGithubUrl(dlUrl)) {
                        val isCanonical = name.equals("PokeScale.apk", ignoreCase = true)
                        if (chosenApkUrl == null || isCanonical) {
                            chosenApkUrl = dlUrl
                            chosenApkName = name
                            chosenApkSize = asset.optLong("size", 0L)
                            if (isCanonical) break
                        }
                    }
                }
            }

            val finalApkUrl = chosenApkUrl ?: buildDirectLatestApkUrl(repoSlug)
            val finalApkName = chosenApkName ?: "PokeScale.apk"
            val (remoteVerName, remoteVerCode) = parseReleaseTagMetadata(tagName, "$title $finalApkName")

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
                    apkDownloadUrl = finalApkUrl,
                    apkFileName = finalApkName,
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
}
