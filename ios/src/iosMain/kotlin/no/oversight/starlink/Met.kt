package no.oversight.starlink

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import no.oversight.starlink.core.IOException
import no.oversight.starlink.core.Weather
import no.oversight.starlink.core.tr
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLErrorDenied
import platform.CoreLocation.kCLLocationAccuracyKilometer
import platform.Foundation.NSData
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSISO8601DateFormatter
import platform.Foundation.NSJSONSerialization
import platform.Foundation.NSLocale
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.dataUsingEncoding
import platform.Foundation.setValue
import platform.Foundation.timeIntervalSince1970
import platform.darwin.NSObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Varselet fra Meteorologisk institutt. Vilkårene krever at appen sier hvem den er, og ikke spør oftere enn svaret ber om. */
object Met {
    // Uten eget mellomlager, ellers ville iOS svart 200 med det gamle varselet i stedet for 304.
    private val http by lazy {
        NSURLSession.sessionWithConfiguration(NSURLSessionConfiguration.ephemeralSessionConfiguration.apply {
            requestCachePolicy = NSURLRequestReloadIgnoringLocalCacheData
            timeoutIntervalForResource = 20.0
        })
    }

    /** [place] er «bredde,lengde» med to desimaler. */
    suspend fun get(place: String, modified: String?): Forecast {
        val (lat, lon) = place.split(",")
        val req = NSMutableURLRequest(NSURL(string = "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=$lat&lon=$lon"))
        req.setValue("LineOversight/${appVersion()} github.com/e-tech75/Starlink-oversight", "User-Agent")
        if (modified != null) req.setValue(modified, "If-Modified-Since")
        val (body, r) = suspendCancellableCoroutine<Pair<NSData?, NSHTTPURLResponse>> { k ->
            val task = http.dataTaskWithRequest(req) { data, response, error ->
                val h = response as? NSHTTPURLResponse
                if (h != null && error == null) k.resume(data to h) else k.resumeWithException(IOException(error?.localizedDescription))
            }
            k.invokeOnCancellation { task.cancel() }
            task.resume()
        }
        val expires = r.valueForHTTPHeaderField("Expires")?.let(::httpDate) ?: 0
        if (r.statusCode == 304L) return Forecast(emptyList(), expires, modified)
        if (r.statusCode !in 200L..299L || body == null) throw IOException("${r.statusCode}")
        return Forecast(parse(body), expires, r.valueForHTTPHeaderField("Last-Modified"))
    }

    fun httpDate(s: String): Long? = NSDateFormatter().run {
        locale = NSLocale("en_US_POSIX")
        dateFormat = "EEE, dd MMM yyyy HH:mm:ss zzz"
        dateFromString(s)?.let { (it.timeIntervalSince1970 * 1000).toLong() }
    }

    fun parse(json: String): List<Weather> = parse(NSString.create(string = json).dataUsingEncoding(NSUTF8StringEncoding) ?: throw IOException("tomt svar"))

    /** Bare timene som har eget varsel. Lenger fram i tid gjelder varselet seks timer om gangen. */
    private fun parse(json: NSData): List<Weather> {
        fun Any?.at(k: String) = (this as? Map<*, *>)?.get(k)
        fun Any?.f(k: String) = (at(k) as? Number)?.toFloat()
        val iso = NSISO8601DateFormatter()
        val all = NSJSONSerialization.JSONObjectWithData(json, 0u, null).at("properties").at("timeseries") as? List<*> ?: throw IOException("ukjent svar")
        return all.mapNotNull { e ->
            val next = e.at("data").at("next_1_hours") ?: return@mapNotNull null
            val now = e.at("data").at("instant").at("details")
            val t = (e.at("time") as? String)?.let(iso::dateFromString) ?: return@mapNotNull null
            Weather((t.timeIntervalSince1970 * 1000).toLong(), now.f("air_temperature"), next.at("details").f("precipitation_amount"), now.f("wind_speed"), next.at("summary").at("symbol_code") as? String ?: return@mapNotNull null)
        }
    }
}

/** Omtrentlig posisjon, hentet én gang når brukeren ber om det. Info.plist ber iOS om omtrentlig og ikke nøyaktig posisjon. */
object Place {
    private class Listener : NSObject(), CLLocationManagerDelegateProtocol {
        var answer: CompletableDeferred<Unit>? = null
        var here: CompletableDeferred<String?>? = null

        override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) {
            if (manager.authorizationStatus != kCLAuthorizationStatusNotDetermined) answer?.complete(Unit)
        }

        override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
            (didUpdateLocations.lastOrNull() as? CLLocation)?.coordinate?.useContents { here?.complete(roundPlace(latitude, longitude)) }
        }

        // iOS leter videre etter de fleste feil. Er tilgangen trukket tilbake, er det ingenting å vente på.
        override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) { if (didFailWithError.code == kCLErrorDenied) here?.complete(null) }
    }

    private val listener = Listener() // holdes i live her, for iOS gjør det ikke
    private val manager by lazy { CLLocationManager().apply { delegate = listener; desiredAccuracy = kCLLocationAccuracyKilometer } } // må lages på hovedtråden
    private val allowed get() = manager.authorizationStatus.let { it == kCLAuthorizationStatusAuthorizedWhenInUse || it == kCLAuthorizationStatusAuthorizedAlways }

    /** Spør brukeren første gang. Senere gjelder svaret som er gitt. */
    suspend fun ask(): Boolean = withContext(Dispatchers.Main) {
        if (manager.authorizationStatus == kCLAuthorizationStatusNotDetermined) {
            val a = CompletableDeferred<Unit>()
            listener.answer = a
            manager.requestWhenInUseAuthorization()
            a.await()
        }
        allowed
    }

    suspend fun find(): String? = withContext(Dispatchers.Main) {
        if (!allowed) return@withContext null
        // Lytter til den første posisjonen kommer. Ett enkelt spørsmål kan bli stående uten svar rett etter at brukeren har sagt ja.
        val h = CompletableDeferred<String?>()
        listener.here = h
        manager.startUpdatingLocation()
        try {
            withTimeoutOrNull(30_000) { h.await() } ?: manager.location?.coordinate?.useContents { roundPlace(latitude, longitude) }
        } finally {
            manager.stopUpdatingLocation()
        }
    }
}

/** Hva brukeren kan gjøre når posisjonen ikke ble funnet. */
fun placeHelp(allowed: Boolean) =
    if (allowed) tr("Fant ikke posisjonen. Prøv igjen om litt.", "Could not find your location. Try again shortly.")
    else tr("Appen fikk ikke lov til å bruke posisjonen. Du kan tillate det i Innstillinger på enheten, under Personvern og Stedstjenester.", "The app was not allowed to use your location. You can allow it in the device's Settings, under Privacy and Location Services.")

/** Slår været av og på. Ber om omtrentlig posisjon første gang. */
@Composable
fun rememberWeather(m: Monitor): (Boolean) -> Unit {
    val scope = rememberCoroutineScope()
    return { on -> if (on) scope.launch { m.weather(true, Place.ask()) } else m.weather(false, true) }
}
