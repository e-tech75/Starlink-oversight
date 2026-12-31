package no.oversight.starlink

import android.annotation.SuppressLint
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import no.oversight.starlink.core.Cause
import no.oversight.starlink.core.DishReason
import no.oversight.starlink.core.Lang
import no.oversight.starlink.core.Outage
import no.oversight.starlink.core.Text
import kotlin.math.roundToInt
import no.oversight.starlink.core.mid
import no.oversight.starlink.core.tr

class OversightApp : Application() {
    val monitor by lazy { Monitor({ Sql(this, it) }, Settings(this), LanWatcher(this), Alerts(this)) { Place.find(this) } }

    override fun onCreate() {
        super.onCreate()
        Crash.install(this)
        Lang.english = Settings(this).english
    }
}

val Context.monitor get() = (applicationContext as OversightApp).monitor

class Alerts(private val c: Context) {
    private val nm = c.getSystemService(NotificationManager::class.java)

    init { channels() }

    /** Kalles også når språket byttes. Android oppdaterer navnet på en kanal som finnes fra før. */
    fun channels() {
        nm.createNotificationChannel(NotificationChannel(STATUS, tr("Måling pågår", "Measuring"), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(OUTAGE, tr("Brudd på linja", "Line outages"), NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(DISH, tr("Varsler fra antennen", "Dish alerts"), NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun builder(channel: String, title: String, text: String): NotificationCompat.Builder =
        NotificationCompat.Builder(c, channel).setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))

    fun outageStart(start: Long, cause: Cause) =
        nm.notify(2, builder(OUTAGE, tr("Linja er nede", "The line is down"), tr("Siden ${Text.stamp(start)}. Trolig årsak: ${cause.title.mid()}.", "Since ${Text.stamp(start)}. Likely cause: ${cause.title.mid()}.")).setAutoCancel(true).build())

    fun outageEnd(o: Outage) {
        if (o.cause == Cause.WIFI) return
        val why = DishReason.show(o.detail).ifEmpty { o.cause.title.mid() }
        nm.notify(2, builder(OUTAGE, tr("Linja er oppe igjen", "The line is back up"), tr("Nede i ${Text.duration(o.durationMs)}. Årsak: $why.", "Down for ${Text.duration(o.durationMs)}. Cause: $why.")).setAutoCancel(true).setSilent(true).build())
    }

    fun event(title: String, text: String) = nm.notify(title.hashCode(), builder(DISH, title, text).setAutoCancel(true).build())

    companion object {
        const val STATUS = "status"
        const val OUTAGE = "outage"
        const val DISH = "dish"
    }
}

/** Holder målingen i gang når appen er lukket. */
class MonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?) = null

    @SuppressLint("WakelockTimeout") // målingen skal gå til brukeren stopper den
    override fun onCreate() {
        super.onCreate()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, 1, note(tr("Starter", "Starting"), tr("Leter etter antennen", "Looking for the dish")), type)
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "oversight:monitor").apply { acquire() }
        @Suppress("DEPRECATION")
        wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "oversight:monitor").apply { acquire() }
        monitor.setService(true)
        scope.launch {
            // Pingen avrundes til nærmeste ti, så varselet ikke oppdateres hele tiden.
            monitor.live.map { l ->
                val line = tr("Måler", "Measuring") + " ${monitor.measured(l).label}. "
                when (l.mode) {
                    Mode.OK -> (if (l.demo) tr("Demo: linja er oppe", "Demo: the line is up") else tr("Linja er oppe", "The line is up")) to line + tr("Ping rundt", "Ping around") + " ${((l.net ?: 0f) / 10).roundToInt() * 10} ms"
                    Mode.DOWN -> tr("Linja er nede", "The line is down") to line + tr("Trolig årsak", "Likely cause") + ": ${l.outageCause?.title?.mid() ?: tr("ukjent", "unknown")}"
                    Mode.NO_LAN -> tr("Venter på hjemmenettet", "Waiting for the home network") to tr("Enheten er ikke på Wi-Fi", "This device is not on Wi-Fi")
                    Mode.NOT_STARLINK -> tr("Venter på antennen", "Waiting for the dish") to tr("Fant ikke Starlink på dette nettet", "Starlink not found on this network")
                    Mode.STOPPED -> tr("Starter", "Starting") to ""
                }
            }.distinctUntilChanged().collect { (a, b) -> getSystemService(NotificationManager::class.java).notify(1, note(a, b)) }
        }
    }

    private fun note(title: String, text: String): Notification =
        Alerts(this).builder(Alerts.STATUS, title, text).setOngoing(true).setOnlyAlertOnce(true).build()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        monitor.setService(false)
        scope.cancel()
        wake?.release()
        wifi?.release()
        super.onDestroy()
    }

    companion object {
        fun set(c: Context, on: Boolean) {
            val i = Intent(c, MonitorService::class.java)
            if (on) ContextCompat.startForegroundService(c, i) else c.stopService(i)
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (c.monitor.settings.alwaysOn) MonitorService.set(c, true)
    }
}
