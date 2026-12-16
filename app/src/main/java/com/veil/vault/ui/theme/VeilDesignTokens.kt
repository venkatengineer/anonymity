package com.veil.vault.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

object VeilSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
}

object VeilRadius {
    val sm = 10.dp
    val md = 14.dp
    val lg = 18.dp
    val xl = 24.dp
}

object VeilMotion {
    const val KEY_PRESS_MS = 65
    const val PIN_DOT_MS = 95
    const val FAST_MS = 140
    const val NAV_MS = 200
    val StandardEasing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    fun isReducedMotion(context: Context): Boolean {
        return runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
}

val VeilShapes = Shapes(
    small = RoundedCornerShape(VeilRadius.sm),
    medium = RoundedCornerShape(VeilRadius.md),
    large = RoundedCornerShape(VeilRadius.lg)
)
