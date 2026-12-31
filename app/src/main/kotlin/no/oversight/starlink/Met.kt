package no.oversight.starlink

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import no.oversight.starlink.core.Weather
import no.oversight.starlink.core.tr
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** Varselet fra Meteorologisk institutt. Vilkårene krever at appen sier hvem den er, og ikke spør oftere enn svaret ber om. */
object Met {
    private val http by lazy { OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build() }

    /** [place] er «bredde,lengde» med to desimaler. */
    fun get(place: String, modified: String?): Forecast {
        val (lat, lon) = place.split(",")
        val req = Request.Builder().url("https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=$lat&lon=$lon")
            .header("User-Agent", "LineOversight/${BuildConfig.VERSION_NAME} github.com/e-tech75/Starlink-oversight")
        if (modified != null) req.header("If-Modified-Since", modified)
        http.newCall(req.build()).execute().use { r ->
            val expires = r.headers.getDate("Expires")?.time ?: 0
            if (r.code == 304) return Forecast(emptyList(), expires, modified)
            if (!r.isSuccessful) throw IOException("${r.code}")
            val hours = try { parse(r.body!!.string()) } catch (e: Exception) { throw IOException(e) }
            return Forecast(hours, expires, r.header("Last-Modified"))
        }
    }

    /** Bare timene som har eget varsel. Lenger fram i tid gjelder varselet seks timer om gangen. */
    fun parse(json: String): List<Weather> {
        val a = JSONObject(json).getJSONObject("properties").getJSONArray("timeseries")
        return (0 until a.length()).mapNotNull { i ->
            val e = a.getJSONObject(i)
            val data = e.getJSONObject("data")
            val next = data.optJSONObject("next_1_hours") ?: return@mapNotNull null
            val now = data.getJSONObject("instant").getJSONObject("details")
            fun JSONObject.f(k: String) = if (has(k)) getDouble(k).toFloat() else null
            Weather(Instant.parse(e.getString("time")).toEpochMilli(), now.f("air_temperature"), next.optJSONObject("details")?.f("precipitation_amount"), now.f("wind_speed"), next.getJSONObject("summary").getString("symbol_code"))
        }
    }
}

/** Omtrentlig posisjon, hentet én gang når brukeren ber om det, og rundet av til omtrent én kilometer. */
object Place {
    @SuppressLint("MissingPermission") // en manglende tillatelse blir et tomt svar
    suspend fun find(c: Context): String? {
        val lm = c.getSystemService(LocationManager::class.java)
        val names = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        val old = names.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }?.takeIf { System.currentTimeMillis() - it.time < 86_400_000 }
        val here = old ?: names.firstNotNullOfOrNull { n ->
            withTimeoutOrNull(20_000) {
                suspendCancellableCoroutine<Location?> { k ->
                    val stop = CancellationSignal()
                    k.invokeOnCancellation { stop.cancel() }
                    try { LocationManagerCompat.getCurrentLocation(lm, n, stop, ContextCompat.getMainExecutor(c)) { if (k.isActive) k.resume(it) } } catch (_: Exception) { if (k.isActive) k.resume(null) }
                }
            }
        }
        return here?.let { roundPlace(it.latitude, it.longitude) }
    }
}

/** Hva brukeren kan gjøre når posisjonen ikke ble funnet. */
fun placeHelp(allowed: Boolean) =
    if (allowed) tr("Fant ikke posisjonen. Slå på Posisjon i Android og prøv igjen.", "Could not find your location. Turn on Location in Android and try again.")
    else tr("Appen fikk ikke lov til å bruke posisjonen. Du kan tillate det i Android, under appens tillatelser.", "The app was not allowed to use your location. You can allow it in Android, under the app's permissions.")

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
