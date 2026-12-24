package com.example.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.example.model.SampleIconKey
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Generates crisp built-in 512x512 ARGB sample icons with transparent backgrounds
 * so color detection, palette snapping, SDF borders, and Code Mode rules can be
 * tested locally without bundled large raster downloads.
 */
object SampleIconGenerator {
  private val cache = HashMap<String, Bitmap>()

  fun getSample(key: SampleIconKey, size: Int = 256): Bitmap {
    val cacheKey = "${key.key}_$size"
    val base = synchronized(cache) {
      val existing = cache[cacheKey]
      if (existing != null && !existing.isRecycled) {
        existing
      } else {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val s = size / 512f
        canvas.save()
        canvas.scale(s, s)
        when (key) {
          SampleIconKey.DragonFlag -> drawDragonFlag(canvas)
          SampleIconKey.HeraldicCrest -> drawHeraldicCrest(canvas)
          SampleIconKey.SunsetCamera -> drawSunsetCamera(canvas)
          SampleIconKey.RetroFloppy -> drawRetroFloppy(canvas)
          SampleIconKey.StormCloud -> drawStormCloud(canvas)
          SampleIconKey.CompassStar -> drawCompassStar(canvas)
        }
        canvas.restore()
        cache[cacheKey] = bmp
        bmp
      }
    }
    return base.copy(Bitmap.Config.ARGB_8888, false)
  }

  fun getSampleByKey(key: String, size: Int = 256): Bitmap {
    val match = SampleIconKey.entries.firstOrNull { it.key == key } ?: SampleIconKey.DragonFlag
    return getSample(match, size)
  }

  private fun paint(color: Int, style: Paint.Style = Paint.Style.FILL, stroke: Float = 0f): Paint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      this.color = color
      this.style = style
      strokeWidth = stroke
      strokeJoin = Paint.Join.ROUND
      strokeCap = Paint.Cap.ROUND
    }

  /**
   * Intricate multi-color Dragon Flag (crimson dragon with gold crest, horn,
   * claw highlights, and dark ink outline over a split ivory/emerald banner).
   */
  private fun drawDragonFlag(c: Canvas) {
    val flagRect = RectF(46f, 96f, 466f, 416f)
    val clip = Path().apply {
      moveTo(flagRect.left, flagRect.top + 18f)
      cubicTo(170f, 80f, 340f, 118f, flagRect.right, flagRect.top + 12f)
      lineTo(flagRect.right, flagRect.bottom - 18f)
      cubicTo(340f, 434f, 170f, 396f, flagRect.left, flagRect.bottom - 12f)
      close()
    }

    c.save()
    c.clipPath(clip)

    // Top ivory field with soft warm shading
    val topGrad = LinearGradient(
      0f, 90f, 0f, 260f,
      Color.rgb(248, 244, 232), Color.rgb(225, 222, 206),
      Shader.TileMode.CLAMP,
    )
    c.drawRect(40f, 70f, 476f, 256f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = topGrad })

    // Bottom emerald field with subtle weave gradient
    val botGrad = LinearGradient(
      0f, 256f, 460f, 440f,
      Color.rgb(24, 138, 76), Color.rgb(16, 98, 56),
      Shader.TileMode.CLAMP,
    )
    c.drawRect(40f, 256f, 476f, 442f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = botGrad })

    // Diagonal decorative cloth sheen stripes
    val stripe = paint(Color.argb(26, 255, 255, 255))
    for (x in -100..520 step 52) {
      val sp = Path().apply {
        moveTo(x.toFloat(), 60f)
        lineTo(x + 22f, 60f)
        lineTo(x - 68f, 450f)
        lineTo(x - 90f, 450f)
        close()
      }
      c.drawPath(sp, stripe)
    }

    // Gold embroidered inner trim stripe along center seam
    c.drawRect(40f, 252f, 476f, 260f, paint(Color.rgb(226, 181, 66)))

    // Stylized Welsh-inspired crimson dragon silhouette + layered wing + spines
    val dragonBody = Path().apply {
      moveTo(116f, 236f)
      cubicTo(132f, 206f, 162f, 198f, 186f, 212f)
      cubicTo(208f, 166f, 250f, 130f, 308f, 126f)
      lineTo(294f, 152f)
      lineTo(334f, 146f)
      lineTo(312f, 174f)
      lineTo(356f, 184f)
      cubicTo(312f, 200f, 286f, 218f, 288f, 240f)
      cubicTo(328f, 232f, 368f, 208f, 402f, 176f)
      cubicTo(418f, 204f, 398f, 248f, 360f, 266f)
      cubicTo(394f, 284f, 412f, 318f, 386f, 344f)
      cubicTo(356f, 344f, 336f, 316f, 334f, 290f)
      cubicTo(306f, 312f, 284f, 340f, 292f, 376f)
      lineTo(260f, 372f)
      cubicTo(256f, 334f, 248f, 308f, 224f, 306f)
      cubicTo(202f, 318f, 198f, 354f, 178f, 376f)
      lineTo(148f, 364f)
      cubicTo(164f, 332f, 164f, 298f, 146f, 288f)
      lineTo(106f, 296f)
      cubicTo(104f, 272f, 122f, 258f, 140f, 252f)
      lineTo(102f, 246f)
      close()
    }
    val dragonGrad = LinearGradient(
      110f, 130f, 400f, 370f,
      Color.rgb(214, 38, 52), Color.rgb(154, 18, 36),
      Shader.TileMode.CLAMP,
    )
    c.drawPath(dragonBody, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = dragonGrad })

    // Inner gold wing ribs & crest spikes for strong multi-hue detail
    val gold = paint(Color.rgb(245, 196, 68))
    val wingInner = Path().apply {
      moveTo(222f, 214f)
      cubicTo(240f, 184f, 268f, 160f, 298f, 154f)
      lineTo(278f, 178f)
      lineTo(312f, 178f)
      lineTo(286f, 198f)
      lineTo(320f, 200f)
      cubicTo(282f, 212f, 252f, 224f, 222f, 214f)
      close()
    }
    c.drawPath(wingInner, gold)

    // Tongue flame accent
    val tongue = Path().apply {
      moveTo(106f, 244f)
      lineTo(74f, 232f)
      lineTo(86f, 248f)
      lineTo(72f, 264f)
      lineTo(106f, 252f)
      close()
    }
    c.drawPath(tongue, paint(Color.rgb(248, 122, 34)))

    // Dragon eye and dark ink contour
    c.drawCircle(148f, 226f, 6.5f, paint(Color.rgb(255, 226, 112)))
    c.drawCircle(147f, 226f, 3f, paint(Color.rgb(34, 16, 20)))
    c.drawPath(dragonBody, paint(Color.rgb(58, 14, 24), Paint.Style.STROKE, 6f))

    // Four gold corner medallions
    val corner = paint(Color.rgb(226, 181, 66))
    c.drawCircle(76f, 128f, 10f, corner)
    c.drawCircle(436f, 126f, 10f, corner)
    c.drawCircle(76f, 384f, 10f, corner)
    c.drawCircle(436f, 382f, 10f, corner)

    c.restore()

    // Woven border around flag perimeter
    c.drawPath(clip, paint(Color.rgb(38, 32, 36), Paint.Style.STROKE, 10f))
    c.drawPath(clip, paint(Color.rgb(226, 181, 66), Paint.Style.STROKE, 3.5f))
  }

  private fun drawHeraldicCrest(c: Canvas) {
    val shield = Path().apply {
      moveTo(100f, 88f)
      lineTo(412f, 88f)
      lineTo(412f, 254f)
      cubicTo(412f, 356f, 324f, 418f, 256f, 446f)
      cubicTo(188f, 418f, 100f, 356f, 100f, 254f)
      close()
    }
    c.save()
    c.clipPath(shield)

    c.drawRect(88f, 76f, 424f, 456f, paint(Color.rgb(24, 48, 92)))
    // Right ivory quarter
    c.drawRect(256f, 76f, 424f, 258f, paint(Color.rgb(242, 235, 220)))
    // Bottom crimson quarter
    c.drawRect(88f, 258f, 256f, 456f, paint(Color.rgb(168, 36, 52)))

    // Gold chevron
    val chevron = Path().apply {
      moveTo(76f, 316f)
      lineTo(256f, 198f)
      lineTo(436f, 316f)
      lineTo(436f, 366f)
      lineTo(256f, 248f)
      lineTo(76f, 366f)
      close()
    }
    c.drawPath(chevron, paint(Color.rgb(232, 184, 58)))

    // Top-left gold star
    drawStar(c, 178f, 170f, 38f, 16f, 5, Color.rgb(244, 200, 74))
    // Top-right navy fleur diamond
    val diamond = Path().apply {
      moveTo(334f, 128f)
      lineTo(366f, 170f)
      lineTo(334f, 212f)
      lineTo(302f, 170f)
      close()
    }
    c.drawPath(diamond, paint(Color.rgb(28, 60, 114)))
    // Bottom-right teal disc
    c.drawCircle(332f, 342f, 24f, paint(Color.rgb(72, 164, 186)))
    c.restore()

    c.drawPath(shield, paint(Color.rgb(232, 184, 58), Paint.Style.STROKE, 14f))
    c.drawPath(shield, paint(Color.rgb(20, 26, 40), Paint.Style.STROKE, 4f))

    // Banner ribbon across base
    val ribbon = Path().apply {
      moveTo(74f, 392f)
      cubicTo(190f, 438f, 322f, 438f, 438f, 392f)
      lineTo(422f, 442f)
      cubicTo(316f, 480f, 196f, 480f, 90f, 442f)
      close()
    }
    c.drawPath(ribbon, paint(Color.rgb(242, 235, 220)))
    c.drawPath(ribbon, paint(Color.rgb(28, 34, 48), Paint.Style.STROKE, 5f))
  }

  private fun drawSunsetCamera(c: Canvas) {
    val body = RectF(64f, 134f, 448f, 398f)
    val bodyGrad = LinearGradient(
      64f, 134f, 448f, 398f,
      Color.rgb(248, 132, 86), Color.rgb(176, 56, 126),
      Shader.TileMode.CLAMP,
    )
    // Top prism bump
    val bump = Path().apply {
      moveTo(164f, 142f)
      lineTo(194f, 98f)
      lineTo(318f, 98f)
      lineTo(348f, 142f)
      close()
    }
    c.drawPath(bump, paint(Color.rgb(228, 92, 102)))
    c.drawRoundRect(body, 56f, 56f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = bodyGrad })

    // Flash dot
    c.drawCircle(384f, 192f, 18f, paint(Color.rgb(255, 238, 178)))
    // Shutter bar
    c.drawRoundRect(RectF(108f, 114f, 152f, 138f), 8f, 8f, paint(Color.rgb(244, 240, 248)))

    // Outer metallic lens ring
    c.drawCircle(256f, 268f, 96f, paint(Color.rgb(238, 238, 246)))
    c.drawCircle(256f, 268f, 80f, paint(Color.rgb(34, 30, 48)))

    val lensGrad = RadialGradient(
      238f, 248f, 76f,
      intArrayOf(Color.rgb(122, 214, 248), Color.rgb(54, 114, 212), Color.rgb(22, 26, 58)),
      floatArrayOf(0f, 0.55f, 1f),
      Shader.TileMode.CLAMP,
    )
    c.drawCircle(256f, 268f, 64f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = lensGrad })
    c.drawCircle(232f, 244f, 18f, paint(Color.argb(180, 255, 255, 255)))
    c.drawCircle(278f, 294f, 9f, paint(Color.argb(120, 255, 210, 240)))
  }

  private fun drawRetroFloppy(c: Canvas) {
    val body = Path().apply {
      moveTo(92f, 86f)
      lineTo(380f, 86f)
      lineTo(426f, 132f)
      lineTo(426f, 426f)
      lineTo(92f, 426f)
      close()
    }
    c.drawPath(body, paint(Color.rgb(86, 118, 188)))
    c.drawPath(body, paint(Color.rgb(42, 54, 92), Paint.Style.STROKE, 10f))

    // Top shutter area
    c.drawRoundRect(RectF(146f, 86f, 344f, 218f), 14f, 14f, paint(Color.rgb(222, 228, 236)))
    c.drawRect(272f, 104f, 318f, 196f, paint(Color.rgb(42, 54, 92)))

    // Write-protect corner notch
    c.drawRect(114f, 384f, 138f, 408f, paint(Color.rgb(42, 54, 92)))

    // Bottom cream paper label with pastel accent bars
    val label = RectF(132f, 258f, 384f, 412f)
    c.drawRoundRect(label, 12f, 12f, paint(Color.rgb(252, 246, 238)))
    c.drawRect(132f, 258f, 384f, 294f, paint(Color.rgb(236, 132, 168)))
    c.drawRect(156f, 326f, 360f, 338f, paint(Color.rgb(122, 192, 224)))
    c.drawRect(156f, 358f, 320f, 370f, paint(Color.rgb(122, 192, 224)))
  }

  private fun drawStormCloud(c: Canvas) {
    // Lightning bolt behind cloud edge
    val bolt = Path().apply {
      moveTo(276f, 260f)
      lineTo(222f, 350f)
      lineTo(272f, 350f)
      lineTo(240f, 442f)
      lineTo(324f, 328f)
      lineTo(276f, 328f)
      close()
    }
    c.drawPath(bolt, paint(Color.rgb(248, 198, 62)))
    c.drawPath(bolt, paint(Color.rgb(138, 92, 14), Paint.Style.STROKE, 6f))

    // Cloud body
    val cloud = Path().apply {
      addCircle(176f, 242f, 76f, Path.Direction.CW)
      addCircle(262f, 196f, 94f, Path.Direction.CW)
      addCircle(350f, 248f, 68f, Path.Direction.CW)
      addRoundRect(RectF(126f, 224f, 396f, 314f), 44f, 44f, Path.Direction.CW)
    }
    val cloudGrad = LinearGradient(
      140f, 120f, 380f, 320f,
      Color.rgb(218, 228, 244), Color.rgb(104, 124, 158),
      Shader.TileMode.CLAMP,
    )
    c.drawPath(cloud, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = cloudGrad })

    // Rain drops
    val drop = paint(Color.rgb(86, 178, 238), Paint.Style.STROKE, 18f)
    c.drawLine(176f, 344f, 154f, 398f, drop)
    c.drawLine(344f, 348f, 322f, 404f, drop)
  }

  private fun drawCompassStar(c: Canvas) {
    c.drawCircle(256f, 256f, 174f, paint(Color.rgb(34, 52, 74)))
    c.drawCircle(256f, 256f, 160f, paint(Color.rgb(236, 232, 220)))
    c.drawCircle(256f, 256f, 146f, paint(Color.rgb(38, 66, 98), Paint.Style.STROKE, 6f))

    // Tick marks
    val tick = paint(Color.rgb(38, 66, 98), Paint.Style.STROKE, 6f)
    for (i in 0 until 16) {
      val ang = i * (PI / 8.0)
      val inner = if (i % 4 == 0) 118f else 132f
      c.drawLine(
        256f + (cos(ang) * inner).toFloat(),
        256f + (sin(ang) * inner).toFloat(),
        256f + (cos(ang) * 144f).toFloat(),
        256f + (sin(ang) * 144f).toFloat(),
        tick,
      )
    }

    // Secondary diagonal points
    drawStar(c, 256f, 256f, 108f, 34f, 4, Color.rgb(186, 152, 82), rotDeg = 45f)

    // Primary split cardinal needle
    val north = Path().apply {
      moveTo(256f, 88f)
      lineTo(294f, 256f)
      lineTo(256f, 236f)
      close()
    }
    val northShadow = Path().apply {
      moveTo(256f, 88f)
      lineTo(218f, 256f)
      lineTo(256f, 236f)
      close()
    }
    val south = Path().apply {
      moveTo(256f, 424f)
      lineTo(294f, 256f)
      lineTo(256f, 276f)
      close()
    }
    val southShadow = Path().apply {
      moveTo(256f, 424f)
      lineTo(218f, 256f)
      lineTo(256f, 276f)
      close()
    }
    c.drawPath(north, paint(Color.rgb(212, 62, 68)))
    c.drawPath(northShadow, paint(Color.rgb(148, 32, 42)))
    c.drawPath(south, paint(Color.rgb(92, 168, 212)))
    c.drawPath(southShadow, paint(Color.rgb(42, 92, 136)))
    c.drawCircle(256f, 256f, 22f, paint(Color.rgb(242, 206, 98)))
    c.drawCircle(256f, 256f, 10f, paint(Color.rgb(34, 52, 74)))
  }

  private fun drawStar(
    c: Canvas,
    cx: Float,
    cy: Float,
    outerR: Float,
    innerR: Float,
    points: Int,
    color: Int,
    rotDeg: Float = -90f,
  ) {
    val path = Path()
    val step = PI / points
    val base = Math.toRadians(rotDeg.toDouble())
    for (i in 0 until points * 2) {
      val r = if (i % 2 == 0) outerR else innerR
      val ang = base + i * step
      val x = cx + (cos(ang) * r).toFloat()
      val y = cy + (sin(ang) * r).toFloat()
      if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    c.drawPath(path, paint(color))
  }
}
