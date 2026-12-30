package com.earendil.todonotes.ui.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.earendil.todonotes.data.richtext.ListType
import com.earendil.todonotes.data.richtext.NoteTextBody

/**
 * Regeln für den Live-Editor: Das "[ ] " einer Checkbox-Zeile ist unsichtbar
 * (darüber liegt die echte Checkbox) und muss sich deshalb wie EIN Zeichen
 * verhalten. Rein rechnerisch, ohne UI, damit testbar.
 */
internal object LiveEditRules {

    fun apply(old: TextFieldValue, new: TextFieldValue): TextFieldValue =
        if (old.text == new.text) keepCursorOutOfPrefix(old, new)
        else keepCursorOutOfPrefix(old, joinedLines(old, new) ?: newLine(old, new) ?: deletedPrefix(old, new) ?: new)

    /** Ziel für Pfeil-links am Textanfang einer Checkbox-Zeile, sonst null. */
    fun leftOfCheckbox(value: TextFieldValue): Int? {
        if (!value.selection.collapsed) return null
        val cursor = value.selection.min
        val start = lineStart(value.text, cursor)
        val line = lineAt(value.text, start)
        return if (start > 0 && isCheckbox(line) && cursor == start + prefixLength(line)) start - 1 else null
    }

    private fun lineStart(text: String, offset: Int): Int =
        if (offset <= 0) 0 else text.lastIndexOf('\n', offset - 1) + 1

    private fun lineAt(text: String, start: Int): String =
        text.substring(start, text.indexOf('\n', start).let { if (it < 0) text.length else it })

    private fun prefixLength(line: String): Int = line.length - NoteTextBody.stripPrefix(line).length

    private fun isCheckbox(line: String) = NoteTextBody.detectListType(line) == ListType.CHECKBOX

    /** Index des einen Zeichens, das gelöscht wurde, sonst null. */
    private fun removedAt(old: String, new: String, cursor: Int): Int? =
        cursor.takeIf { old.length == new.length + 1 && it in new.indices.first..new.length &&
            old.removeRange(it, it + 1) == new }

    /** Zeilenumbruch vor einer Checkbox gelöscht: das Präfix geht mit. */
    private fun joinedLines(old: TextFieldValue, new: TextFieldValue): TextFieldValue? {
        val at = removedAt(old.text, new.text, new.selection.min) ?: return null
        if (old.text[at] != '\n') return null
        val next = lineAt(old.text, at + 1)
        if (!isCheckbox(next)) return null
        return TextFieldValue(new.text.removeRange(at, at + prefixLength(next)), TextRange(at))
    }

    /** Rücktaste direkt hinter der Checkbox: die ganze Checkbox verschwindet. */
    private fun deletedPrefix(old: TextFieldValue, new: TextFieldValue): TextFieldValue? {
        val at = removedAt(old.text, new.text, new.selection.min) ?: return null
        val start = lineStart(old.text, at)
        val line = lineAt(old.text, start)
        if (!isCheckbox(line) || at != start + prefixLength(line) - 1) return null
        return TextFieldValue(old.text.removeRange(start, start + prefixLength(line)), TextRange(start))
    }

    /** Enter von der Bildschirmtastatur: Liste fortsetzen bzw. verlassen. */
    private fun newLine(old: TextFieldValue, new: TextFieldValue): TextFieldValue? {
        val at = new.selection.min - 1
        if (!new.selection.collapsed || at < 0 || new.text.length != old.text.length + 1) return null
        if (new.text[at] != '\n' || new.text.removeRange(at, at + 1) != old.text) return null
        val start = lineStart(old.text, at)
        val line = lineAt(old.text, start)
        val type = NoteTextBody.detectListType(line) ?: return null
        val prefixLen = prefixLength(line)
        if (at < start + prefixLen) return null
        if (NoteTextBody.stripPrefix(line).isBlank()) {
            return TextFieldValue(old.text.removeRange(start, start + prefixLen), TextRange(start))
        }
        val prefix = when (type) {
            ListType.BULLET -> NoteTextBody.BULLET_PREFIX
            ListType.CHECKBOX -> NoteTextBody.CHECKBOX_OPEN
            ListType.ARROW -> NoteTextBody.ARROW_PREFIX
            ListType.ORDERED -> "${line.substringBefore('.').toInt() + 1}. "
        }
        val text = new.text.substring(0, at + 1) + prefix + new.text.substring(at + 1)
        return TextFieldValue(text, TextRange(at + 1 + prefix.length))
    }

    /** Der Cursor steht nie im unsichtbaren Präfix. */
    private fun keepCursorOutOfPrefix(old: TextFieldValue, new: TextFieldValue): TextFieldValue {
        if (!new.selection.collapsed) return new
        val cursor = new.selection.min
        val start = lineStart(new.text, cursor)
        val line = lineAt(new.text, start)
        if (!isCheckbox(line)) return new
        val contentStart = start + prefixLength(line)
        if (cursor >= contentStart) return new
        // Pfeil-links vom Zeilenanfang: ans Ende der Zeile davor.
        val movedLeft = old.text == new.text && old.selection.collapsed &&
            old.selection.min == contentStart && cursor == contentStart - 1
        val target = if (movedLeft && start > 0) start - 1 else contentStart
        return new.copy(selection = TextRange(target))
    }
}
