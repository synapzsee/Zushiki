package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.engine.AgslRenderer
import com.example.engine.ColorMath
import com.example.model.BuiltInPalettes
import com.example.model.DetectedSwatch
import com.example.model.EngineBackend
import com.example.model.IconShape
import com.example.model.PixelGridInfo
import com.example.model.QuantizeMode
import com.example.model.StyleConfig
import com.example.model.SubjectContrastInfo
import com.example.ui.components.SwatchEditorSheet
import com.example.ui.theme.MonoReadoutStyle
import kotlin.math.roundToInt

@Composable
fun StyleScreen(
  style: StyleConfig,
  swatches: List<DetectedSwatch>,
  pixelInfo: PixelGridInfo,
  subjectInfo: SubjectContrastInfo,
  codeEnabled: Boolean,
  jsModeActive: Boolean,
  hasAnyPackOverrides: Boolean,
  onSelectPalette: (String) -> Unit,
  onUpdateStyle: (Boolean, (StyleConfig) -> StyleConfig) -> Unit,
  onToggleSwatchLock: (Int) -> Unit,
  onRemapSwatch: (Int, Int?) -> Unit,
  onClearOverrides: () -> Unit,
  onSyncAllIcons: () -> Unit,
  onJumpToCode: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var editingSwatch by remember { mutableStateOf<DetectedSwatch?>(null) }
  var showAdvanced by remember { mutableStateOf(false) }

  editingSwatch?.let { active ->
    val latest = swatches.firstOrNull { it.sourceColor == active.sourceColor } ?: active
    SwatchEditorSheet(
      swatch = latest,
      paletteColors = style.customPalette,
      onDismiss = { editingSwatch = null },
      onToggleLock = { onToggleSwatchLock(latest.sourceColor) },
      onApplyRemap = { target -> onRemapSwatch(latest.sourceColor, target) },
    )
  }

  LazyColumn(
    modifier = modifier.fillMaxWidth(),
    contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    if (codeEnabled) {
      item {
        Surface(
          color = MaterialTheme.colorScheme.primaryContainer,
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = "Code mode is overriding color rules.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onJumpToCode) {
              Text("Open code")
            }
          }
        }
      }
    }

    // Palette preset strip
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "Palette",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onBackground,
        )
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          BuiltInPalettes.All.forEach { preset ->
            val selected = style.paletteId == preset.id
            Surface(
              color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
              shape = RoundedCornerShape(10.dp),
              modifier = Modifier
                .border(
                  width = 1.dp,
                  color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                  shape = RoundedCornerShape(10.dp),
                )
                .clip(RoundedCornerShape(10.dp))
                .clickable { onSelectPalette(preset.id) }
                .testTag("palette_${preset.id}"),
            ) {
              Row(
                modifier = Modifier
                  .height(48.dp)
                  .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                if (preset.colors.isNotEmpty()) {
                  Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    preset.colors.take(4).forEach { c ->
                      Box(
                        modifier = Modifier
                          .size(12.dp)
                          .clip(CircleShape)
                          .background(Color(c))
                          .border(0.5.dp, Color(0x44000000), CircleShape),
                      )
                    }
                  }
                }
                Text(
                  text = preset.name,
                  style = MaterialTheme.typography.labelLarge,
                  color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                )
              }
            }
          }
        }
      }
    }

    // Detected colors strip (virtualized LazyRow handles unlimited color counts smoothly)
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = if (style.isUnlimitedColors) {
              "Detected colors (${swatches.size} · all)"
            } else {
              "Detected colors (${swatches.size})"
            },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
          )
          val hasOverrides = swatches.any { it.locked || it.remappedColor != null }
          Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (hasOverrides) {
              TextButton(onClick = onClearOverrides, modifier = Modifier.testTag("reset_swatches_button")) {
                Text("Reset icon")
              }
            }
            if (hasAnyPackOverrides) {
              TextButton(onClick = onSyncAllIcons, modifier = Modifier.testTag("sync_all_icons_button")) {
                Text("Sync all")
              }
            }
          }
        }

        // Quick max-color limit selector including Unlimited (0)
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          listOf(4 to "4", 8 to "8", 16 to "16", 32 to "32", StyleConfig.UNLIMITED_COLORS to "All (∞)").forEach { (limit, label) ->
            val selected = if (limit == StyleConfig.UNLIMITED_COLORS) {
              style.isUnlimitedColors
            } else {
              style.maxDetectedColors == limit
            }
            FilterChip(
              selected = selected,
              onClick = { onUpdateStyle(true) { it.copy(maxDetectedColors = limit) } },
              label = { Text(label) },
              modifier = Modifier.testTag("color_limit_${if (limit == 0) "unlimited" else limit}"),
            )
          }
        }

        if (pixelInfo.uniqueOpaqueColors > 0 || pixelInfo.isPixelArt) {
          val summary = if (pixelInfo.isPixelArt) {
            if (pixelInfo.blockWidth > 1) {
              "Pixel grid ${pixelInfo.gridWidth}×${pixelInfo.gridHeight} (${pixelInfo.blockWidth} px/dot) · ${pixelInfo.uniqueOpaqueColors} unique colors"
            } else {
              "Native pixel grid ${pixelInfo.gridWidth}×${pixelInfo.gridHeight} · ${pixelInfo.uniqueOpaqueColors} unique colors"
            }
          } else {
            "Smooth artwork · ${pixelInfo.uniqueOpaqueColors} unique pixel colors"
          }
          Text(
            text = summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        if (swatches.isEmpty()) {
          Text(
            text = "No opaque colors detected in this icon yet.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            itemsIndexed(
              items = swatches,
              key = { idx, sw -> "${sw.sourceColor}_$idx" },
            ) { idx, sw ->
              val shown = sw.effectiveColor
              val ink = Color(ColorMath.contrastTextColor(shown))
              Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                  .width(90.dp)
                  .border(
                    width = 1.dp,
                    color = if (sw.locked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    shape = RoundedCornerShape(10.dp),
                  )
                  .clip(RoundedCornerShape(10.dp))
                  .clickable { editingSwatch = sw }
                  .testTag("detected_swatch_$idx"),
              ) {
                Column {
                  Box(
                    modifier = Modifier
                      .fillMaxWidth()
                      .height(36.dp)
                      .background(Color(shown)),
                    contentAlignment = Alignment.CenterEnd,
                  ) {
                    if (sw.locked) {
                      Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = "Color locked",
                        tint = ink,
                        modifier = Modifier.padding(end = 6.dp).size(14.dp),
                      )
                    }
                  }
                  Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Text(
                      text = ColorMath.toHexRgb(shown),
                      style = MonoReadoutStyle,
                      color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                      text = if (sw.remappedColor != null) "Edited" else "${(sw.coverage * 100f).roundToInt()}%",
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
            }
          }
          Text(
            text = "Tap a color to lock it or remap its hex value.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    item { HorizontalDivider(color = MaterialTheme.colorScheme.outline) }

    // Shape, framing, and SDF border controls
    item {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = "Shape and frame",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onBackground,
        )
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          IconShape.entries.forEach { shape ->
            FilterChip(
              selected = style.shape == shape,
              onClick = { onUpdateStyle(true) { it.copy(shape = shape) } },
              label = { Text(shape.label) },
              modifier = Modifier.testTag("shape_${shape.name.lowercase()}"),
            )
          }
        }

        StyleSlider(
          label = "Snap strength",
          valueText = "${(style.snapStrength * 100).roundToInt()}%",
          value = style.snapStrength,
          range = 0f..1f,
          onValueChange = { v -> onUpdateStyle(false) { it.copy(snapStrength = v) } },
        )

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "Subject contrast",
              style = MaterialTheme.typography.bodyMedium,
              color = if (jsModeActive) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
            )
            Text(
              text = if (jsModeActive) {
                "Controlled by JS"
              } else if (style.subjectContrastGuard <= 0.01f) {
                "Off"
              } else {
                "ΔL ≥ ${String.format("%.2f", style.subjectContrastGuard)}"
              },
              style = MonoReadoutStyle,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Slider(
            value = style.subjectContrastGuard.coerceIn(0f, 0.48f),
            onValueChange = { v -> onUpdateStyle(false) { it.copy(subjectContrastGuard = v) } },
            enabled = !jsModeActive,
            valueRange = 0f..0.48f,
            modifier = Modifier.fillMaxWidth().testTag("subject_contrast_slider"),
          )
          if (subjectInfo.hasSubject) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              val shownSubject = if (subjectInfo.adjusted) subjectInfo.adjustedSubjectColor else subjectInfo.subjectColor
              Box(
                modifier = Modifier
                  .size(14.dp)
                  .clip(CircleShape)
                  .background(Color(shownSubject))
                  .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
              )
              Box(
                modifier = Modifier
                  .size(14.dp)
                  .clip(CircleShape)
                  .background(Color(subjectInfo.adjacentColor))
                  .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
              )
              val note = buildString {
                append("Center vs ring ΔL ")
                append(String.format("%.2f", subjectInfo.deltaLAdjacent))
                append(" · ΔE ")
                append(String.format("%.1f", subjectInfo.deltaEAdjacent))
                if (subjectInfo.adjusted) append(" · Adjusted")
              }
              Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Adaptive icon layers", style = MaterialTheme.typography.bodyMedium)
            Text(
              "Builds separate 108dp foreground, background, and mono layers for every app.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(
            checked = style.adaptiveMode,
            onCheckedChange = { checked -> onUpdateStyle(true) { it.copy(adaptiveMode = checked) } },
            modifier = Modifier.testTag("adaptive_mode_switch"),
          )
        }

        if (style.adaptiveMode) {
          val safePct = (style.adaptiveSafeZoneScale * 100).roundToInt()
          val approxDp = (style.adaptiveSafeZoneScale * 108f).roundToInt()
          StyleSlider(
            label = "Safe zone scale",
            valueText = "$safePct% (${approxDp}/108dp)",
            value = style.adaptiveSafeZoneScale,
            range = 0.50f..0.78f,
            onValueChange = { v -> onUpdateStyle(false) { it.copy(adaptiveSafeZoneScale = v) } },
          )
        } else {
          StyleSlider(
            label = "Icon scale",
            valueText = "${(style.iconScale * 100).roundToInt()}%",
            value = style.iconScale,
            range = 0.5f..1f,
            onValueChange = { v -> onUpdateStyle(false) { it.copy(iconScale = v) } },
          )
        }

        if (style.shape == IconShape.RoundedSquare) {
          StyleSlider(
            label = "Corner radius",
            valueText = "${(style.cornerRadius * 100).roundToInt()}%",
            value = style.cornerRadius,
            range = 0.08f..0.75f,
            onValueChange = { v -> onUpdateStyle(false) { it.copy(cornerRadius = v) } },
          )
        }

        StyleSlider(
          label = if (style.innerBorder) "SDF outline width" else "Frame border width",
          valueText = "${style.borderWidthPx.roundToInt()} px",
          value = style.borderWidthPx,
          range = 0f..28f,
          onValueChange = { v -> onUpdateStyle(false) { it.copy(borderWidthPx = v) } },
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Outline artwork silhouette (1+JFA)", style = MaterialTheme.typography.bodyMedium)
            Text(
              "Traces the icon edge instead of the outer shape.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(
            checked = style.innerBorder,
            onCheckedChange = { checked -> onUpdateStyle(true) { it.copy(innerBorder = checked) } },
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = "Border color",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(96.dp),
          )
          val borderOptions = remember(style.customPalette) {
            (style.customPalette + listOf(0xFF8C4A68.toInt(), 0xFF1F1F24.toInt(), 0xFFFFF8FA.toInt())).distinct()
          }
          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            borderOptions.forEach { c ->
              Box(
                modifier = Modifier
                  .minimumInteractiveComponentSize()
                  .size(34.dp)
                  .clip(CircleShape)
                  .background(Color(c))
                  .border(
                    width = if (style.borderColor == c) 2.5.dp else 1.dp,
                    color = if (style.borderColor == c) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    shape = CircleShape,
                  )
                  .clickable { onUpdateStyle(true) { it.copy(borderColor = c) } },
              )
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Transparent background", style = MaterialTheme.typography.bodyMedium)
            Text(
              "Leave the plate empty behind the artwork.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(
            checked = style.transparentBackground,
            onCheckedChange = { checked -> onUpdateStyle(true) { it.copy(transparentBackground = checked) } },
          )
        }

        if (!style.transparentBackground) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = "Plate color",
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.width(96.dp),
            )
            val bgOptions = remember(style.customPalette) {
              (style.customPalette + listOf(0xFFFFF8FA.toInt(), 0xFF1B1C22.toInt(), 0xFFFFFFFF.toInt())).distinct()
            }
            Row(
              modifier = Modifier.horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              bgOptions.forEach { c ->
                Box(
                  modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(c))
                    .border(
                      width = if (style.backgroundFill == c) 2.5.dp else 1.dp,
                      color = if (style.backgroundFill == c) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                      shape = CircleShape,
                    )
                    .clickable { onUpdateStyle(true) { it.copy(backgroundFill = c) } },
                )
              }
            }
          }
        }

        StyleSlider(
          label = "Pixelate block",
          valueText = if (style.pixelateBlock <= 1) "Off" else "${style.pixelateBlock} px",
          value = style.pixelateBlock.toFloat(),
          range = 1f..16f,
          onValueChange = { v -> onUpdateStyle(false) { it.copy(pixelateBlock = v.roundToInt()) } },
        )
      }
    }

    item { HorizontalDivider(color = MaterialTheme.colorScheme.outline) }

    // Progressive disclosure: Filters, Quantizer, SLIC & Backend
    item {
      Column {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { showAdvanced = !showAdvanced }
            .padding(vertical = 10.dp)
            .testTag("advanced_filters_toggle"),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column {
            Text(
              text = "Filters and engine",
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
              text = "Guided filter, OKLab-SLIC, quantization, backend",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Icon(
            imageVector = if (showAdvanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = if (showAdvanced) "Collapse filters" else "Expand filters",
          )
        }

        AnimatedVisibility(
          visible = showAdvanced,
          enter = expandVertically(tween(200)) + fadeIn(tween(180)),
          exit = shrinkVertically(tween(160)) + fadeOut(tween(140)),
        ) {
          Column(
            modifier = Modifier.padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text("Snap to detected pixel grid", style = MaterialTheme.typography.bodyMedium)
                Text(
                  "Uses crisp nearest-neighbor scaling when pixel art is detected.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Switch(
                checked = style.snapToPixelGrid,
                onCheckedChange = { checked -> onUpdateStyle(true) { it.copy(snapToPixelGrid = checked) } },
                modifier = Modifier.testTag("snap_pixel_grid_switch"),
              )
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text("Unlimited detected colors", style = MaterialTheme.typography.bodyMedium)
                Text(
                  "Keep every unique pixel color with no upper cap.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Switch(
                checked = style.isUnlimitedColors,
                onCheckedChange = { checked ->
                  onUpdateStyle(true) {
                    it.copy(maxDetectedColors = if (checked) StyleConfig.UNLIMITED_COLORS else 6)
                  }
                },
                modifier = Modifier.testTag("unlimited_colors_switch"),
              )
            }

            if (!style.isUnlimitedColors) {
              StyleSlider(
                label = "Max detected colors",
                valueText = "${style.maxDetectedColors}",
                value = style.maxDetectedColors.toFloat(),
                range = 2f..64f,
                onValueChange = { v -> onUpdateStyle(false) { it.copy(maxDetectedColors = v.roundToInt()) } },
              )
            }

            StyleSlider(
              label = "CIEDE2000 merge threshold",
              valueText = String.format("%.1f", style.mergeThresholdDe),
              value = style.mergeThresholdDe,
              range = 0f..20f,
              onValueChange = { v -> onUpdateStyle(false) { it.copy(mergeThresholdDe = v) } },
            )

            Text("Quantizer", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              QuantizeMode.entries.forEach { qm ->
                FilterChip(
                  selected = style.quantizeMode == qm,
                  onClick = { onUpdateStyle(true) { it.copy(quantizeMode = qm) } },
                  label = { Text(qm.label) },
                )
              }
            }

            StyleSlider(
              label = "Guided filter radius",
              valueText = if (style.guidedRadius == 0) "Off" else "${style.guidedRadius} px",
              value = style.guidedRadius.toFloat(),
              range = 0f..6f,
              onValueChange = { v -> onUpdateStyle(false) { it.copy(guidedRadius = v.roundToInt()) } },
            )

            if (style.guidedRadius > 0) {
              StyleSlider(
                label = "Guided filter smoothness",
                valueText = String.format("%.3f", style.guidedEpsilon),
                value = style.guidedEpsilon,
                range = 0.002f..0.08f,
                onValueChange = { v -> onUpdateStyle(false) { it.copy(guidedEpsilon = v) } },
              )
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text("OKLab-SLIC superpixels", style = MaterialTheme.typography.bodyMedium)
                Text(
                  "Groups noisy patches before snapping colors.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Switch(
                checked = style.useSlic,
                onCheckedChange = { checked -> onUpdateStyle(true) { it.copy(useSlic = checked) } },
              )
            }

            if (style.useSlic) {
              StyleSlider(
                label = "Superpixel count",
                valueText = "${style.slicSegments}",
                value = style.slicSegments.toFloat(),
                range = 16f..140f,
                onValueChange = { v -> onUpdateStyle(false) { it.copy(slicSegments = v.roundToInt()) } },
              )
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text("Preserve shading on edges", style = MaterialTheme.typography.bodyMedium)
                Text(
                  "Keeps crisp outlines slightly softer on snap.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Switch(
                checked = style.preserveEdges,
                onCheckedChange = { checked -> onUpdateStyle(true) { it.copy(preserveEdges = checked) } },
              )
            }

            Text("Render backend", style = MaterialTheme.typography.labelLarge)
            Row(
              modifier = Modifier.horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              EngineBackend.entries.forEach { be ->
                FilterChip(
                  selected = style.backend == be,
                  onClick = { onUpdateStyle(true) { it.copy(backend = be) } },
                  label = { Text(be.label) },
                )
              }
            }
            if (!AgslRenderer.isAvailable()) {
              Text(
                text = "This device runs below Android 13, so AGSL falls back to the CPU engine.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun StyleSlider(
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
      Text(label, style = MaterialTheme.typography.bodyMedium)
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
      modifier = Modifier.fillMaxWidth(),
    )
  }
}
