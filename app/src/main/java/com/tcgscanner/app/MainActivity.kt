package com.tcgscanner.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // Si la app se cierra por un error, se guarda el detalle para enseñarlo al volver a abrirla
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous !is CrashLog) Thread.setDefaultUncaughtExceptionHandler(CrashLog(filesDir, previous))
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            MaterialTheme(colorScheme = AppColors) {
                // Pantalla de carga: como mínimo 1,2 s y hasta que estén los datos cargados
                var splash by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(savedInstanceState == null) }
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    kotlinx.coroutines.delay(1200)
                    androidx.compose.runtime.snapshotFlow { vm.ready }.first { it }
                    splash = false
                }
                androidx.compose.animation.Crossfade(targetState = splash, label = "splash") { s ->
                    if (s) SplashScreen() else App(vm)
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** Un CSV recibido (WhatsApp, correo...): se pregunta dónde importarlo. */
    private fun handleIntent(intent: android.content.Intent?) {
        Share.readIncoming(this, intent)?.let { vm.incoming = it }
    }
}

@Composable
fun App(vm: AppViewModel = viewModel()) {
    Accent.color = tabAccent(vm.tab)
    BackHandler(enabled = vm.stack.isNotEmpty() || vm.tab != Tab.HOME) {
        if (!vm.back()) vm.selectTab(Tab.HOME)
    }
    Scaffold(
        containerColor = Bg,
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF151518)) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = vm.tab == t,
                        onClick = { vm.selectTab(t) },
                        icon = {
                            when (t) {
                                Tab.HOME -> Icon(Icons.Default.Home, null)
                                Tab.SEARCH -> Icon(Icons.Default.Search, null)
                                Tab.COLLECTION -> Icon(Icons.Default.List, null)
                                Tab.DECKS -> Icon(Icons.Default.Star, null)
                                Tab.SCAN -> Icon(painterResource(R.drawable.ic_scan), null)
                            }
                        },
                        label = { Text(t.label, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Amber, selectedTextColor = Amber,
                            indicatorColor = Amber.copy(alpha = 0.22f),
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).swipeTabs(vm)) {
            val top = vm.stack.lastOrNull()
            key(top, vm.stack.size) { when (top) {
                null -> when (vm.tab) {
                    Tab.HOME -> HomeScreen(vm)
                    Tab.SEARCH -> SearchScreen(vm)
                    Tab.COLLECTION -> CollectionScreen(vm)
                    Tab.DECKS -> DecksScreen(vm)
                    Tab.SCAN -> ScanScreen(vm)
                }
                is Route.CardDetail -> CardDetailScreen(vm, top.card, top.entry)
                is Route.SetCards -> SetCardsScreen(vm, top.set)
                is Route.BinderView -> BinderScreen(vm, top.binderId)
                is Route.DeckView -> DeckScreen(vm, top.deckId)
                is Route.CtStock -> CardTraderStockScreen(vm)
            } }
        }
    }
    AppDialogs(vm)

    // Al volver a la app (p. ej. tras dar el permiso de archivos)
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) vm.onResume()
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(vm.message) {
        vm.message?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show()
            vm.message = null
        }
    }
}


/** Guarda el último error que cerró la app en last_crash.txt. */
class CrashLog(private val dir: java.io.File, private val next: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(t: Thread, e: Throwable) {
        runCatching {
            val sw = java.io.StringWriter()
            e.printStackTrace(java.io.PrintWriter(sw))
            val rt = Runtime.getRuntime()
            java.io.File(dir, "last_crash.txt").writeText(
                "TCG Lens build ${BuildConfig.VERSION_CODE} · ${java.util.Date()}\n" +
                    "Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}\n" +
                    "Memoria usada ${(rt.totalMemory() - rt.freeMemory()) / 1048576} MB de ${rt.maxMemory() / 1048576} MB\n\n" +
                    sw.toString().take(12000)
            )
        }
        AppLog.i("crash", e.javaClass.simpleName + ": " + (e.message ?: ""))
        next?.uncaughtException(t, e)
    }
}

/** Deslizar a izquierda/derecha cambia entre Inicio, Buscar, Colección y Mazos.
 *  No consume eventos: si una lista horizontal ya los usa, se ignora. */
private fun Modifier.swipeTabs(vm: AppViewModel): Modifier = this.pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var dx = 0f
        var dy = 0f
        var blocked = false
        do {
            val ev = awaitPointerEvent(PointerEventPass.Final)
            ev.changes.forEach {
                if (it.isConsumed) blocked = true
                dx += it.position.x - it.previousPosition.x
                dy += it.position.y - it.previousPosition.y
            }
        } while (ev.changes.any { it.pressed })
        val tabs = listOf(Tab.HOME, Tab.SEARCH, Tab.COLLECTION, Tab.DECKS)
        val i = tabs.indexOf(vm.tab)
        if (!blocked && vm.stack.isEmpty() && i >= 0 &&
            kotlin.math.abs(dx) > 160f && kotlin.math.abs(dx) > 2.5f * kotlin.math.abs(dy)) {
            val n = if (dx < 0) i + 1 else i - 1
            if (n in tabs.indices) vm.selectTab(tabs[n])
        }
    }
}
