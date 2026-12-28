package com.earendil.todonotes.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/**
 * Wasm-actual: prefers-color-scheme direkt über die Browser-Media-Query.
 *
 * [isSystemInDarkTheme] liefert auf Compose-Wasm nicht verlässlich den
 * Browser-/OS-Modus (Nutzer-Report: dunkler Browser, weiße App) — deshalb
 * fragen wir window.matchMedia selbst. Einmal pro Composition reicht;
 * ein Theme-Wechsel des OS während der Session zieht beim nächsten
 * Reload/Recomposition der Root.
 *
 * js()-Form: Block-Body wie BaseUrlHelper (Ausdrucks-Body `= js("return ...")`
 * erzeugt im Import-Object `() => return ...` — ungültiges JS, Webpack-Fail).
 */
@OptIn(kotlin.js.ExperimentalWasmJsInterop::class)
@Composable
internal actual fun systemDarkTheme(): Boolean = remember { jsPrefersDarkScheme() }

@OptIn(kotlin.js.ExperimentalWasmJsInterop::class)
private fun jsPrefersDarkScheme(): Boolean {
    js("return window.matchMedia('(prefers-color-scheme: dark)').matches;")
}
