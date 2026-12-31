package no.oversight.starlink.core

import okhttp3.Protocol
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import java.io.File
import java.net.InetAddress

/**
 * Falsk antenne til emulatortesten. Svarer på samme adresse og port som en ekte.
 * Finnes fila [args]0, melder den at sikten er hindret.
 */
fun main(args: Array<String>) {
    val down = File(args[0])
    val demo = DemoDish()
    val t0 = System.currentTimeMillis()
    val srv = MockWebServer()
    srv.protocols = listOf(Protocol.H2_PRIOR_KNOWLEDGE)
    srv.dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val ask = request.body.apply { skip(5) }.readByteArray().let { Pb.fields(it).single().nr }
            val sec = (System.currentTimeMillis() - t0) / 1000
            val msg = PbWriter().apply {
                when (ask) {
                    1004 -> msg(2004) {
                        msg(1) { text(2, "fake_dish"); text(3, "2026.12.09.test"); int(8, 3); msg(1001) { int(2, 2) } }
                        msg(2) { int(1, 3600 + sec) }
                        msg(1004) { float(1, 0.004f); float(4, 50_000f) }
                        msg(1005) { bool(9, true) }
                        float(1007, 42e6f); float(1008, 7e6f); float(1009, 31f)
                        if (down.exists()) msg(1014) { int(1, 6) }
                        msg(1015) { bool(1, true); int(2, 12) }
                        int(1016, 1000); bool(1018, true)
                        msg(1027) { float(4, 20f); float(5, 60f); float(8, -5f); float(9, 63f) }
                    }
                    1007 -> msg(2006) {
                        int(1, 1000 + sec)
                        floats(1003, FloatArray(900) { 42e6f }); floats(1004, FloatArray(900) { 7e6f }); floats(1012, FloatArray(900) { 52f })
                    }
                    2008 -> msg(2008) { val m = demo.map(); int(1, m.rows.toLong()); int(2, m.cols.toLong()); floats(3, FloatArray(m.cells.size) { i -> if (m.cells[i] < 0) -1f else 1f }); int(6, 1) }
                }
            }.build()
            return MockResponse().setHeader("Content-Type", "application/grpc").setBody(Buffer().writeByte(0).writeInt(msg.size).write(msg))
        }
    }
    srv.start(InetAddress.getByName("192.168.100.1"), 9200)
    println("Falsk antenne klar på ${srv.hostName}:${srv.port}")
    Thread.currentThread().join()
}
