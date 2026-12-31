package no.oversight.starlink

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import no.oversight.starlink.core.DishAlert
import no.oversight.starlink.core.LineKind
import no.oversight.starlink.core.Sky
import no.oversight.starlink.core.Weather
import no.oversight.starlink.core.tr
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import no.oversight.starlink.core.Text as T

/** Slår været av og på. Ber om omtrentlig posisjon første gang. */
@Composable
fun rememberWeather(m: Monitor): (Boolean) -> Unit {
    val c = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { m.weather(true, it) }
    return { on ->
        if (on && ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        else m.weather(on, true)
    }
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
private fun hour(t: Long) = "%02d".format(Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).hour)

fun LazyStaggeredGridScope.weatherCard(l: Live, m: Monitor, hours: List<Weather>) {
    if (!l.demo && m.settings.weather == false) return
    card(tr("Været", "Weather")) {
        val set = rememberWeather(m)
        if (!l.demo && m.settings.place == null) {
            Note(tr("Regn, sludd og snø kan påvirke Starlink. Appen kan vise varselet her og ta det med i loggen. Den trenger omtrent hvor du er, én gang.", "Rain, sleet and snow can affect Starlink. The app can show the forecast here and include it in the log. It needs your approximate location, once."))
            l.weatherError?.let { Text(it, fontWeight = FontWeight.Medium) }
            Action(if (l.weatherBusy) tr("Finner posisjonen", "Finding your location") else tr("Bruk omtrentlig posisjon", "Use approximate location"), enabled = !l.weatherBusy) { set(true) }
            Action(tr("Nei takk", "No thanks"), primary = false) { set(false) }
            return@card
        }
        val now = hours.firstOrNull()?.takeIf { it.t == Weather.hour(System.currentTimeMillis()) }
        if (now == null) { Note(l.weatherError ?: tr("Henter varselet.", "Getting the forecast.")); return@card }
        val ink2 = LocalTokens.current.ink2
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon(now.icon, null, Modifier.size(34.dp), tint = LocalTokens.current.series)
            Text(degrees(now.temp), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Column(Modifier.weight(1f)) {
                Text(now.label, fontWeight = FontWeight.SemiBold)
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
}
