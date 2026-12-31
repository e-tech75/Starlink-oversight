package no.oversight.starlink.core

/** Utgivelser heter v0.2.N, der N er byggenummeret. */
object Version {
    private val tag = Regex("""v\d+\.\d+\.(\d{1,9})""")
    fun build(name: String): Int? = tag.matchEntire(name)?.groupValues?.get(1)?.toInt()
    fun isNewer(name: String, installed: Int) = (build(name) ?: 0) > installed
}
