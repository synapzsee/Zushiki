package com.example.model

enum class AppTab(val label: String) {
  Style("Style"),
  Code("Code"),
  Pack("Pack"),
  Export("Export"),
}

enum class ThemeMode(val label: String) {
  DarkStudio("Dark Studio"),
  LightPaper("Light Paper"),
  System("System"),
  Dynamic("Material You"),
}

enum class EngineBackend(val label: String) {
  Auto("Auto"),
  Cpu("CPU Fast Path"),
  Agsl("AGSL Shader"),
}

enum class QuantizeMode(val label: String) {
  Wu("Wu Histogram"),
  WuKMeans("Wu + k-means++"),
}

enum class IconShape(val label: String) {
  RoundedSquare("Rounded"),
  Circle("Circle"),
  Square("Square"),
  Teardrop("Teardrop"),
  Shield("Shield"),
  Hexagon("Hexagon"),
}

enum class CodeModeType(val label: String) {
  RuleScript("Rule Script"),
  JavaScript("JavaScript"),
  AgslShader("AGSL Shader"),
}

enum class CodeScope(val label: String) {
  Pack("All apps"),
  Icon("This app"),
}

enum class ExportFormat(val label: String, val extension: String, val mimeType: String) {
  SinglePng("Single icon PNG", "png", "image/png"),
  BatchZip("Batch icons ZIP", "zip", "application/zip"),
  LauncherZip("Launcher pack ZIP", "zip", "application/zip"),
  VectorSvg("Vector SVG", "svg", "image/svg+xml"),
  PackJson("Pack config JSON", "json", "application/json"),
}

enum class PreviewBackdrop(val label: String) {
  Checker("Checker"),
  Dark("Dark"),
  Light("Light"),
  Wallpaper("Grid"),
}

enum class AdaptiveLayerView(val label: String) {
  Composite("All"),
  Foreground("FG 66dp"),
  Background("BG 108dp"),
  Monochrome("Mono"),
}

data class InstalledAppItem(
  val packageName: String,
  val activityName: String,
  val label: String,
  val componentName: String,
  val isAdaptiveSource: Boolean,
)

data class PalettePreset(
  val id: String,
  val name: String,
  val colors: List<Int>,
  val description: String,
)

object BuiltInPalettes {
  val PastelRetroOs = PalettePreset(
    id = "pastel_retro_os",
    name = "Pastel Retro OS",
    colors = listOf(
      0xFFFFF8FA.toInt(),
      0xFFF7A8C8.toInt(),
      0xFFBCE4F7.toInt(),
      0xFF8C4A68.toInt(),
    ),
    description = "Cream white, pink, sky blue, and plum ink.",
  )

  val InkPaper = PalettePreset(
    id = "ink_paper",
    name = "Ink Paper",
    colors = listOf(
      0xFFF6F2E9.toInt(),
      0xFFC9C0B0.toInt(),
      0xFF5A534A.toInt(),
      0xFF1F1D1A.toInt(),
    ),
    description = "Warm paper tones and charcoal linework.",
  )

  val TerminalDark = PalettePreset(
    id = "terminal_dark",
    name = "Terminal",
    colors = listOf(
      0xFF14191F.toInt(),
      0xFF2F4454.toInt(),
      0xFF69C3A5.toInt(),
      0xFFE2ECE9.toInt(),
    ),
    description = "Slate shadows with mint terminal readout.",
  )

  val Blueprint = PalettePreset(
    id = "blueprint",
    name = "Blueprint",
    colors = listOf(
      0xFF123052.toInt(),
      0xFF235C94.toInt(),
      0xFF8BC4F5.toInt(),
      0xFFF2F7FC.toInt(),
    ),
    description = "Drafting blue with bright technical lines.",
  )

  val MossMono = PalettePreset(
    id = "moss_mono",
    name = "Moss",
    colors = listOf(
      0xFFF1F5EC.toInt(),
      0xFFA7BFA0.toInt(),
      0xFF4F6D52.toInt(),
      0xFF1E2B20.toInt(),
    ),
    description = "Muted sage and deep forest contrast.",
  )

  val SourceKeep = PalettePreset(
    id = "original",
    name = "Detected",
    colors = emptyList(),
    description = "Keep detected source hues without snapping.",
  )

  val All = listOf(PastelRetroOs, SourceKeep, InkPaper, TerminalDark, Blueprint, MossMono)

  fun findById(id: String): PalettePreset = All.firstOrNull { it.id == id } ?: PastelRetroOs
}

enum class SampleIconKey(
  val key: String,
  val displayName: String,
  val componentName: String,
  val summary: String,
) {
  DragonFlag(
    key = "sample_dragon_flag",
    displayName = "Dragon Flag",
    componentName = "com.example.flags/.MainActivity",
    summary = "Multi-color crimson dragon on split green and white field.",
  ),
  HeraldicCrest(
    key = "sample_crest",
    displayName = "Royal Crest",
    componentName = "com.example.crest/.HomeActivity",
    summary = "Navy and gold shield with chevron, star, and ribbon.",
  ),
  SunsetCamera(
    key = "sample_camera",
    displayName = "Lens Camera",
    componentName = "com.android.camera2/com.android.camera.CameraLauncher",
    summary = "Layered lens glass with warm sunset gradient.",
  ),
  RetroFloppy(
    key = "sample_floppy",
    displayName = "Floppy Disk",
    componentName = "com.example.files/.FilesActivity",
    summary = "Flat geometric diskette with shutter and label bars.",
  ),
  StormCloud(
    key = "sample_weather",
    displayName = "Storm Cloud",
    componentName = "com.example.weather/.ForecastActivity",
    summary = "Soft cloud body with bolt and rain streaks.",
  ),
  CompassStar(
    key = "sample_compass",
    displayName = "Compass Rose",
    componentName = "com.example.maps/.MapsActivity",
    summary = "Eight-point beveled compass dial and tick ring.",
  ),
}

data class DetectedSwatch(
  val sourceColor: Int,
  val coverage: Float,
  val l: Float,
  val c: Float,
  val h: Float,
  val locked: Boolean = false,
  val remappedColor: Int? = null,
) {
  val effectiveColor: Int get() = remappedColor ?: sourceColor
}

data class PixelGridInfo(
  val isPixelArt: Boolean = false,
  val blockWidth: Int = 1,
  val blockHeight: Int = 1,
  val gridWidth: Int = 0,
  val gridHeight: Int = 0,
  val uniqueOpaqueColors: Int = 0,
  val confidence: Float = 0f,
)

data class InspectedPixel(
  val x: Int,
  val y: Int,
  val gridX: Int,
  val gridY: Int,
  val argb: Int,
  val sourceArgb: Int,
  val l: Float,
  val c: Float,
  val h: Float,
  val locked: Boolean = false,
)

data class SubjectContrastInfo(
  val hasSubject: Boolean = false,
  val subjectColor: Int = 0,
  val adjacentColor: Int = 0,
  val plateColor: Int = 0,
  val deltaLAdjacent: Float = 1f,
  val deltaEAdjacent: Float = 100f,
  val deltaLPlate: Float = 1f,
  val deltaEPlate: Float = 100f,
  val adjusted: Boolean = false,
  val adjustedSubjectColor: Int = 0,
)

data class StyleConfig(
  val paletteId: String = BuiltInPalettes.PastelRetroOs.id,
  val customPalette: List<Int> = BuiltInPalettes.PastelRetroOs.colors,
  val maxDetectedColors: Int = 6,
  val quantizeMode: QuantizeMode = QuantizeMode.WuKMeans,
  val snapStrength: Float = 0.88f,
  val mergeThresholdDe: Float = 7.5f,
  val shape: IconShape = IconShape.RoundedSquare,
  val cornerRadius: Float = 0.24f,
  val iconScale: Float = 0.84f,
  val adaptiveMode: Boolean = true,
  val adaptiveSafeZoneScale: Float = 0.61f,
  val borderWidthPx: Float = 8f,
  val borderColor: Int = 0xFF8C4A68.toInt(),
  val innerBorder: Boolean = false,
  val pixelateBlock: Int = 1,
  val snapToPixelGrid: Boolean = true,
  val guidedRadius: Int = 0,
  val guidedEpsilon: Float = 0.015f,
  val useSlic: Boolean = false,
  val slicSegments: Int = 48,
  val preserveEdges: Boolean = true,
  val subjectContrastGuard: Float = 0.24f,
  val backgroundFill: Int = 0xFFFFF8FA.toInt(),
  val transparentBackground: Boolean = false,
  val backend: EngineBackend = EngineBackend.Auto,
) {
  val isUnlimitedColors: Boolean get() = maxDetectedColors <= UNLIMITED_COLORS

  companion object {
    const val UNLIMITED_COLORS = 0
  }
}

data class CodeConfig(
  val enabled: Boolean = false,
  val mode: CodeModeType = CodeModeType.RuleScript,
  val source: String = "",
  val lastWorkingSource: String = "",
  val lastWorkingMode: CodeModeType = CodeModeType.RuleScript,
  val autoRun: Boolean = false,
)

data class PerfMetrics(
  val backendUsed: String = "CPU",
  val proxySize: Int = 128,
  val outputSize: Int = 256,
  val detectMs: Float = 0f,
  val filterMs: Float = 0f,
  val slicMs: Float = 0f,
  val sdfMs: Float = 0f,
  val scriptMs: Float = 0f,
  val renderMs: Float = 0f,
  val totalMs: Float = 0f,
  val cacheHit: Boolean = false,
  val agslAvailable: Boolean = false,
)

data class CodeError(
  val line: Int?,
  val message: String,
)

data class IconPackUi(
  val id: Long,
  val name: String,
  val updatedAt: Long,
  val style: StyleConfig,
  val code: CodeConfig,
  val iconCount: Int = 0,
)

data class PackIconUi(
  val id: Long,
  val packId: Long,
  val displayName: String,
  val componentName: String,
  val sourceType: String, // "sample" or "file"
  val sourceRef: String,
  val lockedColors: Map<Int, Boolean> = emptyMap(),
  val remappedColors: Map<Int, Int> = emptyMap(),
  val overrideCodeMode: CodeModeType? = null,
  val overrideCodeSource: String? = null,
  val overrideLastWorkingSource: String? = null,
  val sortOrder: Int = 0,
) {
  val hasScriptOverride: Boolean
    get() = overrideCodeMode != null && !overrideCodeSource.isNullOrBlank()
}

data class ExportMessage(
  val isError: Boolean,
  val title: String,
  val detail: String,
)
