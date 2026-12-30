package com.earendil.todonotes.ui.notes

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.earendil.todonotes.data.richtext.LineStyle
import com.earendil.todonotes.ui.components.RoundCheckbox
import com.earendil.todonotes.ui.components.UrlMatch
import com.earendil.todonotes.ui.components.appendLinkified
import androidx.compose.ui.text.AnnotatedString
import kotlin.math.roundToInt

/**
 * EIN Textfeld mit echten Checkboxen darüber: Der Roh-Text ("[ ] Milch")
 * bleibt unverändert, angezeigt wird an Stelle des Präfixes eine Lücke, über
 * der die runde Checkbox sitzt.
 */
@Composable
internal fun LiveNoteField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onToggleCheckbox: (lineRawStart: Int) -> Unit,
    focused: Boolean,
    onFocusChanged: (Boolean) -> Unit,
    focusRequester: FocusRequester,
    onTextLayout: (TextLayoutResult) -> Unit,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier
) {
    val dimColor = MaterialTheme.colorScheme.onSurfaceVariant
    val transformation = remember(dimColor) { NoteBodyVisualTransformation(dimColor) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val uriHandler = LocalUriHandler.current
    val current by rememberUpdatedState(value)
    val linkColor = MaterialTheme.colorScheme.primary

    Box(modifier.fillMaxWidth()) {
        BasicTextField(
            value = value,
            onValueChange = { onValueChange(LiveEditRules.apply(current, it)) },
            onTextLayout = { layout = it; onTextLayout(it) },
            visualTransformation = transformation,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .focusRequester(focusRequester)
                .onFocusChanged { onFocusChanged(it.isFocused) }
                .then(fieldModifier)
                .padding(vertical = 6.dp),
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurface
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
        )

        val density = LocalDensity.current
        val topPadding = with(density) { 6.dp.toPx() }

        // Ohne Fokus: Tipp auf einen Link öffnet ihn, sonst Cursor dorthin.
        if (!focused) {
            Box(Modifier.matchParentSize().pointerInput(Unit) {
                detectTapGestures { pos ->
                    val l = layout ?: return@detectTapGestures
                    val shown = l.getOffsetForPosition(pos.copy(y = pos.y - topPadding))
                    val raw = current.text
                    val offset = transformation.filter(AnnotatedString(raw))
                        .offsetMapping.transformedToOriginal(shown)
                    val link = linkAt(raw, offset, linkColor)
                    if (link != null) {
                        uriHandler.openUri(link)
                    } else {
                        onValueChange(LiveEditRules.apply(current, current.copy(selection = TextRange(offset))))
                        focusRequester.requestFocus()
                    }
                }
            })
        }

        val l = layout ?: return@Box
        transformation.checkboxes(value.text).forEachIndexed { index, (shown, line) ->
            if (shown >= l.layoutInput.text.length) return@forEachIndexed
            val row = l.getLineForOffset(shown)
            // Bei kleiner Schrift auch ein kleinerer Kreis.
            val box = if (line.style.size < LineStyle.NORMAL_SIZE) 18.dp else 22.dp
            val boxSize = with(density) { box.toPx() }
            val y = topPadding + (l.getLineTop(row) + l.getLineBottom(row) - boxSize) / 2f
            key(index) {
                RoundCheckbox(
                    checked = line.checked,
                    size = box,
                    onCheckedChange = { onToggleCheckbox(line.rawStart) },
                    modifier = Modifier
                        .offset { IntOffset(0, y.roundToInt()) }
                        .size(box)
                )
            }
        }
    }
}

/** URL an der Roh-Position [offset], sonst null. */
private fun linkAt(text: String, offset: Int, color: androidx.compose.ui.graphics.Color): String? {
    var found: String? = null
    AnnotatedString.Builder().appendLinkified(text, color) { match: UrlMatch ->
        if (offset >= match.range.first && offset < match.range.first + match.url.length) found = match.url
    }
    return found
}
