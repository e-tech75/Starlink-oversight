package no.oversight.starlink

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import no.oversight.starlink.core.Grade
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Fargene i «Is og himmel». Lys er dagen, natt er samme himmel etter solnedgang. */
data class Tokens(
    val night: Boolean, val ink: Color, val ink2: Color, val grid: Color, val series: Color,
    val skyTop: Color, val skyMid: Color, val skyLow: Color,
    val glassHi: Color, val glassLo: Color, val edge: Color, val solid: Color, val track: Color,
) {
    val good = Color(0xFF0AAC23)
    val warning = Color(0xFFFBB315)
    val critical = Color(0xFFDC3C3D)
    val accent = Brush.verticalGradient(listOf(Color(0xFF2F7FEA), Color(0xFF1459C8)))
}

val Day = Tokens(
    false, Color(0xFF0B2447), Color(0xFF3D5C86), Color(0x261F4E8C), Color(0xFF1F78F0),
    Color(0xFFEAF5FF), Color.White, Color(0xFFE3F0FF),
    Color(0xD1FFFFFF), Color(0x8FFFFFFF), Color(0xF2FFFFFF), Color(0xFFF3F9FF), Color(0xE6FFFFFF),
)
val Night = Tokens(
    true, Color(0xFFF0F6FF), Color(0xFFA9C1E3), Color(0x33A9C1E3), Color(0xFF5AA9FF),
    Color(0xFF071630), Color(0xFF0B1F42), Color(0xFF061127),
    Color(0x2EFFFFFF), Color(0x14FFFFFF), Color(0x40FFFFFF), Color(0xFF102950), Color(0x24FFFFFF),
)
val LocalTokens = staticCompositionLocalOf { Day }
val LocalHaze = staticCompositionLocalOf<HazeState?> { null }

/** Himmelen bak alt. Den skifter til rav når linja er treg og til rødt ved brudd. */
@Composable
fun Modifier.sky(grade: Grade): Modifier {
    val t = LocalTokens.current
    val (a, b, c) = when (grade) {
        Grade.BAD -> if (t.night) Triple(0xFFB3263A, 0xFF7A1F3C, 0xFF9C2A2A) else Triple(0xFFFF8A8A, 0xFFFFB3B8, 0xFFFF9C8F)
        Grade.OK -> if (t.night) Triple(0xFF9A6A10, 0xFF6B4B1C, 0xFF7E5A1A) else Triple(0xFFFFC95C, 0xFFFFE0A0, 0xFFFFCF80)
        else -> if (t.night) Triple(0xFF1E66C8, 0xFF154A94, 0xFF2A4FB8) else Triple(0xFF7CC4FF, 0xFFA9D8FF, 0xFF8FBCFF)
    }
    val one by animateColorAsState(Color(a), tween(900), label = "sky1")
    val two by animateColorAsState(Color(b), tween(900), label = "sky2")
    val three by animateColorAsState(Color(c), tween(900), label = "sky3")
    return drawBehind {
        drawRect(Brush.verticalGradient(listOf(t.skyTop, t.skyMid, t.skyLow)))
        val r = maxOf(size.width, size.height)
        fun glow(col: Color, x: Float, y: Float, k: Float) {
            val o = Offset(size.width * x, size.height * y)
            drawRect(Brush.radialGradient(listOf(col.copy(alpha = if (t.night) 0.55f else 0.9f), col.copy(alpha = 0f)), o, r * k))
        }
        glow(one, 0.9f, 0.04f, 0.42f)
        glow(two, 0.02f, 0.4f, 0.4f)
        glow(three, 0.95f, 0.95f, 0.45f)
    }
}

/** Frostet flate med lys kant. */
@Composable
fun Modifier.glass(shape: Shape = RoundedCornerShape(26.dp)): Modifier {
    val t = LocalTokens.current
    return clip(shape).background(Brush.linearGradient(listOf(t.glassHi, t.glassLo)))
        .border(1.dp, Brush.verticalGradient(listOf(t.edge, t.edge.copy(alpha = t.edge.alpha * 0.45f))), shape)
}

/** Glass som ligger over innhold som ruller. Det bak blir uklart fra Android 12, ellers er flaten tettere. */
@Composable
fun Modifier.floatingGlass(shape: Shape): Modifier {
    val t = LocalTokens.current
    val haze = LocalHaze.current ?: return glass(shape)
    return clip(shape).hazeEffect(haze) {
        blurRadius = 26.dp
        backgroundColor = t.solid
        tints = listOf(HazeTint(t.solid.copy(alpha = if (t.night) 0.6f else 0.55f)))
        fallbackTint = HazeTint(t.solid.copy(alpha = 0.95f))
    }.border(1.dp, t.edge, shape)
}

@Composable
fun Pill(text: String, click: (() -> Unit)? = null) = Text(
    text, Modifier.clip(CircleShape).glass(CircleShape).then(if (click == null) Modifier else Modifier.clickable(role = Role.Button, onClick = click)).padding(horizontal = 12.dp, vertical = 6.dp),
    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1,
)

/** Hovedtallet i en bue på 0 til 100 ms, med satellitter i bane som flytter seg for hver måling. */
@Composable
fun Dial(big: String, unit: String, title: String, sub: String, part: Float, grade: Grade, step: Int, modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    val fill by animateFloatAsState(part.coerceIn(0f, 1f), tween(700), label = "bue")
    val turn by animateFloatAsState(step * 4f, tween(900), label = "bane")
    val (from, to) = when (grade) {
        Grade.BAD -> Color(0xFFFF9C9C) to t.critical
        Grade.OK -> Color(0xFFFFDD8A) to Color(0xFFE89A00)
        else -> Color(0xFF8FD0FF) to if (t.night) Color(0xFF3F92FF) else Color(0xFF1667E0)
    }
    Box(modifier.fillMaxWidth(), Alignment.Center) {
        BoxWithConstraints(Modifier.widthIn(max = 320.dp).aspectRatio(1.04f), Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val mid = Offset(size.width / 2, size.height / 2)
                val orbit = size.minDimension / 2 - 8.dp.toPx()
                val r = orbit - 24.dp.toPx()
                val w = 15.dp.toPx()
                drawCircle(t.edge, orbit, mid, style = Stroke(1.5.dp.toPx()))
                val box = Size(2 * r, 2 * r)
                val at = Offset(mid.x - r, mid.y - r)
                drawArc(t.track, 135f, 270f, false, at, box, style = Stroke(w, cap = StrokeCap.Round))
                if (fill > 0.01f) drawArc(
                    Brush.linearGradient(listOf(from, to), Offset(at.x, mid.y + r), Offset(mid.x + r * 0.4f, at.y)),
                    135f, 270f * fill, false, at, box, style = Stroke(w, cap = StrokeCap.Round),
                )
                listOf(-48f to 6f, 195f to 4f, 38f to 4f).forEach { (deg, dot) ->
                    val a = (deg + turn) * PI / 180
                    val o = Offset(mid.x + orbit * cos(a).toFloat(), mid.y + orbit * sin(a).toFloat())
                    if (dot > 5) drawCircle(to.copy(alpha = 0.2f), 13.dp.toPx(), o)
                    drawCircle(to, dot.dp.toPx(), o)
                }
            }
            // Buen har fast størrelse, så teksten følger den: høyst 10 % større skrift, og smalere enn åpningen nederst.
            val d = LocalDensity.current
            val k = (maxHeight / 307.dp).coerceAtMost(1f)
            CompositionLocalProvider(LocalDensity provides Density(d.density * k, d.fontScale.coerceAtMost(1.1f))) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val top = TextStyle(fontWeight = FontWeight.Bold, letterSpacing = (-2).sp, brush = Brush.verticalGradient(listOf(t.ink, if (t.night) t.series else Color(0xFF1F6FE0))))
                    BasicText(big, Modifier.widthIn(max = 200.dp), top, maxLines = 1, autoSize = TextAutoSize.StepBased(20.sp, if (big.length > 4) 44.sp else 72.sp, 1.sp))
                    Text(unit, color = t.ink2, style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                        GradeIcon(grade, 20)
                        BasicText(title, Modifier.widthIn(max = 168.dp), MaterialTheme.typography.titleLarge.copy(color = t.ink, fontWeight = FontWeight.Bold), maxLines = 1, autoSize = TextAutoSize.StepBased(12.sp, 22.sp, 0.5.sp))
                    }
                    Text(sub, Modifier.padding(top = 2.dp).widthIn(max = 146.dp), color = t.ink2, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

class Hop(val icon: ImageVector, val name: String, val value: String, val grade: Grade)

/** Leddene fra enheten til internett, på en linje. Det leddet som svikter, er merket. */
@Composable
fun Path(hops: List<Hop>) {
    val t = LocalTokens.current
    Row(
        Modifier.fillMaxWidth().drawBehind {
            val slot = size.width / hops.size
            val y = 22.dp.toPx()
            for (i in 0 until hops.size - 1) {
                val broken = hops[i + 1].grade == Grade.BAD
                drawLine(
                    if (broken) t.critical else t.series.copy(alpha = 0.35f + 0.2f * i), Offset(slot * (i + 0.5f) + 22.dp.toPx(), y), Offset(slot * (i + 1.5f) - 22.dp.toPx(), y),
                    3.dp.toPx(), StrokeCap.Round,
                )
            }
        },
    ) {
        hops.forEach { h ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box {
                    Box(Modifier.size(44.dp).glass(CircleShape), Alignment.Center) { Icon(h.icon, null, Modifier.size(22.dp), tint = t.ink) }
                    Box(Modifier.align(Alignment.BottomEnd).background(t.solid, CircleShape)) { GradeIcon(h.grade, 16) }
                }
                Text(h.value, Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                Text(h.name, color = t.ink2, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
