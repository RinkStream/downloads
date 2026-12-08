package com.rinkstream.pricehawk.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.format.DateUtils
import android.util.LruCache
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rinkstream.pricehawk.core.Alerts
import com.rinkstream.pricehawk.core.model.Country
import com.rinkstream.pricehawk.core.model.Listing
import com.rinkstream.pricehawk.core.model.PricedListing
import com.rinkstream.pricehawk.core.model.StockStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs

// ---------- formatting ----------

fun money(v: Double): String = Alerts.money(v)

/** "$1,249" for round numbers, "$1,249.99" otherwise. */
fun moneyShort(v: Double): String = if (abs(v - Math.round(v)) < 0.005) money(v).removeSuffix(".00") else money(v)

fun ago(time: Long?): String = when {
    time == null -> "not yet"
    System.currentTimeMillis() - time < 60_000 -> "just now"
    else -> DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
}

fun shortDate(context: Context, time: Long): String =
    DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR)

fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

fun stockLine(l: Listing): String {
    val note = l.stockNote ?: l.stockCount?.let { "$it available" }
    return when {
        note != null && l.stockStatus != StockStatus.UNKNOWN -> "${l.stockStatus.label} · $note"
        note != null -> note
        else -> l.stockStatus.label
    }
}

@Composable
fun stockColor(status: StockStatus): Color = when (status) {
    StockStatus.IN_STOCK -> P.c.down
    StockStatus.LIMITED, StockStatus.PREORDER -> P.c.amber
    StockStatus.OUT_OF_STOCK -> P.c.up
    StockStatus.UNKNOWN -> P.c.muted
}

// ---------- small pieces ----------

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(P.c.hairline))
}

/** Small caps label above a group. */
@Composable
fun Overline(text: String, modifier: Modifier = Modifier, color: Color = P.c.muted) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = color, modifier = modifier)
}

@Composable
fun StockDot(l: Listing, modifier: Modifier = Modifier, showText: Boolean = true) {
    val c = stockColor(l.stockStatus)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(c))
        if (showText) {
            Spacer(Modifier.width(6.dp))
            Text(stockLine(l), style = MaterialTheme.typography.bodySmall, color = P.c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Change since the previous price: green when cheaper. */
@Composable
fun DeltaPill(change: Double, modifier: Modifier = Modifier) {
    val down = change < 0
    val fg = if (down) P.c.down else P.c.up
    val bg = if (down) P.c.downSoft else P.c.upSoft
    Text(
        (if (down) "↓ " else "↑ ") + moneyShort(abs(change)),
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TABULAR),
        color = fg,
        modifier = modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
fun Tag(text: String, fg: Color = P.c.accent, bg: Color = P.c.accentSoft, modifier: Modifier = Modifier) {
    Text(
        text, style = MaterialTheme.typography.labelMedium, color = fg,
        modifier = modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

@Composable
fun PriceText(value: Double, style: TextStyle, modifier: Modifier = Modifier, color: Color = P.c.ink) {
    Text(moneyShort(value), style = style.copy(fontFeatureSettings = TABULAR), color = color, modifier = modifier, maxLines = 1)
}

// ---------- store marks ----------

/** A quiet monogram tile for a store (we don't use stores' logos). */
@Composable
fun StoreMark(retailer: String, size: Dp = 36.dp) {
    val name = retailer.substringBefore(" (").substringBefore(" ·").trim()
    val initials = name.split(' ', '.', '-').filter { it.isNotEmpty() && it[0].isLetterOrDigit() }
        .take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }
    val colors = P.c.chart
    val c = colors[abs(name.lowercase().hashCode()) % colors.size]
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size / 3.6f)).background(c.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(initials, color = c, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.36f).sp, fontFamily = Sans)
    }
}

// ---------- remote images ----------

private object Images {
    private var client: OkHttpClient? = null
    private val memory = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun cached(url: String): ImageBitmap? = memory.get(url)

    suspend fun load(context: Context, url: String, maxPx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        memory.get(url)?.let { return@withContext it }
        val http = client ?: OkHttpClient.Builder()
            .cache(Cache(File(context.cacheDir, "images"), 40L * 1024 * 1024))
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .build().also { client = it }
        runCatching {
            val bytes = http.newCall(
                Request.Builder().url(url).header("User-Agent", com.rinkstream.pricehawk.core.net.Http.USER_AGENT).build(),
            ).execute().use { r -> if (r.isSuccessful) r.body?.bytes() else null } ?: return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?.asImageBitmap()?.also { memory.put(url, it) }
        }.getOrNull()
    }
}

/** Product photo on a white tile (store photos have white backgrounds), or a placeholder. */
@Composable
fun ProductImage(url: String?, fallback: String, modifier: Modifier, maxPx: Int = 300, corner: Dp = 14.dp) {
    val context = LocalContext.current
    val image by produceState(url?.let { Images.cached(it) }, url) {
        if (url != null && value == null) value = Images.load(context, url, maxPx)
    }
    Box(
        modifier.clip(RoundedCornerShape(corner)).background(if (image != null) Color.White else P.c.accentSoft),
        contentAlignment = Alignment.Center,
    ) {
        val img = image
        if (img != null) {
            Image(img, null, contentScale = ContentScale.Fit, modifier = Modifier.padding(6.dp).matchParentSize())
        } else {
            Text(
                fallback.trim().take(1).uppercase(), style = MaterialTheme.typography.headlineMedium,
                color = P.c.accent,
            )
        }
    }
}

// ---------- sparkline ----------

@Composable
fun Sparkline(values: List<Double>, modifier: Modifier, color: Color = P.c.ink2) {
    if (values.size < 2) return
    Canvas(modifier) {
        val min = values.min()
        val max = values.max()
        val range = (max - min).takeIf { it > 0 } ?: 1.0
        val stepX = size.width / (values.size - 1)
        fun y(v: Double) = (size.height - ((v - min) / range * (size.height - 4f)) - 2f).toFloat()
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = i * stepX
            if (i == 0) path.moveTo(x, y(v)) else { path.lineTo(x, y(values[i - 1])); path.lineTo(x, y(v)) }
        }
        drawPath(path, color, style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(color, 2.4.dp.toPx(), Offset(size.width, y(values.last())))
    }
}

// ---------- receipt-style breakdown ----------

@Composable
fun Receipt(pl: PricedListing, modifier: Modifier = Modifier) {
    val c = pl.cost
    val l = pl.listing
    Column(modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ReceiptLine(if (l.currency.name == "USD") "Item · US$${"%.2f".format(l.price)}" else "Item", c.itemCad)
        ReceiptLine(if (c.shippingEstimated) "Shipping (est.)" else "Shipping", c.shippingCad, zeroText = "Free")
        if (c.fxFeeCad > 0) ReceiptLine("Card FX fee", c.fxFeeCad)
        if (c.dutyCad > 0) ReceiptLine("Duty", c.dutyCad)
        ReceiptLine(if (l.shipsFrom == Country.US) "Import tax" else "Sales tax", c.taxCad, zeroText = "None")
        if (c.brokerageCad > 0) ReceiptLine("Courier brokerage", c.brokerageCad)
        DottedRule()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text("You pay", style = MaterialTheme.typography.titleSmall, color = P.c.ink, modifier = Modifier.weight(1f))
            PriceText(c.totalCad, MaterialTheme.typography.titleMedium)
        }
        c.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = P.c.muted) }
    }
}

@Composable
private fun ReceiptLine(label: String, value: Double, zeroText: String? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = P.c.ink2)
        val dots = P.c.hairline
        Canvas(Modifier.weight(1f).height(10.dp).padding(horizontal = 8.dp)) {
            drawLine(
                dots, Offset(0f, size.height * 0.8f), Offset(size.width, size.height * 0.8f),
                strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.1f, 4.dp.toPx())),
            )
        }
        Text(
            if (value == 0.0 && zeroText != null) zeroText else money(value),
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR), color = P.c.ink2,
        )
    }
}

@Composable
fun DottedRule() {
    val c = P.c.muted
    Canvas(Modifier.fillMaxWidth().height(2.dp)) {
        drawLine(c, Offset(0f, 1f), Offset(size.width, 1f), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
    }
}

// ---------- surfaces ----------

/** A flat panel on the card colour; the app uses hairlines and panels rather than shadows. */
@Composable
fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(20.dp)).background(P.c.card)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) { content() }
}

/** Keeps scrolling content from running under the status bar text. */
@Composable
fun StatusBarScrim(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(P.c.paper.copy(alpha = 0.97f)))
}

@Composable
fun FadeBottom(modifier: Modifier) {
    Box(modifier.background(Brush.verticalGradient(listOf(Color.Transparent, P.c.paper))))
}
