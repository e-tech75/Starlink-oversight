package no.oversight.starlink

import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.flow.MutableStateFlow
import no.oversight.starlink.core.IOException
import no.oversight.starlink.core.Pipe
import no.oversight.starlink.core.Speed
import no.oversight.starlink.core.nanos
import no.oversight.starlink.core.speedBytes
import no.oversight.starlink.core.speedRefusal
import no.oversight.starlink.core.tr
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableData
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDataDelegateProtocol
import platform.Foundation.NSURLSessionDataTask
import platform.Foundation.NSURLSessionTask
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.dataWithLength
import platform.Foundation.setHTTPMethod
import platform.Foundation.uploadTaskWithRequest
import platform.Network.nw_endpoint_copy_address_string
import platform.Network.nw_interface_get_index
import platform.Network.nw_interface_type_t
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_interface_type_wired
import platform.Network.nw_path_enumerate_gateways
import platform.Network.nw_path_enumerate_interfaces
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_create_with_type
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_monitor_t
import platform.Network.nw_path_status_satisfied
import platform.darwin.NSObject
import platform.darwin.dispatch_queue_create
import platform.posix.AF_INET
import platform.posix.ECONNREFUSED
import platform.posix.EINPROGRESS
import platform.posix.F_SETFL
import platform.posix.IPPROTO_IP
import platform.posix.IPPROTO_TCP
import platform.posix.O_NONBLOCK
import platform.posix.POLLIN
import platform.posix.POLLOUT
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_ERROR
import platform.posix.SO_NOSIGPIPE
import platform.posix.TCP_NODELAY
import platform.posix.close
import platform.posix.connect
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.getsockopt
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.recv
import platform.posix.send
import platform.posix.setsockopt
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.posix.usleep
import kotlin.concurrent.Volatile

/** Nettkortet målingene bindes til. [session] er ny hver gang enheten kobler seg til, så et nytt Wi-Fi regnes som et nytt nett. */
data class Net(val index: UInt, val gateway: String?, val session: Int)

/** Følger med på Wi-Fi og kabel hver for seg. Da spiller det ingen rolle om en VPN eller mobilnettet er standardveien ut. */
class LanWatcher {
    val lan = MutableStateFlow<Lan?>(null)
    private val queue = dispatch_queue_create("oversight.net", null)
    private val monitors = ArrayList<nw_path_monitor_t>() // må holdes i live
    private var wifi: Lan? = null
    private var wired: Lan? = null
    private var session = 0

    init {
        watch(nw_interface_type_wifi) { wifi = it }
        watch(nw_interface_type_wired) { wired = it }
    }

    private fun watch(type: nw_interface_type_t, set: (Lan?) -> Unit) {
        val m = nw_path_monitor_create_with_type(type)
        monitors += m
        var mine = -1
        nw_path_monitor_set_queue(m, queue)
        nw_path_monitor_set_update_handler(m) { path ->
            if (nw_path_get_status(path) == nw_path_status_satisfied) {
                if (mine < 0) mine = ++session
                var index = 0u
                var gw: String? = null
                nw_path_enumerate_interfaces(path) { i -> index = nw_interface_get_index(i); false }
                nw_path_enumerate_gateways(path) { e ->
                    gw = nw_endpoint_copy_address_string(e)?.toKString()?.takeIf { ip4(it) != null }
                    gw == null
                }
                set(Lan(Net(index, gw, mine), gw, type == nw_interface_type_wifi, null, null))
            } else {
                mine = -1
                set(null)
            }
            lan.value = wifi ?: wired
        }
        nw_path_monitor_start(m)
    }
}

private fun ip4(s: String): UInt? {
    val p = s.split('.').map { it.toUIntOrNull()?.takeIf { n -> n < 256u } ?: return null }
    return if (p.size != 4) null else p[0] or (p[1] shl 8) or (p[2] shl 16) or (p[3] shl 24) // nettverksrekkefølge i minnet
}

private const val BOUND_IF = 25 // IP_BOUND_IF i netinet/in.h
private val simulator = NSProcessInfo.processInfo.environment["SIMULATOR_UDID"] != null

private fun ready(fd: Int, what: Int, ms: Int): Boolean = memScoped {
    val p = alloc<pollfd>()
    p.fd = fd
    p.events = what.convert()
    poll(p.ptr, 1u, ms) > 0
}

/** Åpner en forbindelse på [net]. Gir socket og null, eller -1 og feilkoden. Null som kode betyr tidsavbrudd. */
private fun dial(net: Net, host: String, port: Int, ms: Int): Pair<Int, Int> = memScoped {
    val ip = ip4(host) ?: return -1 to -1
    val fd = socket(AF_INET, SOCK_STREAM, 0)
    if (fd < 0) return -1 to errno
    val on = alloc<IntVar>().apply { value = 1 }
    setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, on.ptr, sizeOf<IntVar>().convert())
    setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, on.ptr, sizeOf<IntVar>().convert())
    // I simulatoren er nettet Mac-ens eget, og der ligger den falske antennen på en annen adresse enn nettkortet.
    if (!simulator) {
        val i = alloc<UIntVar>().apply { value = net.index }
        setsockopt(fd, IPPROTO_IP, BOUND_IF, i.ptr, sizeOf<UIntVar>().convert())
    }
    fcntl(fd, F_SETFL, O_NONBLOCK)
    val a = alloc<sockaddr_in>().apply {
        sin_len = sizeOf<sockaddr_in>().convert()
        sin_family = AF_INET.convert()
        sin_port = (((port and 0xff) shl 8) or (port ushr 8)).convert()
        sin_addr.s_addr = ip
    }
    var err = if (connect(fd, a.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) == 0) 0 else errno
    if (err == EINPROGRESS) {
        if (!ready(fd, POLLOUT, ms)) { close(fd); return -1 to 0 }
        val e = alloc<IntVar>()
        val n = alloc<socklen_tVar>().apply { value = sizeOf<IntVar>().convert() }
        getsockopt(fd, SOL_SOCKET, SO_ERROR, e.ptr, n.ptr)
        err = e.value
    }
    if (err != 0) { close(fd); return -1 to err }
    fd to 0
}

/** Svartid målt som tiden det tar å åpne en forbindelse, bundet til hjemmenettet. */
object Probe {
    private const val TIMEOUT = 950 // en pakke som må sendes på nytt etter ett sekund, regnes som tapt
    val targets = listOf("1.1.1.1", "8.8.8.8")

    fun connect(net: Net, host: String, port: Int): Float? {
        val t = nanos()
        val (fd, err) = dial(net, host, port, TIMEOUT)
        val ms = (nanos() - t) / 1e6f
        if (fd >= 0) close(fd)
        return if (fd >= 0 || err == ECONNREFUSED) ms else null // et avslag er også et svar
    }

    fun allowed(net: Net) = true
    fun gateway(net: Net, host: String): Float? = connect(net, host, 53) ?: connect(net, host, 80)
}

class TcpPipe(net: Net, host: String, port: Int) : Pipe {
    private val fd = dial(net, host, port, 2000).first.also { if (it < 0) throw IOException("antennen svarer ikke") }

    override fun read(max: Int): ByteArray {
        val b = ByteArray(minOf(max, 64 * 1024))
        if (b.isEmpty()) return b
        if (!ready(fd, POLLIN, 4000)) throw IOException("antennen brukte for lang tid")
        val n = b.usePinned { recv(fd, it.addressOf(0), b.size.convert(), 0) }.toInt()
        if (n < 0) throw IOException("mistet kontakten med antennen")
        return b.copyOf(n)
    }

    override fun write(b: ByteArray) {
        var at = 0
        while (at < b.size) {
            if (!ready(fd, POLLOUT, 4000)) throw IOException("antennen brukte for lang tid")
            val n = b.usePinned { send(fd, it.addressOf(at), (b.size - at).convert(), 0) }.toInt()
            if (n < 0) throw IOException("mistet kontakten med antennen")
            at += n
        }
    }

    override fun close() { close(fd) }
}

/** Fartstest mot Cloudflare. Mobilnettet er stengt ute, så testen aldri måler feil linje. */
class SpeedTest(@Suppress("UNUSED_PARAMETER") net: Net) {
    fun run(now: Long, ping: Float?, progress: (String, Float) -> Unit): Speed {
        val down = measure(tr("Laster ned", "Downloading"), false, progress)
        val up = measure(tr("Laster opp", "Uploading"), true, progress)
        return Speed(now, down, up, ping)
    }

    private fun measure(name: String, up: Boolean, progress: (String, Float) -> Unit): Float {
        val start = nanos()
        val load = Load(up, start + SECONDS * 1_000_000_000L)
        val conf = NSURLSessionConfiguration.ephemeralSessionConfiguration.apply {
            allowsCellularAccess = false
            timeoutIntervalForRequest = 5.0
            HTTPMaximumConnectionsPerHost = 4
        }
        val s = NSURLSession.sessionWithConfiguration(conf, load, null)
        try {
            repeat(4) { load.next(s) }
            var warm = 0L
            var warmAt = start
            var last = 0f
            // Fartstjeneren avviser av og til enkelte forespørsler. De startes igjen her, mens resten måler videre.
            var again = 0
            var pause = 0L
            var resumeAt = 0L
            while (nanos() < load.until && load.failed < 16) {
                usleep(250_000u)
                val t = nanos()
                if (again == load.failed) resumeAt = 0L
                else if (resumeAt == 0L) { pause = if (load.bytes > 0) 400_000_000L else pause + 400_000_000L; resumeAt = t + pause }
                else if (t >= resumeAt) { resumeAt = 0L; while (again < load.failed) { again++; load.next(s) } }
                if (warmAt == start && t - start > 2_000_000_000L) { warmAt = t; warm = load.bytes } // oppstarten telles ikke
                last = (load.bytes - warm) * 8f / ((t - warmAt) / 1e9f) / 1e6f
                if (t > warmAt) progress(name, last)
            }
            val enough = warmAt > start && last > 0 && nanos() - warmAt > 1_750_000_000L
            if (!enough) throw IOException(load.error ?: tr("ingen data kom fram", "no data got through"))
            return last
        } finally {
            s.invalidateAndCancel()
        }
    }

    /** Teller byte. Kalles fra én kø om gangen, så telleren trenger ingen lås. */
    private class Load(private val up: Boolean, val until: Long) : NSObject(), NSURLSessionDataDelegateProtocol {
        @Volatile var bytes = 0L
        @Volatile var error: String? = null
        @Volatile var failed = 0
        @Volatile private var refused = 0

        fun next(s: NSURLSession) {
            val req = NSMutableURLRequest(NSURL(string = if (up) "$BASE/__up" else "$BASE/__down?bytes=${speedBytes(false, refused)}"))
            if (up) req.setHTTPMethod("POST")
            (if (up) s.uploadTaskWithRequest(req, NSMutableData.dataWithLength(speedBytes(true, refused).convert())!!) else s.dataTaskWithRequest(req)).resume()
        }

        override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveData: NSData) {
            // Teksten i et avslag er ikke en måling.
            val ok = (dataTask.response as? NSHTTPURLResponse)?.statusCode?.toInt() in 200..299
            if (!up && ok) bytes += didReceiveData.length.toLong()
        }

        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didSendBodyData: Long, totalBytesSent: Long, totalBytesExpectedToSend: Long) { bytes += didSendBodyData }

        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
            if (nanos() >= until) return
            val code = (task.response as? NSHTTPURLResponse)?.statusCode?.toInt() ?: 0
            if (didCompleteWithError == null && code in 200..299) return next(session)
            error = didCompleteWithError?.localizedDescription ?: speedRefusal(code)
            if (code == 403) refused++
            failed++
        }
    }

    private companion object {
        const val BASE = "https://speed.cloudflare.com"
        const val SECONDS = 9
    }
}
