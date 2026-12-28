package com.earendil.todonotes.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable

/** Android-actual: System-Dark-Theme wie gehabt. */
@Composable
internal actual fun systemDarkTheme(): Boolean = isSystemInDarkTheme()
