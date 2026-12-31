package no.oversight.starlink

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import no.oversight.starlink.core.DishStatus
import no.oversight.starlink.core.ObstructionMap
import no.oversight.starlink.core.SkyPoint
import no.oversight.starlink.core.alignment
import no.oversight.starlink.core.dome
import no.oversight.starlink.core.flat
import no.oversight.starlink.core.skyVector
import no.oversight.starlink.core.tr
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val TILT = 24f * PI.toFloat() / 180f // hvor høyt over horisonten vi ser kuppelen fra
private const val BEAM = 13f * PI.toFloat() / 180f // halve åpningen på strålen, valgt for utseendet

/** Kuppelen sett utenfra. Gjør om fra himmel til skjerm for én dreining. */
private class View3(yaw: Float, val mid: Offset, val r: Float) {
    private val c = cos(yaw)
    private val s = sin(yaw)
    private val up = cos(TILT)
    private val out = sin(TILT)
    fun at(x: Float, y: Float, z: Float) = Offset(mid.x + r * (x * c - y * s), mid.y - r * (z * up + (x * s + y * c) * out))
    fun front(x: Float, y: Float, z: Float) = z * out - (x * s + y * c) * up > 0
}

/** Tekst midt på [at]. Fargen må ligge i stilen: iOS tegner den ellers svart av og til. */
private fun DrawScope.letter(tm: TextMeasurer, s: String, style: TextStyle, at: Offset) =
    tm.measure(s, style).let { drawText(it, topLeft = Offset(at.x - it.size.width / 2f, at.y - it.size.height / 2f)) }

/**
 * Himmelen over antennen som en glasskuppel: fri sikt i blått, hindringer i rødt, og strålen dit antennen peker.
 * Satellittene tegnes ikke, for antennen oppgir ikke hvor de er.
 */
@Composable
fun SkyDome(map: ObstructionMap, dish: DishStatus, live: Boolean, modifier: Modifier = Modifier, fill: Boolean = false) {
    val c = LocalTokens.current
    val tm = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium
    val sky = remember(map) { map.dome() }
    val blank = remember(map) { map.dome(3, false) }
    var yaw by remember { mutableFloatStateOf(-0.5f) }
    var clock by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    val grow = remember { Animatable(0f) }

    LaunchedEffect(Unit) { grow.animateTo(1f, tween(1400)) }
    // Omtrent 25 bilder i sekundet er nok til en rolig bevegelse, og sparer et nettbrett som står på hele døgnet.
    LaunchedEffect(Unit) {
        if (currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        var last = 0L
        while (currentCoroutineContext().isActive) {
            withInfiniteAnimationFrameMillis { t ->
                val dt = if (last == 0L) 0f else (t - last).coerceAtMost(100) / 1000f
                last = t
                clock += dt
                if (!held) yaw = (yaw + dt * 0.10f) % (2 * PI.toFloat())
            }
            delay(32)
        }
    }

    Canvas(
        (if (fill) modifier.fillMaxWidth() else modifier.fillMaxWidth().aspectRatio(1.32f))
            .semantics { contentDescription = tr("Himmelen over antennen, med hindringer i rødt", "The sky above the dish, with obstructions in red") }
            .pointerInput(Unit) {
                detectHorizontalDragGestures({ held = true }, { held = false }, { held = false }) { e, dx -> e.consume(); yaw += dx / size.width * PI.toFloat() }
            },
    ) {
        val pad = 22.dp.toPx()
        val r = minOf(size.width / 2 - pad, (size.height - 1.5f * pad) / (1 + sin(TILT)))
        val v = View3(yaw, Offset(size.width / 2, pad * 0.5f + r + (size.height - 1.5f * pad - r * (1 + sin(TILT))) / 2), r)
        ground(v, c)
        if (map.northUp) compass(v, c) { n, at, col -> letter(tm, n, style.copy(color = col), at) }
        // Uten nord følger kartet antennen selv, så da står strålen midt i kuppelen.
        val aim = if (map.northUp && dish.azimuth != null && dish.elevation != null) skyVector(dish.azimuth!!, dish.elevation!!) else SkyPoint(0f, 0f, 1f, false)
        val want = if (map.northUp && dish.alignment()?.good == false) skyVector(dish.wantAzimuth!!, dish.wantElevation!!) else null

        unmapped(v, blank, c)
        points(v, sky, false, grow.value, c)
        val beam = if (!live || dish.outage != null || dish.obstructedNow) c.critical else c.series
        beam(v, aim, beam, if (live && dish.outage == null) clock else null)
        want?.let { drawPath(ring(v, it, BEAM, 1f), c.ink, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))) }
        dishIcon(v, aim, c)
        points(v, sky, true, grow.value, c)
        glass(v, c)
    }
}

/** Bakken: en flat skive med ringer for 30 og 60 grader oppe på glasset. */
private fun DrawScope.ground(v: View3, c: Tokens) {
    val h = v.r * sin(TILT)
    val at = Offset(v.mid.x - v.r, v.mid.y - h)
    val box = Size(2 * v.r, 2 * h)
    drawOval(Brush.radialGradient(listOf(c.series.copy(alpha = 0.30f), c.series.copy(alpha = 0.04f)), v.mid, v.r), at, box)
    drawOval(c.series.copy(alpha = 0.55f), at, box, style = Stroke(1.5.dp.toPx()))
    for (e in listOf(30f, 60f)) drawPath(circle(v, cos(e * PI.toFloat() / 180), sin(e * PI.toFloat() / 180)), c.grid, style = Stroke(1.dp.toPx()))
}

private inline fun DrawScope.compass(v: View3, c: Tokens, text: (String, Offset, Color) -> Unit) {
    val names = listOf(tr("N", "N"), tr("Ø", "E"), tr("S", "S"), tr("V", "W"))
    for (i in 0 until 36) {
        val a = i * PI.toFloat() / 18
        drawLine(c.ink2.copy(alpha = 0.6f), v.at(sin(a), cos(a), 0f), v.at(sin(a) * 1.035f, cos(a) * 1.035f, 0f), 1.dp.toPx())
    }
    names.forEachIndexed { i, n ->
        val x = listOf(0f, 1f, 0f, -1f)[i]
        val y = listOf(1f, 0f, -1f, 0f)[i]
        drawLine(c.grid, v.at(0f, 0f, 0f), v.at(x, y, 0f), 1.dp.toPx())
        text(n, v.at(x * 1.12f, y * 1.12f, 0f), if (i == 0) c.series else c.ink2)
    }
}

/** Himmelen antennen ikke har målt ennå. */
private fun DrawScope.unmapped(v: View3, sky: List<SkyPoint>, c: Tokens) =
    drawPoints(sky.map { v.at(it.x, it.y, it.z) }, PointMode.Points, c.ink2.copy(alpha = 0.20f), 1.8.dp.toPx() * v.r / 140.dp.toPx(), StrokeCap.Round)

/** Punktene på bakre eller fremre halvdel. De tennes fra horisonten og oppover. */
private fun DrawScope.points(v: View3, sky: List<SkyPoint>, front: Boolean, grow: Float, c: Tokens) {
    val clear = ArrayList<Offset>(sky.size)
    val bad = ArrayList<Offset>()
    for (p in sky) if (p.z <= grow && v.front(p.x, p.y, p.z) == front) (if (p.blocked) bad else clear).add(v.at(p.x, p.y, p.z))
    val k = v.r / 140.dp.toPx()
    drawPoints(clear, PointMode.Points, c.series.copy(alpha = if (front) 0.42f else 0.20f), 2.4.dp.toPx() * k, StrokeCap.Round)
    drawPoints(bad, PointMode.Points, c.critical.copy(alpha = 0.16f), 15.dp.toPx() * k, StrokeCap.Round)
    drawPoints(bad, PointMode.Points, c.critical.copy(alpha = if (front) 0.95f else 0.65f), 6.dp.toPx() * k, StrokeCap.Round)
}

private fun DrawScope.beam(v: View3, aim: SkyPoint, col: Color, clock: Float?) {
    val from = v.at(0f, 0f, 0.06f)
    val tip = v.at(aim.x, aim.y, aim.z)
    val edge = List(48) { ringPoint(v, aim, BEAM, 1f, it / 48f) }
    // Kjeglen går mellom de to ytterste punktene på ringen, sett fra antennen.
    fun side(p: Offset) = ((tip.x - from.x) * (p.y - from.y) - (tip.y - from.y) * (p.x - from.x)) / sqrt((p.x - from.x) * (p.x - from.x) + (p.y - from.y) * (p.y - from.y) + 1f)
    val a = edge.maxBy { side(it) }
    val b = edge.minBy { side(it) }
    val light = Brush.linearGradient(listOf(col.copy(alpha = 0.65f), col.copy(alpha = 0.10f)), from, tip)
    drawPath(Path().apply { moveTo(from.x, from.y); lineTo(a.x, a.y); lineTo(b.x, b.y); close() }, light)
    drawPath(ring(v, aim, BEAM, 1f), col.copy(alpha = 0.22f))
    drawPath(ring(v, aim, BEAM, 1f), col, style = Stroke(1.5.dp.toPx()))
    // Pulsene viser bare at antennen har kontakt, ikke hvor en satellitt er.
    if (clock != null) for (i in 0..2) {
        val f = (clock / 3f + i / 3f) % 1f
        drawPath(ring(v, aim, BEAM, f), col.copy(alpha = 0.7f * (1 - f)), style = Stroke(1.5.dp.toPx()))
    }
}

/** Antennen som en flat plate på et stativ, vendt dit den virkelig peker. */
private fun DrawScope.dishIcon(v: View3, aim: SkyPoint, c: Tokens) {
    drawOval(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent), v.mid, v.r * 0.26f), Offset(v.mid.x - v.r * 0.26f, v.mid.y - v.r * 0.11f), Size(v.r * 0.52f, v.r * 0.22f))
    drawLine(c.ink2, v.at(0f, 0f, 0f), v.at(0f, 0f, 0.09f), 3.dp.toPx(), StrokeCap.Round)
    val across = tangent(aim, 0f)
    val along = tangent(aim, 0.25f)
    fun corner(a: Float, b: Float, deep: Float): Offset {
        val o = FloatArray(3) { across[it] * a * 0.115f + along[it] * b * 0.175f }
        return v.at(o[0] - aim.x * deep, o[1] - aim.y * deep, o[2] - aim.z * deep + 0.10f)
    }
    fun plate(deep: Float) = Path().apply {
        listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f).forEachIndexed { i, (a, b) -> corner(a, b, deep).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
        close()
    }
    val back = lerp(Color.White, Color(0xFF5A6B85), 0.8f)
    if (v.front(aim.x, aim.y, aim.z)) { drawPath(plate(0.02f), back); drawPath(plate(0f), Color.White) }
    else { drawPath(plate(0f), Color.White); drawPath(plate(0.02f), back) }
}

private fun DrawScope.glass(v: View3, c: Tokens) {
    val at = Offset(v.mid.x - v.r, v.mid.y - v.r)
    val box = Size(2 * v.r, 2 * v.r)
    val shine = Offset(v.mid.x - v.r * 0.4f, v.mid.y - v.r * 0.65f)
    drawArc(Brush.radialGradient(listOf(Color.White.copy(alpha = if (c.night) 0.16f else 0.55f), Color.Transparent), shine, v.r * 0.75f), 180f, 180f, false, at, box)
    drawArc(Brush.verticalGradient(listOf(c.edge, c.series.copy(alpha = 0.35f)), at.y, v.mid.y), 180f, 180f, false, at, box, style = Stroke(1.5.dp.toPx()))
}

private fun circle(v: View3, r: Float, z: Float) = Path().apply {
    for (i in 0 until 64) {
        val a = i / 64f * 2 * PI.toFloat()
        val p = v.at(r * sin(a), r * cos(a), z)
        if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
    }
    close()
}

/** Enhetsvektor på tvers av [d], dreid [part] av en omdreining. */
private fun tangent(d: SkyPoint, part: Float): FloatArray {
    val h = sqrt(d.x * d.x + d.y * d.y)
    val u = if (h < 1e-3f) floatArrayOf(1f, 0f, 0f) else floatArrayOf(-d.y / h, d.x / h, 0f)
    val w = floatArrayOf(d.y * u[2] - d.z * u[1], d.z * u[0] - d.x * u[2], d.x * u[1] - d.y * u[0])
    val a = part * 2 * PI.toFloat()
    return FloatArray(3) { cos(a) * u[it] + sin(a) * w[it] }
}

private fun ringPoint(v: View3, d: SkyPoint, half: Float, far: Float, part: Float): Offset {
    val o = tangent(d, part)
    val s = sin(half) * far
    val k = cos(half) * far
    return v.at(d.x * k + o[0] * s, d.y * k + o[1] * s, d.z * k + o[2] * s)
}

private fun ring(v: View3, d: SkyPoint, half: Float, far: Float) = Path().apply {
    for (i in 0 until 48) ringPoint(v, d, half, far, i / 48f).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
    close()
}

/**
 * Himmelen lagt flatt, som på en radarskjerm: rett opp i midten og lavt på himmelen ytterst.
 * Fri sikt er dempet, så hindringer og retningen til antennen trer fram.
 */
@Composable
fun SkyMap(map: ObstructionMap, dish: DishStatus, live: Boolean, modifier: Modifier = Modifier.fillMaxWidth()) {
    val c = LocalTokens.current
    val tm = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium
    val sky = remember(map) { map.dome(3).map { it.flat() to it.blocked } }
    val blank = remember(map) { map.dome(3, false).map { it.flat() } }
    Canvas(modifier.aspectRatio(1f).semantics { contentDescription = tr("Kart over sikten fra antennen", "Map of the dish's view of the sky") }) {
        val mid = Offset(size.width / 2, size.height / 2)
        val r = size.minDimension / 2 - 22.dp.toPx()
        fun at(x: Float, y: Float) = Offset(mid.x + x * r, mid.y - y * r)
        fun at(p: SkyPoint) = p.flat().let { (x, y) -> at(x, y) }
        fun text(s: String, p: Offset, col: Color) = letter(tm, s, style.copy(color = col), p)
        val dot = r / 41 * 1.15f // prikkene ligger r / 20 fra hverandre, og skal ha luft mellom seg

        drawCircle(Brush.radialGradient(listOf(c.series.copy(alpha = 0.22f), c.series.copy(alpha = 0.05f)), mid, r), r, mid)
        for ((x, y) in listOf(1f to 0f, 0f to 1f)) drawLine(c.grid, at(-x, -y), at(x, y), 1.dp.toPx())
        drawPoints(blank.map { (x, y) -> at(x, y) }, PointMode.Points, c.ink2.copy(alpha = 0.22f), dot * 0.8f, StrokeCap.Round)
        drawPoints(sky.filter { !it.second }.map { (p, _) -> at(p.first, p.second) }, PointMode.Points, c.series.copy(alpha = 0.55f), dot, StrokeCap.Round)
        for (e in listOf(30f, 60f)) drawCircle(c.ink2.copy(alpha = 0.45f), r * (90 - e) / 80, mid, style = Stroke(1.dp.toPx()))
        drawCircle(c.series.copy(alpha = 0.7f), r, mid, style = Stroke(1.5.dp.toPx()))

        // Uten nord følger kartet antennen selv, så da peker den midt i kartet.
        val aim = if (map.northUp && dish.azimuth != null && dish.elevation != null) skyVector(dish.azimuth!!, dish.elevation!!) else SkyPoint(0f, 0f, 1f, false)
        val want = if (map.northUp && dish.alignment()?.good == false) skyVector(dish.wantAzimuth!!, dish.wantElevation!!) else null
        fun ring(d: SkyPoint) = Path().apply {
            for (i in 0 until 64) {
                val o = tangent(d, i / 64f)
                val p = at(SkyPoint(d.x * cos(BEAM) + o[0] * sin(BEAM), d.y * cos(BEAM) + o[1] * sin(BEAM), d.z * cos(BEAM) + o[2] * sin(BEAM), false))
                if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
            }
            close()
        }
        val col = if (!live || dish.outage != null || dish.obstructedNow) c.critical else c.series
        drawPath(ring(aim), Brush.radialGradient(listOf(col.copy(alpha = 0.75f), col.copy(alpha = 0.25f)), at(aim), r * 0.2f))
        drawPath(ring(aim), c.ink, style = Stroke(1.5.dp.toPx()))
        drawCircle(c.ink, 3.dp.toPx(), at(aim))
        want?.let { drawPath(ring(it), c.ink, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))) }

        val bad = sky.filter { it.second }.map { (p, _) -> at(p.first, p.second) }
        drawPoints(bad, PointMode.Points, c.critical.copy(alpha = 0.18f), dot * 4, StrokeCap.Round)
        drawPoints(bad, PointMode.Points, c.critical, dot * 1.5f, StrokeCap.Round)

        // Høyden over horisonten står mot sørøst, der den sjelden dekker noe.
        for (e in listOf(30, 60)) ((90 - e) / 80f * 0.7071f).let { text("$e°", at(it, -it), c.ink) }
        if (map.northUp) {
            for (i in 0 until 36) (i * PI.toFloat() / 18).let { a -> drawLine(c.ink2.copy(alpha = 0.6f), at(sin(a) * 1.01f, cos(a) * 1.01f), at(sin(a) * 1.05f, cos(a) * 1.05f), 1.dp.toPx()) }
            val far = 1 + 13.dp.toPx() / r
            text("N", at(0f, far), c.series); text("S", at(0f, -far), c.ink2)
            text(tr("Ø", "E"), at(far, 0f), c.ink2); text(tr("V", "W"), at(-far, 0f), c.ink2)
        }
    }
}

/** Hva fargene på kuppelen og kartet betyr. */
@Composable
fun SkyKey() = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
    val c = LocalTokens.current
    for ((col, name) in listOf(c.ink2.copy(alpha = 0.45f) to tr("Ikke kartlagt", "Not mapped"), c.series to tr("Fri sikt", "Clear"), c.critical to tr("Hindret", "Obstructed")))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Canvas(Modifier.size(9.dp)) { drawCircle(col) }
            Text(name, style = MaterialTheme.typography.labelMedium, color = c.ink2)
        }
}
