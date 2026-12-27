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
import no.oversight.starlink.core.Outage
import no.oversight.starlink.core.Text
import kotlin.math.roundToInt

class OversightApp : Application() {
    lateinit var monitor: Monitor
        private set

    override fun onCreate() {
        super.onCreate()
        monitor = Monitor(this, Settings(this), LanWatcher(this), Alerts(this))
    }
}

val Context.monitor get() = (applicationContext as OversightApp).monitor

class Alerts(private val c: Context) {
    private val nm = c.getSystemService(NotificationManager::class.java)

    init {
        nm.createNotificationChannel(NotificationChannel(STATUS, "Måling pågår", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(OUTAGE, "Brudd på linja", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(DISH, "Varsler fra antennen", NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun builder(channel: String, title: String, text: String): NotificationCompat.Builder =
        NotificationCompat.Builder(c, channel).setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))

    fun outageStart(start: Long, cause: Cause) =
        nm.notify(2, builder(OUTAGE, "Linja er nede", "Siden ${Text.stamp(start)}. Trolig årsak: ${cause.title.lowercase()}.").setAutoCancel(true).build())

    fun outageEnd(o: Outage) {
        if (o.cause == Cause.WIFI) return
        val why = o.detail.ifEmpty { o.cause.title.lowercase() }
        nm.notify(2, builder(OUTAGE, "Linja er oppe igjen", "Nede i ${Text.duration(o.durationMs)}. Årsak: $why.").setAutoCancel(true).setSilent(true).build())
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
        ServiceCompat.startForeground(this, 1, note("Starter", "Leter etter antennen"), type)
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "oversight:monitor").apply { acquire() }
        @Suppress("DEPRECATION")
        wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "oversight:monitor").apply { acquire() }
        monitor.setService(true)
        scope.launch {
            // Pingen avrundes til nærmeste ti, så varselet ikke oppdateres hele tiden.
            monitor.live.map { l ->
                when (l.mode) {
                    Mode.OK -> (if (l.demo) "Demo: linja er oppe" else "Linja er oppe") to "Ping rundt ${((l.net ?: 0f) / 10).roundToInt() * 10} ms"
                    Mode.DOWN -> "Linja er nede" to "Trolig årsak: ${l.outageCause?.title?.lowercase() ?: "ukjent"}"
                    Mode.NO_LAN -> "Venter på hjemmenettet" to "Enheten er ikke på Wi-Fi"
                    Mode.NOT_STARLINK -> "Venter på antennen" to "Fant ikke Starlink på dette nettet"
                    Mode.STOPPED -> "Starter" to ""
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
