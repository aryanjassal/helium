package com.elementite.helium.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun ReaderControls(
    visible: Boolean,
    currentPage: Int,
    totalPages: Int,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onSeek: (Int) -> Unit,
    onScrub: (Float, Boolean) -> Unit
) {
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(Alignment.TopCenter),
            enter = slideInVertically(initialOffsetY = { -it }),
            exit = slideOutVertically(targetOffsetY = { -it }),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surface
            ) {
                Row(
                    Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .padding(8.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = {}) { Icon(Icons.Default.Search, "Search book") }
                    IconButton(
                        onClick = onSettings,
                        modifier = Modifier.semantics { contentDescription = "Visual settings" }) {
                        Text("Aa", style = MaterialTheme.typography.headlineSmall)
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(initialOffsetY = { it }),
            exit = slideOutVertically(targetOffsetY = { it }),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surface
            ) {
                var seeking by remember(totalPages) { mutableStateOf<Float?>(null) }
                var pendingPage by remember(totalPages) { mutableStateOf<Int?>(null) }
                val interactions = remember { MutableInteractionSource() }
                val dragging by interactions.collectIsDraggedAsState()
                var scrubbed by remember(totalPages) { mutableStateOf(false) }
                fun finishSeek() {
                    seeking?.let {
                        pendingPage = it.roundToInt()
                        if (scrubbed) onScrub(it, true) else onSeek(it.roundToInt())
                    }
                    seeking = null
                    scrubbed = false
                }
                LaunchedEffect(dragging) {
                    if (dragging) {
                        seeking?.let { scrubbed = true; onScrub(it, false) }
                    } else if (scrubbed) finishSeek()
                }
                LaunchedEffect(currentPage, totalPages) { pendingPage = null }
                Row(
                    Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    IconButton(onClick = {}) { Icon(Icons.AutoMirrored.Filled.List, "Bookmarks, chapters and notes") }
                    Slider(
                        value = seeking ?: (pendingPage ?: currentPage).coerceAtLeast(1).toFloat(),
                        valueRange = 1f..totalPages.coerceAtLeast(2).toFloat(),
                        enabled = totalPages > 1,
                        interactionSource = interactions,
                        onValueChange = {
                            seeking = it
                            if (dragging) {
                                scrubbed = true; onScrub(it, false)
                            }
                        },
                        onValueChangeFinished = ::finishSeek,
                        modifier = Modifier.weight(1f).semantics { contentDescription = "Book page" }
                    )
                    Text(
                        if (totalPages > 0) "${seeking?.roundToInt() ?: pendingPage ?: currentPage} / $totalPages" else "Counting…",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}
