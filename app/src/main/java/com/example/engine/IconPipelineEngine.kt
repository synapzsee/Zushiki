package com.example.engine

import android.graphics.Bitmap
import com.example.model.BuiltInPalettes
import com.example.model.CodeConfig
import com.example.model.CodeError
import com.example.model.CodeModeType
import com.example.model.DetectedSwatch
import com.example.model.EngineBackend
import com.example.model.PerfMetrics
import com.example.model.PixelGridInfo
import com.example.model.QuantizeMode
import com.example.model.StyleConfig
import com.example.model.SubjectContrastInfo
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Stage-keyed cached icon processing pipeline.
 * Separates proxy color analysis from rendering so slider edits (shape, border,
 * target swatch color, pixelation) reuse cached palettes, SLIC, edges, and SDFs.
 */
class IconPipelineEngine {
  data class AdaptiveLayers(
    val composite: Bitmap,
    val foreground: Bitmap,
    val background: Bitmap,
    val monochrome: Bitmap,
  )

  data class RenderResult(
    val bitmap: Bitmap,
    val layers: AdaptiveLayers,
    val sourcePixels: IntArray,
    val processedPixels: IntArray,
    val width: Int,
    val height: Int,
    val swatches: List<DetectedSwatch>,
    val pixelInfo: PixelGridInfo = PixelGridInfo(),
    val subjectInfo: SubjectContrastInfo = SubjectContrastInfo(),
    val emittedSvg: String? = null,
    val metrics: PerfMetrics,
    val codeError: CodeError? = null,
  )

  private class StageCache(
    var rawSourceKey: String = "",
    var rawWidth: Int = 0,
    var rawHeight: Int = 0,
    var rawPixels: IntArray = IntArray(0),
    var rawPixelInfo: PixelGridInfo = PixelGridInfo(),
    var sourceKey: String = "",
    var outSize: Int = 0,
    var iconScale: Float = 0f,
    var snapToPixelGrid: Boolean = true,
    var framedSrc: IntArray = IntArray(0),
    var framedPixelInfo: PixelGridInfo = PixelGridInfo(),
    var proxyKey: String = "",
    var detectedSwatches: List<DetectedSwatch> = emptyList(),
    var filterKey: String = "",
    var filteredPixels: IntArray = IntArray(0),
    var slicKey: String = "",
    var slicPixels: IntArray = IntArray(0),
    var edgesPixels: FloatArray = FloatArray(0),
    var sdfPixels: FloatArray = FloatArray(0),
    var sdfSourceKey: String = "",
    var cachedScriptSrc: String = "",
    var cachedScript: RuleScriptSandbox.CompiledScript? = null,
  )

  private val cache = StageCache()

  fun clearCache() {
    cache.rawSourceKey = ""
    cache.sourceKey = ""
    cache.proxyKey = ""
    cache.filterKey = ""
    cache.slicKey = ""
    cache.sdfSourceKey = ""
    cache.cachedScriptSrc = ""
    cache.cachedScript = null
  }

  /**
   * Runs the icon pipeline on a background thread using cached stages.
   */
  fun render(
    sourceKey: String,
    sourceBitmap: Bitmap,
    style: StyleConfig,
    code: CodeConfig,
    lockedColors: Map<Int, Boolean>,
    remappedColors: Map<Int, Int>,
    outputSize: Int = 256,
    appName: String = "",
    componentName: String = "",
    isCancelled: () -> Boolean = { false },
  ): RenderResult {
    val totalStart = System.nanoTime()
    val size = outputSize.coerceIn(64, 1024)
    val effectiveScale = if (style.adaptiveMode) {
      style.adaptiveSafeZoneScale.coerceIn(0.45f, 0.85f)
    } else {
      style.iconScale.coerceIn(0.45f, 1.0f)
    }
    val scaleKey = (effectiveScale * 100f).roundToInt() / 100f
    var anyCacheHit = false

    // Stage 0: Read raw source pixels and detect pixel-art grid (cached per sourceKey).
    val rawW = max(1, sourceBitmap.width)
    val rawH = max(1, sourceBitmap.height)
    val rawPixels: IntArray
    val rawPixelInfo: PixelGridInfo
    if (cache.rawSourceKey == sourceKey && cache.rawWidth == rawW && cache.rawHeight == rawH && cache.rawPixels.size == rawW * rawH) {
      rawPixels = cache.rawPixels
      rawPixelInfo = cache.rawPixelInfo
      anyCacheHit = true
    } else {
      rawPixels = IntArray(rawW * rawH)
      sourceBitmap.getPixels(rawPixels, 0, rawW, 0, 0, rawW, rawH)
      rawPixelInfo = PixelDetector.detect(rawPixels, rawW, rawH)
      cache.rawSourceKey = sourceKey
      cache.rawWidth = rawW
      cache.rawHeight = rawH
      cache.rawPixels = rawPixels
      cache.rawPixelInfo = rawPixelInfo
      cache.sourceKey = ""
      cache.proxyKey = ""
    }

    val usePixelNearest = style.snapToPixelGrid && rawPixelInfo.isPixelArt

    // Stage 1: Frame source bitmap into output buffer (cached).
    val framedSrc: IntArray
    val framedPixelInfo: PixelGridInfo
    if (
      cache.sourceKey == sourceKey &&
      cache.outSize == size &&
      cache.iconScale == scaleKey &&
      cache.snapToPixelGrid == style.snapToPixelGrid &&
      cache.framedSrc.size == size * size
    ) {
      framedSrc = cache.framedSrc
      framedPixelInfo = cache.framedPixelInfo
      anyCacheHit = true
    } else {
      framedSrc = if (usePixelNearest) {
        PixelDetector.frameNearestPixels(rawPixels, rawW, rawH, size, effectiveScale)
      } else {
        frameSourcePixels(rawPixels, rawW, rawH, size, effectiveScale)
      }
      framedPixelInfo = if (usePixelNearest) {
        rawPixelInfo.copy(
          uniqueOpaqueColors = PixelDetector.countUniqueOpaqueColors(framedSrc),
        )
      } else {
        PixelDetector.detect(framedSrc, size, size)
      }

      cache.sourceKey = sourceKey
      cache.outSize = size
      cache.iconScale = scaleKey
      cache.snapToPixelGrid = style.snapToPixelGrid
      cache.framedSrc = framedSrc
      cache.framedPixelInfo = framedPixelInfo
      cache.proxyKey = ""
      cache.filterKey = ""
      cache.slicKey = ""
      cache.sdfSourceKey = ""
    }

    // Stage 2: Proxy / exact pixel color detection (Wu / Wu + k-means++ / Unlimited exact).
    val isUnlimited = style.isUnlimitedColors
    val proxyDim = when {
      usePixelNearest && rawPixelInfo.gridWidth > 0 -> max(rawPixelInfo.gridWidth, rawPixelInfo.gridHeight)
      isUnlimited -> min(size, 256)
      size <= 128 -> size
      else -> 128
    }
    val proxyKey = "$sourceKey|$size|$scaleKey|${style.snapToPixelGrid}|${style.maxDetectedColors}|${style.quantizeMode.name}|${(style.mergeThresholdDe * 10).roundToInt()}"
    val detectMs: Float
    val baseSwatches: List<DetectedSwatch>
    if (cache.proxyKey == proxyKey && cache.detectedSwatches.isNotEmpty()) {
      baseSwatches = cache.detectedSwatches
      detectMs = 0f
      anyCacheHit = true
    } else {
      val t0 = System.nanoTime()
      val analysisPixels = when {
        usePixelNearest -> PixelDetector.sampleLogicalGrid(rawPixels, rawW, rawH, rawPixelInfo)
        isUnlimited && size <= 256 -> framedSrc
        else -> ColorQuantizer.buildProxy(framedSrc, size, size, proxyDim).first
      }
      baseSwatches = ColorQuantizer.detectPalette(
        proxyPixels = analysisPixels,
        maxColors = style.maxDetectedColors,
        mode = style.quantizeMode,
        mergeThresholdDe = style.mergeThresholdDe,
      )
      detectMs = (System.nanoTime() - t0) / 1_000_000f
      cache.proxyKey = proxyKey
      cache.detectedSwatches = baseSwatches
    }

    // Apply per-icon locks and remaps without re-running detection.
    val effectiveSwatches = baseSwatches.map { sw ->
      sw.copy(
        locked = lockedColors[sw.sourceColor] == true,
        remappedColor = remappedColors[sw.sourceColor],
      )
    }

    // Stage 3: Guided Image Filter (linear O(N), cached).
    val filterKey = "$sourceKey|$size|$scaleKey|${style.guidedRadius}|${(style.guidedEpsilon * 1000).roundToInt()}"
    val filterMs: Float
    val filtered: IntArray
    if (style.guidedRadius <= 0) {
      filtered = framedSrc
      filterMs = 0f
    } else if (cache.filterKey == filterKey && cache.filteredPixels.size == size * size) {
      filtered = cache.filteredPixels
      filterMs = 0f
      anyCacheHit = true
    } else {
      val t0 = System.nanoTime()
      filtered = ImageFilters.guidedFilter(framedSrc, size, size, style.guidedRadius, style.guidedEpsilon)
      filterMs = (System.nanoTime() - t0) / 1_000_000f
      cache.filterKey = filterKey
      cache.filteredPixels = filtered
      cache.slicKey = ""
    }

    // Stage 4: Optional OKLab-SLIC superpixel segmentation (cached).
    val slicKey = "$filterKey|${style.useSlic}|${style.slicSegments}"
    val slicMs: Float
    val workingPixels: IntArray
    if (!style.useSlic) {
      workingPixels = filtered
      slicMs = 0f
    } else if (cache.slicKey == slicKey && cache.slicPixels.size == size * size) {
      workingPixels = cache.slicPixels
      slicMs = 0f
      anyCacheHit = true
    } else {
      val t0 = System.nanoTime()
      workingPixels = ImageFilters.applyOklabSlic(filtered, size, size, style.slicSegments)
      slicMs = (System.nanoTime() - t0) / 1_000_000f
      cache.slicKey = slicKey
      cache.slicPixels = workingPixels
    }

    // Stage 5: Sobel edges + 1+JFA Signed Distance Field (cached per source/size/scale).
    val sdfKey = "$sourceKey|$size|$scaleKey"
    val sdfMs: Float
    val edges: FloatArray
    val sdf: FloatArray
    if (cache.sdfSourceKey == sdfKey && cache.sdfPixels.size == size * size && cache.edgesPixels.size == size * size) {
      edges = cache.edgesPixels
      sdf = cache.sdfPixels
      sdfMs = 0f
      anyCacheHit = true
    } else {
      val t0 = System.nanoTime()
      edges = ImageFilters.computeSobelEdges(framedSrc, size, size)
      val alphaMask = ByteArray(size * size) { i -> ((framedSrc[i] ushr 24) and 0xFF).toByte() }
      sdf = SdfAndShapes.computeSignedDistanceField(alphaMask, size, size)
      sdfMs = (System.nanoTime() - t0) / 1_000_000f
      cache.sdfSourceKey = sdfKey
      cache.edgesPixels = edges
      cache.sdfPixels = sdf
    }

    // Stage 6: Resolve target palette colors (keep locked swatches protected).
    val targetPalette = resolveTargetPalette(style)

    // Stage 7: Analyze center subject, then run Code Mode sandbox or visual OKLab remap.
    val renderStart = System.nanoTime()
    var scriptMs = 0f
    var codeError: CodeError? = null
    var emittedSvg: String? = null
    val preSubject = SubjectAnalyzer.analyze(
      pixels = workingPixels,
      width = size,
      height = size,
      plateColor = style.backgroundFill,
      transparentBackground = style.transparentBackground,
    )
    var finalSubjectInfo = preSubject.info
    var backendLabel = when (style.backend) {
      EngineBackend.Cpu -> "CPU"
      EngineBackend.Agsl -> if (AgslRenderer.isAvailable()) "AGSL" else "CPU (API<33)"
      EngineBackend.Auto -> if (code.enabled && code.mode == CodeModeType.AgslShader && AgslRenderer.isAvailable()) "AGSL" else "CPU"
    }

    val remapped: IntArray = when {
      code.enabled && code.mode == CodeModeType.JavaScript -> {
        val pkgName = componentName.substringBefore('/', missingDelimiterValue = "")
        val fallbackName = appName.ifBlank { sourceKey.substringAfter('_', sourceKey) }
        val jsRes = JavaScriptSandbox.execute(
          source = code.source,
          srcPixels = workingPixels,
          width = size,
          height = size,
          edges = edges,
          sdf = sdf,
          palette = targetPalette.toIntArray(),
          swatches = effectiveSwatches,
          pixelInfo = framedPixelInfo,
          subjectInfo = preSubject.info,
          subjectMask = preSubject.subjectMask,
          plateColor = style.backgroundFill,
          transparentBackground = style.transparentBackground,
          appMeta = JavaScriptSandbox.AppMeta(
            name = fallbackName,
            packageName = pkgName,
            componentName = componentName,
            isAdaptive = style.adaptiveMode,
          ),
          isCancelled = isCancelled,
        )
        when (jsRes) {
          is JavaScriptSandbox.RunResult.Ok -> {
            scriptMs = jsRes.elapsedMs
            emittedSvg = jsRes.emittedSvg
            backendLabel = if (emittedSvg != null) "JS ES6 + SVG" else "JS ES6"
            // JS owns contrast decisions; report post-script contrast without mutating output.
            finalSubjectInfo = SubjectAnalyzer.analyze(
              pixels = jsRes.pixels,
              width = size,
              height = size,
              plateColor = style.backgroundFill,
              transparentBackground = style.transparentBackground,
            ).info
            jsRes.pixels
          }
          is JavaScriptSandbox.RunResult.Err -> {
            codeError = jsRes.error
            backendLabel = "CPU (JS fallback)"
            val fallback = applyVisualColorRemap(workingPixels, edges, effectiveSwatches, targetPalette, style)
            finalSubjectInfo = SubjectAnalyzer.applyContrastGuard(
              pixels = fallback,
              width = size,
              height = size,
              plateColor = style.backgroundFill,
              transparentBackground = style.transparentBackground,
              minDeltaL = style.subjectContrastGuard,
            )
            fallback
          }
        }
      }
      code.enabled && code.mode == CodeModeType.RuleScript -> {
        val compiled = if (cache.cachedScriptSrc == code.source && cache.cachedScript != null) {
          cache.cachedScript!!
        } else {
          when (val cRes = RuleScriptSandbox.compile(code.source)) {
            is RuleScriptSandbox.CompileResult.Ok -> {
              cache.cachedScriptSrc = code.source
              cache.cachedScript = cRes.script
              cRes.script
            }
            is RuleScriptSandbox.CompileResult.Err -> {
              codeError = cRes.error
              null
            }
          }
        }
        val scriptOut = if (compiled != null) {
          when (
            val run = RuleScriptSandbox.execute(
              script = compiled,
              srcPixels = workingPixels,
              width = size,
              height = size,
              edges = edges,
              sdf = sdf,
              palette = targetPalette.toIntArray(),
              pixelInfo = framedPixelInfo,
              isCancelled = isCancelled,
            )
          ) {
            is RuleScriptSandbox.RunResult.Ok -> {
              scriptMs = run.elapsedMs
              backendLabel = "Script CPU"
              run.pixels
            }
            is RuleScriptSandbox.RunResult.Err -> {
              codeError = run.error
              applyVisualColorRemap(workingPixels, edges, effectiveSwatches, targetPalette, style)
            }
          }
        } else {
          applyVisualColorRemap(workingPixels, edges, effectiveSwatches, targetPalette, style)
        }
        finalSubjectInfo = SubjectAnalyzer.applyContrastGuard(
          pixels = scriptOut,
          width = size,
          height = size,
          plateColor = style.backgroundFill,
          transparentBackground = style.transparentBackground,
          minDeltaL = style.subjectContrastGuard,
        )
        scriptOut
      }
      else -> {
        val visualOut = applyVisualColorRemap(workingPixels, edges, effectiveSwatches, targetPalette, style)
        finalSubjectInfo = SubjectAnalyzer.applyContrastGuard(
          pixels = visualOut,
          width = size,
          height = size,
          plateColor = style.backgroundFill,
          transparentBackground = style.transparentBackground,
          minDeltaL = style.subjectContrastGuard,
        )
        visualOut
      }
    }

    // Optional pixelation block pass (runs after remap for crisp retro edges).
    val styledArt = if (style.pixelateBlock > 1) {
      ImageFilters.applyPixelate(remapped, size, size, style.pixelateBlock)
    } else {
      remapped
    }

    // Stage 8: Compose adaptive FG/BG/Mono layers and launcher-masked composite.
    val fgPixels = buildForegroundLayer(styledArt, sdf, size, style)
    val bgPixels = buildBackgroundLayer(size, style)
    val monoPixels = buildMonochromeLayer(fgPixels, edges, size)
    val composed = composeIcon(styledArt, sdf, size, style)

    var outBmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    outBmp.setPixels(composed, 0, size, 0, 0, size, size)
    val fgBmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
      setPixels(fgPixels, 0, size, 0, 0, size, size)
    }
    val bgBmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
      setPixels(bgPixels, 0, size, 0, 0, size, size)
    }
    val monoBmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
      setPixels(monoPixels, 0, size, 0, 0, size, size)
    }

    // Stage 9: Optional AGSL shader pass on Android 13+.
    if (code.enabled && code.mode == CodeModeType.AgslShader) {
      if (style.backend == EngineBackend.Cpu) {
        backendLabel = "CPU (AGSL off)"
      } else {
        when (val agslRes = AgslRenderer.applyShader(outBmp, code.source)) {
          is AgslRenderer.Result.Ok -> {
            outBmp.recycle()
            outBmp = agslRes.bitmap
            scriptMs = agslRes.elapsedMs
            backendLabel = "AGSL GPU"
          }
          is AgslRenderer.Result.Err -> {
            codeError = agslRes.error
            backendLabel = if (AgslRenderer.isAvailable()) "CPU (fallback)" else "CPU (API<33)"
          }
        }
      }
    } else if (style.backend == EngineBackend.Agsl && AgslRenderer.isAvailable()) {
      val passCode = """
        uniform shader iconTex;
        uniform float2 resolution;
        half4 main(float2 coord) {
          half4 c = iconTex.eval(coord);
          return c;
        }
      """.trimIndent()
      val agslRes = AgslRenderer.applyShader(outBmp, passCode)
      if (agslRes is AgslRenderer.Result.Ok) {
        outBmp.recycle()
        outBmp = agslRes.bitmap
        backendLabel = "AGSL"
      }
    }

    val finalPixels = IntArray(size * size)
    outBmp.getPixels(finalPixels, 0, size, 0, 0, size, size)

    val renderMs = (System.nanoTime() - renderStart) / 1_000_000f
    val totalMs = (System.nanoTime() - totalStart) / 1_000_000f

    return RenderResult(
      bitmap = outBmp,
      layers = AdaptiveLayers(
        composite = outBmp,
        foreground = fgBmp,
        background = bgBmp,
        monochrome = monoBmp,
      ),
      sourcePixels = framedSrc,
      processedPixels = finalPixels,
      width = size,
      height = size,
      swatches = effectiveSwatches,
      pixelInfo = framedPixelInfo,
      subjectInfo = finalSubjectInfo,
      emittedSvg = emittedSvg,
      metrics = PerfMetrics(
        backendUsed = backendLabel,
        proxySize = proxyDim,
        outputSize = size,
        detectMs = detectMs,
        filterMs = filterMs,
        slicMs = slicMs,
        sdfMs = sdfMs,
        scriptMs = scriptMs,
        renderMs = renderMs,
        totalMs = totalMs,
        cacheHit = anyCacheHit,
        agslAvailable = AgslRenderer.isAvailable(),
      ),
      codeError = codeError,
    )
  }

  private fun frameSourcePixels(
    srcPixels: IntArray,
    sw: Int,
    sh: Int,
    outSize: Int,
    effectiveScale: Float,
  ): IntArray {

    val out = IntArray(outSize * outSize)
    val targetBox = outSize * effectiveScale
    val ratio = sw.toFloat() / sh.toFloat()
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
      val sy = ((cy - top) * yScale - 0.5f).coerceIn(0f, (sh - 1).toFloat())
      val y0 = sy.toInt()
      val y1 = min(sh - 1, y0 + 1)
      val fy = sy - y0
      val ify = 1f - fy
      val row0 = y0 * sw
      val row1 = y1 * sw
      val outRow = y * outSize

      for (x in 0 until outSize) {
        val cx = x + 0.5f
        if (cx < left || cx >= right) continue
        val sx = ((cx - left) * xScale - 0.5f).coerceIn(0f, (sw - 1).toFloat())
        val x0 = sx.toInt()
        val x1 = min(sw - 1, x0 + 1)
        val fx = sx - x0
        val ifx = 1f - fx

        val p00 = srcPixels[row0 + x0]
        val p10 = srcPixels[row0 + x1]
        val p01 = srcPixels[row1 + x0]
        val p11 = srcPixels[row1 + x1]

        val w00 = ifx * ify
        val w10 = fx * ify
        val w01 = ifx * fy
        val w11 = fx * fy

        val a = (((p00 ushr 24) and 0xFF) * w00 + ((p10 ushr 24) and 0xFF) * w10 + ((p01 ushr 24) and 0xFF) * w01 + ((p11 ushr 24) and 0xFF) * w11).roundToInt().coerceIn(0, 255)
        if (a == 0) continue
        val r = (((p00 ushr 16) and 0xFF) * w00 + ((p10 ushr 16) and 0xFF) * w10 + ((p01 ushr 16) and 0xFF) * w01 + ((p11 ushr 16) and 0xFF) * w11).roundToInt().coerceIn(0, 255)
        val g = (((p00 ushr 8) and 0xFF) * w00 + ((p10 ushr 8) and 0xFF) * w10 + ((p01 ushr 8) and 0xFF) * w01 + ((p11 ushr 8) and 0xFF) * w11).roundToInt().coerceIn(0, 255)
        val b = ((p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 + (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11).roundToInt().coerceIn(0, 255)
        out[outRow + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
      }
    }
    return out
  }

  private fun resolveTargetPalette(style: StyleConfig): List<Int> {
    if (style.paletteId == BuiltInPalettes.SourceKeep.id) return emptyList()
    if (style.customPalette.isNotEmpty()) return style.customPalette
    return BuiltInPalettes.findById(style.paletteId).colors
  }

  /**
   * Linear O(N) pixel remap using contrast-preserving OKLab palette assignment.
   * Spreads distinct swatches across the target palette, avoids collapsing
   * dominant shapes onto the background plate color, and keeps internal shading
   * relief so icons never turn flat white or solid shadow.
   */
  private fun applyVisualColorRemap(
    src: IntArray,
    edges: FloatArray,
    swatches: List<DetectedSwatch>,
    targetPalette: List<Int>,
    style: StyleConfig,
  ): IntArray {
    val n = src.size
    val out = IntArray(n)
    if (swatches.isEmpty() && targetPalette.isEmpty()) {
      System.arraycopy(src, 0, out, 0, n)
      return out
    }

    val labBuf = FloatArray(3)
    val swCount = swatches.size
    val swL = FloatArray(swCount)
    val swA = FloatArray(swCount)
    val swB = FloatArray(swCount)
    val swLocked = BooleanArray(swCount)
    val swTarget = IntArray(swCount)
    val swTargetL = FloatArray(swCount)
    val swTargetA = FloatArray(swCount)
    val swTargetB = FloatArray(swCount)
    val hasExplicitRemap = BooleanArray(swCount)
    val isManualOverride = BooleanArray(swCount)
    val matchesPlate = BooleanArray(swCount)

    val palCount = targetPalette.size
    val palL = FloatArray(palCount)
    val palA = FloatArray(palCount)
    val palB = FloatArray(palCount)
    var palMinL = 1f
    var palMaxL = 0f
    for (p in 0 until palCount) {
      ColorMath.argbToOklabInto(targetPalette[p], labBuf, 0)
      palL[p] = labBuf[0]
      palA[p] = labBuf[1]
      palB[p] = labBuf[2]
      if (labBuf[0] < palMinL) palMinL = labBuf[0]
      if (labBuf[0] > palMaxL) palMaxL = labBuf[0]
    }

    val hasPlate = !style.transparentBackground
    var plateL = 0f
    var plateA = 0f
    var plateB = 0f
    if (hasPlate) {
      ColorMath.argbToOklabInto(style.backgroundFill or 0xFF000000.toInt(), labBuf, 0)
      plateL = labBuf[0]
      plateA = labBuf[1]
      plateB = labBuf[2]
    }

    // Collect swatch OKLab values and track automatic swatches for balanced mapping.
    val autoIndices = ArrayList<Int>(swCount)
    var iconMinL = 1f
    var iconMaxL = 0f
    for (i in 0 until swCount) {
      val sw = swatches[i]
      ColorMath.argbToOklabInto(sw.sourceColor, labBuf, 0)
      swL[i] = labBuf[0]
      swA[i] = labBuf[1]
      swB[i] = labBuf[2]
      swLocked[i] = sw.locked
      when {
        sw.remappedColor != null -> {
          swTarget[i] = sw.remappedColor
          hasExplicitRemap[i] = true
          isManualOverride[i] = true
        }
        sw.locked || palCount == 0 -> {
          swTarget[i] = sw.sourceColor
          hasExplicitRemap[i] = false
          isManualOverride[i] = sw.locked
        }
        else -> {
          autoIndices.add(i)
          if (swL[i] < iconMinL) iconMinL = swL[i]
          if (swL[i] > iconMaxL) iconMaxL = swL[i]
        }
      }
    }

    // Assign automatic swatches with relative lightness normalization, hue affinity,
    // anti-collapse reuse penalty, and background-plate separation.
    if (autoIndices.isNotEmpty() && palCount > 0) {
      val useReusePenalty = autoIndices.size <= 24
      val ordered = if (useReusePenalty) {
        autoIndices.sortedWith(
          compareByDescending<Int> { swatches[it].coverage }
            .thenByDescending { swatches[it].c }
        )
      } else {
        autoIndices
      }
      val reuseCount = IntArray(palCount)
      val iconSpanL = iconMaxL - iconMinL
      val palSpanL = palMaxL - palMinL
      val canNormalizeL = iconSpanL > 0.10f && palSpanL > 0.10f

      for (swIdx in ordered) {
        val sw = swatches[swIdx]
        val expectedL = if (canNormalizeL) {
          val rel = ((swL[swIdx] - iconMinL) / iconSpanL).coerceIn(0f, 1f)
          val stretched = palMinL + rel * palSpanL
          swL[swIdx] * 0.30f + stretched * 0.70f
        } else {
          swL[swIdx]
        }

        // Strongly prefer assigning the largest/most visible shapes away from the plate color.
        val isMajorShape = sw.coverage >= 0.12f
        val isBrightest = canNormalizeL && (swL[swIdx] >= iconMaxL - 0.04f)

        var bestP = 0
        var bestCost = Float.MAX_VALUE
        for (p in 0 until palCount) {
          val dl = expectedL - palL[p]
          val da = swA[swIdx] - palA[p]
          val db = swB[swIdx] - palB[p]
          var cost = (dl * dl) * 2.2f + (da * da + db * db) * 1.1f

          // Penalize piling multiple distinct swatches onto the same palette color.
          if (useReusePenalty) {
            cost += reuseCount[p] * 0.095f
          }

          if (hasPlate) {
            val pdl = palL[p] - plateL
            val pda = palA[p] - plateA
            val pdb = palB[p] - plateB
            val plateDist2 = pdl * pdl + pda * pda + pdb * pdb
            if (plateDist2 < 0.008f && palCount > 1) {
              // Keep major icon areas clearly readable against the plate color;
              // allow bright highlights only when they aren't the main mass.
              cost += when {
                isMajorShape && !isBrightest -> 0.14f
                isMajorShape -> 0.085f
                !isBrightest -> 0.055f
                else -> 0.015f
              }
            }
          }

          if (cost < bestCost) {
            bestCost = cost
            bestP = p
          }
        }

        reuseCount[bestP]++
        swTarget[swIdx] = targetPalette[bestP]
        hasExplicitRemap[swIdx] = true
      }
    }

    // Cache target OKLab coordinates once outside the inner pixel loop.
    for (i in 0 until swCount) {
      ColorMath.argbToOklabInto(swTarget[i], labBuf, 0)
      swTargetL[i] = labBuf[0]
      swTargetA[i] = labBuf[1]
      swTargetB[i] = labBuf[2]
      if (hasPlate && !isManualOverride[i]) {
        val pdl = swTargetL[i] - plateL
        val pda = swTargetA[i] - plateA
        val pdb = swTargetB[i] - plateB
        matchesPlate[i] = (pdl * pdl + pda * pda + pdb * pdb) < 0.010f
      }
    }

    val snap = style.snapStrength.coerceIn(0f, 1f)
    val preserve = style.preserveEdges
    val reliefScale = 0.55f + (1f - snap) * 0.35f

    // Build O(1) exact lookup map when swatch count is large so unlimited palettes stay O(N).
    val exactSwatchMap = if (swCount > 64) {
      IntIntCountMap(swCount).also { map ->
        for (i in 0 until swCount) {
          map.put(swatches[i].sourceColor, i)
        }
      }
    } else {
      null
    }

    for (i in 0 until n) {
      val px = src[i]
      val a = (px ushr 24) and 0xFF
      if (a < 6) {
        out[i] = 0
        continue
      }
      ColorMath.argbToOklabInto(px, labBuf, 0)
      val pl = labBuf[0]
      val pa = labBuf[1]
      val pb = labBuf[2]

      if (swCount > 0) {
        val swIdx = if (exactSwatchMap != null) {
          val hit = exactSwatchMap.get(px, -1)
          if (hit >= 0) hit else -1
        } else {
          ColorQuantizer.nearestIndexOklab(pl, pa, pb, swL, swA, swB)
        }
        if (swIdx < 0) {
          if (palCount > 0) {
            val bestP = ColorQuantizer.nearestIndexOklab(pl, pa, pb, palL, palA, palB)
            val inv = 1f - snap
            out[i] = ColorMath.oklabToArgb(
              pl * inv + palL[bestP] * snap,
              pa * inv + palA[bestP] * snap,
              pb * inv + palB[bestP] * snap,
              a,
            )
          } else {
            out[i] = px
          }
          continue
        }
        if (swLocked[swIdx]) {
          out[i] = px
          continue
        }
        val edge = if (preserve && i < edges.size) edges[i] else 0f
        if (hasExplicitRemap[swIdx]) {
          if (isManualOverride[swIdx]) {
            val localMix = (snap * (1f - edge * 0.2f)).coerceIn(0f, 1f)
            val mergedRgb = ColorMath.mixArgb(px, swTarget[swIdx], localMix)
            out[i] = (a shl 24) or (mergedRgb and 0x00FFFFFF)
          } else {
            val deltaL = (pl - swL[swIdx]).coerceIn(-0.22f, 0.22f)
            var tL = (swTargetL[swIdx] + deltaL * reliefScale).coerceIn(0.05f, 0.98f)
            // Keep bright regions that share the plate color subtly shaded along edges.
            if (matchesPlate[swIdx]) {
              tL = (tL - 0.045f - edge * 0.16f).coerceIn(0.05f, 0.96f)
            } else if (edge > 0.25f) {
              tL = (tL - (edge - 0.25f) * 0.10f).coerceIn(0.05f, 0.98f)
            }
            val localMix = (snap * (1f - edge * 0.18f)).coerceIn(0f, 1f)
            val inv = 1f - localMix
            val oL = pl * inv + tL * localMix
            val oA = pa * inv + swTargetA[swIdx] * localMix
            val oB = pb * inv + swTargetB[swIdx] * localMix
            out[i] = ColorMath.oklabToArgb(oL, oA, oB, a)
          }
        } else if (palCount > 0) {
          val bestP = ColorQuantizer.nearestIndexOklab(pl, pa, pb, palL, palA, palB)
          val inv = 1f - snap
          out[i] = ColorMath.oklabToArgb(
            pl * inv + palL[bestP] * snap,
            pa * inv + palA[bestP] * snap,
            pb * inv + palB[bestP] * snap,
            a,
          )
        } else {
          out[i] = px
        }
      } else {
        val bestP = ColorQuantizer.nearestIndexOklab(pl, pa, pb, palL, palA, palB)
        val inv = 1f - snap
        out[i] = ColorMath.oklabToArgb(
          pl * inv + palL[bestP] * snap,
          pa * inv + palA[bestP] * snap,
          pb * inv + palB[bestP] * snap,
          a,
        )
      }
    }
    return out
  }

  /**
   * Applies icon shape mask, optional solid background plate, and 1+JFA SDF
   * border (either around the art silhouette or along the outer shape frame).
   */
  private fun composeIcon(
    art: IntArray,
    sdf: FloatArray,
    size: Int,
    style: StyleConfig,
  ): IntArray {
    val out = IntArray(size * size)
    val half = size * 0.5f
    val invHalf = 1f / half
    val aa = 2f / size
    val borderNorm = (style.borderWidthPx / size.toFloat()).coerceIn(0f, 0.22f)
    val borderPx = style.borderWidthPx.coerceIn(0f, size * 0.16f)
    val bColor = style.borderColor or 0xFF000000.toInt()
    val bgColor = style.backgroundFill or 0xFF000000.toInt()
    val transparentBg = style.transparentBackground

    for (y in 0 until size) {
      val ny = (y + 0.5f - half) * invHalf
      val row = y * size
      for (x in 0 until size) {
        val nx = (x + 0.5f - half) * invHalf
        val p = row + x
        val srcPx = art[p]
        val srcA = ((srcPx ushr 24) and 0xFF) / 255f

        val shapeDist = SdfAndShapes.shapeSignedDistance(nx, ny, style.shape, style.cornerRadius)
        val shapeAlpha = ((aa - shapeDist) / (aa * 2f)).coerceIn(0f, 1f)
        if (shapeAlpha <= 0.001f) {
          out[p] = 0
          continue
        }

        var compR: Float
        var compG: Float
        var compB: Float
        var compA: Float

        if (transparentBg) {
          compR = 0f; compG = 0f; compB = 0f; compA = 0f
        } else {
          compR = ((bgColor ushr 16) and 0xFF) / 255f
          compG = ((bgColor ushr 8) and 0xFF) / 255f
          compB = (bgColor and 0xFF) / 255f
          compA = shapeAlpha
        }

        // Optional inner SDF silhouette border right around the artwork contour.
        if (borderPx > 0.5f && style.innerBorder) {
          val d = sdf[p]
          val strokeA = if (d >= -0.5f && d <= borderPx) {
            min(1f, (borderPx - d).coerceIn(0f, 1f))
          } else 0f
          if (strokeA > 0f) {
            val br = ((bColor ushr 16) and 0xFF) / 255f
            val bg = ((bColor ushr 8) and 0xFF) / 255f
            val bb = (bColor and 0xFF) / 255f
            val sa = strokeA * shapeAlpha
            compR = br * sa + compR * (1f - sa)
            compG = bg * sa + compG * (1f - sa)
            compB = bb * sa + compB * (1f - sa)
            compA = max(compA, sa)
          }
        }

        // Blend foreground artwork over background plate.
        if (srcA > 0f) {
          val sr = ((srcPx ushr 16) and 0xFF) / 255f
          val sg = ((srcPx ushr 8) and 0xFF) / 255f
          val sb = (srcPx and 0xFF) / 255f
          val sa = srcA * shapeAlpha
          val outA = sa + compA * (1f - sa)
          if (outA > 0f) {
            compR = (sr * sa + compR * compA * (1f - sa)) / outA
            compG = (sg * sa + compG * compA * (1f - sa)) / outA
            compB = (sb * sa + compB * compA * (1f - sa)) / outA
            compA = outA
          }
        }

        // Outer frame border along the icon shape boundary.
        if (borderNorm > 0.002f && !style.innerBorder) {
          val innerEdge = -borderNorm * 1.4f
          if (shapeDist > innerEdge - aa) {
            val bMix = ((shapeDist - (innerEdge - aa)) / (aa * 2f)).coerceIn(0f, 1f)
            val br = ((bColor ushr 16) and 0xFF) / 255f
            val bg = ((bColor ushr 8) and 0xFF) / 255f
            val bb = (bColor and 0xFF) / 255f
            compR = br * bMix + compR * (1f - bMix)
            compG = bg * bMix + compG * (1f - bMix)
            compB = bb * bMix + compB * (1f - bMix)
            compA = max(compA, bMix * shapeAlpha)
          }
        }

        val ir = (compR.coerceIn(0f, 1f) * 255f).roundToInt()
        val ig = (compG.coerceIn(0f, 1f) * 255f).roundToInt()
        val ib = (compB.coerceIn(0f, 1f) * 255f).roundToInt()
        val ia = (compA.coerceIn(0f, 1f) * 255f).roundToInt()
        out[p] = (ia shl 24) or (ir shl 16) or (ig shl 8) or ib
      }
    }
    return out
  }

  /**
   * Builds a transparent 108dp-equivalent adaptive foreground layer with optional
   * 1+JFA silhouette outline so any launcher mask can crop cleanly outside 66dp.
   */
  private fun buildForegroundLayer(
    art: IntArray,
    sdf: FloatArray,
    size: Int,
    style: StyleConfig,
  ): IntArray {
    val n = size * size
    val out = IntArray(n)
    val borderPx = if (style.innerBorder) style.borderWidthPx.coerceIn(0f, size * 0.14f) else 0f
    val bColor = style.borderColor or 0xFF000000.toInt()
    val br = ((bColor ushr 16) and 0xFF) / 255f
    val bg = ((bColor ushr 8) and 0xFF) / 255f
    val bb = (bColor and 0xFF) / 255f

    for (i in 0 until n) {
      val srcPx = art[i]
      val sa = ((srcPx ushr 24) and 0xFF) / 255f
      var cr = 0f
      var cg = 0f
      var cb = 0f
      var ca = 0f

      if (borderPx > 0.5f) {
        val d = sdf[i]
        if (d >= -0.5f && d <= borderPx) {
          ca = min(1f, (borderPx - d).coerceIn(0f, 1f))
          cr = br
          cg = bg
          cb = bb
        }
      }

      if (sa > 0f) {
        val sr = ((srcPx ushr 16) and 0xFF) / 255f
        val sg = ((srcPx ushr 8) and 0xFF) / 255f
        val sb = (srcPx and 0xFF) / 255f
        val outA = sa + ca * (1f - sa)
        if (outA > 0f) {
          cr = (sr * sa + cr * ca * (1f - sa)) / outA
          cg = (sg * sa + cg * ca * (1f - sa)) / outA
          cb = (sb * sa + cb * ca * (1f - sa)) / outA
          ca = outA
        }
      }

      if (ca > 0.001f) {
        val ir = (cr.coerceIn(0f, 1f) * 255f).roundToInt()
        val ig = (cg.coerceIn(0f, 1f) * 255f).roundToInt()
        val ib = (cb.coerceIn(0f, 1f) * 255f).roundToInt()
        val ia = (ca.coerceIn(0f, 1f) * 255f).roundToInt()
        out[i] = (ia shl 24) or (ir shl 16) or (ig shl 8) or ib
      }
    }
    return out
  }

  /**
   * Builds a full-bleed adaptive background layer so parallax and launcher masks
   * never expose clipped corners.
   */
  private fun buildBackgroundLayer(size: Int, style: StyleConfig): IntArray {
    val n = size * size
    if (style.transparentBackground) return IntArray(n)
    val fill = style.backgroundFill or 0xFF000000.toInt()
    return IntArray(n) { fill }
  }

  /**
   * Builds a single-ink Android 13+ Material You monochrome layer using alpha
   * density and Sobel edges so intricate icons remain legible when themed.
   */
  private fun buildMonochromeLayer(fg: IntArray, edges: FloatArray, size: Int): IntArray {
    val n = size * size
    val out = IntArray(n)
    for (i in 0 until n) {
      val px = fg[i]
      val a = ((px ushr 24) and 0xFF) / 255f
      if (a < 0.08f) continue
      val lum = ColorMath.relativeLuminance(px)
      val edge = if (i < edges.size) edges[i] else 0f
      // Keep outer silhouette solid and carve subtle edge detail so crests stay readable.
      val monoA = ((a * (0.45f + (1f - lum) * 0.45f)) + edge * 0.4f).coerceIn(0f, 1f)
      val ia = (monoA * 255f).roundToInt()
      if (ia > 8) {
        out[i] = (ia shl 24) or 0x00F1F1F3
      }
    }
    return out
  }
}
