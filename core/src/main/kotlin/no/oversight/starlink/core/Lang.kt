package no.oversight.starlink.core

import java.util.Locale

/** Språket i appen. Settes ved oppstart, og når brukeren velger. */
object Lang {
    @Volatile var english = false
    private val norwegian = Locale.forLanguageTag("nb-NO")
    val locale: Locale get() = if (english) Locale.UK else norwegian
}

/** Velger språk med en gang. Brukes for tekst som bare vises. */
fun tr(no: String, en: String) = if (Lang.english) en else no

/** Tekst på begge språk, for det som lagres, sammenlignes eller vises igjen etter at språket er byttet. */
data class Words(val no: String, val en: String) {
    val text get() = tr(no, en)

    /** Begge språk i ett databasefelt. */
    fun pack() = "$no$SPLIT$en"

    companion object {
        private const val SPLIT = '\u001F'
        fun unpack(s: String) = s.indexOf(SPLIT).let { if (it < 0) Words(s, s) else Words(s.substring(0, it), s.substring(it + 1)) }
    }
}

infix fun String.en(en: String) = Words(this, en)

/** Inne i en setning. Egennavnet beholder stor bokstav. */
fun String.mid() = if (startsWith("Starlink")) this else replaceFirstChar { it.lowercase() }
