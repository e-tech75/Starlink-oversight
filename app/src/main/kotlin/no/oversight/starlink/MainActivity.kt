package no.oversight.starlink

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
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
import no.oversight.starlink.core.Grade
import java.io.File

data class Tokens(val card: Color, val ink: Color, val ink2: Color, val grid: Color, val series: Color) {
    val good = Color(0xFF0AAC23)
    val warning = Color(0xFFFBB315)
    val critical = Color(0xFFDC3C3D)
}

private val Light = Tokens(Color.White, Color(0xFF191919), Color(0xFF666666), Color(0xFFE4E4E4), Color(0xFF257DE0))
private val Dark = Tokens(Color(0xFF191919), Color(0xFFEFEFEF), Color(0xFF9C9C9C), Color(0xFF333333), Color(0xFF338CED))
val LocalTokens = staticCompositionLocalOf { Light }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Theme { Root(monitor) } }
    }

    override fun onStart() {
        super.onStart()
        monitor.setVisible(true)
        if (monitor.settings.alwaysOn) MonitorService.set(this, true)
    }

    override fun onStop() {
        monitor.setVisible(false)
        super.onStop()
    }
}

@Composable
fun Theme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val t = if (dark) Dark else Light
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = t.series, onPrimary = Color.White, background = if (dark) Color(0xFF0F0F10) else Color(0xFFF4F5F7),
        surface = if (dark) Color(0xFF0F0F10) else Color(0xFFF4F5F7), onSurface = t.ink, onBackground = t.ink, onSurfaceVariant = t.ink2,
        surfaceContainer = t.card, secondaryContainer = t.series.copy(alpha = 0.18f), onSecondaryContainer = t.ink,
    )
    CompositionLocalProvider(LocalTokens provides t) { MaterialTheme(scheme, content = content) }
}

private enum class Tab(val title: String, val icon: ImageVector) {
    NOW("Nå", Icons.Outlined.Speed), OUTAGES("Brudd", Icons.Outlined.Bolt), DISH("Antenne", Icons.Outlined.SatelliteAlt),
    STATS("Statistikk", Icons.Outlined.BarChart), TRIAL("Test", Icons.Outlined.Assignment), SETTINGS("Innstillinger", Icons.Outlined.Settings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Root(m: Monitor) {
    val live by m.live.collectAsStateWithLifecycle()
    var idx by rememberSaveable { mutableIntStateOf(0) }
    val tab = Tab.entries[idx]
    val main = Tab.entries.filter { it != Tab.SETTINGS }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Row {
            if (wide) NavigationRail(containerColor = LocalTokens.current.card) {
                Spacer(Modifier.height(8.dp))
                Tab.entries.forEach { NavigationRailItem(tab == it, { idx = it.ordinal }, { Icon(it.icon, null) }, label = { Text(it.title) }) }
            }
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(if (tab == Tab.NOW) "Starlink Oversight" else tab.title) },
                        actions = {
                            if (live.demo) Text("DEMOTALL", Modifier.padding(end = 12.dp), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                            if (!wide) IconButton({ idx = Tab.SETTINGS.ordinal }) { Icon(Icons.Outlined.Settings, "Innstillinger") }
                        },
                    )
                },
                bottomBar = {
                    if (!wide) NavigationBar(containerColor = LocalTokens.current.card) {
                        main.forEach { NavigationBarItem(tab == it, { idx = it.ordinal }, { Icon(it.icon, null) }, label = { Text(it.title, maxLines = 1) }) }
                    }
                },
            ) { pad ->
                when (tab) {
                    Tab.NOW -> NowScreen(live, m, pad)
                    Tab.OUTAGES -> OutageScreen(live, m, pad)
                    Tab.DISH -> DishScreen(live, m, pad)
                    Tab.STATS -> StatsScreen(live, m, pad)
                    Tab.TRIAL -> TrialScreen(live, m, pad)
                    Tab.SETTINGS -> SettingsScreen(live, m, pad)
                }
            }
        }
    }
}

// ---------- byggeklosser ----------

/** Kortene legger seg i én kolonne på telefon og flere på nettbrett. */
@Composable
fun Cards(pad: PaddingValues, content: LazyStaggeredGridScope.() -> Unit) = LazyVerticalStaggeredGrid(
    StaggeredGridCells.Adaptive(330.dp), Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(12.dp),
    verticalItemSpacing = 12.dp, horizontalArrangement = Arrangement.spacedBy(12.dp), content = content,
)

fun LazyStaggeredGridScope.card(title: String?, full: Boolean = false, body: @Composable ColumnScope.() -> Unit) =
    item(span = if (full) StaggeredGridItemSpan.FullLine else StaggeredGridItemSpan.SingleLane) {
        Card(colors = CardDefaults.cardColors(containerColor = LocalTokens.current.card), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
                if (title != null) Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                body()
            }
        }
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
    Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
}

/** Leser fra databasen, og på nytt når noe er lagret. */
@Composable
fun <T> dbState(m: Monitor, rev: Int, key: Any?, initial: T, f: (Db) -> T) = produceState(initial, rev, key) { value = m.read(f) }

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

fun android.content.Context.share(name: String, mime: String, content: String) {
    runCatching {
        val f = File(File(cacheDir, "share").apply { mkdirs() }, name).apply { writeText(content) }
        val uri = FileProvider.getUriForFile(this, "no.oversight.starlink.files", f)
        val i = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = android.content.ClipData.newRawUri(name, uri)
        startActivity(Intent.createChooser(i, "Del $name"))
    }.onFailure { Toast.makeText(this, "Kunne ikke dele fila", Toast.LENGTH_LONG).show() }
}

@Composable
fun Action(text: String, enabled: Boolean = true, primary: Boolean = true, onClick: () -> Unit) =
    if (primary) Button(onClick, Modifier.fillMaxWidth(), enabled) { Text(text) } else OutlinedButton(onClick, Modifier.fillMaxWidth(), enabled) { Text(text) }
