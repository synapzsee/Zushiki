package com.example.ui

import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.io.PackIo
import com.example.model.AppTab
import com.example.model.CodeModeType
import com.example.model.ExportFormat
import com.example.model.PerfMetrics
import com.example.model.ThemeMode
import com.example.ui.components.PreviewCanvas
import com.example.ui.screens.CodeScreen
import com.example.ui.screens.ExportScreen
import com.example.ui.screens.PackScreen
import com.example.ui.screens.StyleScreen
import com.example.ui.theme.MonoReadoutStyle
import com.example.ui.theme.ZushikiTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZushikiApp(viewModel: StudioViewModel) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  var showThemeSheet by remember { mutableStateOf(false) }
  var showPerfSheet by remember { mutableStateOf(false) }
  var pendingExportFormat by remember { mutableStateOf<ExportFormat?>(null) }

  // Return to Style tab on system back when browsing secondary tabs.
  BackHandler(enabled = state.currentTab != AppTab.Style) {
    viewModel.selectTab(AppTab.Style)
  }

  val photoPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickVisualMedia(),
  ) { uri: Uri? ->
    if (uri != null) {
      val name = "Imported ${state.icons.size + 1}"
      viewModel.importImage(uri, name)
    }
  }

  val importJsonLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri: Uri? ->
    if (uri != null) {
      viewModel.importPackJson(uri)
    }
  }

  val exportPngLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("image/png"),
  ) { uri: Uri? ->
    if (uri != null) viewModel.exportToUri(ExportFormat.SinglePng, uri)
    pendingExportFormat = null
  }

  val exportZipLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("application/zip"),
  ) { uri: Uri? ->
    val fmt = pendingExportFormat ?: ExportFormat.BatchZip
    if (uri != null) viewModel.exportToUri(fmt, uri)
    pendingExportFormat = null
  }

  val exportSvgLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("image/svg+xml"),
  ) { uri: Uri? ->
    if (uri != null) viewModel.exportToUri(ExportFormat.VectorSvg, uri)
    pendingExportFormat = null
  }

  val exportJsonLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("application/json"),
  ) { uri: Uri? ->
    if (uri != null) viewModel.exportToUri(ExportFormat.PackJson, uri)
    pendingExportFormat = null
  }

  fun launchExport(format: ExportFormat) {
    val packSlug = PackIo.sanitizeDrawableName(state.activePack?.name ?: "zushiki_pack")
    val iconSlug = PackIo.sanitizeDrawableName(state.activeIcon?.displayName ?: "icon")
    pendingExportFormat = format
    when (format) {
      ExportFormat.SinglePng -> exportPngLauncher.launch("${iconSlug}_${state.exportSizePx}.png")
      ExportFormat.BatchZip -> exportZipLauncher.launch("${packSlug}_icons.zip")
      ExportFormat.LauncherZip -> exportZipLauncher.launch("${packSlug}_launcher.zip")
      ExportFormat.VectorSvg -> exportSvgLauncher.launch("$iconSlug.svg")
      ExportFormat.PackJson -> exportJsonLauncher.launch("${packSlug}.pack.json")
    }
  }

  ZushikiTheme(themeMode = state.themeMode) {
    if (showThemeSheet) {
      ThemeSheet(
        selected = state.themeMode,
        onSelect = { mode ->
          viewModel.setThemeMode(mode)
          showThemeSheet = false
        },
        onDismiss = { showThemeSheet = false },
      )
    }

    if (showPerfSheet) {
      PerfBreakdownSheet(
        metrics = state.metrics,
        onDismiss = { showPerfSheet = false },
      )
    }

    Scaffold(
      contentWindowInsets = WindowInsets.safeDrawing,
      containerColor = MaterialTheme.colorScheme.background,
      topBar = {
        TopAppBar(
          colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            titleContentColor = MaterialTheme.colorScheme.onBackground,
          ),
          title = {
            Column {
              Text(
                text = "Zushiki",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              val sub = listOfNotNull(
                state.activePack?.name,
                state.activeIcon?.displayName,
              ).joinToString(" · ")
              if (sub.isNotEmpty()) {
                Text(
                  text = sub,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          },
          actions = {
            IconButton(
              onClick = viewModel::undo,
              enabled = state.canUndo,
              modifier = Modifier.testTag("undo_button"),
            ) {
              Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = "Undo")
            }
            IconButton(
              onClick = viewModel::redo,
              enabled = state.canRedo,
              modifier = Modifier.testTag("redo_button"),
            ) {
              Icon(Icons.AutoMirrored.Outlined.Redo, contentDescription = "Redo")
            }
            IconButton(
              onClick = { showThemeSheet = true },
              modifier = Modifier.testTag("theme_button"),
            ) {
              Icon(Icons.Outlined.Contrast, contentDescription = "Switch workspace theme")
            }
          },
        )
      },
      bottomBar = {
        NavigationBar(
          containerColor = MaterialTheme.colorScheme.surface,
        ) {
          AppTab.entries.forEach { tab ->
            val selected = state.currentTab == tab
            val icon = when (tab) {
              AppTab.Style -> if (selected) Icons.Filled.Palette else Icons.Outlined.Palette
              AppTab.Code -> if (selected) Icons.Filled.Code else Icons.Outlined.Code
              AppTab.Pack -> if (selected) Icons.Filled.FolderOpen else Icons.Outlined.FolderOpen
              AppTab.Export -> if (selected) Icons.Filled.IosShare else Icons.Outlined.IosShare
            }
            NavigationBarItem(
              selected = selected,
              onClick = { viewModel.selectTab(tab) },
              icon = { Icon(icon, contentDescription = tab.label) },
              label = { Text(tab.label) },
              modifier = Modifier.testTag("nav_${tab.name.lowercase()}"),
            )
          }
        }
      },
    ) { innerPadding ->
      Box(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding),
        contentAlignment = Alignment.TopCenter,
      ) {
        Column(
          modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 600.dp)
            .padding(horizontal = 16.dp),
        ) {
          // Sticky preview stays visible while tweaking visual rules or code.
          if (state.currentTab == AppTab.Style || state.currentTab == AppTab.Code) {
            PreviewCanvas(
              previewBitmap = state.previewBitmap,
              beforeBitmap = state.beforeBitmap,
              backdrop = state.previewBackdrop,
              showBeforeAfter = state.showBeforeAfter,
              splitFraction = state.splitFraction,
              adaptiveMode = state.style.adaptiveMode,
              layerView = state.layerView,
              showSafeZoneGuide = state.showSafeZoneGuide,
              pixelInfo = state.pixelInfo,
              pixelInspectMode = state.pixelInspectMode,
              inspectedPixel = state.inspectedPixel,
              packIcons = state.icons,
              activeIconId = state.activeIconId,
              thumbnails = state.thumbnails,
              metrics = state.metrics,
              iconName = state.activeIcon?.displayName ?: "icon",
              onCycleBackdrop = viewModel::cycleBackdrop,
              onToggleCompare = viewModel::toggleBeforeAfter,
              onToggleSafeZoneGuide = viewModel::toggleSafeZoneGuide,
              onTogglePixelInspect = viewModel::togglePixelInspectMode,
              onInspectPixel = viewModel::inspectPixelAt,
              onToggleInspectLock = viewModel::toggleSwatchLock,
              onSelectLayerView = viewModel::setLayerView,
              onSelectIcon = viewModel::selectIcon,
              onSplitChange = viewModel::setSplitFraction,
              onOpenPerf = { showPerfSheet = true },
            )
          }

          when (state.currentTab) {
            AppTab.Style -> {
              val activeEffectiveCode = if (state.activeIconHasScriptOverride) {
                state.activeIcon?.overrideCodeMode
              } else if (state.code.enabled) {
                state.code.mode
              } else {
                null
              }
              StyleScreen(
                style = state.style,
                swatches = state.detectedSwatches,
                pixelInfo = state.pixelInfo,
                subjectInfo = state.subjectInfo,
                codeEnabled = activeEffectiveCode != null,
                jsModeActive = activeEffectiveCode == CodeModeType.JavaScript,
                hasAnyPackOverrides = state.hasAnyPackOverrides,
                onSelectPalette = viewModel::selectPalettePreset,
                onUpdateStyle = viewModel::updateStyle,
                onToggleSwatchLock = viewModel::toggleSwatchLock,
                onRemapSwatch = viewModel::remapSwatch,
                onClearOverrides = viewModel::clearIconOverrides,
                onSyncAllIcons = viewModel::syncAllIconsToPackStyle,
                onJumpToCode = { viewModel.selectTab(AppTab.Code) },
                modifier = Modifier.weight(1f),
              )
            }

            AppTab.Code -> CodeScreen(
              code = state.editorCode,
              error = state.codeError,
              scope = state.codeScope,
              activeIconName = state.activeIcon?.displayName.orEmpty(),
              activeIconHasOverride = state.activeIconHasScriptOverride,
              onScopeChange = viewModel::setCodeScope,
              onResetOverride = viewModel::resetIconScriptOverride,
              onModeChange = viewModel::setCodeModeType,
              onSourceChange = viewModel::updateCodeSource,
              onRun = viewModel::runCode,
              onRollback = viewModel::rollbackToLastWorkingCode,
              onExitToVisual = viewModel::exitCodeToVisual,
              onToggleAutoRun = viewModel::toggleCodeAutoRun,
              onLoadPreset = viewModel::loadCodePreset,
              modifier = Modifier.weight(1f),
            )

            AppTab.Pack -> PackScreen(
              packs = state.packs,
              activePack = state.activePack,
              icons = state.icons,
              activeIconId = state.activeIconId,
              thumbnails = state.thumbnails,
              isScanningApps = state.isScanningApps,
              installedApps = state.installedApps,
              onSelectPack = viewModel::selectPack,
              onCreatePack = viewModel::createPack,
              onRenamePack = viewModel::renameActivePack,
              onDuplicatePack = viewModel::duplicateActivePack,
              onDeletePack = viewModel::deleteActivePack,
              onSelectIcon = { id ->
                viewModel.selectIcon(id)
                viewModel.selectTab(AppTab.Style)
              },
              onDeleteIcon = viewModel::deleteIcon,
              onAddSample = viewModel::addSampleIcon,
              onPickImage = {
                photoPicker.launch(
                  PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
              },
              onScanApps = viewModel::scanDeviceApps,
              onDismissScannedApps = viewModel::clearScannedApps,
              onImportApps = viewModel::importInstalledApps,
              modifier = Modifier.weight(1f),
            )

            AppTab.Export -> ExportScreen(
              packName = state.activePack?.name ?: "Pack",
              iconCount = state.icons.size,
              activeIconName = state.activeIcon?.displayName ?: "Icon",
              adaptiveMode = state.style.adaptiveMode,
              exportSizePx = state.exportSizePx,
              isExporting = state.isExporting,
              message = state.exportMessage,
              onSelectSize = viewModel::setExportSize,
              onTriggerExport = ::launchExport,
              onImportPackJson = {
                importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
              },
              onDismissMessage = viewModel::clearExportMessage,
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeSheet(
  selected: ThemeMode,
  onSelect: (ThemeMode) -> Unit,
  onDismiss: () -> Unit,
) {
  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 20.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text("Workspace theme", style = MaterialTheme.typography.titleMedium)
      Text(
        "Neutral dark studio keeps icon colors easy to judge.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp),
      )
      ThemeMode.entries.forEach { mode ->
        val enabled = mode != ThemeMode.Dynamic || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          RadioButton(
            selected = selected == mode,
            onClick = { if (enabled) onSelect(mode) },
            enabled = enabled,
          )
          Column(modifier = Modifier.padding(start = 8.dp)) {
            Text(
              text = mode.label,
              style = MaterialTheme.typography.bodyLarge,
              color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!enabled) {
              Text(
                text = "Available on Android 12 or newer.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
      Box(modifier = Modifier.padding(bottom = 16.dp))
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PerfBreakdownSheet(
  metrics: PerfMetrics,
  onDismiss: () -> Unit,
) {
  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 20.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text("Measured pipeline timings", style = MaterialTheme.typography.titleMedium)
      PerfRow("Backend", metrics.backendUsed)
      PerfRow("Proxy / output", "${metrics.proxySize}px -> ${metrics.outputSize}px")
      PerfRow("Stage cache hit", if (metrics.cacheHit) "Yes" else "No")
      PerfRow("AGSL (API 33+)", if (metrics.agslAvailable) "Available" else "Unavailable (CPU fallback)")
      HorizontalDivider(color = MaterialTheme.colorScheme.outline)
      PerfRow("Color detection (Wu)", String.format("%.2f ms", metrics.detectMs))
      PerfRow("Guided filter", String.format("%.2f ms", metrics.filterMs))
      PerfRow("OKLab-SLIC", String.format("%.2f ms", metrics.slicMs))
      PerfRow("Edges + 1+JFA SDF", String.format("%.2f ms", metrics.sdfMs))
      PerfRow("Script / AGSL pass", String.format("%.2f ms", metrics.scriptMs))
      PerfRow("Compose + remap", String.format("%.2f ms", metrics.renderMs))
      HorizontalDivider(color = MaterialTheme.colorScheme.outline)
      PerfRow("Total frame time", String.format("%.2f ms", metrics.totalMs))
      Box(modifier = Modifier.padding(bottom = 20.dp))
    }
  }
}

@Composable
private fun PerfRow(label: String, value: String) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MonoReadoutStyle, color = MaterialTheme.colorScheme.onSurface)
  }
}
