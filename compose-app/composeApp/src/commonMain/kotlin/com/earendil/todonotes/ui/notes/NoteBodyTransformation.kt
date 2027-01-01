package com.earendil.todonotes.ui.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.sp
import com.earendil.todonotes.data.richtext.LineStyle
import com.earendil.todonotes.data.richtext.ListType
import com.earendil.todonotes.data.richtext.NoteTextBody

/**
 * Blendet Inline-Stil-Marker (**fett**, *kursiv*, __unterstrichen__) aus
 * und rendert den Stil direkt (bold/italic/underline). Cursor-Positionen
 * werden zwischen sichtbarem und Roh-Text gemappt, sodass der Cursor nie
 * "in" den Markern landet.
 *
 * (Hierher verschoben aus dem Editor, damit [NoteBodyVisualTransformation]
 * ihn verketten kann.)
 */
internal class MarkdownVisualTransformation : VisualTransformation {

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val parsed = NoteTextBody.parseInlineStyles(raw)
        val annotated = buildAnnotatedString {
            parsed.forEach { seg ->
                val style = when (seg.style) {
                    NoteTextBody.InlineStyle.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
                    NoteTextBody.InlineStyle.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
                    NoteTextBody.InlineStyle.UNDERLINE -> SpanStyle(textDecoration = TextDecoration.Underline)
                    null -> SpanStyle()
                }
                append(AnnotatedString(seg.text, style))
            }
        }
        val offsetMapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int =
                NoteTextBody.rawToVisualOffset(raw, offset)
            override fun transformedToOriginal(offset: Int): Int =
                NoteTextBody.visualToRawOffset(raw, offset)
        }
        return TransformedText(annotated, offsetMapping)
    }
}

/** Zeilen-Info für die Präfix-Transformation (siehe [ListPrefixRenderer]). */
internal data class PrefixLineInfo(
    val rawStart: Int,
    /** Zeilen-Länge inkl. `\n` im Roh-Text. */
    val rawLen: Int,
    /** Präfix-Länge im Roh-Text (z.B. 4 für `[ ] `). */
    val rawPrefixLen: Int,
    val transfStart: Int,
    /** Zeilen-Länge inkl. `\n` nach der Präfix-Transformation. */
    val transfLen: Int,
    /** Präfix-Länge nach Transformation (z.B. 2 für `☐ `). */
    val transfPrefixLen: Int,
    /** Transformierter Präfix-String (z.B. `"☐ "`). */
    val transfPrefix: String,
    val type: ListType?,
    val checked: Boolean,
    val style: LineStyle = LineStyle()
)

/**
 * Rendert die Listen-Präfixe des Notiz-Body als hübsche Symbole — NUR für
 * die Anzeige ([VisualTransformation]), der Roh-Text bleibt unverändert:
 *
 *  - `- `    → `• ` (Bullet)
 *  - `[ ] `  → `☐ ` (offene Checkbox)
 *  - `[x] `  → `☑ ` (abhakte Checkbox — Zeile wird gedimmt)
 *  - `N. `   → fortlaufend NEU nummeriert (`1.`, `2.`, … nur Anzeige! der
 *              gespeicherten Nummer bleibt im Roh-Text)
 *  - `→ `    → bleibt (ist schon ein Pfeil)
 *
 * Cursor/Selektion werden über die Offset-Mappings korrekt hin- und
 * zurückgemappt — auch bei Präfixen mit ANDERER Länge (Checkbox 4→2).
 */
internal object ListPrefixRenderer {

    /** Unsichtbarer Platzhalter; der Platz für die Checkbox kommt aus der Einrückung. */
    const val CHECKBOX_GAP = "\u200B"

    /** Zeilen-Zerlegung + transformierte Präfixe. Leerer Text → leere Liste. */
    fun analyze(raw: String): List<PrefixLineInfo> {
        if (raw.isEmpty()) return emptyList()
        val out = mutableListOf<PrefixLineInfo>()
        var rawStart = 0
        var transfStart = 0
        var seq = 0 // fortlaufende Nummer für ORDERED (nur Anzeige)
        while (rawStart < raw.length) {
            val nl = raw.indexOf('\n', rawStart)
            val rawLineEnd = if (nl < 0) raw.length else nl
            val rawNext = if (nl < 0) raw.length else nl + 1
            val line = raw.substring(rawStart, rawLineEnd)
            val type = NoteTextBody.detectListType(line)
            val checked = type == ListType.CHECKBOX && NoteTextBody.isCheckboxChecked(line)
            val content = NoteTextBody.stripPrefix(line)
            val listPrefixLen = line.length - content.length
            // Das Größen-Zeichen wird wie ein Teil des Präfixes ausgeblendet.
            val rawPrefixLen = listPrefixLen + LineStyle.markerLength(content)
            val transfPrefix = when (type) {
                null -> ""
                ListType.BULLET -> "• "
                ListType.CHECKBOX -> CHECKBOX_GAP
                ListType.ARROW -> line.substring(0, listPrefixLen) // "→ " bleibt
                ListType.ORDERED -> {
                    seq += 1
                    "$seq. "
                }
            }
            if (type != ListType.ORDERED) seq = 0
            val rawLen = rawNext - rawStart
            val transfLen = transfPrefix.length + (rawLen - rawPrefixLen)
            out += PrefixLineInfo(
                rawStart = rawStart,
                rawLen = rawLen,
                rawPrefixLen = rawPrefixLen,
                transfStart = transfStart,
                transfLen = transfLen,
                transfPrefixLen = transfPrefix.length,
                transfPrefix = transfPrefix,
                type = type,
                checked = checked,
                style = LineStyle.of(content)
            )
            rawStart = rawNext
            transfStart += transfLen
        }
        return out
    }

    /** Präfix-transformierter Text (Inline-Marker sind NOCH drin — die kommen danach). */
    fun prefixText(raw: String, lines: List<PrefixLineInfo>): String = buildString {
        for (l in lines) {
            append(l.transfPrefix)
            append(raw, l.rawStart + l.rawPrefixLen, l.rawStart + l.rawLen)
        }
    }

    private fun totalTransfLen(lines: List<PrefixLineInfo>): Int =
        lines.last().transfStart + lines.last().transfLen

    /** Letzte Zeile, die bei oder vor [offset] beginnt (Suche durch Halbieren). */
    private inline fun List<PrefixLineInfo>.lastStartingAt(
        offset: Int,
        start: (PrefixLineInfo) -> Int
    ): PrefixLineInfo {
        var low = 0
        var high = lastIndex
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (start(this[middle]) <= offset) low = middle else high = middle - 1
        }
        return this[low]
    }

    /** Roh-Offset → Präfix-transformierter Offset (monoton). */
    fun origToTransf(lines: List<PrefixLineInfo>, rawLen: Int, offset: Int): Int {
        if (lines.isEmpty()) return offset
        val o = offset.coerceIn(0, rawLen)
        val line = lines.lastStartingAt(o) { it.rawStart }
        val rel = (o - line.rawStart).coerceIn(0, line.rawLen)
        return line.transfStart + (
            if (rel <= line.rawPrefixLen) minOf(rel, line.transfPrefixLen)
            else line.transfPrefixLen + rel - line.rawPrefixLen
        )
    }

    /** Präfix-transformierter Offset → Roh-Offset (monoton). */
    fun transfToOrig(lines: List<PrefixLineInfo>, offset: Int): Int {
        if (lines.isEmpty()) return offset
        val o = offset.coerceIn(0, totalTransfLen(lines))
        val line = lines.lastStartingAt(o) { it.transfStart }
        val rel = (o - line.transfStart).coerceIn(0, line.transfLen)
        // Checkbox/Größen-Zeichen: alles davor ist derselbe Ort, nämlich der
        // Textanfang. So landet Tippen/Ziehen nie im unsichtbaren "[ ] ".
        val hidden = line.type == ListType.CHECKBOX || line.style.marker.isNotEmpty()
        if (hidden && rel < line.transfPrefixLen) {
            return line.rawStart + line.rawPrefixLen
        }
        return line.rawStart + (
            if (rel < line.transfPrefixLen) rel
            else line.rawPrefixLen + rel - line.transfPrefixLen
        )
    }
}

/**
 * Komplette Body-Anzeige-Transformation: Listen-Präfixe (☐/•/fortlaufende
 * Nummer) + Inline-Stil-Marker (fett/kursiv/unterstrichen), verkettet.
 *
 * Kette: Roh-Text → (Präfix) → Präfix-Text → (Markdown) → Anzeige.
 * Die Offset-Mappings werden entsprechend komponiert. Gedimmte
 * Checkbox-Zeilen (☑) bekommen ihre Farbe über einen Style-Bereich.
 */
internal class NoteBodyVisualTransformation(
    private val dimColor: Color
) : VisualTransformation {

    private val markdown = MarkdownVisualTransformation()

    private companion object {
        /** Klein, Normal, Groß, Sehr groß. */
        val FONT_SIZES = listOf(13f, 16f, 20f, 26f)
        /** Vielfaches der Schriftgröße je gespeichertem Wert: Eng, Normal, Weit, Locker. */
        val LINE_HEIGHTS = listOf(1.2f, 1.5f, 2.1f, 1.8f)
    }

    // Textfeld, Checkboxen und Cursor fragen nacheinander denselben Text an.
    private var lastInput: AnnotatedString? = null
    private var lastResult: TransformedText? = null

    override fun filter(text: AnnotatedString): TransformedText {
        lastResult?.let { if (text == lastInput) return it }
        return transform(text).also { lastInput = text; lastResult = it }
    }

    private fun transform(text: AnnotatedString): TransformedText {
        val raw = text.text
        val lines = ListPrefixRenderer.analyze(raw)
        // Ohne Präfixe: nur Markdown (wie vor dem Fix).
        if (lines.isEmpty()) return markdown.filter(text)

        val prefixAnnotated = AnnotatedString(ListPrefixRenderer.prefixText(raw, lines))
        val md = markdown.filter(prefixAnnotated)

        // Checkbox-Zeilen: Lücke verbreitern, Folgezeilen einrücken,
        // erledigte Zeilen dimmen. Jede Zeile wird ein eigener Absatz; dafür
        // wird "\n" nur in der ANZEIGE zu einem unsichtbaren Zeichen gleicher
        // Länge (sonst entstünde pro Zeile eine Leerzeile).
        val asParagraphs = lines.any { it.type == ListType.CHECKBOX || it.style.marker.isNotEmpty() }
        val shown = if (!asParagraphs) md.text.text else
            md.text.text.mapIndexed { i, c -> if (c == '\n' && i < md.text.length - 1) '\u200B' else c }
                .joinToString("")
        val builder2 = AnnotatedString.Builder(shown)
        md.text.spanStyles.forEach { builder2.addStyle(it.item, it.start, it.end) }
        var paragraphStart = 0
        for ((index, l) in lines.withIndex()) {
            val s = md.offsetMapping.originalToTransformed(l.transfStart)
            val e = md.offsetMapping.originalToTransformed(l.transfStart + l.transfLen)
            if (l.type == ListType.CHECKBOX) {
                if (l.checked) builder2.addStyle(SpanStyle(color = dimColor), s, e)
            }
            val fontSize = FONT_SIZES[l.style.size]
            if (l.style.size != LineStyle.NORMAL_SIZE && e > s) {
                builder2.addStyle(SpanStyle(fontSize = fontSize.sp), s, e)
            }
            if (asParagraphs) {
                val end = if (index == lines.lastIndex) shown.length else e
                if (end > paragraphStart) {
                    val indent = if (l.type == ListType.CHECKBOX) TextIndent(firstLine = 30.sp, restLine = 30.sp) else TextIndent.None
                    builder2.addStyle(
                        ParagraphStyle(
                            textIndent = indent,
                            // Checkbox-Zeilen nie niedriger als der Kreis, sonst stoßen sie aneinander.
                            lineHeight = maxOf(
                                fontSize * LINE_HEIGHTS[l.style.spacing],
                                if (l.type == ListType.CHECKBOX) 21f else 0f
                            ).sp,
                            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
                        ),
                        paragraphStart, end
                    )
                }
                paragraphStart = end
            }
        }

        val offsetMapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int =
                md.offsetMapping.originalToTransformed(
                    ListPrefixRenderer.origToTransf(lines, raw.length, offset)
                )
            override fun transformedToOriginal(offset: Int): Int =
                ListPrefixRenderer.transfToOrig(
                    lines, md.offsetMapping.transformedToOriginal(offset)
                )
        }
        return TransformedText(builder2.toAnnotatedString(), offsetMapping)
    }

    /** Checkbox-Zeilen mit der Position ihrer Lücke im ANGEZEIGTEN Text. */
    fun checkboxes(raw: String): List<Pair<Int, PrefixLineInfo>> {
        val lines = ListPrefixRenderer.analyze(raw)
        if (lines.isEmpty()) return emptyList()
        val mapping = markdown.filter(AnnotatedString(ListPrefixRenderer.prefixText(raw, lines))).offsetMapping
        return lines.filter { it.type == ListType.CHECKBOX }
            .map { mapping.originalToTransformed(it.transfStart) to it }
    }
}
