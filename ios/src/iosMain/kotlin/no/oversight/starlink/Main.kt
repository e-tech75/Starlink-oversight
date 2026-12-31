package no.oversight.starlink

import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.uikit.LocalUIViewController
import androidx.compose.ui.uikit.OnFocusBehavior
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.cinterop.useContents
import no.oversight.starlink.core.Lang
import no.oversight.starlink.core.tr
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSBundle
import platform.Foundation.NSFileManager
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.writeToURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController

private fun open(name: String): Sql {
    val dir = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String
    NSFileManager.defaultManager.createDirectoryAtPath(dir, true, null, null)
    return Sql("$dir/$name")
}

internal val monitor by lazy { Monitor(::open, Settings(Prefs()), LanWatcher(), Alerts(), Place::find) }

private fun awake(on: Boolean) { UIApplication.sharedApplication.idleTimerDisabled = on }

/** Startes fra Swift. iOS stopper appen når den legges bort, så målingen følger med på det. */
fun mainViewController(): UIViewController {
    val m = monitor
    Lang.english = m.settings.english
    awake(m.settings.alwaysOn)
    val c = NSNotificationCenter.defaultCenter
    c.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, null) { m.setVisible(false); Checks.plan() }
    c.addObserverForName(UIApplicationWillEnterForegroundNotification, null, null) { m.setVisible(true) }
    m.setVisible(true)
    return ComposeUIViewController({ onFocusBehavior = OnFocusBehavior.DoNothing }) { App(m) } // skjermene flytter seg selv for tastaturet
}

/** Klokka og batteriet øverst følger utseendet i appen. */
@Composable
fun SystemBars(look: Look, night: Boolean) {
    val c = LocalUIViewController.current
    LaunchedEffect(look, night) {
        c.overrideUserInterfaceStyle = when (look) {
            Look.NIGHT -> UIUserInterfaceStyle.UIUserInterfaceStyleDark
            Look.DAY -> UIUserInterfaceStyle.UIUserInterfaceStyleLight
            Look.SYSTEM -> UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified
        }
    }
}

fun appVersion(): String = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: ""

@Composable
fun updateReady() = false

@Composable
fun UpdatePart() {
    HorizontalDivider()
    Note(tr("Nye versjoner kommer gjennom TestFlight eller App Store.", "New versions arrive through TestFlight or the App Store."))
}

/** Holder skjermen på. Det er det nærmeste iOS kommer døgnmåling. */
@Composable
fun rememberAlwaysOn(m: Monitor, changed: (Boolean) -> Unit): (Boolean) -> Unit = { on ->
    m.settings.alwaysOn = on
    awake(on)
    changed(on)
}

private fun file(name: String, content: String): NSURL =
    NSURL.fileURLWithPath(NSTemporaryDirectory() + name).also { NSString.create(string = content).writeToURL(it, true, NSUTF8StringEncoding, null) }

private fun UIViewController.show(vc: UIViewController) {
    var top = this
    while (true) top = top.presentedViewController ?: break
    // På iPad må delingen ha et sted å peke fra.
    vc.popoverPresentationController?.let { p ->
        p.sourceView = top.view
        p.sourceRect = top.view.bounds.useContents { CGRectMake(size.width / 2, size.height / 2, 1.0, 1.0) }
        p.permittedArrowDirections = 0u
    }
    top.presentViewController(vc, true, null)
}

/** Lar brukeren velge mappe i Filer. */
@Composable
fun rememberSaver(@Suppress("UNUSED_PARAMETER") mime: String): (String, String) -> Unit {
    val c = LocalUIViewController.current
    return remember(c) { { name, content -> c.show(UIDocumentPickerViewController(forExportingURLs = listOf(file(name, content)), asCopy = true)) } }
}

@Composable
fun rememberShare(): (String, String, String) -> Unit {
    val c = LocalUIViewController.current
    return remember(c) { { name, _, content -> c.show(UIActivityViewController(listOf(file(name, content)), null)) } }
}
