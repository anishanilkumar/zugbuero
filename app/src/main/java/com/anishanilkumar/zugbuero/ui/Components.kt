package com.anishanilkumar.zugbuero.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role as A11yRole
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** A raised panel with two engraved corner brackets: brackets, not boxes. */
fun Modifier.instrument(p: Palette, lit: Boolean = false): Modifier = this
    .background(if (lit) p.panelLit else p.panel)
    .drawBehind {
        val r = Dim.rule.toPx()
        val b = Dim.bracket.toPx()
        val half = r / 2
        // Top-left
        drawLine(p.engrave, Offset(0f, half), Offset(b, half), r)
        drawLine(p.engrave, Offset(half, 0f), Offset(half, b), r)
        // Bottom-right
        drawLine(p.engrave, Offset(size.width - b, size.height - half), Offset(size.width, size.height - half), r)
        drawLine(p.engrave, Offset(size.width - half, size.height - b), Offset(size.width - half, size.height), r)
    }

/** An engraved rule above a list item. */
fun Modifier.ruleAbove(color: Color): Modifier = drawBehind {
    val r = Dim.rule.toPx()
    drawLine(color, Offset(0f, r / 2), Offset(size.width, r / 2), r)
}

fun Modifier.ruleBelow(color: Color, width: Dp = Dim.rule): Modifier = drawBehind {
    val r = width.toPx()
    drawLine(color, Offset(0f, size.height - r / 2), Offset(size.width, size.height - r / 2), r)
}

/** A verdict's 6px edge in its semantic colour. */
fun Modifier.edge(color: Color): Modifier = drawBehind {
    drawRect(color, size = Size(6.dp.toPx(), size.height))
}

enum class BtnKind { Default, Primary, Quiet, Danger, Add, Warm }

@Composable
fun Btn(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: BtnKind = BtnKind.Default,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    textColor: Color? = null,
    minHeight: Dp = 48.dp,
    /** A second, rarer action behind the same button. */
    onLongClick: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val (fill, border, fg) = when (kind) {
        BtnKind.Primary -> Triple(if (pressed) p.ink else p.arc, if (pressed) p.ink else p.arc, p.ground)
        BtnKind.Danger -> Triple(if (pressed) p.engrave else Color.Transparent, p.alert, p.alert)
        BtnKind.Warm -> Triple(if (pressed) p.engrave else Color.Transparent, p.gold, p.gold)
        BtnKind.Quiet -> Triple(if (pressed) p.engrave else Color.Transparent, p.engrave, p.inkDim)
        BtnKind.Add -> Triple(if (pressed) p.engrave else Color.Transparent, p.engrave, p.arc)
        BtnKind.Default -> Triple(if (pressed) p.engrave else Color.Transparent, p.engrave, p.ink)
    }
    val shape = RoundedCornerShape(Dim.radius)
    Row(
        modifier
            .alpha(if (enabled) 1f else 0.35f)
            .defaultMinSize(minHeight = minHeight)
            .background(fill, shape)
            .then(
                if (kind == BtnKind.Add) Modifier.dashedBorder(border)
                else Modifier.border(BorderStroke(Dim.rule, border), shape)
            )
            .combinedClickable(interaction, indication = null, enabled = enabled, role = A11yRole.Button,
                onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(20.dp), tint = textColor ?: fg)
            Spacer(Modifier.width(8.dp))
        }
        Text(text.uppercase(), style = Type.control, color = textColor ?: fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun Modifier.dashedBorder(color: Color) = drawBehind {
    val r = Dim.rule.toPx()
    drawRect(color, topLeft = Offset(r / 2, r / 2), size = Size(size.width - r, size.height - r),
        style = Stroke(r, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))))
}

/** A text action with no border: mono, arc, a full-height touch target. */
@Composable
fun LinkBtn(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color? = null) {
    Box(
        modifier.heightIn(min = 44.dp).clickable(role = A11yRole.Button, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text.uppercase(), style = Type.stamp, color = color ?: LocalPalette.current.arc)
    }
}

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color? = null) {
    Text(text.uppercase(), modifier, style = Type.label, color = color ?: LocalPalette.current.arcDim)
}

@Composable
fun Stamp(text: String, modifier: Modifier = Modifier, color: Color? = null, upper: Boolean = false, maxLines: Int = 1) {
    Text(if (upper) text.uppercase() else text, modifier, style = Type.stamp, color = color ?: LocalPalette.current.inkDim,
        maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** Help under a heading: a sentence, so ink-dim body, never a label. */
@Composable
fun Help(text: String, modifier: Modifier = Modifier, color: Color? = null) {
    Text(text, modifier, style = Type.small, color = color ?: LocalPalette.current.inkDim)
}

/** A labelled input: ground or panel fill, engraved 2px border, arc-dim when focused. */
@Composable
fun Field(
    label: String?,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    minLines: Int = 1,
    singleLine: Boolean = minLines == 1,
    keyboard: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences,
    onPanel: Boolean = false,
    /** With this, the keyboard's action key is Search, and runs it. */
    onSearch: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label != null) Stamp(label, upper = true)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            textStyle = Type.body.copy(color = p.ink),
            cursorBrush = SolidColor(p.arc),
            minLines = minLines,
            singleLine = singleLine,
            interactionSource = interaction,
            keyboardOptions = KeyboardOptions(
                capitalization = capitalization, keyboardType = keyboard,
                imeAction = if (onSearch != null) androidx.compose.ui.text.input.ImeAction.Search else androidx.compose.ui.text.input.ImeAction.Default,
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onSearch?.invoke() }),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .background(if (onPanel) p.ground else p.panel)
                .border(Dim.rule, if (focused) p.arcDim else p.engrave)
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .semantics { if (label == null && placeholder.isNotEmpty()) contentDescription = placeholder },
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) Text(placeholder, style = Type.body, color = p.slate, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
    }
}

/** Status: a square dot carries the state, the text says it. */
@Composable
fun StatusPill(text: String, dot: Color?, textColor: Color? = null, blink: Boolean = false, onClick: (() -> Unit)?) {
    val p = LocalPalette.current
    val alpha = if (blink) blinkAlpha() else 1f
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .then(if (onClick != null) Modifier.clickable(role = A11yRole.Button, onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            Box(Modifier.size(8.dp).alpha(alpha).background(dot))
            Spacer(Modifier.width(8.dp))
        }
        Text(text.uppercase(), style = Type.stamp, color = textColor ?: p.inkDim, maxLines = 1)
    }
}

/** A mechanical blink, steps(2): on or off, never a smooth pulse. */
@Composable
fun blinkAlpha(): Float {
    val t = rememberInfiniteTransition(label = "blink")
    val v by t.animateFloat(
        initialValue = 1f, targetValue = 0.2f,
        animationSpec = infiniteRepeatable(
            keyframes {
                durationMillis = 900
                1f at 0
                1f at 449
                0.2f at 450
                0.2f at 899
            }
        ),
        label = "blink",
    )
    return v
}

@Composable
fun RowScope.Grow() = Spacer(Modifier.weight(1f))

@Composable
fun Gap(height: Dp = Dim.gap) = Spacer(Modifier.height(height))

/** "‹ All recipes": the way back, mono and quiet. */
@Composable
fun BackLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.heightIn(min = 44.dp).clickable(role = A11yRole.Button, onClick = onClick), contentAlignment = Alignment.CenterStart) {
        Text("‹ ${text.uppercase()}", style = Type.stamp, color = LocalPalette.current.inkDim)
    }
}

/** Says what is empty, with at most one action. */
@Composable
fun Empty(title: String, detail: String? = null, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = Dim.pad), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Label(title, color = p.slate)
        if (detail != null) Text(detail, style = Type.body, color = p.inkDim, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 320.dp))
        action?.invoke()
    }
}

/** An engraved square; when on, an inset solid arc square fills it. No check glyph. */
@Composable
fun TickBox(on: Boolean, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(modifier.size(22.dp).border(Dim.rule, p.arcDim), contentAlignment = Alignment.Center) {
        if (on) Box(Modifier.size(10.dp).background(p.arc))
    }
}

/** An outlined mono toggle; filled when on. */
@Composable
fun Chip(text: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, tone: Color? = null) {
    val p = LocalPalette.current
    val c = tone ?: p.arc
    Box(
        modifier
            .heightIn(min = 44.dp)
            .background(if (on) c else Color.Transparent, RoundedCornerShape(Dim.radius))
            .border(BorderStroke(Dim.rule, if (on) c else p.engrave), RoundedCornerShape(Dim.radius))
            .clickable(role = A11yRole.Checkbox, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text.uppercase(), style = Type.stamp, color = if (on) p.ground else p.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** An engrave-bordered group: minus, a mono label, plus. */
@Composable
fun Stepper(label: String, onLess: () -> Unit, onMore: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(modifier.border(Dim.rule, p.engrave), verticalAlignment = Alignment.CenterVertically) {
        StepperKey("−", "Fewer", onLess)
        Text(label.uppercase(), Modifier.padding(horizontal = 8.dp), style = Type.stamp, color = p.ink)
        StepperKey("+", "More", onMore)
    }
}

@Composable
private fun StepperKey(glyph: String, says: String, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clickable(role = A11yRole.Button, onClick = onClick).semantics { contentDescription = says },
        contentAlignment = Alignment.Center) {
        Text(glyph, style = TextStyle(fontFamily = PlexMono, fontSize = 22.sp), color = LocalPalette.current.arc)
    }
}

/** A small 44px square key for row tools: move up, move down, unlink. */
@Composable
fun Key(glyph: String, says: String, onClick: () -> Unit, color: Color? = null) {
    val p = LocalPalette.current
    Box(Modifier.size(44.dp).border(Dim.rule, p.engrave).clickable(role = A11yRole.Button, onClick = onClick).semantics { contentDescription = says },
        contentAlignment = Alignment.Center) {
        Text(glyph, style = TextStyle(fontFamily = PlexMono, fontSize = 18.sp), color = color ?: p.ink)
    }
}

/** An instrument panel with a label: one thing the screen does. */
@Composable
fun Section(title: String, modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth().instrument(p).padding(Dim.pad), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Label(title)
        content()
    }
}

/** A sentence in the warm colour: something refused or failed. Tapping clears it. */
@Composable
fun Problem(text: String?, onClear: () -> Unit = {}) {
    if (text == null) return
    val p = LocalPalette.current
    Text(
        text,
        Modifier.fillMaxWidth().background(p.panel).clickable(onClick = onClear).border(Dim.rule, p.gold).padding(12.dp),
        style = Type.small, color = p.gold,
    )
}

/** The bottom of a scrolling screen leaves room for the system bar and a thumb. */
@Composable
fun End() = Gap(48.dp)
