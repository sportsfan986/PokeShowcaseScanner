package app.pokescale.scanner.platform

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CoroutineScope

/**
 * Google Play Store Edition hooks:
 * - Zero external GitHub APK self-updater code (100% Google Play Device & Network Abuse policy compliant).
 * - 100% Free, Ad-Free, and Zero Tracking (no AdMob, UMP, AD_ID, or Play Billing SDKs).
 */
object DistributionHooks {

    const val FLAVOR_LABEL: String = "Google Play"
    const val IS_PLAY_STORE_BUILD: Boolean = true

    fun onActivityCreated(
        activity: AppCompatActivity,
        onEntitlementChanged: () -> Unit
    ) {
        // Free & ad-free edition: no ad or billing SDK initialization needed
    }

    fun onActivityResumed(
        activity: AppCompatActivity,
        onEntitlementChanged: () -> Unit
    ) {
        // No-op on ad-free Play build
    }

    fun onActivityDestroyed() {
        // No-op on ad-free Play build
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
            text = "PokeScale (Google Play Edition)"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        })

        card.addView(TextView(activity).apply {
            text = "Installed v$installedVersionName · 100% free, ad-free, and offline on your device. Zero ads, zero trackers, and updates managed automatically through Google Play."
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(4), 0, 0)
        })

        return card
    }
}
