package com.example.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Edge-preserving Guided Image Filter (O(N) via separable sliding box sums),
 * optional OKLab-SLIC superpixel segmentation, and Sobel edge detector.
 */
object ImageFilters {
  /**
   * Self-guided filter over RGB channels independently with alpha preserved.
   * Runtime is linear in pixel count and independent of [radius].
   */
  fun guidedFilter(
    src: IntArray,
    width: Int,
    height: Int,
    radius: Int,
    epsilon: Float,
  ): IntArray {
    if (radius <= 0 || width < 4 || height < 4) return src.copyOf()
    val n = width * height
    val eps = epsilon.coerceIn(0.0005f, 0.25f)
    val rPlane = FloatArray(n)
    val gPlane = FloatArray(n)
    val bPlane = FloatArray(n)
    val inv255 = 1f / 255f

    for (i in 0 until n) {
      val p = src[i]
      rPlane[i] = ((p ushr 16) and 0xFF) * inv255
      gPlane[i] = ((p ushr 8) and 0xFF) * inv255
      bPlane[i] = (p and 0xFF) * inv255
    }

    val temp = FloatArray(n)
    val tmp2 = FloatArray(n)
    val rr = filterChannel(rPlane, width, height, radius, eps, temp, tmp2)
    val gg = filterChannel(gPlane, width, height, radius, eps, temp, tmp2)
    val bb = filterChannel(bPlane, width, height, radius, eps, temp, tmp2)

    val out = IntArray(n)
    for (i in 0 until n) {
      val a = src[i] and 0xFF000000.toInt()
      val r = (rr[i] * 255f).roundToInt().coerceIn(0, 255)
      val g = (gg[i] * 255f).roundToInt().coerceIn(0, 255)
      val b = (bb[i] * 255f).roundToInt().coerceIn(0, 255)
      out[i] = a or (r shl 16) or (g shl 8) or b
    }
    return out
  }

  private fun filterChannel(
    input: FloatArray,
    w: Int,
    h: Int,
    radius: Int,
    eps: Float,
    scratch: FloatArray,
    scratch2: FloatArray,
  ): FloatArray {
    val n = w * h
    val meanI = FloatArray(n)
    val ii = FloatArray(n)
    val meanII = FloatArray(n)

    for (i in 0 until n) {
      val v = input[i]
      ii[i] = v * v
    }

    boxBlur(input, meanI, scratch, w, h, radius)
    boxBlur(ii, meanII, scratch, w, h, radius)

    val a = FloatArray(n)
    val b = FloatArray(n)
    for (i in 0 until n) {
      val m = meanI[i]
      val varI = max(0f, meanII[i] - m * m)
      val ai = varI / (varI + eps)
      a[i] = ai
      b[i] = m - ai * m
    }

    boxBlur(a, scratch2, scratch, w, h, radius)
    val meanB = meanI
    boxBlur(b, meanB, scratch, w, h, radius)

    val out = FloatArray(n)
    for (i in 0 until n) {
      out[i] = (scratch2[i] * input[i] + meanB[i]).coerceIn(0f, 1f)
    }
    return out
  }

  /**
   * Separable O(N) sliding-window box blur.
   */
  private fun boxBlur(
    src: FloatArray,
    dst: FloatArray,
    temp: FloatArray,
    w: Int,
    h: Int,
    radius: Int,
  ) {
    val r = min(radius, min(w, h) / 2 - 1).coerceAtLeast(1)

    // Horizontal pass
    for (y in 0 until h) {
      val row = y * w
      var sum = 0f
      var count = 0
      for (x in 0..min(r, w - 1)) {
        sum += src[row + x]
        count++
      }
      for (x in 0 until w) {
        temp[row + x] = sum / count
        val addX = x + r + 1
        val remX = x - r
        if (addX < w) {
          sum += src[row + addX]
          count++
        }
        if (remX >= 0) {
          sum -= src[row + remX]
          count--
        }
      }
    }

    // Vertical pass
    for (x in 0 until w) {
      var sum = 0f
      var count = 0
      for (y in 0..min(r, h - 1)) {
        sum += temp[y * w + x]
        count++
      }
      for (y in 0 until h) {
        dst[y * w + x] = sum / count
        val addY = y + r + 1
        val remY = y - r
        if (addY < h) {
          sum += temp[addY * w + x]
          count++
        }
        if (remY >= 0) {
          sum -= temp[remY * w + x]
          count--
        }
      }
    }
  }

  /**
   * Compact OKLab-SLIC superpixel pass to flatten noisy texture regions while
   * keeping heraldic crest edges and flag boundaries sharp.
   */
  fun applyOklabSlic(
    src: IntArray,
    width: Int,
    height: Int,
    targetSegments: Int,
    compactness: Float = 0.08f,
    iterations: Int = 3,
  ): IntArray {
    val n = width * height
    val kTarget = targetSegments.coerceIn(12, 160)
    val step = max(4, sqrt(n.toFloat() / kTarget).roundToInt())

    val labL = FloatArray(n)
    val labA = FloatArray(n)
    val labB = FloatArray(n)
    val buf = FloatArray(3)
    for (i in 0 until n) {
      ColorMath.argbToOklabInto(src[i], buf, 0)
      labL[i] = buf[0]
      labA[i] = buf[1]
      labB[i] = buf[2]
    }

    val cols = max(1, width / step)
    val rows = max(1, height / step)
    val numSeeds = cols * rows
    val cL = FloatArray(numSeeds)
    val cA = FloatArray(numSeeds)
    val cB = FloatArray(numSeeds)
    val cX = FloatArray(numSeeds)
    val cY = FloatArray(numSeeds)

    var sIdx = 0
    for (gy in 0 until rows) {
      val sy = min(height - 1, gy * step + step / 2)
      for (gx in 0 until cols) {
        val sx = min(width - 1, gx * step + step / 2)
        val p = sy * width + sx
        cL[sIdx] = labL[p]
        cA[sIdx] = labA[p]
        cB[sIdx] = labB[p]
        cX[sIdx] = sx.toFloat()
        cY[sIdx] = sy.toFloat()
        sIdx++
      }
    }

    val labels = IntArray(n) { -1 }
    val dists = FloatArray(n) { Float.MAX_VALUE }
    val spatialWeight = (compactness / step) * (compactness / step)

    val sumL = FloatArray(numSeeds)
    val sumA = FloatArray(numSeeds)
    val sumB = FloatArray(numSeeds)
    val sumX = FloatArray(numSeeds)
    val sumY = FloatArray(numSeeds)
    val sumCount = IntArray(numSeeds)
    val sumAlpha = IntArray(numSeeds)

    repeat(iterations) {
      dists.fill(Float.MAX_VALUE)
      for (k in 0 until numSeeds) {
        val cx = cX[k].toInt()
        val cy = cY[k].toInt()
        val x0 = max(0, cx - step)
        val x1 = min(width - 1, cx + step)
        val y0 = max(0, cy - step)
        val y1 = min(height - 1, cy + step)
        val kl = cL[k]
        val ka = cA[k]
        val kb = cB[k]
        val kxf = cX[k]
        val kyf = cY[k]

        for (y in y0..y1) {
          val row = y * width
          val dy = y - kyf
          val dy2 = dy * dy
          for (x in x0..x1) {
            val p = row + x
            val dl = labL[p] - kl
            val da = labA[p] - ka
            val db = labB[p] - kb
            val dx = x - kxf
            val d = (dl * dl + da * da + db * db) + (dx * dx + dy2) * spatialWeight
            if (d < dists[p]) {
              dists[p] = d
              labels[p] = k
            }
          }
        }
      }

      sumL.fill(0f)
      sumA.fill(0f)
      sumB.fill(0f)
      sumX.fill(0f)
      sumY.fill(0f)
      sumCount.fill(0)
      sumAlpha.fill(0)

      for (y in 0 until height) {
        val row = y * width
        for (x in 0 until width) {
          val p = row + x
          val lbl = labels[p]
          if (lbl < 0) continue
          sumL[lbl] += labL[p]
          sumA[lbl] += labA[p]
          sumB[lbl] += labB[p]
          sumX[lbl] += x
          sumY[lbl] += y
          sumAlpha[lbl] += (src[p] ushr 24) and 0xFF
          sumCount[lbl]++
        }
      }

      for (k in 0 until numSeeds) {
        val cnt = sumCount[k]
        if (cnt > 0) {
          cL[k] = sumL[k] / cnt
          cA[k] = sumA[k] / cnt
          cB[k] = sumB[k] / cnt
          cX[k] = sumX[k] / cnt
          cY[k] = sumY[k] / cnt
        }
      }
    }

    val clusterColor = IntArray(numSeeds)
    for (k in 0 until numSeeds) {
      val cnt = sumCount[k]
      if (cnt > 0) {
        val a = (sumAlpha[k] / cnt).coerceIn(0, 255)
        clusterColor[k] = ColorMath.oklabToArgb(cL[k], cA[k], cB[k], a)
      }
    }

    val out = IntArray(n)
    for (i in 0 until n) {
      val lbl = labels[i]
      val origAlpha = src[i] and 0xFF000000.toInt()
      out[i] = if (lbl >= 0 && sumCount[lbl] > 0) {
        origAlpha or (clusterColor[lbl] and 0x00FFFFFF)
      } else {
        src[i]
      }
    }
    return out
  }

  /**
   * Computes normalized Sobel edge magnitude in [0..1] over perceptual luminance.
   */
  fun computeSobelEdges(src: IntArray, width: Int, height: Int): FloatArray {
    val n = width * height
    val lum = FloatArray(n)
    for (i in 0 until n) {
      val p = src[i]
      val a = ((p ushr 24) and 0xFF) / 255f
      val r = ((p ushr 16) and 0xFF) / 255f
      val g = ((p ushr 8) and 0xFF) / 255f
      val b = (p and 0xFF) / 255f
      lum[i] = (0.2126f * r + 0.7152f * g + 0.0722f * b) * a
    }

    val edges = FloatArray(n)
    for (y in 1 until height - 1) {
      val r0 = (y - 1) * width
      val r1 = y * width
      val r2 = (y + 1) * width
      for (x in 1 until width - 1) {
        val tl = lum[r0 + x - 1]
        val tc = lum[r0 + x]
        val tr = lum[r0 + x + 1]
        val ml = lum[r1 + x - 1]
        val mr = lum[r1 + x + 1]
        val bl = lum[r2 + x - 1]
        val bc = lum[r2 + x]
        val br = lum[r2 + x + 1]

        val gx = -tl + tr - 2f * ml + 2f * mr - bl + br
        val gy = -tl - 2f * tc - tr + bl + 2f * bc + br
        edges[r1 + x] = min(1f, (abs(gx) + abs(gy)) * 0.35f)
      }
    }
    return edges
  }

  /**
   * Fast nearest-neighbor pixelation block pass.
   */
  fun applyPixelate(src: IntArray, width: Int, height: Int, blockSize: Int): IntArray {
    val b = blockSize.coerceIn(1, 24)
    if (b <= 1) return src
    val out = IntArray(width * height)
    var y = 0
    while (y < height) {
      val yEnd = min(height, y + b)
      var x = 0
      while (x < width) {
        val xEnd = min(width, x + b)
        val cx = min(width - 1, x + b / 2)
        val cy = min(height - 1, y + b / 2)
        val sample = src[cy * width + cx]
        for (yy in y until yEnd) {
          val row = yy * width
          for (xx in x until xEnd) {
            out[row + xx] = sample
          }
        }
        x += b
      }
      y += b
    }
    return out
  }
}
