package com.earendil.todonotes

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import dev.theoretischer.style.BlurBehindDialogs
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.earendil.todonotes.data.sync.SyncPrefs
import com.earendil.todonotes.ui.theme.TodoNotesTheme
import com.earendil.todonotes.ui.theme.systemDarkTheme

/**
 * App-Einstiegspunkt (M7b — echtes UI).
 *
 * Empfängt den [AppContainer] (Service-Locator) vom plattformspezifischen
 * Entry-Point und reicht ihn an [TodoNotesApp] weiter.
 *
 * M15: Das Theme wird HIER aufgelöst — client-lokale Präferenz
 * (SyncPrefs.themePref: system/hell/dunkel, nicht pro Account, nicht
 * gesynct). Grund: prefers-color-scheme/isSystemInDarkTheme liefert je
 * nach Browser/OS unterschiedliche Werte (Nutzer-Report: dunkles System,
 * weiße Web-App) — der Schalter in den Einstellungen entscheidet
 * deterministisch. State hier oben, damit ein Wechsel die GESAMTE
 * Composition neu themed (App-Knoten ist die Wurzel).
 */
@Composable
fun App(container: AppContainer) {
    var themePref by remember { mutableStateOf(container.syncPrefs.themePref) }

    val dark = when (themePref) {
        SyncPrefs.THEME_LIGHT -> false
        SyncPrefs.THEME_DARK -> true
        else -> systemDarkTheme()
    }

    TodoNotesTheme(darkTheme = dark) {
        // Wie in hermes-assistant: Solange ein Fenster offen ist, verschwimmt alles dahinter.
        BlurBehindDialogs {
            // Surface setzt die Schriftfarbe: sonst steht Text im dunklen Design schwarz auf schwarz.
            Surface(color = MaterialTheme.colorScheme.background) {
                TodoNotesApp(
                    container = container,
                    themePref = themePref,
                    onThemePrefChange = {
                        container.syncPrefs.themePref = it
                        themePref = it
                    }
                )
            }
        }
    }
}
