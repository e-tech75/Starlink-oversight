package no.oversight.starlink

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import no.oversight.starlink.core.Speed
import no.oversight.starlink.core.tr
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** Hjemmenettet. Alle målinger bindes hit, ellers ville telefonen brukt mobilnettet når Starlink er nede. */
data class Lan(val net: Network, val gateway: String?, val wifi: Boolean, val rssi: Int?, val linkMbps: Int?)

class LanWatcher(context: Context) {
    val lan = MutableStateFlow<Lan?>(null)
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val wm = context.applicationContext.getSystemService(WifiManager::class.java)

    init {
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        cm.registerNetworkCallback(req, object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                lan.value = Lan(network, gateway(cm.getLinkProperties(network)), true, null, null)
            }

            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = change(network) { it.copy(gateway = gateway(lp)) }

            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) = change(network) {
                val wifi = c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                @Suppress("DEPRECATION")
                val info = if (!wifi) null else if (Build.VERSION.SDK_INT >= 31) c.transportInfo as? WifiInfo else wm.connectionInfo
                it.copy(wifi = wifi, rssi = info?.rssi?.takeIf { r -> r in -120..-1 }, linkMbps = info?.linkSpeed?.takeIf { s -> s > 0 })
            }

            override fun onLost(network: Network) { if (lan.value?.net == network) lan.value = null }
        })
    }

    private fun change(n: Network, f: (Lan) -> Lan) { lan.value?.let { if (it.net == n) lan.value = f(it) } }

    private fun gateway(lp: LinkProperties?): String? =
        lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
}

/** Svartid målt som tiden det tar å åpne en forbindelse. Krever ikke spesielle rettigheter, og kan bindes til hjemmenettet. */
object Probe {
    private const val TIMEOUT = 950 // en pakke som må sendes på nytt etter ett sekund, regnes som tapt
    val targets = listOf("1.1.1.1", "8.8.8.8")

    fun connect(net: Network, host: String, port: Int): Float? {
        var s: Socket? = null
        var t = System.nanoTime()
        return try {
            // Allerede her kan Android si nei, for eksempel når nettet nettopp forsvant eller en VPN stenger for det.
            s = net.socketFactory.createSocket()
            t = System.nanoTime()
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), TIMEOUT)
            (System.nanoTime() - t) / 1e6f
        } catch (e: ConnectException) {
            // Et avslag er også et svar, men bare når det kom fra maskinen i andre enden.
            if (e.message?.contains("ECONNREFUSED") == true) (System.nanoTime() - t) / 1e6f else null
        } catch (_: IOException) {
            null
        } finally {
            runCatching { s?.close() }
        }
    }

    /** Om appen får bruke hjemmenettet direkte. Et nei betyr ikke at linja er nede. */
    fun allowed(net: Network) = try { net.socketFactory.createSocket().close(); true } catch (_: IOException) { false }

    fun gateway(net: Network, host: String): Float? = connect(net, host, 53) ?: connect(net, host, 80)
}

/** Fartstest mot Cloudflare. Bruker mye data, og kjøres bare når du ber om det eller har slått på faste tester. */
class SpeedTest(net: Network) {
    private val http = OkHttpClient.Builder()
        .socketFactory(net.socketFactory)
        .dns(object : Dns { override fun lookup(hostname: String) = net.getAllByName(hostname).toList() })
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).writeTimeout(5, TimeUnit.SECONDS)
        .build()

    fun run(now: Long, ping: Float?, progress: (String, Float) -> Unit): Speed {
        try {
            val down = measure(tr("Laster ned", "Downloading"), progress) { bytes, until ->
                http.newCall(Request.Builder().url("$BASE/__down?bytes=25000000").build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException(tr("fartstjeneren svarte ${r.code}", "the speed server replied ${r.code}"))
                    val buf = ByteArray(64 * 1024)
                    val src = r.body!!.byteStream()
                    while (System.nanoTime() < until) {
                        val n = src.read(buf)
                        if (n < 0) break
                        bytes.addAndGet(n.toLong())
                    }
                }
            }
            val up = measure(tr("Laster opp", "Uploading"), progress) { bytes, until ->
                val body = object : RequestBody() {
                    override fun contentType() = "application/octet-stream".toMediaType()
                    override fun writeTo(sink: BufferedSink) {
                        val buf = ByteArray(16 * 1024)
                        var sent = 0
                        while (sent < 10_000_000 && System.nanoTime() < until) {
                            sink.write(buf); sink.flush()
                            sent += buf.size
                            bytes.addAndGet(buf.size.toLong())
                        }
                    }
                }
                http.newCall(Request.Builder().url("$BASE/__up").post(body).build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException(tr("fartstjeneren svarte ${r.code}", "the speed server replied ${r.code}"))
                }
            }
            return Speed(now, down, up, ping)
        } finally {
            http.dispatcher.cancelAll()
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
        }
    }

    private fun measure(name: String, progress: (String, Float) -> Unit, work: (AtomicLong, Long) -> Unit): Float {
        val bytes = AtomicLong()
        val start = System.nanoTime()
        val until = start + SECONDS * 1_000_000_000L
        var error: IOException? = null
        val threads = List(4) {
            thread {
                try { while (System.nanoTime() < until) work(bytes, until) } catch (e: IOException) { if (System.nanoTime() < until) error = e }
            }
        }
        var warm = 0L
        var warmAt = start
        var last = 0f
        while (System.nanoTime() < until && threads.any { it.isAlive }) {
            Thread.sleep(250)
            // Raske linjer kan bli bremset av fartstjeneren mot slutten. Da gjelder det som alt er målt.
            if (error != null) break
            val t = System.nanoTime()
            if (warmAt == start && t - start > 2_000_000_000L) { warmAt = t; warm = bytes.get() } // oppstarten telles ikke
            last = (bytes.get() - warm) * 8f / ((t - warmAt) / 1e9f) / 1e6f
            progress(name, last)
        }
        val seen = warmAt - start > 0 && last > 0 && System.nanoTime() - warmAt > 1_500_000_000L
        if (error != null) http.dispatcher.cancelAll()
        threads.forEach { it.join(6000) }
        error?.let { if (!seen) throw it }
        if (bytes.get() == 0L) throw IOException(tr("ingen data kom fram", "no data got through"))
        return last
    }

    private companion object {
        const val BASE = "https://speed.cloudflare.com"
        const val SECONDS = 9
    }
}
