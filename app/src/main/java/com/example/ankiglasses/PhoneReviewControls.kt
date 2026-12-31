package com.example.ankiglasses

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun PhoneReviewControls(
    labels: List<String>, selected: Int?, availableHeight: Dp,
    enabled: (Int) -> Boolean, onClick: (Int) -> Unit
) {
    if (labels.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("phoneReviewControls")) {
        val gap = 4.dp
        val preferredColumns = (maxWidth / 90.dp).toInt().coerceAtLeast(1)
        val maximumColumns = (maxWidth / 64.dp).toInt().coerceAtLeast(preferredColumns)
        fun rows(columns: Int) = (labels.size - 1) / columns + 1
        fun height(columns: Int, buttonHeight: Dp) =
            (buttonHeight + gap) * rows(columns) - gap
        val target = availableHeight / 3
        val budget = availableHeight * 0.65f
        val columns = ((preferredColumns..maximumColumns).firstOrNull { height(it, 44.dp) <= target }
            ?: maximumColumns).coerceAtMost(labels.size)
        val buttonHeight = ((target + gap) / rows(columns) - gap).coerceIn(36.dp, 44.dp)
        val width = (maxWidth - gap * (columns - 1)) / columns
        val contentHeight = height(columns, buttonHeight)
        val panel = if (contentHeight > budget) {
            Modifier.heightIn(max = budget).verticalScroll(rememberScrollState())
        } else Modifier
        Column(panel, verticalArrangement = Arrangement.spacedBy(gap)) {
            labels.chunked(columns).forEachIndexed { row, items ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    items.forEachIndexed { column, label ->
                        val index = row * columns + column
                        OutlinedButton(
                            onClick = { onClick(index) },
                            enabled = enabled(index),
                            modifier = Modifier.testTag("phoneReviewControl$index")
                                .height(buttonHeight)
                                .width(width),
                            colors = if (selected == index) ButtonDefaults.filledTonalButtonColors()
                                else ButtonDefaults.outlinedButtonColors(),
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) {
                            Text(label, fontSize = if (width < 78.dp) 11.sp else 12.sp, maxLines = 2,
                                lineHeight = 13.sp, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
