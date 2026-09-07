package com.elementite.helium.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.elementite.helium.model.Book
import com.elementite.helium.ui.theme.GoogleSans

enum class BookItemLayout { CARD, ROW }

@Composable
fun BookItem(
    book: Book?,
    title: String,
    supportingText: String,
    layout: BookItemLayout,
    isCoverLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false
) {
    val border = if (highlighted) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null
    when (layout) {
        BookItemLayout.CARD -> Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Card(
                onClick = onClick,
                modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                border = border
            ) {
                BookCover(book, isCoverLoading, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
            }
            BookItemText(title, supportingText, titleMaxLines = 2)
        }

        BookItemLayout.ROW -> Card(onClick = onClick, modifier = modifier.fillMaxWidth(), border = border) {
            Row(
                Modifier.fillMaxWidth().padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BookCover(book, isCoverLoading, Modifier.width(52.dp).height(78.dp))
                Spacer(Modifier.width(16.dp))
                BookItemText(title, supportingText, titleMaxLines = 1, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun BookItemText(
    title: String,
    supportingText: String,
    titleMaxLines: Int,
    modifier: Modifier = Modifier
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GoogleSans,
            maxLines = titleMaxLines,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            supportingText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontFamily = GoogleSans,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
