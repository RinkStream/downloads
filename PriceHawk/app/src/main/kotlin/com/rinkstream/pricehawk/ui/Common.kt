package com.rinkstream.pricehawk.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rinkstream.pricehawk.core.Alerts
import com.rinkstream.pricehawk.core.model.Listing
import com.rinkstream.pricehawk.core.model.StockStatus

fun money(v: Double): String = Alerts.money(v)

fun ago(time: Long?): String =
    if (time == null) "never" else DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

fun stockText(l: Listing): String = buildString {
    append(l.stockStatus.label)
    val note = l.stockNote ?: l.stockCount?.let { "$it available" }
    if (note != null) append(" · ").append(note)
}

@Composable
fun stockColor(status: StockStatus): Color = when (status) {
    StockStatus.IN_STOCK -> PriceColors.down
    StockStatus.LIMITED, StockStatus.PREORDER -> PriceColors.warn
    StockStatus.OUT_OF_STOCK -> PriceColors.up
    StockStatus.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun StockChip(l: Listing, modifier: Modifier = Modifier) {
    val c = stockColor(l.stockStatus)
    Surface(color = c.copy(alpha = 0.12f), contentColor = c, shape = RoundedCornerShape(50), modifier = modifier) {
        Text(
            stockText(l), fontSize = 12.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

/** A read-only field that opens a menu of choices. */
@Composable
fun <T> Picker(
    label: String,
    value: T,
    options: List<T>,
    text: (T) -> String,
    onPick: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedTextField(
            value = text(value), onValueChange = {}, readOnly = true, label = { Text(label) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) },
            modifier = Modifier.fillMaxWidth(),
        )
        // Transparent layer over the field so a tap anywhere opens the menu.
        Surface(
            color = Color.Transparent,
            modifier = Modifier.matchParentSize().padding(top = 8.dp),
            onClick = { open = true },
        ) {}
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o ->
                DropdownMenuItem(text = { Text(text(o)) }, onClick = { onPick(o); open = false })
            }
        }
    }
}
