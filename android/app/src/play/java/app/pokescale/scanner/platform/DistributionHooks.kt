package app.pokescale.scanner.platform

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import app.pokescale.scanner.R
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.MobileAds
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.CoroutineScope
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Google Play Store Edition hooks:
 * - Zero external GitHub APK self-updater code (100% Google Play Device & Network Abuse policy compliant).
 * - Ad-supported free distribution: anchored adaptive AdMob banner strictly at the bottom of MainActivity
 *   (NEVER in the floating Pokémon GO overlay).
 * - Google UMP GDPR/EEA consent gate before requesting ads + optional Privacy Choices trigger.
 */
object DistributionHooks {

    const val FLAVOR_LABEL: String = "Google Play"
    const val IS_PLAY_STORE_BUILD: Boolean = true

    private val adsSdkInitialized = AtomicBoolean(false)
    private val umpFlowRequested = AtomicBoolean(false)
    private var activeAdView: AdView? = null
    private var pendingBannerHost: LinearLayout? = null
    private var consentInfoRef: ConsentInformation? = null
    private var entitlementCallback: (() -> Unit)? = null

    fun onActivityCreated(
        activity: AppCompatActivity,
        onEntitlementChanged: () -> Unit
    ) {
        entitlementCallback = onEntitlementChanged
    }

    fun onActivityResumed(
        activity: AppCompatActivity,
        onEntitlementChanged: () -> Unit
    ) {
        entitlementCallback = onEntitlementChanged
    }

    fun onActivityDestroyed() {
        try {
            activeAdView?.destroy()
        } catch (_: Exception) {
        }
        activeAdView = null
        pendingBannerHost = null
        umpFlowRequested.set(false)
        entitlementCallback = null
    }

    fun attachBottomBannerIfEligible(
        activity: AppCompatActivity,
        bannerHost: LinearLayout
    ) {
        val unitId = try {
            activity.getString(R.string.admob_banner_unit_id).trim()
        } catch (_: Exception) {
            ""
        }
        if (unitId.isEmpty()) {
            bannerHost.visibility = View.GONE
            return
        }

        pendingBannerHost = bannerHost
        val consentInfo = UserMessagingPlatform.getConsentInformation(activity)
        consentInfoRef = consentInfo

        if (consentInfo.canRequestAds()) {
            loadBannerNow(activity, bannerHost, unitId)
        } else {
            bannerHost.visibility = View.GONE
        }

        if (umpFlowRequested.compareAndSet(false, true)) {
            val params = ConsentRequestParameters.Builder().build()
            consentInfo.requestConsentInfoUpdate(
                activity,
                params,
                {
                    if (activity.isFinishing || activity.isDestroyed) return@requestConsentInfoUpdate
                    UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { _ ->
                        if (activity.isFinishing || activity.isDestroyed) return@loadAndShowConsentFormIfRequired
                        activity.runOnUiThread {
                            if (consentInfo.canRequestAds()) {
                                pendingBannerHost?.let { host ->
                                    loadBannerNow(activity, host, unitId)
                                }
                            }
                            entitlementCallback?.invoke()
                        }
                    }
                },
                { _ ->
                    if (activity.isFinishing || activity.isDestroyed) return@requestConsentInfoUpdate
                    activity.runOnUiThread {
                        if (consentInfo.canRequestAds()) {
                            pendingBannerHost?.let { host ->
                                loadBannerNow(activity, host, unitId)
                            }
                        }
                    }
                }
            )
        }
    }

    private fun loadBannerNow(
        activity: AppCompatActivity,
        bannerHost: LinearLayout,
        unitId: String
    ) {
        if (adsSdkInitialized.compareAndSet(false, true)) {
            try {
                MobileAds.initialize(activity) {}
            } catch (_: Exception) {
            }
        }

        if (activeAdView != null && activeAdView?.parent === bannerHost) {
            bannerHost.visibility = View.VISIBLE
            return
        }

        try {
            activeAdView?.destroy()
        } catch (_: Exception) {
        }
        bannerHost.removeAllViews()

        val displayMetrics = activity.resources.displayMetrics
        val adWidthDp = (displayMetrics.widthPixels / displayMetrics.density).toInt().coerceAtLeast(320)
        val adView = AdView(activity).apply {
            adUnitId = unitId
            setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, adWidthDp))
        }
        activeAdView = adView
        bannerHost.addView(adView)
        bannerHost.visibility = View.VISIBLE
        try {
            adView.loadAd(AdRequest.Builder().build())
        } catch (_: Exception) {
            bannerHost.visibility = View.GONE
        }
    }

    private fun dp(activity: AppCompatActivity, v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v.toFloat(),
        activity.resources.displayMetrics
    ).toInt()

    /**
     * Ad-supported free Play build: no separate Scanner-tab purchase card.
     */
    fun buildMainPageSupportCard(
        activity: AppCompatActivity,
        onEntitlementChanged: () -> Unit
    ): View? {
        entitlementCallback = onEntitlementChanged
        return null
    }

    fun buildDistributionSettingsCard(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        installedVersionName: String,
        installedVersionCode: Long,
        onEntitlementChanged: () -> Unit
    ): View {
        entitlementCallback = onEntitlementChanged

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 16), dp(activity, 16), dp(activity, 16), dp(activity, 16))
            background = GradientDrawable().apply {
                cornerRadius = dp(activity, 16).toFloat()
                setColor(Color.parseColor("#0F172A"))
                setStroke(dp(activity, 1), Color.parseColor("#1E293B"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(activity, 12)
            }
        }

        card.addView(TextView(activity).apply {
            text = "PokeScale (Google Play Edition)"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        })

        card.addView(TextView(activity).apply {
            text = "Installed v$installedVersionName · 100% free & offline. The floating Pokémon GO HUD never displays ads — only a single bottom banner appears inside this companion app to support ongoing updates."
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(activity, 4), 0, dp(activity, 4))
        })

        val privacyRequired =
            consentInfoRef?.privacyOptionsRequirementStatus ==
                ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
        if (privacyRequired) {
            val privacyBtn = TextView(activity).apply {
                text = "Manage Ad Privacy Choices"
                setTextColor(Color.parseColor("#CBD5E1"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minHeight = dp(activity, 42)
                setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(activity, 10).toFloat()
                    setColor(Color.parseColor("#0F172A"))
                    setStroke(dp(activity, 1), Color.parseColor("#334155"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(activity, 10)
                }
                setOnClickListener {
                    UserMessagingPlatform.showPrivacyOptionsForm(activity) { formError ->
                        if (formError != null) {
                            Toast.makeText(
                                activity,
                                formError.message.ifBlank { "Unable to open privacy choices right now." },
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            entitlementCallback?.invoke()
                        }
                    }
                }
            }
            card.addView(privacyBtn)
        }

        return card
    }
}
