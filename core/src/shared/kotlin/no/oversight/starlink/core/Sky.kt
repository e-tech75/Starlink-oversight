package no.oversight.starlink.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Et punkt på himmelkuppelen: [x] mot øst, [y] mot nord og [z] rett opp, alle innenfor en kule med radius 1. */
class SkyPoint(val x: Float, val y: Float, val z: Float, val blocked: Boolean)

/** Kartet viser himmelen ned til omtrent ti grader over horisonten, sett rett ovenfra med senit i midten. */
private const val EDGE = 80f * PI.toFloat() / 180f

/** Hvor langt fra midten et punkt ligger på et flatt kart, der 1 er kanten av kartet og 0 er rett opp. Gir øst og nord. */
fun SkyPoint.flat(): Pair<Float, Float> {
    val h = hypot(x, y)
    if (h < 1e-4f) return 0f to 0f
    val d = atan2(h, z) / EDGE
    return x / h * d to y / h * d
}

/**
 * Kartet brettet ut på en kuppel. Hvert punkt er [step] ganger [step] ruter, og er hindret når minst en firedel av de målte er det.
 * Med [mapped] usann kommer i stedet punktene antennen ikke har målt.
 */
fun ObstructionMap.dome(step: Int = 2, mapped: Boolean = true): List<SkyPoint> = buildList {
    for (r in 0..rows - step step step) for (c in 0..cols - step step step) {
        var seen = 0
        var bad = 0
        for (i in 0 until step) for (k in 0 until step) {
            val v = cells[(r + i) * cols + c + k]
            if (v >= 0) { seen++; if (v < 0.5f) bad++ }
        }
        if ((seen > 0) != mapped) continue
        val dx = (c + step / 2f) / (cols / 2f) - 1
        val dy = 1 - (r + step / 2f) / (rows / 2f)
        val d = hypot(dx, dy)
        if (d > 1f) continue
        val t = d * EDGE
        val s = if (d < 1e-4f) 0f else sin(t) / d
        add(SkyPoint(dx * s, dy * s, cos(t), bad > 0 && bad * 4 >= seen))
    }
}

/** Der hindringene ligger tettest: himmelretning med ord, og høyde over horisonten i grader. */
class Obstacle(val side: String, val height: Int, val at: SkyPoint)

/** Hvor de fleste hindringene ligger, eller null når de er spredt, mangler, eller kartet ikke vet hvor nord er. */
fun ObstructionMap.obstacle(): Obstacle? {
    if (!northUp) return null
    val bad = dome().filter { it.blocked }
    if (bad.isEmpty()) return null
    var x = 0f
    var y = 0f
    for (p in bad) { val h = hypot(p.x, p.y); if (h > 0.05f) { x += p.x / h; y += p.y / h } }
    if (sqrt(x * x + y * y) / bad.size < 0.5f) return null
    val names = listOf(tr("nord", "north"), tr("nordøst", "north-east"), tr("øst", "east"), tr("sørøst", "south-east"), tr("sør", "south"), tr("sørvest", "south-west"), tr("vest", "west"), tr("nordvest", "north-west"))
    val deg = (atan2(x, y) * 180 / PI + 360) % 360
    // Høyden tas bare fra punktene som ligger i samme retning, så en enkelt prikk på andre siden ikke flytter svaret.
    val h = hypot(x, y)
    val near = bad.filter { p -> hypot(p.x, p.y).let { it > 0.05f && (p.x * x + p.y * y) / (it * h) > 0.7f } }.ifEmpty { bad }
    val up = near.map { atan2(it.z, hypot(it.x, it.y)) * 180 / PI }.average()
    return Obstacle(names[((deg + 22.5) / 45).toInt() % 8], up.roundToInt(), skyVector(deg.toFloat(), up.toFloat()))
}

/** Retningen de fleste hindringene ligger i. */
fun ObstructionMap.blockedToward(): String? = obstacle()?.side

/** Retningsvektor for asimut og høyde i grader. */
fun skyVector(azimuth: Float, elevation: Float): SkyPoint {
    val a = azimuth * PI.toFloat() / 180
    val e = elevation * PI.toFloat() / 180
    return SkyPoint(sin(a) * cos(e), cos(a) * cos(e), sin(e), false)
}
