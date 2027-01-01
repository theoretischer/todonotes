package com.earendil.todonotes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import com.earendil.todonotes.ui.notes.NoteBodyVisualTransformation
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.measureTime

class LongNoteTest {

    /**
     * Der Editor fragt beim Zeichnen sehr viele Positionen ab. Durchsucht jede
     * Abfrage den ganzen Text, steht der Browser bei langen Notizen sekundenlang.
     */
    @Test
    fun asking_every_position_of_a_long_note_is_quick() {
        val text = (0 until 500).joinToString("\n") {
            (if (it % 3 == 0) "" else "[ ] ") + "Eintrag Nummer $it" + if (it % 10 == 0) " **wichtig**" else ""
        }
        val took = measureTime {
            val shown = NoteBodyVisualTransformation(Color.Gray).filter(AnnotatedString(text))
            for (i in 0..text.length) shown.offsetMapping.originalToTransformed(i)
            for (i in 0..shown.text.length) shown.offsetMapping.transformedToOriginal(i)
        }
        assertTrue(took.inWholeMilliseconds < 2_000, "dauerte $took")
    }
}
