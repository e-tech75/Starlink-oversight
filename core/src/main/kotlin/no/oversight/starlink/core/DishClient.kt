package no.oversight.starlink.core

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

interface DishSource {
    /** Kaster IOException når antennen ikke svarer. */
    fun status(): DishStatus
    fun history(): DishHistory
    fun map(): ObstructionMap?
}

/**
 * Leser antennen over det lokale gRPC-grensesnittet. Appen kan bare stille de tre spørsmålene under,
 * og ingen av dem endrer noe på antennen.
 */
class DishClient(
    sockets: SocketFactory = SocketFactory.getDefault(),
    private val url: HttpUrl = "http://192.168.100.1:9200/SpaceX.API.Device.Device/Handle".toHttpUrl(),
    private val now: () -> Long = System::currentTimeMillis,
) : DishSource {
    private val http = OkHttpClient.Builder()
        .protocols(listOf(Protocol.H2_PRIOR_KNOWLEDGE))
        .socketFactory(sockets)
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .build()

    override fun status() = DishParser.status(ask(GET_STATUS)) ?: throw IOException("uventet svar fra antennen")
    override fun history() = DishParser.history(ask(GET_HISTORY), now()) ?: throw IOException("uventet svar fra antennen")
    override fun map() = DishParser.map(ask(GET_MAP))

    fun close() {
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    private fun ask(question: Int): ByteArray {
        val msg = PbWriter().bytes(question, ByteArray(0)).build()
        val frame = byteArrayOf(0, 0, 0, 0, msg.size.toByte()) + msg
        val req = Request.Builder().url(url).header("TE", "trailers")
            .post(frame.toRequestBody("application/grpc".toMediaType())).build()
        http.newCall(req).execute().use { res ->
            if (res.code != 200) throw IOException("antennen svarte ${res.code}")
            val src = res.body!!.source()
            if (src.exhausted()) throw IOException("antennen svarer, men gir ikke fra seg tallene")
            if (src.readByte().toInt() != 0) throw IOException("uventet svar fra antennen")
            val len = src.readInt()
            if (len !in 1..MAX) throw IOException("uventet svar fra antennen")
            return src.readByteArray(len.toLong())
        }
    }

    private companion object {
        const val GET_STATUS = 1004
        const val GET_HISTORY = 1007
        const val GET_MAP = 2008
        const val MAX = 4 * 1024 * 1024
    }
}
