package app.pokescale.scanner.platform

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import app.pokescale.scanner.R
import app.pokescale.scanner.billing.ProUnlockStore
import kotlinx.coroutines.CoroutineScope
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.MobileAds
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Google Play Store Edition hooks:
 * - Zero external GitHub APK self-updater code (100% Google Play Device & Network Abuse policy compliant).
 * - Anchored adaptive AdMob banner strictly at the bottom of MainActivity (NEVER in the floating Pokémon GO overlay).
 * - Google UMP GDPR/EEA consent gate before requesting ads + optional Privacy Choices trigger.
 * - Google Play Billing v8 one-time "remove_ads_pro" purchase + Restore Purchase + Play Console Promo Code redemption.
 */
object DistributionHooks {

    const val FLAVOR_LABEL: String = "Google Play"
    const val IS_PLAY_STORE_BUILD: Boolean = true

    private val adsSdkInitialized = AtomicBoolean(false)
    private val umpFlowRequested = AtomicBoolean(false)
    private var activeAdView: AdView? = null
    private var pendingBannerHost: LinearLayout? = null
    private var consentInfoRef: ConsentInformation? = null
    private var billingClient: BillingClient? = null
    private var cachedRemoveAdsProduct: ProductDetails? = null
    private var entitlementCallback: (() -> Unit)? = null

    fun onActivityCreated(
        activity: AppCompatActivity,
        onEntitlementChanged: () -> Unit
    ) {
        entitlementCallback = onEntitlementChanged
        ensureBillingConnected(activity)
    }

    fun onActivityResumed(
        activity: AppCompatActivity,
        onEntitlementChanged: () -> Unit
    ) {
        entitlementCallback = onEntitlementChanged
        refreshOwnedPurchases(activity, silent = true)
    }

    fun onActivityDestroyed() {
        try {
            activeAdView?.destroy()
        } catch (_: Exception) {
        }
        activeAdView = null
        pendingBannerHost = null
        umpFlowRequested.set(false)
        try {
            billingClient?.endConnection()
        } catch (_: Exception) {
        }
        billingClient = null
        cachedRemoveAdsProduct = null
        entitlementCallback = null
    }

    fun attachBottomBannerIfEligible(
        activity: AppCompatActivity,
        bannerHost: LinearLayout
    ) {
        if (ProUnlockStore.isAdFreeUnlocked(activity)) {
            try {
                activeAdView?.destroy()
            } catch (_: Exception) {
            }
            activeAdView = null
            pendingBannerHost = null
            bannerHost.removeAllViews()
            bannerHost.visibility = View.GONE
            return
        }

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
                            if (!ProUnlockStore.isAdFreeUnlocked(activity) && consentInfo.canRequestAds()) {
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
                        if (!ProUnlockStore.isAdFreeUnlocked(activity) && consentInfo.canRequestAds()) {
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
        if (ProUnlockStore.isAdFreeUnlocked(activity)) {
            bannerHost.visibility = View.GONE
            return
        }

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

    private fun productId(activity: AppCompatActivity): String {
        return try {
            activity.getString(R.string.play_remove_ads_product_id).trim().ifEmpty { "remove_ads_pro" }
        } catch (_: Exception) {
            "remove_ads_pro"
        }
    }

    private fun ensureBillingConnected(activity: AppCompatActivity) {
        val existing = billingClient
        if (existing != null && existing.isReady) {
            queryRemoveAdsProduct(activity, existing)
            refreshOwnedPurchases(activity, silent = true)
            return
        }

        val appCtx = activity.applicationContext
        val listener = PurchasesUpdatedListener { billingResult, purchases ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK && purchases != null) {
                for (purchase in purchases) {
                    handlePurchaseRecord(activity, purchase, silent = false)
                }
            } else if (billingResult.responseCode != BillingClient.BillingResponseCode.USER_CANCELED) {
                activity.runOnUiThread {
                    Toast.makeText(
                        activity,
                        billingResult.debugMessage.ifBlank { "Google Play purchase could not be completed." },
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        val client = BillingClient.newBuilder(appCtx)
            .setListener(listener)
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder()
                    .enableOneTimeProducts()
                    .build()
            )
            .enableAutoServiceReconnection()
            .build()
        billingClient = client

        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    queryRemoveAdsProduct(activity, client)
                    refreshOwnedPurchases(activity, silent = true)
                }
            }

            override fun onBillingServiceDisconnected() {
                // Reconnects automatically on next user action or resume
            }
        })
    }

    private fun queryRemoveAdsProduct(activity: AppCompatActivity, client: BillingClient) {
        val sku = productId(activity)
        val productList = listOf(
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(sku)
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
        )
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productList)
            .build()
        client.queryProductDetailsAsync(params) { result, queryProductDetailsResult ->
            val detailsList = queryProductDetailsResult.productDetailsList
            if (result.responseCode == BillingClient.BillingResponseCode.OK && detailsList.isNotEmpty()) {
                cachedRemoveAdsProduct = detailsList.firstOrNull()
                activity.runOnUiThread { entitlementCallback?.invoke() }
            }
        }
    }

    private fun refreshOwnedPurchases(activity: AppCompatActivity, silent: Boolean) {
        val client = billingClient
        if (client == null || !client.isReady) {
            if (!silent) {
                ensureBillingConnected(activity)
                Toast.makeText(activity, "Connecting to Google Play Billing…", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        client.queryPurchasesAsync(params) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                val targetSku = productId(activity)
                val matching = purchases.firstOrNull { p ->
                    p.products.contains(targetSku) && p.purchaseState == Purchase.PurchaseState.PURCHASED
                }
                if (matching != null) {
                    handlePurchaseRecord(activity, matching, silent = silent)
                } else if (!silent) {
                    activity.runOnUiThread {
                        Toast.makeText(
                            activity,
                            "No active Remove Ads purchase found on this Google Play account.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    private fun handlePurchaseRecord(
        activity: AppCompatActivity,
        purchase: Purchase,
        silent: Boolean
    ) {
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) return
        val wasUnlocked = ProUnlockStore.isAdFreeUnlocked(activity)
        ProUnlockStore.setAdFreeUnlocked(activity, true, "play_billing")

        if (!purchase.isAcknowledged) {
            val ackParams = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchase.purchaseToken)
                .build()
            billingClient?.acknowledgePurchase(ackParams) {}
        }

        activity.runOnUiThread {
            if (!silent || !wasUnlocked) {
                Toast.makeText(activity, "Ad-Free Pro unlocked — thank you!", Toast.LENGTH_SHORT).show()
            }
            entitlementCallback?.invoke()
        }
    }

    private fun launchRemoveAdsPurchase(activity: AppCompatActivity) {
        val client = billingClient
        if (client == null || !client.isReady) {
            ensureBillingConnected(activity)
            Toast.makeText(activity, "Connecting to Google Play Store — tap again in a moment.", Toast.LENGTH_SHORT).show()
            return
        }
        val details = cachedRemoveAdsProduct
        if (details == null) {
            queryRemoveAdsProduct(activity, client)
            Toast.makeText(
                activity,
                "Remove Ads product is not published in Play Console yet (${productId(activity)}).",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .build()
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productParams))
            .build()
        client.launchBillingFlow(activity, flowParams)
    }

    private fun dp(activity: AppCompatActivity, v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v.toFloat(),
        activity.resources.displayMetrics
    ).toInt()

    private fun formattedProPrice(): String = cachedRemoveAdsProduct
        ?.oneTimePurchaseOfferDetails
        ?.formattedPrice
        ?.takeIf { it.isNotBlank() }
        ?: "\$1.99"

    /**
     * Play Store Scanner-tab support card shown only until Pro is unlocked.
     */
    fun buildMainPageSupportCard(
        activity: AppCompatActivity,
        onEntitlementChanged: () -> Unit
    ): View? {
        entitlementCallback = onEntitlementChanged
        if (ProUnlockStore.isAdFreeUnlocked(activity)) return null

        val priceLabel = formattedProPrice()
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 16), dp(activity, 16), dp(activity, 16), dp(activity, 16))
            background = GradientDrawable().apply {
                cornerRadius = dp(activity, 16).toFloat()
                setColor(Color.parseColor("#FFFFFF"))
                setStroke(dp(activity, 1), Color.parseColor("#E2E8F0"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(activity, 12)
            }
        }

        card.addView(TextView(activity).apply {
            text = "Remove Ads & Support the Developer"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
        })

        card.addView(TextView(activity).apply {
            text = "The floating HUD over Pokémon GO is always 100% ad-free. Grab a one-time unlock ($priceLabel) to remove the bottom banner here and support ongoing updates."
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(activity, 2).toFloat(), 1.05f)
            setPadding(0, dp(activity, 4), 0, dp(activity, 10))
        })

        card.addView(TextView(activity).apply {
            text = "Remove Ads & Support · $priceLabel"
            setTextColor(Color.parseColor("#020617"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(activity, 44)
            setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10))
            background = GradientDrawable().apply {
                cornerRadius = dp(activity, 10).toFloat()
                setColor(Color.parseColor("#FBBF24"))
            }
            setOnClickListener {
                launchRemoveAdsPurchase(activity)
            }
        })

        card.addView(TextView(activity).apply {
            text = "Already unlocked? Restore Purchase"
            setTextColor(Color.parseColor("#2563EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
            setPadding(0, dp(activity, 8), 0, 0)
            setOnClickListener {
                refreshOwnedPurchases(activity, silent = false)
            }
        })

        return card
    }

    fun buildDistributionSettingsCard(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        installedVersionName: String,
        installedVersionCode: Long,
        onEntitlementChanged: () -> Unit
    ): View {
        entitlementCallback = onEntitlementChanged

        fun dp(v: Int): Int = dp(activity, v)

        val unlocked = ProUnlockStore.isAdFreeUnlocked(activity)
        val priceLabel = formattedProPrice()

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#0F172A"))
                setStroke(dp(1), Color.parseColor(if (unlocked) "#059669" else "#1E293B"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }

        card.addView(TextView(activity).apply {
            text = if (unlocked) "PokeScale Ad-Free Pro Active" else "Remove Banner Ads"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        })

        card.addView(TextView(activity).apply {
            text = if (unlocked) {
                "Banner ads are permanently disabled on this Google Play account. The floating Pokémon GO HUD is always ad-free."
            } else {
                "PokeScale's floating Pokémon GO HUD never displays ads. Unlock Pro once via Google Play to remove the bottom banner inside this companion app and support ongoing development."
            }
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(4), 0, dp(12))
        })

        if (!unlocked) {
            val buyBtn = TextView(activity).apply {
                text = "Unlock Ad-Free Pro · $priceLabel"
                setTextColor(Color.parseColor("#020617"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minHeight = dp(46)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.parseColor("#FBBF24"))
                }
                setOnClickListener {
                    launchRemoveAdsPurchase(activity)
                }
            }
            card.addView(buyBtn)

            val secondaryRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(8)
                }
            }

            val restoreBtn = TextView(activity).apply {
                text = "Restore Purchase"
                setTextColor(Color.parseColor("#E2E8F0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minHeight = dp(44)
                setPadding(dp(10), dp(9), dp(10), dp(9))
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
                setOnClickListener {
                    refreshOwnedPurchases(activity, silent = false)
                }
            }

            val redeemBtn = TextView(activity).apply {
                text = "Redeem Promo Code"
                setTextColor(Color.parseColor("#BAE6FD"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minHeight = dp(44)
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.parseColor("#1E293B"))
                    setStroke(dp(1), Color.parseColor("#334155"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                )
                setOnClickListener {
                    try {
                        activity.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/redeem"))
                        )
                    } catch (_: Exception) {
                    }
                }
            }

            secondaryRow.addView(restoreBtn)
            secondaryRow.addView(redeemBtn)
            card.addView(secondaryRow)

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
                    minHeight = dp(42)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat()
                        setColor(Color.parseColor("#0F172A"))
                        setStroke(dp(1), Color.parseColor("#334155"))
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(8)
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
        }

        return card
    }
}
