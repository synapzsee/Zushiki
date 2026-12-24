package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.engine.ColorMath
import com.example.model.DetectedSwatch
import com.example.ui.theme.MonoReadoutStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwatchEditorSheet(
  swatch: DetectedSwatch,
  paletteColors: List<Int>,
  onDismiss: () -> Unit,
  onToggleLock: () -> Unit,
  onApplyRemap: (Int?) -> Unit,
) {
  val initial = swatch.effectiveColor
  val initialLch = remember(initial) { ColorMath.argbToOklch(initial) }
  var hexText by remember(initial) { mutableStateOf(ColorMath.toHexRgb(initial)) }
  var lVal by remember(initial) { mutableFloatStateOf(initialLch[0].coerceIn(0f, 1f)) }
  var cVal by remember(initial) { mutableFloatStateOf(initialLch[1].coerceIn(0f, 0.35f)) }
  var hVal by remember(initial) { mutableFloatStateOf(initialLch[2].coerceIn(0f, 360f)) }
  var hexError by remember { mutableStateOf<String?>(null) }

  val previewArgb = ColorMath.oklchToArgb(lVal, cVal, hVal)

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 20.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Box(
            modifier = Modifier
              .size(36.dp)
              .clip(RoundedCornerShape(8.dp))
              .background(Color(swatch.sourceColor))
              .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Box(
            modifier = Modifier
              .size(36.dp)
              .clip(RoundedCornerShape(8.dp))
              .background(Color(previewArgb))
              .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
          )
          Spacer(modifier = Modifier.width(12.dp))
          Column {
            Text(
              text = ColorMath.toHexRgb(swatch.sourceColor),
              style = MonoReadoutStyle,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = "${String.format("%.1f%%", swatch.coverage * 100f)} of icon",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        OutlinedButton(
          onClick = onToggleLock,
          modifier = Modifier.testTag("swatch_lock_button"),
        ) {
          Icon(
            imageVector = if (swatch.locked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
            contentDescription = if (swatch.locked) "Unlock color" else "Lock color",
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(if (swatch.locked) "Locked" else "Lock")
        }
      }

      if (paletteColors.isNotEmpty()) {
        Text(
          text = "Snap to palette color",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          paletteColors.forEach { colorInt ->
            Box(
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .size(40.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(colorInt))
                .border(
                  width = if (previewArgb == colorInt) 2.dp else 1.dp,
                  color = if (previewArgb == colorInt) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                  shape = RoundedCornerShape(8.dp),
                )
                .clickable {
                  val lch = ColorMath.argbToOklch(colorInt)
                  lVal = lch[0].coerceIn(0f, 1f)
                  cVal = lch[1].coerceIn(0f, 0.35f)
                  hVal = lch[2].coerceIn(0f, 360f)
                  hexText = ColorMath.toHexRgb(colorInt)
                  hexError = null
                },
            )
          }
        }
      }

      OutlinedTextField(
        value = hexText,
        onValueChange = { raw ->
          hexText = raw
          val parsed = ColorMath.parseHexRgb(raw)
          if (parsed != null) {
            val lch = ColorMath.argbToOklch(parsed)
            lVal = lch[0].coerceIn(0f, 1f)
            cVal = lch[1].coerceIn(0f, 0.35f)
            hVal = lch[2].coerceIn(0f, 360f)
            hexError = null
          } else if (raw.length >= 6) {
            hexError = "Enter a valid 6-digit hex color (for example #F7A8C8)."
          }
        },
        label = { Text("Target hex") },
        isError = hexError != null,
        supportingText = hexError?.let { msg -> { Text(msg) } },
        singleLine = true,
        textStyle = MonoReadoutStyle,
        modifier = Modifier.fillMaxWidth().testTag("swatch_hex_input"),
      )

      LabeledSliderRow("Lightness (L)", String.format("%.2f", lVal), lVal, 0f..1f) {
        lVal = it
        hexText = ColorMath.toHexRgb(ColorMath.oklchToArgb(lVal, cVal, hVal))
      }
      LabeledSliderRow("Chroma (C)", String.format("%.2f", cVal), cVal, 0f..0.35f) {
        cVal = it
        hexText = ColorMath.toHexRgb(ColorMath.oklchToArgb(lVal, cVal, hVal))
      }
      LabeledSliderRow("Hue (h)", "${hVal.toInt()}°", hVal, 0f..360f) {
        hVal = it
        hexText = ColorMath.toHexRgb(ColorMath.oklchToArgb(lVal, cVal, hVal))
      }

      Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        OutlinedButton(
          onClick = {
            onApplyRemap(null)
            onDismiss()
          },
          modifier = Modifier.weight(1f),
        ) {
          Icon(Icons.Outlined.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Reset")
        }
        Button(
          onClick = {
            val target = ColorMath.parseHexRgb(hexText) ?: previewArgb
            onApplyRemap(target)
            onDismiss()
          },
          modifier = Modifier.weight(1f).testTag("swatch_apply_button"),
        ) {
          Text("Apply color")
        }
      }
    }
  }
}

@Composable
fun LabeledSliderRow(
  label: String,
  valueText: String,
  value: Float,
  range: ClosedFloatingPointRange<Float>,
  onValueChange: (Float) -> Unit,
) {
  Column(modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = valueText,
        style = MonoReadoutStyle,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Slider(
      value = value.coerceIn(range.start, range.endInclusive),
      onValueChange = onValueChange,
      valueRange = range,
      modifier = Modifier.fillMaxWidth().height(36.dp),
    )
  }
}
