package no.oversight.starlink.core

/**
 * Hvor mange byte fartstesten ber om per forespørsel. Cloudflare svarer 403 på store filer, og grensen kan være lavere
 * for adresser mange deler, slik som en VPN. Etter hver runde med [STREAMS] avslag prøves en mindre fil.
 * Den minste er fortsatt så stor at en rask linje ikke bruker tiden på å vente på neste fil.
 */
fun speedBytes(up: Boolean, refused: Int): Int {
    val round = refused / STREAMS
    return if (up) when (round) { 0 -> 10_000_000; 1 -> 5_000_000; else -> 2_500_000 }
    else when (round) { 0 -> 50_000_000; 1 -> 25_000_000; else -> 10_000_000 }
}

/** Forklaringen som vises når fartstjeneren ikke vil svare. */
fun speedRefusal(code: Int): String = when (code) {
    403 -> tr("fartstjeneren sa nei (403). Det kan skyldes VPN. Prøv uten, eller bytt VPN-tjener.", "the speed server said no (403). A VPN can cause this. Try without it, or switch VPN server.")
    429 -> tr("fartstjeneren har fått for mange forespørsler (429). Prøv igjen om noen minutter.", "the speed server has had too many requests (429). Try again in a few minutes.")
    else -> tr("fartstjeneren svarte $code", "the speed server replied $code")
}

private const val STREAMS = 4
