package com.example.engine

import com.example.model.IconShape
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 1+JFA (Jump Flooding Algorithm) Signed Distance Field builder and anti-aliased
 * geometric icon shape evaluators over primitive arrays.
 */
object SdfAndShapes {
  private const val NO_SEED = -1

  /**
   * Evaluates signed distance in normalized icon coordinates [-1..1] for [shape].
   * Negative values are inside the shape, positive values are outside.
   */
  fun shapeSignedDistance(nx: Float, ny: Float, shape: IconShape, cornerRadius: Float): Float {
    return when (shape) {
      IconShape.Circle -> sqrt(nx * nx + ny * ny) - 0.92f

      IconShape.Square -> {
        val dx = abs(nx) - 0.90f
        val dy = abs(ny) - 0.90f
        val outside = sqrt(max(dx, 0f) * max(dx, 0f) + max(dy, 0f) * max(dy, 0f))
        val inside = min(max(dx, dy), 0f)
        outside + inside
      }

      IconShape.RoundedSquare -> {
        val r = cornerRadius.coerceIn(0.05f, 0.85f) * 0.92f
        val qx = abs(nx) - (0.92f - r)
        val qy = abs(ny) - (0.92f - r)
        val outside = sqrt(max(qx, 0f) * max(qx, 0f) + max(qy, 0f) * max(qy, 0f))
        val inside = min(max(qx, qy), 0f)
        outside + inside - r
      }

      IconShape.Teardrop -> {
        // Three rounded corners and a sharper bottom-right tip.
        val isTip = nx > 0f && ny > 0f
        val r = if (isTip) 0.14f else 0.86f
        val qx = abs(nx) - (0.90f - r)
        val qy = abs(ny) - (0.90f - r)
        val outside = sqrt(max(qx, 0f) * max(qx, 0f) + max(qy, 0f) * max(qy, 0f))
        val inside = min(max(qx, qy), 0f)
        outside + inside - r
      }

      IconShape.Shield -> {
        val x = abs(nx)
        val top = -0.88f - ny
        if (ny < 0.05f) {
          val side = x - 0.84f
          max(top, side)
        } else {
          // Taper gracefully toward bottom point (0, 0.94).
          val t = ((ny - 0.05f) / 0.89f).coerceIn(0f, 1.3f)
          val halfW = 0.84f * (1f - t * t * 0.96f)
          val bottom = ny - 0.94f
          max(x - halfW, bottom)
        }
      }

      IconShape.Hexagon -> {
        val px = abs(nx)
        val py = abs(ny)
        val k = 0.8660254f // sqrt(3)/2
        val dot = 0.5f * px + k * py
        max(px, dot) - 0.84f
      }
    }
  }

  /**
   * Computes a signed distance field in pixels using the 1+JFA Jump Flooding
   * Algorithm (initial step=1 pass followed by halving power-of-two jumps).
   * Positive values are outside opaque pixels, negative values are inside.
   */
  fun computeSignedDistanceField(
    alphaMask: ByteArray,
    width: Int,
    height: Int,
  ): FloatArray {
    val n = width * height
    val seedInsideX = IntArray(n) { NO_SEED }
    val seedInsideY = IntArray(n)
    val seedOutsideX = IntArray(n) { NO_SEED }
    val seedOutsideY = IntArray(n)

    for (y in 0 until height) {
      val row = y * width
      for (x in 0 until width) {
        val p = row + x
        val inside = (alphaMask[p].toInt() and 0xFF) >= 128
        if (inside) {
          seedInsideX[p] = x
          seedInsideY[p] = y
        } else {
          seedOutsideX[p] = x
          seedOutsideY[p] = y
        }
      }
    }

    runJumpFlood1Plus(seedInsideX, seedInsideY, width, height)
    runJumpFlood1Plus(seedOutsideX, seedOutsideY, width, height)

    val out = FloatArray(n)
    for (y in 0 until height) {
      val row = y * width
      for (x in 0 until width) {
        val p = row + x
        val inside = (alphaMask[p].toInt() and 0xFF) >= 128
        if (inside) {
          val ox = seedOutsideX[p]
          val oy = seedOutsideY[p]
          if (ox == NO_SEED) {
            out[p] = -max(width, height).toFloat()
          } else {
            val dx = (x - ox).toFloat()
            val dy = (y - oy).toFloat()
            out[p] = -sqrt(dx * dx + dy * dy)
          }
        } else {
          val ix = seedInsideX[p]
          val iy = seedInsideY[p]
          if (ix == NO_SEED) {
            out[p] = max(width, height).toFloat()
          } else {
            val dx = (x - ix).toFloat()
            val dy = (y - iy).toFloat()
            out[p] = sqrt(dx * dx + dy * dy)
          }
        }
      }
    }
    return out
  }

  private fun runJumpFlood1Plus(
    seedX: IntArray,
    seedY: IntArray,
    width: Int,
    height: Int,
  ) {
    val n = width * height
    val tmpX = IntArray(n)
    val tmpY = IntArray(n)
    var curX = seedX
    var curY = seedY
    var nextX = tmpX
    var nextY = tmpY

    val maxDim = max(width, height)
    var startStep = 1
    while (startStep < maxDim / 2) startStep = startStep shl 1

    // 1+JFA starts with step 1 to fix narrow-corner aliasing, then floods downward.
    val steps = ArrayList<Int>(12)
    steps.add(1)
    var s = startStep
    while (s >= 1) {
      steps.add(s)
      s = s ushr 1
    }

    for (step in steps) {
      for (y in 0 until height) {
        val row = y * width
        for (x in 0 until width) {
          val p = row + x
          var bestX = curX[p]
          var bestY = curY[p]
          var bestDist = if (bestX == NO_SEED) {
            Int.MAX_VALUE
          } else {
            val dx = x - bestX
            val dy = y - bestY
            dx * dx + dy * dy
          }

          for (oy in -1..1) {
            val ny = y + oy * step
            if (ny < 0 || ny >= height) continue
            val nRow = ny * width
            for (ox in -1..1) {
              if (ox == 0 && oy == 0) continue
              val nx = x + ox * step
              if (nx < 0 || nx >= width) continue
              val np = nRow + nx
              val sx = curX[np]
              if (sx == NO_SEED) continue
              val sy = curY[np]
              val dx = x - sx
              val dy = y - sy
              val d2 = dx * dx + dy * dy
              if (d2 < bestDist) {
                bestDist = d2
                bestX = sx
                bestY = sy
              }
            }
          }
          nextX[p] = bestX
          nextY[p] = bestY
        }
      }
      val swapX = curX
      val swapY = curY
      curX = nextX
      curY = nextY
      nextX = swapX
      nextY = swapY
    }

    if (curX !== seedX) {
      System.arraycopy(curX, 0, seedX, 0, n)
      System.arraycopy(curY, 0, seedY, 0, n)
    }
  }
}
