package com.earendil.todonotes.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.earendil.todonotes.data.richtext.LineStyle
import com.earendil.todonotes.data.richtext.NoteTextBody
import com.earendil.todonotes.ui.notes.LiveEditRules
import com.earendil.todonotes.ui.notes.NoteBodyVisualTransformation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LiveEditRulesTest {
    private fun v(s: String): TextFieldValue =
        TextFieldValue(s.replace("|", ""), TextRange(s.indexOf('|')))

    private fun check(old: String, new: String, expected: String) {
        val r = LiveEditRules.apply(v(old), v(new))
        assertEquals(expected, r.text.substring(0, r.selection.min) + "|" + r.text.substring(r.selection.min))
    }

    @Test fun enterContinues() = check("[x] a|", "[x] a\n|", "[x] a\n[ ] |")
    @Test fun enterSplits() = check("[ ] ab|cd", "[ ] ab\n|cd", "[ ] ab\n[ ] |cd")
    @Test fun enterOnEmptyLeavesList() = check("[ ] a\n[ ] |", "[ ] a\n[ ] \n|", "[ ] a\n|")
    @Test fun enterNumbered() = check("2. a|", "2. a\n|", "2. a\n3. |")
    @Test fun enterPlain() = check("a|", "a\n|", "a\n|")
    @Test fun backspaceRemovesBox() = check("[ ] |Milch", "[ ]|Milch", "|Milch")
    @Test fun backspaceInText() = check("[ ] Mi|", "[ ] M|", "[ ] M|")
    @Test fun joiningLinesDropsPrefix() = check("a\n|[ ] b", "a|[ ] b", "a|b")
    @Test fun cursorSkipsPrefix() = check("x\n[ ] a|", "x\n|[ ] a", "x\n[ ] |a")
    @Test fun arrowLeftGoesUp() = check("x\n[ ] |a", "x\n[ ]| a", "x|\n[ ] a")

    @Test fun leftKeyTarget() {
        assertEquals(1, LiveEditRules.leftOfCheckbox(v("x\n[ ] |a")))
        assertEquals(null, LiveEditRules.leftOfCheckbox(v("x\n[ ] a|")))
    }

    /** Kein Punkt der Anzeige führt in das unsichtbare "[ ] ". */
    @Test fun touchNeverHitsPrefix() {
        val raw = "ab\n[ ] cd\n[x] \nef"
        val shown = NoteBodyVisualTransformation(Color.Gray).filter(AnnotatedString(raw))
        for (i in 0..shown.text.length) {
            val offset = shown.offsetMapping.transformedToOriginal(i)
            assertTrue(offset !in 3..6 && offset !in 10..13, "$i -> $offset")
        }
    }

    @Test fun sizeForSelectedLines() = assertEquals(
        "a\n[ ] ⟨g2⟩b\n⟨g2⟩c\nd",
        LineStyle.apply("a\n[ ] b\nc\nd", 6, 9, 2, null).first
    )
    @Test fun sizeMovesCursorBehindMarker() {
        val (text, start, _) = LineStyle.apply("ab", 0, 0, 3, 2)
        assertEquals("⟨g3z2⟩ab", text)
        assertEquals(6, start)
    }
    @Test fun normalRemovesMarker() =
        assertEquals(Triple("abc", 2, 2), LineStyle.apply("⟨g2⟩abc", 6, 6, 1, 1))
    @Test fun enterKeepsSize() = check("⟨g2⟩ab|", "⟨g2⟩ab\n|", "⟨g2⟩ab\n⟨g2⟩|")
    @Test fun enterKeepsSizeInList() = check("[ ] ⟨g0⟩a|", "[ ] ⟨g0⟩a\n|", "[ ] ⟨g0⟩a\n[ ] ⟨g0⟩|")
    @Test fun emptySizedItemLeavesList() = check("[ ] ⟨g2⟩|", "[ ] ⟨g2⟩\n|", "⟨g2⟩|")
    @Test fun backspaceJoinsSizedLine() = check("a\n⟨g2⟩|b", "a\n⟨g2|b", "a|b")
    @Test fun backspaceKeepsSizeOfCheckbox() = check("[ ] ⟨g2⟩|b", "[ ] ⟨g2|b", "⟨g2⟩|b")
    @Test fun looseSpacingIsRecognised() = assertEquals(LineStyle(spacing = 3), LineStyle.of("⟨z3⟩a"))
    @Test fun markerIsNotTakenForOldFormat() =
        assertEquals("⟨g2⟩a", NoteTextBody.migrateFromBlocks("⟨g2⟩a"))
}
