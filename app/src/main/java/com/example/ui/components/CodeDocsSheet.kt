package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.CodeModeType
import com.example.ui.theme.MonoCodeStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CodeDocsSheet(
  initialMode: CodeModeType,
  onLoadExample: (String, CodeModeType) -> Unit,
  onDismiss: () -> Unit,
) {
  var selectedTab by remember(initialMode) { mutableStateOf(initialMode) }
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .fillMaxHeight(0.88f)
        .padding(horizontal = 20.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text("Code language docs", style = MaterialTheme.typography.titleLarge)
        IconButton(onClick = onDismiss, modifier = Modifier.testTag("docs_close_button")) {
          Icon(Icons.Outlined.Close, contentDescription = "Close documentation")
        }
      }

      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
      ) {
        CodeModeType.entries.forEach { mode ->
          FilterChip(
            selected = selectedTab == mode,
            onClick = { selectedTab = mode },
            label = { Text(mode.label) },
            modifier = Modifier.testTag("docs_tab_${mode.name.lowercase()}"),
          )
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outline)

      LazyColumn(
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        when (selectedTab) {
          CodeModeType.RuleScript -> {
          item {
            DocSection(
              title = "How Rule Script runs",
              body = "Your script runs once per pixel inside a local sandbox on a background thread. " +
                "Each pixel starts with outR, outG, outB, and outA set to the source pixel, and " +
                "returns those values when the script finishes or hits return. " +
                "Scripts cannot access files, network, or Android APIs, and stop automatically " +
                "if they exceed 480 instructions per pixel or 64 million total instructions.",
            )
          }

          item {
            DocSection(
              title = "Syntax",
              body = "Rule Script uses C-style statements with semicolons and braces. All numbers are 32-bit floats.",
            )
            Spacer(modifier = Modifier.height(6.dp))
            DocCodeBlock(
              code = """
// Single-line comment
let lum = luminance(r, g, b);

if (a < 0.08) {
  return;
} else if (lum > 0.72) {
  outR = baseR;
  outG = baseG;
  outB = baseB;
} else {
  outR = 0.55;
  outG = 0.29;
  outB = 0.41;
}
              """.trimIndent(),
            )
          }

          item {
            DocSection(
              title = "Operators",
              body = "Arithmetic: +  -  *  /  (division by zero evaluates to 0)\n" +
                "Compare: <  <=  >  >=  ==  !=  (returns 1 for true, 0 for false)\n" +
                "Logic: &&  ||  !  (short-circuit; any non-zero value is true)\n" +
                "Precedence from highest to lowest: unary (-, !), * /, + -, compare, &&, ||.",
            )
          }

          item {
            DocSection(
              title = "Built-in variables",
              body = "Read-only inputs come from the current pixel after framing and optional filtering:",
            )
            Spacer(modifier = Modifier.height(6.dp))
            DocCodeBlock(
              code = """
r, g, b, a        Source channels, 0.0 to 1.0
L                 OKLab lightness, 0.0 to 1.0
C                 OKLab chroma (saturation), ~0.0 to 0.4
h                 OKLCh hue angle, 0.0 to 360.0 deg
x, y              Pixel coordinates (integers as float)
gx, gy            Logical pixel grid coordinates
u, v              Normalized coords, 0.0 to 1.0
edge              Sobel edge strength, 0.0 to 1.0
dist              1+JFA signed distance in px
                  (negative inside art, 0 on edge, + outside)
idx               Flat pixel index (y * width + x)
isPixelArt        1.0 if a pixel grid was detected, else 0.0
pixelBlock        Detected cell size in pixels (1.0 if smooth)
gridW, gridH      Logical pixel grid dimensions
uniqueColors      Unique opaque color count in framed source
baseR,baseG,baseB Nearest color in active palette (0..1)

Outputs (writable):
outR, outG, outB, outA   Clamped to 0.0..1.0 on write
              """.trimIndent(),
            )
          }

          item {
            DocSection(
              title = "Built-in functions",
              body = "Every function takes float arguments and returns a float.",
            )
            Spacer(modifier = Modifier.height(6.dp))
            DocCodeBlock(
              code = """
luminance(r, g, b)           0.2126*r + 0.7152*g + 0.0722*b
clamp(v, lo, hi)             Limits v between lo and hi
mix(a, b, t)                 Linear blend, t clamped to 0..1
step(edge, x)                0 if x < edge, else 1
smoothstep(e0, e1, x)        Smooth 0..1 ramp from e0 to e1
abs(x)  sqrt(x)              Magnitude and safe square root
min(a, b)  max(a, b)         Smaller or larger value
snap(r, g, b)                Updates baseR/baseG/baseB to nearest
                             active palette swatch; returns index
ciede(r1,g1,b1, r2,g2,b2)    Perceptual CIEDE2000 delta-E
              """.trimIndent(),
            )
          }

          item {
            DocSection(
              title = "Limits and safety",
              body = "Max script size: 16 KB\n" +
                "Max statements per script: 128\n" +
                "Max local variables (let): 64\n" +
                "Max instructions per pixel: 480\n" +
                "Note: Loops (for/while) are not included so every script finishes in bounded time.",
            )
          }

          item {
            Text("Worked examples", style = MaterialTheme.typography.titleMedium)
          }

          item {
            DocExampleCard(
              title = "Keep white bright, tint shadows plum",
              summary = "Uses OKLab lightness and Sobel edges to separate highlights, midtones, and outlines.",
              code = """
if (a < 0.08) { return; }
if (edge > 0.35) {
  outR = 0.55; outG = 0.29; outB = 0.41;
  return;
}
if (L > 0.82) {
  outR = 1.00; outG = 0.97; outB = 0.98;
} else if (C > 0.08 && h > 180 && h < 270) {
  outR = 0.74; outG = 0.89; outB = 0.97;
} else if (L > 0.45) {
  outR = 0.97; outG = 0.66; outB = 0.78;
} else {
  outR = 0.55; outG = 0.29; outB = 0.41;
}
              """.trimIndent(),
              onLoad = {
                onLoadExample(it, CodeModeType.RuleScript)
                onDismiss()
              },
            )
          }

          item {
            DocExampleCard(
              title = "Target one hex-like color using ciede()",
              summary = "Recolors pixels perceptually close to pure crimson (0.84, 0.15, 0.20) while snapping the rest.",
              code = """
if (a < 0.05) { return; }
let d = ciede(r, g, b, 0.84, 0.15, 0.20);
if (d < 22.0) {
  outR = 0.97; outG = 0.66; outB = 0.78;
} else {
  outR = mix(baseR, r, 0.25);
  outG = mix(baseG, g, 0.25);
  outB = mix(baseB, b, 0.25);
}
              """.trimIndent(),
              onLoad = {
                onLoadExample(it, CodeModeType.RuleScript)
                onDismiss()
              },
            )
          }

          item {
            DocExampleCard(
              title = "Top-to-bottom badge fade",
              summary = "Blends the active palette swatch with a subtle vertical highlight using v.",
              code = """
if (a < 0.08) { return; }
let lift = (1.0 - v) * 0.18;
outR = clamp(baseR + lift, 0.0, 1.0);
outG = clamp(baseG + lift, 0.0, 1.0);
outB = clamp(baseB + lift, 0.0, 1.0);
              """.trimIndent(),
              onLoad = {
                onLoadExample(it, CodeModeType.RuleScript)
                onDismiss()
              },
            )
          }

          item {
            DocSection(
              title = "Debugging and performance tips",
              body = "1. Start with: if (a < 0.08) { return; } to skip transparent background pixels.\n" +
                "2. Prefer L, C, h over repeated ciede() calls inside the main branch; ciede() does more math per pixel.\n" +
                "3. baseR, baseG, baseB are already computed for the current pixel when a palette is active. Only call snap(r, g, b) if you modify r, g, b first.\n" +
                "4. Tap Last ok to roll back to the previous working version if a syntax or variable error shows up.",
            )
          }
          }
          CodeModeType.JavaScript -> {
            item {
              DocSection(
                title = "How JavaScript mode runs",
                body = "Zushiki runs JavaScript (ES6 subset: let/const, arrow functions, destructuring, Map, Set, template strings, " +
                  "constructor functions) offline inside a sandboxed Mozilla Rhino 1.7.15 interpreter. Define function render(api) { ... }. " +
                  "Note: use constructor functions instead of the ES6 class keyword. " +
                  "In JavaScript mode, your script owns center-subject contrast decisions directly; the automatic contrast slider is paused. " +
                  "Use All apps to share one script across your pack, or This app to override a single icon.",
              )
            }

            item {
              DocSection(
                title = "Sandbox limits",
                body = "Max script size: 64 KB\n" +
                  "Max instructions per run: 18,000,000\n" +
                  "Wall-clock timeout: 2,000 ms (cancelled automatically if you type again)\n" +
                  "Access blocked: Java classes, filesystem, network, and Android APIs.",
              )
            }

            item {
              DocSection(
                title = "Canvas 2D (ctx)",
                body = "Draw icons from scratch or layer shapes over the source artwork.",
              )
              Spacer(modifier = Modifier.height(6.dp))
              DocCodeBlock(
                code = """
ctx.fillStyle = "#F7A8C8";   // #RGB, #ARGB, #RRGGBB, #AARRGGBB
ctx.strokeStyle = "#8C4A68";
ctx.lineWidth = 6;
ctx.globalAlpha = 1.0;

ctx.clear("#00000000");
ctx.drawSource(1.0, 1.0);
ctx.fillRect(x, y, w, h);
ctx.fillRoundRect(x, y, w, h, radius);
ctx.strokeRoundRect(x, y, w, h, radius);
ctx.fillCircle(cx, cy, r);
ctx.strokeCircle(cx, cy, r);
ctx.fillEllipse(cx, cy, rx, ry);
ctx.drawLine(x1, y1, x2, y2);
ctx.fillLinearGradient(x1, y1, x2, y2, c1, c2);
ctx.fillRadialGradient(cx, cy, r, c1, c2);
ctx.fillPolygon([[x, y], ...]);
ctx.beginPath(); ctx.moveTo(x, y); ctx.lineTo(x, y);
ctx.quadraticCurveTo(cpx, cpy, x, y);
ctx.bezierCurveTo(c1x, c1y, c2x, c2y, x, y);
ctx.arc(cx, cy, r, startRad, endRad);
ctx.closePath(); ctx.fill(); ctx.stroke();
ctx.drawText("AB", x, y, pixelScale);
ctx.save(); ctx.translate(dx, dy); ctx.rotate(rad); ctx.scale(sx, sy); ctx.restore();
                """.trimIndent(),
              )
            }

            item {
              DocSection(
                title = "Pixels, color, and contrast APIs",
                body = "Process every pixel with direct OKLab, CIEDE2000, edge, SDF, and center-subject info.",
              )
              Spacer(modifier = Modifier.height(6.dp))
              DocCodeBlock(
                code = """
pixels.map((hex, x, y, a, meta) => {
  // meta: { edge, sdf, u, v, isSubject }
  // return hex string to write, or null for transparent
  return hex;
});
pixels.getHex(x, y) / pixels.setHex(x, y, hex, a)
pixels.getRGBA(x, y) / pixels.setRGBA(x, y, r, g, b, a)
pixels.edgeAt(x, y) / pixels.sdfAt(x, y) / pixels.isSubject(x, y)

color.ensureContrast(fgHex, bgHex, minDeltaL)
color.deltaL(c1, c2) / color.deltaE(c1, c2)
color.contrastRatio(c1, c2)  // WCAG 1..21
color.nearestPalette(hex) / color.shiftLightness(hex, dL)
color.mix(c1, c2, t) / color.luminance(hex)
color.toOklab(hex) / color.toOklch(hex)
color.fromOklab(L, a, b) / color.fromOklch(L, C, h)
                """.trimIndent(),
              )
            }

            item {
              DocSection(
                title = "Vector SVG emitter and metadata",
                body = "Calling any svg.* method renders the shapes on the preview and exports raw vector XML when you pick Vector SVG export.",
              )
              Spacer(modifier = Modifier.height(6.dp))
              DocCodeBlock(
                code = """
svg.clear();
svg.rect(x, y, w, h, fill, stroke, strokeW, rx);
svg.circle(cx, cy, r, fill, stroke, strokeW);
svg.ellipse(cx, cy, rx, ry, fill, stroke, strokeW);
svg.line(x1, y1, x2, y2, stroke, strokeW);
svg.polygon([[x1, y1], ...], fill, stroke, strokeW);
svg.path("M 40 40 L 120 40 Z", fill, stroke, strokeW);
svg.toString();  // Returns standalone SVG XML

subject   { hasSubject, color, adjacentColor, plateColor,
            deltaLAdjacent, deltaEAdjacent, deltaLPlate }
pixelInfo { isPixelArt, blockWidth, gridWidth, gridHeight, uniqueOpaqueColors }
app       { name, packageName, componentName, isAdaptive }
palette   ["#FFF8FA", "#F7A8C8", ...]
                """.trimIndent(),
              )
            }

            item {
              Text("Worked examples", style = MaterialTheme.typography.titleMedium)
            }

            item {
              DocExampleCard(
                title = "Separate light center subject from white plate",
                summary = "Fixes white-cyan icons vanishing on white plates using color.ensureContrast().",
                code = """
function render(api) {
  const { pixels, color, subject, plateColor, transparentBackground } = api;
  const ref = transparentBackground ? subject.adjacentColor : plateColor;
  const lifted = subject.hasSubject
    ? color.ensureContrast(subject.color, ref, 0.30)
    : null;

  pixels.map((hex, x, y, a, meta) => {
    if (a < 18) return null;
    if (meta.isSubject && lifted && color.deltaL(hex, ref) < 0.30) {
      return color.mix(hex, lifted, 0.85);
    }
    return hex;
  });
}
                """.trimIndent(),
                onLoad = {
                  onLoadExample(it, CodeModeType.JavaScript)
                  onDismiss()
                },
              )
            }

            item {
              DocExampleCard(
                title = "Draw a monogram emblem from scratch",
                summary = "One shared script generates a distinct icon for every app using app.name.",
                code = """
function render(api) {
  const { ctx, app, palette, width, height } = api;
  const ink = palette[palette.length - 1] || "#8C4A68";
  ctx.clear("#00000000");
  ctx.fillLinearGradient(0, 0, width, height, palette[1] || "#F7A8C8", palette[2] || "#BCE4F7");
  ctx.fillStyle = "#FFF8FA";
  ctx.fillCircle(width * 0.5, height * 0.5, width * 0.30);
  ctx.strokeStyle = ink;
  ctx.lineWidth = 6;
  ctx.strokeCircle(width * 0.5, height * 0.5, width * 0.30);
  const tag = (app.name || "A").slice(0, 2).toUpperCase();
  ctx.fillStyle = ink;
  ctx.drawText(tag, width * 0.5 - tag.length * 14, height * 0.5 - 18, 7);
}
                """.trimIndent(),
                onLoad = {
                  onLoadExample(it, CodeModeType.JavaScript)
                  onDismiss()
                },
              )
            }
          }
          CodeModeType.AgslShader -> {
          item {
            DocSection(
              title = "How AGSL shaders run",
              body = "AGSL (Android Graphics Shading Language) runs directly on the GPU on Android 13 (API 33) and newer. " +
                "It runs as a final pass after color remapping and icon shape framing. " +
                "On Android 12 and below, Zushiki shows a notice and keeps the CPU render so your pack still previews cleanly.",
            )
          }

          item {
            DocSection(
              title = "Required uniforms and entry point",
              body = "Every shader must declare iconTex and return half4 from main(float2 coord). " +
                "resolution is optional and holds the output width and height in pixels.",
            )
            Spacer(modifier = Modifier.height(6.dp))
            DocCodeBlock(
              code = """
uniform shader iconTex;
uniform float2 resolution;

half4 main(float2 coord) {
  half4 src = iconTex.eval(coord);
  return src;
}
              """.trimIndent(),
            )
          }

          item {
            DocSection(
              title = "Alpha and color notes",
              body = "AGSL outputs premultiplied alpha. When changing rgb on translucent edge pixels, " +
                "multiply your new color by src.a before returning half4(col * src.a, src.a), " +
                "otherwise edges show bright halos against dark wallpapers.",
            )
          }

          item {
            DocExampleCard(
              title = "Soft vignette + contrast lift",
              summary = "Boosts midtone clarity and slightly deepens the icon border.",
              code = """
uniform shader iconTex;
uniform float2 resolution;

half4 main(float2 coord) {
  half4 src = iconTex.eval(coord);
  if (src.a < 0.02) { return half4(0.0); }
  float2 uv = coord / resolution - 0.5;
  float vig = 1.0 - dot(uv, uv) * 0.45;
  half3 rgb = src.rgb / max(src.a, 0.001);
  rgb = clamp((rgb - 0.5) * 1.15 + 0.5, 0.0, 1.0) * vig;
  return half4(rgb * src.a, src.a);
}
              """.trimIndent(),
              onLoad = {
                onLoadExample(it, CodeModeType.AgslShader)
                onDismiss()
              },
            )
          }

          item {
            DocSection(
              title = "Common shader errors",
              body = "Missing return type or semicolon: every statement ends with ';' and main returns half4.\n" +
                "Type mismatch: AGSL is strict about half vs float literals; mix(half3, half3, float) works when matching types.\n" +
                "Unknown uniform: only iconTex and resolution are bound by Zushiki.",
            )
          }
          }
        }
      }
    }
  }
}

@Composable
private fun DocSection(
  title: String,
  body: String,
) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(
      text = title,
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onSurface,
    )
    Text(
      text = body,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun DocCodeBlock(code: String) {
  Surface(
    color = MaterialTheme.colorScheme.surface,
    shape = RoundedCornerShape(8.dp),
    modifier = Modifier
      .fillMaxWidth()
      .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
  ) {
    Text(
      text = code,
      style = MonoCodeStyle,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier
        .background(MaterialTheme.colorScheme.surface)
        .padding(10.dp),
    )
  }
}

@Composable
private fun DocExampleCard(
  title: String,
  summary: String,
  code: String,
  onLoad: (String) -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
      .padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.weight(1f),
      )
      TextButton(onClick = { onLoad(code) }) {
        Text("Load")
      }
    }
    Text(
      text = summary,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    DocCodeBlock(code)
  }
}
