package com.earendil.todonotes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.earendil.todonotes.ui.notes.LiveNoteField
import java.io.File
import kotlin.test.Test

class LivePreviewTest {
    @Test fun render() {
        val out = System.getenv("PREVIEW_PNG") ?: return
        val body = "Ein *kursives* Wort\n*am Anfang* und **fett** und __unter__\n[ ] *kursiv in Checkbox*\nEinkauf\n[ ] Milch\n[x] Brot vom Bäcker\n[ ] Eine sehr lange Zeile, die sicher umbrechen muss, damit man die Einrückung sieht\n[ ] \n\nNormaler Text mit **fett**\n- Punkt\n[ ] Letzte\n"
        val scene = ImageComposeScene(800, 900, Density(2f)) {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
                    LiveNoteField(TextFieldValue(body, TextRange(0)), {}, {}, false, {}, FocusRequester(), {})
                }
            }
        }
        scene.render()
        File(out).writeBytes(scene.render(100_000_000).encodeToData()!!.bytes)
        scene.close()
    }

    /** Zufällige Texte: kein Absturz beim Umformen, Zeichnen und Tippen. */
    @Test fun randomInput() {
        val parts = listOf("\n", "\n", "[ ] ", "[x] ", "- ", "→ ", "3. ", "*", "**", "__", "a", " ", "wort", "[", "]")
        val rnd = kotlin.random.Random(1)
        var text = androidx.compose.runtime.mutableStateOf(TextFieldValue(""))
        val scene = ImageComposeScene(300, 600, Density(1f)) {
            MaterialTheme { LiveNoteField(text.value, {}, {}, false, {}, FocusRequester(), {}) }
        }
        val transformation = com.earendil.todonotes.ui.notes.NoteBodyVisualTransformation(androidx.compose.ui.graphics.Color.Gray)
        repeat(4000) { n ->
            val raw = (0 until rnd.nextInt(14)).joinToString("") { parts.random(rnd) }
            val shown = transformation.filter(androidx.compose.ui.text.AnnotatedString(raw))
            for (i in 0..raw.length) require(shown.offsetMapping.originalToTransformed(i) in 0..shown.text.length) { raw }
            for (i in 0..shown.text.length) require(shown.offsetMapping.transformedToOriginal(i) in 0..raw.length) { raw }
            val cursor = rnd.nextInt(raw.length + 1)
            val old = TextFieldValue(raw, TextRange(cursor))
            val edited = if (cursor > 0 && rnd.nextBoolean()) TextFieldValue(raw.removeRange(cursor - 1, cursor), TextRange(cursor - 1))
                else TextFieldValue(raw.substring(0, cursor) + "\n" + raw.substring(cursor), TextRange(cursor + 1))
            com.earendil.todonotes.ui.notes.LiveEditRules.apply(old, edited)
            if (n % 4 == 0) {
                text.value = old
                scene.render(n * 16_000_000L)
            }
        }
        scene.close()
    }
}
