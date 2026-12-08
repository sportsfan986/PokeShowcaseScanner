package app.pokescale.scanner.platform

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import app.pokescale.scanner.update.GithubApkUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * GitHub Ad-Free Edition hooks:
 * - Zero AdMob SDKs, zero banner ads, zero Play Billing prompts.
 * - Provides an optional on-demand GitHub Releases update checker inside the Settings tab.
 */
object DistributionHooks {

    const val FLAVOR_LABEL: String = "GitHub Ad-Free"
    const val IS_PLAY_STORE_BUILD: Boolean = false

    fun onActivityCreated(
        activity: AppCompatActivity,
        onEntitlementChanged: () -> Unit
    ) {
        // Ad-free open build: no billing or ad SDK initialization needed
    }

    fun onActivityResumed(
        activity: AppCompatActivity,
        onEntitlementChanged: () -> Unit
    ) {
        // No-op on GitHub Ad-Free build
    }

    fun onActivityDestroyed() {
        // No-op on GitHub Ad-Free build
    }

    fun attachBottomBannerIfEligible(
        activity: AppCompatActivity,
        bannerHost: LinearLayout
    ) {
        bannerHost.removeAllViews()
        bannerHost.visibility = View.GONE
    }

    fun buildMainPageSupportCard(
        activity: AppCompatActivity,
        onEntitlementChanged: () -> Unit
    ): View? = null

    fun buildDistributionSettingsCard(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        installedVersionName: String,
        installedVersionCode: Long,
        onEntitlementChanged: () -> Unit
    ): View {
        fun dp(v: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            v.toFloat(),
            activity.resources.displayMetrics
        ).toInt()

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#0F172A"))
                setStroke(dp(1), Color.parseColor("#1E293B"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }

        card.addView(TextView(activity).apply {
            text = "App Updates (GitHub Ad-Free Edition)"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        })

        card.addView(TextView(activity).apply {
            text = "Installed v$installedVersionName · Checks GitHub Releases on demand without background permissions."
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(4), 0, dp(10))
        })

        val initialSlug = GithubApkUpdater.getEffectiveRepo(activity)
        var resolvedDownloadUrl = GithubApkUpdater.buildDirectLatestApkUrl(initialSlug)

        val statusText = TextView(activity).apply {
            text = if (initialSlug.isNotEmpty()) {
                "Repository: $initialSlug"
            } else {
                "Enter your GitHub repository (owner/repo) below to check releases."
            }
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(10))
        }
        card.addView(statusText)

        val repoEditorWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (initialSlug.isEmpty()) View.VISIBLE else View.GONE
        }

        val repoInput = EditText(activity).apply {
            setText(initialSlug)
            hint = "owner/repo (e.g. sportsfan986/PokeShowcaseScanner)"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#020617"))
                setStroke(dp(1), Color.parseColor("#334155"))
            }
        }
        repoEditorWrap.addView(repoInput)
        card.addView(repoEditorWrap)

        val buttonRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

        val checkBtn = TextView(activity).apply {
            text = "Check Release"
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#1E293B"))
                setStroke(dp(1), Color.parseColor("#334155"))
            }
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                marginEnd = dp(8)
            }
        }

        val downloadBtn = TextView(activity).apply {
            text = "Download APK"
            setTextColor(Color.parseColor("#020617"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#38BDF8"))
            }
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }

        checkBtn.setOnClickListener {
            val savedSlug = GithubApkUpdater.saveRepoOverride(activity, repoInput.text.toString())
            val effectiveSlug = savedSlug.ifEmpty { GithubApkUpdater.getEffectiveRepo(activity) }
            if (effectiveSlug.isEmpty()) {
                repoEditorWrap.visibility = View.VISIBLE
                statusText.text = "Enter a valid owner/repo slug first."
                statusText.setTextColor(Color.parseColor("#FCA5A5"))
                return@setOnClickListener
            }
            repoInput.setText(effectiveSlug)
            resolvedDownloadUrl = GithubApkUpdater.buildDirectLatestApkUrl(effectiveSlug)
            statusText.text = "Checking GitHub Releases for $effectiveSlug…"
            statusText.setTextColor(Color.parseColor("#94A3B8"))
            scope.launch {
                val result = GithubApkUpdater.checkLatestRelease(
                    repoSlugInput = effectiveSlug,
                    installedVersionName = installedVersionName,
                    installedVersionCode = installedVersionCode
                )
                result.fold(
                    onSuccess = { info ->
                        resolvedDownloadUrl = info.apkDownloadUrl
                        if (info.isUpdateAvailable) {
                            statusText.text = "Update available: ${info.tagName} (tap Download APK to update in-place)."
                            statusText.setTextColor(Color.parseColor("#6EE7B7"))
                        } else {
                            statusText.text = "Up to date on v$installedVersionName (latest release: ${info.tagName})."
                            statusText.setTextColor(Color.parseColor("#CBD5E1"))
                        }
                    },
                    onFailure = { err ->
                        statusText.text = err.message ?: "Could not reach GitHub Releases."
                        statusText.setTextColor(Color.parseColor("#FCD34D"))
                    }
                )
            }
        }

        downloadBtn.setOnClickListener {
            val savedSlug = GithubApkUpdater.saveRepoOverride(activity, repoInput.text.toString())
            val effectiveSlug = savedSlug.ifEmpty { GithubApkUpdater.getEffectiveRepo(activity) }
            val url = resolvedDownloadUrl.ifEmpty {
                GithubApkUpdater.buildDirectLatestApkUrl(effectiveSlug)
            }
            if (url.isEmpty()) {
                repoEditorWrap.visibility = View.VISIBLE
                statusText.text = "Set your GitHub owner/repo slug before downloading."
                statusText.setTextColor(Color.parseColor("#FCA5A5"))
            } else {
                GithubApkUpdater.openDirectApkDownload(activity, url)
            }
        }

        buttonRow.addView(checkBtn)
        buttonRow.addView(downloadBtn)
        card.addView(buttonRow)

        if (initialSlug.isNotEmpty()) {
            card.addView(TextView(activity).apply {
                text = "Change GitHub repository"
                setTextColor(Color.parseColor("#38BDF8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(0, dp(10), 0, 0)
                setOnClickListener {
                    repoEditorWrap.visibility =
                        if (repoEditorWrap.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                }
            })
        }

        return card
    }
}
