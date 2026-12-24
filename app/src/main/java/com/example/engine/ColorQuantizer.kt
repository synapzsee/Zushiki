package com.example.engine

import com.example.model.DetectedSwatch
import com.example.model.QuantizeMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Fast local palette extraction using Xiaolin Wu's 3D histogram box-splitting
 * (O(N) histogram pass + constant-size 33^3 prefix sums), optional OKLab
 * k-means++ refinement, and CIEDE2000 perceptual cluster merging.
 */
object ColorQuantizer {
  private const val HIST_SIDE = 33
  private const val HIST_SIZE = HIST_SIDE * HIST_SIDE * HIST_SIDE
  private const val ALPHA_CUTOFF = 24

  private class Box(
    var r0: Int,
    var r1: Int,
    var g0: Int,
    var g1: Int,
    var b0: Int,
    var b1: Int,
    var vol: Int = 0,
  )

  const val UNLIMITED = 0

  fun detectPalette(
    proxyPixels: IntArray,
    maxColors: Int,
    mode: QuantizeMode,
    mergeThresholdDe: Float,
  ): List<DetectedSwatch> {
    var opaqueCount = 0
    for (p in proxyPixels) {
      if ((p ushr 24) >= ALPHA_CUTOFF) opaqueCount++
    }
    if (opaqueCount == 0) return emptyList()

    if (maxColors <= UNLIMITED) {
      return detectAllUniqueColors(proxyPixels, opaqueCount, mergeThresholdDe)
    }

    val targetK = maxColors.coerceIn(2, 256)
    val wuColors = quantizeWu(proxyPixels, targetK)
    val refined = if (mode == QuantizeMode.WuKMeans && wuColors.size in 2..32) {
      refineKMeansOklab(proxyPixels, wuColors, iterations = 4)
    } else {
      wuColors
    }

    val merged = mergeByCiede2000(refined, mergeThresholdDe)
    val labBuf = FloatArray(3)
    val lchBuf = FloatArray(3)

    val counts = IntArray(merged.size)
    val mLabL = FloatArray(merged.size)
    val mLabA = FloatArray(merged.size)
    val mLabB = FloatArray(merged.size)
    for (i in merged.indices) {
      ColorMath.argbToOklabInto(merged[i], labBuf, 0)
      mLabL[i] = labBuf[0]
      mLabA[i] = labBuf[1]
      mLabB[i] = labBuf[2]
    }

    // Fast path for exact lookup when Wu returned many bins.
    val directMap = if (merged.size > 48) {
      IntIntCountMap(merged.size).also { map ->
        for (i in merged.indices) map.put(merged[i], i)
      }
    } else {
      null
    }

    for (p in proxyPixels) {
      if ((p ushr 24) < ALPHA_CUTOFF) continue
      val exact = directMap?.get(p, -1) ?: -1
      val bestIdx = if (exact >= 0) {
        exact
      } else {
        ColorMath.argbToOklabInto(p, labBuf, 0)
        var best = 0
        var bestDist = Float.MAX_VALUE
        val pl = labBuf[0]
        val pa = labBuf[1]
        val pb = labBuf[2]
        for (i in merged.indices) {
          val dl = pl - mLabL[i]
          val da = pa - mLabA[i]
          val db = pb - mLabB[i]
          val d2 = dl * dl + da * da + db * db
          if (d2 < bestDist) {
            bestDist = d2
            best = i
          }
        }
        best
      }
      counts[bestIdx]++
    }

    val total = max(1, opaqueCount).toFloat()
    val swatches = ArrayList<DetectedSwatch>(merged.size)
    for (i in merged.indices) {
      if (counts[i] == 0) continue
      ColorMath.argbToOklabInto(merged[i], labBuf, 0)
      ColorMath.oklabToOklchInto(labBuf[0], labBuf[1], labBuf[2], lchBuf, 0)
      swatches.add(
        DetectedSwatch(
          sourceColor = merged[i] or 0xFF000000.toInt(),
          coverage = counts[i] / total,
          l = lchBuf[0],
          c = lchBuf[1],
          h = lchBuf[2],
        )
      )
    }

    swatches.sortByDescending { it.coverage }
    return swatches
  }

  /**
   * Detects every unique opaque RGB color present in [pixels] with zero upper cap.
   * Uses a primitive open-addressed hash map so even smooth photos finish in O(N + U log U).
   * When [mergeThresholdDe] > 0.1f and unique colors are manageable, merges near-duplicates.
   */
  private fun detectAllUniqueColors(
    pixels: IntArray,
    opaqueCount: Int,
    mergeThresholdDe: Float,
  ): List<DetectedSwatch> {
    val map = IntIntCountMap(512)
    for (p in pixels) {
      if ((p ushr 24) >= ALPHA_CUTOFF) {
        map.increment(p)
      }
    }
    if (map.size == 0) return emptyList()

    val colors = IntArray(map.size)
    val counts = IntArray(map.size)
    var outIdx = 0
    map.forEach { key, count ->
      colors[outIdx] = key
      counts[outIdx] = count
      outIdx++
    }

    // Sort indices by descending pixel count.
    val order = Array(colors.size) { it }
    order.sortByDescending { counts[it] }

    val labBuf = FloatArray(3)
    val lchBuf = FloatArray(3)
    val total = max(1, opaqueCount).toFloat()

    // Merge near-duplicates only when requested and the color count won't stall O(U*K).
    val shouldMerge = mergeThresholdDe > 0.1f && order.size <= 1024
    val swatches = ArrayList<DetectedSwatch>(order.size)

    if (!shouldMerge) {
      for (idx in order) {
        val color = colors[idx] or 0xFF000000.toInt()
        ColorMath.argbToOklabInto(color, labBuf, 0)
        ColorMath.oklabToOklchInto(labBuf[0], labBuf[1], labBuf[2], lchBuf, 0)
        swatches.add(
          DetectedSwatch(
            sourceColor = color,
            coverage = counts[idx] / total,
            l = lchBuf[0],
            c = lchBuf[1],
            h = lchBuf[2],
          )
        )
      }
      return swatches
    }

    val keptColors = ArrayList<Int>(order.size)
    val keptCounts = ArrayList<Int>(order.size)
    val thresh = mergeThresholdDe.toDouble()
    val manhattanFastSkip = (mergeThresholdDe * 18f).roundToInt()

    for (idx in order) {
      val color = colors[idx] or 0xFF000000.toInt()
      var mergedInto = -1
      for (k in keptColors.indices) {
        val existing = keptColors[k]
        if (rgbManhattan(color, existing) > manhattanFastSkip) continue
        if (ColorMath.ciede2000Argb(color, existing) < thresh) {
          mergedInto = k
          break
        }
      }
      if (mergedInto >= 0) {
        keptCounts[mergedInto] += counts[idx]
      } else {
        keptColors.add(color)
        keptCounts.add(counts[idx])
      }
    }

    for (i in keptColors.indices) {
      val color = keptColors[i]
      ColorMath.argbToOklabInto(color, labBuf, 0)
      ColorMath.oklabToOklchInto(labBuf[0], labBuf[1], labBuf[2], lchBuf, 0)
      swatches.add(
        DetectedSwatch(
          sourceColor = color,
          coverage = keptCounts[i] / total,
          l = lchBuf[0],
          c = lchBuf[1],
          h = lchBuf[2],
        )
      )
    }
    swatches.sortByDescending { it.coverage }
    return swatches
  }

  private fun idx(r: Int, g: Int, b: Int): Int = (r * HIST_SIDE + g) * HIST_SIDE + b

  /**
   * Xiaolin Wu optimal variance-minimizing 3D histogram quantizer.
   */
  private fun quantizeWu(pixels: IntArray, maxColors: Int): List<Int> {
    val wt = LongArray(HIST_SIZE)
    val mr = LongArray(HIST_SIZE)
    val mg = LongArray(HIST_SIZE)
    val mb = LongArray(HIST_SIZE)
    val m2 = DoubleArray(HIST_SIZE)

    for (p in pixels) {
      if ((p ushr 24) < ALPHA_CUTOFF) continue
      val r = (p ushr 16) and 0xFF
      val g = (p ushr 8) and 0xFF
      val b = p and 0xFF
      val inr = (r ushr 3) + 1
      val ing = (g ushr 3) + 1
      val inb = (b ushr 3) + 1
      val ind = idx(inr, ing, inb)
      wt[ind]++
      mr[ind] += r.toLong()
      mg[ind] += g.toLong()
      mb[ind] += b.toLong()
      m2[ind] += (r * r + g * g + b * b).toDouble()
    }

    // Build 3D cumulative moments in place (constant 33^3 work).
    val area = LongArray(HIST_SIDE)
    val areaR = LongArray(HIST_SIDE)
    val areaG = LongArray(HIST_SIDE)
    val areaB = LongArray(HIST_SIDE)
    val area2 = DoubleArray(HIST_SIDE)

    for (r in 1 until HIST_SIDE) {
      area.fill(0L)
      areaR.fill(0L)
      areaG.fill(0L)
      areaB.fill(0L)
      area2.fill(0.0)
      for (g in 1 until HIST_SIDE) {
        var line = 0L
        var lineR = 0L
        var lineG = 0L
        var lineB = 0L
        var line2 = 0.0
        for (b in 1 until HIST_SIDE) {
          val ind = idx(r, g, b)
          line += wt[ind]
          lineR += mr[ind]
          lineG += mg[ind]
          lineB += mb[ind]
          line2 += m2[ind]
          area[b] += line
          areaR[b] += lineR
          areaG[b] += lineG
          areaB[b] += lineB
          area2[b] += line2
          val prev = idx(r - 1, g, b)
          wt[ind] = wt[prev] + area[b]
          mr[ind] = mr[prev] + areaR[b]
          mg[ind] = mg[prev] + areaG[b]
          mb[ind] = mb[prev] + areaB[b]
          m2[ind] = m2[prev] + area2[b]
        }
      }
    }

    fun vol(box: Box, m: LongArray): Long =
      m[idx(box.r1, box.g1, box.b1)] -
        m[idx(box.r1, box.g1, box.b0)] -
        m[idx(box.r1, box.g0, box.b1)] +
        m[idx(box.r1, box.g0, box.b0)] -
        m[idx(box.r0, box.g1, box.b1)] +
        m[idx(box.r0, box.g1, box.b0)] +
        m[idx(box.r0, box.g0, box.b1)] -
        m[idx(box.r0, box.g0, box.b0)]

    fun volD(box: Box, m: DoubleArray): Double =
      m[idx(box.r1, box.g1, box.b1)] -
        m[idx(box.r1, box.g1, box.b0)] -
        m[idx(box.r1, box.g0, box.b1)] +
        m[idx(box.r1, box.g0, box.b0)] -
        m[idx(box.r0, box.g1, box.b1)] +
        m[idx(box.r0, box.g1, box.b0)] +
        m[idx(box.r0, box.g0, box.b1)] -
        m[idx(box.r0, box.g0, box.b0)]

    fun bottom(box: Box, dir: Int, m: LongArray): Long = when (dir) {
      0 -> -m[idx(box.r0, box.g1, box.b1)] + m[idx(box.r0, box.g1, box.b0)] +
        m[idx(box.r0, box.g0, box.b1)] - m[idx(box.r0, box.g0, box.b0)]
      1 -> -m[idx(box.r1, box.g0, box.b1)] + m[idx(box.r1, box.g0, box.b0)] +
        m[idx(box.r0, box.g0, box.b1)] - m[idx(box.r0, box.g0, box.b0)]
      else -> -m[idx(box.r1, box.g1, box.b0)] + m[idx(box.r1, box.g0, box.b0)] +
        m[idx(box.r0, box.g1, box.b0)] - m[idx(box.r0, box.g0, box.b0)]
    }

    fun top(box: Box, dir: Int, pos: Int, m: LongArray): Long = when (dir) {
      0 -> m[idx(pos, box.g1, box.b1)] - m[idx(pos, box.g1, box.b0)] -
        m[idx(pos, box.g0, box.b1)] + m[idx(pos, box.g0, box.b0)]
      1 -> m[idx(box.r1, pos, box.b1)] - m[idx(box.r1, pos, box.b0)] -
        m[idx(box.r0, pos, box.b1)] + m[idx(box.r0, pos, box.b0)]
      else -> m[idx(box.r1, box.g1, pos)] - m[idx(box.r1, box.g0, pos)] -
        m[idx(box.r0, box.g1, pos)] + m[idx(box.r0, box.g0, pos)]
    }

    fun variance(box: Box): Double {
      val dr = vol(box, mr).toDouble()
      val dg = vol(box, mg).toDouble()
      val db = vol(box, mb).toDouble()
      val xx = volD(box, m2)
      val w = vol(box, wt).toDouble()
      if (w <= 0.0) return 0.0
      return xx - (dr * dr + dg * dg + db * db) / w
    }

    fun maximize(
      box: Box,
      dir: Int,
      first: Int,
      last: Int,
      wholeR: Long,
      wholeG: Long,
      wholeB: Long,
      wholeW: Long,
      outCut: IntArray,
    ): Double {
      val baseR = bottom(box, dir, mr)
      val baseG = bottom(box, dir, mg)
      val baseB = bottom(box, dir, mb)
      val baseW = bottom(box, dir, wt)
      var maxScore = 0.0
      outCut[0] = -1

      for (i in first until last) {
        val halfR = baseR + top(box, dir, i, mr)
        val halfG = baseG + top(box, dir, i, mg)
        val halfB = baseB + top(box, dir, i, mb)
        val halfW = baseW + top(box, dir, i, wt)
        if (halfW <= 0L) continue
        val temp1 = (halfR * halfR + halfG * halfG + halfB * halfB).toDouble() / halfW.toDouble()

        val remW = wholeW - halfW
        if (remW <= 0L) continue
        val remR = wholeR - halfR
        val remG = wholeG - halfG
        val remB = wholeB - halfB
        val temp2 = (remR * remR + remG * remG + remB * remB).toDouble() / remW.toDouble()

        val score = temp1 + temp2
        if (score > maxScore) {
          maxScore = score
          outCut[0] = i
        }
      }
      return maxScore
    }

    fun cut(set1: Box, set2: Box): Boolean {
      val wholeR = vol(set1, mr)
      val wholeG = vol(set1, mg)
      val wholeB = vol(set1, mb)
      val wholeW = vol(set1, wt)

      val cutR = IntArray(1)
      val cutG = IntArray(1)
      val cutB = IntArray(1)

      val maxR = maximize(set1, 0, set1.r0 + 1, set1.r1, wholeR, wholeG, wholeB, wholeW, cutR)
      val maxG = maximize(set1, 1, set1.g0 + 1, set1.g1, wholeR, wholeG, wholeB, wholeW, cutG)
      val maxB = maximize(set1, 2, set1.b0 + 1, set1.b1, wholeR, wholeG, wholeB, wholeW, cutB)

      val dir = when {
        maxR >= maxG && maxR >= maxB -> {
          if (cutR[0] < 0) return false
          0
        }
        maxG >= maxR && maxG >= maxB -> {
          if (cutG[0] < 0) return false
          1
        }
        else -> {
          if (cutB[0] < 0) return false
          2
        }
      }

      set2.r1 = set1.r1
      set2.g1 = set1.g1
      set2.b1 = set1.b1
      when (dir) {
        0 -> {
          set1.r1 = cutR[0]
          set2.r0 = cutR[0]
          set2.g0 = set1.g0
          set2.b0 = set1.b0
        }
        1 -> {
          set1.g1 = cutG[0]
          set2.r0 = set1.r0
          set2.g0 = cutG[0]
          set2.b0 = set1.b0
        }
        else -> {
          set1.b1 = cutB[0]
          set2.r0 = set1.r0
          set2.g0 = set1.g0
          set2.b0 = cutB[0]
        }
      }
      set1.vol = (set1.r1 - set1.r0) * (set1.g1 - set1.g0) * (set1.b1 - set1.b0)
      set2.vol = (set2.r1 - set2.r0) * (set2.g1 - set2.g0) * (set2.b1 - set2.b0)
      return true
    }

    val boxes = ArrayList<Box>(maxColors)
    val vv = DoubleArray(maxColors)
    boxes.add(Box(0, 32, 0, 32, 0, 32))
    vv[0] = variance(boxes[0])

    var next = 0
    var count = 1
    while (count < maxColors) {
      val splitBox = Box(0, 0, 0, 0, 0, 0)
      if (cut(boxes[next], splitBox)) {
        vv[next] = if (boxes[next].vol > 1) variance(boxes[next]) else 0.0
        boxes.add(splitBox)
        vv[count] = if (splitBox.vol > 1) variance(splitBox) else 0.0
        count++
      } else {
        vv[next] = 0.0
      }

      next = 0
      var temp = vv[0]
      for (k in 1 until count) {
        if (vv[k] > temp) {
          temp = vv[k]
          next = k
        }
      }
      if (temp <= 0.0) break
    }

    val result = ArrayList<Int>(count)
    for (box in boxes) {
      val weight = vol(box, wt)
      if (weight <= 0L) continue
      val r = (vol(box, mr).toDouble() / weight.toDouble()).roundToInt().coerceIn(0, 255)
      val g = (vol(box, mg).toDouble() / weight.toDouble()).roundToInt().coerceIn(0, 255)
      val b = (vol(box, mb).toDouble() / weight.toDouble()).roundToInt().coerceIn(0, 255)
      result.add(ColorMath.argb(255, r, g, b))
    }
    return result
  }

  /**
   * Refines Wu seed centroids in perceptual OKLab space using flat primitive arrays.
   */
  private fun refineKMeansOklab(
    proxyPixels: IntArray,
    seeds: List<Int>,
    iterations: Int,
  ): List<Int> {
    val k = seeds.size
    val stride = max(1, proxyPixels.size / 4096)
    var sampleCount = 0
    var i = 0
    while (i < proxyPixels.size) {
      if ((proxyPixels[i] ushr 24) >= ALPHA_CUTOFF) sampleCount++
      i += stride
    }
    if (sampleCount == 0) return seeds

    val sL = FloatArray(sampleCount)
    val sA = FloatArray(sampleCount)
    val sB = FloatArray(sampleCount)
    val buf = FloatArray(3)
    var idxOut = 0
    i = 0
    while (i < proxyPixels.size) {
      val p = proxyPixels[i]
      if ((p ushr 24) >= ALPHA_CUTOFF) {
        ColorMath.argbToOklabInto(p, buf, 0)
        sL[idxOut] = buf[0]
        sA[idxOut] = buf[1]
        sB[idxOut] = buf[2]
        idxOut++
      }
      i += stride
    }

    val cL = FloatArray(k)
    val cA = FloatArray(k)
    val cB = FloatArray(k)
    for (c in 0 until k) {
      ColorMath.argbToOklabInto(seeds[c], buf, 0)
      cL[c] = buf[0]
      cA[c] = buf[1]
      cB[c] = buf[2]
    }

    // k-means++ re-seeding for better spread when a color occupies a small crest/flag detail.
    if (k >= 2 && sampleCount >= k) {
      val chosen = BooleanArray(k)
      var darkest = 0
      var minDist = Float.MAX_VALUE
      val distSq = FloatArray(sampleCount)
      for (s in 0 until sampleCount) {
        val dl = sL[s] - cL[0]
        val da = sA[s] - cA[0]
        val db = sB[s] - cB[0]
        val d = dl * dl + da * da + db * db
        if (d < minDist) {
          minDist = d
          darkest = s
        }
      }
      cL[0] = sL[darkest]
      cA[0] = sA[darkest]
      cB[0] = sB[darkest]
      chosen[0] = true

      for (ci in 1 until k) {
        var farthestIdx = 0
        var maxD = -1f
        for (s in 0 until sampleCount) {
          var best = Float.MAX_VALUE
          for (prev in 0 until ci) {
            val dl = sL[s] - cL[prev]
            val da = sA[s] - cA[prev]
            val db = sB[s] - cB[prev]
            val d = dl * dl + da * da + db * db
            if (d < best) best = d
          }
          distSq[s] = best
          if (best > maxD) {
            maxD = best
            farthestIdx = s
          }
        }
        // Blend Wu centroid with farthest OKLab outlier to keep both mass and accents.
        cL[ci] = (cL[ci] * 0.45f + sL[farthestIdx] * 0.55f)
        cA[ci] = (cA[ci] * 0.45f + sA[farthestIdx] * 0.55f)
        cB[ci] = (cB[ci] * 0.45f + sB[farthestIdx] * 0.55f)
        chosen[ci] = true
      }
    }

    val sumL = FloatArray(k)
    val sumA = FloatArray(k)
    val sumB = FloatArray(k)
    val counts = IntArray(k)

    repeat(iterations) {
      sumL.fill(0f)
      sumA.fill(0f)
      sumB.fill(0f)
      counts.fill(0)

      for (s in 0 until sampleCount) {
        val pl = sL[s]
        val pa = sA[s]
        val pb = sB[s]
        var best = 0
        var bestD = Float.MAX_VALUE
        for (c in 0 until k) {
          val dl = pl - cL[c]
          val da = pa - cA[c]
          val db = pb - cB[c]
          val d = dl * dl + da * da + db * db
          if (d < bestD) {
            bestD = d
            best = c
          }
        }
        sumL[best] += pl
        sumA[best] += pa
        sumB[best] += pb
        counts[best]++
      }

      for (c in 0 until k) {
        val cnt = counts[c]
        if (cnt > 0) {
          cL[c] = sumL[c] / cnt
          cA[c] = sumA[c] / cnt
          cB[c] = sumB[c] / cnt
        }
      }
    }

    val out = ArrayList<Int>(k)
    for (c in 0 until k) {
      if (counts[c] > 0) {
        out.add(ColorMath.oklabToArgb(cL[c], cA[c], cB[c], 255))
      }
    }
    return if (out.isEmpty()) seeds else out
  }

  /**
   * Greedily merges colors closer than [thresholdDe] using CIEDE2000.
   */
  fun mergeByCiede2000(colors: List<Int>, thresholdDe: Float): List<Int> {
    if (colors.size <= 1 || thresholdDe <= 0.1f) return colors
    val kept = ArrayList<Int>(colors.size)
    val thresh = thresholdDe.toDouble()
    for (color in colors) {
      var duplicate = false
      for (existing in kept) {
        if (ColorMath.ciede2000Argb(color, existing) < thresh) {
          duplicate = true
          break
        }
      }
      if (!duplicate) kept.add(color)
    }
    return if (kept.isEmpty()) colors.take(1) else kept
  }

  /**
   * Maps a color to the nearest palette entry using squared OKLab distance.
   */
  fun nearestIndexOklab(
    l: Float,
    a: Float,
    b: Float,
    palL: FloatArray,
    palA: FloatArray,
    palB: FloatArray,
  ): Int {
    var bestIdx = 0
    var bestDist = Float.MAX_VALUE
    for (i in palL.indices) {
      val dl = l - palL[i]
      val da = a - palA[i]
      val db = b - palB[i]
      val d = dl * dl + da * da + db * db
      if (d < bestDist) {
        bestDist = d
        bestIdx = i
      }
    }
    return bestIdx
  }

  /**
   * Downsamples ARGB pixels into a compact square/aspect proxy for fast analysis.
   */
  fun buildProxy(src: IntArray, width: Int, height: Int, maxDim: Int): Pair<IntArray, Pair<Int, Int>> {
    val largest = max(width, height)
    if (largest <= maxDim) return src to (width to height)
    val scale = maxDim.toFloat() / largest.toFloat()
    val pw = max(1, (width * scale).roundToInt())
    val ph = max(1, (height * scale).roundToInt())
    val out = IntArray(pw * ph)
    val xRatio = width.toFloat() / pw.toFloat()
    val yRatio = height.toFloat() / ph.toFloat()
    for (y in 0 until ph) {
      val sy = min(height - 1, (y * yRatio).toInt())
      val srcRow = sy * width
      val dstRow = y * pw
      for (x in 0 until pw) {
        val sx = min(width - 1, (x * xRatio).toInt())
        out[dstRow + x] = src[srcRow + sx]
      }
    }
    return out to (pw to ph)
  }

  /**
   * Fast integer luminance distance helper used for quick early exits.
   */
  fun rgbManhattan(c1: Int, c2: Int): Int =
    abs(((c1 ushr 16) and 0xFF) - ((c2 ushr 16) and 0xFF)) +
      abs(((c1 ushr 8) and 0xFF) - ((c2 ushr 8) and 0xFF)) +
      abs((c1 and 0xFF) - (c2 and 0xFF))
}
