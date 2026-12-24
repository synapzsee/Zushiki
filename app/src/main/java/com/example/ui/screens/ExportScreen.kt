package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.ExportFormat
import com.example.model.ExportMessage
import com.example.ui.theme.MonoReadoutStyle

@Composable
fun ExportScreen(
  packName: String,
  iconCount: Int,
  activeIconName: String,
  adaptiveMode: Boolean,
  exportSizePx: Int,
  isExporting: Boolean,
  message: ExportMessage?,
  onSelectSize: (Int) -> Unit,
  onTriggerExport: (ExportFormat) -> Unit,
  onImportPackJson: () -> Unit,
  onDismissMessage: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val sizes = listOf(192, 256, 512, 1024)

  LazyColumn(
    modifier = modifier.fillMaxWidth(),
    contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = "Export $packName",
          style = MaterialTheme.typography.titleLarge,
          color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
          text = "$iconCount icons in pack · active: $activeIconName",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    if (message != null) {
      item {
        Surface(
          color = if (message.isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth().testTag("export_status_banner"),
        ) {
          Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector = if (message.isError) Icons.Outlined.ErrorOutline else Icons.Outlined.CheckCircle,
              contentDescription = null,
              tint = if (message.isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = message.title,
                style = MaterialTheme.typography.labelLarge,
                color = if (message.isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
              )
              Text(
                text = message.detail,
                style = MaterialTheme.typography.bodySmall,
                color = if (message.isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
              )
            }
            TextButton(onClick = onDismissMessage) {
              Text("Dismiss")
            }
          }
        }
      }
    }

    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("PNG output size", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          sizes.forEach { size ->
            FilterChip(
              selected = exportSizePx == size,
              onClick = { onSelectSize(size) },
              label = { Text("${size}px", style = MonoReadoutStyle) },
              modifier = Modifier.testTag("export_size_$size"),
            )
          }
        }
      }
    }

    if (isExporting) {
      item {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier.padding(vertical = 4.dp),
        ) {
          CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
          Text("Rendering and writing file locally...", style = MaterialTheme.typography.bodyMedium)
        }
      }
    }

    item { HorizontalDivider(color = MaterialTheme.colorScheme.outline) }

    item {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ExportOptionRow(
          icon = Icons.Outlined.Image,
          title = "Single icon PNG",
          subtitle = "Saves '$activeIconName' at ${exportSizePx}x${exportSizePx} px.",
          enabled = !isExporting,
          tag = "export_png_button",
          onClick = { onTriggerExport(ExportFormat.SinglePng) },
        )
        ExportOptionRow(
          icon = Icons.Outlined.Archive,
          title = "Batch icons ZIP",
          subtitle = "All $iconCount styled icons as clean flat PNG files.",
          enabled = !isExporting,
          tag = "export_batch_zip_button",
          onClick = { onTriggerExport(ExportFormat.BatchZip) },
        )
        ExportOptionRow(
          icon = Icons.Outlined.Widgets,
          title = "Launcher pack ZIP",
          subtitle = if (adaptiveMode) {
            "Exports fallback PNGs, adaptive _fg/_bg/_mono layers, mipmap-anydpi-v26 XMLs, plus appfilter.xml and icon_pack.xml."
          } else {
            "Total Launcher and Icon Packer layout with appfilter.xml, appmap.xml, drawable.xml, and icon_pack.xml."
          },
          enabled = !isExporting,
          tag = "export_launcher_zip_button",
          onClick = { onTriggerExport(ExportFormat.LauncherZip) },
        )
        ExportOptionRow(
          icon = Icons.Outlined.Code,
          title = "Vector SVG",
          subtitle = "Layered color-stack SVG traced locally from '$activeIconName'.",
          enabled = !isExporting,
          tag = "export_svg_button",
          onClick = { onTriggerExport(ExportFormat.VectorSvg) },
        )
        ExportOptionRow(
          icon = Icons.Outlined.DataObject,
          title = "Reusable pack.json",
          subtitle = "Saves palette, shape, border, filter, and Code Mode script for sharing or re-import.",
          enabled = !isExporting,
          tag = "export_json_button",
          onClick = { onTriggerExport(ExportFormat.PackJson) },
        )
      }
    }

    item { HorizontalDivider(color = MaterialTheme.colorScheme.outline) }

    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Import config", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(
          onClick = onImportPackJson,
          enabled = !isExporting,
          modifier = Modifier.fillMaxWidth().testTag("import_json_button"),
        ) {
          Icon(Icons.Outlined.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(8.dp))
          Text("Import pack.json")
        }
        Text(
          text = "Uses Android Storage Access Framework. No storage permission is needed.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun ExportOptionRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  enabled: Boolean,
  tag: String,
  onClick: () -> Unit,
) {
  Surface(
    color = MaterialTheme.colorScheme.surface,
    shape = RoundedCornerShape(12.dp),
    modifier = Modifier
      .fillMaxWidth()
      .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
      .clip(RoundedCornerShape(12.dp))
      .clickable(enabled = enabled, onClick = onClick)
      .testTag(tag),
  ) {
    Row(
      modifier = Modifier.padding(14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(22.dp),
      )
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}
