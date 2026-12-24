package com.example.engine

/**
 * Starter JavaScript presets and context-aware autocomplete suggestions
 * for the Code tab editor.
 */
object JsCodeCatalog {
  data class JsPreset(
    val id: String,
    val title: String,
    val summary: String,
    val code: String,
  )

  data class AutocompleteItem(
    val label: String,
    val insertText: String,
    val kind: String, // "fn", "var", "kw"
    val detail: String,
  )

  val Presets = listOf(
    JsPreset(
      id = "js_universal",
      title = "Universal Adaptive",
      summary = "One script for every app: checks center subject contrast and snaps colors cleanly.",
      code = """
// Runs on every app in your pack. Uses full ES6 JavaScript.
function render(api) {
  const { pixels, color, subject, palette, plateColor } = api;
  const fgTarget = subject.hasSubject
    ? color.ensureContrast(subject.color, plateColor, 0.28)
    : null;

  pixels.map((hex, x, y, a, meta) => {
    if (a < 20) return null;
    if (meta.edge > 0.38) return palette[palette.length - 1] || "#8C4A68";
    // Keep the center subject distinct from adjacent light tints/white plate.
    if (meta.isSubject && fgTarget && color.deltaL(hex, plateColor) < 0.22) {
      return fgTarget;
    }
    const base = color.nearestPalette(hex);
    return color.deltaL(base, plateColor) < 0.14 && meta.edge > 0.15
      ? color.shiftLightness(base, -0.18)
      : base;
  });
}
      """.trimIndent(),
    ),
    JsPreset(
      id = "js_from_scratch",
      title = "Draw From Scratch",
      summary = "Builds a custom emblem using app initials, Canvas 2D gradients, and shapes.",
      code = """
// Draw an icon from scratch for any app using ctx + app.name.
function render(api) {
  const { ctx, app, palette, width, height } = api;
  const bgA = palette[1] || "#F7A8C8";
  const bgB = palette[2] || "#BCE4F7";
  const ink = palette[palette.length - 1] || "#8C4A68";

  ctx.clear("#00000000");
  ctx.fillLinearGradient(0, 0, width, height, bgA, bgB);

  const cx = width * 0.5;
  const cy = height * 0.5;
  ctx.fillStyle = "#FFF8FA";
  ctx.fillCircle(cx, cy, width * 0.30);

  ctx.strokeStyle = ink;
  ctx.lineWidth = 6;
  ctx.strokeCircle(cx, cy, width * 0.30);

  const tag = (app.name || "A").slice(0, 2).toUpperCase();
  ctx.fillStyle = ink;
  ctx.drawText(tag, cx - (tag.length * 14), cy - 18, 7);
}
      """.trimIndent(),
    ),
    JsPreset(
      id = "js_subject_guard",
      title = "Subject Contrast Guard",
      summary = "Detects white-cyan on white collisions and separates the center subject in OKLab.",
      code = """
function render(api) {
  const { pixels, color, subject, plateColor, transparentBackground } = api;
  const ref = transparentBackground ? subject.adjacentColor : plateColor;
  const minGap = 0.32;
  const separated = subject.hasSubject
    ? color.ensureContrast(subject.color, ref, minGap)
    : null;

  pixels.map((hex, x, y, a, meta) => {
    if (a < 18) return null;
    if (meta.isSubject && separated) {
      const gap = color.deltaL(hex, ref);
      if (gap < minGap) {
        return color.mix(hex, separated, 0.85);
      }
    }
    return hex;
  });
}
      """.trimIndent(),
    ),
    JsPreset(
      id = "js_svg_crest",
      title = "SVG Vector Crest",
      summary = "Emits real vector SVG shapes that also export losslessly as SVG.",
      code = """
function render(api) {
  const { svg, palette, width, height } = api;
  const w = width;
  const h = height;
  const ink = palette[palette.length - 1] || "#8C4A68";
  const accent = palette[1] || "#F7A8C8";
  const sky = palette[2] || "#BCE4F7";

  svg.clear();
  svg.circle(w * 0.5, h * 0.5, w * 0.34, sky, ink, 6);
  svg.polygon(
    [[w * 0.5, h * 0.24], [w * 0.68, h * 0.58], [w * 0.32, h * 0.58]],
    accent,
    ink,
    5,
  );
  svg.circle(w * 0.5, h * 0.52, w * 0.08, "#FFF8FA", ink, 4);
}
      """.trimIndent(),
    ),
    JsPreset(
      id = "js_pixel_recolor",
      title = "Pixel Grid Recolor",
      summary = "Branches on detected pixel art and recolors using ES6 Map lookup.",
      code = """
function render(api) {
  const { pixels, pixelInfo, color, palette } = api;
  const remap = new Map();
  const [cream, pink, sky, plum] = [
    palette[0] || "#FFF8FA",
    palette[1] || "#F7A8C8",
    palette[2] || "#BCE4F7",
    palette[3] || "#8C4A68",
  ];

  pixels.map((hex, x, y, a, meta) => {
    if (a < 24) return null;
    if (!remap.has(hex)) {
      const [L, C, h] = color.toOklch(hex);
      if (pixelInfo.isPixelArt && meta.edge > 0.45) remap.set(hex, plum);
      else if (L > 0.85) remap.set(hex, cream);
      else if (C > 0.07 && h >= 170 && h <= 270) remap.set(hex, sky);
      else if (L > 0.42) remap.set(hex, pink);
      else remap.set(hex, plum);
    }
    return remap.get(hex);
  });
}
      """.trimIndent(),
    ),
  )

  private val memberSuggestions: Map<String, List<AutocompleteItem>> = mapOf(
    "ctx" to listOf(
      AutocompleteItem("clear", "clear(\"#00000000\");", "fn", "Clear canvas"),
      AutocompleteItem("fillStyle", "fillStyle = \"#F7A8C8\";", "var", "Fill color"),
      AutocompleteItem("strokeStyle", "strokeStyle = \"#8C4A68\";", "var", "Stroke color"),
      AutocompleteItem("lineWidth", "lineWidth = 6;", "var", "Stroke width"),
      AutocompleteItem("globalAlpha", "globalAlpha = 0.8;", "var", "Opacity 0..1"),
      AutocompleteItem("fillCircle", "fillCircle(cx, cy, r);", "fn", "Draw filled circle"),
      AutocompleteItem("strokeCircle", "strokeCircle(cx, cy, r);", "fn", "Draw circle outline"),
      AutocompleteItem("fillRect", "fillRect(x, y, w, h);", "fn", "Draw rectangle"),
      AutocompleteItem("fillRoundRect", "fillRoundRect(x, y, w, h, 24);", "fn", "Rounded rect"),
      AutocompleteItem("drawLine", "drawLine(x1, y1, x2, y2);", "fn", "Draw line"),
      AutocompleteItem("fillPolygon", "fillPolygon([[x, y]]);", "fn", "Filled polygon"),
      AutocompleteItem("fillLinearGradient", "fillLinearGradient(0, 0, width, height, c1, c2);", "fn", "Linear gradient"),
      AutocompleteItem("fillRadialGradient", "fillRadialGradient(cx, cy, r, c1, c2);", "fn", "Radial gradient"),
      AutocompleteItem("drawSource", "drawSource(1.0, 1.0);", "fn", "Draw original icon"),
      AutocompleteItem("drawText", "drawText(text, x, y, 6);", "fn", "Pixel monogram"),
      AutocompleteItem("beginPath", "beginPath();", "fn", "Start custom path"),
      AutocompleteItem("moveTo", "moveTo(x, y);", "fn", "Move path cursor"),
      AutocompleteItem("lineTo", "lineTo(x, y);", "fn", "Line segment"),
      AutocompleteItem("quadraticCurveTo", "quadraticCurveTo(cpx, cpy, x, y);", "fn", "Quad curve"),
      AutocompleteItem("bezierCurveTo", "bezierCurveTo(cp1x, cp1y, cp2x, cp2y, x, y);", "fn", "Cubic curve"),
      AutocompleteItem("arc", "arc(cx, cy, r, 0, Math.PI * 2);", "fn", "Arc segment"),
      AutocompleteItem("fill", "fill();", "fn", "Fill path"),
      AutocompleteItem("stroke", "stroke();", "fn", "Stroke path"),
      AutocompleteItem("save", "save();", "fn", "Save transform"),
      AutocompleteItem("restore", "restore();", "fn", "Restore transform"),
      AutocompleteItem("translate", "translate(tx, ty);", "fn", "Offset origin"),
      AutocompleteItem("rotate", "rotate(rad);", "fn", "Rotate canvas"),
      AutocompleteItem("scale", "scale(sx, sy);", "fn", "Scale canvas"),
    ),
    "color" to listOf(
      AutocompleteItem("ensureContrast", "ensureContrast(fg, bg, 0.28)", "fn", "Separate OKLab L"),
      AutocompleteItem("deltaL", "deltaL(c1, c2)", "fn", "OKLab |ΔL|"),
      AutocompleteItem("deltaE", "deltaE(c1, c2)", "fn", "CIEDE2000 ΔE"),
      AutocompleteItem("contrastRatio", "contrastRatio(c1, c2)", "fn", "WCAG 1..21 ratio"),
      AutocompleteItem("nearestPalette", "nearestPalette(hex)", "fn", "Snap to palette"),
      AutocompleteItem("shiftLightness", "shiftLightness(hex, -0.15)", "fn", "Adjust OKLab L"),
      AutocompleteItem("mix", "mix(c1, c2, 0.5)", "fn", "Blend two colors"),
      AutocompleteItem("toOklch", "toOklch(hex)", "fn", "[L, C, h]"),
      AutocompleteItem("toOklab", "toOklab(hex)", "fn", "[L, a, b]"),
      AutocompleteItem("fromOklch", "fromOklch(L, C, h)", "fn", "OKLCh to hex"),
      AutocompleteItem("fromOklab", "fromOklab(L, a, b)", "fn", "OKLab to hex"),
      AutocompleteItem("luminance", "luminance(hex)", "fn", "Relative lum"),
      AutocompleteItem("hex", "hex(r, g, b)", "fn", "RGB 0..255 to hex"),
    ),
    "pixels" to listOf(
      AutocompleteItem("map", "map((hex, x, y, a, meta) => {\n  return hex;\n});", "fn", "Transform all px"),
      AutocompleteItem("getHex", "getHex(x, y)", "fn", "Source pixel hex"),
      AutocompleteItem("setHex", "setHex(x, y, \"#F7A8C8\", 255);", "fn", "Write pixel hex"),
      AutocompleteItem("getRGBA", "getRGBA(x, y)", "fn", "[r, g, b, a]"),
      AutocompleteItem("setRGBA", "setRGBA(x, y, r, g, b, a);", "fn", "Write RGBA"),
      AutocompleteItem("edgeAt", "edgeAt(x, y)", "fn", "Sobel edge 0..1"),
      AutocompleteItem("sdfAt", "sdfAt(x, y)", "fn", "1+JFA distance px"),
      AutocompleteItem("isSubject", "isSubject(x, y)", "fn", "Center subject mask"),
      AutocompleteItem("fillFromSource", "fillFromSource();", "fn", "Reset out to src"),
    ),
    "svg" to listOf(
      AutocompleteItem("circle", "circle(cx, cy, r, fill, stroke, 5);", "fn", "SVG circle"),
      AutocompleteItem("rect", "rect(x, y, w, h, fill, stroke, 5, 16);", "fn", "SVG rect"),
      AutocompleteItem("ellipse", "ellipse(cx, cy, rx, ry, fill, stroke, 4);", "fn", "SVG ellipse"),
      AutocompleteItem("line", "line(x1, y1, x2, y2, stroke, 5);", "fn", "SVG line"),
      AutocompleteItem("polygon", "polygon([[x1, y1], [x2, y2], [x3, y3]], fill, stroke, 4);", "fn", "SVG polygon"),
      AutocompleteItem("path", "path(\"M 40 40 L 120 40 Z\", fill, stroke, 4);", "fn", "SVG path d"),
      AutocompleteItem("clear", "clear();", "fn", "Clear SVG shapes"),
      AutocompleteItem("toString", "toString()", "fn", "Raw SVG XML"),
    ),
    "subject" to listOf(
      AutocompleteItem("hasSubject", "hasSubject", "var", "Subject detected"),
      AutocompleteItem("color", "color", "var", "Center dominant hex"),
      AutocompleteItem("adjacentColor", "adjacentColor", "var", "Neighbor ring hex"),
      AutocompleteItem("plateColor", "plateColor", "var", "Background plate"),
      AutocompleteItem("deltaLAdjacent", "deltaLAdjacent", "var", "OKLab gap vs ring"),
      AutocompleteItem("deltaEAdjacent", "deltaEAdjacent", "var", "ΔE vs ring"),
      AutocompleteItem("deltaLPlate", "deltaLPlate", "var", "OKLab gap vs plate"),
    ),
    "pixelInfo" to listOf(
      AutocompleteItem("isPixelArt", "isPixelArt", "var", "Detected pixel grid"),
      AutocompleteItem("blockWidth", "blockWidth", "var", "Cell width px"),
      AutocompleteItem("gridWidth", "gridWidth", "var", "Logical grid W"),
      AutocompleteItem("gridHeight", "gridHeight", "var", "Logical grid H"),
      AutocompleteItem("uniqueOpaqueColors", "uniqueOpaqueColors", "var", "Exact color count"),
    ),
    "app" to listOf(
      AutocompleteItem("name", "name", "var", "App display name"),
      AutocompleteItem("packageName", "packageName", "var", "Android package"),
      AutocompleteItem("componentName", "componentName", "var", "Activity component"),
      AutocompleteItem("isAdaptive", "isAdaptive", "var", "Adaptive mode flag"),
    ),
  )

  private val topLevelSuggestions = listOf(
    AutocompleteItem("function render", "function render(api) {\n  const { ctx, pixels, color, subject, palette } = api;\n  \n}", "kw", "Entry function"),
    AutocompleteItem("ctx", "ctx.", "var", "Canvas 2D API"),
    AutocompleteItem("pixels", "pixels.", "var", "Pixel buffer API"),
    AutocompleteItem("color", "color.", "var", "OKLab & contrast"),
    AutocompleteItem("svg", "svg.", "var", "Vector SVG builder"),
    AutocompleteItem("subject", "subject.", "var", "Center subject info"),
    AutocompleteItem("pixelInfo", "pixelInfo.", "var", "Pixel grid info"),
    AutocompleteItem("app", "app.", "var", "Current app meta"),
    AutocompleteItem("palette", "palette", "var", "Active hex array"),
    AutocompleteItem("swatches", "swatches", "var", "Detected swatches"),
    AutocompleteItem("plateColor", "plateColor", "var", "Plate hex color"),
    AutocompleteItem("const", "const ", "kw", "Immutable binding"),
    AutocompleteItem("let", "let ", "kw", "Block variable"),
    AutocompleteItem("new Map()", "new Map()", "kw", "ES6 Map"),
    AutocompleteItem("new Set()", "new Set()", "kw", "ES6 Set"),
    AutocompleteItem("Math", "Math.", "var", "Math helpers"),
    AutocompleteItem("console.log", "console.log()", "fn", "Debug output"),
  )

  /**
   * Computes context-aware completions based on the text before [cursorIndex].
   */
  fun suggest(source: String, cursorIndex: Int): List<AutocompleteItem> {
    val safeCursor = cursorIndex.coerceIn(0, source.length)
    val before = source.substring(0, safeCursor)
    val memberMatch = Regex("([A-Za-z_][A-Za-z0-9_]*)\\.([A-Za-z0-9_]*)$").find(before)
    if (memberMatch != null) {
      val obj = memberMatch.groupValues[1]
      val prefix = memberMatch.groupValues[2].lowercase()
      val list = memberSuggestions[obj].orEmpty()
      return if (prefix.isEmpty()) list.take(10) else list.filter { it.label.lowercase().startsWith(prefix) }.take(10)
    }
    val wordMatch = Regex("([A-Za-z_][A-Za-z0-9_]*)$").find(before)
    val prefix = wordMatch?.groupValues?.get(1)?.lowercase().orEmpty()
    return if (prefix.isEmpty()) {
      topLevelSuggestions.take(8)
    } else {
      topLevelSuggestions.filter { it.label.lowercase().startsWith(prefix) }.take(10)
    }
  }

  /**
   * Returns (newSource, newCursor) inserting [item] cleanly over any partial word at cursor.
   */
  fun applyCompletion(source: String, cursorIndex: Int, item: AutocompleteItem): Pair<String, Int> {
    val safeCursor = cursorIndex.coerceIn(0, source.length)
    val before = source.substring(0, safeCursor)
    val after = source.substring(safeCursor)
    val wordLen = Regex("([A-Za-z0-9_]+)$").find(before)?.value?.length ?: 0
    val start = (safeCursor - wordLen).coerceAtLeast(0)
    val nextText = source.substring(0, start) + item.insertText + after
    val nextCursor = (start + item.insertText.length).coerceIn(0, nextText.length)
    return nextText to nextCursor
  }
}
