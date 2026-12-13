package app.pokescale.scanner.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Exported BroadcastReceiver for Tasker / automation apps.
 *
 * - `STOP_OVERLAY` (or `TOGGLE_OVERLAY` while running) stops the floating HUD silently with zero UI flash.
 * - `START_OVERLAY` (or `TOGGLE_OVERLAY` while stopped) launches [OverlayControlActivity] to request
 *   MediaProjection consent and start the floating HUD.
 */
class OverlayControlReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val shouldStop = when (action) {
            PokeScaleOverlayService.ACTION_STOP -> true
            PokeScaleOverlayService.ACTION_TOGGLE -> PokeScaleOverlayService.isRunning
            PokeScaleOverlayService.ACTION_START -> false
            else -> return
        }

        if (shouldStop) {
            PokeScaleOverlayService.stopRunningOverlay(context)
            return
        }

        if (PokeScaleOverlayService.isRunning) {
            return
        }

        val launchIntent = Intent(context, OverlayControlActivity::class.java).apply {
            this.action = PokeScaleOverlayService.ACTION_START
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        try {
            context.startActivity(launchIntent)
        } catch (_: Exception) {
        }
    }
}
