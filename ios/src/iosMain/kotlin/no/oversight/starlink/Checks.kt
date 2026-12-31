package no.oversight.starlink

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import no.oversight.starlink.core.Lang
import platform.BackgroundTasks.BGAppRefreshTaskRequest
import platform.BackgroundTasks.BGTaskScheduler
import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSinceNow

/** Må stå likt i Info.plist. */
private const val CHECK = "no.oversight.starlink.check"

/** Stikkprøver mens appen er lukket. iOS velger selv når, og gir rundt et halvt minutt hver gang. */
object Checks {
    private val scope = CoroutineScope(Dispatchers.Default)

    /** iOS krever at dette gjøres før appen er ferdig startet. */
    fun register() {
        BGTaskScheduler.sharedScheduler.registerForTaskWithIdentifier(CHECK, null) { task ->
            if (task == null) return@registerForTaskWithIdentifier
            plan()
            Lang.english = monitor.settings.english
            val job = scope.launch { monitor.check() }
            job.invokeOnCompletion { task.setTaskCompletedWithSuccess(it == null) }
            task.expirationHandler = { job.cancel() }
        }
    }

    /** Ber om neste stikkprøve, tidligst om et kvarter. En ny bestilling erstatter den gamle. */
    fun plan() {
        val s = BGTaskScheduler.sharedScheduler
        if (monitor.settings.checks) s.submitTaskRequest(BGAppRefreshTaskRequest(CHECK).apply { earliestBeginDate = NSDate.dateWithTimeIntervalSinceNow(15 * 60.0) }, null)
        else s.cancelTaskRequestWithIdentifier(CHECK)
    }
}

/** Kalles fra Swift når appen starter, også når iOS vekker den i bakgrunnen. */
fun launched() = Checks.register()
