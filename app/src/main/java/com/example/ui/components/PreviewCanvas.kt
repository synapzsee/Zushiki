package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.Colorize
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.engine.ColorMath
import com.example.model.AdaptiveLayerView
import com.example.model.InspectedPixel
import com.example.model.PackIconUi
import com.example.model.PerfMetrics
import com.example.model.PixelGridInfo
import com.example.model.PreviewBackdrop
import com.example.ui.theme.MonoReadoutStyle

@Composable
fun PreviewCanvas(
  previewBitmap: Bitmap?,
  beforeBitmap: Bitmap?,
  backdrop: PreviewBackdrop,
  showBeforeAfter: Boolean,
  splitFraction: Float,
  adaptiveMode: Boolean,
  layerView: AdaptiveLayerView,
  showSafeZoneGuide: Boolean,
  pixelInfo: PixelGridInfo,
  pixelInspectMode: Boolean,
  inspectedPixel: InspectedPixel?,
  packIcons: List<PackIconUi>,
  activeIconId: Long,
  thumbnails: Map<Long, Bitmap>,
  metrics: PerfMetrics,
  iconName: String,
  onCycleBackdrop: () -> Unit,
  onToggleCompare: () -> Unit,
  onToggleSafeZoneGuide: () -> Unit,
  onTogglePixelInspect: () -> Unit,
  onInspectPixel: (Float, Float) -> Unit,
  onToggleInspectLock: (Int) -> Unit,
  onSelectLayerView: (AdaptiveLayerView) -> Unit,
  onSelectIcon: (Long) -> Unit,
  onSplitChange: (Float) -> Unit,
  onOpenPerf: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val animatedSplit by animateFloatAsState(
    targetValue = splitFraction,
    animationSpec = tween(durationMillis = 90),
    label = "split_anim",
  )
  val lightBackdrop = backdrop == PreviewBackdrop.Light && !showBeforeAfter
  val chromeInk = if (lightBackdrop) Color(0xFF202026) else Color(0xFFEAEAEF)

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Surface(
      modifier = Modifier
        .fillMaxWidth()
        .height(206.dp)
        .testTag("preview_stage"),
      color = MaterialTheme.colorScheme.surface,
      shape = RoundedCornerShape(14.dp),
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .pointerInput(showBeforeAfter) {
            if (!showBeforeAfter) return@pointerInput
            detectHorizontalDragGestures { change, _ ->
              change.consume()
              val next = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0.05f, 0.95f)
              onSplitChange(next)
            }
          },
        contentAlignment = Alignment.Center,
      ) {
        // Backdrop layer
        Canvas(modifier = Modifier.fillMaxSize()) {
          when (backdrop) {
            PreviewBackdrop.Checker -> {
              val cell = 14.dp.toPx()
              val cols = (size.width / cell).toInt() + 1
              val rows = (size.height / cell).toInt() + 1
              val a = Color(0xFF1D1D22)
              val b = Color(0xFF26262C)
              for (r in 0 until rows) {
                for (c in 0 until cols) {
                  drawRect(
                    color = if ((r + c) % 2 == 0) a else b,
                    topLeft = Offset(c * cell, r * cell),
                    size = Size(cell, cell),
                  )
                }
              }
            }
            PreviewBackdrop.Dark -> drawRect(Color(0xFF0E0E11))
            PreviewBackdrop.Light -> drawRect(Color(0xFFEBEBEF))
            PreviewBackdrop.Wallpaper -> {
              drawRect(Color(0xFF18222C))
              val step = 28.dp.toPx()
              var x = 0f
              while (x < size.width) {
                drawLine(Color(0x227CC4FA), Offset(x, 0f), Offset(x, size.height), 1f)
                x += step
              }
              var y = 0f
              while (y < size.height) {
                drawLine(Color(0x227CC4FA), Offset(0f, y), Offset(size.width, y), 1f)
                y += step
              }
            }
          }
        }

        // Centered icon artwork with optional before/after split wipe or pixel inspector
        val artSize = 158.dp
        val renderW = (previewBitmap?.width ?: 256).coerceAtLeast(1)
        val renderH = (previewBitmap?.height ?: 256).coerceAtLeast(1)
        Box(
          modifier = Modifier
            .size(artSize)
            .pointerInput(pixelInspectMode, showBeforeAfter) {
              if (!pixelInspectMode || showBeforeAfter) return@pointerInput
              detectTapGestures { offset ->
                onInspectPixel(
                  (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                  (offset.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f),
                )
              }
            }
            .pointerInput(pixelInspectMode, showBeforeAfter) {
              if (!pixelInspectMode || showBeforeAfter) return@pointerInput
              detectDragGestures { change, _ ->
                change.consume()
                onInspectPixel(
                  (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                  (change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f),
                )
              }
            },
          contentAlignment = Alignment.Center,
        ) {
          if (previewBitmap != null) {
            if (showBeforeAfter && beforeBitmap != null) {
              Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width.toInt()
                val h = size.height.toInt()
                val splitX = size.width * animatedSplit
                clipRect(right = splitX) {
                  drawImage(
                    image = beforeBitmap.asImageBitmap(),
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(w, h),
                    filterQuality = FilterQuality.None,
                  )
                }
                clipRect(left = splitX) {
                  drawImage(
                    image = previewBitmap.asImageBitmap(),
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(w, h),
                    filterQuality = FilterQuality.None,
                  )
                }
                drawLine(
                  color = Color.White,
                  start = Offset(splitX, -14f),
                  end = Offset(splitX, size.height + 14f),
                  strokeWidth = 2.dp.toPx(),
                )
              }
            } else {
              Image(
                bitmap = previewBitmap.asImageBitmap(),
                contentDescription = "Preview of $iconName (${layerView.label})",
                modifier = Modifier.fillMaxSize(),
                filterQuality = if (pixelInfo.isPixelArt || pixelInspectMode) FilterQuality.None else FilterQuality.Low,
              )
            }
          }

          if (pixelInspectMode && pixelInfo.isPixelArt && pixelInfo.gridWidth in 2..64 && pixelInfo.gridHeight in 2..64) {
            Canvas(modifier = Modifier.fillMaxSize()) {
              val gridCol = if (lightBackdrop) Color(0x331F1F24) else Color(0x44FFFFFF)
              val stepX = size.width / pixelInfo.gridWidth.toFloat()
              val stepY = size.height / pixelInfo.gridHeight.toFloat()
              for (gx in 1 until pixelInfo.gridWidth) {
                val x = gx * stepX
                drawLine(gridCol, Offset(x, 0f), Offset(x, size.height), strokeWidth = 0.75f)
              }
              for (gy in 1 until pixelInfo.gridHeight) {
                val y = gy * stepY
                drawLine(gridCol, Offset(0f, y), Offset(size.width, y), strokeWidth = 0.75f)
              }
            }
          }

          if (pixelInspectMode && inspectedPixel != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
              val cx = (inspectedPixel.x.toFloat() / (renderW - 1).coerceAtLeast(1)) * size.width
              val cy = (inspectedPixel.y.toFloat() / (renderH - 1).coerceAtLeast(1)) * size.height
              drawCircle(
                color = Color(0xCC000000),
                radius = 9.dp.toPx(),
                center = Offset(cx, cy),
                style = Stroke(width = 3.dp.toPx()),
              )
              drawCircle(
                color = Color.White,
                radius = 9.dp.toPx(),
                center = Offset(cx, cy),
                style = Stroke(width = 1.5.dp.toPx()),
              )
              drawCircle(
                color = Color(inspectedPixel.argb or 0xFF000000.toInt()),
                radius = 4.dp.toPx(),
                center = Offset(cx, cy),
              )
            }
          }

          if (showSafeZoneGuide) {
            Canvas(modifier = Modifier.fillMaxSize()) {
              val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
              val guideColor = if (lightBackdrop) Color(0xBB1F1F24) else Color(0xD8FFFFFF)
              val safeColor = Color(0xE67CD6A2)

              // Full 108dp outer bounds
              drawRect(
                color = guideColor.copy(alpha = 0.35f),
                style = Stroke(width = 1.dp.toPx()),
              )

              // 72/108dp visible launcher mask frame
              val maskFrac = 72f / 108f
              val maskSide = size.minDimension * maskFrac
              val maskOffset = (size.minDimension - maskSide) * 0.5f
              drawRoundRect(
                color = guideColor,
                topLeft = Offset(maskOffset, maskOffset),
                size = Size(maskSide, maskSide),
                cornerRadius = CornerRadius(maskSide * 0.22f, maskSide * 0.22f),
                style = Stroke(width = 1.25.dp.toPx(), pathEffect = dash),
              )

              // 66/108dp inner safe-zone circle
              val safeRadius = size.minDimension * (66f / 108f) * 0.5f
              drawCircle(
                color = safeColor,
                radius = safeRadius,
                center = center,
                style = Stroke(width = 1.5.dp.toPx(), pathEffect = dash),
              )
            }
          }
        }

        // Top row: before/after labels or active adaptive label + safe-zone toggle
        Row(
          modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (showBeforeAfter) {
            Text(
              text = "Before",
              style = MonoReadoutStyle,
              color = Color.White,
              modifier = Modifier
                .background(Color(0x99121214), RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            Text(
              text = "After",
              style = MonoReadoutStyle,
              color = Color.White,
              modifier = Modifier
                .background(Color(0x99121214), RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            )
          } else {
            Text(
              text = if (adaptiveMode) "108dp · ${layerView.label}" else layerView.label,
              style = MonoReadoutStyle,
              color = chromeInk.copy(alpha = 0.85f),
              modifier = Modifier.padding(start = 6.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
              Row(
                modifier = Modifier
                  .minimumInteractiveComponentSize()
                  .clip(RoundedCornerShape(8.dp))
                  .clickable(onClick = onTogglePixelInspect)
                  .padding(horizontal = 8.dp, vertical = 6.dp)
                  .testTag("pixel_inspect_toggle_button"),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Icon(
                  imageVector = Icons.Outlined.Colorize,
                  contentDescription = "Inspect pixels",
                  tint = if (pixelInspectMode) MaterialTheme.colorScheme.primary else chromeInk,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                  text = "Pixels",
                  style = MaterialTheme.typography.labelSmall,
                  color = if (pixelInspectMode) MaterialTheme.colorScheme.primary else chromeInk,
                )
              }
              Row(
                modifier = Modifier
                  .minimumInteractiveComponentSize()
                  .clip(RoundedCornerShape(8.dp))
                  .clickable(onClick = onToggleSafeZoneGuide)
                  .padding(horizontal = 8.dp, vertical = 6.dp)
                  .testTag("safe_zone_toggle_button"),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Icon(
                  imageVector = Icons.Outlined.CenterFocusWeak,
                  contentDescription = "Toggle 66dp safe zone guide",
                  tint = if (showSafeZoneGuide) MaterialTheme.colorScheme.primary else chromeInk,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                  text = "Guides",
                  style = MaterialTheme.typography.labelSmall,
                  color = if (showSafeZoneGuide) MaterialTheme.colorScheme.primary else chromeInk,
                )
              }
            }
          }
        }

        // Bottom-left measured timing trigger
        Row(
          modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(start = 6.dp, bottom = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(8.dp))
              .clickable(onClick = onOpenPerf)
              .padding(horizontal = 8.dp, vertical = 6.dp)
              .testTag("perf_readout_button"),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = Icons.Outlined.Speed,
              contentDescription = "Engine timing",
              tint = chromeInk,
              modifier = Modifier.size(14.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text = "${metrics.backendUsed}  ${String.format("%.1fms", metrics.totalMs)}",
              style = MonoReadoutStyle,
              color = chromeInk,
            )
          }
        }

        // Bottom-right backdrop + before/after controls
        Row(
          modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 4.dp, bottom = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(8.dp))
              .clickable(onClick = onCycleBackdrop)
              .padding(horizontal = 8.dp, vertical = 6.dp)
              .testTag("backdrop_button"),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = Icons.Outlined.GridOn,
              contentDescription = "Switch preview backdrop",
              tint = chromeInk,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text = backdrop.label,
              style = MaterialTheme.typography.labelSmall,
              color = chromeInk,
            )
          }
          Row(
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(8.dp))
              .clickable(onClick = onToggleCompare)
              .padding(horizontal = 8.dp, vertical = 6.dp)
              .testTag("compare_toggle_button"),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = Icons.Outlined.Compare,
              contentDescription = "Toggle before and after split",
              tint = if (showBeforeAfter) MaterialTheme.colorScheme.primary else chromeInk,
              modifier = Modifier.size(16.dp),
            )
          }
        }
      }
    }

    // Live pixel inspector bar when inspecting individual pixels
    if (pixelInspectMode && inspectedPixel != null) {
      val shownHex = ColorMath.toHexRgb(inspectedPixel.argb)
      val srcOpaque = inspectedPixel.sourceArgb or 0xFF000000.toInt()
      val alphaPct = (((inspectedPixel.argb ushr 24) and 0xFF) / 2.55f).toInt()
      Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
          .fillMaxWidth()
          .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
          .testTag("pixel_inspector_bar"),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f),
          ) {
            Box(
              modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(inspectedPixel.argb))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp)),
            )
            Column {
              Text(
                text = if (pixelInfo.isPixelArt && pixelInfo.blockWidth > 1) {
                  "$shownHex · A$alphaPct% · px(${inspectedPixel.x},${inspectedPixel.y}) g(${inspectedPixel.gridX},${inspectedPixel.gridY})"
                } else {
                  "$shownHex · A$alphaPct% · (${inspectedPixel.x},${inspectedPixel.y})"
                },
                style = MonoReadoutStyle,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = "L ${String.format("%.2f", inspectedPixel.l)}  C ${String.format("%.2f", inspectedPixel.c)}  h ${inspectedPixel.h.toInt()}°",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
          Row(
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(8.dp))
              .clickable { onToggleInspectLock(srcOpaque) }
              .padding(horizontal = 10.dp, vertical = 8.dp)
              .testTag("pixel_lock_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(
              imageVector = if (inspectedPixel.locked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
              contentDescription = if (inspectedPixel.locked) "Unlock pixel color" else "Lock pixel color",
              tint = if (inspectedPixel.locked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(16.dp),
            )
            Text(
              text = if (inspectedPixel.locked) "Locked" else "Lock",
              style = MaterialTheme.typography.labelSmall,
              color = if (inspectedPixel.locked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    // Adaptive layer switcher row (Composite, FG 66dp, BG 108dp, Mono)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      AdaptiveLayerView.entries.forEach { view ->
        FilterChip(
          selected = layerView == view,
          onClick = { onSelectLayerView(view) },
          label = { Text(view.label) },
          modifier = Modifier.testTag("layer_${view.name.lowercase()}"),
        )
      }
    }

    // Live multi-icon strip so users see the style adapting across all apps at once
    if (packIcons.size > 1) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        packIcons.forEach { item ->
          val selected = item.id == activeIconId
          val thumb = thumbnails[item.id]
          Box(
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .size(48.dp)
              .clip(RoundedCornerShape(10.dp))
              .background(MaterialTheme.colorScheme.surface)
              .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                shape = RoundedCornerShape(10.dp),
              )
              .clickable { onSelectIcon(item.id) }
              .padding(4.dp)
              .testTag("strip_icon_${item.id}"),
            contentAlignment = Alignment.Center,
          ) {
            if (thumb != null) {
              Image(
                bitmap = thumb.asImageBitmap(),
                contentDescription = "Preview ${item.displayName}",
                modifier = Modifier.fillMaxSize(),
                filterQuality = FilterQuality.Low,
              )
            } else {
              Text(
                text = item.displayName.take(2),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Clip,
              )
            }
          }
        }
      }
    }
  }
}
