package com.example.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import com.example.engine.ColorMath
import com.example.engine.RuleScriptSandbox
import com.example.engine.SampleIconGenerator
import com.example.model.BuiltInPalettes
import com.example.model.CodeConfig
import com.example.model.CodeModeType
import com.example.model.EngineBackend
import com.example.model.IconPackUi
import com.example.model.IconShape
import com.example.model.InstalledAppItem
import com.example.model.PackIconUi
import com.example.model.QuantizeMode
import com.example.model.SampleIconKey
import com.example.model.StyleConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Local-only repository managing Room packs, icon records, imported bitmap
 * storage inside app-internal files, and JSON serialization for style/code.
 */
class ZushikiRepository(
  private val context: Context,
  private val db: ZushikiDatabase,
) {
  private val iconPackDao = db.iconPackDao()
  private val packIconDao = db.packIconDao()
  private val snapshotDao = db.codeSnapshotDao()

  private val importsDir: File
    get() = File(context.filesDir, "imported_icons").apply { if (!exists()) mkdirs() }

  fun observePacks(): Flow<List<IconPackUi>> =
    iconPackDao.observeAllPacks().map { list ->
      list.map { it.toUi() }
    }

  fun observeIcons(packId: Long): Flow<List<PackIconUi>> =
    packIconDao.observeIconsForPack(packId).map { list ->
      list.map { it.toUi() }
    }

  fun observeSnapshots(packId: Long): Flow<List<CodeSnapshotEntity>> =
    snapshotDao.observeSnapshots(packId)

  suspend fun ensureSeedData(): Long = withContext(Dispatchers.IO) {
    if (iconPackDao.countPacks() > 0) {
      return@withContext iconPackDao.getPackById(1L)?.id ?: 1L
    }
    val starterStyle = StyleConfig(
      paletteId = BuiltInPalettes.PastelRetroOs.id,
      customPalette = BuiltInPalettes.PastelRetroOs.colors,
      maxDetectedColors = 6,
      quantizeMode = QuantizeMode.WuKMeans,
      snapStrength = 0.86f,
      mergeThresholdDe = 7.0f,
      shape = IconShape.RoundedSquare,
      cornerRadius = 0.24f,
      iconScale = 0.86f,
      borderWidthPx = 8f,
      borderColor = 0xFF8C4A68.toInt(),
      backgroundFill = 0xFFFFF8FA.toInt(),
      transparentBackground = false,
      backend = EngineBackend.Auto,
    )
    val starterCode = CodeConfig(
      enabled = false,
      mode = CodeModeType.RuleScript,
      source = RuleScriptSandbox.Presets.first().code,
      lastWorkingSource = RuleScriptSandbox.Presets.first().code,
      lastWorkingMode = CodeModeType.RuleScript,
    )
    val packId = iconPackDao.insertPack(
      IconPackEntity(
        name = "Pastel Retro OS",
        updatedAt = System.currentTimeMillis(),
        styleJson = encodeStyle(starterStyle),
        codeJson = encodeCode(starterCode),
      )
    )
    SampleIconKey.entries.forEachIndexed { idx, sample ->
      packIconDao.insertIcon(
        PackIconEntity(
          packId = packId,
          displayName = sample.displayName,
          componentName = sample.componentName,
          sourceType = "sample",
          sourceRef = sample.key,
          locksJson = "{}",
          remapsJson = "{}",
          sortOrder = idx,
        )
      )
    }
    packId
  }

  suspend fun createPack(
    name: String,
    style: StyleConfig = StyleConfig(),
    code: CodeConfig = CodeConfig(
      source = RuleScriptSandbox.Presets.first().code,
      lastWorkingSource = RuleScriptSandbox.Presets.first().code,
    ),
    seedSamples: Boolean = true,
  ): Long = withContext(Dispatchers.IO) {
    val packId = iconPackDao.insertPack(
      IconPackEntity(
        name = name.trim().ifBlank { "Untitled Pack" },
        updatedAt = System.currentTimeMillis(),
        styleJson = encodeStyle(style),
        codeJson = encodeCode(code),
      )
    )
    if (seedSamples) {
      listOf(SampleIconKey.DragonFlag, SampleIconKey.HeraldicCrest, SampleIconKey.RetroFloppy)
        .forEachIndexed { idx, sample ->
          packIconDao.insertIcon(
            PackIconEntity(
              packId = packId,
              displayName = sample.displayName,
              componentName = sample.componentName,
              sourceType = "sample",
              sourceRef = sample.key,
              locksJson = "{}",
              remapsJson = "{}",
              sortOrder = idx,
            )
          )
        }
    }
    packId
  }

  suspend fun renamePack(packId: Long, newName: String) = withContext(Dispatchers.IO) {
    val existing = iconPackDao.getPackById(packId) ?: return@withContext
    iconPackDao.updatePack(
      existing.copy(
        name = newName.trim().ifBlank { existing.name },
        updatedAt = System.currentTimeMillis(),
      )
    )
  }

  suspend fun duplicatePack(packId: Long): Long? = withContext(Dispatchers.IO) {
    val src = iconPackDao.getPackById(packId) ?: return@withContext null
    val newId = iconPackDao.insertPack(
      src.copy(id = 0L, name = "${src.name} Copy", updatedAt = System.currentTimeMillis())
    )
    val icons = packIconDao.getIconsForPack(packId)
    for (icon in icons) {
      packIconDao.insertIcon(icon.copy(id = 0L, packId = newId))
    }
    newId
  }

  suspend fun deletePack(packId: Long) = withContext(Dispatchers.IO) {
    iconPackDao.deletePackById(packId)
  }

  suspend fun savePackState(packId: Long, style: StyleConfig, code: CodeConfig) =
    withContext(Dispatchers.IO) {
      val existing = iconPackDao.getPackById(packId) ?: return@withContext
      iconPackDao.updatePack(
        existing.copy(
          updatedAt = System.currentTimeMillis(),
          styleJson = encodeStyle(style),
          codeJson = encodeCode(code),
        )
      )
    }

  suspend fun addSampleIcon(packId: Long, sample: SampleIconKey): Long =
    withContext(Dispatchers.IO) {
      val existingCount = packIconDao.getIconsForPack(packId).size
      packIconDao.insertIcon(
        PackIconEntity(
          packId = packId,
          displayName = sample.displayName,
          componentName = sample.componentName,
          sourceType = "sample",
          sourceRef = sample.key,
          locksJson = "{}",
          remapsJson = "{}",
          sortOrder = existingCount,
        )
      )
    }

  suspend fun importImageFromUri(packId: Long, uri: Uri, displayName: String): Result<Long> =
    withContext(Dispatchers.IO) {
      try {
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
          ?: return@withContext Result.failure(IllegalArgumentException("Could not open the selected image."))
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
          return@withContext Result.failure(IllegalArgumentException("File is not a readable image."))
        }
        val maxDim = max(bounds.outWidth, bounds.outHeight)
        var sampleSize = 1
        while (maxDim / sampleSize > 1024) sampleSize *= 2
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
          ?: return@withContext Result.failure(IllegalArgumentException("Could not decode image pixels."))

        val clamped = clampBitmapSize(decoded, 512)
        if (clamped !== decoded) decoded.recycle()

        val fileName = "icon_${UUID.randomUUID()}.png"
        val outFile = File(importsDir, fileName)
        FileOutputStream(outFile).use { fos ->
          clamped.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        clamped.recycle()

        val count = packIconDao.getIconsForPack(packId).size
        val id = packIconDao.insertIcon(
          PackIconEntity(
            packId = packId,
            displayName = displayName.ifBlank { "Imported ${count + 1}" },
            componentName = "com.custom.app/.Icon${count + 1}",
            sourceType = "file",
            sourceRef = outFile.absolutePath,
            locksJson = "{}",
            remapsJson = "{}",
            sortOrder = count,
          )
        )
        Result.success(id)
      } catch (e: Exception) {
        Result.failure(
          IllegalStateException("Image import failed: ${e.message ?: "unexpected error"}.")
        )
      }
    }

  suspend fun saveIconOverrides(icon: PackIconUi) = withContext(Dispatchers.IO) {
    packIconDao.updateIcon(
      PackIconEntity(
        id = icon.id,
        packId = icon.packId,
        displayName = icon.displayName,
        componentName = icon.componentName,
        sourceType = icon.sourceType,
        sourceRef = icon.sourceRef,
        locksJson = encodeLocks(icon.lockedColors),
        remapsJson = encodeRemaps(icon.remappedColors),
        sortOrder = icon.sortOrder,
        overrideCodeMode = icon.overrideCodeMode?.name,
        overrideCodeSource = icon.overrideCodeSource,
        overrideLastWorkingSource = icon.overrideLastWorkingSource,
      )
    )
  }

  suspend fun clearAllIconOverrides(packId: Long) = withContext(Dispatchers.IO) {
    packIconDao.clearOverridesForPack(packId)
  }

  suspend fun scanInstalledApps(): List<InstalledAppItem> = withContext(Dispatchers.IO) {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
      @Suppress("DEPRECATION")
      pm.queryIntentActivities(intent, 0)
    }
    val seen = HashSet<String>()
    val items = ArrayList<InstalledAppItem>(resolved.size)
    for (info in resolved) {
      val activityInfo = info.activityInfo ?: continue
      val pkg = activityInfo.packageName ?: continue
      if (pkg == context.packageName) continue
      val cls = activityInfo.name ?: continue
      val component = "$pkg/$cls"
      if (!seen.add(component)) continue
      val label = info.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg.substringAfterLast('.') }
      val isAdaptive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        try {
          info.loadIcon(pm) is AdaptiveIconDrawable
        } catch (_: Exception) {
          false
        }
      } else {
        false
      }
      items.add(
        InstalledAppItem(
          packageName = pkg,
          activityName = cls,
          label = label,
          componentName = component,
          isAdaptiveSource = isAdaptive,
        )
      )
    }
    items.sortBy { it.label.lowercase() }
    items
  }

  suspend fun importInstalledApps(packId: Long, apps: List<InstalledAppItem>): Result<Int> =
    withContext(Dispatchers.IO) {
      if (apps.isEmpty()) return@withContext Result.success(0)
      try {
        val pm = context.packageManager
        val existing = packIconDao.getIconsForPack(packId)
        val existingComponents = existing.mapTo(HashSet()) { it.componentName }
        var nextOrder = existing.size
        var added = 0

        for (app in apps) {
          if (!existingComponents.add(app.componentName)) continue
          val drawable = loadAppIconDrawable(pm, app) ?: continue
          val bmp = renderDrawableToBitmap(drawable, 256)
          val fileName = "app_${UUID.randomUUID()}.png"
          val outFile = File(importsDir, fileName)
          FileOutputStream(outFile).use { fos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
          }
          bmp.recycle()
          packIconDao.insertIcon(
            PackIconEntity(
              packId = packId,
              displayName = app.label,
              componentName = app.componentName,
              sourceType = "file",
              sourceRef = outFile.absolutePath,
              locksJson = "{}",
              remapsJson = "{}",
              sortOrder = nextOrder++,
            )
          )
          added++
        }
        Result.success(added)
      } catch (e: Exception) {
        Result.failure(
          IllegalStateException("Could not import app icons: ${e.message ?: "unexpected error"}.")
        )
      }
    }

  private fun loadAppIconDrawable(pm: PackageManager, app: InstalledAppItem): Drawable? = try {
    val launchIntent = Intent(Intent.ACTION_MAIN)
      .addCategory(Intent.CATEGORY_LAUNCHER)
      .setClassName(app.packageName, app.activityName)
    val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.resolveActivity(launchIntent, PackageManager.ResolveInfoFlags.of(0))
    } else {
      @Suppress("DEPRECATION")
      pm.resolveActivity(launchIntent, 0)
    }
    val raw = info?.loadIcon(pm) ?: pm.getApplicationIcon(app.packageName)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && raw is AdaptiveIconDrawable) {
      raw.foreground ?: raw
    } else {
      raw
    }
  } catch (_: Exception) {
    null
  }

  private fun renderDrawableToBitmap(drawable: Drawable, size: Int): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, size, size)
    drawable.draw(canvas)
    return bmp
  }

  suspend fun deleteIcon(iconId: Long) = withContext(Dispatchers.IO) {
    packIconDao.deleteIconById(iconId)
  }

  suspend fun saveCodeSnapshot(packId: Long, mode: CodeModeType, source: String, label: String) =
    withContext(Dispatchers.IO) {
      snapshotDao.insertSnapshot(
        CodeSnapshotEntity(
          packId = packId,
          mode = mode.name,
          source = source,
          label = label,
          createdAt = System.currentTimeMillis(),
        )
      )
    }

  suspend fun loadIconBitmap(icon: PackIconUi, size: Int = 256): Bitmap? =
    withContext(Dispatchers.IO) {
      if (icon.sourceType == "sample") {
        SampleIconGenerator.getSampleByKey(icon.sourceRef, size)
      } else {
        val f = File(icon.sourceRef)
        if (!f.exists()) return@withContext null
        BitmapFactory.decodeFile(f.absolutePath)?.let { raw ->
          if (raw.width == size && raw.height == size) raw
          else {
            val scaled = clampBitmapSize(raw, size)
            if (scaled !== raw) raw.recycle()
            scaled
          }
        }
      }
    }

  private fun clampBitmapSize(src: Bitmap, maxDim: Int): Bitmap {
    val largest = max(src.width, src.height)
    if (largest <= maxDim) return src
    val scale = maxDim.toFloat() / largest.toFloat()
    val w = max(1, (src.width * scale).roundToInt())
    val h = max(1, (src.height * scale).roundToInt())
    return Bitmap.createScaledBitmap(src, w, h, true)
  }

  private fun IconPackEntity.toUi(): IconPackUi = IconPackUi(
    id = id,
    name = name,
    updatedAt = updatedAt,
    style = decodeStyle(styleJson),
    code = decodeCode(codeJson),
  )

  private fun PackIconEntity.toUi(): PackIconUi = PackIconUi(
    id = id,
    packId = packId,
    displayName = displayName,
    componentName = componentName,
    sourceType = sourceType,
    sourceRef = sourceRef,
    lockedColors = decodeLocks(locksJson),
    remappedColors = decodeRemaps(remapsJson),
    overrideCodeMode = overrideCodeMode?.let { enumSafe(it, CodeModeType.JavaScript) },
    overrideCodeSource = overrideCodeSource,
    overrideLastWorkingSource = overrideLastWorkingSource,
    sortOrder = sortOrder,
  )

  private fun encodeStyle(s: StyleConfig): String = JSONObject().apply {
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
  }.toString()

  private fun decodeStyle(raw: String): StyleConfig = try {
    val obj = JSONObject(raw)
    val palArr = obj.optJSONArray("customPalette")
    val pal = ArrayList<Int>()
    if (palArr != null) {
      for (i in 0 until palArr.length()) {
        ColorMath.parseHexRgb(palArr.optString(i))?.let { pal.add(it) }
      }
    }
    StyleConfig(
      paletteId = obj.optString("paletteId", BuiltInPalettes.PastelRetroOs.id),
      customPalette = pal.ifEmpty { BuiltInPalettes.PastelRetroOs.colors },
      maxDetectedColors = obj.optInt("maxDetectedColors", 6),
      quantizeMode = enumSafe(obj.optString("quantizeMode"), QuantizeMode.WuKMeans),
      snapStrength = obj.optDouble("snapStrength", 0.86).toFloat(),
      mergeThresholdDe = obj.optDouble("mergeThresholdDe", 7.0).toFloat(),
      shape = enumSafe(obj.optString("shape"), IconShape.RoundedSquare),
      cornerRadius = obj.optDouble("cornerRadius", 0.24).toFloat(),
      iconScale = obj.optDouble("iconScale", 0.86).toFloat(),
      adaptiveMode = obj.optBoolean("adaptiveMode", true),
      adaptiveSafeZoneScale = obj.optDouble("adaptiveSafeZoneScale", 0.61).toFloat(),
      borderWidthPx = obj.optDouble("borderWidthPx", 8.0).toFloat(),
      borderColor = ColorMath.parseHexRgb(obj.optString("borderColor", "#8C4A68")) ?: 0xFF8C4A68.toInt(),
      innerBorder = obj.optBoolean("innerBorder", false),
      pixelateBlock = obj.optInt("pixelateBlock", 1),
      snapToPixelGrid = obj.optBoolean("snapToPixelGrid", true),
      guidedRadius = obj.optInt("guidedRadius", 0),
      guidedEpsilon = obj.optDouble("guidedEpsilon", 0.015).toFloat(),
      useSlic = obj.optBoolean("useSlic", false),
      slicSegments = obj.optInt("slicSegments", 48),
      preserveEdges = obj.optBoolean("preserveEdges", true),
      subjectContrastGuard = obj.optDouble("subjectContrastGuard", 0.24).toFloat(),
      backgroundFill = ColorMath.parseHexRgb(obj.optString("backgroundFill", "#FFF8FA")) ?: 0xFFFFF8FA.toInt(),
      transparentBackground = obj.optBoolean("transparentBackground", false),
      backend = enumSafe(obj.optString("backend"), EngineBackend.Auto),
    )
  } catch (_: Exception) {
    StyleConfig()
  }

  private fun encodeCode(c: CodeConfig): String = JSONObject().apply {
    put("enabled", c.enabled)
    put("mode", c.mode.name)
    put("source", c.source)
    put("lastWorkingSource", c.lastWorkingSource)
    put("lastWorkingMode", c.lastWorkingMode.name)
    put("autoRun", c.autoRun)
  }.toString()

  private fun decodeCode(raw: String): CodeConfig = try {
    val obj = JSONObject(raw)
    CodeConfig(
      enabled = obj.optBoolean("enabled", false),
      mode = enumSafe(obj.optString("mode"), CodeModeType.RuleScript),
      source = obj.optString("source", RuleScriptSandbox.Presets.first().code),
      lastWorkingSource = obj.optString("lastWorkingSource", RuleScriptSandbox.Presets.first().code),
      lastWorkingMode = enumSafe(obj.optString("lastWorkingMode"), CodeModeType.RuleScript),
      autoRun = obj.optBoolean("autoRun", false),
    )
  } catch (_: Exception) {
    CodeConfig(source = RuleScriptSandbox.Presets.first().code)
  }

  private fun encodeLocks(locks: Map<Int, Boolean>): String = JSONObject().apply {
    locks.forEach { (k, v) -> if (v) put(ColorMath.toHexRgb(k), true) }
  }.toString()

  private fun decodeLocks(raw: String): Map<Int, Boolean> = try {
    val obj = JSONObject(raw)
    val map = HashMap<Int, Boolean>()
    val keys = obj.keys()
    while (keys.hasNext()) {
      val k = keys.next()
      val c = ColorMath.parseHexRgb(k)
      if (c != null && obj.optBoolean(k, false)) map[c] = true
    }
    map
  } catch (_: Exception) {
    emptyMap()
  }

  private fun encodeRemaps(remaps: Map<Int, Int>): String = JSONObject().apply {
    remaps.forEach { (k, v) -> put(ColorMath.toHexRgb(k), ColorMath.toHexRgb(v)) }
  }.toString()

  private fun decodeRemaps(raw: String): Map<Int, Int> = try {
    val obj = JSONObject(raw)
    val map = HashMap<Int, Int>()
    val keys = obj.keys()
    while (keys.hasNext()) {
      val k = keys.next()
      val kc = ColorMath.parseHexRgb(k)
      val vc = ColorMath.parseHexRgb(obj.optString(k))
      if (kc != null && vc != null) map[kc] = vc
    }
    map
  } catch (_: Exception) {
    emptyMap()
  }

  private inline fun <reified T : Enum<T>> enumSafe(name: String, fallback: T): T =
    try {
      enumValueOf<T>(name)
    } catch (_: Exception) {
      fallback
    }
}
