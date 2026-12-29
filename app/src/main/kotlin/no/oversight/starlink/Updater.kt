package no.oversight.starlink

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import no.oversight.starlink.core.Version
import no.oversight.starlink.core.Words
import no.oversight.starlink.core.en
import no.oversight.starlink.core.tr
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

sealed interface Update {
    data object Idle : Update
    data object Checking : Update
    data object Latest : Update
    data class Available(val name: String, val url: String, val notes: String) : Update
    data class Downloading(val part: Float) : Update
    data class Failed(val words: Words) : Update
}

/** Oppdaterer appen fra Releases i det offentlige repoet. Android avviser filer signert med en annen nøkkel. */
object Updater {
    private const val REPO = "e-tech75/Starlink-oversight"
    private const val TAG = "OversightUpdate"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient()
    private var checkedAt = 0L
    val state = MutableStateFlow<Update>(Update.Idle)

    /** Stille sjekk når appen åpnes, høyst to ganger i døgnet. Feil vises ikke. */
    fun checkQuietly() {
        if (System.currentTimeMillis() - checkedAt > 12 * 3_600_000L) check(quiet = true)
    }

    fun check(quiet: Boolean = false) {
        if (state.value is Update.Checking || state.value is Update.Downloading) return
        state.value = Update.Checking
        scope.launch {
            state.value = try {
                (try { latest() } catch (e: IOException) { Log.w(TAG, "API svarte ikke: ${e.message}"); latestFromPage() }).also { checkedAt = System.currentTimeMillis() }
            } catch (e: IOException) {
                Log.w(TAG, "Sjekk feilet", e)
                if (quiet) Update.Idle else Update.Failed("Fikk ikke kontakt med GitHub. Prøv igjen senere." en "Could not reach GitHub. Try again later.")
            } catch (e: JSONException) {
                Log.w(TAG, "Uventet svar", e)
                if (quiet) Update.Idle else Update.Failed("GitHub ga et uventet svar. Prøv igjen senere." en "GitHub gave an unexpected reply. Try again later.")
            }
        }
    }

    private fun latest(): Update {
        val req = Request.Builder().url("https://api.github.com/repos/$REPO/releases/latest").header("Accept", "application/vnd.github+json").build()
        http.newCall(req).execute().use { r ->
            if (r.code == 404) return Update.Latest // ingen utgivelser ennå
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val j = JSONObject(r.body!!.string())
            val tag = j.optString("tag_name")
            if (!Version.isNewer(tag, BuildConfig.VERSION_CODE)) return Update.Latest
            val a = j.getJSONArray("assets")
            val url = (0 until a.length()).map { a.getJSONObject(it).optString("browser_download_url") }
                .firstOrNull { it.startsWith("https://github.com/$REPO/releases/download/") && it.endsWith(".apk") }
                ?: return Update.Failed("Versjon ${tag.drop(1)} finnes, men mangler installasjonsfil." en "Version ${tag.drop(1)} exists, but has no install file.")
            return Update.Available(tag.drop(1), url, j.optString("body").trim().take(500))
        }
    }

    /**
     * API-et har en grense per IP-adresse, og Starlink deler adresser mellom kunder. Den vanlige siden har ikke den grensen:
     * /releases/latest viser videre til /releases/tag/v0.2.N, og filnavnet følger av versjonen.
     */
    private fun latestFromPage(): Update {
        val req = Request.Builder().url("https://github.com/$REPO/releases/latest").head().build()
        http.newBuilder().followRedirects(false).build().newCall(req).execute().use { r ->
            if (!r.isRedirect) throw IOException("HTTP ${r.code}")
            val name = r.header("Location").orEmpty().substringAfterLast('/')
            if (!Version.isNewer(name, BuildConfig.VERSION_CODE)) return Update.Latest
            return Update.Available(name.drop(1), "https://github.com/$REPO/releases/download/$name/Starlink-Oversight-${name.drop(1)}.apk", "")
        }
    }

    private fun file(c: Context) = File(c.cacheDir, "updates/oversight.apk")

    fun install(c: Context, u: Update.Available) {
        val app = c.applicationContext
        if (!app.packageManager.canRequestPackageInstalls()) { // brukeren må tillate dette én gang
            c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${c.packageName}".toUri()))
            Toast.makeText(app, tr("Slå på tillatelsen, gå tilbake og trykk Oppdater igjen", "Turn on the permission, go back and tap Update again"), Toast.LENGTH_LONG).show()
            return
        }
        state.value = Update.Downloading(0f)
        scope.launch {
            try {
                download(app, u.url)
            } catch (e: IOException) {
                Log.w(TAG, "Nedlasting feilet", e)
                state.value = Update.Failed("Nedlastingen ble avbrutt. Prøv igjen." en "The download was interrupted. Try again.")
                return@launch
            }
            state.value = u // knappen virker igjen hvis brukeren avbryter
            try { commit(app) } catch (e: Exception) {
                Log.w(TAG, "Installasjonsøkt feilet, bruker systemets skjerm", e)
                openSystemInstaller(app)
            }
        }
    }

    private fun download(c: Context, url: String) {
        val f = file(c).apply { parentFile?.mkdirs() }
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body!!
            val total = body.contentLength()
            var done = 0L
            f.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                val src = body.byteStream()
                while (true) {
                    val n = src.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (total > 0) state.value = Update.Downloading(done.toFloat() / total)
                }
            }
            if (total > 0 && done != total) throw IOException("avkortet fil")
        }
    }

    private fun commit(c: Context) {
        val f = file(c)
        val pi = c.packageManager.packageInstaller
        val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(c.packageName)
            setSize(f.length())
        })
        try {
            pi.openSession(id).use { s ->
                s.openWrite("oversight.apk", 0, f.length()).use { out -> f.inputStream().use { it.copyTo(out) }; s.fsync(out) }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                s.commit(PendingIntent.getBroadcast(c, id, Intent(c, InstallResultReceiver::class.java), flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { pi.abandonSession(id) }
            throw e
        }
    }

    /** Reserve når Android nekter appen å oppdatere seg selv, for eksempel når den først ble installert fra nettleseren. */
    fun openSystemInstaller(c: Context) {
        val uri = FileProvider.getUriForFile(c, "no.oversight.starlink.files", file(c))
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { c.startActivity(i) }.onFailure { state.value = Update.Failed("Fant ingen installasjonsskjerm på enheten." en "No installer screen was found on this device.") }
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val ask = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else i.getParcelableExtra(Intent.EXTRA_INTENT)
                ask?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                Updater.state.value = Update.Failed("Den nye versjonen har en annen signatur. Appen må avinstalleres og installeres på nytt." en "The new version has a different signature. Uninstall the app and install it again.")
            PackageInstaller.STATUS_FAILURE_ABORTED -> if (!msg.contains("user", ignoreCase = true)) Updater.openSystemInstaller(c)
            else -> Updater.openSystemInstaller(c)
        }
    }
}
