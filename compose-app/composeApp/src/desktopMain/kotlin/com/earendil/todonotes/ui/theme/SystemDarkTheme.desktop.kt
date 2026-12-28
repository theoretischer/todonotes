package com.earendil.todonotes.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable

/** Desktop-actual: System-Dark-Theme wie gehabt (JVM liest das OS-Theme). */
@Composable
internal actual fun systemDarkTheme(): Boolean = isSystemInDarkTheme()
