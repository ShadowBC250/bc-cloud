package com.drdisagree.teledrive.presentation.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/** Warning orange and done green that keep their contrast on the dark theme's surfaces too. */
object StatusColors {
    private val WARN_LIGHT = Color(0xFFB45F00)
    private val WARN_DARK = Color(0xFFFFB25C)
    private val OK_LIGHT = Color(0xFF0C7A43)
    private val OK_DARK = Color(0xFF6FD39A)

    val warn: Color
        @Composable @ReadOnlyComposable
        get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) WARN_DARK else WARN_LIGHT

    val ok: Color
        @Composable @ReadOnlyComposable
        get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) OK_DARK else OK_LIGHT
}
