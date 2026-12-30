package no.oversight.starlink.core

import okhttp3.Protocol
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Klienten iOS bruker, prøvd mot en ekte HTTP/2-tjener. */
class H2Test {
    private fun pipe(port: Int) = object : Pipe {
        val s = Socket("127.0.0.1", port).apply { soTimeout = 3000 }
        override fun read(max: Int) = ByteArray(max).let { b -> s.getInputStream().read(b).let { if (it < 0) ByteArray(0) else b.copyOf(it) } }
        override fun write(b: ByteArray) = s.getOutputStream().write(b)
        override fun close() = s.close()
    }

    private fun ask(vararg res: MockResponse, f: (H2Dish, MockWebServer) -> Unit) = MockWebServer().use { srv ->
        srv.protocols = listOf(Protocol.H2_PRIOR_KNOWLEDGE)
        res.forEach(srv::enqueue)
        srv.start()
        f(H2Dish { pipe(srv.port) }, srv)
    }

    private fun grpc(msg: ByteArray) = MockResponse().setHeader("Content-Type", "application/grpc").setBody(Buffer().writeByte(0).writeInt(msg.size).write(msg))

    @Test fun `status, stort kart og riktig spørsmål`() {
        val m = DemoDish().map()
        val map = PbWriter().msg(2008) { int(1, m.rows.toLong()); int(2, m.cols.toLong()); floats(3, m.cells); floats(99, FloatArray(200_000)); int(6, 1) }.build()
        ask(grpc(PbWriter().msg(2004) { msg(1) { text(2, "rev4") }; float(1009, 31f) }.build()), grpc(map)) { c, srv ->
            assertEquals("rev4" to 31f, c.status().let { it.hardware to it.pingMs })
            assertContentEquals(m.cells, c.map()!!.cells)
            val r = srv.takeRequest()
            assertEquals("POST /SpaceX.API.Device.Device/Handle application/grpc trailers", "${r.method} ${r.path} ${r.getHeader("content-type")} ${r.getHeader("te")}")
            assertEquals(1004, Pb.fields(r.body.apply { skip(5) }.readByteArray()).single().nr)
        }
    }

    @Test fun `feil blir IOException`() {
        ask(MockResponse().setHeader("grpc-status", "12")) { c, _ -> assertFailsWith<IOException> { c.status() } }
        ask(grpc(byteArrayOf(1, 2, 3))) { c, _ -> assertFailsWith<IOException> { c.status() } }
        // En tjener som svarer med tull, eller legger på
        for (junk in listOf("HTTP/1.1 400 Bad Request\r\n\r\n", "")) ServerSocket(0).use { s ->
            thread { runCatching { s.accept().use { it.getOutputStream().write(junk.toByteArray()) } } }
            assertFailsWith<IOException> { H2Dish { pipe(s.localPort) }.status() }
        }
    }
}
