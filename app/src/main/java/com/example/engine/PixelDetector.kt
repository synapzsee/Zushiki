package com.example.engine

import com.example.model.PixelGridInfo
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Fast open-addressed primitive Int -> Int counter map to count exact unique
 * RGB colors with zero boxing or per-pixel object allocation.
 */
class IntIntCountMap(initialCapacity: Int = 256) {
  private var keys: IntArray
  private var vals: IntArray
  private var mask: Int
  var size: Int = 0
    private set

  init {
    var cap = 16
    val needed = max(16, (initialCapacity * 2))
    while (cap < needed) cap = cap shl 1
    keys = IntArray(cap)
    vals = IntArray(cap)
    mask = cap - 1
  }

  fun increment(key: Int, amount: Int = 1) {
    // Store opaque RGB keyed with non-zero alpha bit so 0x00000000 stays empty sentinel.
    val k = key or 0xFF000000.toInt()
    if ((size + 1) * 10 >= keys.size * 7) rehash()
    var slot = mix(k) and mask
    while (true) {
      val existing = keys[slot]
      if (existing == 0) {
        keys[slot] = k
        vals[slot] = amount
        size++
        return
      }
      if (existing == k) {
        vals[slot] += amount
        return
      }
      slot = (slot + 1) and mask
    }
  }

  fun get(key: Int, defaultValue: Int = -1): Int {
    val k = key or 0xFF000000.toInt()
    var slot = mix(k) and mask
    while (true) {
      val existing = keys[slot]
      if (existing == 0) return defaultValue
      if (existing == k) return vals[slot]
      slot = (slot + 1) and mask
    }
  }

  fun put(key: Int, value: Int) {
    val k = key or 0xFF000000.toInt()
    if ((size + 1) * 10 >= keys.size * 7) rehash()
    var slot = mix(k) and mask
    while (true) {
      val existing = keys[slot]
      if (existing == 0) {
        keys[slot] = k
        vals[slot] = value
        size++
        return
      }
      if (existing == k) {
        vals[slot] = value
        return
      }
      slot = (slot + 1) and mask
    }
  }

  fun forEach(action: (key: Int, count: Int) -> Unit) {
    for (i in keys.indices) {
      val k = keys[i]
      if (k != 0) action(k, vals[i])
    }
  }

  private fun rehash() {
    val oldKeys = keys
    val oldVals = vals
    val newCap = oldKeys.size shl 1
    keys = IntArray(newCap)
    vals = IntArray(newCap)
    mask = newCap - 1
    size = 0
    for (i in oldKeys.indices) {
      val k = oldKeys[i]
      if (k != 0) {
        var slot = mix(k) and mask
        while (keys[slot] != 0) slot = (slot + 1) and mask
        keys[slot] = k
        vals[slot] = oldVals[i]
        size++
      }
    }
  }

  private fun mix(x: Int): Int {
    var h = x
    h = h xor (h ushr 16)
    h *= 0x7FEB352D
    h = h xor (h ushr 15)
    h *= 0x846CA68B.toInt()
    h = h xor (h ushr 16)
    return h
  }
}

/**
 * Linear-time pixel-grid and unique-color detector.
 * Identifies whether an icon is native or upscaled pixel art by measuring
 * periodic transition energy along X and Y, then reports the logical grid
 * size, cell block width/height, and exact unique opaque color count.
 */
object PixelDetector {
  private const val ALPHA_CUTOFF = 24

  fun detect(pixels: IntArray, width: Int, height: Int): PixelGridInfo {
    if (width <= 0 || height <= 0 || pixels.size < width * height) {
      return PixelGridInfo()
    }

    val counts = IntIntCountMap(512)
    var opaquePixels = 0
    var hardAlphaPixels = 0
    val stepY = if (height > 256) 2 else 1
    val stepX = if (width > 256) 2 else 1

    val diffX = FloatArray(width)
    val diffY = FloatArray(height)
    var totalDiffX = 0f
    var totalDiffY = 0f

    for (y in 0 until height) {
      val row = y * width
      val sampleRow = (y % stepY) == 0
      val prevRow = if (y > 0) (y - 1) * width else 0

      for (x in 0 until width) {
        val p = pixels[row + x]
        val a = (p ushr 24) and 0xFF
        if (a >= ALPHA_CUTOFF) {
          opaquePixels++
          counts.increment(p)
        }
        if (a <= 4 || a >= 250) {
          hardAlphaPixels++
        }

        if (sampleRow && x > 0) {
          val left = pixels[row + x - 1]
          val d = argbDiff(p, left)
          if (d > 12) {
            diffX[x] += d.toFloat()
            totalDiffX += d.toFloat()
          }
        }
        if ((x % stepX) == 0 && y > 0) {
          val up = pixels[prevRow + x]
          val d = argbDiff(p, up)
          if (d > 12) {
            diffY[y] += d.toFloat()
            totalDiffY += d.toFloat()
          }
        }
      }
    }

    val uniqueColors = counts.size
    if (opaquePixels == 0) {
      return PixelGridInfo(
        isPixelArt = false,
        blockWidth = 1,
        blockHeight = 1,
        gridWidth = width,
        gridHeight = height,
        uniqueOpaqueColors = 0,
        confidence = 0f,
      )
    }

    val totalPx = width * height
    val hardAlphaRatio = hardAlphaPixels.toFloat() / totalPx.toFloat()

    // Tiny native sprites with crisp alpha edges are treated as 1px pixel art.
    if (width <= 64 && height <= 64 && hardAlphaRatio >= 0.90f && uniqueColors <= 256) {
      return PixelGridInfo(
        isPixelArt = true,
        blockWidth = 1,
        blockHeight = 1,
        gridWidth = width,
        gridHeight = height,
        uniqueOpaqueColors = uniqueColors,
        confidence = 0.92f,
      )
    }

    if (totalDiffX <= 0f || totalDiffY <= 0f) {
      return PixelGridInfo(
        isPixelArt = false,
        blockWidth = 1,
        blockHeight = 1,
        gridWidth = width,
        gridHeight = height,
        uniqueOpaqueColors = uniqueColors,
        confidence = 0f,
      )
    }

    // Check largest block sizes first so an 8px grid is not misreported as 4px or 2px.
    val maxBlock = min(32, min(width, height) / 4)
    var bestBlock = 1
    var bestScore = 0f
    var bestPhaseX = 0
    var bestPhaseY = 0

    for (b in maxBlock downTo 2) {
      var bestOnX = 0f
      var pX = 0
      for (phase in 0 until b) {
        var s = 0f
        var x = phase
        while (x < width) {
          s += diffX[x]
          x += b
        }
        if (s > bestOnX) {
          bestOnX = s
          pX = phase
        }
      }

      var bestOnY = 0f
      var pY = 0
      for (phase in 0 until b) {
        var s = 0f
        var y = phase
        while (y < height) {
          s += diffY[y]
          y += b
        }
        if (s > bestOnY) {
          bestOnY = s
          pY = phase
        }
      }

      val fracX = bestOnX / totalDiffX
      val fracY = bestOnY / totalDiffY
      val rawScore = min(fracX, fracY)

      // Penalize chance alignment for small block sizes (e.g., b=2 hits 50% by luck).
      val chance = 1f / b.toFloat()
      val normalized = ((rawScore - chance) / max(0.001f, 1f - chance)).coerceIn(0f, 1f)

      if (normalized >= 0.84f && rawScore >= 0.88f) {
        bestBlock = b
        bestScore = normalized
        bestPhaseX = pX
        bestPhaseY = pY
        break
      }
      if (normalized > bestScore) {
        bestScore = normalized
      }
    }

    // Double-check cell interior flatness so flat vector icons with occasional grid lines
    // don't falsely trigger pixel-art mode.
    var isPixelArt = false
    if (bestBlock >= 2) {
      val flatOk = measureInteriorFlatness(
        pixels = pixels,
        width = width,
        height = height,
        block = bestBlock,
        phaseX = bestPhaseX,
        phaseY = bestPhaseY,
      )
      if (flatOk >= 0.82f) {
        isPixelArt = true
        bestScore = (bestScore * 0.5f + flatOk * 0.5f).coerceIn(0f, 1f)
      }
    }

    val gw = if (isPixelArt) max(1, (width.toFloat() / bestBlock).roundToInt()) else width
    val gh = if (isPixelArt) max(1, (height.toFloat() / bestBlock).roundToInt()) else height

    return PixelGridInfo(
      isPixelArt = isPixelArt,
      blockWidth = if (isPixelArt) bestBlock else 1,
      blockHeight = if (isPixelArt) bestBlock else 1,
      gridWidth = gw,
      gridHeight = gh,
      uniqueOpaqueColors = uniqueColors,
      confidence = if (isPixelArt) bestScore else 0f,
    )
  }

  private fun measureInteriorFlatness(
    pixels: IntArray,
    width: Int,
    height: Int,
    block: Int,
    phaseX: Int,
    phaseY: Int,
  ): Float {
    var flatCells = 0
    var totalCells = 0
    var y = phaseY
    while (y + block <= height) {
      var x = phaseX
      while (x + block <= width) {
        val cx = x + block / 2
        val cy = y + block / 2
        val center = pixels[cy * width + cx]
        val corner1 = pixels[(y + 1).coerceAtMost(height - 1) * width + (x + 1).coerceAtMost(width - 1)]
        val corner2 = pixels[(y + block - 2).coerceAtLeast(0) * width + (x + block - 2).coerceAtLeast(0)]
        val d1 = argbDiff(center, corner1)
        val d2 = argbDiff(center, corner2)
        if (d1 <= 16 && d2 <= 16) flatCells++
        totalCells++
        x += block
      }
      y += block
    }
    return if (totalCells == 0) 0f else flatCells.toFloat() / totalCells.toFloat()
  }

  /**
   * Samples one representative pixel per logical cell when pixel art is detected,
   * avoiding blurry edge colors in palette extraction.
   */
  fun sampleLogicalGrid(pixels: IntArray, width: Int, height: Int, info: PixelGridInfo): IntArray {
    if (!info.isPixelArt || info.blockWidth <= 1 || info.gridWidth <= 0 || info.gridHeight <= 0) {
      return pixels
    }
    val gw = info.gridWidth
    val gh = info.gridHeight
    val bw = info.blockWidth
    val bh = info.blockHeight
    val out = IntArray(gw * gh)
    for (gy in 0 until gh) {
      val sy = (gy * bh + bh / 2).coerceIn(0, height - 1)
      val srcRow = sy * width
      val dstRow = gy * gw
      for (gx in 0 until gw) {
        val sx = (gx * bw + bw / 2).coerceIn(0, width - 1)
        out[dstRow + gx] = pixels[srcRow + sx]
      }
    }
    return out
  }

  /**
   * Counts exact unique opaque RGB colors in O(N) time without boxing.
   */
  fun countUniqueOpaqueColors(pixels: IntArray): Int {
    val map = IntIntCountMap(512)
    for (p in pixels) {
      if ((p ushr 24) >= ALPHA_CUTOFF) {
        map.increment(p)
      }
    }
    return map.size
  }

  /**
   * Crisp nearest-neighbor framing for pixel art so scaling never introduces
   * intermediate blurred colors.
   */
  fun frameNearestPixels(
    srcPixels: IntArray,
    sw: Int,
    sh: Int,
    outSize: Int,
    effectiveScale: Float,
  ): IntArray {
    val out = IntArray(outSize * outSize)
    val targetBox = outSize * effectiveScale
    val ratio = sw.toFloat() / max(1, sh).toFloat()
    val drawW: Float
    val drawH: Float
    if (ratio >= 1f) {
      drawW = targetBox
      drawH = targetBox / ratio
    } else {
      drawH = targetBox
      drawW = targetBox * ratio
    }
    val left = (outSize - drawW) * 0.5f
    val top = (outSize - drawH) * 0.5f
    val right = left + drawW
    val bottom = top + drawH
    val xScale = sw.toFloat() / max(1f, drawW)
    val yScale = sh.toFloat() / max(1f, drawH)

    for (y in 0 until outSize) {
      val cy = y + 0.5f
      if (cy < top || cy >= bottom) continue
      val sy = ((cy - top) * yScale).toInt().coerceIn(0, sh - 1)
      val srcRow = sy * sw
      val outRow = y * outSize
      for (x in 0 until outSize) {
        val cx = x + 0.5f
        if (cx < left || cx >= right) continue
        val sx = ((cx - left) * xScale).toInt().coerceIn(0, sw - 1)
        val px = srcPixels[srcRow + sx]
        if ((px ushr 24) != 0) {
          out[outRow + x] = px
        }
      }
    }
    return out
  }

  private fun argbDiff(c1: Int, c2: Int): Int =
    abs(((c1 ushr 24) and 0xFF) - ((c2 ushr 24) and 0xFF)) +
      abs(((c1 ushr 16) and 0xFF) - ((c2 ushr 16) and 0xFF)) +
      abs(((c1 ushr 8) and 0xFF) - ((c2 ushr 8) and 0xFF)) +
      abs((c1 and 0xFF) - (c2 and 0xFF))
}
