package com.elementite.helium.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.elementite.helium.R
import com.elementite.helium.model.ReadingStatus

@Composable
fun LibraryFilterBar(
    sort: LibrarySort,
    displayMode: LibraryDisplayMode,
    onSortChange: (LibrarySort) -> Unit,
    onDisplayModeChange: (LibraryDisplayMode) -> Unit,
    modifier: Modifier = Modifier,
    statuses: Set<ReadingStatus>? = null,
    onStatusToggle: ((ReadingStatus) -> Unit)? = null
) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AssistChip(
            onClick = {
                onSortChange(
                    if (sort == LibrarySort.TITLE_ASCENDING) LibrarySort.TITLE_DESCENDING
                    else LibrarySort.TITLE_ASCENDING
                )
            },
            label = { Text(stringResource(if (sort == LibrarySort.TITLE_ASCENDING) R.string.sort_ascending else R.string.sort_descending)) },
            leadingIcon = { Icon(Icons.Default.SortByAlpha, null) }
        )
        AssistChip(
            onClick = {
                onDisplayModeChange(
                    if (displayMode == LibraryDisplayMode.TILES) LibraryDisplayMode.LIST
                    else LibraryDisplayMode.TILES
                )
            },
            label = { Text(stringResource(if (displayMode == LibraryDisplayMode.TILES) R.string.display_tiles else R.string.display_list)) },
            leadingIcon = {
                Icon(
                    if (displayMode == LibraryDisplayMode.TILES) Icons.Default.GridView
                    else Icons.AutoMirrored.Filled.ViewList,
                    null
                )
            }
        )
        if (statuses != null && onStatusToggle != null) {
            StatusFilterChip(statuses, onStatusToggle)
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun StatusFilterChip(
    statuses: Set<ReadingStatus>,
    onStatusToggle: (ReadingStatus) -> Unit
) {
    var filtersOpen by remember { mutableStateOf(false) }
    FilterChip(
        selected = statuses.isNotEmpty(),
        onClick = { filtersOpen = true },
        label = {
            Text(
                if (statuses.isEmpty()) stringResource(R.string.filter_status)
                else stringResource(R.string.filter_status_count, statuses.size)
            )
        },
        leadingIcon = { Icon(Icons.Default.FilterList, null) }
    )
    if (filtersOpen) {
        ModalBottomSheet(onDismissRequest = { filtersOpen = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp)) {
                Text(stringResource(R.string.reading_status), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                ReadingStatus.entries.forEach { status ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onStatusToggle(status) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(status in statuses, onCheckedChange = { onStatusToggle(status) })
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(status.labelResource))
                    }
                }
                TextButton(onClick = {
                    statuses.toList().forEach(onStatusToggle)
                    filtersOpen = false
                }) { Text(stringResource(R.string.clear_filters)) }
            }
        }
    }
}

private val ReadingStatus.labelResource: Int get() = when (this) {
    ReadingStatus.PLANNING -> R.string.reading_status_planned
    ReadingStatus.READING -> R.string.reading_status_reading
    ReadingStatus.FINISHED -> R.string.reading_status_completed
    ReadingStatus.DROPPED -> R.string.reading_status_dropped
}
