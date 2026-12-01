package com.luxxcas.tickhub.util

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Single shared haptic feedback: MIUI-style short crisp "tick" everywhere. */
object Haptics {
    @Volatile
    var enabled: Boolean = true

    // 进程内缓存（applicationContext）：拨轮等高频 tick 不再每次查系统服务
    @Volatile
    private var cachedVibrator: Vibrator? = null

    private fun vibratorOf(context: Context): Vibrator? {
        cachedVibrator?.let { return it }
        return synchronized(this) {
            cachedVibrator?.let { return@synchronized it }
            val app = context.applicationContext
            val v: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (v != null) cachedVibrator = v
            v
        }
    }

    fun tick(context: Context) {
        if (!enabled) return
        val vibrator = vibratorOf(context) ?: return
        runCatching {
            when {
                // system-defined EFFECT_TICK is the short, crisp "da" click used by MIUI toggles
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ->
                    vibrator.vibrate(VibrationEffect.createOneShot(10, 180))
                else -> @Suppress("DEPRECATION") vibrator.vibrate(10)
            }
        }
    }
}
