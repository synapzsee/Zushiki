package com.example.engine

import com.example.model.SubjectContrastInfo
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Analyzes the main subject near the center of an icon (inside the safe zone),
 * compares its dominant color against its immediate adjacent ring and the
 * background plate, and optionally enforces minimum OKLab lightness contrast
 * so light tints (such as white-cyan on white) stay readable.
 */
object SubjectAnalyzer {
  private const val ALPHA_CUTOFF = 24

  data class Analysis(
    val info: SubjectContrastInfo,
    val subjectMask: BooleanArray,
  )

  fun analyze(
    pixels: IntArray,
    width: Int,
    height: Int,
    plateColor: Int,
    transparentBackground: Boolean,
  ): Analysis {
    val n = width * height
    if (width <= 0 || height <= 0 || pixels.size < n) {
      return Analysis(SubjectContrastInfo(), BooleanArray(0))
    }

    val cx = width * 0.5f
    val cy = height * 0.5f
    val innerR = min(width, height) * 0.24f
    val outerR = min(width, height) * 0.42f
    val innerR2 = innerR * innerR
    val outerR2 = outerR * outerR

    var sumL = 0.0
    var sumA = 0.0
    var sumB = 0.0
    var sumW = 0.0
    val labBuf = FloatArray(3)
    var centerOpaque = 0

    // Accumulate Gaussian/radial-weighted OKLab average inside the center subject zone.
    for (y in 0 until height) {
      val dy = y + 0.5f - cy
      val dy2 = dy * dy
      if (dy2 > innerR2) continue
      val row = y * width
      for (x in 0 until width) {
        val dx = x + 0.5f - cx
        val d2 = dx * dx + dy2
        if (d2 > innerR2) continue
        val px = pixels[row + x]
        val a = (px ushr 24) and 0xFF
        if (a < ALPHA_CUTOFF) continue
        centerOpaque++
        val w = (1f - d2 / innerR2) * (a / 255f)
        ColorMath.argbToOklabInto(px, labBuf, 0)
        sumL += labBuf[0] * w
        sumA += labBuf[1] * w
        sumB += labBuf[2] * w
        sumW += w
      }
    }

    if (centerOpaque == 0 || sumW <= 0.001) {
      return Analysis(
        SubjectContrastInfo(
          hasSubject = false,
          plateColor = if (transparentBackground) 0 else plateColor or 0xFF000000.toInt(),
        ),
        BooleanArray(n),
      )
    }

    val subjL = (sumL / sumW).toFloat()
    val subjA = (sumA / sumW).toFloat()
    val subjB = (sumB / sumW).toFloat()
    val subjColor = ColorMath.oklabToArgb(subjL, subjA, subjB, 255)

    // Mark pixels in the inner zone perceptually close to the center subject color.
    val subjectMask = BooleanArray(n)
    val subjectDistLimit2 = 0.028f
    var maskCount = 0
    for (y in 0 until height) {
      val dy = y + 0.5f - cy
      val dy2 = dy * dy
      if (dy2 > outerR2) continue
      val row = y * width
      for (x in 0 until width) {
        val dx = x + 0.5f - cx
        val d2 = dx * dx + dy2
        if (d2 > outerR2) continue
        val idx = row + x
        val px = pixels[idx]
        if ((px ushr 24) < ALPHA_CUTOFF) continue
        ColorMath.argbToOklabInto(px, labBuf, 0)
        val dl = labBuf[0] - subjL
        val da = labBuf[1] - subjA
        val db = labBuf[2] - subjB
        if (dl * dl + da * da + db * db <= subjectDistLimit2) {
          subjectMask[idx] = true
          maskCount++
        }
      }
    }

    // Measure adjacent pixels directly bordering the subject mask (4-neighborhood dilation).
    var adjL = 0.0
    var adjA = 0.0
    var adjB = 0.0
    var adjCount = 0
    val opaquePlate = plateColor or 0xFF000000.toInt()
    val plateLab = FloatArray(3)
    if (!transparentBackground) {
      ColorMath.argbToOklabInto(opaquePlate, plateLab, 0)
    }

    for (y in 1 until height - 1) {
      val row = y * width
      for (x in 1 until width - 1) {
        val idx = row + x
        if (subjectMask[idx]) continue
        val touches = subjectMask[idx - 1] || subjectMask[idx + 1] ||
          subjectMask[idx - width] || subjectMask[idx + width]
        if (!touches) continue
        val px = pixels[idx]
        val a = (px ushr 24) and 0xFF
        if (a < ALPHA_CUTOFF) {
          if (!transparentBackground) {
            adjL += plateLab[0]
            adjA += plateLab[1]
            adjB += plateLab[2]
            adjCount++
          }
        } else {
          ColorMath.argbToOklabInto(px, labBuf, 0)
          adjL += labBuf[0]
          adjA += labBuf[1]
          adjB += labBuf[2]
          adjCount++
        }
      }
    }

    val adjacentColor = if (adjCount > 0) {
      ColorMath.oklabToArgb(
        (adjL / adjCount).toFloat(),
        (adjA / adjCount).toFloat(),
        (adjB / adjCount).toFloat(),
        255,
      )
    } else if (!transparentBackground) {
      opaquePlate
    } else {
      subjColor
    }

    val adjLabL = if (adjCount > 0) (adjL / adjCount).toFloat() else plateLab[0]
    val deltaLAdj = abs(subjL - adjLabL)
    val deltaEAdj = ColorMath.ciede2000Argb(subjColor, adjacentColor).toFloat()

    val deltaLPlate = if (!transparentBackground) abs(subjL - plateLab[0]) else 1f
    val deltaEPlate = if (!transparentBackground) {
      ColorMath.ciede2000Argb(subjColor, opaquePlate).toFloat()
    } else {
      100f
    }

    return Analysis(
      info = SubjectContrastInfo(
        hasSubject = maskCount > 0,
        subjectColor = subjColor,
        adjacentColor = adjacentColor,
        plateColor = if (transparentBackground) 0 else opaquePlate,
        deltaLAdjacent = deltaLAdj,
        deltaEAdjacent = deltaEAdj,
        deltaLPlate = deltaLPlate,
        deltaEPlate = deltaEPlate,
        adjusted = false,
        adjustedSubjectColor = subjColor,
      ),
      subjectMask = subjectMask,
    )
  }

  /**
   * Shifts the luminance (keeping hue) of a foreground color until it achieves
   * at least [minDeltaL] OKLab lightness separation from [referenceColor].
   */
  fun ensureOklabContrast(
    fgColor: Int,
    referenceColor: Int,
    minDeltaL: Float,
  ): Int {
    val targetGap = minDeltaL.coerceIn(0f, 0.65f)
    if (targetGap <= 0.01f) return fgColor
    val fgLab = ColorMath.argbToOklab(fgColor)
    val refLab = ColorMath.argbToOklab(referenceColor)
    val gap = abs(fgLab[0] - refLab[0])
    if (gap >= targetGap) return fgColor

    val pushDarker = refLab[0] >= 0.55f
    val newL = if (pushDarker) {
      (refLab[0] - targetGap).coerceIn(0.08f, 0.96f)
    } else {
      (refLab[0] + targetGap).coerceIn(0.08f, 0.96f)
    }
    // Keep chroma perceptible when pushing a near-white cyan/tint darker so it doesn't turn muddy gray.
    val chromaBoost = if (pushDarker) {
      val c = sqrt(fgLab[1] * fgLab[1] + fgLab[2] * fgLab[2])
      if (c > 0.015f && c < 0.14f) 1.35f else 1.0f
    } else {
      1.0f
    }
    val alpha = (fgColor ushr 24) and 0xFF
    return ColorMath.oklabToArgb(
      newL,
      fgLab[1] * chromaBoost,
      fgLab[2] * chromaBoost,
      if (alpha == 0) 255 else alpha,
    )
  }

  /**
   * Applies the automatic center-subject OKLab contrast guard in place on [pixels].
   * Only shifts pixels belonging to the center subject mask when the subject color
   * collides with either its immediate adjacent ring or the background plate.
   */
  fun applyContrastGuard(
    pixels: IntArray,
    width: Int,
    height: Int,
    plateColor: Int,
    transparentBackground: Boolean,
    minDeltaL: Float,
  ): SubjectContrastInfo {
    val analysis = analyze(pixels, width, height, plateColor, transparentBackground)
    val info = analysis.info
    if (!info.hasSubject || minDeltaL <= 0.01f) return info

    val checkPlate = !transparentBackground && info.deltaLPlate < minDeltaL
    val checkAdj = info.deltaLAdjacent < minDeltaL
    if (!checkPlate && !checkAdj) return info

    // Choose the closer colliding reference so one clean shift separates both.
    val refColor = when {
      checkPlate && checkAdj -> if (info.deltaLPlate <= info.deltaLAdjacent) info.plateColor else info.adjacentColor
      checkPlate -> info.plateColor
      else -> info.adjacentColor
    }

    val adjustedRef = ensureOklabContrast(info.subjectColor, refColor, minDeltaL)
    val origLab = ColorMath.argbToOklab(info.subjectColor)
    val nextLab = ColorMath.argbToOklab(adjustedRef)
    val shiftL = nextLab[0] - origLab[0]
    val scaleA = if (abs(origLab[1]) > 0.008f) (nextLab[1] / origLab[1]).coerceIn(0.8f, 1.5f) else 1f
    val scaleB = if (abs(origLab[2]) > 0.008f) (nextLab[2] / origLab[2]).coerceIn(0.8f, 1.5f) else 1f

    val labBuf = FloatArray(3)
    val mask = analysis.subjectMask
    val n = min(pixels.size, mask.size)
    for (i in 0 until n) {
      if (!mask[i]) continue
      val px = pixels[i]
      val a = (px ushr 24) and 0xFF
      if (a < ALPHA_CUTOFF) continue
      ColorMath.argbToOklabInto(px, labBuf, 0)
      val oL = (labBuf[0] + shiftL).coerceIn(0.06f, 0.96f)
      val oA = labBuf[1] * scaleA
      val oB = labBuf[2] * scaleB
      pixels[i] = ColorMath.oklabToArgb(oL, oA, oB, a)
    }

    val postAdjL = abs(nextLab[0] - ColorMath.argbToOklab(info.adjacentColor)[0])
    val postPlateL = if (!transparentBackground) {
      abs(nextLab[0] - ColorMath.argbToOklab(info.plateColor)[0])
    } else 1f

    return info.copy(
      deltaLAdjacent = max(info.deltaLAdjacent, postAdjL),
      deltaEAdjacent = ColorMath.ciede2000Argb(adjustedRef, info.adjacentColor).toFloat(),
      deltaLPlate = max(info.deltaLPlate, postPlateL),
      deltaEPlate = if (!transparentBackground) ColorMath.ciede2000Argb(adjustedRef, info.plateColor).toFloat() else 100f,
      adjusted = true,
      adjustedSubjectColor = adjustedRef,
    )
  }

  /**
   * WCAG 2.1 relative-luminance contrast ratio (1.0 to 21.0).
   */
  fun wcagContrastRatio(c1: Int, c2: Int): Float {
    val l1 = ColorMath.relativeLuminance(c1)
    val l2 = ColorMath.relativeLuminance(c2)
    val hi = max(l1, l2)
    val lo = min(l1, l2)
    return (hi + 0.05f) / (lo + 0.05f)
  }
}
