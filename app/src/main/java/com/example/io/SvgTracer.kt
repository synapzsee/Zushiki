package com.example.io

import com.example.engine.ColorMath
import com.example.engine.ColorQuantizer
import com.example.model.QuantizeMode
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure-Kotlin layered vector SVG exporter inspired by VTracer's color-stack
 * approach: quantizes colors on a clean grid, merges horizontal runs into
 * compact path rectangles, and emits crisp standalone <svg> XML.
 */
object SvgTracer {
  fun traceToSvg(
    pixels: IntArray,
    width: Int,
    height: Int,
    maxColors: Int = 10,
    cellTarget: Int = 64,
  ): String {
    val scale = max(1, (max(width, height) / cellTarget.toFloat()).roundToInt())
    val gw = max(1, width / scale)
    val gh = max(1, height / scale)

    // Sample center of each cell to produce a crisp color grid.
    val grid = IntArray(gw * gh)
    for (gy in 0 until gh) {
      val sy = (gy * scale + scale / 2).coerceAtMost(height - 1)
      val srcRow = sy * width
      val dstRow = gy * gw
      for (gx in 0 until gw) {
        val sx = (gx * scale + scale / 2).coerceAtMost(width - 1)
        grid[dstRow + gx] = pixels[srcRow + sx]
      }
    }

    val svgMaxColors = if (maxColors <= 0) 128 else maxColors.coerceIn(2, 128)
    val paletteSwatches = ColorQuantizer.detectPalette(
      proxyPixels = grid,
      maxColors = svgMaxColors,
      mode = QuantizeMode.Wu,
      mergeThresholdDe = 4.5f,
    )
    if (paletteSwatches.isEmpty()) {
      return """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 $gw $gh"></svg>"""
    }

    val colors = paletteSwatches.map { it.sourceColor }.toIntArray()
    val palL = FloatArray(colors.size)
    val palA = FloatArray(colors.size)
    val palB = FloatArray(colors.size)
    val labBuf = FloatArray(3)
    for (i in colors.indices) {
      ColorMath.argbToOklabInto(colors[i], labBuf, 0)
      palL[i] = labBuf[0]
      palA[i] = labBuf[1]
      palB[i] = labBuf[2]
    }

    val labels = IntArray(gw * gh) { -1 }
    for (i in grid.indices) {
      val p = grid[i]
      if (((p ushr 24) and 0xFF) < 28) continue
      ColorMath.argbToOklabInto(p, labBuf, 0)
      labels[i] = ColorQuantizer.nearestIndexOklab(labBuf[0], labBuf[1], labBuf[2], palL, palA, palB)
    }

    val sb = StringBuilder(8192)
    sb.append("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 $gw $gh" width="$width" height="$height" shape-rendering="crispEdges">""")
    sb.append('\n')

    // Emit one grouped <path> per color layer with merged horizontal runs.
    for (cIdx in colors.indices) {
      val hex = ColorMath.toHexRgb(colors[cIdx])
      val d = StringBuilder()
      for (y in 0 until gh) {
        val row = y * gw
        var x = 0
        while (x < gw) {
          if (labels[row + x] != cIdx) {
            x++
            continue
          }
          val startX = x
          while (x < gw && labels[row + x] == cIdx) x++
          val runW = x - startX
          // Emit compact relative rectangle command.
          d.append('M').append(startX).append(' ').append(y)
            .append('h').append(runW).append("v1h-").append(runW).append('z')
        }
      }
      if (d.isNotEmpty()) {
        sb.append("  <path fill=\"").append(hex).append("\" d=\"").append(d).append("\"/>\n")
      }
    }

    sb.append("</svg>\n")
    return sb.toString()
  }
}
