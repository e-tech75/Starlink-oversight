package no.oversight.starlink

import android.Manifest
import android.content.res.Configuration
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.SatelliteAlt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toDrawable
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import no.oversight.starlink.core.Grade
import no.oversight.starlink.core.Text as T
import java.io.File
import no.oversight.starlink.core.Words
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
        setContent {
            var look by remember { mutableStateOf(monitor.settings.look) }
            var english by remember { mutableStateOf(monitor.settings.english) }
            val tab = rememberSaveable { mutableIntStateOf(0) }
            // Hele skjermen bygges på nytt når språket byttes. Valgt fane ligger utenfor og beholdes.
            key(english) {
                Theme(look) { Root(monitor, tab, { look = it; monitor.settings.look = it }) { monitor.setEnglish(it); english = it } }
            }
        }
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

/** Mørkeblå er standard. Lys og «følg enheten» velges i innstillingene. */
enum class Look(private val words: Words) {
    NIGHT("Mørkeblå" en "Dark blue"), DAY("Lys" en "Light"), SYSTEM("Følg enheten" en "Match device");
    val title get() = words.text
}

private fun night(look: Look, system: Boolean) = look == Look.NIGHT || look == Look.SYSTEM && system
private fun Configuration.isNightModeActive() = uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

/** Himmelen går helt ut i kantene. Vinduet bak har samme farge, så ingenting blinker ved oppstart. */
private fun ComponentActivity.edgeToEdge(night: Boolean) {
    val clear = android.graphics.Color.TRANSPARENT
    val style = if (night) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
    enableEdgeToEdge(style, style)
    window.setBackgroundDrawable((if (night) Night else Day).skyTop.toArgb().toDrawable())
}

@Composable
fun Theme(look: Look, content: @Composable () -> Unit) {
    val night = night(look, isSystemInDarkTheme())
    val t = if (night) Night else Day
    val activity = LocalContext.current as? ComponentActivity
    LaunchedEffect(night) { activity?.edgeToEdge(night) }
    val base = if (night) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = if (night) Color(0xFF3F8DF5) else Color(0xFF1A66D6), onPrimary = Color.White, background = t.skyMid, surface = t.solid,
        surfaceContainer = t.solid, surfaceContainerHigh = t.solid, surfaceContainerHighest = t.track, surfaceContainerLow = t.solid,
        onSurface = t.ink, onBackground = t.ink, onSurfaceVariant = t.ink2, outline = t.ink2, outlineVariant = t.grid,
        secondaryContainer = t.series.copy(alpha = 0.22f), onSecondaryContainer = t.ink,
    )
    CompositionLocalProvider(LocalTokens provides t, LocalContentColor provides t.ink) { MaterialTheme(scheme, content = content) }
}

private enum class Tab(private val words: Words, val icon: ImageVector) {
    NOW("Nå" en "Now", Icons.Outlined.Speed), OUTAGES("Brudd" en "Outages", Icons.Outlined.Bolt), DISH("Antenne" en "Dish", Icons.Outlined.SatelliteAlt),
    STATS("Statistikk" en "Stats", Icons.Outlined.BarChart), LOG("Logg" en "Log", Icons.Outlined.Assignment), SETTINGS("Innstillinger" en "Settings", Icons.Outlined.Settings);

    val title get() = words.text
}

@Composable
private fun NavItem(tab: Tab, on: Boolean, modifier: Modifier, click: () -> Unit) {
    val t = LocalTokens.current
    val col = if (on) Color.White else t.ink2
    Column(
        modifier.clip(RoundedCornerShape(26.dp)).then(if (on) Modifier.background(t.accent) else Modifier)
            .selectable(on, role = Role.Tab, onClick = click).padding(vertical = 8.dp),
        Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally,
    ) {
        Icon(tab.icon, null, Modifier.size(22.dp), tint = col)
        // Menyen har fast bredde, så det lengste navnet må få plass også med stor skrift.
        val size = MaterialTheme.typography.labelSmall.fontSize / (LocalDensity.current.fontScale / 1.05f).coerceAtLeast(1f)
        Text(tab.title, color = col, style = MaterialTheme.typography.labelSmall, fontSize = size, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun Root(m: Monitor, open: MutableIntState, setLook: (Look) -> Unit, setEnglish: (Boolean) -> Unit) {
    val live by m.live.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate) // målingen går på egne tråder
    val update by Updater.state.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    var idx by open
    var info by rememberSaveable { mutableStateOf(false) }
    val tab = Tab.entries[idx]
    val haze = rememberHazeState()
    val dir = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    CompositionLocalProvider(LocalHaze provides haze) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 600.dp
            val left = safe.calculateStartPadding(dir) + if (wide) 108.dp else 0.dp
            // Går en logg på et liggende nettbrett, får alt plass på ett bilde, og toppen slås sammen med loggens egen.
            // Tastaturet er ikke med i regnestykket, ellers ville oppsettet byttet mens du skriver.
            val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
            val room = (maxHeight - bars.calculateTopPadding() - bars.calculateBottomPadding() - 22.dp).coerceAtMost(900.dp)
            // Større skrift trenger mer høyde. Mangler det litt, krympes bildet så alt likevel får plass.
            val need = 690.dp * (1 + 0.6f * (LocalDensity.current.fontScale - 1).coerceAtLeast(0f))
            val shrink = (room / need).coerceAtMost(1f)
            val board = room.takeIf { tab == Tab.LOG && (live.demo || m.settings.testStart > 0) && maxWidth >= 1000.dp && shrink >= 0.75f }
            val top = safe.calculateTopPadding() + if (board == null) 60.dp else 4.dp
            val bar: @Composable () -> Unit = {
                if (live.demo) Pill(tr("Demotall", "Demo data"))
                else if (m.settings.testStart > 0 && tab != Tab.LOG) {
                    // En telefon har bare plass til ett ord ved siden av navnet på siden.
                    val left = T.duration(maxOf(m.settings.testStart + m.settings.testHours * 3_600_000L - System.currentTimeMillis(), 0))
                    Pill(if (wide) tr("Logger, $left igjen", "Logging, $left left") else tr("Logger", "Logging")) { idx = Tab.LOG.ordinal }
                }
                IconButton({ info = true }) {
                    BadgedBox({ if (update is Update.Available) Badge(containerColor = MaterialTheme.colorScheme.primary) }) {
                        Icon(Icons.Outlined.Info, if (update is Update.Available) tr("Info, ny versjon klar", "Info, new version ready") else "Info")
                    }
                }
            }
            // Tastaturet krymper selve flaten, så feltet det skrives i rulles fram og ikke blir liggende bak.
            val ime = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
            val typing = ime > bars.calculateBottomPadding()
            val pad = PaddingValues(left, 0.dp, safe.calculateEndPadding(dir), if (typing) 0.dp else safe.calculateBottomPadding() + if (wide) 0.dp else 84.dp)
            Box(Modifier.fillMaxSize().hazeSource(haze).sky(live.grade())) {
                Column(Modifier.fillMaxSize().padding(top = top, bottom = if (typing) ime else 0.dp)) {
                    when (tab) {
                        Tab.NOW -> NowScreen(live, m, pad)
                        Tab.OUTAGES -> OutageScreen(live, m, pad)
                        Tab.DISH -> DishScreen(live, m, pad)
                        Tab.STATS -> StatsScreen(live, m, pad)
                        Tab.LOG -> LogScreen(live, m, pad, board, shrink, bar)
                        Tab.SETTINGS -> SettingsScreen(live, m, pad, setLook, setEnglish)
                    }
                }
                if (board == null) Row(
                    Modifier.padding(start = left + 18.dp, end = safe.calculateEndPadding(dir) + 8.dp, top = safe.calculateTopPadding() + 4.dp).fillMaxWidth().height(56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (tab == Tab.NOW) "Line Oversight" else tab.title, Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    bar()
                    if (!wide) IconButton({ idx = Tab.SETTINGS.ordinal }) { Icon(Icons.Outlined.Settings, Tab.SETTINGS.title) }
                }
            }
            if (wide) Column(
                Modifier.align(Alignment.CenterStart).padding(start = safe.calculateStartPadding(dir) + 14.dp, top = safe.calculateTopPadding(), bottom = safe.calculateBottomPadding())
                    .width(88.dp).floatingGlass(RoundedCornerShape(32.dp)).verticalScroll(rememberScrollState()).padding(6.dp),
                Arrangement.spacedBy(6.dp),
            ) { Tab.entries.forEach { NavItem(it, it == tab, Modifier.fillMaxWidth()) { idx = it.ordinal } } }
            else if (!typing) Row( // ligger ellers over feltet og knappene rett over tastaturet
                Modifier.align(Alignment.BottomCenter).padding(start = 14.dp, end = 14.dp, bottom = safe.calculateBottomPadding() + 10.dp)
                    .fillMaxWidth().floatingGlass(RoundedCornerShape(32.dp)).padding(6.dp),
            ) { Tab.entries.filter { it != Tab.SETTINGS }.forEach { NavItem(it, it == tab, Modifier.weight(1f)) { idx = it.ordinal } } }
        }
    }
    if (info) InfoDialog(update) { info = false }
}

/** Versjon, copyright og oppdatering. */
@Composable
private fun InfoDialog(u: Update, close: () -> Unit) {
    val c = LocalContext.current
    AlertDialog(
        close, { TextButton(close) { Text(tr("Lukk", "Close")) } },
        icon = { Icon(Icons.Outlined.SatelliteAlt, null, Modifier.size(32.dp), tint = LocalTokens.current.series) },
        title = { Text("Line Oversight", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                Text(tr("Måler internettlinja hjemme, enten du har fiber eller Starlink.", "Measures your home internet line, whether you have fibre or Starlink."), fontWeight = FontWeight.SemiBold)
                Note(tr("Fiber og andre linjer: ping, oppetid, brudd og fart. Slå på Mål også uten Starlink.\n\nStarlink: det samme, og i tillegg sikt, retning, varsler og strømforbruk lest fra antennen.\n\nLoggfør begge, så kan du sammenligne dem i en rapport.", "Fibre and other lines: ping, uptime, outages and speed. Turn on Measure without Starlink too.\n\nStarlink: the same, plus view, direction, alerts and power use read from the dish.\n\nLog both, and you can compare them in a report."))
                HorizontalDivider()
                Fact(tr("Versjon", "Version"), BuildConfig.VERSION_NAME)
                Fact("Copyright", "© 2026 e-tech75")
                HorizontalDivider()
                when (u) {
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
                HorizontalDivider()
                Note(tr("Uavhengig av SpaceX. Starlink er et varemerke for SpaceX.", "Not affiliated with SpaceX. Starlink is a trademark of SpaceX."))
            }
        },
    )
}

// ---------- byggeklosser ----------

@Composable
private operator fun PaddingValues.plus(all: androidx.compose.ui.unit.Dp): PaddingValues {
    val d = LocalLayoutDirection.current
    return PaddingValues(calculateStartPadding(d) + all, calculateTopPadding() + 4.dp, calculateEndPadding(d) + all, calculateBottomPadding() + all)
}

/** Kortene legger seg i én kolonne på telefon og flere på nettbrett. */
@Composable
fun Cards(pad: PaddingValues, content: LazyStaggeredGridScope.() -> Unit) = LazyVerticalStaggeredGrid(
    StaggeredGridCells.Adaptive(330.dp), Modifier.fillMaxSize(), contentPadding = pad + 14.dp,
    verticalItemSpacing = 12.dp, horizontalArrangement = Arrangement.spacedBy(12.dp), content = content,
)

fun LazyStaggeredGridScope.card(title: String?, full: Boolean = false, action: (@Composable () -> Unit)? = null, body: @Composable ColumnScope.() -> Unit) =
    item(span = if (full) StaggeredGridItemSpan.FullLine else StaggeredGridItemSpan.SingleLane) {
        GlassCard(title, action = action, body = body)
    }

@Composable
fun GlassCard(title: String?, modifier: Modifier = Modifier, small: Boolean = false, action: (@Composable () -> Unit)? = null, body: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().glass().padding(horizontal = 18.dp, vertical = if (small) 12.dp else 18.dp), Arrangement.spacedBy(if (small) 6.dp else 8.dp),
) {
    if (title != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        action?.invoke()
    }
    body()
}

@Composable
fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = LocalTokens.current.ink2)

@Composable
fun Fact(name: String, value: String, grade: Grade? = null) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(name, Modifier.weight(1f), color = LocalTokens.current.ink2, style = MaterialTheme.typography.bodyMedium)
    Text(value, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
    if (grade != null) { Spacer(Modifier.width(8.dp)); GradeIcon(grade, 18) }
}

@Composable
fun GradeIcon(g: Grade, size: Int = 24) {
    val c = LocalTokens.current
    val (i, col) = when (g) {
        Grade.GOOD -> Icons.Filled.CheckCircle to c.good
        Grade.OK -> Icons.Filled.Warning to c.warning
        Grade.BAD -> Icons.Filled.Error to c.critical
        Grade.NONE -> Icons.Filled.Info to c.ink2
    }
    Icon(i, g.label, Modifier.size(size.dp), tint = col)
}

@Composable
fun Tile(name: String, value: String, modifier: Modifier = Modifier) = Column(modifier) {
    Text(name, style = MaterialTheme.typography.labelMedium, color = LocalTokens.current.ink2)
    Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
}

/** Leser fra databasen, og på nytt når noe er lagret. */
@Composable
fun <T> dbState(m: Monitor, rev: Int, key: Any?, initial: T, f: (Db) -> T) = produceState(initial, rev, key) { value = withContext(Dispatchers.Main.immediate) { m.read(f) } }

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

fun android.content.Context.share(name: String, mime: String, content: String) {
    runCatching {
        val f = outFile(name).apply { writeText(content) }
        val uri = FileProvider.getUriForFile(this, "no.oversight.starlink.files", f)
        val i = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = android.content.ClipData.newRawUri(name, uri)
        startActivity(Intent.createChooser(i, tr("Del", "Share") + " $name"))
    }.onFailure { Toast.makeText(this, tr("Kunne ikke dele fila", "Could not share the file"), Toast.LENGTH_LONG).show() }
}

@Composable
fun Action(text: String, enabled: Boolean = true, primary: Boolean = true, onClick: () -> Unit) =
    if (primary) Button(onClick, Modifier.fillMaxWidth(), enabled) { Text(text) } else OutlinedButton(onClick, Modifier.fillMaxWidth(), enabled) { Text(text) }
