package com.avoenix.app.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.avoenix.app.R

/**
 * A full-width pill selector with a sliding highlight. Unlike the Material segmented button it never clips a long
 * label: every option gets an equal share of the width and the text stays on one line.
 */
@Composable
fun PillTabs(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    BoxWithConstraints(
        modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(23.dp))
            .background(cs.surfaceContainerHigh).padding(4.dp)
    ) {
        val cell = maxWidth / options.size
        val x by animateDpAsState(cell * selected, tween(240), label = "pillX")
        Box(Modifier.offset(x = x).width(cell).fillMaxHeight().clip(RoundedCornerShape(19.dp)).background(cs.primary))
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, label ->
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(19.dp)).clickable(role = Role.Tab) { onSelect(i) },
                    Alignment.Center
                ) {
                    Text(
                        label, maxLines = 1, style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (i == selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (i == selected) cs.onPrimary else cs.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * A slider with a plain rounded track and a round thumb that grows a halo while you drag it.
 * [onStart] fires when a touch begins (the studio uses it to switch the live preview to what you are editing).
 */
@Composable
fun AvSlider(
    value: Float, range: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier, label: String = "",
    onStart: (() -> Unit)? = null, onFinished: (() -> Unit)? = null, onChange: (Float) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val thumbR = with(density) { 11.dp.toPx() }
    var widthPx by remember { mutableFloatStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }
    val onChangeNow by rememberUpdatedState(onChange)
    val onStartNow by rememberUpdatedState(onStart)
    val onFinishedNow by rememberUpdatedState(onFinished)
    val span = (range.endInclusive - range.start).coerceAtLeast(0.0001f)
    val frac = ((value - range.start) / span).coerceIn(0f, 1f)
    val halo by animateFloatAsState(if (dragging) 1f else 0f, tween(160), label = "halo")
    val trackColor = cs.onSurface.copy(alpha = 0.16f)
    val fillColor = cs.primary
    val knobColor = cs.onPrimary

    fun toValue(x: Float): Float {
        val usable = (widthPx - 2 * thumbR).coerceAtLeast(1f)
        return range.start + ((x - thumbR) / usable).coerceIn(0f, 1f) * span
    }

    Canvas(
        modifier.fillMaxWidth().height(40.dp)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .pointerInput(Unit) {
                detectTapGestures { o -> onStartNow?.invoke(); onChangeNow(toValue(o.x)); onFinishedNow?.invoke() }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> dragging = true; onStartNow?.invoke(); onChangeNow(toValue(o.x)) },
                    onDragEnd = { dragging = false; onFinishedNow?.invoke() },
                    onDragCancel = { dragging = false; onFinishedNow?.invoke() },
                    onHorizontalDrag = { change, _ -> change.consume(); onChangeNow(toValue(change.position.x)) }
                )
            }
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(range.start, range.endInclusive), range)
                setProgress { v -> onChangeNow(v.coerceIn(range.start, range.endInclusive)); true }
            }
    ) {
        val cy = size.height / 2f
        val trackH = 8.dp.toPx()
        val usable = size.width - 2 * thumbR
        val tx = thumbR + frac * usable
        val corner = CornerRadius(trackH / 2f, trackH / 2f)
        drawRoundRect(trackColor, Offset(0f, cy - trackH / 2f), Size(size.width, trackH), corner)
        drawRoundRect(fillColor, Offset(0f, cy - trackH / 2f), Size(tx, trackH), corner)
        if (halo > 0.01f) drawCircle(fillColor.copy(alpha = 0.22f * halo), thumbR * (1.4f + 0.6f * halo), Offset(tx, cy))
        drawCircle(fillColor, thumbR, Offset(tx, cy))
        drawCircle(knobColor, thumbR * 0.36f, Offset(tx, cy))
    }
}

/** A labelled slider row: the name on the left, the current value in a small chip on the right. */
@Composable
fun StudioSliderRow(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, valueText: String,
    onStart: (() -> Unit)? = null, onFinished: (() -> Unit)? = null, onChange: (Float) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Box(Modifier.clip(CircleShape).background(cs.primary.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 3.dp)) {
            Text(valueText, style = MaterialTheme.typography.labelMedium, color = cs.primary)
        }
    }
    AvSlider(
        value, range, Modifier.padding(horizontal = 16.dp).padding(bottom = 4.dp), label = label,
        onStart = onStart, onFinished = onFinished, onChange = onChange
    )
}

/** Avo, the mascot, bobbing gently next to a speech bubble that explains whatever is on screen. */
@Composable
fun AvoSays(text: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val transition = rememberInfiniteTransition(label = "avo")
    val bob by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bob"
    )
    Row(modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.Bottom) {
        Image(
            painterResource(R.drawable.avo_mascot), null,
            Modifier.height(88.dp).aspectRatio(429f / 560f).graphicsLayer { translationY = -5.dp.toPx() * bob }
        )
        Spacer(Modifier.width(10.dp))
        Surface(
            Modifier.weight(1f).padding(bottom = 12.dp).heightIn(min = 58.dp),
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 4.dp),
            color = cs.surfaceContainerHigh, border = BorderStroke(1.dp, cs.outline)
        ) {
            Box(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), Alignment.CenterStart) {
                Crossfade(text, label = "avoText") { t ->
                    Text(t, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                }
            }
        }
    }
}

/**
 * Shows [content] one frame after it first appears. Heavy screens use this so the tap that opened them (the bottom
 * bar highlight, the ripple) is drawn straight away instead of waiting for the whole screen to be built.
 */
@Composable
fun AfterFirstFrame(content: @Composable () -> Unit) {
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withFrameNanos { }; ready = true }
    if (ready) content()
}
