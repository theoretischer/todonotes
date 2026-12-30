package com.earendil.todonotes.ui

import com.earendil.todonotes.data.richtext.NoteTextBody
import com.earendil.todonotes.data.richtext.NoteTextBody.InlineStyle
import kotlin.test.Test
import kotlin.test.assertEquals

class InlineItalicTest {
    private fun italic(text: String) = NoteTextBody.parseInlineStyles(text)
        .filter { it.style == InlineStyle.ITALIC }.map { it.text }

    @Test fun italicBesideBold() =
        assertEquals(listOf("eins", "zwei"), italic("*eins* **fett** *zwei*"))
    @Test fun italicAfterBoldLine() = assertEquals(listOf("b"), italic("**a**\n*b*"))
    @Test fun looseStarIsText() = assertEquals(listOf("x"), italic("2 * 3 und *x*"))
    @Test fun spaceStaysOutside() =
        assertEquals("*ab* c", NoteTextBody.toggleInlineStyle("ab c", 0, 3, InlineStyle.ITALIC).first)
}
