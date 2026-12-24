package com.example.engine

import com.example.model.CodeError
import com.example.model.DetectedSwatch
import com.example.model.PixelGridInfo
import com.example.model.SubjectContrastInfo
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Function
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.NativeObject
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Sandboxed offline ES6 JavaScript runtime powered by Mozilla Rhino (interpreted mode).
 * Exposes Canvas 2D (`ctx`), pixel/analysis buffers (`pixels`), OKLab/contrast helpers (`color`),
 * vector SVG emission (`svg`), center-subject info (`subject`), pixel grid info (`pixelInfo`),
 * and app metadata (`app`) with no access to Java classes, filesystem, or network.
 */
object JavaScriptSandbox {
  const val MAX_SOURCE_CHARS = 64_000
  private const val MAX_INSTRUCTIONS = 18_000_000L
  private const val MAX_DURATION_MS = 2_000L
  private const val MAX_LOGS = 32
  private const val INSTRUCTION_STEP = 10_000
  private const val MAX_STACK_DEPTH = 256

  data class AppMeta(
    val name: String,
    val packageName: String,
    val componentName: String,
    val isAdaptive: Boolean,
  )

  sealed class RunResult {
    data class Ok(
      val pixels: IntArray,
      val emittedSvg: String?,
      val elapsedMs: Float,
      val logs: List<String>,
    ) : RunResult()

    data class Err(val error: CodeError) : RunResult()
  }

  private class TimeoutError(message: String) : Error(message)

  private class SandboxContext(
    factory: ContextFactory,
    val deadlineNanos: Long,
    val isCancelled: () -> Boolean,
  ) : Context(factory) {
    var totalInstructions: Long = 0L
  }

  private class SandboxContextFactory(
    private val deadlineNanos: Long,
    private val isCancelled: () -> Boolean,
  ) : ContextFactory() {
    override fun makeContext(): Context = SandboxContext(this, deadlineNanos, isCancelled)

    override fun observeInstructionCount(cx: Context, instructionCount: Int) {
      val sbx = cx as? SandboxContext ?: return
      sbx.totalInstructions += instructionCount
      if (sbx.isCancelled()) {
        throw TimeoutError("Script cancelled.")
      }
      if (sbx.totalInstructions > MAX_INSTRUCTIONS) {
        throw TimeoutError("Script stopped after exceeding the instruction limit. Check for long or infinite loops.")
      }
      if (System.nanoTime() > sbx.deadlineNanos) {
        throw TimeoutError("Script timed out after ${MAX_DURATION_MS} ms. Simplify loops or per-pixel work.")
      }
    }
  }

  fun execute(
    source: String,
    srcPixels: IntArray,
    width: Int,
    height: Int,
    edges: FloatArray,
    sdf: FloatArray,
    palette: IntArray,
    swatches: List<DetectedSwatch>,
    pixelInfo: PixelGridInfo,
    subjectInfo: SubjectContrastInfo,
    subjectMask: BooleanArray,
    plateColor: Int,
    transparentBackground: Boolean,
    appMeta: AppMeta,
    isCancelled: () -> Boolean = { false },
  ): RunResult {
    if (source.isBlank()) {
      return RunResult.Err(CodeError(1, "Script is empty. Write a render(api) function or load a preset."))
    }
    if (source.length > MAX_SOURCE_CHARS) {
      return RunResult.Err(CodeError(null, "Script exceeds ${MAX_SOURCE_CHARS / 1000} KB limit."))
    }

    val startNanos = System.nanoTime()
    val deadlineNanos = startNanos + MAX_DURATION_MS * 1_000_000L
    val n = width * height
    val outPixels = IntArray(n)
    System.arraycopy(srcPixels, 0, outPixels, 0, n.coerceAtMost(srcPixels.size))

    val canvas = JsCanvas2D(width, height, srcPixels, outPixels)
    val svgBuilder = JsSvgBuilder(canvas)
    val logs = ArrayList<String>(8)
    var canvasOrPixelsTouched = false

    val paletteHex = Array(palette.size) { i -> ColorMath.toHexRgb(palette[i]) }
    val paletteCount = palette.size
    val palLabL = FloatArray(paletteCount)
    val palLabA = FloatArray(paletteCount)
    val palLabB = FloatArray(paletteCount)
    val scratchLab = FloatArray(3)
    for (i in 0 until paletteCount) {
      ColorMath.argbToOklabInto(palette[i], scratchLab, 0)
      palLabL[i] = scratchLab[0]
      palLabA[i] = scratchLab[1]
      palLabB[i] = scratchLab[2]
    }
    val hexCache = HashMap<Int, String>(256)
    fun cachedHex(argb: Int): String {
      val rgb = argb and 0xFFFFFF
      return hexCache.getOrPut(rgb) { ColorMath.toHexRgb(rgb) }
    }

    val factory = SandboxContextFactory(deadlineNanos, isCancelled)
    val cx = factory.enterContext()
    try {
      // Interpreted mode is required on Android ART (no dynamic JVM classloading).
      cx.optimizationLevel = -1
      cx.languageVersion = Context.VERSION_ES6
      cx.instructionObserverThreshold = INSTRUCTION_STEP
      cx.maximumInterpreterStackDepth = MAX_STACK_DEPTH
      cx.setClassShutter(ClassShutter { false })
      cx.wrapFactory.isJavaPrimitiveWrap = false

      val scope = cx.initSafeStandardObjects()

      // Globals & metadata
      ScriptableObject.putProperty(scope, "width", width)
      ScriptableObject.putProperty(scope, "height", height)
      ScriptableObject.putProperty(scope, "plateColor", if (transparentBackground) "transparent" else ColorMath.toHexRgb(plateColor))
      ScriptableObject.putProperty(scope, "transparentBackground", transparentBackground)

      val paletteArr = cx.newArray(scope, Array<Any>(paletteHex.size) { paletteHex[it] })
      ScriptableObject.putProperty(scope, "palette", paletteArr)

      val swatchObjs = Array<Any>(swatches.size) { i ->
        val sw = swatches[i]
        NativeObject().apply {
          put("hex", this, ColorMath.toHexRgb(sw.effectiveColor))
          put("sourceHex", this, ColorMath.toHexRgb(sw.sourceColor))
          put("coverage", this, sw.coverage.toDouble())
          put("l", this, sw.l.toDouble())
          put("c", this, sw.c.toDouble())
          put("h", this, sw.h.toDouble())
          put("locked", this, sw.locked)
        }
      }
      ScriptableObject.putProperty(scope, "swatches", cx.newArray(scope, swatchObjs))

      val appObj = NativeObject().apply {
        put("name", this, appMeta.name)
        put("packageName", this, appMeta.packageName)
        put("componentName", this, appMeta.componentName)
        put("isAdaptive", this, appMeta.isAdaptive)
      }
      ScriptableObject.putProperty(scope, "app", appObj)

      val pixelInfoObj = NativeObject().apply {
        put("isPixelArt", this, pixelInfo.isPixelArt)
        put("blockWidth", this, pixelInfo.blockWidth)
        put("blockHeight", this, pixelInfo.blockHeight)
        put("gridWidth", this, pixelInfo.gridWidth)
        put("gridHeight", this, pixelInfo.gridHeight)
        put("uniqueOpaqueColors", this, pixelInfo.uniqueOpaqueColors)
        put("confidence", this, pixelInfo.confidence.toDouble())
      }
      ScriptableObject.putProperty(scope, "pixelInfo", pixelInfoObj)

      val subjectObj = NativeObject().apply {
        put("hasSubject", this, subjectInfo.hasSubject)
        put("color", this, if (subjectInfo.hasSubject) ColorMath.toHexRgb(subjectInfo.subjectColor) else "#000000")
        put("adjacentColor", this, ColorMath.toHexRgb(subjectInfo.adjacentColor))
        put("plateColor", this, if (transparentBackground) "transparent" else ColorMath.toHexRgb(plateColor))
        put("deltaLAdjacent", this, subjectInfo.deltaLAdjacent.toDouble())
        put("deltaEAdjacent", this, subjectInfo.deltaEAdjacent.toDouble())
        put("deltaLPlate", this, subjectInfo.deltaLPlate.toDouble())
        put("deltaEPlate", this, subjectInfo.deltaEPlate.toDouble())
      }
      ScriptableObject.putProperty(scope, "subject", subjectObj)

      // console.log
      val consoleObj = NativeObject().apply {
        defFn(this, "log") { _, args ->
          if (logs.size < MAX_LOGS) {
            logs.add(args.joinToString(" ") { Context.toString(it) })
          }
          Undefined.instance
        }
      }
      ScriptableObject.putProperty(scope, "console", consoleObj)

      // Canvas 2D (`ctx`) — pure-Kotlin functions, no Java object exposure.
      val ctxObj = object : NativeObject() {
        var fillHex = "#FFFFFF"
        var strokeHex = "#8C4A68"
        var strokeW = 2.0
        var alphaVal = 1.0
      }
      ScriptableObject.putProperty(ctxObj, "fillStyle", ctxObj.fillHex)
      ScriptableObject.putProperty(ctxObj, "strokeStyle", ctxObj.strokeHex)
      ScriptableObject.putProperty(ctxObj, "lineWidth", ctxObj.strokeW)
      ScriptableObject.putProperty(ctxObj, "globalAlpha", ctxObj.alphaVal)

      fun syncCtxState() {
        val fs = ScriptableObject.getProperty(ctxObj, "fillStyle")
        val ss = ScriptableObject.getProperty(ctxObj, "strokeStyle")
        val lw = ScriptableObject.getProperty(ctxObj, "lineWidth")
        val ga = ScriptableObject.getProperty(ctxObj, "globalAlpha")
        parseJsColor(fs)?.let { canvas.setFillColor(it) }
        parseJsColor(ss)?.let { canvas.setStrokeColor(it) }
        canvas.setLineWidth(toFloat(lw, 2f))
        canvas.setGlobalAlpha(toFloat(ga, 1f))
      }

      defFn(ctxObj, "clear") { _, args ->
        canvasOrPixelsTouched = true
        val c = if (args.isNotEmpty()) parseJsColor(args[0]) else 0
        canvas.clear(c)
        Undefined.instance
      }
      defFn(ctxObj, "save") { _, _ -> canvas.save(); Undefined.instance }
      defFn(ctxObj, "restore") { _, _ -> canvas.restore(); Undefined.instance }
      defFn(ctxObj, "translate") { _, args ->
        canvas.translate(toFloat(args.getOrNull(0)), toFloat(args.getOrNull(1)))
        Undefined.instance
      }
      defFn(ctxObj, "scale") { _, args ->
        canvas.scale(toFloat(args.getOrNull(0), 1f), toFloat(args.getOrNull(1), toFloat(args.getOrNull(0), 1f)))
        Undefined.instance
      }
      defFn(ctxObj, "rotate") { _, args ->
        canvas.rotate(toFloat(args.getOrNull(0)))
        Undefined.instance
      }
      defFn(ctxObj, "drawSource") { _, args ->
        canvasOrPixelsTouched = true
        syncCtxState()
        canvas.drawSource(toFloat(args.getOrNull(0), 1f), toFloat(args.getOrNull(1), 1f))
        Undefined.instance
      }
      defFn(ctxObj, "fillRect") { _, args ->
        canvasOrPixelsTouched = true
        syncCtxState()
        canvas.fillRect(toFloat(args.getOrNull(0)), toFloat(args.getOrNull(1)), toFloat(args.getOrNull(2)), toFloat(args.getOrNull(3)))
        Undefined.instance
      }
      defFn(ctxObj, "fillRoundRect") { _, args ->
        canvasOrPixelsTouched = true
        syncCtxState()
        canvas.fillRoundRect(
          toFloat(args.getOrNull(0)),
          toFloat(args.getOrNull(1)),
          toFloat(args.getOrNull(2)),
          toFloat(args.getOrNull(3)),
          toFloat(args.getOrNull(4)),
        )
        Undefined.instance
      }
      defFn(ctxObj, "strokeRoundRect") { _, args ->
        canvasOrPixelsTouched = true
        syncCtxState()
        canvas.strokeRoundRect(
          toFloat(args.getOrNull(0)),
          toFloat(args.getOrNull(1)),
          toFloat(args.getOrNull(2)),
          toFloat(args.getOrNull(3)),
          toFloat(args.getOrNull(4)),
        )
        Undefined.instance
      }
      defFn(ctxObj, "fillCircle") { _, args ->
        canvasOrPixelsTouched = true
        syncCtxState()
        canvas.fillCircle(toFloat(args.getOrNull(0)), toFloat(args.getOrNull(1)), toFloat(args.getOrNull(2)))
        Undefined.instance
      }
      defFn(ctxObj, "strokeCircle") { _, args ->
        canvasOrPixelsTouched = true
        syncCtxState()
        canvas.strokeCircle(toFloat(args.getOrNull(0)), toFloat(args.getOrNull(1)), toFloat(args.getOrNull(2)))
        Undefined.instance
      }
      defFn(ctxObj, "fillEllipse") { _, args ->
        canvasOrPixelsTouched = true
        syncCtxState()
        canvas.fillEllipse(toFloat(args.getOrNull(0)), toFloat(args.getOrNull(1)), toFloat(args.getOrNull(2)), toFloat(args.getOrNull(3)))
        Undefined.instance
      }
      defFn(ctxObj, "drawLine") { _, args ->
        canvasOrPixelsTouched = true
        syncCtxState()
        canvas.drawLine(toFloat(args.getOrNull(0)), toFloat(args.getOrNull(1)), toFloat(args.getOrNull(2)), toFloat(args.getOrNull(3)))
        Undefined.instance
      }
      defFn(ctxObj, "fillLinearGradient") { _, args ->
        canvasOrPixelsTouched = true
        syncCtxState()
        val c1 = parseJsColor(args.getOrNull(4)) ?: 0xFFF7A8C8.toInt()
        val c2 = parseJsColor(args.getOrNull(5)) ?: 0xFFBCE4F7.toInt()
        canvas.fillLinearGradient(toFloat(args.getOrNull(0)), toFloat(args.getOrNull(1)), toFloat(args.getOrNull(2)), toFloat(args.getOrNull(3)), c1, c2)
        Undefined.instance
      }
      defFn(ctxObj, "fillRadialGradient") { _, args ->
        canvasOrPixelsTouched = true
        syncCtxState()
        val c1 = parseJsColor(args.getOrNull(3)) ?: 0xFFFFF8FA.toInt()
        val c2 = parseJsColor(args.getOrNull(4)) ?: 0xFF8C4A68.toInt()
        canvas.fillRadialGradient(toFloat(args.getOrNull(0)), toFloat(args.getOrNull(1)), toFloat(args.getOrNull(2)), c1, c2)
        Undefined.instance
      }
      defFn(ctxObj, "beginPath") { _, _ -> canvas.beginPath(); Undefined.instance }
      defFn(ctxObj, "moveTo") { _, args -> canvas.moveTo(toFloat(args.getOrNull(0)), toFloat(args.getOrNull(1))); Undefined.instance }
      defFn(ctxObj, "lineTo") { _, args -> canvas.lineTo(toFloat(args.getOrNull(0)), toFloat(args.getOrNull(1))); Undefined.instance }
      defFn(ctxObj, "quadraticCurveTo") { _, args ->
        canvas.quadraticCurveTo(toFloat(args.getOrNull(0)), toFloat(args.getOrNull(1)), toFloat(args.getOrNull(2)), toFloat(args.getOrNull(3)))
        Undefined.instance
      }
      defFn(ctxObj, "bezierCurveTo") { _, args ->
        canvas.bezierCurveTo(
          toFloat(args.getOrNull(0)),
          toFloat(args.getOrNull(1)),
          toFloat(args.getOrNull(2)),
          toFloat(args.getOrNull(3)),
          toFloat(args.getOrNull(4)),
          toFloat(args.getOrNull(5)),
        )
        Undefined.instance
      }
      defFn(ctxObj, "arc") { _, args ->
        canvas.arc(
          toFloat(args.getOrNull(0)),
          toFloat(args.getOrNull(1)),
          toFloat(args.getOrNull(2)),
          toFloat(args.getOrNull(3)),
          toFloat(args.getOrNull(4)),
        )
        Undefined.instance
      }
      defFn(ctxObj, "closePath") { _, _ -> canvas.closePath(); Undefined.instance }
      defFn(ctxObj, "fill") { _, _ -> canvasOrPixelsTouched = true; syncCtxState(); canvas.fillPath(); Undefined.instance }
      defFn(ctxObj, "stroke") { _, _ -> canvasOrPixelsTouched = true; syncCtxState(); canvas.strokePath(); Undefined.instance }
      defFn(ctxObj, "fillPath") { _, _ -> canvasOrPixelsTouched = true; syncCtxState(); canvas.fillPath(); Undefined.instance }
      defFn(ctxObj, "strokePath") { _, _ -> canvasOrPixelsTouched = true; syncCtxState(); canvas.strokePath(); Undefined.instance }
      defFn(ctxObj, "fillPolygon") { _, args ->
        canvasOrPixelsTouched = true
        syncCtxState()
        canvas.fillPolygon(parsePointList(args.getOrNull(0)))
        Undefined.instance
      }
      defFn(ctxObj, "strokePolygon") { _, args ->
        canvasOrPixelsTouched = true
        syncCtxState()
        canvas.strokePolygon(parsePointList(args.getOrNull(0)))
        Undefined.instance
      }
      defFn(ctxObj, "drawText") { _, args ->
        canvasOrPixelsTouched = true
        syncCtxState()
        val text = args.getOrNull(0)?.let { Context.toString(it) }.orEmpty()
        canvas.drawText(text, toFloat(args.getOrNull(1)), toFloat(args.getOrNull(2)), toFloat(args.getOrNull(3), 6f))
        Undefined.instance
      }
      ScriptableObject.putProperty(scope, "ctx", ctxObj)

      // OKLab & contrast helpers (`color`)
      val colorObj = NativeObject()
      defFn(colorObj, "ensureContrast") { _, args ->
        val fg = parseJsColor(args.getOrNull(0)) ?: 0xFFFFFFFF.toInt()
        val bg = parseJsColor(args.getOrNull(1)) ?: 0xFF000000.toInt()
        val minGap = toFloat(args.getOrNull(2), 0.28f)
        cachedHex(SubjectAnalyzer.ensureOklabContrast(fg, bg, minGap))
      }
      defFn(colorObj, "deltaL") { _, args ->
        val c1 = parseJsColor(args.getOrNull(0)) ?: 0xFF000000.toInt()
        val c2 = parseJsColor(args.getOrNull(1)) ?: 0xFF000000.toInt()
        val l1 = ColorMath.argbToOklab(c1)[0]
        val l2 = ColorMath.argbToOklab(c2)[0]
        abs(l1 - l2).toDouble()
      }
      defFn(colorObj, "deltaE") { _, args ->
        val c1 = parseJsColor(args.getOrNull(0)) ?: 0xFF000000.toInt()
        val c2 = parseJsColor(args.getOrNull(1)) ?: 0xFF000000.toInt()
        ColorMath.ciede2000Argb(c1, c2)
      }
      defFn(colorObj, "contrastRatio") { _, args ->
        val c1 = parseJsColor(args.getOrNull(0)) ?: 0xFFFFFFFF.toInt()
        val c2 = parseJsColor(args.getOrNull(1)) ?: 0xFF000000.toInt()
        SubjectAnalyzer.wcagContrastRatio(c1, c2).toDouble()
      }
      defFn(colorObj, "nearestPalette") { _, args ->
        val c = parseJsColor(args.getOrNull(0)) ?: return@defFn "#000000"
        if (paletteCount == 0) return@defFn cachedHex(c)
        ColorMath.argbToOklabInto(c, scratchLab, 0)
        val best = ColorQuantizer.nearestIndexOklab(scratchLab[0], scratchLab[1], scratchLab[2], palLabL, palLabA, palLabB)
        paletteHex[best]
      }
      defFn(colorObj, "shiftLightness") { _, args ->
        val c = parseJsColor(args.getOrNull(0)) ?: return@defFn "#000000"
        val delta = toFloat(args.getOrNull(1), 0f)
        ColorMath.argbToOklabInto(c, scratchLab, 0)
        cachedHex(ColorMath.oklabToArgb((scratchLab[0] + delta).coerceIn(0.02f, 0.99f), scratchLab[1], scratchLab[2], 255))
      }
      defFn(colorObj, "mix") { _, args ->
        val c1 = parseJsColor(args.getOrNull(0)) ?: 0xFF000000.toInt()
        val c2 = parseJsColor(args.getOrNull(1)) ?: 0xFFFFFFFF.toInt()
        val t = toFloat(args.getOrNull(2), 0.5f)
        cachedHex(ColorMath.mixArgb(c1, c2, t))
      }
      defFn(colorObj, "toOklab") { callCx, args ->
        val c = parseJsColor(args.getOrNull(0)) ?: 0xFF000000.toInt()
        val lab = ColorMath.argbToOklab(c)
        callCx.newArray(scope, arrayOf<Any>(lab[0].toDouble(), lab[1].toDouble(), lab[2].toDouble()))
      }
      defFn(colorObj, "toOklch") { callCx, args ->
        val c = parseJsColor(args.getOrNull(0)) ?: 0xFF000000.toInt()
        val lch = ColorMath.argbToOklch(c)
        callCx.newArray(scope, arrayOf<Any>(lch[0].toDouble(), lch[1].toDouble(), lch[2].toDouble()))
      }
      defFn(colorObj, "fromOklab") { _, args ->
        cachedHex(ColorMath.oklabToArgb(toFloat(args.getOrNull(0)), toFloat(args.getOrNull(1)), toFloat(args.getOrNull(2)), 255))
      }
      defFn(colorObj, "fromOklch") { _, args ->
        cachedHex(ColorMath.oklchToArgb(toFloat(args.getOrNull(0)), toFloat(args.getOrNull(1)), toFloat(args.getOrNull(2)), 255))
      }
      defFn(colorObj, "luminance") { _, args ->
        val c = parseJsColor(args.getOrNull(0)) ?: 0xFF000000.toInt()
        ColorMath.relativeLuminance(c).toDouble()
      }
      defFn(colorObj, "hex") { _, args ->
        val r = toFloat(args.getOrNull(0)).roundToInt().coerceIn(0, 255)
        val g = toFloat(args.getOrNull(1)).roundToInt().coerceIn(0, 255)
        val b = toFloat(args.getOrNull(2)).roundToInt().coerceIn(0, 255)
        cachedHex((0xFF shl 24) or (r shl 16) or (g shl 8) or b)
      }
      ScriptableObject.putProperty(scope, "color", colorObj)

      // Pixel buffer API (`pixels`)
      val pixelsObj = NativeObject()
      defFn(pixelsObj, "getHex") { _, args ->
        val x = toFloat(args.getOrNull(0)).toInt().coerceIn(0, width - 1)
        val y = toFloat(args.getOrNull(1)).toInt().coerceIn(0, height - 1)
        cachedHex(srcPixels[y * width + x])
      }
      defFn(pixelsObj, "setHex") { _, args ->
        canvasOrPixelsTouched = true
        val x = toFloat(args.getOrNull(0)).toInt()
        val y = toFloat(args.getOrNull(1)).toInt()
        if (x in 0 until width && y in 0 until height) {
          val argb = parseJsColor(args.getOrNull(2)) ?: 0
          val a = if (args.size >= 4) toFloat(args[3], 255f).roundToInt().coerceIn(0, 255) else ((argb ushr 24) and 0xFF)
          outPixels[y * width + x] = if (a == 0) 0 else (a shl 24) or (argb and 0x00FFFFFF)
        }
        Undefined.instance
      }
      defFn(pixelsObj, "getRGBA") { callCx, args ->
        val x = toFloat(args.getOrNull(0)).toInt().coerceIn(0, width - 1)
        val y = toFloat(args.getOrNull(1)).toInt().coerceIn(0, height - 1)
        val px = srcPixels[y * width + x]
        callCx.newArray(
          scope,
          arrayOf<Any>(
            ((px ushr 16) and 0xFF).toDouble(),
            ((px ushr 8) and 0xFF).toDouble(),
            (px and 0xFF).toDouble(),
            ((px ushr 24) and 0xFF).toDouble(),
          ),
        )
      }
      defFn(pixelsObj, "setRGBA") { _, args ->
        canvasOrPixelsTouched = true
        val x = toFloat(args.getOrNull(0)).toInt()
        val y = toFloat(args.getOrNull(1)).toInt()
        if (x in 0 until width && y in 0 until height) {
          val r = toFloat(args.getOrNull(2)).roundToInt().coerceIn(0, 255)
          val g = toFloat(args.getOrNull(3)).roundToInt().coerceIn(0, 255)
          val b = toFloat(args.getOrNull(4)).roundToInt().coerceIn(0, 255)
          val a = toFloat(args.getOrNull(5), 255f).roundToInt().coerceIn(0, 255)
          outPixels[y * width + x] = if (a == 0) 0 else (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        Undefined.instance
      }
      defFn(pixelsObj, "edgeAt") { _, args ->
        val x = toFloat(args.getOrNull(0)).toInt().coerceIn(0, width - 1)
        val y = toFloat(args.getOrNull(1)).toInt().coerceIn(0, height - 1)
        val idx = y * width + x
        (if (idx < edges.size) edges[idx] else 0f).toDouble()
      }
      defFn(pixelsObj, "sdfAt") { _, args ->
        val x = toFloat(args.getOrNull(0)).toInt().coerceIn(0, width - 1)
        val y = toFloat(args.getOrNull(1)).toInt().coerceIn(0, height - 1)
        val idx = y * width + x
        (if (idx < sdf.size) sdf[idx] else 0f).toDouble()
      }
      defFn(pixelsObj, "isSubject") { _, args ->
        val x = toFloat(args.getOrNull(0)).toInt().coerceIn(0, width - 1)
        val y = toFloat(args.getOrNull(1)).toInt().coerceIn(0, height - 1)
        val idx = y * width + x
        idx < subjectMask.size && subjectMask[idx]
      }
      defFn(pixelsObj, "fillFromSource") { _, _ ->
        canvasOrPixelsTouched = true
        System.arraycopy(srcPixels, 0, outPixels, 0, n.coerceAtMost(srcPixels.size))
        Undefined.instance
      }
      defFn(pixelsObj, "map") { callCx, args ->
        val fn = args.getOrNull(0) as? Function
          ?: throw Context.reportRuntimeError("pixels.map(fn) expects a callback function.")
        canvasOrPixelsTouched = true
        val invW = 1.0 / (width - 1).coerceAtLeast(1)
        val invH = 1.0 / (height - 1).coerceAtLeast(1)
        // Reuse meta + args arrays to avoid 65k+ heap allocations on 256x256 icons.
        val metaObj = NativeObject()
        val callArgs = arrayOfNulls<Any>(5)
        callArgs[4] = metaObj
        val sbx = callCx as? SandboxContext
        for (y in 0 until height) {
          val row = y * width
          val v = y * invH
          if (isCancelled() || System.nanoTime() > deadlineNanos) {
            throw TimeoutError("Script timed out during pixels.map().")
          }
          for (x in 0 until width) {
            val idx = row + x
            val px = srcPixels[idx]
            val a = (px ushr 24) and 0xFF
            val hex = if (a == 0) "#000000" else cachedHex(px)
            metaObj.put("edge", metaObj, (if (idx < edges.size) edges[idx] else 0f).toDouble())
            metaObj.put("sdf", metaObj, (if (idx < sdf.size) sdf[idx] else 0f).toDouble())
            metaObj.put("u", metaObj, x * invW)
            metaObj.put("v", metaObj, v)
            metaObj.put("isSubject", metaObj, idx < subjectMask.size && subjectMask[idx])
            callArgs[0] = hex
            callArgs[1] = x.toDouble()
            callArgs[2] = y.toDouble()
            callArgs[3] = a.toDouble()
            if (sbx != null) sbx.totalInstructions += 1L
            val res = fn.call(callCx, scope, pixelsObj, callArgs)
            if (res == null || res === Undefined.instance) {
              outPixels[idx] = 0
            } else {
              val mapped = parseJsColor(res)
              if (mapped == null) {
                outPixels[idx] = 0
              } else {
                val outA = if (res is String && res.trim().removePrefix("#").length == 8) {
                  (mapped ushr 24) and 0xFF
                } else {
                  a
                }
                outPixels[idx] = if (outA == 0) 0 else (outA shl 24) or (mapped and 0x00FFFFFF)
              }
            }
          }
        }
        Undefined.instance
      }
      ScriptableObject.putProperty(scope, "pixels", pixelsObj)

      // Vector SVG emitter (`svg`)
      val svgObj = NativeObject()
      defFn(svgObj, "clear") { _, _ -> svgBuilder.clear(); Undefined.instance }
      defFn(svgObj, "rect") { _, args ->
        svgBuilder.addRect(
          x = toFloat(args.getOrNull(0)),
          y = toFloat(args.getOrNull(1)),
          w = toFloat(args.getOrNull(2)),
          h = toFloat(args.getOrNull(3)),
          fill = asNullableString(args.getOrNull(4)),
          stroke = asNullableString(args.getOrNull(5)),
          sw = toFloat(args.getOrNull(6), 2f),
          rx = toFloat(args.getOrNull(7), 0f),
        )
        Undefined.instance
      }
      defFn(svgObj, "circle") { _, args ->
        svgBuilder.addCircle(
          cx = toFloat(args.getOrNull(0)),
          cy = toFloat(args.getOrNull(1)),
          r = toFloat(args.getOrNull(2)),
          fill = asNullableString(args.getOrNull(3)),
          stroke = asNullableString(args.getOrNull(4)),
          sw = toFloat(args.getOrNull(5), 2f),
        )
        Undefined.instance
      }
      defFn(svgObj, "ellipse") { _, args ->
        svgBuilder.addEllipse(
          cx = toFloat(args.getOrNull(0)),
          cy = toFloat(args.getOrNull(1)),
          rx = toFloat(args.getOrNull(2)),
          ry = toFloat(args.getOrNull(3)),
          fill = asNullableString(args.getOrNull(4)),
          stroke = asNullableString(args.getOrNull(5)),
          sw = toFloat(args.getOrNull(6), 2f),
        )
        Undefined.instance
      }
      defFn(svgObj, "line") { _, args ->
        svgBuilder.addLine(
          x1 = toFloat(args.getOrNull(0)),
          y1 = toFloat(args.getOrNull(1)),
          x2 = toFloat(args.getOrNull(2)),
          y2 = toFloat(args.getOrNull(3)),
          stroke = asNullableString(args.getOrNull(4)) ?: "#8C4A68",
          sw = toFloat(args.getOrNull(5), 2f),
        )
        Undefined.instance
      }
      defFn(svgObj, "polygon") { _, args ->
        svgBuilder.addPolygon(
          pts = parsePointList(args.getOrNull(0)),
          fill = asNullableString(args.getOrNull(1)),
          stroke = asNullableString(args.getOrNull(2)),
          sw = toFloat(args.getOrNull(3), 2f),
        )
        Undefined.instance
      }
      defFn(svgObj, "path") { _, args ->
        svgBuilder.addPath(
          d = asNullableString(args.getOrNull(0)).orEmpty(),
          fill = asNullableString(args.getOrNull(1)),
          stroke = asNullableString(args.getOrNull(2)),
          sw = toFloat(args.getOrNull(3), 2f),
        )
        Undefined.instance
      }
      defFn(svgObj, "toString") { _, _ -> svgBuilder.toSvgXml() }
      ScriptableObject.putProperty(scope, "svg", svgObj)

      // Execute user script source.
      cx.evaluateString(scope, source, "icon_script.js", 1, null)

      // If render(api) is defined, invoke it with bundled API references.
      val renderFn = ScriptableObject.getProperty(scope, "render")
      if (renderFn is Function) {
        val apiObj = NativeObject().apply {
          put("ctx", this, ctxObj)
          put("pixels", this, pixelsObj)
          put("color", this, colorObj)
          put("svg", this, svgObj)
          put("subject", this, subjectObj)
          put("pixelInfo", this, pixelInfoObj)
          put("app", this, appObj)
          put("palette", this, paletteArr)
          put("swatches", this, ScriptableObject.getProperty(scope, "swatches"))
          put("plateColor", this, ScriptableObject.getProperty(scope, "plateColor"))
          put("transparentBackground", this, transparentBackground)
          put("width", this, width)
          put("height", this, height)
        }
        renderFn.call(cx, scope, scope, arrayOf(apiObj))
      }

      val emittedSvg: String?
      if (!svgBuilder.isEmpty) {
        if (!canvasOrPixelsTouched) {
          outPixels.fill(0)
        }
        svgBuilder.renderToCanvas()
        emittedSvg = svgBuilder.toSvgXml()
      } else {
        emittedSvg = null
      }

      val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000f
      return RunResult.Ok(
        pixels = outPixels,
        emittedSvg = emittedSvg,
        elapsedMs = elapsedMs,
        logs = logs,
      )
    } catch (e: TimeoutError) {
      return RunResult.Err(CodeError(null, e.message ?: "Script execution stopped."))
    } catch (e: RhinoException) {
      val line = e.lineNumber().takeIf { it > 0 }
      val cleanMsg = e.details()?.takeIf { it.isNotBlank() } ?: e.message ?: "JavaScript error."
      return RunResult.Err(CodeError(line, cleanMsg))
    } catch (e: StackOverflowError) {
      return RunResult.Err(CodeError(null, "Script exceeded recursion depth limit."))
    } catch (e: Throwable) {
      val top = e.stackTrace.firstOrNull()?.let { " (${it.className.substringAfterLast('.')}:${it.lineNumber})" }.orEmpty()
      val msg = e.message?.takeIf { it.isNotBlank() } ?: "${e.javaClass.simpleName}$top"
      return RunResult.Err(CodeError(null, msg))
    } finally {
      Context.exit()
    }
  }

  private fun defFn(
    target: ScriptableObject,
    name: String,
    body: (Context, Array<out Any?>) -> Any?,
  ) {
    val fn = object : BaseFunction() {
      override fun call(
        cx: Context,
        scope: Scriptable,
        thisObj: Scriptable?,
        args: Array<out Any?>,
      ): Any? = body(cx, args)

      override fun getFunctionName(): String = name
    }
    ScriptableObject.putProperty(target, name, fn)
  }

  private fun toFloat(value: Any?, defaultValue: Float = 0f): Float {
    if (value == null || value === Undefined.instance) return defaultValue
    val d = when (value) {
      is Number -> value.toDouble()
      is Boolean -> if (value) 1.0 else 0.0
      else -> Context.toNumber(value)
    }
    return if (d.isFinite()) d.toFloat() else defaultValue
  }

  private fun asNullableString(value: Any?): String? {
    if (value == null || value === Undefined.instance) return null
    val s = Context.toString(value).trim()
    return if (s.isEmpty() || s == "null" || s == "undefined") null else s
  }

  private fun parseJsColor(value: Any?): Int? {
    if (value == null || value === Undefined.instance) return null
    val raw = Context.toString(value).trim()
    if (raw.isEmpty() || raw.equals("none", true) || raw.equals("transparent", true) || raw.equals("null", true)) {
      return 0
    }
    val cleaned = raw.removePrefix("#").uppercase()
    return try {
      when (cleaned.length) {
        3 -> {
          val full = "${cleaned[0]}${cleaned[0]}${cleaned[1]}${cleaned[1]}${cleaned[2]}${cleaned[2]}"
          (0xFF000000.toInt()) or full.toInt(16)
        }
        4 -> {
          val a = "${cleaned[0]}${cleaned[0]}".toInt(16)
          val r = "${cleaned[1]}${cleaned[1]}".toInt(16)
          val g = "${cleaned[2]}${cleaned[2]}".toInt(16)
          val b = "${cleaned[3]}${cleaned[3]}".toInt(16)
          (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        6 -> (0xFF000000.toInt()) or cleaned.toInt(16)
        8 -> cleaned.toLong(16).toInt()
        else -> null
      }
    } catch (_: NumberFormatException) {
      null
    }
  }

  private fun parsePointList(value: Any?): List<Pair<Float, Float>> {
    val arr = value as? NativeArray ?: return emptyList()
    val len = arr.length.toInt().coerceAtMost(512)
    val out = ArrayList<Pair<Float, Float>>(len)
    for (i in 0 until len) {
      val item = arr.get(i, arr)
      if (item is NativeArray && item.length >= 2L) {
        val x = toFloat(item.get(0, item))
        val y = toFloat(item.get(1, item))
        out.add(x to y)
      }
    }
    return out
  }
}
