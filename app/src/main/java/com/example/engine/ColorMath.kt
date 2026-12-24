package com.example.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Color conversions and perceptual distance helpers backed by precomputed LUTs
 * so inner pixel loops avoid repeated pow() calls and heap allocations.
 */
object ColorMath {
  private const val LIN_LUT_SIZE = 4096
  private val srgbToLinearLut = FloatArray(256) { i ->
    val c = i / 255f
    if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
  }

  private val linearToSrgbLut = IntArray(LIN_LUT_SIZE) { i ->
    val l = i / (LIN_LUT_SIZE - 1f)
    val s = if (l <= 0.0031308f) l * 12.92f else 1.055f * l.pow(1f / 2.4f) - 0.055f
    (s * 255f).roundToInt().coerceIn(0, 255)
  }

  // Reusable scratch buffer for non-hot single-color calls only.
  fun srgbChannelToLinear(channel: Int): Float = srgbToLinearLut[channel and 0xFF]

  fun linearChannelToSrgb(linear: Float): Int {
    val clamped = if (linear <= 0f) 0f else if (linear >= 1f) 1f else linear
    val idx = (clamped * (LIN_LUT_SIZE - 1)).toInt()
    return linearToSrgbLut[idx]
  }

  fun argb(a: Int, r: Int, g: Int, b: Int): Int =
    ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

  fun alpha(c: Int): Int = (c ushr 24) and 0xFF
  fun red(c: Int): Int = (c ushr 16) and 0xFF
  fun green(c: Int): Int = (c ushr 8) and 0xFF
  fun blue(c: Int): Int = c and 0xFF

  fun relativeLuminance(argb: Int): Float {
    val r = srgbToLinearLut[(argb ushr 16) and 0xFF]
    val g = srgbToLinearLut[(argb ushr 8) and 0xFF]
    val b = srgbToLinearLut[argb and 0xFF]
    return 0.2126f * r + 0.7152f * g + 0.0722f * b
  }

  /**
   * Converts packed ARGB into OKLab (L in [0..1], a/b roughly [-0.4..0.4]),
   * writing directly into caller-owned arrays at [offset] to avoid allocations.
   */
  fun argbToOklabInto(argb: Int, out: FloatArray, offset: Int = 0) {
    val r = srgbToLinearLut[(argb ushr 16) and 0xFF]
    val g = srgbToLinearLut[(argb ushr 8) and 0xFF]
    val b = srgbToLinearLut[argb and 0xFF]
    linearRgbToOklabInto(r, g, b, out, offset)
  }

  fun linearRgbToOklabInto(r: Float, g: Float, b: Float, out: FloatArray, offset: Int = 0) {
    val l = 0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b
    val m = 0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b
    val s = 0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b

    val l_ = cbrt(l)
    val m_ = cbrt(m)
    val s_ = cbrt(s)

    out[offset] = 0.2104542553f * l_ + 0.7936177850f * m_ - 0.0040720468f * s_
    out[offset + 1] = 1.9779984951f * l_ - 2.4285922050f * m_ + 0.4505937099f * s_
    out[offset + 2] = 0.0259040371f * l_ + 0.7827717662f * m_ - 0.8086757660f * s_
  }

  fun oklabToArgb(L: Float, a: Float, b: Float, alpha: Int = 255): Int {
    val l_ = L + 0.3963377774f * a + 0.2158037573f * b
    val m_ = L - 0.1055613458f * a - 0.0638541728f * b
    val s_ = L - 0.0894841775f * a - 1.2914855480f * b

    val l = l_ * l_ * l_
    val m = m_ * m_ * m_
    val s = s_ * s_ * s_

    val rLin = +4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s
    val gLin = -1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s
    val bLin = -0.0041960863f * l - 0.7034186147f * m + 1.7076147010f * s

    return argb(
      alpha,
      linearChannelToSrgb(rLin),
      linearChannelToSrgb(gLin),
      linearChannelToSrgb(bLin),
    )
  }

  fun oklabToOklchInto(L: Float, a: Float, b: Float, out: FloatArray, offset: Int = 0) {
    val c = sqrt(a * a + b * b)
    var h = (atan2(b.toDouble(), a.toDouble()) * 180.0 / PI).toFloat()
    if (h < 0f) h += 360f
    out[offset] = L
    out[offset + 1] = c
    out[offset + 2] = h
  }

  fun oklchToArgb(L: Float, C: Float, hDeg: Float, alpha: Int = 255): Int {
    val rad = hDeg * (PI / 180.0)
    val a = (C * cos(rad)).toFloat()
    val b = (C * sin(rad)).toFloat()
    return oklabToArgb(L, a, b, alpha)
  }

  fun argbToOklab(argb: Int): FloatArray {
    val lab = FloatArray(3)
    argbToOklabInto(argb, lab, 0)
    return lab
  }

  fun argbToOklch(argb: Int): FloatArray {
    val lab = FloatArray(3)
    argbToOklabInto(argb, lab, 0)
    val lch = FloatArray(3)
    oklabToOklchInto(lab[0], lab[1], lab[2], lch, 0)
    return lch
  }

  /**
   * Converts packed ARGB to CIE Lab (D65) for CIEDE2000 palette merging.
   */
  fun argbToCieLabInto(argb: Int, out: FloatArray, offset: Int = 0) {
    val r = srgbToLinearLut[(argb ushr 16) and 0xFF]
    val g = srgbToLinearLut[(argb ushr 8) and 0xFF]
    val b = srgbToLinearLut[argb and 0xFF]

    val x = (0.4124564f * r + 0.3575761f * g + 0.1804375f * b) / 0.95047f
    val y = (0.2126729f * r + 0.7151522f * g + 0.0721750f * b)
    val z = (0.0193339f * r + 0.1191920f * g + 0.9503041f * b) / 1.08883f

    val fx = labF(x)
    val fy = labF(y)
    val fz = labF(z)

    out[offset] = 116f * fy - 16f
    out[offset + 1] = 500f * (fx - fy)
    out[offset + 2] = 200f * (fy - fz)
  }

  private fun labF(t: Float): Float =
    if (t > 0.008856f) cbrt(t) else (7.787f * t) + (16f / 116f)

  /**
   * Full CIEDE2000 perceptual color difference (kL = kC = kH = 1).
   */
  fun ciede2000(
    L1: Double,
    a1: Double,
    b1: Double,
    L2: Double,
    a2: Double,
    b2: Double,
  ): Double {
    val c1 = sqrt(a1 * a1 + b1 * b1)
    val c2 = sqrt(a2 * a2 + b2 * b2)
    val cBar = 0.5 * (c1 + c2)
    val cBar7 = cBar * cBar * cBar * cBar * cBar * cBar * cBar
    val g = 0.5 * (1.0 - sqrt(cBar7 / (cBar7 + 6103515625.0))) // 25^7

    val a1p = (1.0 + g) * a1
    val a2p = (1.0 + g) * a2
    val c1p = sqrt(a1p * a1p + b1 * b1)
    val c2p = sqrt(a2p * a2p + b2 * b2)

    val h1p = hueAngleDeg(b1, a1p)
    val h2p = hueAngleDeg(b2, a2p)

    val dLp = L2 - L1
    val dCp = c2p - c1p
    val dhp = when {
      c1p * c2p == 0.0 -> 0.0
      abs(h2p - h1p) <= 180.0 -> h2p - h1p
      h2p - h1p > 180.0 -> h2p - h1p - 360.0
      else -> h2p - h1p + 360.0
    }
    val dHp = 2.0 * sqrt(c1p * c2p) * sin(Math.toRadians(dhp * 0.5))

    val lBarP = 0.5 * (L1 + L2)
    val cBarP = 0.5 * (c1p + c2p)
    val hBarP = when {
      c1p * c2p == 0.0 -> h1p + h2p
      abs(h1p - h2p) <= 180.0 -> 0.5 * (h1p + h2p)
      h1p + h2p < 360.0 -> 0.5 * (h1p + h2p + 360.0)
      else -> 0.5 * (h1p + h2p - 360.0)
    }

    val t = 1.0 -
      0.17 * cos(Math.toRadians(hBarP - 30.0)) +
      0.24 * cos(Math.toRadians(2.0 * hBarP)) +
      0.32 * cos(Math.toRadians(3.0 * hBarP + 6.0)) -
      0.20 * cos(Math.toRadians(4.0 * hBarP - 63.0))

    val dTheta = 30.0 * exp(-((hBarP - 275.0) / 25.0).pow(2.0))
    val cBarP7 = cBarP * cBarP * cBarP * cBarP * cBarP * cBarP * cBarP
    val rc = 2.0 * sqrt(cBarP7 / (cBarP7 + 6103515625.0))
    val lm50Sq = (lBarP - 50.0) * (lBarP - 50.0)
    val sl = 1.0 + (0.015 * lm50Sq) / sqrt(20.0 + lm50Sq)
    val sc = 1.0 + 0.045 * cBarP
    val sh = 1.0 + 0.015 * cBarP * t
    val rt = -sin(Math.toRadians(2.0 * dTheta)) * rc

    val lTerm = dLp / sl
    val cTerm = dCp / sc
    val hTerm = dHp / sh
    return sqrt(lTerm * lTerm + cTerm * cTerm + hTerm * hTerm + rt * cTerm * hTerm)
  }

  fun ciede2000Argb(c1: Int, c2: Int): Double {
    val lab1 = FloatArray(3)
    val lab2 = FloatArray(3)
    argbToCieLabInto(c1, lab1, 0)
    argbToCieLabInto(c2, lab2, 0)
    return ciede2000(
      lab1[0].toDouble(), lab1[1].toDouble(), lab1[2].toDouble(),
      lab2[0].toDouble(), lab2[1].toDouble(), lab2[2].toDouble(),
    )
  }

  private fun hueAngleDeg(y: Double, x: Double): Double {
    if (x == 0.0 && y == 0.0) return 0.0
    val deg = Math.toDegrees(atan2(y, x))
    return if (deg < 0.0) deg + 360.0 else deg
  }

  fun mixArgb(c1: Int, c2: Int, t: Float): Int {
    val f = t.coerceIn(0f, 1f)
    val inv = 1f - f
    val a = (alpha(c1) * inv + alpha(c2) * f).roundToInt().coerceIn(0, 255)
    val r = (red(c1) * inv + red(c2) * f).roundToInt().coerceIn(0, 255)
    val g = (green(c1) * inv + green(c2) * f).roundToInt().coerceIn(0, 255)
    val b = (blue(c1) * inv + blue(c2) * f).roundToInt().coerceIn(0, 255)
    return argb(a, r, g, b)
  }

  fun mixOklab(c1: Int, c2: Int, t: Float, outAlpha: Int = alpha(c1)): Int {
    val f = t.coerceIn(0f, 1f)
    val inv = 1f - f
    val l1 = FloatArray(3)
    val l2 = FloatArray(3)
    argbToOklabInto(c1, l1, 0)
    argbToOklabInto(c2, l2, 0)
    return oklabToArgb(
      l1[0] * inv + l2[0] * f,
      l1[1] * inv + l2[1] * f,
      l1[2] * inv + l2[2] * f,
      outAlpha,
    )
  }

  fun toHexRgb(argb: Int): String = String.format("#%06X", argb and 0xFFFFFF)

  fun parseHexRgb(raw: String): Int? {
    val cleaned = raw.trim().removePrefix("#").uppercase()
    if (cleaned.length != 6 && cleaned.length != 3) return null
    val full = if (cleaned.length == 3) {
      "${cleaned[0]}${cleaned[0]}${cleaned[1]}${cleaned[1]}${cleaned[2]}${cleaned[2]}"
    } else {
      cleaned
    }
    return try {
      (0xFF000000.toInt()) or full.toInt(16)
    } catch (_: NumberFormatException) {
      null
    }
  }

  fun contrastTextColor(bgArgb: Int): Int {
    val lum = relativeLuminance(bgArgb)
    return if (lum > 0.36f) 0xFF16161A.toInt() else 0xFFF4F4F6.toInt()
  }

  fun clamp01(v: Float): Float = min(1f, max(0f, v))
}
