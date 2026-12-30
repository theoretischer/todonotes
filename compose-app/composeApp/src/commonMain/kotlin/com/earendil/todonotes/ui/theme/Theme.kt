package com.earendil.todonotes.ui.theme

import androidx.compose.runtime.Composable
import dev.theoretischer.style.StyleTheme

/**
 * Farben, Schrift und Rundungen kommen aus dem gemeinsamen Modul compose-style,
 * das sich ToDoNotes mit hermes-assistant teilt. Hier steht nur, was ToDoNotes eigen ist.
 */

/** M15: System-Dark-Theme erkennen — expect/actual, weil
 *  isSystemInDarkTheme auf Wasm nicht zuverlässig den Browser-Modus
 *  wiedergibt (dort: prefers-color-scheme-Media-Query direkt fragen). */
@Composable
internal expect fun systemDarkTheme(): Boolean

@Composable
fun TodoNotesTheme(darkTheme: Boolean = systemDarkTheme(), content: @Composable () -> Unit) =
    StyleTheme(darkTheme, content)

/** Gefüllte Felder ohne Strich, für alle Eingaben der App. */
@Composable
fun filledTextFieldColors() = dev.theoretischer.style.filledTextFieldColors()
