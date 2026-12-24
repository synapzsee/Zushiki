package com.example.io

import android.graphics.Bitmap
import com.example.engine.ColorMath
import com.example.engine.IconPipelineEngine
import com.example.model.CodeConfig
import com.example.model.CodeModeType
import com.example.model.EngineBackend
import com.example.model.IconPackUi
import com.example.model.IconShape
import com.example.model.PackIconUi
import com.example.model.QuantizeMode
import com.example.model.StyleConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Import/export helpers for PNG, batch ZIP, Total Launcher / Icon Packer ready
 * launcher ZIPs, and schema-validated pack.json configuration files.
 */
object PackIo {
  private const val SCHEMA_VERSION = 1

  fun serializePackJson(pack: IconPackUi, icons: List<PackIconUi>): String {
    val root = JSONObject()
    root.put("schema", "zushiki-pack")
    root.put("version", SCHEMA_VERSION)
    root.put("name", pack.name)
    root.put("updatedAt", pack.updatedAt)

    val s = pack.style
    val styleObj = JSONObject().apply {
      put("paletteId", s.paletteId)
      put("customPalette", JSONArray(s.customPalette.map { ColorMath.toHexRgb(it) }))
      put("maxDetectedColors", s.maxDetectedColors)
      put("quantizeMode", s.quantizeMode.name)
      put("snapStrength", s.snapStrength.toDouble())
      put("mergeThresholdDe", s.mergeThresholdDe.toDouble())
      put("shape", s.shape.name)
      put("cornerRadius", s.cornerRadius.toDouble())
      put("iconScale", s.iconScale.toDouble())
      put("adaptiveMode", s.adaptiveMode)
      put("adaptiveSafeZoneScale", s.adaptiveSafeZoneScale.toDouble())
      put("borderWidthPx", s.borderWidthPx.toDouble())
      put("borderColor", ColorMath.toHexRgb(s.borderColor))
      put("innerBorder", s.innerBorder)
      put("pixelateBlock", s.pixelateBlock)
      put("snapToPixelGrid", s.snapToPixelGrid)
      put("guidedRadius", s.guidedRadius)
      put("guidedEpsilon", s.guidedEpsilon.toDouble())
      put("useSlic", s.useSlic)
      put("slicSegments", s.slicSegments)
      put("preserveEdges", s.preserveEdges)
      put("subjectContrastGuard", s.subjectContrastGuard.toDouble())
      put("backgroundFill", ColorMath.toHexRgb(s.backgroundFill))
      put("transparentBackground", s.transparentBackground)
      put("backend", s.backend.name)
    }
    root.put("style", styleObj)

    val c = pack.code
    val codeObj = JSONObject().apply {
      put("enabled", c.enabled)
      put("mode", c.mode.name)
      put("source", c.source)
      put("lastWorkingSource", c.lastWorkingSource)
      put("lastWorkingMode", c.lastWorkingMode.name)
    }
    root.put("code", codeObj)

    val iconsArr = JSONArray()
    for (icon in icons) {
      val locks = JSONObject()
      icon.lockedColors.forEach { (k, v) -> if (v) locks.put(ColorMath.toHexRgb(k), true) }
      val remaps = JSONObject()
      icon.remappedColors.forEach { (k, v) -> remaps.put(ColorMath.toHexRgb(k), ColorMath.toHexRgb(v)) }
      iconsArr.put(
        JSONObject().apply {
          put("displayName", icon.displayName)
          put("componentName", icon.componentName)
          put("sourceType", icon.sourceType)
          put("sourceRef", icon.sourceRef)
          put("lockedColors", locks)
          put("remappedColors", remaps)
          if (icon.hasScriptOverride) {
            put("overrideCodeMode", icon.overrideCodeMode?.name)
            put("overrideCodeSource", icon.overrideCodeSource)
          }
        }
      )
    }
    root.put("icons", iconsArr)
    return root.toString(2)
  }

  data class ImportedPackData(
    val name: String,
    val style: StyleConfig,
    val code: CodeConfig,
    val sampleRefs: List<Pair<String, String>>,
  )

  fun parsePackJson(raw: String): Result<ImportedPackData> {
    if (raw.isBlank()) {
      return Result.failure(IllegalArgumentException("The selected JSON file is empty."))
    }
    return try {
      val root = JSONObject(raw)
      val schema = root.optString("schema", "")
      if (schema.isNotEmpty() && schema != "zushiki-pack") {
        return Result.failure(
          IllegalArgumentException("Unsupported file schema '$schema'. Expected 'zushiki-pack'.")
        )
      }
      val name = root.optString("name", "Imported Pack").ifBlank { "Imported Pack" }
      val sObj = root.optJSONObject("style")
        ?: return Result.failure(IllegalArgumentException("Missing 'style' section in pack.json."))

      val palArr = sObj.optJSONArray("customPalette")
      val palette = ArrayList<Int>()
      if (palArr != null) {
        for (i in 0 until palArr.length()) {
          ColorMath.parseHexRgb(palArr.optString(i))?.let { palette.add(it) }
        }
      }

      val style = StyleConfig(
        paletteId = sObj.optString("paletteId", "pastel_retro_os"),
        customPalette = palette.ifEmpty { StyleConfig().customPalette },
        maxDetectedColors = sObj.optInt("maxDetectedColors", 6).let { if (it <= 0) 0 else it.coerceIn(2, 256) },
        quantizeMode = enumOrDefault(sObj.optString("quantizeMode"), QuantizeMode.WuKMeans),
        snapStrength = sObj.optDouble("snapStrength", 0.88).toFloat().coerceIn(0f, 1f),
        mergeThresholdDe = sObj.optDouble("mergeThresholdDe", 7.5).toFloat().coerceIn(0f, 25f),
        shape = enumOrDefault(sObj.optString("shape"), IconShape.RoundedSquare),
        cornerRadius = sObj.optDouble("cornerRadius", 0.24).toFloat().coerceIn(0.05f, 0.85f),
        iconScale = sObj.optDouble("iconScale", 0.84).toFloat().coerceIn(0.45f, 1f),
        adaptiveMode = sObj.optBoolean("adaptiveMode", true),
        adaptiveSafeZoneScale = sObj.optDouble("adaptiveSafeZoneScale", 0.61).toFloat().coerceIn(0.45f, 0.85f),
        borderWidthPx = sObj.optDouble("borderWidthPx", 8.0).toFloat().coerceIn(0f, 40f),
        borderColor = ColorMath.parseHexRgb(sObj.optString("borderColor", "#8C4A68")) ?: 0xFF8C4A68.toInt(),
        innerBorder = sObj.optBoolean("innerBorder", false),
        pixelateBlock = sObj.optInt("pixelateBlock", 1).coerceIn(1, 24),
        snapToPixelGrid = sObj.optBoolean("snapToPixelGrid", true),
        guidedRadius = sObj.optInt("guidedRadius", 0).coerceIn(0, 8),
        guidedEpsilon = sObj.optDouble("guidedEpsilon", 0.015).toFloat().coerceIn(0.001f, 0.2f),
        useSlic = sObj.optBoolean("useSlic", false),
        slicSegments = sObj.optInt("slicSegments", 48).coerceIn(12, 160),
        preserveEdges = sObj.optBoolean("preserveEdges", true),
        subjectContrastGuard = sObj.optDouble("subjectContrastGuard", 0.24).toFloat().coerceIn(0f, 0.55f),
        backgroundFill = ColorMath.parseHexRgb(sObj.optString("backgroundFill", "#FFF8FA")) ?: 0xFFFFF8FA.toInt(),
        transparentBackground = sObj.optBoolean("transparentBackground", false),
        backend = enumOrDefault(sObj.optString("backend"), EngineBackend.Auto),
      )

      val cObj = root.optJSONObject("code")
      val code = if (cObj != null) {
        CodeConfig(
          enabled = cObj.optBoolean("enabled", false),
          mode = enumOrDefault(cObj.optString("mode"), CodeModeType.RuleScript),
          source = cObj.optString("source", ""),
          lastWorkingSource = cObj.optString("lastWorkingSource", cObj.optString("source", "")),
          lastWorkingMode = enumOrDefault(cObj.optString("lastWorkingMode"), CodeModeType.RuleScript),
        )
      } else {
        CodeConfig()
      }

      val sampleRefs = ArrayList<Pair<String, String>>()
      val iconsArr = root.optJSONArray("icons")
      if (iconsArr != null) {
        for (i in 0 until iconsArr.length()) {
          val obj = iconsArr.optJSONObject(i) ?: continue
          if (obj.optString("sourceType") == "sample") {
            sampleRefs.add(obj.optString("displayName") to obj.optString("sourceRef"))
          }
        }
      }

      Result.success(ImportedPackData(name, style, code, sampleRefs))
    } catch (e: Exception) {
      Result.failure(
        IllegalArgumentException("Could not parse pack.json: ${e.message ?: "invalid JSON syntax"}.")
      )
    }
  }

  fun writeSinglePng(bitmap: Bitmap, out: OutputStream): Long {
    val bos = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.PNG, 100, bos)
    val bytes = bos.toByteArray()
    out.write(bytes)
    out.flush()
    return bytes.size.toLong()
  }

  fun writeBatchZip(
    renderedIcons: List<Pair<String, Bitmap>>,
    out: OutputStream,
  ): Long {
    var totalBytes = 0L
    val usedNames = HashSet<String>()
    ZipOutputStream(out).use { zip ->
      for ((rawName, bmp) in renderedIcons) {
        val base = sanitizeDrawableName(rawName)
        var name = base
        var suffix = 2
        while (!usedNames.add(name)) {
          name = "${base}_$suffix"
          suffix++
        }
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
        val bytes = bos.toByteArray()
        zip.putNextEntry(ZipEntry("$name.png"))
        zip.write(bytes)
        zip.closeEntry()
        totalBytes += bytes.size
      }
    }
    return totalBytes
  }

  /**
   * Writes a launcher-ready ZIP structured for Total Launcher, Icon Packer, and
   * Android adaptive icon loaders. When adaptiveMode is enabled and layers are
   * provided, exports _fg/_bg/_mono PNGs and res/mipmap-anydpi-v26 XMLs.
   */
  fun writeLauncherPackZip(
    pack: IconPackUi,
    icons: List<PackIconUi>,
    bitmaps: List<Bitmap>,
    out: OutputStream,
    adaptiveLayers: List<IconPipelineEngine.AdaptiveLayers>? = null,
  ): Long {
    var totalBytes = 0L
    val drawableNames = ArrayList<String>(icons.size)
    val usedNames = HashSet<String>()
    val includeAdaptive = pack.style.adaptiveMode &&
      adaptiveLayers != null &&
      adaptiveLayers.size == icons.size

    ZipOutputStream(out).use { zip ->
      for (i in icons.indices) {
        val base = sanitizeDrawableName(icons[i].displayName)
        var name = base
        var suffix = 2
        while (!usedNames.add(name)) {
          name = "${base}_$suffix"
          suffix++
        }
        drawableNames.add(name)

        totalBytes += writePngEntry(zip, "res/drawable-nodpi/$name.png", bitmaps[i])
        if (includeAdaptive) {
          val layer = adaptiveLayers!![i]
          totalBytes += writePngEntry(zip, "res/drawable-nodpi/${name}_fg.png", layer.foreground)
          totalBytes += writePngEntry(zip, "res/drawable-nodpi/${name}_bg.png", layer.background)
          totalBytes += writePngEntry(zip, "res/drawable-nodpi/${name}_mono.png", layer.monochrome)
          totalBytes += writeTextEntry(
            zip,
            "res/mipmap-anydpi-v26/$name.xml",
            buildAdaptiveIconXml(name),
          )
        }
      }

      val appfilter = buildAppFilterXml(icons, drawableNames)
      totalBytes += writeTextEntry(zip, "res/xml/appfilter.xml", appfilter)
      totalBytes += writeTextEntry(zip, "assets/appfilter.xml", appfilter)
      totalBytes += writeTextEntry(zip, "res/xml/appmap.xml", buildAppMapXml(icons, drawableNames))
      totalBytes += writeTextEntry(zip, "res/xml/drawable.xml", buildDrawableXml(drawableNames))
      totalBytes += writeTextEntry(zip, "res/values/icon_pack.xml", buildIconPackXml(pack.name, drawableNames))
      totalBytes += writeTextEntry(zip, "pack.json", serializePackJson(pack, icons))

      val adaptiveNote = if (includeAdaptive) {
        """
- res/drawable-nodpi/*_fg.png   : 108dp adaptive foreground (66dp safe zone)
- res/drawable-nodpi/*_bg.png   : 108dp adaptive background plate
- res/drawable-nodpi/*_mono.png : Android 13+ Material You monochrome layer
- res/mipmap-anydpi-v26/*.xml   : Adaptive icon XML definitions
        """.trimIndent()
      } else {
        "- Adaptive layers disabled for this export."
      }

      totalBytes += writeTextEntry(
        zip,
        "INSTALL.txt",
        """
Zushiki Icon Pack Export
Pack: ${pack.name}
Icons: ${icons.size}
Adaptive mode: ${if (includeAdaptive) "On" else "Off"}

Contents:
- res/drawable-nodpi/*.png      : Rendered composite fallback icons
$adaptiveNote
- res/xml/appfilter.xml         : Launcher component mapping
- res/xml/appmap.xml            : Alternate launcher map
- res/xml/drawable.xml          : Icon picker categories
- res/values/icon_pack.xml      : Array of icon resource names
- pack.json                     : Re-import this file inside Zushiki
        """.trimIndent(),
      )
    }
    return totalBytes
  }

  private fun writePngEntry(zip: ZipOutputStream, path: String, bitmap: Bitmap): Long {
    val bos = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.PNG, 100, bos)
    val bytes = bos.toByteArray()
    zip.putNextEntry(ZipEntry(path))
    zip.write(bytes)
    zip.closeEntry()
    return bytes.size.toLong()
  }

  fun buildAdaptiveIconXml(drawableName: String): String = """
<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/${drawableName}_bg" />
    <foreground android:drawable="@drawable/${drawableName}_fg" />
    <monochrome android:drawable="@drawable/${drawableName}_mono" />
</adaptive-icon>
  """.trimIndent() + "\n"

  private fun writeTextEntry(zip: ZipOutputStream, path: String, content: String): Long {
    val bytes = content.toByteArray(Charsets.UTF_8)
    zip.putNextEntry(ZipEntry(path))
    zip.write(bytes)
    zip.closeEntry()
    return bytes.size.toLong()
  }

  private fun buildAppFilterXml(icons: List<PackIconUi>, drawables: List<String>): String {
    val sb = StringBuilder()
    sb.append("""<?xml version="1.0" encoding="utf-8"?>""").append('\n')
    sb.append("<resources>\n")
    for (i in icons.indices) {
      val comp = escapeXml(icons[i].componentName.ifBlank { "com.example/.Icon${i + 1}" })
      sb.append("""    <item component="ComponentInfo{$comp}" drawable="${drawables[i]}" />""").append('\n')
    }
    sb.append("</resources>\n")
    return sb.toString()
  }

  private fun buildAppMapXml(icons: List<PackIconUi>, drawables: List<String>): String {
    val sb = StringBuilder()
    sb.append("""<?xml version="1.0" encoding="utf-8"?>""").append('\n')
    sb.append("<appmap>\n")
    for (i in icons.indices) {
      val cls = escapeXml(icons[i].componentName.substringAfter('/', "MainActivity"))
      sb.append("""    <item class="$cls" name="${drawables[i]}" />""").append('\n')
    }
    sb.append("</appmap>\n")
    return sb.toString()
  }

  private fun buildDrawableXml(drawables: List<String>): String {
    val sb = StringBuilder()
    sb.append("""<?xml version="1.0" encoding="utf-8"?>""").append('\n')
    sb.append("<resources>\n    <version>1</version>\n")
    sb.append("""    <category title="All" />""").append('\n')
    for (name in drawables) {
      sb.append("""    <item drawable="$name" />""").append('\n')
    }
    sb.append("</resources>\n")
    return sb.toString()
  }

  private fun buildIconPackXml(packName: String, drawables: List<String>): String {
    val sb = StringBuilder()
    sb.append("""<?xml version="1.0" encoding="utf-8"?>""").append('\n')
    sb.append("<resources>\n")
    sb.append("    <string name=\"icon_pack_title\">${escapeXml(packName)}</string>\n")
    sb.append("    <string-array name=\"icon_pack\" translatable=\"false\">\n")
    for (name in drawables) {
      sb.append("        <item>$name</item>\n")
    }
    sb.append("    </string-array>\n</resources>\n")
    return sb.toString()
  }

  fun sanitizeDrawableName(raw: String): String {
    val clean = raw.lowercase()
      .replace(Regex("[^a-z0-9]+"), "_")
      .trim('_')
      .ifEmpty { "icon" }
    return if (clean.first().isDigit()) "ic_$clean" else clean
  }

  private fun escapeXml(s: String): String =
    s.replace("&", "&amp;")
      .replace("\"", "&quot;")
      .replace("<", "&lt;")
      .replace(">", "&gt;")

  private inline fun <reified T : Enum<T>> enumOrDefault(name: String, fallback: T): T =
    try {
      enumValueOf<T>(name)
    } catch (_: Exception) {
      fallback
    }
}
