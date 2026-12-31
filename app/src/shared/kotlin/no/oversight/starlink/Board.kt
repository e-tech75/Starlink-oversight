package no.oversight.starlink

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import no.oversight.starlink.core.Grade
import no.oversight.starlink.core.Limits
import no.oversight.starlink.core.LineLog
import no.oversight.starlink.core.Summary
import no.oversight.starlink.core.weatherNotes
import no.oversight.starlink.core.mid
import no.oversight.starlink.core.tr
import no.oversight.starlink.core.Text as T

/** Loggen som går, samlet på ett skjermbilde. Brukes på nettbrett i liggende stilling. */
@Composable
fun LogBoard(
    height: Dp, l: Live, log: LineLog, line: String, period: String, part: Float?, s: Summary, points: List<Pt>, step: Long, time: (Long) -> String, top: FocusRequester,
    bar: @Composable () -> Unit, test: () -> Unit, options: (@Composable ColumnScope.() -> Unit)?, report: @Composable ColumnScope.() -> Unit,
) = Column(Modifier.fillMaxWidth().height(height), Arrangement.spacedBy(12.dp)) {
    val v = s.verdict(log.obstructedPct)
    Row(Modifier.fillMaxWidth().height(74.dp).glass().padding(start = 18.dp, end = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        GradeIcon(v, 40)
        Column(Modifier.weight(1f).focusRequester(top).focusable(), Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Row(Modifier.weight(1f), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    Text("${log.name}: ${v.label.mid()}", Modifier.weight(1f, fill = false), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(line, color = LocalTokens.current.series, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                Note(period)
            }
            if (part != null) LinearProgressIndicator({ part }, Modifier.fillMaxWidth())
        }
        Row(verticalAlignment = Alignment.CenterVertically) { bar() }
    }
    Row(Modifier.fillMaxWidth().weight(1f), Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight().glass().padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp)) { Results(l, log, s, points, step, time, test) }
        Column(Modifier.width(356.dp).fillMaxHeight(), Arrangement.spacedBy(12.dp)) {
            options?.let { Side(tr("Valg for loggen", "Log options"), Modifier, it) }
            Side(tr("Rapport", "Report"), Modifier.weight(1f), report)
        }
    }
}

@Composable
private fun Side(title: String, modifier: Modifier, body: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().glass().padding(horizontal = 18.dp, vertical = 14.dp), Arrangement.spacedBy(6.dp)) { Title(title); body() }

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

@Composable
private fun ColumnScope.Results(l: Live, log: LineLog, s: Summary, points: List<Pt>, step: Long, time: (Long) -> String, test: () -> Unit) {
    // Med sikten til antennen er alle åtte rutene i bruk, og knappen flytter opp til overskriften.
    val sight = log.obstructedPct
    val can = l.mode == Mode.OK && l.speedPhase == null
    Row(Modifier.fillMaxWidth().height(40.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Title(tr("Resultat", "Results"))
        Text(
            l.speedError ?: tr("Hak: innenfor grensen for bra", "Tick: within the limit for good"), Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall, color = LocalTokens.current.ink2, textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        if (sight != null) {
            if (l.speedPhase != null) { Text(l.speedPhase, fontWeight = FontWeight.Medium); Text(T.num(l.speedNow, "Mbit/s"), fontWeight = FontWeight.Bold) }
            else Button(test, enabled = can) { Text(tr("Test farten", "Test the speed")) }
        }
    }
    val last = s.speeds.maxByOrNull { it.t }
    Tiles {
        val n = s.speeds.size
        Number(tr("Fart ned", "Download"), T.num(s.medianDown, "Mbit/s"), if (n == 0) tr("ingen test ennå", "no test yet") else if (n == 1) tr("median, 1 test", "median, 1 test") else tr("median, $n tester", "median, $n tests"))
        Number(tr("Fart opp", "Upload"), T.num(s.medianUp, "Mbit/s"), last?.let { tr("sist målt", "last measured") + " ${time(it.t)}" } ?: tr("ingen test ennå", "no test yet"))
        Number(tr("Oppetid", "Uptime"), T.uptime(s.uptimePct), tr("bra fra 99,5 %", "good from 99.5%"), Limits.uptime(s.uptimePct))
        val home = tr("hjemme: ${s.homeOutages.size}, teller ikke", "at home: ${s.homeOutages.size}, not counted")
        Number(
            tr("Brudd på linja", "Line outages"), if (s.outages.isEmpty()) tr("ingen", "none") else "${s.outages.size}",
            s.outages.maxByOrNull { it.durationMs }?.let { tr("i alt ${T.duration(s.downtimeMs)}", "total ${T.duration(s.downtimeMs)}") + "\n" + tr("lengste ${T.duration(it.durationMs)}", "longest ${T.duration(it.durationMs)}") + "\n$home" } ?: home,
        )
    }
    Tiles {
        Number("Ping", T.num(s.ping, "ms"), tr("bra til 60 ms", "good up to 60 ms"), Limits.ping(s.ping))
        Number("Jitter", T.num(s.jitter, "ms"), tr("bra til 30 ms", "good up to 30 ms"), Limits.jitter(s.jitter))
        Number(tr("Pakketap", "Packet loss"), T.num(s.lossPct, "%", 1), tr("bra til 1 %", "good up to 1%"), Limits.loss(s.lossPct))
        if (sight != null) Number(tr("Sikt hindret", "View obstructed"), T.num(sight, "%", 1), tr("bra til 1 %", "good up to 1%"), Limits.obstruction(sight))
        else Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            if (l.speedPhase != null) {
                Text(l.speedPhase, color = LocalTokens.current.ink2, style = MaterialTheme.typography.labelLarge)
                Text(T.num(l.speedNow, "Mbit/s"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                Button(test, Modifier.fillMaxWidth(), can) { Text(tr("Test farten", "Test the speed"), maxLines = 1) }
                Text(tr("200 til 500 MB", "200 to 500 MB"), style = MaterialTheme.typography.bodySmall, color = LocalTokens.current.ink2)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        s.fits().forEach { Column(Modifier.weight(1f).pane().padding(horizontal = 14.dp, vertical = 9.dp)) { Fact(it.name, it.grade.label.mid(), it.grade) } }
    }
    Column(Modifier.fillMaxWidth().weight(1f).pane().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text(tr("Ping siden start (ms)", "Ping since start (ms)"), fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (s.to - s.from > 15 * 60_000 && s.coveragePct < 80) Text(
                tr("Bare ${T.num(s.coveragePct, "%")} av perioden er målt, så resultatet er usikkert.", "Only ${T.num(s.coveragePct, "%")} of the period has been measured, so the result is uncertain."),
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = LocalTokens.current.ink2, textAlign = TextAlign.End, maxLines = 2,
            )
        }
        LineChart(points, "ms", step * 3, tr("Ping siden start", "Ping since start"), time, tr("Bra under", "Good below") to 60f, Modifier.weight(1f), fill = true)
        if (s.checks > 0) Text(T.checks(s.checks), style = MaterialTheme.typography.bodySmall, color = LocalTokens.current.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        s.weatherNotes(log.kind).takeIf { it.isNotEmpty() }?.let { w -> Text(w.joinToString(" "), style = MaterialTheme.typography.bodySmall, color = LocalTokens.current.ink2, maxLines = 3, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun Modifier.pane() = background(LocalTokens.current.series.copy(alpha = 0.10f), RoundedCornerShape(16.dp))

@Composable
private fun Tiles(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) { content() }

/** Ett tall med navn over og forklaring under. Enheten er mindre enn tallet. */
@Composable
private fun RowScope.Number(name: String, value: String, sub: String, grade: Grade? = null) = Column(Modifier.weight(1f).fillMaxHeight().pane().padding(horizontal = 14.dp, vertical = 9.dp)) {
    val ink2 = LocalTokens.current.ink2
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f), color = ink2, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        if (grade != null) GradeIcon(grade, 18)
    }
    val unit = if (value.first().isDigit() && value.count { it == ' ' } == 1) value.indexOf(' ') else value.length
    val text = buildAnnotatedString { append(value); addStyle(SpanStyle(fontSize = 0.68.em), unit, value.length) }
    Text(text, style = if (value.length > 11) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(sub, color = ink2, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
}
