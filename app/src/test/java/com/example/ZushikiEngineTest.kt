package com.example

import android.graphics.Bitmap
import com.example.engine.ColorMath
import com.example.engine.ColorQuantizer
import com.example.engine.IconPipelineEngine
import com.example.engine.ImageFilters
import com.example.engine.JavaScriptSandbox
import com.example.engine.JsCodeCatalog
import com.example.engine.PixelDetector
import com.example.engine.RuleScriptSandbox
import com.example.engine.SampleIconGenerator
import com.example.engine.SdfAndShapes
import com.example.engine.SubjectAnalyzer
import com.example.io.PackIo
import com.example.io.SvgTracer
import com.example.model.BuiltInPalettes
import com.example.model.CodeConfig
import com.example.model.CodeModeType
import com.example.model.IconPackUi
import com.example.model.PackIconUi
import com.example.model.PixelGridInfo
import com.example.model.QuantizeMode
import com.example.model.SampleIconKey
import com.example.model.StyleConfig
import com.example.model.SubjectContrastInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ZushikiEngineTest {
  @Test
  fun oklchRoundTripPreservesStarterPalette() {
    for (color in BuiltInPalettes.PastelRetroOs.colors) {
      val lch = ColorMath.argbToOklch(color)
      val rebuilt = ColorMath.oklchToArgb(lch[0], lch[1], lch[2])
      assertTrue(abs(ColorMath.red(color) - ColorMath.red(rebuilt)) <= 3)
      assertTrue(abs(ColorMath.green(color) - ColorMath.green(rebuilt)) <= 3)
      assertTrue(abs(ColorMath.blue(color) - ColorMath.blue(rebuilt)) <= 3)
    }
  }

  @Test
  fun ciede2000OrdersIdenticalSmallerThanDistinct() {
    val pink = 0xFFF7A8C8.toInt()
    val nearPink = 0xFFF4A4C4.toInt()
    val sky = 0xFFBCE4F7.toInt()

    val same = ColorMath.ciede2000Argb(pink, pink)
    val close = ColorMath.ciede2000Argb(pink, nearPink)
    val far = ColorMath.ciede2000Argb(pink, sky)

    assertTrue(same < 0.001)
    assertTrue(close > same)
    assertTrue(far > close)
  }

  @Test
  fun wuQuantizerExtractsDistinctColors() {
    val pixels = IntArray(32 * 32) { i ->
      when {
        i < 256 -> 0xFFD62634.toInt()
        i < 512 -> 0xFF188A4C.toInt()
        i < 768 -> 0xFFF8F4E8.toInt()
        else -> 0xFFE2B542.toInt()
      }
    }
    val swatches = ColorQuantizer.detectPalette(pixels, maxColors = 6, mode = QuantizeMode.WuKMeans, mergeThresholdDe = 5f)
    assertEquals(4, swatches.size)
  }

  @Test
  fun signedDistanceFieldComputesNegativeInsideAndPositiveOutside() {
    val w = 16
    val h = 16
    val mask = ByteArray(w * h)
    for (y in 5..10) {
      for (x in 5..10) {
        mask[y * w + x] = 255.toByte()
      }
    }
    val sdf = SdfAndShapes.computeSignedDistanceField(mask, w, h)
    assertTrue("Center should be negative inside mask", sdf[7 * w + 7] < 0f)
    assertTrue("Corner should be positive outside mask", sdf[0] > 0f)
  }

  @Test
  fun ruleScriptCompilesRunsAndRejectsUnknownVar() {
    val preset = RuleScriptSandbox.Presets.first()
    val ok = RuleScriptSandbox.compile(preset.code)
    assertTrue(ok is RuleScriptSandbox.CompileResult.Ok)
    val script = (ok as RuleScriptSandbox.CompileResult.Ok).script

    val src = IntArray(16) { 0xFFD62634.toInt() }
    val edges = ImageFilters.computeSobelEdges(src, 4, 4)
    val sdf = FloatArray(16) { -2f }
    val run = RuleScriptSandbox.execute(
      script = script,
      srcPixels = src,
      width = 4,
      height = 4,
      edges = edges,
      sdf = sdf,
      palette = BuiltInPalettes.PastelRetroOs.colors.toIntArray(),
      isCancelled = { false },
    )
    assertTrue(run is RuleScriptSandbox.RunResult.Ok)
    val out = (run as RuleScriptSandbox.RunResult.Ok).pixels
    assertTrue(ColorMath.red(out[0]) > 200)

    val syntaxErr = RuleScriptSandbox.compile("outR = ;")
    assertTrue(syntaxErr is RuleScriptSandbox.CompileResult.Err)

    val badScript = RuleScriptSandbox.compile("outR = nope;")
    assertTrue(badScript is RuleScriptSandbox.CompileResult.Ok)
    val badRun = RuleScriptSandbox.execute(
      (badScript as RuleScriptSandbox.CompileResult.Ok).script,
      src, 4, 4, edges, sdf, intArrayOf(), { false },
    )
    assertTrue(badRun is RuleScriptSandbox.RunResult.Err)
  }

  @Test
  fun svgTracerProducesValidLayeredSvg() {
    val pixels = IntArray(16 * 16) { i ->
      if (i % 2 == 0) 0xFFF7A8C8.toInt() else 0xFFBCE4F7.toInt()
    }
    val svg = SvgTracer.traceToSvg(pixels, 16, 16, maxColors = 4, cellTarget = 8)
    assertTrue(svg.startsWith("<svg"))
    assertTrue(svg.contains("<path fill=\"#"))
    assertTrue(svg.trimEnd().endsWith("</svg>"))
  }

  @Test
  fun packJsonRoundTripsAndRejectsBadSchema() {
    val pack = IconPackUi(
      id = 1L,
      name = "Retro Test",
      updatedAt = 123L,
      style = StyleConfig(
        borderWidthPx = 12f,
        pixelateBlock = 2,
        adaptiveMode = false,
        adaptiveSafeZoneScale = 0.68f,
      ),
      code = CodeConfig(enabled = true, source = "outR = r;"),
    )
    val icons = listOf(
      PackIconUi(1L, 1L, "Dragon Flag", "com.example/.Flag", "sample", "sample_dragon_flag")
    )
    val json = PackIo.serializePackJson(pack, icons)
    val parsed = PackIo.parsePackJson(json)
    assertTrue(parsed.isSuccess)
    val data = parsed.getOrNull()
    assertNotNull(data)
    assertEquals("Retro Test", data!!.name)
    assertEquals(12f, data.style.borderWidthPx, 0.01f)
    assertEquals(2, data.style.pixelateBlock)
    assertEquals(false, data.style.adaptiveMode)
    assertEquals(0.68f, data.style.adaptiveSafeZoneScale, 0.001f)

    val rejected = PackIo.parsePackJson("""{"schema":"other-app","style":{}}""")
    assertTrue(rejected.isFailure)
  }

  @Test
  fun adaptiveLayersAndLauncherZipExportIncludeAllLayers() {
    val src = SampleIconGenerator.getSampleByKey("sample_crest", 64)
    val engine = IconPipelineEngine()
    val style = StyleConfig(adaptiveMode = true, adaptiveSafeZoneScale = 0.61f)
    val res = engine.render(
      sourceKey = "crest_test",
      sourceBitmap = src,
      style = style,
      code = CodeConfig(),
      lockedColors = emptyMap(),
      remappedColors = emptyMap(),
      outputSize = 64,
    )
    val layers = res.layers
    assertEquals(64, layers.foreground.width)
    assertEquals(64, layers.background.width)
    assertEquals(64, layers.monochrome.width)
    assertEquals(64, layers.composite.width)
    assertEquals("Background corner should be opaque", 0xFF, (layers.background.getPixel(0, 0) ushr 24) and 0xFF)
    assertEquals("Foreground corner should stay transparent", 0, (layers.foreground.getPixel(0, 0) ushr 24) and 0xFF)

    val xml = PackIo.buildAdaptiveIconXml("royal_crest")
    assertTrue(xml.contains("<adaptive-icon"))
    assertTrue(xml.contains("@drawable/royal_crest_bg"))
    assertTrue(xml.contains("@drawable/royal_crest_fg"))
    assertTrue(xml.contains("@drawable/royal_crest_mono"))

    val pack = IconPackUi(1L, "Adaptive Test", 1L, style, CodeConfig())
    val icons = listOf(PackIconUi(1L, 1L, "Royal Crest", "com.example.crest/.HomeActivity", "sample", "sample_crest"))
    val bos = ByteArrayOutputStream()
    PackIo.writeLauncherPackZip(pack, icons, listOf(res.bitmap), bos, listOf(layers))

    val entries = HashSet<String>()
    ZipInputStream(ByteArrayInputStream(bos.toByteArray())).use { zis ->
      while (true) {
        val entry = zis.nextEntry ?: break
        entries.add(entry.name)
      }
    }
    assertTrue(entries.contains("res/drawable-nodpi/royal_crest.png"))
    assertTrue(entries.contains("res/drawable-nodpi/royal_crest_fg.png"))
    assertTrue(entries.contains("res/drawable-nodpi/royal_crest_bg.png"))
    assertTrue(entries.contains("res/drawable-nodpi/royal_crest_mono.png"))
    assertTrue(entries.contains("res/mipmap-anydpi-v26/royal_crest.xml"))
    assertTrue(entries.contains("res/xml/appfilter.xml"))
    assertTrue(entries.contains("pack.json"))

    assertEquals(Bitmap.Config.ARGB_8888, layers.monochrome.config)
  }

  @Test
  fun defaultPastelRetroKeepsAllIconsReadable() {
    val engine = IconPipelineEngine()
    val defaultStyle = StyleConfig(
      paletteId = BuiltInPalettes.PastelRetroOs.id,
      customPalette = BuiltInPalettes.PastelRetroOs.colors,
      snapStrength = 0.86f,
      mergeThresholdDe = 7.0f,
      backgroundFill = 0xFFFFF8FA.toInt(),
      transparentBackground = false,
    )
    val plateColor = defaultStyle.backgroundFill
    val plumColor = 0xFF8C4A68.toInt()

    // Real pixel distributions matching each sample icon (plus a pure-white glyph edge case).
    val archetypes = mapOf(
      "DragonFlag" to listOf(
        0xFFF8F4E8.toInt() to 32,
        0xFF188A4C.toInt() to 32,
        0xFFD62634.toInt() to 24,
        0xFFE2B542.toInt() to 6,
        0xFF3A0E18.toInt() to 6,
      ),
      "RoyalCrest" to listOf(
        0xFF18305C.toInt() to 44,
        0xFFA82434.toInt() to 22,
        0xFFE8B83A.toInt() to 14,
        0xFFF2EBDC.toInt() to 12,
        0xFF141A28.toInt() to 8,
      ),
      "StormCloud" to listOf(
        0xFFDAE4F4.toInt() to 52,
        0xFF687C9E.toInt() to 20,
        0xFFF8C63E.toInt() to 16,
        0xFF56B2EE.toInt() to 12,
      ),
      "FloppyDisk" to listOf(
        0xFF5676BC.toInt() to 40,
        0xFFFCF6EE.toInt() to 26,
        0xFFDEE4EC.toInt() to 16,
        0xFFEC84A8.toInt() to 10,
        0xFF2A365C.toInt() to 8,
      ),
      "CompassRose" to listOf(
        0xFF22344A.toInt() to 36,
        0xFFECE8DC.toInt() to 30,
        0xFFD43E44.toInt() to 16,
        0xFF5CA8D4.toInt() to 18,
      ),
      "WhiteGlyph" to listOf(
        0xFFFFFFFF.toInt() to 100,
      ),
    )

    for ((name, bands) in archetypes) {
      val size = 64
      val src = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
      val pixels = IntArray(size * size)
      for (y in 8 until size - 8) {
        val pct = ((y - 8) * 100) / (size - 16)
        var acc = 0
        var chosen = bands.last().first
        for ((color, weight) in bands) {
          acc += weight
          if (pct < acc) {
            chosen = color
            break
          }
        }
        for (x in 8 until size - 8) {
          pixels[y * size + x] = chosen
        }
      }
      src.setPixels(pixels, 0, size, 0, 0, size, size)

      val res = engine.render(
        sourceKey = "arch_$name",
        sourceBitmap = src,
        style = defaultStyle,
        code = CodeConfig(),
        lockedColors = emptyMap(),
        remappedColors = emptyMap(),
        outputSize = size,
      )
      val fg = res.layers.foreground
      var artPixels = 0
      var nearPlate = 0
      var nearPlum = 0
      val buckets = HashSet<Int>()
      for (y in 0 until fg.height) {
        for (x in 0 until fg.width) {
          val p = fg.getPixel(x, y)
          if (((p ushr 24) and 0xFF) < 200) continue
          artPixels++
          if (ColorQuantizer.rgbManhattan(p, plateColor) < 24) nearPlate++
          if (ColorQuantizer.rgbManhattan(p, plumColor) < 42) nearPlum++
          val q = (((p ushr 20) and 0xF) shl 8) or (((p ushr 12) and 0xF) shl 4) or ((p ushr 4) and 0xF)
          buckets.add(q)
        }
      }
      assertTrue("$name should render visible art", artPixels > 100)
      val plateRatio = nearPlate.toFloat() / artPixels
      val plumRatio = nearPlum.toFloat() / artPixels
      assertTrue(
        "$name vanished into white plate (${(plateRatio * 100).toInt()}%)",
        plateRatio < 0.65f,
      )
      if (name != "WhiteGlyph") {
        assertTrue(
          "$name collapsed into dark shadow (${(plumRatio * 100).toInt()}%)",
          plumRatio < 0.65f,
        )
        assertTrue(
          "$name needs tonal variety (only ${buckets.size} color buckets)",
          buckets.size >= 3,
        )
      }
    }
  }

  @Test
  fun ruleScriptDocumentationExamplesCompile() {
    val examples = listOf(
      """
      if (a < 0.08) { return; }
      if (edge > 0.35) {
        outR = 0.55; outG = 0.29; outB = 0.41;
        return;
      }
      if (L > 0.82) {
        outR = 1.00; outG = 0.97; outB = 0.98;
      } else if (C > 0.08 && h > 180 && h < 270) {
        outR = 0.74; outG = 0.89; outB = 0.97;
      } else if (L > 0.45) {
        outR = 0.97; outG = 0.66; outB = 0.78;
      } else {
        outR = 0.55; outG = 0.29; outB = 0.41;
      }
      """.trimIndent(),
      """
      if (a < 0.05) { return; }
      let d = ciede(r, g, b, 0.84, 0.15, 0.20);
      if (d < 22.0) {
        outR = 0.97; outG = 0.66; outB = 0.78;
      } else {
        outR = mix(baseR, r, 0.25);
        outG = mix(baseG, g, 0.25);
        outB = mix(baseB, b, 0.25);
      }
      """.trimIndent(),
      """
      if (a < 0.08) { return; }
      let lift = (1.0 - v) * 0.18;
      outR = clamp(baseR + lift, 0.0, 1.0);
      outG = clamp(baseG + lift, 0.0, 1.0);
      outB = clamp(baseB + lift, 0.0, 1.0);
      """.trimIndent(),
    )
    for (snippet in examples) {
      val res = RuleScriptSandbox.compile(snippet)
      assertTrue("Doc example failed to compile", res is RuleScriptSandbox.CompileResult.Ok)
    }
  }

  @Test
  fun pixelDetectorIdentifiesUpscaledPixelGrid() {
    val gridSize = 16
    val block = 8
    val side = gridSize * block
    val palette = IntArray(24) { i ->
      val r = ((i * 53 + 20) % 235) + 10
      val g = ((i * 97 + 40) % 235) + 10
      val b = ((i * 151 + 60) % 235) + 10
      ColorMath.argb(255, r, g, b)
    }
    val pixels = IntArray(side * side)
    for (y in 0 until side) {
      val gy = y / block
      for (x in 0 until side) {
        val gx = x / block
        val colorIdx = (gx * 5 + gy * 7) % palette.size
        pixels[y * side + x] = palette[colorIdx]
      }
    }

    val info = PixelDetector.detect(pixels, side, side)
    assertTrue("Expected upscaled sprite to be detected as pixel art", info.isPixelArt)
    assertEquals(8, info.blockWidth)
    assertEquals(16, info.gridWidth)
    assertEquals(16, info.gridHeight)
    assertEquals(24, info.uniqueOpaqueColors)
  }

  @Test
  fun pixelDetectorMarksSmoothGradientAsNonPixelArt() {
    val side = 128
    val pixels = IntArray(side * side)
    for (y in 0 until side) {
      for (x in 0 until side) {
        pixels[y * side + x] = ColorMath.argb(255, x * 2, y * 2, ((x + y) % 256))
      }
    }
    val info = PixelDetector.detect(pixels, side, side)
    assertTrue("Smooth gradient should not trigger pixel-art grid", !info.isPixelArt)
    assertTrue("Gradient should contain many unique colors", info.uniqueOpaqueColors > 100)
  }

  @Test
  fun unlimitedColorDetectionReturnsAllUniqueColors() {
    val gridSize = 16
    val block = 8
    val side = gridSize * block
    val distinct = ArrayList<Int>(20)
    for (i in 0 until 20) {
      val r = ((i * 61 + 15) % 240) + 10
      val g = ((i * 113 + 35) % 240) + 10
      val b = ((i * 179 + 55) % 240) + 10
      distinct.add(ColorMath.argb(255, r, g, b))
    }
    val pixels = IntArray(side * side)
    for (y in 0 until side) {
      val gy = y / block
      for (x in 0 until side) {
        val gx = x / block
        val cell = gy * gridSize + gx
        pixels[y * side + x] = distinct[cell % distinct.size]
      }
    }

    val swatches = ColorQuantizer.detectPalette(
      proxyPixels = pixels,
      maxColors = StyleConfig.UNLIMITED_COLORS,
      mode = QuantizeMode.WuKMeans,
      mergeThresholdDe = 0f,
    )
    assertEquals("Unlimited mode should keep all 20 unique colors", 20, swatches.size)

    // Also verify the full pipeline preserves all 20 exact logical pixel colors without blurring.
    val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    bmp.setPixels(pixels, 0, side, 0, 0, side, side)
    val engine = IconPipelineEngine()
    val res = engine.render(
      sourceKey = "pixel_20_test",
      sourceBitmap = bmp,
      style = StyleConfig(
        paletteId = BuiltInPalettes.SourceKeep.id,
        maxDetectedColors = StyleConfig.UNLIMITED_COLORS,
        mergeThresholdDe = 0f,
        snapToPixelGrid = true,
      ),
      code = CodeConfig(enabled = false),
      lockedColors = emptyMap(),
      remappedColors = emptyMap(),
      outputSize = 128,
    )
    assertTrue("Pipeline should detect pixel art grid", res.pixelInfo.isPixelArt)
    assertEquals("Pipeline should return all 20 exact pixel colors", 20, res.swatches.size)
  }

  @Test
  fun packJsonPreservesUnlimitedColorsAndPixelGridSnap() {
    val pack = IconPackUi(
      id = 1L,
      name = "Pixel Unlimited",
      updatedAt = 123L,
      style = StyleConfig(maxDetectedColors = StyleConfig.UNLIMITED_COLORS, snapToPixelGrid = false),
      code = CodeConfig(),
    )
    val json = PackIo.serializePackJson(pack, emptyList())
    val parsed = PackIo.parsePackJson(json)
    assertTrue(parsed.isSuccess)
    val style = parsed.getOrThrow().style
    assertEquals(StyleConfig.UNLIMITED_COLORS, style.maxDetectedColors)
    assertTrue(style.isUnlimitedColors)
    assertEquals(false, style.snapToPixelGrid)
  }

  @Test
  fun ruleScriptReadsPixelGridVariables() {
    val scriptSrc = """
      if (isPixelArt > 0.5 && pixelBlock >= 8 && gridW == 16 && gx >= 0 && uniqueColors >= 4) {
        outR = 1.0; outG = 0.0; outB = 0.5;
      }
    """.trimIndent()
    val compiled = RuleScriptSandbox.compile(scriptSrc)
    assertTrue(compiled is RuleScriptSandbox.CompileResult.Ok)
    val src = IntArray(16) { 0xFF204060.toInt() }
    val run = RuleScriptSandbox.execute(
      script = (compiled as RuleScriptSandbox.CompileResult.Ok).script,
      srcPixels = src,
      width = 4,
      height = 4,
      edges = FloatArray(16),
      sdf = FloatArray(16) { -2f },
      palette = BuiltInPalettes.PastelRetroOs.colors.toIntArray(),
      pixelInfo = PixelGridInfo(
        isPixelArt = true,
        blockWidth = 8,
        blockHeight = 8,
        gridWidth = 16,
        gridHeight = 16,
        uniqueOpaqueColors = 12,
        confidence = 0.95f,
      ),
      isCancelled = { false },
    )
    assertTrue(run is RuleScriptSandbox.RunResult.Ok)
    val out = (run as RuleScriptSandbox.RunResult.Ok).pixels
    assertEquals(255, ColorMath.red(out[0]))
    assertEquals(0, ColorMath.green(out[0]))
    assertEquals(127, ColorMath.blue(out[0]))
  }

  @Test
  fun subjectAnalyzerSeparatesWhiteCyanFromWhitePlate() {
    val size = 32
    val white = 0xFFFFFFFF.toInt()
    val whiteCyan = 0xFFE8FBFF.toInt()
    val pixels = IntArray(size * size) { i ->
      val x = i % size
      val y = i / size
      if (x in 11..20 && y in 11..20) whiteCyan else white
    }

    val beforeInfo = SubjectAnalyzer.analyze(pixels, size, size, plateColor = white, transparentBackground = false).info
    assertTrue("Center subject should be detected", beforeInfo.hasSubject)
    assertTrue("White-cyan on white starts with low OKLab deltaL", beforeInfo.deltaLPlate < 0.10f)

    val afterInfo = SubjectAnalyzer.applyContrastGuard(
      pixels = pixels,
      width = size,
      height = size,
      plateColor = white,
      transparentBackground = false,
      minDeltaL = 0.28f,
    )
    assertTrue("Contrast guard should adjust colliding center subject", afterInfo.adjusted)
    assertTrue("Post-guard deltaL should reach target separation", afterInfo.deltaLPlate >= 0.26f)
    val centerPx = pixels[16 * size + 16]
    assertTrue("Adjusted center pixel should be noticeably darker than white", ColorMath.relativeLuminance(centerPx) < 0.65f)
  }

  @Test
  fun javaScriptSandboxRunsFullEs6AndCanvas2D() {
    val script = """
      function Emblem(name, ink) {
        this.name = name;
        this.ink = ink;
      }
      Emblem.prototype.initials = function() {
        return this.name.slice(0, 2).toUpperCase();
      };
      function render(api) {
        const { ctx, app, width, height } = api;
        const map = new Map([["ink", "#8C4A68"]]);
        const emblem = new Emblem(app.name, map.get("ink"));
        ctx.clear("#00000000");
        ctx.fillStyle = "#F7A8C8";
        ctx.fillCircle(width * 0.5, height * 0.5, width * 0.35);
        ctx.fillStyle = emblem.ink;
        ctx.drawText(emblem.initials(), 12, 18, 4);
        console.log(`${'$'}{emblem.initials()} ready`);
      }
    """.trimIndent()
    val size = 48
    val res = JavaScriptSandbox.execute(
      source = script,
      srcPixels = IntArray(size * size),
      width = size,
      height = size,
      edges = FloatArray(size * size),
      sdf = FloatArray(size * size),
      palette = BuiltInPalettes.PastelRetroOs.colors.toIntArray(),
      swatches = emptyList(),
      pixelInfo = PixelGridInfo(),
      subjectInfo = SubjectContrastInfo(),
      subjectMask = BooleanArray(size * size),
      plateColor = 0xFFFFF8FA.toInt(),
      transparentBackground = false,
      appMeta = JavaScriptSandbox.AppMeta("Camera", "com.example.cam", "com.example.cam/.Main", true),
    )
    assertTrue("JS ES6 + Canvas 2D should succeed: $res", res is JavaScriptSandbox.RunResult.Ok)
    val ok = res as JavaScriptSandbox.RunResult.Ok
    val center = ok.pixels[(size / 2) * size + (size / 2)]
    assertTrue("Center should be opaque from fillCircle/drawText", ((center ushr 24) and 0xFF) > 200)
    assertEquals(0, (ok.pixels[0] ushr 24) and 0xFF)
    assertTrue(ok.logs.any { it.contains("CA ready") })
  }

  @Test
  fun javaScriptSandboxRunsPixelMapAndSubjectGuard() {
    val size = 16
    val white = 0xFFFFFFFF.toInt()
    val whiteCyan = 0xFFE8FBFF.toInt()
    val src = IntArray(size * size) { i ->
      val x = i % size
      val y = i / size
      if (x in 5..10 && y in 5..10) whiteCyan else white
    }
    val analysis = SubjectAnalyzer.analyze(src, size, size, plateColor = white, transparentBackground = false)
    val res = JavaScriptSandbox.execute(
      source = JsCodeCatalog.Presets.first { it.id == "js_subject_guard" }.code,
      srcPixels = src,
      width = size,
      height = size,
      edges = FloatArray(size * size),
      sdf = FloatArray(size * size),
      palette = BuiltInPalettes.PastelRetroOs.colors.toIntArray(),
      swatches = emptyList(),
      pixelInfo = PixelGridInfo(),
      subjectInfo = analysis.info,
      subjectMask = analysis.subjectMask,
      plateColor = white,
      transparentBackground = false,
      appMeta = JavaScriptSandbox.AppMeta("Notes", "com.example.notes", "", true),
    )
    assertTrue("JS subject guard preset should succeed: $res", res is JavaScriptSandbox.RunResult.Ok)
    val ok = res as JavaScriptSandbox.RunResult.Ok
    val center = ok.pixels[8 * size + 8]
    assertTrue("JS subject guard should darken white-cyan center against white plate", ColorMath.relativeLuminance(center) < 0.72f)
  }

  @Test
  fun javaScriptSandboxEmitsVectorSvgAndRasterizes() {
    val size = 64
    val res = JavaScriptSandbox.execute(
      source = JsCodeCatalog.Presets.first { it.id == "js_svg_crest" }.code,
      srcPixels = IntArray(size * size) { 0xFF112233.toInt() },
      width = size,
      height = size,
      edges = FloatArray(size * size),
      sdf = FloatArray(size * size),
      palette = BuiltInPalettes.PastelRetroOs.colors.toIntArray(),
      swatches = emptyList(),
      pixelInfo = PixelGridInfo(),
      subjectInfo = SubjectContrastInfo(),
      subjectMask = BooleanArray(size * size),
      plateColor = 0xFFFFF8FA.toInt(),
      transparentBackground = false,
      appMeta = JavaScriptSandbox.AppMeta("Crest", "com.example.crest", "", true),
    )
    assertTrue("JS SVG crest preset should succeed: $res", res is JavaScriptSandbox.RunResult.Ok)
    val ok = res as JavaScriptSandbox.RunResult.Ok
    val emitted = ok.emittedSvg
    assertNotNull("SVG preset should emit SVG XML", emitted)
    assertTrue(emitted!!.startsWith("<svg"))
    assertTrue(emitted.contains("<circle"))
    assertTrue(emitted.contains("<polygon"))
    assertEquals("SVG-only script should clear untouched source background corner", 0, (ok.pixels[0] ushr 24) and 0xFF)
    assertTrue("SVG center pixel should be painted", ((ok.pixels[32 * size + 32] ushr 24) and 0xFF) > 200)
  }

  @Test
  fun allJavaScriptPresetsExecuteWithoutErrors() {
    val size = 24
    val src = IntArray(size * size) { i -> if (i % 3 == 0) 0xFFD62634.toInt() else 0xFFE8FBFF.toInt() }
    val analysis = SubjectAnalyzer.analyze(src, size, size, plateColor = 0xFFFFF8FA.toInt(), transparentBackground = false)
    for (preset in JsCodeCatalog.Presets) {
      val res = JavaScriptSandbox.execute(
        source = preset.code,
        srcPixels = src,
        width = size,
        height = size,
        edges = FloatArray(size * size),
        sdf = FloatArray(size * size),
        palette = BuiltInPalettes.PastelRetroOs.colors.toIntArray(),
        swatches = emptyList(),
        pixelInfo = PixelGridInfo(isPixelArt = true, blockWidth = 4, blockHeight = 4, gridWidth = 6, gridHeight = 6, uniqueOpaqueColors = 2),
        subjectInfo = analysis.info,
        subjectMask = analysis.subjectMask,
        plateColor = 0xFFFFF8FA.toInt(),
        transparentBackground = false,
        appMeta = JavaScriptSandbox.AppMeta("Clock", "com.example.clock", "com.example.clock/.Main", true),
      )
      assertTrue("Preset ${preset.id} failed: $res", res is JavaScriptSandbox.RunResult.Ok)
    }
  }

  @Test
  fun javaScriptSandboxBlocksJavaReflectionAndInfiniteLoops() {
    val size = 8
    val reflectionRes = JavaScriptSandbox.execute(
      source = "const s = java.lang.System.getProperty('user.home');",
      srcPixels = IntArray(size * size),
      width = size,
      height = size,
      edges = FloatArray(size * size),
      sdf = FloatArray(size * size),
      palette = intArrayOf(),
      swatches = emptyList(),
      pixelInfo = PixelGridInfo(),
      subjectInfo = SubjectContrastInfo(),
      subjectMask = BooleanArray(size * size),
      plateColor = 0xFFFFFFFF.toInt(),
      transparentBackground = false,
      appMeta = JavaScriptSandbox.AppMeta("Test", "", "", true),
    )
    assertTrue("Java reflection must be blocked in sandbox", reflectionRes is JavaScriptSandbox.RunResult.Err)

    val loopRes = JavaScriptSandbox.execute(
      source = "function render() { while (true) {} }",
      srcPixels = IntArray(size * size),
      width = size,
      height = size,
      edges = FloatArray(size * size),
      sdf = FloatArray(size * size),
      palette = intArrayOf(),
      swatches = emptyList(),
      pixelInfo = PixelGridInfo(),
      subjectInfo = SubjectContrastInfo(),
      subjectMask = BooleanArray(size * size),
      plateColor = 0xFFFFFFFF.toInt(),
      transparentBackground = false,
      appMeta = JavaScriptSandbox.AppMeta("Loop", "", "", true),
    )
    assertTrue("Infinite loop must terminate with error", loopRes is JavaScriptSandbox.RunResult.Err)
  }

  @Test
  fun jsAutocompleteAndPackOverridesSerializeCleanly() {
    val memberHints = JsCodeCatalog.suggest("ctx.fillC", 9)
    assertTrue(memberHints.any { it.label == "fillCircle" })
    val (replaced, cursor) = JsCodeCatalog.applyCompletion("ctx.fillC", 9, memberHints.first { it.label == "fillCircle" })
    assertEquals("ctx.fillCircle(cx, cy, r);", replaced)
    assertEquals(replaced.length, cursor)

    val pack = IconPackUi(
      id = 1L,
      name = "JS Pack",
      updatedAt = 1L,
      style = StyleConfig(subjectContrastGuard = 0.34f),
      code = CodeConfig(enabled = true, mode = CodeModeType.JavaScript, source = "function render() {}"),
    )
    val icons = listOf(
      PackIconUi(
        id = 1L,
        packId = 1L,
        displayName = "Dragon Flag",
        componentName = "com.example/.Flag",
        sourceType = "sample",
        sourceRef = "sample_dragon_flag",
        overrideCodeMode = CodeModeType.JavaScript,
        overrideCodeSource = "function render(api) { api.ctx.clear('#00000000'); }",
      ),
    )
    val json = PackIo.serializePackJson(pack, icons)
    assertTrue(json.contains("overrideCodeMode"))
    assertTrue(json.contains("JavaScript"))
    val parsed = PackIo.parsePackJson(json)
    assertTrue(parsed.isSuccess)
    assertEquals(0.34f, parsed.getOrThrow().style.subjectContrastGuard, 0.001f)
    assertEquals(CodeModeType.JavaScript, parsed.getOrThrow().code.mode)
  }
}
