package app.pokescale.scanner.billing

import android.content.Context

/**
 * Local entitlement store for the Google Play one-time "Remove Ads" Pro unlock
 * (including Google Play Console Promo Code redemptions).
 */
object ProUnlockStore {
    private const val PREFS_NAME = "pokescale_prefs"
    private const val KEY_AD_FREE_UNLOCKED = "pro_ad_free_unlocked"
    private const val KEY_UNLOCK_SOURCE = "pro_ad_free_source"

    fun isAdFreeUnlocked(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AD_FREE_UNLOCKED, false)
    }

    fun getUnlockSource(context: Context): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_UNLOCK_SOURCE, "")
            .orEmpty()
    }

    fun setAdFreeUnlocked(context: Context, unlocked: Boolean, source: String = "play_billing") {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AD_FREE_UNLOCKED, unlocked)
            .putString(KEY_UNLOCK_SOURCE, if (unlocked) source else "")
            .apply()
    }
}
