package com.mehedee.myra.tv.ui.shell

import androidx.compose.runtime.staticCompositionLocalOf

/** Debug builds only: switches between the sample library and the real one. */
class DemoMode(val enabled: Boolean, val toggle: () -> Unit)

val LocalDemoMode = staticCompositionLocalOf<DemoMode?> { null }
