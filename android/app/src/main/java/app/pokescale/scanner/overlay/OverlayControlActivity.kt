package app.pokescale.scanner.overlay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * Transparent trampoline Activity for Tasker / automation intents and deep links
 * (`START_OVERLAY`, `STOP_OVERLAY`, `TOGGLE_OVERLAY`, and `pokescale://overlay/{start|stop|toggle}`).
 *
 * Requests the required Android MediaProjection consent prompt directly without opening MainActivity,
 * and finishes immediately without animations once handled.
 */
class OverlayControlActivity : ComponentActivity() {

    private var awaitingProjectionResult: Boolean = false

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        awaitingProjectionResult = false
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val serviceIntent = Intent(this, PokeScaleOverlayService::class.java).apply {
                action = PokeScaleOverlayService.ACTION_START
                putExtra(PokeScaleOverlayService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(PokeScaleOverlayService.EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
        }
        finishSilently()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            handleControlIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleControlIntent(intent)
    }

    private fun resolveCommand(intent: Intent?): String? {
        val action = intent?.action
        when (action) {
            PokeScaleOverlayService.ACTION_START,
            PokeScaleOverlayService.ACTION_STOP,
            PokeScaleOverlayService.ACTION_TOGGLE -> return action
        }

        val data = intent?.data ?: return null
        if (data.scheme.equals("pokescale", ignoreCase = true) &&
            data.host.equals("overlay", ignoreCase = true)
        ) {
            val seg = data.pathSegments.firstOrNull()?.lowercase()?.trim()
                ?: data.lastPathSegment?.lowercase()?.trim()
            return when (seg) {
                "start" -> PokeScaleOverlayService.ACTION_START
                "stop" -> PokeScaleOverlayService.ACTION_STOP
                "toggle" -> PokeScaleOverlayService.ACTION_TOGGLE
                else -> null
            }
        }
        return null
    }

    private fun handleControlIntent(intent: Intent?) {
        val command = resolveCommand(intent)
        val effectiveCommand = when (command) {
            PokeScaleOverlayService.ACTION_TOGGLE -> {
                if (PokeScaleOverlayService.isRunning) {
                    PokeScaleOverlayService.ACTION_STOP
                } else {
                    PokeScaleOverlayService.ACTION_START
                }
            }
            PokeScaleOverlayService.ACTION_START,
            PokeScaleOverlayService.ACTION_STOP -> command
            else -> {
                finishSilently()
                return
            }
        }

        if (effectiveCommand == PokeScaleOverlayService.ACTION_STOP) {
            PokeScaleOverlayService.stopRunningOverlay(this)
            finishSilently()
            return
        }

        // ACTION_START
        if (PokeScaleOverlayService.isRunning) {
            finishSilently()
            return
        }
        if (awaitingProjectionResult) {
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "Enable 'Display over other apps' for PokeScale first",
                Toast.LENGTH_LONG
            ).show()
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (_: Exception) {
            }
            finishSilently()
            return
        }

        try {
            val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            awaitingProjectionResult = true
            mediaProjectionLauncher.launch(mpManager.createScreenCaptureIntent())
        } catch (_: Exception) {
            awaitingProjectionResult = false
            finishSilently()
        }
    }

    @Suppress("DEPRECATION")
    private fun finishSilently() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            overridePendingTransition(0, 0)
        }
    }
}
