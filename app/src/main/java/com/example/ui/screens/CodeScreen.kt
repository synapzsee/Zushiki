package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.engine.AgslRenderer
import com.example.engine.JsCodeCatalog
import com.example.engine.RuleScriptSandbox
import com.example.model.CodeConfig
import com.example.model.CodeError
import com.example.model.CodeModeType
import com.example.model.CodeScope
import com.example.ui.components.CodeDocsSheet
import com.example.ui.theme.MonoCodeStyle
import com.example.ui.theme.MonoReadoutStyle

@Composable
fun CodeScreen(
  code: CodeConfig,
  error: CodeError?,
  scope: CodeScope,
  activeIconName: String,
  activeIconHasOverride: Boolean,
  onScopeChange: (CodeScope) -> Unit,
  onResetOverride: () -> Unit,
  onModeChange: (CodeModeType) -> Unit,
  onSourceChange: (String) -> Unit,
  onRun: () -> Unit,
  onRollback: () -> Unit,
  onExitToVisual: () -> Unit,
  onToggleAutoRun: () -> Unit,
  onLoadPreset: (String, CodeModeType) -> Unit,
  modifier: Modifier = Modifier,
) {
  var showReference by remember { mutableStateOf(false) }
  var showDocsSheet by remember { mutableStateOf(false) }
  val agslReady = AgslRenderer.isAvailable()

  var fieldValue by remember {
    mutableStateOf(TextFieldValue(code.source, TextRange(code.source.length)))
  }
  LaunchedEffect(code.source) {
    if (fieldValue.text != code.source) {
      val clampedPos = fieldValue.selection.end.coerceIn(0, code.source.length)
      fieldValue = TextFieldValue(code.source, TextRange(clampedPos))
    }
  }

  val suggestions = remember(code.mode, fieldValue.text, fieldValue.selection.end) {
    if (code.mode == CodeModeType.JavaScript) {
      JsCodeCatalog.suggest(fieldValue.text, fieldValue.selection.end)
    } else {
      emptyList()
    }
  }

  if (showDocsSheet) {
    CodeDocsSheet(
      initialMode = code.mode,
      onLoadExample = onLoadPreset,
      onDismiss = { showDocsSheet = false },
    )
  }

  LazyColumn(
    modifier = modifier.fillMaxWidth(),
    contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Mode switcher + docs trigger
    item {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        CodeModeType.entries.forEach { mode ->
          FilterChip(
            selected = code.mode == mode,
            onClick = { onModeChange(mode) },
            label = { Text(mode.label, maxLines = 1) },
            modifier = Modifier.testTag("code_mode_${mode.name.lowercase()}"),
          )
        }
        Surface(
          color = MaterialTheme.colorScheme.surface,
          shape = RoundedCornerShape(8.dp),
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp))
            .clickable { showDocsSheet = true }
            .testTag("open_code_docs_button"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(
              imageVector = Icons.Outlined.MenuBook,
              contentDescription = "Open code language docs",
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(16.dp),
            )
            Text(
              text = "Docs",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
        }
      }
    }

    // Scope selector: shared pack script vs optional per-app override
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        CodeScope.entries.forEach { option ->
          val label = if (option == CodeScope.Icon) {
            if (activeIconHasOverride) "This app *" else "This app"
          } else {
            option.label
          }
          FilterChip(
            selected = scope == option,
            onClick = { onScopeChange(option) },
            label = { Text(label, maxLines = 1) },
            modifier = Modifier.testTag("code_scope_${option.name.lowercase()}"),
          )
        }
        Spacer(modifier = Modifier.weight(1f))
        if (activeIconHasOverride) {
          TextButton(
            onClick = onResetOverride,
            modifier = Modifier.testTag("reset_icon_script_override"),
          ) {
            Text("Use pack script", maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        } else if (scope == CodeScope.Icon && activeIconName.isNotBlank()) {
          Text(
            text = activeIconName,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }

    if (code.mode == CodeModeType.AgslShader && !agslReady) {
      item {
        Surface(
          color = MaterialTheme.colorScheme.surfaceVariant,
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = "AGSL shaders need Android 13 (API 33) or newer. You can still edit and save shaders here, and the preview uses the CPU engine.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(12.dp),
          )
        }
      }
    }

    // Starter presets
    item {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          text = "Presets",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          when (code.mode) {
            CodeModeType.RuleScript -> {
              RuleScriptSandbox.Presets.forEach { preset ->
                PresetChip(
                  title = preset.title,
                  tag = "preset_${preset.id}",
                  onClick = { onLoadPreset(preset.code, CodeModeType.RuleScript) },
                )
              }
            }
            CodeModeType.JavaScript -> {
              JsCodeCatalog.Presets.forEach { preset ->
                PresetChip(
                  title = preset.title,
                  tag = "preset_${preset.id}",
                  onClick = { onLoadPreset(preset.code, CodeModeType.JavaScript) },
                )
              }
            }
            CodeModeType.AgslShader -> {
              AgslRenderer.Presets.forEach { preset ->
                PresetChip(
                  title = preset.title,
                  tag = "preset_${preset.id}",
                  onClick = { onLoadPreset(preset.code, CodeModeType.AgslShader) },
                )
              }
            }
          }
        }
      }
    }

    // Error banner
    if (error != null) {
      item {
        Surface(
          color = MaterialTheme.colorScheme.errorContainer,
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth().testTag("code_error_banner"),
        ) {
          Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
          ) {
            Icon(
              imageVector = Icons.Outlined.ErrorOutline,
              contentDescription = "Code error",
              tint = MaterialTheme.colorScheme.onErrorContainer,
              modifier = Modifier.size(18.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(
                text = if (error.line != null) "Line ${error.line}" else "Execution notice",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onErrorContainer,
              )
              Text(
                text = error.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
              )
            }
          }
        }
      }
    }

    // Context-aware JavaScript autocomplete bar
    if (code.mode == CodeModeType.JavaScript && suggestions.isNotEmpty()) {
      item {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("js_autocomplete_bar"),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          suggestions.forEach { item ->
            Surface(
              color = MaterialTheme.colorScheme.surfaceVariant,
              shape = RoundedCornerShape(8.dp),
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                .clip(RoundedCornerShape(8.dp))
                .clickable {
                  val (nextText, nextCursor) = JsCodeCatalog.applyCompletion(
                    fieldValue.text,
                    fieldValue.selection.end,
                    item,
                  )
                  fieldValue = TextFieldValue(nextText, TextRange(nextCursor))
                  onSourceChange(nextText)
                }
                .testTag("js_complete_${item.label.replace(" ", "_").lowercase()}"),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Text(
                  text = item.kind,
                  style = MonoReadoutStyle,
                  color = MaterialTheme.colorScheme.primary,
                )
                Text(
                  text = item.label,
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSurface,
                )
              }
            }
          }
        }
      }
    }

    // Monospace code editor with line numbers
    item {
      val lineCount = maxOf(1, fieldValue.text.count { it == '\n' } + 1)
      val lineNumbers = remember(lineCount) {
        (1..lineCount).joinToString("\n")
      }
      Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
          .fillMaxWidth()
          .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(10.dp),
          verticalAlignment = Alignment.Top,
        ) {
          Text(
            text = lineNumbers,
            style = MonoCodeStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 10.dp),
          )
          Box(
            modifier = Modifier
              .weight(1f)
              .horizontalScroll(rememberScrollState()),
          ) {
            BasicTextField(
              value = fieldValue,
              onValueChange = { next ->
                val textChanged = next.text != fieldValue.text
                fieldValue = next
                if (textChanged) onSourceChange(next.text)
              },
              textStyle = MonoCodeStyle.copy(color = MaterialTheme.colorScheme.onSurface),
              cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
              modifier = Modifier
                .widthIn(min = 280.dp)
                .height(220.dp)
                .testTag("code_editor_input"),
            )
          }
        }
      }
    }

    // Action controls
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = onRun,
          modifier = Modifier.weight(1f).testTag("code_run_button"),
        ) {
          Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Run")
        }
        OutlinedButton(
          onClick = onRollback,
          enabled = code.lastWorkingSource.isNotBlank(),
          modifier = Modifier.testTag("code_rollback_button"),
        ) {
          Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text("Last ok")
        }
        OutlinedButton(
          onClick = onExitToVisual,
          modifier = Modifier.testTag("code_exit_visual_button"),
        ) {
          Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text("Visual")
        }
      }
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Auto-run while typing", style = MaterialTheme.typography.bodyMedium)
          Text(
            "Runs 350 ms after your last edit with timeout protection.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(checked = code.autoRun, onCheckedChange = { onToggleAutoRun() })
      }
    }

    // Collapsible API reference
    item {
      Column {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { showReference = !showReference }
            .padding(vertical = 8.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          val refTitle = when (code.mode) {
            CodeModeType.RuleScript -> "Quick reference (${if (code.enabled) "script active" else "script off"})"
            CodeModeType.JavaScript -> "JavaScript API reference (${if (code.enabled) "active" else "off"})"
            CodeModeType.AgslShader -> "AGSL quick reference (${if (code.enabled) "active" else "off"})"
          }
          Text(
            text = refTitle,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Icon(
            imageVector = if (showReference) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = null,
          )
        }
        AnimatedVisibility(visible = showReference) {
          Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            val body = when (code.mode) {
              CodeModeType.RuleScript -> """
Variables (read-only):
  r, g, b, a        Source channels (0..1)
  L, C, h           OKLCh values (h in 0..360)
  u, v, x, y        Normalized (0..1) and pixel coords
  edge              Sobel edge strength (0..1)
  dist              1+JFA signed distance (px)
  baseR,baseG,baseB Nearest palette color

Outputs:
  outR, outG, outB, outA

Functions:
  luminance(r,g,b)  clamp(v,lo,hi)  mix(a,b,t)
  step(edge,x)      smoothstep(e0,e1,x)
  abs(x) min(a,b) max(a,b) sqrt(x)
  snap(r,g,b)       Sets baseR/G/B to nearest swatch
  ciede(r1,g1,b1, r2,g2,b2)  CIEDE2000 delta-E
              """.trimIndent()
              CodeModeType.JavaScript -> """
Entry point:
  function render(api) { ... }

API objects (also available as globals):
  ctx       Canvas 2D (clear, fillCircle, fillRoundRect,
            fillLinearGradient, beginPath, fill, stroke,
            drawSource, drawText, save/restore/rotate)
  pixels    map((hex,x,y,a,meta) => hex), getHex/setHex,
            getRGBA/setRGBA, edgeAt, sdfAt, isSubject
  color     ensureContrast(fg,bg,minL), deltaL, deltaE,
            contrastRatio, nearestPalette, shiftLightness,
            mix, toOklab/toOklch, fromOklab/fromOklch
  svg       rect, circle, ellipse, line, polygon, path,
            clear, toString  (exports directly as SVG)
  subject   hasSubject, color, adjacentColor, plateColor,
            deltaLAdjacent, deltaEAdjacent, deltaLPlate
  pixelInfo isPixelArt, blockWidth, gridWidth, gridHeight
  app       name, packageName, componentName, isAdaptive
  palette   Active hex array    swatches   Detected list
              """.trimIndent()
              CodeModeType.AgslShader -> """
Available uniforms:
  uniform shader iconTex;
  uniform float2 resolution;

Entry point:
  half4 main(float2 coord)

Use iconTex.eval(coord) to read the current icon pixel.
Requires Android 13 (API 33) or newer for GPU execution.
              """.trimIndent()
            }
            Text(
              text = body,
              style = MonoCodeStyle,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(12.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun PresetChip(
  title: String,
  tag: String,
  onClick: () -> Unit,
) {
  Surface(
    color = MaterialTheme.colorScheme.surface,
    shape = RoundedCornerShape(8.dp),
    modifier = Modifier
      .minimumInteractiveComponentSize()
      .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
      .clip(RoundedCornerShape(8.dp))
      .clickable(onClick = onClick)
      .testTag(tag),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
    )
  }
}
