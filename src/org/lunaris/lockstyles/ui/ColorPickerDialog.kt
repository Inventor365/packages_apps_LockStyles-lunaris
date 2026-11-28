package org.lunaris.lockstyles.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import org.lunaris.lockstyles.R

@Composable
fun ColorPickerDialog(initialColor: Int, onDismiss: () -> Unit, allowOpacity: Boolean = true,
        onColorSelected: (Int) -> Unit) {
    fun formatHex(color: Int) = if (allowOpacity) "%08X".format(color)
        else "%06X".format(color and 0xFFFFFF)
    var hex by rememberSaveable { mutableStateOf(formatHex(initialColor)) }
    val initialHsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initialColor, it) } }
    var hue by rememberSaveable { mutableStateOf(initialHsv[0]) }
    var saturation by rememberSaveable { mutableStateOf(initialHsv[1]) }
    var brightness by rememberSaveable { mutableStateOf(initialHsv[2]) }
    var opacity by rememberSaveable {
        mutableStateOf(if (allowOpacity) android.graphics.Color.alpha(initialColor) / 255f else 1f)
    }
    val selected = Color.hsv(hue, saturation, brightness, opacity)
    val parsed = hex.takeIf { it.length == 6 || (allowOpacity && it.length == 8) }?.toLongOrNull(16)?.let {
        if (hex.length == 6) it.toInt() or 0xFF000000.toInt() else it.toInt()
    }
    fun updateHex() {
        hex = formatHex(Color.hsv(hue, saturation, brightness, opacity).toArgb())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(stringResource(R.string.custom_color), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.fillMaxWidth().height(48.dp)
                    .background(selected, MaterialTheme.shapes.large))
                ColorWheel(hue, saturation, brightness) { h, s ->
                    hue = h
                    saturation = s
                    updateHex()
                }
                ColorSlider(stringResource(R.string.color_picker_hue), hue, 0f..360f) {
                    hue = it.coerceAtMost(359.99f)
                    updateHex()
                }
                ColorSlider(stringResource(R.string.color_picker_saturation), saturation) {
                    saturation = it
                    updateHex()
                }
                ColorSlider(stringResource(R.string.color_picker_brightness), brightness) {
                    brightness = it
                    updateHex()
                }
                if (allowOpacity) {
                    ColorSlider(stringResource(R.string.gallery_clock_opacity), opacity) {
                        opacity = it
                        updateHex()
                    }
                }
                OutlinedTextField(value = hex, onValueChange = { text ->
                    hex = text.removePrefix("#").uppercase()
                        .filter { it in "0123456789ABCDEF" }.take(if (allowOpacity) 8 else 6)
                    if (hex.length == 6 || hex.length == 8) {
                        val color = (if (hex.length == 6) "FF$hex" else hex).toLong(16).toInt()
                        val hsv = FloatArray(3)
                        android.graphics.Color.colorToHSV(color, hsv)
                        hue = hsv[0]
                        saturation = hsv[1]
                        brightness = hsv[2]
                        opacity = android.graphics.Color.alpha(color) / 255f
                    }
                }, label = { Text(stringResource(if (allowOpacity) R.string.gallery_clock_colour_hex
                    else R.string.wallpaper_colour_hex)) },
                    prefix = { Text("#") }, singleLine = true, isError = parsed == null,
                    modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            ExpressiveButton(stringResource(R.string.apply_change), enabled = parsed != null,
                onClick = { parsed?.let(onColorSelected) })
        },
        dismissButton = {
            ExpressiveButton(stringResource(android.R.string.cancel), onClick = onDismiss, primary = false)
        },
    )
}

@Composable
private fun ColorSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float> = 0f..1f,
        onChange: (Float) -> Unit) {
    val isHue = range.endInclusive == 360f
    Column {
        Text(if (isHue) "$label: ${value.roundToInt()}°"
            else "$label: ${(value * 100).roundToInt()}%",
            style = MaterialTheme.typography.labelMedium)
        AdjustableSlider(value, onChange, label,
            valueRange = if (isHue) range.start..359.99f else range,
            increment = if (isHue) 1f else 0.01f,
            sliderModifier = Modifier.semantics { contentDescription = label })
    }
}

@Composable
private fun ColorWheel(hue: Float, saturation: Float, brightness: Float,
        onChange: (Float, Float) -> Unit) {
    val change by rememberUpdatedState(onChange)
    val description = stringResource(R.string.color_picker_wheel)
    Canvas(Modifier.fillMaxWidth().aspectRatio(1f).padding(10.dp)
        .semantics { contentDescription = description }
        .pointerInput(Unit) {
            fun pick(position: Offset) {
                val radius = minOf(size.width, size.height) / 2f
                val offset = position - Offset(size.width / 2f, size.height / 2f)
                change(((atan2(offset.y, offset.x) * 180f / PI.toFloat()) + 360f) % 360f,
                    (hypot(offset.x, offset.y) / radius).coerceIn(0f, 1f))
            }
            detectTapGestures { pick(it) }
        }.pointerInput(Unit) {
            fun pick(position: Offset) {
                val radius = minOf(size.width, size.height) / 2f
                val offset = position - Offset(size.width / 2f, size.height / 2f)
                change(((atan2(offset.y, offset.x) * 180f / PI.toFloat()) + 360f) % 360f,
                    (hypot(offset.x, offset.y) / radius).coerceIn(0f, 1f))
            }
            detectDragGestures(onDragStart = { pick(it) }) { event, _ ->
                event.consume()
                pick(event.position)
            }
        }) {
        val radius = minOf(size.width, size.height) / 2f
        drawCircle(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green,
            Color.Cyan, Color.Blue, Color.Magenta, Color.Red)))
        drawCircle(Brush.radialGradient(listOf(Color.White, Color.Transparent), radius = radius))
        drawCircle(Color.Black.copy(alpha = 1f - brightness))
        val angle = hue * PI.toFloat() / 180f
        val marker = center + Offset(cos(angle), sin(angle)) * (radius * saturation)
        drawCircle(Color.Black, 9.dp.toPx(), marker, style = Stroke(3.dp.toPx()))
        drawCircle(Color.White, 9.dp.toPx(), marker, style = Stroke(1.5.dp.toPx()))
    }
}
