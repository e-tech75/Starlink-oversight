package no.oversight.starlink

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toDrawable
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import java.io.File
import no.oversight.starlink.core.en
import no.oversight.starlink.core.tr

class MainActivity : ComponentActivity() {
    private var crash: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        crash = Crash.last(this)
        crash?.let { text ->
            edgeToEdge(true)
            setContent { Theme(Look.NIGHT) { CrashScreen(text) { Crash.clear(this); recreate() } } }
            return
        }
        edgeToEdge(night(monitor.settings.look, resources.configuration.isNightModeActive()))
        setContent { App(monitor) }
    }

    override fun onStart() {
        super.onStart()
        if (crash != null) return
        monitor.setVisible(true)
        Updater.checkQuietly()
        if (monitor.settings.alwaysOn) MonitorService.set(this, true)
    }

    override fun onStop() {
        if (crash == null) monitor.setVisible(false)
        super.onStop()
    }
}

private fun Configuration.isNightModeActive() = uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

/** Himmelen går helt ut i kantene. Vinduet bak har samme farge, så ingenting blinker ved oppstart. */
private fun ComponentActivity.edgeToEdge(night: Boolean) {
    val clear = android.graphics.Color.TRANSPARENT
    val style = if (night) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
    enableEdgeToEdge(style, style)
    window.setBackgroundDrawable((if (night) Night else Day).skyTop.toArgb().toDrawable())
}

@Composable
fun SystemBars(@Suppress("UNUSED_PARAMETER") look: Look, night: Boolean) {
    val activity = LocalContext.current as? ComponentActivity
    LaunchedEffect(night) { activity?.edgeToEdge(night) }
}

fun appVersion(): String = BuildConfig.VERSION_NAME

/** Om en ny versjon ligger klar på GitHub. */
@Composable
fun updateReady(): Boolean {
    val u by Updater.state.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    return u is Update.Available
}

@Composable
fun UpdatePart() {
    val c = LocalContext.current
    val state by Updater.state.collectAsStateWithLifecycle()
    HorizontalDivider()
    when (val u = state) {
        is Update.Available -> {
            Text(tr("Versjon ${u.name} er klar", "Version ${u.name} is ready"), fontWeight = FontWeight.SemiBold)
            if (u.notes.isNotEmpty()) Note(u.notes)
            Action(tr("Oppdater", "Update")) { Updater.install(c, u) }
        }
        is Update.Downloading -> { Text(tr("Laster ned", "Downloading")); LinearProgressIndicator({ u.part }, Modifier.fillMaxWidth()) }
        else -> {
            if (u is Update.Latest) Text(tr("Du har nyeste versjon.", "You have the latest version."))
            if (u is Update.Failed) Text(u.words.text)
            Action(if (u is Update.Checking) tr("Sjekker", "Checking") else tr("Se etter oppdatering", "Check for updates"), enabled = u !is Update.Checking) { Updater.check() }
        }
    }
}

/** Spør om det som trengs for å måle hele døgnet, og starter tjenesten. */
@Composable
fun rememberAlwaysOn(m: Monitor, changed: (Boolean) -> Unit): (Boolean) -> Unit {
    val c = LocalContext.current
    fun start() {
        m.settings.alwaysOn = true
        changed(true)
        MonitorService.set(c, true)
        if (!c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)) {
            runCatching { c.startActivity(Intent(ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${c.packageName}".toUri())) }
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { start() }
    return { on ->
        if (!on) { m.settings.alwaysOn = false; changed(false); MonitorService.set(c, false) }
        else if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        else start()
    }
}

fun android.content.Context.outFile(name: String) = File(File(cacheDir, "share").apply { mkdirs() }, name)

/** Lar brukeren velge mappe på enheten. Innholdet ligger i en fil imens, så det tåler at skjermen bygges på nytt. */
@Composable
fun rememberSaver(mime: String): (String, String) -> Unit {
    val c = LocalContext.current
    var name by rememberSaveable { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
        if (uri != null) {
            val ok = runCatching { c.contentResolver.openOutputStream(uri, "wt")!!.use { out -> c.outFile(name).inputStream().use { it.copyTo(out) } } }.isSuccess
            Toast.makeText(c, if (ok) tr("Lagret", "Saved") else tr("Kunne ikke lagre fila", "Could not save the file"), Toast.LENGTH_LONG).show()
        }
    }
    return { n, content ->
        name = n
        runCatching { c.outFile(n).writeText(content); pick.launch(n) }
            .onFailure { Toast.makeText(c, tr("Fant ingen mappevelger på enheten", "No folder picker was found on this device"), Toast.LENGTH_LONG).show() }
    }
}

@Composable
fun rememberShare(): (String, String, String) -> Unit {
    val c = LocalContext.current
    return { name, mime, content -> c.share(name, mime, content) }
}

fun android.content.Context.share(name: String, mime: String, content: String) {
    runCatching {
        val f = outFile(name).apply { writeText(content) }
        val uri = FileProvider.getUriForFile(this, "no.oversight.starlink.files", f)
        val i = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = android.content.ClipData.newRawUri(name, uri)
        startActivity(Intent.createChooser(i, tr("Del", "Share") + " $name"))
    }.onFailure { Toast.makeText(this, tr("Kunne ikke dele fila", "Could not share the file"), Toast.LENGTH_LONG).show() }
}
