package app.orchard.tv

import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import app.orchard.tv.settings.AerialSettings

/** The caller keeps its normal launch path if the firmware rejects custom options. */
internal object WindowMotion {
    fun tryStart(context: Context, intent: Intent, returning: Boolean): Boolean {
        // Keep pre-P package attribution (#590) and Home hold workarounds (#933) intact.
        if (!AerialSettings.pairedMotion || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        return try {
            if (!ValueAnimator.areAnimatorsEnabled() ||
                Settings.Global.getFloat(context.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f) <= 0f
            ) return false
            val options = if (returning) {
                ActivityOptions.makeCustomAnimation(context, R.anim.paired_home_enter, R.anim.paired_app_exit)
            } else {
                ActivityOptions.makeCustomAnimation(context, R.anim.paired_app_enter, R.anim.paired_home_exit)
            }
            context.startActivity(intent, options.toBundle())
            true
        } catch (_: RuntimeException) {
            false
        }
    }
}
