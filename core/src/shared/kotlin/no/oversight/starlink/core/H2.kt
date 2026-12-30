package no.oversight.starlink.core

/** En åpen forbindelse. Leser og skriver blokkerer, og kaster IOException når motparten blir borte eller bruker for lang tid. */
interface Pipe {
    /** Leser opptil [max] byte. Tom tabell betyr at motparten har lukket. */
    fun read(max: Int): ByteArray
    fun write(b: ByteArray)
    fun close()
}

/**
 * Ett gRPC-spørsmål over HTTP/2 uten kryptering, slik antennen vil ha det. URLSession på iOS kan ikke dette.
 * Hvert spørsmål får sin egen forbindelse, så det trengs bare én strøm og ingen tolking av svarhodene.
 */
class H2Dish(private val now: () -> Long = ::nowMs, private val open: () -> Pipe) : DishSource {
    override fun status() = DishParser.status(ask(GET_STATUS)) ?: throw IOException("uventet svar fra antennen")
    override fun history() = DishParser.history(ask(GET_HISTORY), now()) ?: throw IOException("uventet svar fra antennen")
    override fun map() = DishParser.map(ask(GET_MAP))

    private fun ask(question: Int): ByteArray {
        val pipe = open()
        try {
            val msg = PbWriter().bytes(question, ByteArray(0)).build()
            val grpc = byteArrayOf(0) + int(msg.size) + msg
            pipe.write(
                PREFACE.encodeToByteArray() +
                    frame(SETTINGS, 0, 0, byteArrayOf(0, 2) + int(0) + byteArrayOf(0, 4) + int(MAX)) + // ingen push, og plass til hele svaret
                    frame(WINDOW, 0, 0, int(MAX)) +
                    frame(HEADERS, END_HEADERS, 1, HEAD) +
                    frame(DATA, END_STREAM, 1, grpc),
            )
            return answer(pipe)
        } finally {
            pipe.close()
        }
    }

    private fun answer(pipe: Pipe): ByteArray {
        val until = now() + 6_000
        var body = ByteArray(0)
        while (true) {
            if (now() > until) throw IOException("antennen brukte for lang tid")
            val head = pipe.exactly(9)
            val len = (head[0].u shl 16) or (head[1].u shl 8) or head[2].u
            if (len > 1 shl 20 || body.size + len > MAX) throw IOException("uventet svar fra antennen")
            val type = head[3].u
            val flags = head[4].u
            val data = pipe.exactly(len)
            var end = false
            when (type) {
                SETTINGS -> if (flags and ACK == 0) pipe.write(frame(SETTINGS, ACK, 0, ByteArray(0)))
                PING -> if (flags and ACK == 0) pipe.write(frame(PING, ACK, 0, data))
                DATA -> {
                    val pad = if (flags and PADDED != 0) data.firstOrNull()?.u ?: 0 else -1
                    if (pad >= data.size) throw IOException("uventet svar fra antennen")
                    body += if (pad < 0) data else data.copyOfRange(1, data.size - pad)
                    end = flags and END_STREAM != 0
                }
                HEADERS -> end = flags and END_STREAM != 0
                RESET, GOAWAY -> throw IOException("antennen avviste spørsmålet")
            }
            if (body.size >= 5) {
                val size = (body[1].u shl 24) or (body[2].u shl 16) or (body[3].u shl 8) or body[4].u
                if (body[0].u != 0 || size !in 1..MAX) throw IOException("uventet svar fra antennen")
                if (body.size >= size + 5) return body.copyOfRange(5, size + 5)
            }
            if (end) throw IOException(if (body.isEmpty()) "antennen svarer, men gir ikke fra seg tallene" else "uventet svar fra antennen")
        }
    }

    private fun Pipe.exactly(n: Int): ByteArray {
        val out = ByteArray(n)
        var got = 0
        while (got < n) {
            val b = read(n - got)
            if (b.isEmpty()) throw IOException("antennen lukket forbindelsen")
            b.copyInto(out, got)
            got += b.size
        }
        return out
    }

    companion object {
        private const val GET_STATUS = 1004
        private const val GET_HISTORY = 1007
        private const val GET_MAP = 2008
        private const val MAX = 4 * 1024 * 1024

        private const val PREFACE = "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n"
        private const val DATA = 0
        private const val HEADERS = 1
        private const val RESET = 3
        private const val SETTINGS = 4
        private const val PING = 6
        private const val GOAWAY = 7
        private const val WINDOW = 8
        private const val ACK = 1
        private const val END_STREAM = 1
        private const val END_HEADERS = 4
        private const val PADDED = 8

        private val Byte.u get() = toInt() and 0xff
        private fun int(v: Int) = ByteArray(4) { (v ushr (24 - 8 * it)).toByte() }
        private fun frame(type: Int, flags: Int, stream: Int, data: ByteArray) =
            byteArrayOf((data.size ushr 16).toByte(), (data.size ushr 8).toByte(), data.size.toByte(), type.toByte(), flags.toByte()) + int(stream) + data

        /** Spørsmålshodene i klartekst (HPACK uten tabell). Alle er kortere enn 127 tegn, så lengden får plass i én byte. */
        private val HEAD = listOf(
            ":method" to "POST", ":scheme" to "http", ":path" to "/SpaceX.API.Device.Device/Handle", ":authority" to "192.168.100.1:9200",
            "content-type" to "application/grpc", "te" to "trailers",
        ).fold(ByteArray(0)) { a, (k, v) -> a + byteArrayOf(0, k.length.toByte()) + k.encodeToByteArray() + byteArrayOf(v.length.toByte()) + v.encodeToByteArray() }
    }
}
