package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import com.example.model.CodeError

/**
 * Android 13+ (API 33) AGSL RuntimeShader compiler and offscreen renderer.
 * Falls back cleanly on API 24–32 without throwing runtime errors.
 */
object AgslRenderer {
  data class ShaderPreset(
    val id: String,
    val title: String,
    val summary: String,
    val code: String,
  )

  val Presets = listOf(
    ShaderPreset(
      id = "pastel_duotone",
      title = "Pastel Duotone",
      summary = "Maps luminance directly to plum, rose, sky blue, and cream.",
      code = """
uniform shader iconTex;
uniform float2 resolution;

half4 main(float2 coord) {
  half4 src = iconTex.eval(coord);
  if (src.a < 0.05) { return half4(0.0); }
  float lum = dot(src.rgb, half3(0.2126, 0.7152, 0.0722));
  half3 plum = half3(0.549, 0.290, 0.408);
  half3 rose = half3(0.969, 0.659, 0.784);
  half3 sky  = half3(0.737, 0.894, 0.969);
  half3 cream = half3(1.000, 0.973, 0.980);
  half3 outCol = lum < 0.35 ? mix(plum, rose, lum / 0.35)
               : lum < 0.70 ? mix(rose, sky, (lum - 0.35) / 0.35)
               : mix(sky, cream, (lum - 0.70) / 0.30);
  return half4(outCol * src.a, src.a);
}
      """.trimIndent(),
    ),
    ShaderPreset(
      id = "pixel_halftone",
      title = "Crisp Pixel Grid",
      summary = "Quantizes sample coordinates and sharpens contrast.",
      code = """
uniform shader iconTex;
uniform float2 resolution;

half4 main(float2 coord) {
  float stepPx = max(2.0, resolution.x / 32.0);
  float2 snapped = floor(coord / stepPx) * stepPx + stepPx * 0.5;
  half4 src = iconTex.eval(snapped);
  half3 boosted = clamp((src.rgb - 0.5) * 1.18 + 0.5, 0.0, 1.0);
  return half4(boosted, src.a);
}
      """.trimIndent(),
    ),
    ShaderPreset(
      id = "rim_outline",
      title = "Edge Ink Outline",
      summary = "Samples neighbor alpha values to draw a clean contour line.",
      code = """
uniform shader iconTex;
uniform float2 resolution;

half4 main(float2 coord) {
  half4 src = iconTex.eval(coord);
  float d = 3.0;
  float edge = abs(src.a - iconTex.eval(coord + float2(d, 0.0)).a)
             + abs(src.a - iconTex.eval(coord - float2(d, 0.0)).a)
             + abs(src.a - iconTex.eval(coord + float2(0.0, d)).a)
             + abs(src.a - iconTex.eval(coord - float2(0.0, d)).a);
  half3 ink = half3(0.549, 0.290, 0.408);
  half3 col = mix(src.rgb, ink, clamp(edge * 0.85, 0.0, 1.0));
  return half4(col, max(src.a, clamp(edge, 0.0, 1.0)));
}
      """.trimIndent(),
    ),
  )

  fun isAvailable(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

  sealed class Result {
    class Ok(val bitmap: Bitmap, val elapsedMs: Float) : Result()
    class Err(val error: CodeError) : Result()
  }

  /**
   * Compiles and applies user-authored AGSL code to [source].
   * On API < 33 returns an actionable status error so the UI can fall back cleanly.
   */
  fun applyShader(source: Bitmap, agslCode: String): Result {
    if (!isAvailable()) {
      return Result.Err(
        CodeError(null, "AGSL RuntimeShader requires Android 13 (API 33) or newer. Running CPU engine.")
      )
    }
    if (agslCode.isBlank()) {
      return Result.Err(CodeError(1, "AGSL shader source is empty."))
    }
    val startNs = System.nanoTime()
    return try {
      val shader = RuntimeShader(agslCode)
      val tex = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
      shader.setInputShader("iconTex", tex)
      if (agslCode.contains("resolution")) {
        shader.setFloatUniform("resolution", source.width.toFloat(), source.height.toFloat())
      }
      val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
      val canvas = Canvas(out)
      val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
      canvas.drawRect(0f, 0f, source.width.toFloat(), source.height.toFloat(), paint)
      val ms = (System.nanoTime() - startNs) / 1_000_000f
      Result.Ok(out, ms)
    } catch (t: Throwable) {
      val msg = t.message?.trim().orEmpty().ifEmpty { "AGSL shader failed to compile." }
      val line = Regex("""line\s+(\d+)""", RegexOption.IGNORE_CASE)
        .find(msg)?.groupValues?.getOrNull(1)?.toIntOrNull()
      Result.Err(CodeError(line, msg))
    }
  }
}
