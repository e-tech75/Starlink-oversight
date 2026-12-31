package no.oversight.starlink

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import no.oversight.starlink.core.ObstructionMap
import kotlin.math.abs
import kotlin.math.ceil
import no.oversight.starlink.core.tr

data class Pt(val t: Long, val v: Float?)

/** Første av 1, 2 og 5 ganger en tierpotens som gir høyst fire steg. */
private fun niceStep(max: Float): Float {
    var p = 1f
    while (true) {
        for (m in listOf(1f, 2f, 5f)) if (max / (m * p) <= 4f) return m * p
        p *= 10
    }
}

/** Linje over tid. Hull i målingen tegnes som hull. Dra fingeren over for å lese av. */
@Composable
fun LineChart(points: List<Pt>, unit: String, maxGapMs: Long, label: String, time: (Long) -> String, limit: Pair<String, Float>? = null, modifier: Modifier = Modifier, fill: Boolean = false) {
    val c = LocalTokens.current
    val tm = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = c.ink2)
    var at by remember { mutableStateOf<Float?>(null) }
    val vals = points.mapNotNull { it.v }
    if (vals.size < 2) {
        Text(tr("For lite målt til å vise en graf ennå.", "Not enough data for a chart yet."), color = c.ink2, style = MaterialTheme.typography.bodyMedium)
        return
    }
    val t0 = points.first().t
    val t1 = points.last().t
    // Enkelte topper skal ikke flate ut resten: skalaen dekker 98 % av punktene, og toppene klippes i kanten.
    val sorted = vals.sorted()
    val need = maxOf(sorted[(sorted.size - 1) * 98 / 100] * 1.15f, 10f)
    val step = niceStep(need)
    val top = ceil(need / step) * step
    val picked = at?.let { x -> points.filter { it.v != null }.minByOrNull { abs((it.t - t0).toFloat() / (t1 - t0) - x) } }

    Column(modifier) {
        Text(
            picked?.let { "${time(it.t)}: ${Math.round(it.v!!)} $unit" } ?: tr("Dra over grafen for å lese av", "Drag across the chart to read values"),
            style = MaterialTheme.typography.labelMedium, color = if (picked == null) c.ink2 else c.ink,
        )
        Canvas(
            (if (fill) Modifier.weight(1f) else Modifier.height(170.dp)).fillMaxWidth().semantics { contentDescription = label }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val left = 34.dp.toPx()
                        fun set(x: Float) { at = ((x - left) / (size.width - left)).coerceIn(0f, 1f) }
                        set(awaitFirstDown(requireUnconsumed = false).position.x)
                        while (true) {
                            val e = awaitPointerEvent().changes.first()
                            if (!e.pressed) break
                            if (abs(e.position.x - e.previousPosition.x) > abs(e.position.y - e.previousPosition.y)) e.consume()
                            set(e.position.x)
                        }
                        at = null
                    }
                }
        ) {
            val left = 34.dp.toPx()
            val bottom = size.height - 18.dp.toPx()
            val head = 6.dp.toPx()
            fun x(t: Long) = left + (t - t0).toFloat() / (t1 - t0).coerceAtLeast(1) * (size.width - left - 4.dp.toPx())
            fun y(v: Float) = bottom - (v.coerceAtMost(top) / top) * (bottom - head)
            var g = 0f
            while (g <= top + 0.01f) {
                drawLine(c.grid, Offset(left, y(g)), Offset(size.width, y(g)), 1f)
                val r = tm.measure(Math.round(g).toString(), style)
                drawText(r, topLeft = Offset(left - r.size.width - 6.dp.toPx(), y(g) - r.size.height / 2f))
                g += step
            }
            val a = tm.measure(time(t0), style)
            val b = tm.measure(time(t1), style)
            drawText(a, topLeft = Offset(left, size.height - a.size.height))
            drawText(b, topLeft = Offset(size.width - b.size.width, size.height - b.size.height))
            limit?.takeIf { it.second < top }?.let { (_, v) ->
                drawLine(c.ink2, Offset(left, y(v)), Offset(size.width, y(v)), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
            }
            val path = Path()
            var prev: Pt? = null
            for (p in points) {
                val v = p.v
                if (v == null) { prev = null; continue }
                if (prev == null || p.t - prev.t > maxGapMs) path.moveTo(x(p.t), y(v)) else path.lineTo(x(p.t), y(v))
                prev = p
            }
            // Svak flate under linja, uten å fylle hull i målingen.
            var run = ArrayList<Pt>()
            fun wash() {
                if (run.size > 1) drawPath(Path().apply {
                    moveTo(x(run.first().t), bottom)
                    run.forEach { lineTo(x(it.t), y(it.v!!)) }
                    lineTo(x(run.last().t), bottom)
                    close()
                }, Brush.verticalGradient(listOf(c.series.copy(alpha = 0.22f), c.series.copy(alpha = 0f)), head, bottom))
                run = ArrayList()
            }
            for (p in points) {
                if (p.v == null || run.isNotEmpty() && p.t - run.last().t > maxGapMs) wash()
                if (p.v != null) run += p
            }
            wash()
            drawPath(path, c.series, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            // Tegnes over linja, på egen bunn, så den kan leses også når pingen går forbi.
            limit?.takeIf { it.second < top }?.let { (n, v) ->
                val r = tm.measure("$n ${Math.round(v)}", style)
                val at = Offset(size.width - r.size.width - 4.dp.toPx(), y(v) - r.size.height - 4.dp.toPx())
                drawRoundRect(c.solid.copy(alpha = 0.85f), at - Offset(4.dp.toPx(), 0f), Size(r.size.width + 8.dp.toPx(), r.size.height.toFloat()), CornerRadius(4.dp.toPx()))
                drawText(r, topLeft = at)
            }
            picked?.let {
                val o = Offset(x(it.t), y(it.v!!))
                drawLine(c.ink2, Offset(o.x, head), Offset(o.x, bottom), 1.dp.toPx())
                drawCircle(c.solid, 6.dp.toPx(), o)
                drawCircle(c.series, 4.dp.toPx(), o)
            }
        }
    }
}

data class Bar(val name: String, val value: Float?, val detail: String)

/** Søyler. Trykk på en søyle for å lese av. */
@Composable
fun BarChart(bars: List<Bar>, label: String, modifier: Modifier = Modifier) {
    val c = LocalTokens.current
    val tm = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = c.ink2)
    var pick by remember(bars.size) { mutableStateOf<Int?>(null) }
    val max = bars.mapNotNull { it.value }.maxOrNull() ?: 0f
    if (max <= 0f) {
        Text(tr("Ingenting målt ennå.", "Nothing measured yet."), color = c.ink2, style = MaterialTheme.typography.bodyMedium)
        return
    }
    val step = niceStep(max)
    val top = ceil(max / step) * step
    Column(modifier) {
        Text(pick?.let { bars.getOrNull(it)?.detail } ?: tr("Trykk på en søyle for å lese av", "Tap a bar to read its value"), style = MaterialTheme.typography.labelMedium, color = if (pick == null) c.ink2 else c.ink)
        Canvas(
            Modifier.fillMaxWidth().height(150.dp).semantics { contentDescription = label }.pointerInput(bars.size) {
                detectTapGestures { o ->
                    val left = 34.dp.toPx()
                    pick = ((o.x - left) / ((size.width - left) / bars.size)).toInt().coerceIn(0, bars.size - 1)
                }
            }
        ) {
            val left = 34.dp.toPx()
            val bottom = size.height - 18.dp.toPx()
            val head = 6.dp.toPx()
            val slot = (size.width - left) / bars.size
            val w = minOf(slot - 2.dp.toPx(), 24.dp.toPx()).coerceAtLeast(2f)
            fun y(v: Float) = bottom - v / top * (bottom - head)
            var g = 0f
            while (g <= top + 0.001f) {
                drawLine(c.grid, Offset(left, y(g)), Offset(size.width, y(g)), 1f)
                val r = tm.measure(Math.round(g).toString(), style)
                drawText(r, topLeft = Offset(left - r.size.width - 6.dp.toPx(), y(g) - r.size.height / 2f))
                g += step
            }
            val widest = bars.maxOf { tm.measure(it.name, style).size.width } + 6.dp.toPx()
            val every = ceil(widest / slot).toInt().coerceAtLeast(1)
            bars.forEachIndexed { i, b ->
                val cx = left + slot * (i + 0.5f)
                val v = b.value
                if (v != null && v > 0) {
                    val r = minOf(4.dp.toPx(), w / 2)
                    val p = Path().apply {
                        addRoundRect(androidx.compose.ui.geometry.RoundRect(cx - w / 2, y(v), cx + w / 2, bottom, CornerRadius(r), CornerRadius(r), CornerRadius.Zero, CornerRadius.Zero))
                    }
                    drawPath(p, if (pick == null || pick == i) c.series else c.series.copy(alpha = 0.45f))
                }
                if (i % every == 0) {
                    val r = tm.measure(b.name, style)
                    drawText(r, topLeft = Offset((cx - r.size.width / 2f).coerceIn(left, size.width - r.size.width), size.height - r.size.height))
                }
            }
        }
    }
}

/** Himmelen sett fra antennen: blått er fri sikt, rødt er hindret. */
@Composable
fun SkyMap(map: ObstructionMap, modifier: Modifier = Modifier.fillMaxWidth()) {
    val c = LocalTokens.current
    val tm = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium.copy(color = c.ink2)
    Canvas(modifier.aspectRatio(1f).semantics { contentDescription = tr("Kart over sikten fra antennen", "Map of the dish's view of the sky") }) {
        val pad = 20.dp.toPx()
        val cw = (size.width - 2 * pad) / map.cols
        val ch = (size.height - 2 * pad) / map.rows
        for (r in 0 until map.rows) for (k in 0 until map.cols) {
            val v = map.cells[r * map.cols + k]
            if (v < 0) continue
            val col = if (v >= 0.5f) c.series.copy(alpha = 0.25f + 0.35f * v) else c.critical
            drawRect(col, Offset(pad + k * cw, pad + r * ch), Size(cw + 0.5f, ch + 0.5f))
        }
        if (map.northUp) {
            val mid = size.width / 2
            for ((n, x, y) in listOf(Triple("N", mid, pad / 2), Triple("S", mid, size.height - pad / 2), Triple(tr("Ø", "E"), size.width - pad / 2, mid), Triple(tr("V", "W"), pad / 2, mid))) {
                val m = tm.measure(n, style)
                drawText(m, topLeft = Offset(x - m.size.width / 2f, y - m.size.height / 2f))
            }
        }
    }
}

/** Pil som viser hvilken vei antennen skal dreies, sett ovenfra. */
@Composable
fun TurnDial(turn: Float, good: Boolean, modifier: Modifier = Modifier) {
    val c = LocalTokens.current
    Canvas(modifier.aspectRatio(1f).semantics { contentDescription = tr("Avvik i retning: ${Math.round(turn)} grader", "Direction off by ${Math.round(turn)} degrees") }) {
        val r = size.minDimension / 2 - 8.dp.toPx()
        val mid = Offset(size.width / 2, size.height / 2)
        drawCircle(c.grid, r, mid, style = Stroke(2.dp.toPx()))
        drawArc(if (good) c.good else c.warning, -90f, turn, false, Offset(mid.x - r, mid.y - r), Size(2 * r, 2 * r), style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
        fun hand(color: Color, w: Float) = drawLine(color, mid, Offset(mid.x, mid.y - r + 10.dp.toPx()), w, StrokeCap.Round)
        hand(c.ink2, 2.dp.toPx())
        rotate(turn, mid) { hand(c.ink, 4.dp.toPx()) }
        drawCircle(c.ink, 4.dp.toPx(), mid)
    }
}
