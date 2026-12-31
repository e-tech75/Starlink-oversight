package no.oversight.starlink.core

/** Minimal protobuf-leser. Vi leser bare noen få felt, og slipper å dra inn hele protokollfila fra Starlink. */
object Pb {
    class Field(val nr: Int, val wire: Int, val raw: Long, val bytes: ByteArray) {
        val bool get() = wire == 0 && raw != 0L
        val msg get() = if (wire == 2) bytes else EMPTY

        /** Desimaltall innenfor [lo]..[hi], eller null når feltet er av feil type eller urimelig. */
        fun num(lo: Float, hi: Float): Float? {
            val x = when (wire) {
                5 -> Float.fromBits(raw.toInt())
                1 -> Double.fromBits(raw).toFloat()
                else -> return null
            }
            return if (x.isNaN() || x < lo || x > hi) null else x
        }

        fun int(max: Long): Int? = if (wire == 0 && raw in 0..max) raw.toInt() else null
    }

    private val EMPTY = ByteArray(0)

    /** Leser feltene i en melding. Returnerer null hvis meldingen er ødelagt. */
    fun read(b: ByteArray): List<Field>? {
        val out = ArrayList<Field>()
        var p = 0
        fun varint(): Long? {
            var v = 0L
            var shift = 0
            while (shift < 64) {
                if (p >= b.size) return null
                val c = b[p++].toInt()
                v = v or ((c and 0x7f).toLong() shl shift)
                if (c and 0x80 == 0) return v
                shift += 7
            }
            return null
        }
        fun fixed(n: Int): Long? {
            if (b.size - p < n) return null
            var v = 0L
            for (i in 0 until n) v = v or ((b[p + i].toLong() and 0xff) shl (8 * i))
            p += n
            return v
        }
        while (p < b.size) {
            val tag = varint() ?: return null
            val nr = tag ushr 3
            if (nr !in 1L..(1L shl 28)) return null
            val wire = (tag and 7).toInt()
            out += when (wire) {
                0 -> Field(nr.toInt(), 0, varint() ?: return null, EMPTY)
                1 -> Field(nr.toInt(), 1, fixed(8) ?: return null, EMPTY)
                5 -> Field(nr.toInt(), 5, fixed(4) ?: return null, EMPTY)
                2 -> {
                    val len = varint() ?: return null
                    if (len < 0 || len > b.size - p) return null
                    val d = b.copyOfRange(p, p + len.toInt())
                    p += len.toInt()
                    Field(nr.toInt(), 2, 0, d)
                }
                else -> return null
            }
        }
        return out
    }

    fun fields(b: ByteArray): List<Field> = read(b).orEmpty()

    /** Alle verdiene i en liste med desimaltall, pakket eller ett og ett. */
    fun floats(all: List<Field>, nr: Int, max: Int = 40_000): FloatArray {
        val out = ArrayList<Float>()
        for (f in all) {
            if (f.nr != nr) continue
            if (f.wire == 5) out += Float.fromBits(f.raw.toInt())
            if (f.wire == 2) for (i in 0..f.bytes.size - 4 step 4) {
                var v = 0
                for (k in 0..3) v = v or ((f.bytes[i + k].toInt() and 0xff) shl (8 * k))
                out += Float.fromBits(v)
            }
            if (out.size >= max) break
        }
        return out.toFloatArray()
    }
}

/** Skriver protobuf. Brukes til spørsmålene til antennen, og av testene. */
class PbWriter {
    private var o = ByteArray(64)
    private var n = 0

    private fun put(b: ByteArray) {
        if (n + b.size > o.size) o = o.copyOf(maxOf(o.size * 2, n + b.size))
        b.copyInto(o, n)
        n += b.size
    }

    private fun put(b: Int) = put(byteArrayOf(b.toByte()))

    private fun varint(value: Long) {
        var v = value
        while (v and 0x7f.inv() != 0L) {
            put(((v and 0x7f) or 0x80).toInt())
            v = v ushr 7
        }
        put(v.toInt())
    }

    private fun fixed32(bits: Int) = repeat(4) { put(bits ushr (8 * it)) }

    fun int(nr: Int, v: Long) = apply { varint(nr.toLong() shl 3); varint(v) }
    fun bool(nr: Int, v: Boolean) = int(nr, if (v) 1 else 0)
    fun float(nr: Int, v: Float) = apply { varint(nr.toLong() shl 3 or 5); fixed32(v.toRawBits()) }
    fun bytes(nr: Int, v: ByteArray) = apply { varint(nr.toLong() shl 3 or 2); varint(v.size.toLong()); put(v) }
    fun text(nr: Int, v: String) = bytes(nr, v.encodeToByteArray())
    fun msg(nr: Int, f: PbWriter.() -> Unit) = bytes(nr, PbWriter().apply(f).build())
    fun floats(nr: Int, v: FloatArray) = bytes(nr, PbWriter().apply { v.forEach { fixed32(it.toRawBits()) } }.build())
    fun build(): ByteArray = o.copyOf(n)
}
