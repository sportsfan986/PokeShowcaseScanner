package app.pokescale.scanner

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.webkit.JavascriptInterface
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import app.pokescale.scanner.engine.ShowcaseEngine
import app.pokescale.scanner.overlay.PokeScaleOverlayService
import app.pokescale.scanner.paste.PokeScalePasteAccessibilityService

/**
 * Native PokeScale Launcher Activity + Optional Hybrid WebView Bridge (`window.PokeScaleAndroid`).
 *
 * Provides 1-tap permission setup for:
 * 1. `SYSTEM_ALERT_WINDOW` ("Display over other apps" floating HUD bubble)
 * 2. `AccessibilityService` ("PokeScale Real-Time Nickname Auto-Paste" inside Pokémon GO)
 * 3. `MediaProjection` ("Start Real-Time Floating Scanner" -> launches Pokémon GO)
 */
class MainActivity : AppCompatActivity() {

    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvAccessibilityStatus: TextView
    private lateinit var btnStartStopOverlay: TextView
    private lateinit var tvNamingPreview: TextView

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val serviceIntent = Intent(this, PokeScaleOverlayService::class.java).apply {
                action = PokeScaleOverlayService.ACTION_START
                putExtra(PokeScaleOverlayService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(PokeScaleOverlayService.EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            refreshStatusLabels()
            launchPokemonGoIfInstalled()
        } else {
            Toast.makeText(this, "Screen capture permission cancelled", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val catalog = ShowcaseEngine.loadSpeciesCatalog(this)

        val rootScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#F6F7F9"))
            isFillViewport = true
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }

        val title = TextView(this).apply {
            text = "PokeScale Native Overlay"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subtitle = TextView(this).apply {
            text = "100% offline ML Kit OCR + IV bar scanner + real-time Pokémon GO auto-paste (${catalog.size} species loaded)."
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(4), 0, dp(18))
        }
        container.addView(title)
        container.addView(subtitle)

        // Step 1 Card: Display Over Other Apps
        val step1Card = createCardLayout()
        tvOverlayStatus = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val btnGrantOverlay = createActionButton("1. Grant Floating Overlay Permission", "#1E293B") {
            openOverlayPermissionSettings()
        }
        step1Card.addView(tvOverlayStatus)
        step1Card.addView(btnGrantOverlay)
        container.addView(step1Card)

        // Step 2 Card: Real-Time Auto-Paste Accessibility Service
        val step2Card = createCardLayout()
        tvAccessibilityStatus = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val step2Hint = TextView(this).apply {
            text = "Automatically fills X####Name into Pokémon GO's nickname box the instant you tap the rename pencil."
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(4), 0, dp(10))
        }
        val btnEnableA11y = createActionButton("2. Enable Real-Time Auto-Paste (Accessibility)", "#1E293B") {
            openAccessibilitySettings()
        }
        step2Card.addView(tvAccessibilityStatus)
        step2Card.addView(step2Hint)
        step2Card.addView(btnEnableA11y)
        container.addView(step2Card)

        // Step 3 Primary Launch Button: Start Real-Time Scanner + Switch to Pokémon GO
        btnStartStopOverlay = createActionButton("Start Real-Time Scanner & Open Pokémon GO", "#2563EB") {
            if (PokeScaleOverlayService.isRunning) {
                stopOverlayService()
            } else {
                requestAndStartOverlay()
            }
        }
        container.addView(btnStartStopOverlay)

        // Native Naming Convention Card (XXL Symbol Selector + Live Preview)
        val namingCard = createCardLayout().apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
        }
        val namingTitle = TextView(this).apply {
            text = "XXL Nickname Symbol (12-char limit)"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        tvNamingPreview = TextView(this).apply {
            setTextColor(Color.parseColor("#2563EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(6), 0, dp(10))
        }
        val symbolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val symbols = listOf("X", "♛", "★", "▲", "Ω")
        for (sym in symbols) {
            val chip = TextView(this).apply {
                text = sym
                setTextColor(Color.parseColor("#0F172A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.parseColor("#F1F5F9"))
                    setStroke(dp(1), Color.parseColor("#CBD5E1"))
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener {
                    saveXxlSymbolPreference(sym)
                    refreshNamingPreview()
                }
            }
            symbolRow.addView(chip)
        }
        namingCard.addView(namingTitle)
        namingCard.addView(tvNamingPreview)
        namingCard.addView(symbolRow)
        container.addView(namingCard)

        rootScroll.addView(container)
        setContentView(rootScroll)
        refreshStatusLabels()
        refreshNamingPreview()
    }

    private fun saveXxlSymbolPreference(symbol: String) {
        val safeSym = symbol.replace("\\", "\\\\").replace("\"", "\\\"")
        val json = """{"maxLength":12,"scoreDigits":4,"order":"symbol-score-name","separator":"","lettersOnly":true,"nameCase":"title","symbols":{"XXL":"$safeSym","XL":"","Normal":"","XS":"","XXS":""}}"""
        getSharedPreferences("pokescale_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("naming_config_json", json)
            .apply()
    }

    private fun refreshNamingPreview() {
        val prefs = ShowcaseEngine.loadNamingPreferences(this)
        val sample = ShowcaseEngine.formatShowcaseNickname("Jigglypuff", "XXL", 1008, prefs)
        tvNamingPreview.text = "Preview: $sample (${sample.length}/12)"
    }

    override fun onResume() {
        super.onResume()
        refreshStatusLabels()
        refreshNamingPreview()
    }

    private fun requestAndStartOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "Enable 'Display over other apps' for PokeScale first",
                Toast.LENGTH_LONG
            ).show()
            openOverlayPermissionSettings()
            return
        }
        val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mpManager.createScreenCaptureIntent())
    }

    private fun stopOverlayService() {
        val stopIntent = Intent(this, PokeScaleOverlayService::class.java).apply {
            action = PokeScaleOverlayService.ACTION_STOP
        }
        startService(stopIntent)
        refreshStatusLabels()
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun isAccessibilityPasteEnabled(): Boolean {
        if (PokeScalePasteAccessibilityService.instance != null) return true
        val expected = "$packageName/${PokeScalePasteAccessibilityService::class.java.canonicalName}"
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return enabledServices.contains(expected, ignoreCase = true)
    }

    private fun launchPokemonGoIfInstalled() {
        val launchIntent = packageManager.getLaunchIntentForPackage("com.nianticlabs.pokemongo")
        if (launchIntent != null) {
            startActivity(launchIntent)
        }
    }

    private fun refreshStatusLabels() {
        val overlayOk = Settings.canDrawOverlays(this)
        tvOverlayStatus.text = if (overlayOk) {
            "Floating HUD Permission: Granted ✓"
        } else {
            "Floating HUD Permission: Required"
        }
        tvOverlayStatus.setTextColor(
            Color.parseColor(if (overlayOk) "#059669" else "#B45309")
        )

        val a11yOk = isAccessibilityPasteEnabled()
        tvAccessibilityStatus.text = if (a11yOk) {
            "Real-Time Auto-Paste Service: Enabled ✓"
        } else {
            "Real-Time Auto-Paste Service: Optional (Clipboard auto-copy always active)"
        }
        tvAccessibilityStatus.setTextColor(
            Color.parseColor(if (a11yOk) "#059669" else "#475569")
        )

        val running = PokeScaleOverlayService.isRunning
        btnStartStopOverlay.text = if (running) {
            "Stop Real-Time Floating Scanner"
        } else {
            "Start Real-Time Scanner & Open Pokémon GO"
        }
        btnStartStopOverlay.background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(Color.parseColor(if (running) "#DC2626" else "#2563EB"))
        }
    }

    private fun createCardLayout(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.WHITE)
                setStroke(dp(1), Color.parseColor("#E2E8F0"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }

    private fun createActionButton(
        label: String,
        hexColor: String,
        onClick: () -> Unit
    ): TextView =
        TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(13), dp(16), dp(13))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor(hexColor))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
            setOnClickListener { onClick() }
        }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    inner class PokeScaleJsBridge {
        @JavascriptInterface
        fun isNativeApk(): Boolean = true

        @JavascriptInterface
        fun hasOverlayPermission(): Boolean = Settings.canDrawOverlays(this@MainActivity)

        @JavascriptInterface
        fun isAccessibilityPasteEnabled(): Boolean = this@MainActivity.isAccessibilityPasteEnabled()

        @JavascriptInterface
        fun isOverlayRunning(): Boolean = PokeScaleOverlayService.isRunning

        @JavascriptInterface
        fun openOverlaySettings() {
            runOnUiThread { openOverlayPermissionSettings() }
        }

        @JavascriptInterface
        fun openAccessibilitySettings() {
            runOnUiThread { this@MainActivity.openAccessibilitySettings() }
        }

        @JavascriptInterface
        fun syncNamingConfig(json: String) {
            getSharedPreferences("pokescale_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString("naming_config_json", json)
                .apply()
        }

        @JavascriptInterface
        fun startRealtimeOverlay() {
            runOnUiThread { requestAndStartOverlay() }
        }

        @JavascriptInterface
        fun stopRealtimeOverlay() {
            runOnUiThread { stopOverlayService() }
        }
    }
}
