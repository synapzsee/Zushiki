package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.IconPackUi
import com.example.model.InstalledAppItem
import com.example.model.PackIconUi
import com.example.model.SampleIconKey

@Composable
fun PackScreen(
  packs: List<IconPackUi>,
  activePack: IconPackUi?,
  icons: List<PackIconUi>,
  activeIconId: Long,
  thumbnails: Map<Long, Bitmap>,
  isScanningApps: Boolean,
  installedApps: List<InstalledAppItem>,
  onSelectPack: (Long) -> Unit,
  onCreatePack: (String) -> Unit,
  onRenamePack: (String) -> Unit,
  onDuplicatePack: () -> Unit,
  onDeletePack: () -> Unit,
  onSelectIcon: (Long) -> Unit,
  onDeleteIcon: (Long) -> Unit,
  onAddSample: (SampleIconKey) -> Unit,
  onPickImage: () -> Unit,
  onScanApps: () -> Unit,
  onDismissScannedApps: () -> Unit,
  onImportApps: (List<InstalledAppItem>) -> Unit,
  modifier: Modifier = Modifier,
) {
  var showPackMenu by remember { mutableStateOf(false) }
  var showNewDialog by remember { mutableStateOf(false) }
  var showRenameDialog by remember { mutableStateOf(false) }
  var showSampleDialog by remember { mutableStateOf(false) }
  var launcherGridMode by remember { mutableStateOf(false) }
  var nameInput by remember { mutableStateOf("") }

  if (showNewDialog) {
    AlertDialog(
      onDismissRequest = { showNewDialog = false },
      title = { Text("New icon pack") },
      text = {
        OutlinedTextField(
          value = nameInput,
          onValueChange = { nameInput = it },
          label = { Text("Pack name") },
          singleLine = true,
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            onCreatePack(nameInput.ifBlank { "Custom Pack" })
            nameInput = ""
            showNewDialog = false
          }
        ) { Text("Create") }
      },
      dismissButton = {
        TextButton(onClick = { showNewDialog = false }) { Text("Cancel") }
      },
    )
  }

  if (showRenameDialog && activePack != null) {
    AlertDialog(
      onDismissRequest = { showRenameDialog = false },
      title = { Text("Rename pack") },
      text = {
        OutlinedTextField(
          value = nameInput,
          onValueChange = { nameInput = it },
          label = { Text("Pack name") },
          singleLine = true,
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            onRenamePack(nameInput)
            showRenameDialog = false
          }
        ) { Text("Save") }
      },
      dismissButton = {
        TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") }
      },
    )
  }

  if (showSampleDialog) {
    AlertDialog(
      onDismissRequest = { showSampleDialog = false },
      title = { Text("Add built-in sample") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          SampleIconKey.entries.forEach { sample ->
            Surface(
              shape = RoundedCornerShape(8.dp),
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable {
                  onAddSample(sample)
                  showSampleDialog = false
                },
            ) {
              Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)) {
                Text(sample.displayName, style = MaterialTheme.typography.titleSmall)
                Text(
                  sample.summary,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showSampleDialog = false }) { Text("Close") }
      },
    )
  }

  if (installedApps.isNotEmpty() || isScanningApps) {
    InstalledAppsDialog(
      apps = installedApps,
      existingComponents = remember(icons) { icons.mapTo(HashSet()) { it.componentName } },
      isBusy = isScanningApps,
      onDismiss = onDismissScannedApps,
      onImport = onImportApps,
    )
  }

  Column(
    modifier = modifier.fillMaxSize().padding(top = 8.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Active pack selector, launcher grid toggle & CRUD menu
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = activePack?.name ?: "No pack",
          style = MaterialTheme.typography.titleLarge,
          color = MaterialTheme.colorScheme.onBackground,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = "${icons.size} icons · shared style and safe zone apply to all",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
          onClick = { launcherGridMode = !launcherGridMode },
          modifier = Modifier.testTag("launcher_preview_toggle"),
        ) {
          Icon(
            Icons.Outlined.Apps,
            contentDescription = "Toggle launcher grid preview",
            tint = if (launcherGridMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Box {
          IconButton(onClick = { showPackMenu = true }, modifier = Modifier.testTag("pack_menu_button")) {
            Icon(Icons.Outlined.MoreVert, contentDescription = "Pack options")
          }
          DropdownMenu(expanded = showPackMenu, onDismissRequest = { showPackMenu = false }) {
            DropdownMenuItem(
              text = { Text("New pack") },
              leadingIcon = { Icon(Icons.Outlined.Add, contentDescription = null) },
              onClick = {
                showPackMenu = false
                nameInput = ""
                showNewDialog = true
              },
            )
            DropdownMenuItem(
              text = { Text("Rename pack") },
              leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
              onClick = {
                showPackMenu = false
                nameInput = activePack?.name.orEmpty()
                showRenameDialog = true
              },
            )
            DropdownMenuItem(
              text = { Text("Duplicate pack") },
              leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
              onClick = {
                showPackMenu = false
                onDuplicatePack()
              },
            )
            DropdownMenuItem(
              text = { Text("Delete pack") },
              leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
              enabled = packs.size > 1,
              onClick = {
                showPackMenu = false
                onDeletePack()
              },
            )
          }
        }
      }
    }

    // Saved pack quick switcher chips
    if (packs.size > 1) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        packs.forEach { pack ->
          FilterChip(
            selected = pack.id == activePack?.id,
            onClick = { onSelectPack(pack.id) },
            label = { Text(pack.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
          )
        }
      }
    }

    // Import + Samples + Scan device apps row
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      OutlinedButton(
        onClick = onPickImage,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
        modifier = Modifier.weight(1f).testTag("import_image_button"),
      ) {
        Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(4.dp))
        Text("Import", maxLines = 1)
      }
      OutlinedButton(
        onClick = { showSampleDialog = true },
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
        modifier = Modifier.weight(1f).testTag("add_sample_button"),
      ) {
        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(4.dp))
        Text("Samples", maxLines = 1)
      }
      OutlinedButton(
        onClick = onScanApps,
        enabled = !isScanningApps,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
        modifier = Modifier.weight(1f).testTag("scan_apps_button"),
      ) {
        Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(4.dp))
        Text("Scan apps", maxLines = 1)
      }
    }

    // Icon grid (normal pack list or simulated launcher home screen grid)
    val columns = if (launcherGridMode) 4 else 3
    Surface(
      color = if (launcherGridMode) Color(0xFF151C24) else Color.Transparent,
      shape = RoundedCornerShape(14.dp),
      modifier = Modifier.weight(1f).fillMaxWidth(),
    ) {
      LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        contentPadding = PaddingValues(if (launcherGridMode) 14.dp else 2.dp),
        horizontalArrangement = Arrangement.spacedBy(if (launcherGridMode) 12.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(if (launcherGridMode) 16.dp else 10.dp),
        modifier = Modifier.fillMaxSize(),
      ) {
        items(icons, key = { it.id }) { icon ->
          val isSelected = icon.id == activeIconId
          val thumb = thumbnails[icon.id]

          if (launcherGridMode) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable { onSelectIcon(icon.id) }
                .padding(4.dp),
            ) {
              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .aspectRatio(1f),
                contentAlignment = Alignment.Center,
              ) {
                if (thumb != null) {
                  Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = icon.displayName,
                    modifier = Modifier.fillMaxSize(),
                    filterQuality = FilterQuality.Low,
                  )
                }
              }
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                text = icon.displayName,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFE8ECF0),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
              )
            }
          } else {
            Surface(
              color = MaterialTheme.colorScheme.surface,
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier
                .border(
                  width = if (isSelected) 2.dp else 1.dp,
                  color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                  shape = RoundedCornerShape(12.dp),
                )
                .clip(RoundedCornerShape(12.dp))
                .clickable { onSelectIcon(icon.id) }
                .testTag("pack_icon_${icon.id}"),
            ) {
              Column(
                modifier = Modifier.padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f),
                  contentAlignment = Alignment.Center,
                ) {
                  if (thumb != null) {
                    Image(
                      bitmap = thumb.asImageBitmap(),
                      contentDescription = icon.displayName,
                      modifier = Modifier.fillMaxSize().padding(2.dp),
                      filterQuality = FilterQuality.Low,
                    )
                  }
                }
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(
                    text = icon.displayName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 2.dp),
                  )
                  if (icons.size > 1) {
                    IconButton(onClick = { onDeleteIcon(icon.id) }) {
                      Icon(
                        Icons.Outlined.DeleteOutline,
                        contentDescription = "Remove ${icon.displayName}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                      )
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun InstalledAppsDialog(
  apps: List<InstalledAppItem>,
  existingComponents: Set<String>,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onImport: (List<InstalledAppItem>) -> Unit,
) {
  var query by remember { mutableStateOf("") }
  val selected = remember(apps) { mutableStateMapOf<String, Boolean>() }

  val filtered = remember(apps, query) {
    val q = query.trim().lowercase()
    if (q.isEmpty()) apps
    else apps.filter {
      it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
    }
  }
  val selectableFiltered = remember(filtered, existingComponents) {
    filtered.filter { it.componentName !in existingComponents }
  }
  val chosenCount = apps.count { selected[it.componentName] == true }

  AlertDialog(
    onDismissRequest = { if (!isBusy) onDismiss() },
    title = { Text("Import installed apps") },
    text = {
      if (isBusy && apps.isEmpty()) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
          Text("Scanning launcher apps on this device...")
        }
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Filter by name or package") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("app_scan_search_input"),
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "${filtered.size} found",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
              onClick = {
                val allSelected = selectableFiltered.isNotEmpty() &&
                  selectableFiltered.all { selected[it.componentName] == true }
                selectableFiltered.forEach { app ->
                  selected[app.componentName] = !allSelected
                }
              },
              enabled = selectableFiltered.isNotEmpty() && !isBusy,
              modifier = Modifier.testTag("app_scan_select_all_button"),
            ) {
              val allSelected = selectableFiltered.isNotEmpty() &&
                selectableFiltered.all { selected[it.componentName] == true }
              Text(if (allSelected) "Clear" else "Select all")
            }
          }
          LazyColumn(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(max = 280.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            items(filtered, key = { it.componentName }) { app ->
              val alreadyAdded = app.componentName in existingComponents
              val isChecked = alreadyAdded || selected[app.componentName] == true
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(8.dp))
                  .clickable(enabled = !alreadyAdded && !isBusy) {
                    selected[app.componentName] = !(selected[app.componentName] == true)
                  }
                  .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Checkbox(
                  checked = isChecked,
                  onCheckedChange = { checked ->
                    if (!alreadyAdded && !isBusy) selected[app.componentName] = checked
                  },
                  enabled = !alreadyAdded && !isBusy,
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = app.label,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text = buildString {
                      append(if (app.isAdaptiveSource) "Adaptive source" else "Legacy icon")
                      if (alreadyAdded) append(" · In pack")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
            }
          }
        }
      }
    },
    confirmButton = {
      if (isBusy && apps.isNotEmpty()) {
        TextButton(onClick = {}, enabled = false) { Text("Importing...") }
      } else {
        TextButton(
          onClick = {
            val toImport = apps.filter {
              selected[it.componentName] == true && it.componentName !in existingComponents
            }
            onImport(toImport)
          },
          enabled = chosenCount > 0 && !isBusy,
          modifier = Modifier.testTag("app_scan_import_button"),
        ) {
          Text(if (chosenCount > 0) "Import ($chosenCount)" else "Import")
        }
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, enabled = !isBusy) { Text("Cancel") }
    },
  )
}
