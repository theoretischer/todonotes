package com.earendil.todonotes.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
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
}
