# Zushiki Code Language Guide

Zushiki includes three local languages for defining custom icon pack rules: **Rule Script** (bounded per-pixel CPU sandbox), **JavaScript (ES6)** (full offline JS runtime with Canvas 2D, pixel buffers, contrast helpers, and SVG export), and **AGSL Shaders** (GPU post-pass on Android 13 / API 33 and newer).

---

## 1. Rule Script

Rule Script runs once per pixel on a background thread after framing and optional filtering (guided filter / OKLab-SLIC). Each pixel starts with `outR`, `outG`, `outB`, and `outA` copied from the source pixel. When your script finishes or executes `return;`, those four values are clamped to `0.0..1.0` and written to the output buffer.

### Sandbox limits

| Limit | Value |
| --- | --- |
| Script size | 16 KB |
| Statements per script | 128 |
| Local variables (`let`) | 64 |
| Instructions per pixel | 480 |
| Total instructions per icon | 64,000,000 |

There are no loops (`for` / `while`), file I/O, or network calls. Every script finishes in bounded time and responds to cancellation.

### Syntax

Statements end with `;`. Blocks use `{` and `}`. Comments start with `//`. All numbers are 32-bit floats.

```c
// Skip transparent pixels early.
if (a < 0.08) {
  return;
}

let lum = luminance(r, g, b);

if (edge > 0.35) {
  outR = 0.55;
  outG = 0.29;
  outB = 0.41;
} else if (lum > 0.75) {
  outR = 1.00;
  outG = 0.97;
  outB = 0.98;
} else {
  outR = baseR;
  outG = baseG;
  outB = baseB;
}
```

### Operators

| Group | Operators | Notes |
| --- | --- | --- |
| Arithmetic | `+` `-` `*` `/` | Division by zero returns `0`. |
| Unary | `-` `!` | `!0` is `1`; any non-zero negated is `0`. |
| Comparison | `<` `<=` `>` `>=` `==` `!=` | Returns `1` (true) or `0` (false). `==` uses a `1e-5` tolerance. |
| Logical | `&&` `||` | Short-circuiting. Any non-zero value counts as true. |

Precedence from highest to lowest: unary (`-`, `!`), multiplicative (`*`, `/`), additive (`+`, `-`), comparison, `&&`, `||`.

### Built-in variables

| Variable | Access | Range | Description |
| --- | --- | --- | --- |
| `r`, `g`, `b`, `a` | Read | `0..1` | Source pixel channels. |
| `L` | Read | `0..1` | OKLab perceptual lightness. |
| `C` | Read | `~0..0.4` | OKLab chroma (saturation). |
| `h` | Read | `0..360` | OKLCh hue angle in degrees. |
| `x`, `y` | Read | `0..w-1`, `0..h-1` | Pixel coordinates. |
| `gx`, `gy` | Read | `0..gridW-1` | Logical pixel grid coordinates (`x / pixelBlock`, `y / pixelBlock`). |
| `u`, `v` | Read | `0..1` | Normalized coordinates (`u=0` left, `v=0` top). |
| `edge` | Read | `0..1` | Sobel edge strength. |
| `dist` | Read | px | 1+JFA signed distance (negative inside opaque art, `0` on edge, positive outside). |
| `idx` | Read | `0..w*h-1` | Flat pixel index (`y * width + x`). |
| `isPixelArt` | Read | `0` or `1` | `1` when a periodic pixel grid was detected, `0` otherwise. |
| `pixelBlock` | Read | `>= 1` | Detected cell size in pixels (`1` for smooth art). |
| `gridW`, `gridH` | Read | `>= 1` | Logical pixel grid dimensions. |
| `uniqueColors` | Read | `>= 0` | Count of unique opaque colors in the framed source. |
| `baseR`, `baseG`, `baseB` | Read | `0..1` | Nearest color in the active palette (or source color if palette is `Detected`). |
| `outR`, `outG`, `outB`, `outA` | Read/Write | `0..1` | Output pixel channels. Clamped on write. |

### Built-in functions

| Signature | Behavior |
| --- | --- |
| `luminance(r, g, b)` | Returns `0.2126*r + 0.7152*g + 0.0722*b`. |
| `clamp(v, lo, hi)` | Clamps `v` between `lo` and `hi`. |
| `mix(a, b, t)` | Linear interpolation between `a` and `b` (`t` clamped to `0..1`). |
| `step(edge, x)` | Returns `0` if `x < edge`, else `1`. |
| `smoothstep(e0, e1, x)` | Smooth Hermite ramp from `0` to `1` between `e0` and `e1`. |
| `abs(x)` | Absolute value. |
| `min(a, b)` / `max(a, b)` | Smaller / larger value. |
| `sqrt(x)` | Square root (`0` for negative inputs). |
| `snap(r, g, b)` | Finds the nearest color in the active palette in OKLab, updates `baseR`, `baseG`, `baseB`, and returns the palette index. |
| `ciede(r1, g1, b1, r2, g2, b2)` | Perceptual CIEDE2000 delta-E difference between two RGB colors. |

### Examples

**Dragon flag color zones**

```c
if (a < 0.08) { return; }
if (edge > 0.36) {
  outR = 0.55; outG = 0.29; outB = 0.41;
  return;
}
if (r > g + 0.14 && r > b + 0.12) {
  outR = 0.97; outG = 0.66; outB = 0.78;
} else if (g > r + 0.08) {
  outR = 0.74; outG = 0.89; outB = 0.97;
} else if (L > 0.80) {
  outR = 1.00; outG = 0.97; outB = 0.98;
} else {
  outR = 0.55; outG = 0.29; outB = 0.41;
}
```

**Target one hue with CIEDE2000**

```c
if (a < 0.05) { return; }
let d = ciede(r, g, b, 0.84, 0.15, 0.20);
if (d < 22.0) {
  outR = 0.97; outG = 0.66; outB = 0.78;
} else {
  outR = mix(baseR, r, 0.25);
  outG = mix(baseG, g, 0.25);
  outB = mix(baseB, b, 0.25);
}
```

**SDF silhouette rim**

```c
if (a < 0.05) { return; }
let rim = smoothstep(-7.0, 0.0, dist);
outR = mix(baseR, 1.00, rim * 0.75);
outG = mix(baseG, 0.96, rim * 0.75);
outB = mix(baseB, 0.98, rim * 0.75);
```

### Performance tips

- Return early on transparent pixels: `if (a < 0.08) { return; }`.
- Use `L`, `C`, and `h` for hue/lightness checks before calling `ciede()`.
- `baseR`, `baseG`, and `baseB` are already populated for the source pixel when a palette is active. Only call `snap()` if you inspect a modified RGB triple.

---

## 2. JavaScript Mode (ES6)

JavaScript Mode runs JavaScript (`let`/`const`, arrow functions, destructuring, template literals, `Map`, `Set`, `Math`, constructor functions) offline inside a sandboxed Mozilla Rhino 1.7.15 interpreter (`VERSION_ES6`, interpreted mode). Use constructor functions instead of the ES6 `class` keyword.

### Pack scope and per-app overrides

- **All apps**: one shared script runs across every icon in the pack (using `app.name`, `app.packageName`, `subject`, and `pixelInfo` to adapt automatically).
- **This app**: optional per-icon override stored with that icon. Tap **Use pack script** to drop the override and return to the shared pack script.

### Sandbox limits

| Limit | Value |
| --- | --- |
| Script size | 64 KB |
| Instructions per run | 18,000,000 |
| Wall-clock timeout | 2,000 ms |
| Java reflection / IO / network | Blocked (`ClassShutter` denies all classes) |

### Entry point and APIs

Define `function render(api) { ... }`. Every property of `api` is also exposed as a top-level global.

- **`ctx` (Canvas 2D software rasterizer)**: `clear(color)`, `drawSource(scale, alpha)`, `fillRect`, `fillRoundRect`, `strokeRoundRect`, `fillCircle`, `strokeCircle`, `fillEllipse`, `drawLine`, `fillLinearGradient`, `fillRadialGradient`, `fillPolygon`, `strokePolygon`, `beginPath`, `moveTo`, `lineTo`, `quadraticCurveTo`, `bezierCurveTo`, `arc`, `closePath`, `fill`, `stroke`, `drawText`, `save`, `restore`, `translate`, `scale`, `rotate`. Writable state: `fillStyle`, `strokeStyle`, `lineWidth`, `globalAlpha`. Supports `#RGB`, `#ARGB`, `#RRGGBB`, `#AARRGGBB`, and `"transparent"`.
- **`pixels`**: `map((hex, x, y, a, meta) => hex | null)` (where `meta` has `edge`, `sdf`, `u`, `v`, `isSubject`), `getHex(x, y)`, `setHex(x, y, hex, a)`, `getRGBA(x, y)`, `setRGBA(x, y, r, g, b, a)`, `edgeAt(x, y)`, `sdfAt(x, y)`, `isSubject(x, y)`, `fillFromSource()`.
- **`color`**: `ensureContrast(fg, bg, minDeltaL)`, `deltaL(c1, c2)`, `deltaE(c1, c2)`, `contrastRatio(c1, c2)`, `nearestPalette(hex)`, `shiftLightness(hex, dL)`, `mix(c1, c2, t)`, `luminance(hex)`, `toOklab(hex)`, `toOklch(hex)`, `fromOklab(L, a, b)`, `fromOklch(L, C, h)`, `hex(r, g, b)`.
- **`svg`**: `clear()`, `rect(x, y, w, h, fill, stroke, sw, rx)`, `circle(cx, cy, r, fill, stroke, sw)`, `ellipse(cx, cy, rx, ry, fill, stroke, sw)`, `line(x1, y1, x2, y2, stroke, sw)`, `polygon(pts, fill, stroke, sw)`, `path(d, fill, stroke, sw)`, `toString()`. Any SVG emitted renders to the preview and exports directly as raw SVG XML.
- **Context**: `subject` (`hasSubject`, `color`, `adjacentColor`, `plateColor`, `deltaLAdjacent`, `deltaEAdjacent`, `deltaLPlate`), `pixelInfo`, `app` (`name`, `packageName`, `componentName`, `isAdaptive`), `palette`, `swatches`, `plateColor`, `transparentBackground`, `width`, `height`, `console.log(...)`.

### Subject contrast guard

In Visual and Rule Script modes, the **Subject contrast** slider measures the center subject against its immediate adjacent ring and background plate in OKLab, shifting lightness (while preserving hue) when light tints such as white-cyan collide with white. In JavaScript mode, the slider is paused so your script controls contrast directly via `subject` and `color.ensureContrast()`.

---

## 3. AGSL Shaders (Android 13+)

AGSL runs as a final GPU pass after visual remapping and icon shape composition. On Android 12 and earlier, Zushiki falls back to the CPU render without crashing.

### Required signature and uniforms

```glsl
uniform shader iconTex;
uniform float2 resolution;

half4 main(float2 coord) {
  half4 src = iconTex.eval(coord);
  return src;
}
```

- `iconTex` (required): input icon texture in premultiplied alpha.
- `resolution` (optional): `(width, height)` of the rendered icon in pixels.

### Premultiplied alpha

AGSL expects premultiplied RGB values. When you modify `rgb` on translucent edge pixels, divide by alpha to edit un-premultiplied color, then multiply back before returning:

```glsl
if (src.a < 0.02) { return half4(0.0); }
half3 rgb = src.rgb / max(src.a, 0.001);
rgb = clamp((rgb - 0.5) * 1.15 + 0.5, 0.0, 1.0);
return half4(rgb * src.a, src.a);
```

### Recovery and rollback

If a script or shader fails to parse or hits a runtime error, Zushiki shows the line number and message in the error banner and keeps rendering the visual fallback. Tap **Last ok** to restore the previous working version, or **Visual** to disable Code Mode and return to the sliders.
