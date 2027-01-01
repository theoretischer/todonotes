package com.earendil.todonotes.data.richtext

/**
 * Schriftgröße und Zeilenabstand EINER Zeile, gespeichert als unsichtbares
 * Zeichen am Anfang des Zeileninhalts, hinter dem Listen-Präfix:
 * "[ ] ⟨g2z0⟩Milch". Normal/Normal wird nicht gespeichert.
 *
 * Absichtlich NICHT mit "{" oder "[" beginnend: das hielte
 * [NoteTextBody.migrateFromBlocks] für altes JSON.
 */
data class LineStyle(val size: Int = NORMAL_SIZE, val spacing: Int = NORMAL_SPACING) {

    val marker: String
        get() {
            val g = if (size != NORMAL_SIZE) "g$size" else ""
            val z = if (spacing != NORMAL_SPACING) "z$spacing" else ""
            return if (g.isEmpty() && z.isEmpty()) "" else "⟨$g$z⟩"
        }

    companion object {
        const val NORMAL_SIZE = 1
        const val NORMAL_SPACING = 1
        private val MARKER = Regex("^⟨(?:g([023]))?(?:z([023]))?⟩")
        private val ANYWHERE = Regex("⟨(?:g[023])?(?:z[023])?⟩")

        /** Länge des Zeichens am Anfang von [content] (0 = keins). */
        fun markerLength(content: String): Int = find(content)?.value?.length ?: 0

        private fun find(content: String): MatchResult? =
            if (content.startsWith('⟨')) MARKER.find(content) else null

        fun of(content: String): LineStyle {
            val m = find(content) ?: return LineStyle()
            return LineStyle(
                m.groupValues[1].toIntOrNull() ?: NORMAL_SIZE,
                m.groupValues[2].toIntOrNull() ?: NORMAL_SPACING
            )
        }

        fun remove(text: String): String = text.replace(ANYWHERE, "")

        /** Listen-Präfix plus Größen-Zeichen einer Zeile. */
        fun prefixLength(line: String): Int {
            val content = NoteTextBody.stripPrefix(line)
            return line.length - content.length + markerLength(content)
        }

        /**
         * Setzt Größe und/oder Abstand für alle Zeilen, die die Auswahl
         * [start]..[end] berührt. Liefert Text und verschobene Auswahl.
         */
        fun apply(text: String, start: Int, end: Int, size: Int?, spacing: Int?): Triple<String, Int, Int> {
            val out = StringBuilder()
            var newStart = start
            var newEnd = end
            var lineStart = 0
            val lines = text.split("\n")
            for ((index, line) in lines.withIndex()) {
                val lineEnd = lineStart + line.length
                if (lineEnd >= start && (lineStart < end || lineStart <= start)) {
                    val content = NoteTextBody.stripPrefix(line)
                    val listLength = line.length - content.length
                    val oldLength = markerLength(content)
                    val old = of(content)
                    val marker = LineStyle(size ?: old.size, spacing ?: old.spacing).marker
                    val at = lineStart + listLength
                    // Position im ALTEN Text in die neue Zeile übertragen.
                    fun move(pos: Int, current: Int): Int = when {
                        pos < at -> current
                        pos <= at + oldLength -> current - (pos - at) + marker.length
                        else -> current + marker.length - oldLength
                    }
                    if (start >= lineStart) newStart = move(start, newStart)
                    if (end >= lineStart) newEnd = move(end, newEnd)
                    out.append(line, 0, listLength).append(marker).append(content.substring(oldLength))
                } else {
                    out.append(line)
                }
                if (index < lines.lastIndex) out.append('\n')
                lineStart = lineEnd + 1
            }
            return Triple(out.toString(), newStart, newEnd)
        }
    }
}
