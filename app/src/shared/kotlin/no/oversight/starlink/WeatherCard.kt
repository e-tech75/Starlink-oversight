package no.oversight.starlink

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Grain
import androidx.compose.material.icons.outlined.Thunderstorm
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import no.oversight.starlink.core.Day
import no.oversight.starlink.core.DishAlert
import no.oversight.starlink.core.LineKind
import no.oversight.starlink.core.Rough
import no.oversight.starlink.core.Sky
import no.oversight.starlink.core.Weather
import no.oversight.starlink.core.nowMs
import no.oversight.starlink.core.tr
import kotlin.math.abs
import kotlin.math.roundToInt
import no.oversight.starlink.core.Text as T

/** Svaret fra Meteorologisk institutt. Er [hours] tom, er varselet uendret siden [modified]. */
class Forecast(val hours: List<Weather>, val expires: Long, val modified: String?)

/** Posisjonen avrundet til to desimaler, omtrent én kilometer. */
fun roundPlace(lat: Double, lon: Double) = listOf(lat, lon).joinToString(",") { v ->
    val n = (v * 100).roundToInt()
    (if (n < 0) "-" else "") + "${abs(n) / 100}." + "${abs(n) % 100}".padStart(2, '0')
}

private val Weather.icon get() = when (sky) {
    Sky.CLEAR, Sky.FAIR -> if (night) Icons.Outlined.Bedtime else Icons.Outlined.WbSunny
    Sky.PARTLY, Sky.CLOUDY, Sky.FOG -> Icons.Outlined.Cloud
    Sky.RAIN -> Icons.Outlined.WaterDrop
    Sky.SLEET -> Icons.Outlined.Grain
    Sky.SNOW -> Icons.Outlined.AcUnit
    Sky.THUNDER -> Icons.Outlined.Thunderstorm
}

private fun degrees(v: Float?) = if (v == null) "" else "${v.roundToInt()}°" // roundToInt gir aldri minus null
private fun hour(t: Long) = "${Day.hour(t)}".padStart(2, '0')

@Composable
fun ColumnScope.WeatherBody(l: Live, m: Monitor, hours: List<Weather>) {
    val set = rememberWeather(m)
    if (!l.demo && m.settings.place == null) {
        Note(tr("Regn, sludd og snø kan påvirke Starlink. Appen kan vise varselet her og ta det med i loggen. Den trenger omtrent hvor du er, én gang.", "Rain, sleet and snow can affect Starlink. The app can show the forecast here and include it in the log. It needs your approximate location, once."))
        l.weatherError?.let { Text(it, fontWeight = FontWeight.Medium) }
        Action(if (l.weatherBusy) tr("Finner posisjonen", "Finding your location") else tr("Bruk omtrentlig posisjon", "Use approximate location"), enabled = !l.weatherBusy) { set(true) }
        Action(tr("Nei takk", "No thanks"), primary = false) { set(false) }
        return
    }
    val now = hours.firstOrNull()?.takeIf { it.t == Weather.hour(nowMs()) }
    if (now == null) { Note(l.weatherError ?: tr("Henter varselet.", "Getting the forecast.")); return }
    val ink2 = LocalTokens.current.ink2
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(now.icon, null, Modifier.size(34.dp), tint = LocalTokens.current.series)
        Text(degrees(now.temp), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Column(Modifier.weight(1f)) {
            Text(now.rough?.takeIf { it != Rough.WIND }?.label ?: now.label, fontWeight = FontWeight.SemiBold)
            Text(listOfNotNull(now.rain?.takeIf { it > 0 }?.let { T.num(it, "mm", 1) }, now.wind?.let { tr("vind", "wind") + " " + T.num(it, "m/s") }).joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = ink2)
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        hours.drop(1).filterIndexed { i, _ -> i % 2 == 0 }.take(6).forEach { h ->
            val rain = h.rain?.takeIf { it > 0 }?.let { T.num(it, "mm", 1) }.orEmpty()
            Column(
                Modifier.clearAndSetSemantics { contentDescription = "${hour(h.t)}: ${h.label}, ${degrees(h.temp)} $rain".trim() },
                Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally,
            ) {
                Text(hour(h.t), style = MaterialTheme.typography.labelMedium, color = ink2)
                Icon(h.icon, null, Modifier.size(20.dp), tint = if (h.rough != null) LocalTokens.current.warning else ink2)
                Text(degrees(h.temp), fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    if (m.measured(l) == LineKind.STARLINK) {
        hours.take(13).firstOrNull { it.rough != null }?.let { h ->
            val r = h.rough!!
            Text(r.label + (if (h.t == now.t) tr(" nå", " now") else tr(" fra kl. ", " from ") + hour(h.t) + tr("", ":00")) + ". " + r.advice, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
        }
        if (l.dish?.alerts?.contains(DishAlert.HEATING) == true) Note(tr("Antennen smelter snø nå.", "The dish is melting snow now."))
    }
    Text(if (l.demo) tr("Oppdiktet varsel", "Made-up forecast") else tr("Varsel fra Meteorologisk institutt", "Forecast from MET Norway"), style = MaterialTheme.typography.bodySmall, color = ink2)
}
