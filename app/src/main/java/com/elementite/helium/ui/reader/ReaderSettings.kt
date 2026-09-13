package com.elementite.helium.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.elementite.helium.model.ReadingSettings
import com.elementite.helium.model.ReadingTheme
import com.elementite.helium.model.PageAnimation

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderSettingsSheet(
    settings: ReadingSettings,
    onChange: (ReadingSettings) -> Unit,
    onDismiss: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.8f)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close visual settings") }
                Text("Visual settings", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = {}) { Icon(Icons.Default.MoreVert, "More visual settings") }
            }
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Appearance") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Page animation") })
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (tab == 0) {
                    Text("Font family", style = MaterialTheme.typography.titleSmall)
                    Choices(listOf("serif" to "Serif", "sans-serif" to "Sans serif"), settings.fontFamily) {
                        onChange(settings.copy(fontFamily = it))
                    }
                    SettingSlider("Font size", settings.fontSize, 12f..36f, { "${it.toInt()}" }, 23) {
                        onChange(settings.copy(fontSize = it))
                    }
                    SettingSlider("Line spacing", settings.lineHeight, 1f..2.4f, { "%.1f".format(it) }, 13) {
                        onChange(settings.copy(lineHeight = it))
                    }
                    Text("Alignment", style = MaterialTheme.typography.titleSmall)
                    Choices(listOf("left" to "Left", "center" to "Center", "right" to "Right", "justify" to "Justified"), settings.alignment) {
                        onChange(settings.copy(alignment = it))
                    }
                    Text("Viewing theme", style = MaterialTheme.typography.titleSmall)
                    Choices(ReadingTheme.entries.map { it.name to it.label }, settings.theme.name) {
                        onChange(settings.copy(theme = ReadingTheme.valueOf(it)))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Use device brightness", modifier = Modifier.weight(1f))
                        Switch(checked = settings.brightness == null, onCheckedChange = {
                            onChange(settings.copy(brightness = if (it) null else 0.5f))
                        })
                    }
                    SettingSlider("Brightness", settings.brightness ?: 0.5f, 0.02f..1f,
                        { "${(it * 100).toInt()}%" }, enabled = settings.brightness != null, live = true) {
                        onChange(settings.copy(brightness = it))
                    }
                } else {
                    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            Text("Page flip animation", style = MaterialTheme.typography.titleSmall)
                            Choices(PageAnimation.entries.map { it.name to it.label }, settings.pageAnimation.name) {
                                onChange(settings.copy(pageAnimation = PageAnimation.valueOf(it)))
                            }
                            // A schematic of the supported horizontal transition.
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                repeat(3) { index ->
                                    Surface(modifier = Modifier.weight(1f).height(120.dp), shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surface) {
                                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(if (index == 0) "1" else if (index == 1) "←" else "2", color = MaterialTheme.colorScheme.primary)
                                            repeat(4) { line ->
                                                Box(Modifier.fillMaxWidth(if (line == 3) 0.6f else 1f).height(3.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)))
                                            }
                                        }
                                    }
                                }
                            }
                            Text(
                                if (settings.pageAnimation == PageAnimation.Curl)
                                    "Pages bend and turn with an interactive Google Books style curl."
                                else "Pages slide horizontally.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(selected = selected == value, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}

@Composable
private fun SettingSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    display: (Float) -> String,
    steps: Int = 0,
    enabled: Boolean = true,
    live: Boolean = false,
    onChange: (Float) -> Unit
) {
    var draft by remember(value) { mutableFloatStateOf(value) }
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(display(draft), style = MaterialTheme.typography.bodySmall)
        }
        Slider(value = draft, onValueChange = { draft = it; if (live) onChange(it) }, onValueChangeFinished = { onChange(draft) },
            valueRange = range, steps = steps, enabled = enabled,
            modifier = Modifier.semantics { contentDescription = label })
    }
}
