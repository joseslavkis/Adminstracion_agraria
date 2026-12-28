@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.core.designsystem

import android.animation.ValueAnimator
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

@Composable
fun rememberAgroReduceMotion(): Boolean {
    val context = LocalContext.current
    val animatorScale =
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    return animatorScale == 0f || !ValueAnimator.areAnimatorsEnabled()
}
