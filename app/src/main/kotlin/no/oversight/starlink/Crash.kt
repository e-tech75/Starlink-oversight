package no.oversight.starlink

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import no.oversight.starlink.core.Grade
import no.oversight.starlink.core.Text as T
import java.io.File
import no.oversight.starlink.core.tr

/** Tar vare på feilen når appen stopper, så den kan leses på enheten. Ingenting sendes av seg selv. */
object Crash {
    private fun file(c: Context) = File(c.filesDir, "krasj.txt")

    fun install(c: Context) {
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                file(c).writeText(
                    "Starlink Oversight ${BuildConfig.VERSION_NAME}, ${T.stamp(System.currentTimeMillis())}\n" +
                        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT})\n\n" +
                        e.stackTraceToString().take(12_000),
                )
            }
            next?.uncaughtException(thread, e)
        }
    }

    fun last(c: Context): String? = runCatching { file(c).takeIf { it.exists() }?.readText() }.getOrNull()
    fun clear(c: Context) { file(c).delete() }
}

/** Vises før målingen starter, så en feil som kommer ved oppstart ikke skjuler seg selv. */
@Composable
fun CrashScreen(text: String, retry: () -> Unit) {
    val c = LocalContext.current
    Column(
        Modifier.fillMaxSize().sky(Grade.NONE).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        Arrangement.spacedBy(14.dp),
    ) {
        Text(tr("Appen stoppet sist", "The app stopped last time"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Note(tr("Målingene dine er trygge. Del feilmeldingen med den som lager appen, så kan feilen rettes. Den inneholder modell, Android-versjon og hva appen holdt på med.", "Your measurements are safe. Share the error report with the app's developer so it can be fixed. It contains the model, Android version and what the app was doing."))
        Action(tr("Prøv igjen", "Try again"), onClick = retry)
        Action(tr("Del feilmeldingen", "Share error report"), primary = false) { c.share(tr("starlink-feil.txt", "starlink-error.txt"), "text/plain", text) }
        SelectionContainer { Text(text, Modifier.fillMaxWidth().glass().padding(16.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
    }
}
