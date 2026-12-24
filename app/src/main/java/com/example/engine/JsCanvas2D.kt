package com.example.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin software Canvas 2D rasterizer working directly on ARGB IntArray buffers.
 * Gives JavaScript mode reliable offline rendering on both Android and JVM Robolectric tests.
 */
class JsCanvas2D(
  val width: Int,
  val height: Int,
  private val srcPixels: IntArray,
  val outPixels: IntArray,
) {
  private class State(
    var fillColor: Int = 0xFFFFFFFF.toInt(),
    var strokeColor: Int = 0xFF8C4A68.toInt(),
    var lineWidth: Float = 2f,
    var globalAlpha: Float = 1f,
    var tx: Float = 0f,
    var ty: Float = 0f,
    var sx: Float = 1f,
    var sy: Float = 1f,
    var rotRad: Float = 0f,
  ) {
    fun copy(): State = State(fillColor, strokeColor, lineWidth, globalAlpha, tx, ty, sx, sy, rotRad)
  }

  private var state = State()
  private val stack = ArrayDeque<State>()
  private val pathPts = ArrayList<Pair<Float, Float>>(64)
  private var pathClosed = false

  fun save() { stack.addLast(state.copy()) }
  fun restore() { if (stack.isNotEmpty()) state = stack.removeLast() }
  fun translate(dx: Float, dy: Float) { state.tx += dx; state.ty += dy }
  fun scale(sx: Float, sy: Float) { state.sx *= sx; state.sy *= sy }
  fun rotate(rad: Float) { state.rotRad += rad }

  fun setFillColor(argb: Int) { state.fillColor = argb }
  fun setStrokeColor(argb: Int) { state.strokeColor = argb }
  fun setLineWidth(w: Float) { state.lineWidth = w.coerceIn(0.5f, 128f) }
  fun setGlobalAlpha(a: Float) { state.globalAlpha = a.coerceIn(0f, 1f) }

  private fun xf(x: Float, y: Float): Pair<Float, Float> {
    val sx = x * state.sx
    val sy = y * state.sy
    return if (abs(state.rotRad) < 0.0001f) {
      (sx + state.tx) to (sy + state.ty)
    } else {
      val c = cos(state.rotRad)
      val s = sin(state.rotRad)
      (sx * c - sy * s + state.tx) to (sx * s + sy * c + state.ty)
    }
  }

  private fun blend(idx: Int, srcArgb: Int, coverage: Float) {
    val sa = (((srcArgb ushr 24) and 0xFF) / 255f) * coverage.coerceIn(0f, 1f) * state.globalAlpha
    if (sa <= 0.002f) return
    val sr = ((srcArgb ushr 16) and 0xFF) / 255f
    val sg = ((srcArgb ushr 8) and 0xFF) / 255f
    val sb = (srcArgb and 0xFF) / 255f
    val dst = outPixels[idx]
    val da = ((dst ushr 24) and 0xFF) / 255f
    val dr = ((dst ushr 16) and 0xFF) / 255f
    val dg = ((dst ushr 8) and 0xFF) / 255f
    val db = (dst and 0xFF) / 255f
    val oa = sa + da * (1f - sa)
    if (oa <= 0.001f) {
      outPixels[idx] = 0
      return
    }
    val or = (sr * sa + dr * da * (1f - sa)) / oa
    val og = (sg * sa + dg * da * (1f - sa)) / oa
    val ob = (sb * sa + db * da * (1f - sa)) / oa
    outPixels[idx] = ((oa * 255f).roundToInt().coerceIn(0, 255) shl 24) or
      ((or * 255f).roundToInt().coerceIn(0, 255) shl 16) or
      ((og * 255f).roundToInt().coerceIn(0, 255) shl 8) or
      (ob * 255f).roundToInt().coerceIn(0, 255)
  }

  fun clear(argb: Int?) {
    if (argb == null || ((argb ushr 24) and 0xFF) == 0) {
      outPixels.fill(0)
    } else {
      outPixels.fill(argb)
    }
  }

  fun drawSource(scale: Float = 1f, alpha: Float = 1f) {
    val s = scale.coerceIn(0.1f, 3f)
    val aMul = alpha.coerceIn(0f, 1f)
    val prevAlpha = state.globalAlpha
    state.globalAlpha = prevAlpha * aMul
    val halfW = width * 0.5f
    val halfH = height * 0.5f
    val invS = 1f / s
    for (y in 0 until height) {
      val sy = ((y + 0.5f - halfH) * invS + halfH - 0.5f).roundToInt()
      if (sy !in 0 until height) continue
      val dstRow = y * width
      val srcRow = sy * width
      for (x in 0 until width) {
        val sx = ((x + 0.5f - halfW) * invS + halfW - 0.5f).roundToInt()
        if (sx !in 0 until width) continue
        val px = srcPixels[srcRow + sx]
        if ((px ushr 24) > 0) blend(dstRow + x, px, 1f)
      }
    }
    state.globalAlpha = prevAlpha
  }

  fun fillRect(x: Float, y: Float, w: Float, h: Float) {
    fillRoundRect(x, y, w, h, 0f)
  }

  fun fillRoundRect(x: Float, y: Float, w: Float, h: Float, radius: Float) {
    if (w <= 0f || h <= 0f) return
    val p0 = xf(x, y)
    val p1 = xf(x + w, y + h)
    val x0 = min(p0.first, p1.first)
    val y0 = min(p0.second, p1.second)
    val x1 = max(p0.first, p1.first)
    val y1 = max(p0.second, p1.second)
    val rw = (x1 - x0) * 0.5f
    val rh = (y1 - y0) * 0.5f
    val cx = (x0 + x1) * 0.5f
    val cy = (y0 + y1) * 0.5f
    val r = radius.coerceIn(0f, min(rw, rh))

    val minY = floor(y0 - 1f).toInt().coerceIn(0, height - 1)
    val maxY = ceil(y1 + 1f).toInt().coerceIn(0, height - 1)
    val minX = floor(x0 - 1f).toInt().coerceIn(0, width - 1)
    val maxX = ceil(x1 + 1f).toInt().coerceIn(0, width - 1)

    for (py in minY..maxY) {
      val row = py * width
      val qy = abs(py + 0.5f - cy) - (rh - r)
      for (px in minX..maxX) {
        val qx = abs(px + 0.5f - cx) - (rw - r)
        val outside = hypot(max(qx, 0f), max(qy, 0f))
        val inside = min(max(qx, qy), 0f)
        val d = outside + inside - r
        if (d < 0.75f) {
          blend(row + px, state.fillColor, (0.75f - d).coerceIn(0f, 1f))
        }
      }
    }
  }

  fun strokeRoundRect(x: Float, y: Float, w: Float, h: Float, radius: Float) {
    if (w <= 0f || h <= 0f) return
    val p0 = xf(x, y)
    val p1 = xf(x + w, y + h)
    val x0 = min(p0.first, p1.first)
    val y0 = min(p0.second, p1.second)
    val x1 = max(p0.first, p1.first)
    val y1 = max(p0.second, p1.second)
    val rw = (x1 - x0) * 0.5f
    val rh = (y1 - y0) * 0.5f
    val cx = (x0 + x1) * 0.5f
    val cy = (y0 + y1) * 0.5f
    val r = radius.coerceIn(0f, min(rw, rh))
    val halfStroke = state.lineWidth * 0.5f

    val minY = floor(y0 - halfStroke - 1f).toInt().coerceIn(0, height - 1)
    val maxY = ceil(y1 + halfStroke + 1f).toInt().coerceIn(0, height - 1)
    val minX = floor(x0 - halfStroke - 1f).toInt().coerceIn(0, width - 1)
    val maxX = ceil(x1 + halfStroke + 1f).toInt().coerceIn(0, width - 1)

    for (py in minY..maxY) {
      val row = py * width
      val qy = abs(py + 0.5f - cy) - (rh - r)
      for (px in minX..maxX) {
        val qx = abs(px + 0.5f - cx) - (rw - r)
        val outside = hypot(max(qx, 0f), max(qy, 0f))
        val inside = min(max(qx, qy), 0f)
        val d = abs(outside + inside - r) - halfStroke
        if (d < 0.75f) {
          blend(row + px, state.strokeColor, (0.75f - d).coerceIn(0f, 1f))
        }
      }
    }
  }

  fun fillCircle(cx: Float, cy: Float, r: Float) {
    fillEllipse(cx, cy, r, r)
  }

  fun fillEllipse(cx: Float, cy: Float, rx: Float, ry: Float) {
    if (rx <= 0f || ry <= 0f) return
    val c = xf(cx, cy)
    val erx = max(0.5f, rx * abs(state.sx))
    val ery = max(0.5f, ry * abs(state.sy))
    val minX = floor(c.first - erx - 1f).toInt().coerceIn(0, width - 1)
    val maxX = ceil(c.first + erx + 1f).toInt().coerceIn(0, width - 1)
    val minY = floor(c.second - ery - 1f).toInt().coerceIn(0, height - 1)
    val maxY = ceil(c.second + ery + 1f).toInt().coerceIn(0, height - 1)
    val meanR = (erx + ery) * 0.5f
    for (py in minY..maxY) {
      val ny = (py + 0.5f - c.second) / ery
      val row = py * width
      for (px in minX..maxX) {
        val nx = (px + 0.5f - c.first) / erx
        val d = (hypot(nx, ny) - 1f) * meanR
        if (d < 0.75f) {
          blend(row + px, state.fillColor, (0.75f - d).coerceIn(0f, 1f))
        }
      }
    }
  }

  fun strokeCircle(cx: Float, cy: Float, r: Float) {
    if (r <= 0f) return
    val c = xf(cx, cy)
    val er = r * abs(state.sx)
    val halfStroke = state.lineWidth * 0.5f
    val minX = floor(c.first - er - halfStroke - 1f).toInt().coerceIn(0, width - 1)
    val maxX = ceil(c.first + er + halfStroke + 1f).toInt().coerceIn(0, width - 1)
    val minY = floor(c.second - er - halfStroke - 1f).toInt().coerceIn(0, height - 1)
    val maxY = ceil(c.second + er + halfStroke + 1f).toInt().coerceIn(0, height - 1)
    for (py in minY..maxY) {
      val dy = py + 0.5f - c.second
      val row = py * width
      for (px in minX..maxX) {
        val dx = px + 0.5f - c.first
        val d = abs(hypot(dx, dy) - er) - halfStroke
        if (d < 0.75f) {
          blend(row + px, state.strokeColor, (0.75f - d).coerceIn(0f, 1f))
        }
      }
    }
  }

  fun drawLine(x1: Float, y1: Float, x2: Float, y2: Float) {
    val p1 = xf(x1, y1)
    val p2 = xf(x2, y2)
    strokeSegment(p1.first, p1.second, p2.first, p2.second, state.strokeColor, state.lineWidth)
  }

  private fun strokeSegment(ax: Float, ay: Float, bx: Float, by: Float, argb: Int, lineW: Float) {
    val half = max(0.5f, lineW * 0.5f)
    val minX = floor(min(ax, bx) - half - 1f).toInt().coerceIn(0, width - 1)
    val maxX = ceil(max(ax, bx) + half + 1f).toInt().coerceIn(0, width - 1)
    val minY = floor(min(ay, by) - half - 1f).toInt().coerceIn(0, height - 1)
    val maxY = ceil(max(ay, by) + half + 1f).toInt().coerceIn(0, height - 1)
    val abx = bx - ax
    val aby = by - ay
    val len2 = max(0.0001f, abx * abx + aby * aby)
    for (py in minY..maxY) {
      val ry = py + 0.5f - ay
      val row = py * width
      for (px in minX..maxX) {
        val rx = px + 0.5f - ax
        val t = ((rx * abx + ry * aby) / len2).coerceIn(0f, 1f)
        val d = hypot(rx - abx * t, ry - aby * t) - half
        if (d < 0.75f) {
          blend(row + px, argb, (0.75f - d).coerceIn(0f, 1f))
        }
      }
    }
  }

  fun fillLinearGradient(x1: Float, y1: Float, x2: Float, y2: Float, c1: Int, c2: Int) {
    val p1 = xf(x1, y1)
    val p2 = xf(x2, y2)
    val dx = p2.first - p1.first
    val dy = p2.second - p1.second
    val len2 = max(0.0001f, dx * dx + dy * dy)
    for (y in 0 until height) {
      val row = y * width
      val ry = y + 0.5f - p1.second
      for (x in 0 until width) {
        val t = (((x + 0.5f - p1.first) * dx + ry * dy) / len2).coerceIn(0f, 1f)
        blend(row + x, ColorMath.mixArgb(c1, c2, t), 1f)
      }
    }
  }

  fun fillRadialGradient(cx: Float, cy: Float, r: Float, c1: Int, c2: Int) {
    val c = xf(cx, cy)
    val rad = max(1f, r)
    for (y in 0 until height) {
      val row = y * width
      val dy = y + 0.5f - c.second
      for (x in 0 until width) {
        val t = (hypot(x + 0.5f - c.first, dy) / rad).coerceIn(0f, 1f)
        blend(row + x, ColorMath.mixArgb(c1, c2, t), 1f)
      }
    }
  }

  fun beginPath() {
    pathPts.clear()
    pathClosed = false
  }

  fun moveTo(x: Float, y: Float) {
    pathPts.add(xf(x, y))
  }

  fun lineTo(x: Float, y: Float) {
    pathPts.add(xf(x, y))
  }

  fun quadraticCurveTo(cpx: Float, cpy: Float, x: Float, y: Float) {
    val p0 = pathPts.lastOrNull() ?: xf(cpx, cpy)
    val p1 = xf(cpx, cpy)
    val p2 = xf(x, y)
    val steps = 14
    for (i in 1..steps) {
      val t = i.toFloat() / steps
      val mt = 1f - t
      val qx = mt * mt * p0.first + 2f * mt * t * p1.first + t * t * p2.first
      val qy = mt * mt * p0.second + 2f * mt * t * p1.second + t * t * p2.second
      pathPts.add(qx to qy)
    }
  }

  fun bezierCurveTo(cp1x: Float, cp1y: Float, cp2x: Float, cp2y: Float, x: Float, y: Float) {
    val p0 = pathPts.lastOrNull() ?: xf(cp1x, cp1y)
    val p1 = xf(cp1x, cp1y)
    val p2 = xf(cp2x, cp2y)
    val p3 = xf(x, y)
    val steps = 18
    for (i in 1..steps) {
      val t = i.toFloat() / steps
      val mt = 1f - t
      val bx = mt * mt * mt * p0.first + 3f * mt * mt * t * p1.first + 3f * mt * t * t * p2.first + t * t * t * p3.first
      val by = mt * mt * mt * p0.second + 3f * mt * mt * t * p1.second + 3f * mt * t * t * p2.second + t * t * t * p3.second
      pathPts.add(bx to by)
    }
  }

  fun arc(cx: Float, cy: Float, r: Float, startRad: Float, endRad: Float) {
    val steps = max(8, ((abs(endRad - startRad) / (2f * PI.toFloat())) * 36f).roundToInt())
    for (i in 0..steps) {
      val a = startRad + (endRad - startRad) * (i.toFloat() / steps)
      pathPts.add(xf(cx + cos(a) * r, cy + sin(a) * r))
    }
  }

  fun closePath() {
    pathClosed = true
  }

  fun fillPath() {
    if (pathPts.size < 3) return
    fillPolygonRaw(pathPts)
  }

  fun strokePath() {
    if (pathPts.size < 2) return
    for (i in 0 until pathPts.size - 1) {
      val a = pathPts[i]
      val b = pathPts[i + 1]
      strokeSegment(a.first, a.second, b.first, b.second, state.strokeColor, state.lineWidth)
    }
    if (pathClosed) {
      val last = pathPts.last()
      val first = pathPts.first()
      strokeSegment(last.first, last.second, first.first, first.second, state.strokeColor, state.lineWidth)
    }
  }

  fun fillPolygon(pts: List<Pair<Float, Float>>) {
    if (pts.size < 3) return
    fillPolygonRaw(pts.map { xf(it.first, it.second) })
  }

  fun strokePolygon(pts: List<Pair<Float, Float>>) {
    if (pts.size < 2) return
    val tp = pts.map { xf(it.first, it.second) }
    for (i in tp.indices) {
      val a = tp[i]
      val b = tp[(i + 1) % tp.size]
      strokeSegment(a.first, a.second, b.first, b.second, state.strokeColor, state.lineWidth)
    }
  }

  private fun fillPolygonRaw(pts: List<Pair<Float, Float>>) {
    var minY = height - 1
    var maxY = 0
    for (p in pts) {
      val py = p.second.toInt()
      if (py < minY) minY = py
      if (py > maxY) maxY = py
    }
    minY = minY.coerceIn(0, height - 1)
    maxY = maxY.coerceIn(0, height - 1)
    val n = pts.size
    val nodes = ArrayList<Float>(16)
    for (y in minY..maxY) {
      val fy = y + 0.5f
      nodes.clear()
      var j = n - 1
      for (i in 0 until n) {
        val pi = pts[i]
        val pj = pts[j]
        if ((pi.second < fy && pj.second >= fy) || (pj.second < fy && pi.second >= fy)) {
          val x = pi.first + (fy - pi.second) / (pj.second - pi.second) * (pj.first - pi.first)
          nodes.add(x)
        }
        j = i
      }
      nodes.sort()
      val row = y * width
      var k = 0
      while (k + 1 < nodes.size) {
        val x0 = max(0, floor(nodes[k]).toInt())
        val x1 = min(width - 1, ceil(nodes[k + 1]).toInt())
        for (x in x0..x1) {
          blend(row + x, state.fillColor, 1f)
        }
        k += 2
      }
    }
  }

  /** Draws crisp blocky glyphs using a compact 3x5 matrix for initial monograms / badges. */
  fun drawText(text: String, x: Float, y: Float, pixelScale: Float = 6f) {
    val s = pixelScale.coerceIn(1f, 32f)
    var cursorX = x
    for (ch in text.uppercase()) {
      val glyph = TinyFont.glyph(ch)
      for (gy in 0 until 5) {
        val rowBits = glyph[gy]
        for (gx in 0 until 3) {
          if ((rowBits and (1 shl (2 - gx))) != 0) {
            fillRect(cursorX + gx * s, y + gy * s, s, s)
          }
        }
      }
      cursorX += 4f * s
    }
  }
}

private object TinyFont {
  private val map = mapOf(
    'A' to intArrayOf(0b010, 0b101, 0b111, 0b101, 0b101),
    'B' to intArrayOf(0b110, 0b101, 0b110, 0b101, 0b110),
    'C' to intArrayOf(0b011, 0b100, 0b100, 0b100, 0b011),
    'D' to intArrayOf(0b110, 0b101, 0b101, 0b101, 0b110),
    'E' to intArrayOf(0b111, 0b100, 0b110, 0b100, 0b111),
    'F' to intArrayOf(0b111, 0b100, 0b110, 0b100, 0b100),
    'G' to intArrayOf(0b011, 0b100, 0b101, 0b101, 0b011),
    'H' to intArrayOf(0b101, 0b101, 0b111, 0b101, 0b101),
    'I' to intArrayOf(0b111, 0b010, 0b010, 0b010, 0b111),
    'J' to intArrayOf(0b001, 0b001, 0b001, 0b101, 0b010),
    'K' to intArrayOf(0b101, 0b101, 0b110, 0b101, 0b101),
    'L' to intArrayOf(0b100, 0b100, 0b100, 0b100, 0b111),
    'M' to intArrayOf(0b101, 0b111, 0b101, 0b101, 0b101),
    'N' to intArrayOf(0b110, 0b101, 0b101, 0b101, 0b101),
    'O' to intArrayOf(0b010, 0b101, 0b101, 0b101, 0b010),
    'P' to intArrayOf(0b110, 0b101, 0b110, 0b100, 0b100),
    'Q' to intArrayOf(0b010, 0b101, 0b101, 0b111, 0b011),
    'R' to intArrayOf(0b110, 0b101, 0b110, 0b101, 0b101),
    'S' to intArrayOf(0b011, 0b100, 0b010, 0b001, 0b110),
    'T' to intArrayOf(0b111, 0b010, 0b010, 0b010, 0b010),
    'U' to intArrayOf(0b101, 0b101, 0b101, 0b101, 0b111),
    'V' to intArrayOf(0b101, 0b101, 0b101, 0b101, 0b010),
    'W' to intArrayOf(0b101, 0b101, 0b101, 0b111, 0b101),
    'X' to intArrayOf(0b101, 0b101, 0b010, 0b101, 0b101),
    'Y' to intArrayOf(0b101, 0b101, 0b010, 0b010, 0b010),
    'Z' to intArrayOf(0b111, 0b001, 0b010, 0b100, 0b111),
    '0' to intArrayOf(0b111, 0b101, 0b101, 0b101, 0b111),
    '1' to intArrayOf(0b010, 0b110, 0b010, 0b010, 0b111),
    '2' to intArrayOf(0b111, 0b001, 0b111, 0b100, 0b111),
    '3' to intArrayOf(0b111, 0b001, 0b011, 0b001, 0b111),
    '4' to intArrayOf(0b101, 0b101, 0b111, 0b001, 0b001),
    '5' to intArrayOf(0b111, 0b100, 0b111, 0b001, 0b111),
    '6' to intArrayOf(0b111, 0b100, 0b111, 0b101, 0b111),
    '7' to intArrayOf(0b111, 0b001, 0b010, 0b010, 0b010),
    '8' to intArrayOf(0b111, 0b101, 0b111, 0b101, 0b111),
    '9' to intArrayOf(0b111, 0b101, 0b111, 0b001, 0b111),
    ' ' to intArrayOf(0, 0, 0, 0, 0),
  )

  fun glyph(ch: Char): IntArray = map[ch] ?: intArrayOf(0b111, 0b001, 0b010, 0b000, 0b010)
}

/**
 * Vector SVG element collector and rasterizer exposed to JavaScript mode as `svg`.
 * Generates standalone SVG XML for lossless Vector SVG export AND draws into JsCanvas2D.
 */
class JsSvgBuilder(private val canvas: JsCanvas2D) {
  private sealed class Shape {
    class Rect(val x: Float, val y: Float, val w: Float, val h: Float, val rx: Float, val fill: String?, val stroke: String?, val sw: Float) : Shape()
    class Circle(val cx: Float, val cy: Float, val r: Float, val fill: String?, val stroke: String?, val sw: Float) : Shape()
    class Ellipse(val cx: Float, val cy: Float, val rx: Float, val ry: Float, val fill: String?, val stroke: String?, val sw: Float) : Shape()
    class Line(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val stroke: String, val sw: Float) : Shape()
    class Polygon(val pts: List<Pair<Float, Float>>, val fill: String?, val stroke: String?, val sw: Float) : Shape()
    class Path(val d: String, val fill: String?, val stroke: String?, val sw: Float) : Shape()
  }

  private val shapes = ArrayList<Shape>(32)
  val isEmpty: Boolean get() = shapes.isEmpty()

  fun clear() { shapes.clear() }

  fun addRect(x: Float, y: Float, w: Float, h: Float, fill: String?, stroke: String?, sw: Float, rx: Float) {
    shapes.add(Shape.Rect(x, y, w, h, rx, fill?.takeIf { it.isNotBlank() && it != "none" }, stroke?.takeIf { it.isNotBlank() && it != "none" }, sw))
  }

  fun addCircle(cx: Float, cy: Float, r: Float, fill: String?, stroke: String?, sw: Float) {
    shapes.add(Shape.Circle(cx, cy, r, fill?.takeIf { it.isNotBlank() && it != "none" }, stroke?.takeIf { it.isNotBlank() && it != "none" }, sw))
  }

  fun addEllipse(cx: Float, cy: Float, rx: Float, ry: Float, fill: String?, stroke: String?, sw: Float) {
    shapes.add(Shape.Ellipse(cx, cy, rx, ry, fill?.takeIf { it.isNotBlank() && it != "none" }, stroke?.takeIf { it.isNotBlank() && it != "none" }, sw))
  }

  fun addLine(x1: Float, y1: Float, x2: Float, y2: Float, stroke: String, sw: Float) {
    shapes.add(Shape.Line(x1, y1, x2, y2, stroke, sw))
  }

  fun addPolygon(pts: List<Pair<Float, Float>>, fill: String?, stroke: String?, sw: Float) {
    if (pts.size >= 2) {
      shapes.add(Shape.Polygon(pts, fill?.takeIf { it.isNotBlank() && it != "none" }, stroke?.takeIf { it.isNotBlank() && it != "none" }, sw))
    }
  }

  fun addPath(d: String, fill: String?, stroke: String?, sw: Float) {
    if (d.isNotBlank()) {
      shapes.add(Shape.Path(d, fill?.takeIf { it.isNotBlank() && it != "none" }, stroke?.takeIf { it.isNotBlank() && it != "none" }, sw))
    }
  }

  fun renderToCanvas() {
    for (s in shapes) {
      when (s) {
        is Shape.Rect -> {
          s.fill?.let { ColorMath.parseHexRgb(it)?.let { col -> canvas.setFillColor(col); canvas.fillRoundRect(s.x, s.y, s.w, s.h, s.rx) } }
          s.stroke?.let { ColorMath.parseHexRgb(it)?.let { col -> canvas.setStrokeColor(col); canvas.setLineWidth(s.sw); canvas.strokeRoundRect(s.x, s.y, s.w, s.h, s.rx) } }
        }
        is Shape.Circle -> {
          s.fill?.let { ColorMath.parseHexRgb(it)?.let { col -> canvas.setFillColor(col); canvas.fillCircle(s.cx, s.cy, s.r) } }
          s.stroke?.let { ColorMath.parseHexRgb(it)?.let { col -> canvas.setStrokeColor(col); canvas.setLineWidth(s.sw); canvas.strokeCircle(s.cx, s.cy, s.r) } }
        }
        is Shape.Ellipse -> {
          s.fill?.let { ColorMath.parseHexRgb(it)?.let { col -> canvas.setFillColor(col); canvas.fillEllipse(s.cx, s.cy, s.rx, s.ry) } }
        }
        is Shape.Line -> {
          ColorMath.parseHexRgb(s.stroke)?.let { col ->
            canvas.setStrokeColor(col)
            canvas.setLineWidth(s.sw)
            canvas.drawLine(s.x1, s.y1, s.x2, s.y2)
          }
        }
        is Shape.Polygon -> {
          s.fill?.let { ColorMath.parseHexRgb(it)?.let { col -> canvas.setFillColor(col); canvas.fillPolygon(s.pts) } }
          s.stroke?.let { ColorMath.parseHexRgb(it)?.let { col -> canvas.setStrokeColor(col); canvas.setLineWidth(s.sw); canvas.strokePolygon(s.pts) } }
        }
        is Shape.Path -> {
          drawSvgPath(s)
        }
      }
    }
  }

  private fun drawSvgPath(p: Shape.Path) {
    val tokens = Regex("[MLQCZmlqcz]|-?\\d+(?:\\.\\d+)?").findAll(p.d).map { it.value }.toList()
    var i = 0
    var cmd = ""
    var cx = 0f
    var cy = 0f
    canvas.beginPath()
    while (i < tokens.size) {
      val tok = tokens[i]
      if (tok.length == 1 && tok[0].isLetter()) {
        cmd = tok
        i++
        if (cmd == "Z" || cmd == "z") {
          canvas.closePath()
        }
        continue
      }
      when (cmd) {
        "M" -> if (i + 1 < tokens.size) { cx = tokens[i].toFloat(); cy = tokens[i + 1].toFloat(); canvas.moveTo(cx, cy); i += 2; cmd = "L" } else i++
        "m" -> if (i + 1 < tokens.size) { cx += tokens[i].toFloat(); cy += tokens[i + 1].toFloat(); canvas.moveTo(cx, cy); i += 2; cmd = "l" } else i++
        "L" -> if (i + 1 < tokens.size) { cx = tokens[i].toFloat(); cy = tokens[i + 1].toFloat(); canvas.lineTo(cx, cy); i += 2 } else i++
        "l" -> if (i + 1 < tokens.size) { cx += tokens[i].toFloat(); cy += tokens[i + 1].toFloat(); canvas.lineTo(cx, cy); i += 2 } else i++
        "Q" -> if (i + 3 < tokens.size) { canvas.quadraticCurveTo(tokens[i].toFloat(), tokens[i + 1].toFloat(), tokens[i + 2].toFloat(), tokens[i + 3].toFloat()); cx = tokens[i + 2].toFloat(); cy = tokens[i + 3].toFloat(); i += 4 } else i++
        "C" -> if (i + 5 < tokens.size) { canvas.bezierCurveTo(tokens[i].toFloat(), tokens[i + 1].toFloat(), tokens[i + 2].toFloat(), tokens[i + 3].toFloat(), tokens[i + 4].toFloat(), tokens[i + 5].toFloat()); cx = tokens[i + 4].toFloat(); cy = tokens[i + 5].toFloat(); i += 6 } else i++
        else -> i++
      }
    }
    p.fill?.let { ColorMath.parseHexRgb(it)?.let { col -> canvas.setFillColor(col); canvas.fillPath() } }
    p.stroke?.let { ColorMath.parseHexRgb(it)?.let { col -> canvas.setStrokeColor(col); canvas.setLineWidth(p.sw); canvas.strokePath() } }
  }

  fun toSvgXml(): String {
    val sb = StringBuilder(1024)
    sb.append("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${canvas.width} ${canvas.height}" width="${canvas.width}" height="${canvas.height}">""").append('\n')
    for (s in shapes) {
      when (s) {
        is Shape.Rect -> sb.append("""  <rect x="${s.x}" y="${s.y}" width="${s.w}" height="${s.h}" rx="${s.rx}" fill="${s.fill ?: "none"}"${strokeAttr(s.stroke, s.sw)}/>""").append('\n')
        is Shape.Circle -> sb.append("""  <circle cx="${s.cx}" cy="${s.cy}" r="${s.r}" fill="${s.fill ?: "none"}"${strokeAttr(s.stroke, s.sw)}/>""").append('\n')
        is Shape.Ellipse -> sb.append("""  <ellipse cx="${s.cx}" cy="${s.cy}" rx="${s.rx}" ry="${s.ry}" fill="${s.fill ?: "none"}"${strokeAttr(s.stroke, s.sw)}/>""").append('\n')
        is Shape.Line -> sb.append("""  <line x1="${s.x1}" y1="${s.y1}" x2="${s.x2}" y2="${s.y2}" stroke="${s.stroke}" stroke-width="${s.sw}" stroke-linecap="round"/>""").append('\n')
        is Shape.Polygon -> {
          val pts = s.pts.joinToString(" ") { "${it.first},${it.second}" }
          sb.append("""  <polygon points="$pts" fill="${s.fill ?: "none"}"${strokeAttr(s.stroke, s.sw)}/>""").append('\n')
        }
        is Shape.Path -> sb.append("""  <path d="${s.d}" fill="${s.fill ?: "none"}"${strokeAttr(s.stroke, s.sw)}/>""").append('\n')
      }
    }
    sb.append("</svg>\n")
    return sb.toString()
  }

  private fun strokeAttr(stroke: String?, sw: Float): String =
    if (stroke != null) """ stroke="$stroke" stroke-width="$sw" stroke-linecap="round" stroke-linejoin="round"""" else ""
}
