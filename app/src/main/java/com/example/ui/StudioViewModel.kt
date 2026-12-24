package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CodeSnapshotEntity
import com.example.data.ZushikiDatabase
import com.example.data.ZushikiRepository
import com.example.engine.AgslRenderer
import com.example.engine.ColorMath
import com.example.engine.IconPipelineEngine
import com.example.engine.JsCodeCatalog
import com.example.engine.RuleScriptSandbox
import com.example.io.PackIo
import com.example.io.SvgTracer
import com.example.model.AdaptiveLayerView
import com.example.model.AppTab
import com.example.model.BuiltInPalettes
import com.example.model.CodeConfig
import com.example.model.CodeError
import com.example.model.CodeModeType
import com.example.model.CodeScope
import com.example.model.DetectedSwatch
import com.example.model.ExportFormat
import com.example.model.ExportMessage
import com.example.model.IconPackUi
import com.example.model.InspectedPixel
import com.example.model.InstalledAppItem
import com.example.model.PackIconUi
import com.example.model.PerfMetrics
import com.example.model.PixelGridInfo
import com.example.model.PreviewBackdrop
import com.example.model.SampleIconKey
import com.example.model.StyleConfig
import com.example.model.SubjectContrastInfo
import com.example.model.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UndoSnapshot(
  val style: StyleConfig,
  val lockedColors: Map<Int, Boolean>,
  val remappedColors: Map<Int, Int>,
)

data class StudioUiState(
  val initialized: Boolean = false,
  val currentTab: AppTab = AppTab.Style,
  val themeMode: ThemeMode = ThemeMode.DarkStudio,
  val previewBackdrop: PreviewBackdrop = PreviewBackdrop.Checker,
  val showBeforeAfter: Boolean = false,
  val splitFraction: Float = 0.5f,
  val packs: List<IconPackUi> = emptyList(),
  val activePackId: Long = 0L,
  val icons: List<PackIconUi> = emptyList(),
  val activeIconId: Long = 0L,
  val style: StyleConfig = StyleConfig(),
  val code: CodeConfig = CodeConfig(
    source = RuleScriptSandbox.Presets.first().code,
    lastWorkingSource = RuleScriptSandbox.Presets.first().code,
  ),
  val codeError: CodeError? = null,
  val codeScope: CodeScope = CodeScope.Pack,
  val snapshots: List<CodeSnapshotEntity> = emptyList(),
  val detectedSwatches: List<DetectedSwatch> = emptyList(),
  val pixelInfo: PixelGridInfo = PixelGridInfo(),
  val subjectInfo: SubjectContrastInfo = SubjectContrastInfo(),
  val pixelInspectMode: Boolean = false,
  val inspectedPixel: InspectedPixel? = null,
  val previewBitmap: Bitmap? = null,
  val adaptiveLayers: IconPipelineEngine.AdaptiveLayers? = null,
  val layerView: AdaptiveLayerView = AdaptiveLayerView.Composite,
  val showSafeZoneGuide: Boolean = false,
  val beforeBitmap: Bitmap? = null,
  val thumbnails: Map<Long, Bitmap> = emptyMap(),
  val metrics: PerfMetrics = PerfMetrics(agslAvailable = AgslRenderer.isAvailable()),
  val isRendering: Boolean = false,
  val isScanningApps: Boolean = false,
  val installedApps: List<InstalledAppItem> = emptyList(),
  val exportSizePx: Int = 512,
  val isExporting: Boolean = false,
  val exportMessage: ExportMessage? = null,
  val canUndo: Boolean = false,
  val canRedo: Boolean = false,
  val lastSavedMessage: String? = null,
) {
  val activePack: IconPackUi? get() = packs.firstOrNull { it.id == activePackId }
  val activeIcon: PackIconUi? get() = icons.firstOrNull { it.id == activeIconId }
  val hasAnyPackOverrides: Boolean get() = icons.any { it.lockedColors.isNotEmpty() || it.remappedColors.isNotEmpty() }
  val activeIconHasScriptOverride: Boolean get() = activeIcon?.hasScriptOverride == true
  val editorCode: CodeConfig
    get() {
      val icon = activeIcon
      return if (codeScope == CodeScope.Icon && icon != null && icon.hasScriptOverride) {
        CodeConfig(
          enabled = true,
          mode = icon.overrideCodeMode!!,
          source = icon.overrideCodeSource!!,
          lastWorkingSource = icon.overrideLastWorkingSource.orEmpty(),
          lastWorkingMode = icon.overrideCodeMode,
          autoRun = code.autoRun,
        )
      } else {
        code
      }
    }
}

class StudioViewModel(application: Application) : AndroidViewModel(application) {
  private val db = ZushikiDatabase.getInstance(application)
  private val repo = ZushikiRepository(application, db)
  private val engine = IconPipelineEngine()
  private val thumbEngine = IconPipelineEngine()

  private val _state = MutableStateFlow(StudioUiState())
  val state: StateFlow<StudioUiState> = _state.asStateFlow()

  private val undoStack = ArrayDeque<UndoSnapshot>()
  private val redoStack = ArrayDeque<UndoSnapshot>()
  private val maxHistory = 30

  private var renderJob: Job? = null
  private var thumbJob: Job? = null
  private var autoRunJob: Job? = null
  private var persistJob: Job? = null
  private var iconsObserverJob: Job? = null
  private var snapshotsObserverJob: Job? = null
  private var lastSourcePixels: IntArray = IntArray(0)
  private var lastProcessedPixels: IntArray = IntArray(0)
  private var lastRenderW: Int = 256
  private var lastRenderH: Int = 256

  init {
    viewModelScope.launch {
      val seedId = repo.ensureSeedData()
      launch {
        repo.observePacks().collectLatest { packs ->
          val currentActive = _state.value.activePackId
          val nextActive = when {
            packs.isEmpty() -> 0L
            packs.any { it.id == currentActive } -> currentActive
            packs.any { it.id == seedId } -> seedId
            else -> packs.first().id
          }
          val changedPack = nextActive != currentActive
          _state.update { s ->
            val p = packs.firstOrNull { it.id == nextActive }
            if (changedPack && p != null) {
              s.copy(
                initialized = true,
                packs = packs,
                activePackId = nextActive,
                style = p.style,
                code = p.code,
                codeError = null,
              )
            } else {
              s.copy(initialized = true, packs = packs, activePackId = nextActive)
            }
          }
          if (changedPack && nextActive != 0L) {
            undoStack.clear()
            redoStack.clear()
            syncHistoryFlags()
            observePackChildren(nextActive)
          }
        }
      }
    }
  }

  private fun observePackChildren(packId: Long) {
    iconsObserverJob?.cancel()
    iconsObserverJob = viewModelScope.launch {
      repo.observeIcons(packId).collectLatest { icons ->
        val currentIcon = _state.value.activeIconId
        val nextIcon = when {
          icons.isEmpty() -> 0L
          icons.any { it.id == currentIcon } -> currentIcon
          else -> icons.first().id
        }
        _state.update { it.copy(icons = icons, activeIconId = nextIcon) }
        scheduleRender(immediate = true)
        scheduleThumbnails()
      }
    }
    snapshotsObserverJob?.cancel()
    snapshotsObserverJob = viewModelScope.launch {
      repo.observeSnapshots(packId).collectLatest { snaps ->
        _state.update { it.copy(snapshots = snaps) }
      }
    }
  }

  fun selectTab(tab: AppTab) {
    _state.update { it.copy(currentTab = tab) }
    if (tab == AppTab.Pack) scheduleThumbnails()
  }

  fun setThemeMode(mode: ThemeMode) {
    _state.update { it.copy(themeMode = mode) }
  }

  fun cycleBackdrop() {
    _state.update { s ->
      val entries = PreviewBackdrop.entries
      val next = entries[(entries.indexOf(s.previewBackdrop) + 1) % entries.size]
      s.copy(previewBackdrop = next)
    }
  }

  fun setBackdrop(backdrop: PreviewBackdrop) {
    _state.update { it.copy(previewBackdrop = backdrop) }
  }

  fun toggleBeforeAfter() {
    _state.update { it.copy(showBeforeAfter = !it.showBeforeAfter) }
  }

  fun setSplitFraction(f: Float) {
    _state.update { it.copy(splitFraction = f.coerceIn(0.05f, 0.95f)) }
  }

  fun setLayerView(view: AdaptiveLayerView) {
    _state.update { s ->
      val bmp = selectLayerBitmap(s.adaptiveLayers, view) ?: s.previewBitmap
      s.copy(layerView = view, previewBitmap = bmp)
    }
  }

  fun toggleSafeZoneGuide() {
    _state.update { it.copy(showSafeZoneGuide = !it.showSafeZoneGuide) }
  }

  private fun selectLayerBitmap(
    layers: IconPipelineEngine.AdaptiveLayers?,
    view: AdaptiveLayerView,
  ): Bitmap? {
    layers ?: return null
    return when (view) {
      AdaptiveLayerView.Composite -> layers.composite
      AdaptiveLayerView.Foreground -> layers.foreground
      AdaptiveLayerView.Background -> layers.background
      AdaptiveLayerView.Monochrome -> layers.monochrome
    }
  }

  fun selectPack(packId: Long) {
    val pack = _state.value.packs.firstOrNull { it.id == packId } ?: return
    undoStack.clear()
    redoStack.clear()
    syncHistoryFlags()
    engine.clearCache()
    _state.update {
      it.copy(
        activePackId = packId,
        style = pack.style,
        code = pack.code,
        codeError = null,
      )
    }
    observePackChildren(packId)
  }

  fun selectIcon(iconId: Long) {
    if (_state.value.activeIconId == iconId) return
    _state.update { it.copy(activeIconId = iconId) }
    scheduleRender(immediate = true)
  }

  fun updateStyle(recordUndo: Boolean = true, transform: (StyleConfig) -> StyleConfig) {
    val prev = _state.value
    if (recordUndo) pushUndo(prev)
    val nextStyle = transform(prev.style)
    _state.update { it.copy(style = nextStyle) }
    scheduleRender(immediate = false)
    schedulePersistPack()
  }

  fun selectPalettePreset(presetId: String) {
    val preset = BuiltInPalettes.findById(presetId)
    updateStyle { s ->
      s.copy(
        paletteId = preset.id,
        customPalette = if (preset.colors.isNotEmpty()) preset.colors else s.customPalette,
        backgroundFill = if (preset.id == BuiltInPalettes.PastelRetroOs.id) {
          0xFFFFF8FA.toInt()
        } else if (preset.colors.isNotEmpty()) {
          preset.colors.first()
        } else {
          s.backgroundFill
        },
        borderColor = if (preset.colors.size >= 4) {
          preset.colors.last()
        } else {
          s.borderColor
        },
      )
    }
  }

  fun toggleSwatchLock(sourceColor: Int) {
    val icon = _state.value.activeIcon ?: return
    pushUndo(_state.value)
    val nextLocks = icon.lockedColors.toMutableMap()
    val newVal = !(nextLocks[sourceColor] ?: false)
    if (newVal) nextLocks[sourceColor] = true else nextLocks.remove(sourceColor)
    val updated = icon.copy(lockedColors = nextLocks)
    updateLocalIcon(updated)
  }

  fun remapSwatch(sourceColor: Int, newColor: Int?) {
    val icon = _state.value.activeIcon ?: return
    pushUndo(_state.value)
    val nextRemaps = icon.remappedColors.toMutableMap()
    if (newColor == null) nextRemaps.remove(sourceColor) else nextRemaps[sourceColor] = newColor
    val updated = icon.copy(remappedColors = nextRemaps)
    updateLocalIcon(updated)
  }

  fun togglePixelInspectMode() {
    _state.update { s ->
      val next = !s.pixelInspectMode
      s.copy(
        pixelInspectMode = next,
        showBeforeAfter = if (next) false else s.showBeforeAfter,
        inspectedPixel = if (next) s.inspectedPixel else null,
      )
    }
    if (_state.value.pixelInspectMode && _state.value.inspectedPixel == null) {
      inspectPixelAt(0.5f, 0.5f)
    }
  }

  fun inspectPixelAt(normX: Float, normY: Float) {
    val w = lastRenderW
    val h = lastRenderH
    if (w <= 0 || h <= 0 || lastProcessedPixels.size < w * h) return
    val x = (normX.coerceIn(0f, 1f) * (w - 1)).toInt().coerceIn(0, w - 1)
    val y = (normY.coerceIn(0f, 1f) * (h - 1)).toInt().coerceIn(0, h - 1)
    val idx = y * w + x
    val argb = lastProcessedPixels[idx]
    val srcArgb = if (idx < lastSourcePixels.size) lastSourcePixels[idx] else argb
    val lch = ColorMath.argbToOklch(if ((argb ushr 24) >= 8) argb else srcArgb)
    val info = _state.value.pixelInfo
    val bw = info.blockWidth.coerceAtLeast(1)
    val bh = info.blockHeight.coerceAtLeast(1)
    val opaqueSrc = srcArgb or 0xFF000000.toInt()
    val locked = _state.value.activeIcon?.lockedColors?.get(opaqueSrc) == true
    _state.update {
      it.copy(
        inspectedPixel = InspectedPixel(
          x = x,
          y = y,
          gridX = x / bw,
          gridY = y / bh,
          argb = argb,
          sourceArgb = srcArgb,
          l = lch[0],
          c = lch[1],
          h = lch[2],
          locked = locked,
        )
      )
    }
  }

  fun clearIconOverrides() {
    val icon = _state.value.activeIcon ?: return
    if (icon.lockedColors.isEmpty() && icon.remappedColors.isEmpty()) return
    pushUndo(_state.value)
    updateLocalIcon(icon.copy(lockedColors = emptyMap(), remappedColors = emptyMap()))
  }

  fun syncAllIconsToPackStyle() {
    val packId = _state.value.activePackId
    if (packId == 0L || !_state.value.hasAnyPackOverrides) return
    _state.update { s ->
      s.copy(icons = s.icons.map { it.copy(lockedColors = emptyMap(), remappedColors = emptyMap()) })
    }
    scheduleRender(immediate = true)
    scheduleThumbnails()
    viewModelScope.launch {
      repo.clearAllIconOverrides(packId)
    }
  }

  private fun updateLocalIcon(updated: PackIconUi) {
    _state.update { s ->
      s.copy(icons = s.icons.map { if (it.id == updated.id) updated else it })
    }
    scheduleRender(immediate = true)
    viewModelScope.launch {
      repo.saveIconOverrides(updated)
    }
  }

  fun undo() {
    if (undoStack.isEmpty()) return
    val current = captureUndo(_state.value)
    redoStack.addLast(current)
    val prev = undoStack.removeLast()
    applyUndoSnapshot(prev)
  }

  fun redo() {
    if (redoStack.isEmpty()) return
    val current = captureUndo(_state.value)
    undoStack.addLast(current)
    val next = redoStack.removeLast()
    applyUndoSnapshot(next)
  }

  private fun applyUndoSnapshot(snap: UndoSnapshot) {
    val activeIcon = _state.value.activeIcon
    val updatedIcon = activeIcon?.copy(
      lockedColors = snap.lockedColors,
      remappedColors = snap.remappedColors,
    )
    _state.update { s ->
      s.copy(
        style = snap.style,
        icons = if (updatedIcon != null) {
          s.icons.map { if (it.id == updatedIcon.id) updatedIcon else it }
        } else s.icons,
      )
    }
    syncHistoryFlags()
    scheduleRender(immediate = true)
    schedulePersistPack()
    if (updatedIcon != null) {
      viewModelScope.launch { repo.saveIconOverrides(updatedIcon) }
    }
  }

  private fun pushUndo(s: StudioUiState) {
    undoStack.addLast(captureUndo(s))
    while (undoStack.size > maxHistory) undoStack.removeFirst()
    redoStack.clear()
    syncHistoryFlags()
  }

  private fun captureUndo(s: StudioUiState): UndoSnapshot = UndoSnapshot(
    style = s.style,
    lockedColors = s.activeIcon?.lockedColors ?: emptyMap(),
    remappedColors = s.activeIcon?.remappedColors ?: emptyMap(),
  )

  private fun syncHistoryFlags() {
    _state.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }
  }

  // ---- Code Mode ----

  private fun starterForMode(mode: CodeModeType): String = when (mode) {
    CodeModeType.RuleScript -> RuleScriptSandbox.Presets.first().code
    CodeModeType.JavaScript -> JsCodeCatalog.Presets.first().code
    CodeModeType.AgslShader -> AgslRenderer.Presets.first().code
  }

  private fun effectiveCodeForIcon(packCode: CodeConfig, icon: PackIconUi): CodeConfig =
    if (icon.hasScriptOverride) {
      CodeConfig(
        enabled = true,
        mode = icon.overrideCodeMode!!,
        source = icon.overrideCodeSource!!,
        lastWorkingSource = icon.overrideLastWorkingSource ?: icon.overrideCodeSource,
        lastWorkingMode = icon.overrideCodeMode,
        autoRun = packCode.autoRun,
      )
    } else {
      packCode
    }

  fun setCodeScope(scope: CodeScope) {
    _state.update { it.copy(codeScope = scope, codeError = null) }
  }

  fun resetIconScriptOverride() {
    val icon = _state.value.activeIcon ?: return
    if (!icon.hasScriptOverride) {
      _state.update { it.copy(codeScope = CodeScope.Pack, codeError = null) }
      return
    }
    val cleared = icon.copy(
      overrideCodeMode = null,
      overrideCodeSource = null,
      overrideLastWorkingSource = null,
    )
    _state.update { s ->
      s.copy(
        codeScope = CodeScope.Pack,
        codeError = null,
        icons = s.icons.map { if (it.id == cleared.id) cleared else it },
      )
    }
    viewModelScope.launch { repo.saveIconOverrides(cleared) }
    scheduleRender(immediate = true)
    scheduleThumbnails()
  }

  fun setCodeModeType(mode: CodeModeType) {
    val snap = _state.value
    if (snap.codeScope == CodeScope.Icon) {
      val icon = snap.activeIcon ?: return
      if (icon.overrideCodeMode == mode && icon.hasScriptOverride) return
      val starter = starterForMode(mode)
      val updated = icon.copy(
        overrideCodeMode = mode,
        overrideCodeSource = starter,
      )
      _state.update { s ->
        s.copy(
          icons = s.icons.map { if (it.id == updated.id) updated else it },
          codeError = null,
        )
      }
      viewModelScope.launch { repo.saveIconOverrides(updated) }
      scheduleRender(immediate = true)
      return
    }

    val current = snap.code
    if (current.mode == mode) return
    val starter = starterForMode(mode)
    _state.update {
      it.copy(
        code = current.copy(mode = mode, source = starter),
        codeError = null,
      )
    }
    if (current.enabled) {
      scheduleRender(immediate = true)
    }
    schedulePersistPack()
  }

  fun updateCodeSource(newSource: String) {
    val snap = _state.value
    val autoRun = snap.code.autoRun
    if (snap.codeScope == CodeScope.Icon) {
      val icon = snap.activeIcon ?: return
      val mode = icon.overrideCodeMode ?: snap.code.mode
      val updated = icon.copy(
        overrideCodeMode = mode,
        overrideCodeSource = newSource,
      )
      _state.update { s ->
        s.copy(icons = s.icons.map { if (it.id == updated.id) updated else it })
      }
      if (autoRun) {
        autoRunJob?.cancel()
        autoRunJob = viewModelScope.launch {
          delay(350)
          runCode()
        }
      }
      return
    }
    _state.update { it.copy(code = it.code.copy(source = newSource)) }
    if (autoRun) {
      autoRunJob?.cancel()
      autoRunJob = viewModelScope.launch {
        delay(350)
        runCode()
      }
    }
  }

  fun toggleCodeAutoRun() {
    _state.update { it.copy(code = it.code.copy(autoRun = !it.code.autoRun)) }
    schedulePersistPack()
  }

  fun loadCodePreset(source: String, mode: CodeModeType) {
    val snap = _state.value
    if (snap.codeScope == CodeScope.Icon) {
      val icon = snap.activeIcon ?: return
      val updated = icon.copy(
        overrideCodeMode = mode,
        overrideCodeSource = source,
      )
      _state.update { s ->
        s.copy(
          icons = s.icons.map { if (it.id == updated.id) updated else it },
          codeError = null,
        )
      }
      viewModelScope.launch { repo.saveIconOverrides(updated) }
      scheduleRender(immediate = true, saveSnapshotOnSuccess = true)
      return
    }
    _state.update {
      it.copy(
        code = it.code.copy(mode = mode, source = source, enabled = true),
        codeError = null,
      )
    }
    runCode()
  }

  fun runCode() {
    val snap = _state.value
    if (snap.codeScope == CodeScope.Icon) {
      val icon = snap.activeIcon ?: return
      val effective = if (icon.hasScriptOverride) {
        icon
      } else {
        icon.copy(
          overrideCodeMode = snap.code.mode,
          overrideCodeSource = snap.code.source.ifBlank { starterForMode(snap.code.mode) },
        )
      }
      _state.update { s ->
        s.copy(
          icons = s.icons.map { if (it.id == effective.id) effective else it },
          codeError = null,
        )
      }
      viewModelScope.launch { repo.saveIconOverrides(effective) }
      scheduleRender(immediate = true, saveSnapshotOnSuccess = true)
      return
    }
    val cur = snap.code
    _state.update { it.copy(code = cur.copy(enabled = true), codeError = null) }
    scheduleRender(immediate = true, saveSnapshotOnSuccess = true)
    schedulePersistPack()
  }

  fun rollbackToLastWorkingCode() {
    val snap = _state.value
    if (snap.codeScope == CodeScope.Icon) {
      val icon = snap.activeIcon ?: return
      val last = icon.overrideLastWorkingSource ?: return
      if (last.isBlank()) return
      val updated = icon.copy(overrideCodeSource = last)
      _state.update { s ->
        s.copy(
          icons = s.icons.map { if (it.id == updated.id) updated else it },
          codeError = null,
        )
      }
      viewModelScope.launch { repo.saveIconOverrides(updated) }
      scheduleRender(immediate = true)
      return
    }
    val cur = snap.code
    if (cur.lastWorkingSource.isBlank()) return
    _state.update {
      it.copy(
        code = cur.copy(
          enabled = true,
          mode = cur.lastWorkingMode,
          source = cur.lastWorkingSource,
        ),
        codeError = null,
      )
    }
    scheduleRender(immediate = true)
    schedulePersistPack()
  }

  fun exitCodeToVisual() {
    val snap = _state.value
    if (snap.codeScope == CodeScope.Icon) {
      resetIconScriptOverride()
      _state.update { it.copy(currentTab = AppTab.Style) }
      return
    }
    _state.update {
      it.copy(
        code = it.code.copy(enabled = false),
        codeError = null,
        currentTab = AppTab.Style,
      )
    }
    scheduleRender(immediate = true)
    schedulePersistPack()
  }

  // ---- Pack & Icon Management ----

  fun createPack(name: String) {
    viewModelScope.launch {
      val id = repo.createPack(name, style = _state.value.style.copy())
      selectPack(id)
    }
  }

  fun renameActivePack(newName: String) {
    val id = _state.value.activePackId
    if (id == 0L) return
    viewModelScope.launch { repo.renamePack(id, newName) }
  }

  fun duplicateActivePack() {
    val id = _state.value.activePackId
    if (id == 0L) return
    viewModelScope.launch {
      val newId = repo.duplicatePack(id)
      if (newId != null) selectPack(newId)
    }
  }

  fun deleteActivePack() {
    val s = _state.value
    if (s.packs.size <= 1) return
    viewModelScope.launch {
      repo.deletePack(s.activePackId)
    }
  }

  fun addSampleIcon(sample: SampleIconKey) {
    val packId = _state.value.activePackId
    if (packId == 0L) return
    viewModelScope.launch {
      val newId = repo.addSampleIcon(packId, sample)
      _state.update { it.copy(activeIconId = newId) }
    }
  }

  fun importImage(uri: Uri, name: String) {
    val packId = _state.value.activePackId
    if (packId == 0L) return
    viewModelScope.launch {
      val res = repo.importImageFromUri(packId, uri, name)
      res.onSuccess { newId ->
        _state.update {
          it.copy(
            activeIconId = newId,
            exportMessage = ExportMessage(false, "Image imported", "Added '$name' to this pack."),
          )
        }
      }.onFailure { err ->
        _state.update {
          it.copy(
            exportMessage = ExportMessage(
              true,
              "Import failed",
              err.message ?: "Could not load selected image.",
            )
          )
        }
      }
    }
  }

  fun deleteIcon(iconId: Long) {
    if (_state.value.icons.size <= 1) return
    viewModelScope.launch { repo.deleteIcon(iconId) }
  }

  fun scanDeviceApps() {
    if (_state.value.isScanningApps) return
    _state.update { it.copy(isScanningApps = true) }
    viewModelScope.launch {
      val apps = repo.scanInstalledApps()
      _state.update { it.copy(isScanningApps = false, installedApps = apps) }
    }
  }

  fun clearScannedApps() {
    _state.update { it.copy(installedApps = emptyList()) }
  }

  fun importInstalledApps(apps: List<InstalledAppItem>) {
    val packId = _state.value.activePackId
    if (packId == 0L || apps.isEmpty()) return
    _state.update { it.copy(isScanningApps = true) }
    viewModelScope.launch {
      val res = repo.importInstalledApps(packId, apps)
      res.onSuccess { added ->
        _state.update {
          it.copy(
            isScanningApps = false,
            installedApps = emptyList(),
            exportMessage = ExportMessage(
              false,
              "Apps imported",
              if (added > 0) "Added $added installed app icon${if (added == 1) "" else "s"} to this pack."
              else "Selected apps are already in this pack.",
            ),
          )
        }
      }.onFailure { err ->
        _state.update {
          it.copy(
            isScanningApps = false,
            exportMessage = ExportMessage(
              true,
              "App scan import failed",
              err.message ?: "Could not import selected app icons.",
            ),
          )
        }
      }
    }
  }

  // ---- Export & JSON Import ----

  fun setExportSize(sizePx: Int) {
    _state.update { it.copy(exportSizePx = sizePx) }
  }

  fun clearExportMessage() {
    _state.update { it.copy(exportMessage = null) }
  }

  fun exportToUri(format: ExportFormat, uri: Uri) {
    val snapshot = _state.value
    val pack = snapshot.activePack ?: return
    val icon = snapshot.activeIcon
    val outSize = snapshot.exportSizePx

    _state.update { it.copy(isExporting = true, exportMessage = null) }
    viewModelScope.launch {
      val message = withContext(Dispatchers.IO) {
        try {
          val resolver = getApplication<Application>().contentResolver
          val bytesWritten: Long = when (format) {
            ExportFormat.PackJson -> {
              val json = PackIo.serializePackJson(pack.copy(style = snapshot.style, code = snapshot.code), snapshot.icons)
              val data = json.toByteArray(Charsets.UTF_8)
              resolver.openOutputStream(uri)?.use { it.write(data) }
                ?: error("Could not open destination file for writing.")
              data.size.toLong()
            }
            ExportFormat.SinglePng -> {
              val active = icon ?: error("Select an icon before exporting.")
              val srcBmp = repo.loadIconBitmap(active, outSize)
                ?: error("Source artwork could not be loaded.")
              val localEngine = IconPipelineEngine()
              val result = try {
                localEngine.render(
                  sourceKey = "${active.id}_${active.sourceRef}",
                  sourceBitmap = srcBmp,
                  style = snapshot.style,
                  code = effectiveCodeForIcon(snapshot.code, active),
                  lockedColors = active.lockedColors,
                  remappedColors = active.remappedColors,
                  outputSize = outSize,
                  appName = active.displayName,
                  componentName = active.componentName,
                )
              } finally {
                if (!srcBmp.isRecycled) srcBmp.recycle()
              }
              try {
                resolver.openOutputStream(uri)?.use {
                  PackIo.writeSinglePng(result.bitmap, it)
                } ?: error("Could not open destination file for writing.")
              } finally {
                recycleLayers(result.layers)
                if (!result.bitmap.isRecycled) result.bitmap.recycle()
              }
            }
            ExportFormat.VectorSvg -> {
              val active = icon ?: error("Select an icon before exporting.")
              val srcBmp = repo.loadIconBitmap(active, 256)
                ?: error("Source artwork could not be loaded.")
              val localEngine = IconPipelineEngine()
              val result = try {
                localEngine.render(
                  sourceKey = "${active.id}_${active.sourceRef}",
                  sourceBitmap = srcBmp,
                  style = snapshot.style,
                  code = effectiveCodeForIcon(snapshot.code, active),
                  lockedColors = active.lockedColors,
                  remappedColors = active.remappedColors,
                  outputSize = 256,
                  appName = active.displayName,
                  componentName = active.componentName,
                )
              } finally {
                if (!srcBmp.isRecycled) srcBmp.recycle()
              }
              val svg = try {
                result.emittedSvg ?: SvgTracer.traceToSvg(
                  pixels = result.processedPixels,
                  width = result.width,
                  height = result.height,
                  maxColors = if (snapshot.style.isUnlimitedColors) 0 else snapshot.style.maxDetectedColors.coerceIn(2, 128),
                  cellTarget = 64,
                )
              } finally {
                recycleLayers(result.layers)
                if (!result.bitmap.isRecycled) result.bitmap.recycle()
              }
              val data = svg.toByteArray(Charsets.UTF_8)
              resolver.openOutputStream(uri)?.use { it.write(data) }
                ?: error("Could not open destination file for writing.")
              data.size.toLong()
            }
            ExportFormat.BatchZip -> {
              val localEngine = IconPipelineEngine()
              val rendered = ArrayList<Pair<String, Bitmap>>(snapshot.icons.size)
              try {
                for (item in snapshot.icons) {
                  val src = repo.loadIconBitmap(item, outSize) ?: continue
                  val res = try {
                    localEngine.render(
                      sourceKey = "${item.id}_${item.sourceRef}",
                      sourceBitmap = src,
                      style = snapshot.style,
                      code = effectiveCodeForIcon(snapshot.code, item),
                      lockedColors = item.lockedColors,
                      remappedColors = item.remappedColors,
                      outputSize = outSize,
                      appName = item.displayName,
                      componentName = item.componentName,
                    )
                  } finally {
                    if (!src.isRecycled) src.recycle()
                  }
                  recycleUnusedLayers(res.layers, res.bitmap)
                  rendered.add(item.displayName to res.bitmap)
                }
                if (rendered.isEmpty()) error("No icons were available to export.")
                resolver.openOutputStream(uri)?.use {
                  PackIo.writeBatchZip(rendered, it)
                } ?: error("Could not open destination file for writing.")
              } finally {
                rendered.forEach { if (!it.second.isRecycled) it.second.recycle() }
              }
            }
            ExportFormat.LauncherZip -> {
              val localEngine = IconPipelineEngine()
              val bitmaps = ArrayList<Bitmap>(snapshot.icons.size)
              val layersList = ArrayList<IconPipelineEngine.AdaptiveLayers>(snapshot.icons.size)
              val exportedIcons = ArrayList<PackIconUi>(snapshot.icons.size)
              try {
                for (item in snapshot.icons) {
                  val src = repo.loadIconBitmap(item, outSize) ?: continue
                  val res = try {
                    localEngine.render(
                      sourceKey = "${item.id}_${item.sourceRef}",
                      sourceBitmap = src,
                      style = snapshot.style,
                      code = effectiveCodeForIcon(snapshot.code, item),
                      lockedColors = item.lockedColors,
                      remappedColors = item.remappedColors,
                      outputSize = outSize,
                      appName = item.displayName,
                      componentName = item.componentName,
                    )
                  } finally {
                    if (!src.isRecycled) src.recycle()
                  }
                  bitmaps.add(res.bitmap)
                  layersList.add(res.layers)
                  exportedIcons.add(item)
                }
                if (bitmaps.isEmpty()) error("No icons were available to export.")
                resolver.openOutputStream(uri)?.use {
                  PackIo.writeLauncherPackZip(
                    pack = pack.copy(style = snapshot.style, code = snapshot.code),
                    icons = exportedIcons,
                    bitmaps = bitmaps,
                    out = it,
                    adaptiveLayers = layersList,
                  )
                } ?: error("Could not open destination file for writing.")
              } finally {
                val recycled = HashSet<Bitmap>()
                for (layer in layersList) {
                  if (recycled.add(layer.composite) && !layer.composite.isRecycled) layer.composite.recycle()
                  if (recycled.add(layer.foreground) && !layer.foreground.isRecycled) layer.foreground.recycle()
                  if (recycled.add(layer.background) && !layer.background.isRecycled) layer.background.recycle()
                  if (recycled.add(layer.monochrome) && !layer.monochrome.isRecycled) layer.monochrome.recycle()
                }
                for (bmp in bitmaps) {
                  if (recycled.add(bmp) && !bmp.isRecycled) bmp.recycle()
                }
              }
            }
          }
          val kb = String.format("%.1f KB", bytesWritten / 1024f)
          ExportMessage(false, "${format.label} saved", "Wrote $kb locally.")
        } catch (e: Exception) {
          ExportMessage(
            true,
            "Export failed",
            e.message ?: "Could not save ${format.label}.",
          )
        }
      }
      _state.update { it.copy(isExporting = false, exportMessage = message) }
    }
  }

  fun importPackJson(uri: Uri) {
    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) {
        try {
          val raw = getApplication<Application>().contentResolver
            .openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: return@withContext Result.failure(IllegalArgumentException("Could not read selected file."))
          PackIo.parsePackJson(raw)
        } catch (e: Exception) {
          Result.failure(IllegalArgumentException("Could not read pack.json: ${e.message}"))
        }
      }
      result.onSuccess { imported ->
        val newId = repo.createPack(
          name = imported.name,
          style = imported.style,
          code = imported.code,
          seedSamples = imported.sampleRefs.isEmpty(),
        )
        for ((_, ref) in imported.sampleRefs) {
          val sample = SampleIconKey.entries.firstOrNull { it.key == ref } ?: continue
          repo.addSampleIcon(newId, sample)
        }
        selectPack(newId)
        _state.update {
          it.copy(
            exportMessage = ExportMessage(false, "Pack imported", "Loaded '${imported.name}' with saved style and rules.")
          )
        }
      }.onFailure { err ->
        _state.update {
          it.copy(
            exportMessage = ExportMessage(
              true,
              "Invalid pack.json",
              err.message ?: "Check that the file was exported by Zushiki.",
            )
          )
        }
      }
    }
  }

  // ---- Background Render & Thumbnail Caching ----

  private fun scheduleRender(immediate: Boolean, saveSnapshotOnSuccess: Boolean = false) {
    renderJob?.cancel()
    renderJob = viewModelScope.launch {
      if (!immediate) delay(28)
      val snap = _state.value
      val icon = snap.activeIcon ?: return@launch
      _state.update { it.copy(isRendering = true) }

      val activeEffectiveCode = effectiveCodeForIcon(snap.code, icon)
      val result = withContext(Dispatchers.Default) {
        val srcBmp = repo.loadIconBitmap(icon, 256) ?: return@withContext null
        val res = try {
          engine.render(
            sourceKey = "${icon.id}_${icon.sourceRef}",
            sourceBitmap = srcBmp,
            style = snap.style,
            code = activeEffectiveCode,
            lockedColors = icon.lockedColors,
            remappedColors = icon.remappedColors,
            outputSize = 256,
            appName = icon.displayName,
            componentName = icon.componentName,
            isCancelled = { renderJob?.isCancelled == true },
          )
        } finally {
          if (!srcBmp.isRecycled) srcBmp.recycle()
        }
        val beforeBmp = Bitmap.createBitmap(res.width, res.height, Bitmap.Config.ARGB_8888).apply {
          setPixels(res.sourcePixels, 0, res.width, 0, 0, res.width, res.height)
        }
        res to beforeBmp
      } ?: run {
        _state.update { it.copy(isRendering = false) }
        return@launch
      }

      val (res, beforeBmp) = result
      val curCode = _state.value.code
      val nextCode = if (!icon.hasScriptOverride && curCode.enabled && res.codeError == null) {
        curCode.copy(
          lastWorkingSource = curCode.source,
          lastWorkingMode = curCode.mode,
        )
      } else {
        curCode
      }
      val updatedOverrideIcon = if (icon.hasScriptOverride && res.codeError == null) {
        val latest = _state.value.icons.firstOrNull { it.id == icon.id } ?: icon
        if (latest.hasScriptOverride && latest.overrideLastWorkingSource != latest.overrideCodeSource) {
          latest.copy(overrideLastWorkingSource = latest.overrideCodeSource)
        } else {
          null
        }
      } else {
        null
      }

      lastSourcePixels = res.sourcePixels
      lastProcessedPixels = res.processedPixels
      lastRenderW = res.width
      lastRenderH = res.height

      _state.update {
        val shown = selectLayerBitmap(res.layers, it.layerView) ?: res.bitmap
        val refreshedInspect = it.inspectedPixel?.let { prev ->
          val ix = prev.x.coerceIn(0, (res.width - 1).coerceAtLeast(0))
          val iy = prev.y.coerceIn(0, (res.height - 1).coerceAtLeast(0))
          val idx = iy * res.width + ix
          if (idx < res.processedPixels.size) {
            val outPx = res.processedPixels[idx]
            val srcPx = if (idx < res.sourcePixels.size) res.sourcePixels[idx] else outPx
            val lch = ColorMath.argbToOklch(if ((outPx ushr 24) >= 8) outPx else srcPx)
            val bw = res.pixelInfo.blockWidth.coerceAtLeast(1)
            val bh = res.pixelInfo.blockHeight.coerceAtLeast(1)
            prev.copy(
              x = ix,
              y = iy,
              gridX = ix / bw,
              gridY = iy / bh,
              argb = outPx,
              sourceArgb = srcPx,
              l = lch[0],
              c = lch[1],
              h = lch[2],
              locked = it.activeIcon?.lockedColors?.get(srcPx or 0xFF000000.toInt()) == true,
            )
          } else null
        }
        val nextIcons = if (updatedOverrideIcon != null) {
          it.icons.map { ic -> if (ic.id == updatedOverrideIcon.id) updatedOverrideIcon else ic }
        } else {
          it.icons
        }
        it.copy(
          icons = nextIcons,
          previewBitmap = shown,
          adaptiveLayers = res.layers,
          beforeBitmap = beforeBmp,
          detectedSwatches = res.swatches,
          pixelInfo = res.pixelInfo,
          subjectInfo = res.subjectInfo,
          inspectedPixel = refreshedInspect,
          metrics = res.metrics,
          codeError = res.codeError,
          code = nextCode,
          isRendering = false,
        )
      }
      if (updatedOverrideIcon != null) {
        repo.saveIconOverrides(updatedOverrideIcon)
      }
      if (saveSnapshotOnSuccess && activeEffectiveCode.enabled && res.codeError == null) {
        repo.saveCodeSnapshot(
          packId = snap.activePackId,
          mode = activeEffectiveCode.mode,
          source = activeEffectiveCode.source,
          label = "${activeEffectiveCode.mode.label} (${String.format("%.1f ms", res.metrics.totalMs)})",
        )
      }
      scheduleThumbnails()
    }
  }

  private fun scheduleThumbnails() {
    thumbJob?.cancel()
    thumbJob = viewModelScope.launch {
      delay(80)
      val snap = _state.value
      val map = withContext(Dispatchers.Default) {
        val out = HashMap<Long, Bitmap>(snap.icons.size)
        for (item in snap.icons) {
          if (thumbJob?.isCancelled == true) break
          val src = repo.loadIconBitmap(item, 128) ?: continue
          val res = try {
            thumbEngine.render(
              sourceKey = "${item.id}_${item.sourceRef}",
              sourceBitmap = src,
              style = snap.style,
              code = effectiveCodeForIcon(snap.code, item),
              lockedColors = item.lockedColors,
              remappedColors = item.remappedColors,
              outputSize = 128,
              appName = item.displayName,
              componentName = item.componentName,
              isCancelled = { thumbJob?.isCancelled == true },
            )
          } finally {
            if (!src.isRecycled) src.recycle()
          }
          recycleUnusedLayers(res.layers, res.bitmap)
          out[item.id] = res.bitmap
        }
        out
      }
      if (thumbJob?.isCancelled != true) {
        _state.update { it.copy(thumbnails = map) }
      } else {
        map.values.forEach { if (!it.isRecycled) it.recycle() }
      }
    }
  }

  private fun recycleLayers(layers: IconPipelineEngine.AdaptiveLayers) {
    if (!layers.composite.isRecycled) layers.composite.recycle()
    if (!layers.foreground.isRecycled) layers.foreground.recycle()
    if (!layers.background.isRecycled) layers.background.recycle()
    if (!layers.monochrome.isRecycled) layers.monochrome.recycle()
  }

  private fun recycleUnusedLayers(layers: IconPipelineEngine.AdaptiveLayers, keep: Bitmap) {
    if (layers.composite !== keep && !layers.composite.isRecycled) layers.composite.recycle()
    if (layers.foreground !== keep && !layers.foreground.isRecycled) layers.foreground.recycle()
    if (layers.background !== keep && !layers.background.isRecycled) layers.background.recycle()
    if (layers.monochrome !== keep && !layers.monochrome.isRecycled) layers.monochrome.recycle()
  }

  private fun schedulePersistPack() {
    persistJob?.cancel()
    persistJob = viewModelScope.launch {
      delay(250)
      val s = _state.value
      if (s.activePackId != 0L) {
        repo.savePackState(s.activePackId, s.style, s.code)
      }
    }
  }
}
