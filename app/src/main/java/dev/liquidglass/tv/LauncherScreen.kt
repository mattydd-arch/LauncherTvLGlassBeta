@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class
)
package dev.liquidglass.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class Section { HOME, FAVORITES, GAMES }

/** Media adicional para los elementos de Watch Next (URLs de artwork + intent real). */
data class WatchMedia(
    val thumbnailUrl: String?,
    val posterUrl: String?,
    val intentUri: String?
)

/**
 * Lee los programas de Watch Next del proveedor real.
 * Devuelve items + mapa de media adicional. Si falla (permisos/API) devuelve vacío.
 */
@Suppress("Range")
private fun loadWatchNext(context: Context): Pair<List<WatchItem>, Map<String, WatchMedia>> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return emptyList<WatchItem>() to emptyMap()
    val items = mutableListOf<WatchItem>()
    val media = mutableMapOf<String, WatchMedia>()
    try {
        val projection = arrayOf(
            TvContract.WatchNextPrograms._ID,
            TvContract.WatchNextPrograms.COLUMN_TITLE,
            TvContract.WatchNextPrograms.COLUMN_SHORT_DESCRIPTION,
            TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI,
            TvContract.WatchNextPrograms.COLUMN_THUMBNAIL_URI,
            TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
            TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS,
            TvContract.WatchNextPrograms.COLUMN_INTENT_URI
        )
        context.contentResolver.query(
            TvContract.WatchNextPrograms.CONTENT_URI,
            projection, null, null, null
        )?.use { c ->
            val idI = c.getColumnIndex(TvContract.WatchNextPrograms._ID)
            val titleI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_TITLE)
            val descI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_SHORT_DESCRIPTION)
            val posterI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI)
            val thumbI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_THUMBNAIL_URI)
            val posI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS)
            val durI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS)
            val intentI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_INTENT_URI)
            while (c.moveToNext()) {
                val id = if (idI >= 0) c.getLong(idI).toString() else continue
                val title = if (titleI >= 0) (c.getString(titleI) ?: continue) else continue
                val desc = if (descI >= 0) c.getString(descI) ?: "" else ""
                val poster = if (posterI >= 0) c.getString(posterI) else null
                val thumb = if (thumbI >= 0) c.getString(thumbI) else null
                val pos = if (posI >= 0) c.getLong(posI) else 0L
                val dur = if (durI >= 0) c.getLong(durI) else 0L
                val intent = if (intentI >= 0) c.getString(intentI) else null
                val progress = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
                val key = "wn_$id"
                items.add(
                    WatchItem(
                        id = key,
                        title = title,
                        subtitle = desc,
                        platform = "Watch Next",
                        progress = progress,
                        accent = 0xFF80DEEA.toLong()
                    )
                )
                media[key] = WatchMedia(thumb, poster, intent)
            }
        }
    } catch (_: Throwable) {
        // Sin permiso o proveedor no disponible: se usará la demo como respaldo.
    }
    return items to media
}

@Composable
fun LauncherScreen() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val prefs = remember { LauncherPreferences(context) }
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf(emptyList<TvApp>()) }
    var watching by remember { mutableStateOf(emptyList<WatchItem>()) }
    var watchMedia by remember { mutableStateOf<Map<String, WatchMedia>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var refresh by remember { mutableIntStateOf(0) }
    var favorites by remember { mutableStateOf(prefs.favorites) }
    var name by remember { mutableStateOf(prefs.name) }
    var subtitle by remember { mutableStateOf(prefs.subtitle) }
    val visualStore = remember(context) {
        LauncherSettingsStore(context, legacyMobile = prefs.includeMobile, legacyWallpaper = prefs.wallpaper)
    }
    val visualSettings by rememberLauncherVisualSettings(visualStore)
    val wallpaper = visualSettings.wallpaperUri.takeIf { visualSettings.background == LauncherBackground.CUSTOM }
    val includeMobile = visualSettings.includeMobile
    var showSettings by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(visualSettings) {
        prefs.includeMobile = includeMobile
        prefs.wallpaper = wallpaper
    }
    var section by remember { mutableStateOf(Section.HOME) }
    var search by remember { mutableStateOf("") }
    var dialog by remember { mutableStateOf<String?>(null) }
    var actionApp by remember { mutableStateOf<TvApp?>(null) }
    var lastApp by remember { mutableStateOf<String?>(null) }
    var restoreApp by remember { mutableStateOf<String?>(null) }
    var focusEpoch by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    val dockFocus = remember { List(5) { FocusRequester() } }
    val watchFocus = remember(watching) { watching.map { FocusRequester() } }
    val displayed = remember(apps, favorites, section, search) {
        orderApps(apps, favorites).filter {
            (section != Section.FAVORITES || it.packageName in favorites) &&
            (section != Section.GAMES || it.isGame) &&
            (search.isBlank() || it.label.contains(search, ignoreCase = true))
        }
    }
    val appFocus = remember(displayed.map { it.packageName }) { displayed.associate { it.packageName to FocusRequester() } }
    val appsState = rememberLazyListState()
    fun notify(text: String) { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
    fun dismissDialog() { dialog = null; actionApp = null; focusEpoch++ }
    fun persistFavorites(value: List<String>) { favorites = value; prefs.favorites = value }
    fun contentFocus() {
        scope.launch {
            if (displayed.isNotEmpty()) {
                appsState.scrollToItem(0)
                withFrameNanos { }
                runCatching { appFocus[displayed.first().packageName]?.requestFocus() }
            } else if (watchFocus.isNotEmpty()) runCatching { watchFocus.first().requestFocus() }
            else runCatching { dockFocus.first().requestFocus() }
        }
    }

    // Carga apps + Watch Next (real; demo como respaldo).
    LaunchedEffect(refresh, includeMobile) {
        loading = true
        apps = withContext(Dispatchers.IO) { discoverApps(context, includeMobile) }
        val (realItems, realMedia) = withContext(Dispatchers.IO) { loadWatchNext(context) }
        if (realItems.isNotEmpty()) {
            watching = realItems
            watchMedia = realMedia
        } else {
            watching = DemoContinueWatchingProvider().load()
            watchMedia = emptyMap()
        }
        loading = false
    }
    DisposableEffect(context, lifecycle) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { refresh++ }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED); addDataScheme("package")
        }, ContextCompat.RECEIVER_EXPORTED)
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        lifecycle.addObserver(observer)
        onDispose { context.unregisterReceiver(receiver); lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(displayed.map { it.packageName }, loading, focusEpoch, showSettings) {
        if (!showSettings && dialog == null && actionApp == null && !loading) {
            val requested = restoreApp?.takeIf { it in appFocus }
            restoreApp = null
            if (requested != null) {
                appsState.scrollToItem(displayed.indexOfFirst { it.packageName == requested })
                withFrameNanos { }
                runCatching { appFocus[requested]?.requestFocus() }
            } else contentFocus()
        }
    }
    BackHandler(enabled = !showSettings) {
        when {
            dialog != null || actionApp != null -> dismissDialog()
            search.isNotEmpty() || section != Section.HOME -> { search = ""; section = Section.HOME; focusEpoch++ }
            else -> contentFocus()
        }
    }
    if (showSettings) {
        LauncherSettingsScreen(
            store = visualStore,
            apps = apps.map { LauncherSettingsApp(it.packageName, it.label, it.icon) },
            onBack = { showSettings = false; focusEpoch++ },
            originalWallpaper = { Wallpaper(null, it) }
        )
        return
    }
    var sceneOrigin by remember { mutableStateOf(IntOffset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned {
        val p = it.positionInRoot()
        sceneOrigin = IntOffset(p.x.roundToInt(), p.y.roundToInt())
    }.onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyUp && event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_MENU) {
            actionApp = apps.find { it.packageName == lastApp }; restoreApp = lastApp
            if (actionApp == null) showSettings = true
            true
        } else false
    }) {
        val density = LocalDensity.current
        val scale = min(maxWidth.value / 1280f, maxHeight.value / 720f)
        fun d(value: Int) = (value * scale).dp
        fun df(value: Float) = (value * scale).dp
        val cardLayout = launcherCardLayout(visualSettings)
        val x0 = (maxWidth - d(1280)) / 2
        val y0 = (maxHeight - d(720)) / 2
        val scene = GlassScene(
            wallpaper,
            with(density) { maxWidth.roundToPx() },
            with(density) { maxHeight.roundToPx() },
            scale, origin = sceneOrigin
        )

        // ---- Solución al error "Unresolved reference 'font' / 'importedFontPath'".
        //      visualSettings es un LauncherVisualSettings que declara ambos campos
        //      en LauncherSettingsScreen.kt; los extraemos a val locales para
        //      que el lambda de remember() los vea sin ambigüedad. ----
        val fontChoice: LauncherFont = visualSettings.font
        val fontImportedPath: String? = visualSettings.importedFontPath
        val uiFontFamily: FontFamily = remember(fontChoice, fontImportedPath) {
            fontChoice.toFontFamily(fontImportedPath)
        }
        val isDarkTheme = visualSettings.theme == LauncherTheme.DARK
        val textOnGlass = if (isDarkTheme) Color.White else Color(0xFF1B2430)
        val textOnGlassSecondary = if (isDarkTheme) Muted else Color(0xFF536070)

        CompositionLocalProvider(
            LocalGlassScene provides scene,
            LocalLauncherVisualSettings provides visualSettings,
            androidx.compose.material3.LocalTextStyle provides
                androidx.compose.material3.LocalTextStyle.current.copy(fontFamily = uiFontFamily)
        ) {
            LauncherWallpaper(visualSettings, Modifier.fillMaxSize())
            // ---- Barra lateral ----
            SettingsGlassPanel(Modifier.offset(x0 + d(30), y0 + d(162)).size(d(76), d(396)), radius = df(visualSettings.cornerDp)) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                    val icons = listOf(Icons.Rounded.Home, Icons.Rounded.Search, Icons.Rounded.Star, Icons.Rounded.SportsEsports, Icons.Rounded.Settings)
                    val labels = listOf("Inicio", "Buscar", "Favoritos", "Categorías y juegos", "Ajustes")
                    icons.forEachIndexed { i, icon ->
                        var focused by remember { mutableStateOf(false) }
                        val active = when (i) {
                            0 -> section == Section.HOME && search.isBlank()
                            2 -> section == Section.FAVORITES
                            3 -> section == Section.GAMES
                            else -> false
                        }
                        Box(Modifier.size(d(54)).focusRequester(dockFocus[i])
                            .focusProperties {
                                up = if (i == 0) FocusRequester.Cancel else dockFocus[i - 1]
                                down = if (i == 4) FocusRequester.Cancel else dockFocus[i + 1]
                                left = FocusRequester.Cancel
                            }
                            .onFocusChanged { focused = it.isFocused }
                            .onPreviewKeyEvent {
                                if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionRight) { contentFocus(); true } else false
                            }
                            .clip(CircleShape)
                            .background(if (focused) LocalLauncherVisualSettings.current.accent.color.copy(alpha = .20f) else if (active) textOnGlass.copy(alpha = .10f) else Color.Transparent)
                            .border(if (focused) 2.dp else 1.dp, if (focused) LocalLauncherVisualSettings.current.accent.color else Color.Transparent, CircleShape)
                            .semantics { contentDescription = labels[i]; role = Role.Button }
                            .clickable {
                                when (i) {
                                    0 -> { section = Section.HOME; search = ""; focusEpoch++ }
                                    1 -> dialog = "search"
                                    2 -> { section = Section.FAVORITES; search = ""; focusEpoch++ }
                                    3 -> dialog = "categories"
                                    4 -> { dialog = null; actionApp = null; showSettings = true }
                                }
                            }, contentAlignment = Alignment.Center) {
                            Icon(icon, null, tint = if (focused || active) LocalLauncherVisualSettings.current.accent.color else textOnGlass, modifier = Modifier.size(d(26)))
                        }
                    }
                }
            }
            // ---- Panel de saludo ----
            SettingsGlassPanel(Modifier.offset(x0 + d(138), y0 + d(42)).size(d(640), d(104)), radius = df(visualSettings.cornerDp)) {
                Column(Modifier.padding(horizontal = d(28), vertical = d(20)), verticalArrangement = Arrangement.spacedBy(d(7))) {
                    val greeting = when (LocalTime.now().hour) { in 5..11 -> "Buenos días"; in 12..19 -> "Buenas tardes"; else -> "Buenas noches" }
                    Text(if (name.isBlank()) greeting else "$greeting, $name", fontSize = (28 * scale).sp, fontWeight = FontWeight.SemiBold, color = textOnGlass, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, fontSize = (15 * scale).sp, color = textOnGlassSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // ---- Reloj ----
            LauncherClock(
                scale = scale,
                primary = textOnGlass,
                secondary = textOnGlassSecondary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = d(34), top = d(42))
                    .width(d(240))
            )
            // ---- Continuar viendo ----
            val watchLayout = visualSettings.watchLayout
            val watchCardW = if (watchLayout == WatchLayout.HORIZONTAL) 346f else 180f
            val watchCardH = if (watchLayout == WatchLayout.HORIZONTAL) visualSettings.watchHeightDp else 280f
            val watchRowH = watchCardH + 16f
            Text("Continuar viendo", Modifier.offset(x0 + d(138), y0 + df(cardLayout.watchTop - 40f)),
                fontSize = (22 * scale).sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            Text(if (watchMedia.isNotEmpty()) "WATCH NEXT" else "DEMOSTRACIÓN",
                Modifier.offset(x0 + d(1025), y0 + df(cardLayout.watchTop - 34f)),
                fontSize = (11 * scale).sp, color = Muted)
            LazyRow(
                Modifier.offset(x0 + d(138), y0 + df(cardLayout.watchTop)).size(d(1094), df(watchRowH)),
                contentPadding = PaddingValues(d(8)),
                horizontalArrangement = Arrangement.spacedBy(df(visualSettings.watchSpacingDp))
            ) {
                itemsIndexed(watching, key = { _, item -> item.id }) { index, item ->
                    WatchCard(
                        item = item,
                        media = watchMedia[item.id],
                        layout = watchLayout,
                        scale = scale,
                        modifier = Modifier.size(d(watchCardW.toInt()), df(watchCardH))
                            .focusRequester(watchFocus[index])
                            .focusProperties {
                                left = if (index == 0) dockFocus[0] else watchFocus[index - 1]
                                right = if (index == watching.lastIndex) FocusRequester.Cancel else watchFocus[index + 1]
                                up = FocusRequester.Cancel
                            }
                            .onPreviewKeyEvent {
                                if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown) {
                                    scope.launch {
                                        val target = displayed.getOrNull(min(index, displayed.lastIndex))
                                        if (target != null) {
                                            appsState.scrollToItem(min(index, displayed.lastIndex))
                                            withFrameNanos { }
                                            runCatching { appFocus[target.packageName]?.requestFocus() }
                                        } else runCatching { dockFocus[0].requestFocus() }
                                    }
                                    true
                                } else false
                            }
                    ) {
                        val intentUri = watchMedia[item.id]?.intentUri
                        val opened = if (intentUri != null) {
                            runCatching {
                                context.startActivity(Intent.parseUri(intentUri, Intent.URI_INTENT_SCHEME))
                            }.isSuccess
                        } else {
                            openWatchItem(context, item)
                        }
                        if (!opened) {
                            message = "Esta tarjeta no tiene un intent válido (o es una demostración). Conecta un proveedor autorizado de Watch Next para abrir contenido real."
                            dialog = "message"
                        }
                    }
                }
            }
            // ---- Filas de apps ----
            val title = when {
                search.isNotBlank() -> "Apps · $search"
                section == Section.FAVORITES -> "Apps · Favoritos"
                section == Section.GAMES -> "Apps · Juegos"
                else -> "Apps"
            }
            Text(title, Modifier.offset(x0 + d(138), y0 + df(cardLayout.appsTop - 40f)).width(d(900)),
                fontSize = (22 * scale).sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${displayed.size} instaladas", Modifier.offset(x0 + d(1090), y0 + df(cardLayout.appsTop - 34f)),
                fontSize = (12 * scale).sp, color = Muted)
            LazyRow(
                Modifier.offset(x0 + d(138), y0 + df(cardLayout.appsTop)).size(d(1094), df(visualSettings.appHeightDp + 34f)),
                state = appsState,
                contentPadding = PaddingValues(d(8)),
                horizontalArrangement = Arrangement.spacedBy(df(visualSettings.appSpacingDp))
            ) {
                itemsIndexed(displayed, key = { _, app -> app.packageName }) { index, app ->
                    AppCard(
                        app, app.packageName in favorites, scale,
                        Modifier.size(d(130), df(visualSettings.appHeightDp))
                            .focusRequester(appFocus.getValue(app.packageName))
                            .focusProperties {
                                if (index == 0) left = dockFocus[0]
                                if (index == displayed.lastIndex) right = FocusRequester.Cancel
                                up = watchFocus.getOrNull(min(index, watchFocus.lastIndex)) ?: dockFocus[0]
                                down = FocusRequester.Cancel
                            },
                        onFocused = { lastApp = app.packageName },
                        onOpen = {
                            restoreApp = app.packageName
                            if (!openApp(context, app)) notify("No se pudo abrir ${app.label}.")
                        },
                        onActions = { restoreApp = app.packageName; actionApp = app }
                    )
                }
            }
            if (displayed.isEmpty()) Text(
                if (loading) "Cargando aplicaciones…" else "No hay apps en esta vista. Usa el menú para cambiar el filtro.",
                Modifier.offset(x0 + d(152), y0 + df(cardLayout.appsTop + 48f)),
                fontSize = (17 * scale).sp, color = Muted)
            if (cardLayout.appsTop + visualSettings.appHeightDp + 34f < 668f)
                Text("OK  Abrir    ·    Arriba  Continuar viendo    ·    Izquierda  Menú    ·    Mantén OK / Menú  Opciones",
                    Modifier.offset(x0 + d(138), y0 + d(680)).width(d(1094)),
                    fontSize = (13 * scale).sp, color = Muted.copy(alpha = .85f), maxLines = 1)
        }
    }
    if (dialog == "search") {
        var draft by remember { mutableStateOf(search) }
        val initial = remember { FocusRequester() }
        LaunchedEffect(Unit) { initial.requestFocus() }
        AlertDialog(onDismissRequest = { dismissDialog() }, title = { Text("Buscar aplicaciones") },
            text = { OutlinedTextField(draft, { draft = it.take(60) }, singleLine = true, label = { Text("Nombre de la app") }, modifier = Modifier.focusRequester(initial)) },
            confirmButton = { TvDialogButton("Buscar") { search = draft; section = Section.HOME; dismissDialog() } },
            dismissButton = { TvDialogButton("Cancelar") { dismissDialog() } })
    }
    if (dialog == "categories") {
        AlertDialog(onDismissRequest = { dismissDialog() }, title = { Text("Categorías") },
            text = { Text("Juegos utiliza la categoría declarada por cada aplicación. Las apps sin esa categoría siguen disponibles en Todas.") },
            confirmButton = { TvDialogButton("Juegos", initial = true) { section = Section.GAMES; search = ""; dismissDialog() } },
            dismissButton = { TvDialogButton("Todas las apps") { section = Section.HOME; search = ""; dismissDialog() } })
    }
    if (dialog == "message") AlertDialog(onDismissRequest = { dismissDialog() }, title = { Text("Continuar viendo") },
        text = { Text(message ?: "") }, confirmButton = { TvDialogButton("Entendido", initial = true) { dismissDialog() } })
    actionApp?.let { app ->
        val pinned = app.packageName in favorites
        AlertDialog(onDismissRequest = { dismissDialog() }, title = { Text(app.label) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TvDialogButton(if (pinned) "Quitar de favoritos" else "Fijar en favoritos", initial = true) {
                    persistFavorites(if (pinned) favorites - app.packageName else favorites + app.packageName); dismissDialog()
                }
                if (pinned) {
                    TvDialogButton("Mover favorito a la izquierda", enabled = favorites.indexOf(app.packageName) > 0) {
                        persistFavorites(moveFavorite(favorites, app.packageName, -1)); dismissDialog()
                    }
                    TvDialogButton("Mover favorito a la derecha", enabled = favorites.indexOf(app.packageName) < favorites.lastIndex) {
                        persistFavorites(moveFavorite(favorites, app.packageName, 1)); dismissDialog()
                    }
                }
                TvDialogButton("Apariencia e íconos") { dismissDialog(); showSettings = true }
                TvDialogButton("Información de la aplicación") {
                    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}"))) }
                        .onFailure { notify("No se pueden abrir los detalles de esta app.") }
                    dismissDialog()
                }
            }
        }, confirmButton = { TvDialogButton("Cerrar") { dismissDialog() } })
    }
}

/**
 * Tarjeta de app rectangular:
 *  - Una sola capa (sin recuadro doble interno).
 *  - El nombre se muestra SOLO al enfocar y por FUERA de la tarjeta (debajo).
 *  - Borde y radio ajustables desde Ajustes (borderDp / cornerDp).
 */
@Composable
private fun AppCard(
    app: TvApp,
    pinned: Boolean,
    scale: Float,
    modifier: Modifier,
    onFocused: () -> Unit,
    onOpen: () -> Unit,
    onActions: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val s = LocalLauncherVisualSettings.current
    val sceneScale = LocalGlassScene.current.scale
    val focusScale by animateFloatAsState(if (focused) 1.035f else 1f,
        animationSpec = tween(if (s.animations) 140 else 0), label = "appFocus")
    // Forma "rectangular": menos redondeo que los paneles de cristal.
    val cardShape = RoundedCornerShape((s.cornerDp.coerceAtMost(14f) * sceneScale).dp)
    val labelHeight = (22 * sceneScale).dp
    val borderWidthDp = ((if (focused) max(2f, s.borderDp) else s.borderDp) * sceneScale).dp
    val borderColor = if (focused) s.accent.color else Color.White.copy(alpha = .18f)
    val bgColor = if (focused) Color(0xFF263749) else Color(0xFF17212B)

    Column(
        modifier
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
            .semantics {
                contentDescription = "${app.label}${if (pinned) ", favorita" else ""}"
                role = Role.Button
            }
            .combinedClickable(
                onClick = onOpen,
                onLongClick = onActions,
                onLongClickLabel = "Opciones de aplicación"
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Tarjeta limpia (icono solamente, sin recuadro interior).
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .graphicsLayer { scaleX = focusScale; scaleY = focusScale }
                .clip(cardShape)
                .background(bgColor)
                .then(
                    if (borderWidthDp > 0.dp) Modifier.border(borderWidthDp, borderColor, cardShape)
                    else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = s.customIcons[app.packageName] ?: app.icon,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size((60 * sceneScale).dp)
            )
            if (pinned) Icon(
                Icons.Rounded.Star, null, tint = s.accent.color,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding((6 * sceneScale).dp)
                    .size((14 * sceneScale).dp)
            )
        }
        // Nombre SOLO al enfocar, FUERA de la tarjeta (debajo).
        Box(
            Modifier.fillMaxWidth().height(labelHeight),
            contentAlignment = Alignment.Center
        ) {
            if (focused) {
                Text(
                    app.label,
                    color = Color.White,
                    fontSize = (12 * sceneScale).sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = (4 * sceneScale).dp)
                )
            }
        }
    }
}

/**
 * Tarjeta de "Continuar viendo":
 *  - HORIZONTAL (por defecto): thumbnail 16:9 al lado del texto.
 *  - VERTICAL: poster 2:3 arriba del texto.
 *  - Usa la mejor artwork disponible del proveedor; Coil pide tamaño adecuado
 *    para evitar pixelación.
 */
@Composable
private fun WatchCard(
    item: WatchItem,
    media: WatchMedia?,
    layout: WatchLayout,
    scale: Float,
    modifier: Modifier,
    onOpen: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val accent = Color(item.accent)
    val context = LocalContext.current
    val isHorizontal = layout == WatchLayout.HORIZONTAL
    val imageUrl = if (isHorizontal) (media?.thumbnailUrl ?: media?.posterUrl)
    else (media?.posterUrl ?: media?.thumbnailUrl)
    val reqW = if (isHorizontal) 960 else 720
    val reqH = if (isHorizontal) 540 else 1080
    val imageRequest = remember(imageUrl, reqW, reqH) {
        imageUrl?.let {
            ImageRequest.Builder(context)
                .data(it)
                .size(reqW, reqH)
                .crossfade(true)
                .build()
        }
    }

    SettingsGlassPanel(
        modifier
            .onFocusChanged { focused = it.isFocused }
            .semantics { role = Role.Button }
            .clickable(onClick = onOpen),
        radius = (LocalLauncherVisualSettings.current.cornerDp * scale).dp,
        focused = focused
    ) {
        if (isHorizontal) {
            Row(
                Modifier.fillMaxSize().padding((14 * scale).dp),
                horizontalArrangement = Arrangement.spacedBy((16 * scale).dp)
            ) {
                Box(
                    Modifier.width((150 * scale).dp).fillMaxHeight()
                        .clip(RoundedCornerShape((14 * scale).dp))
                        .background(Brush.linearGradient(listOf(accent.copy(alpha = .75f), Color(0xFF172C44)))),
                    contentAlignment = Alignment.Center
                ) {
                    if (imageRequest != null) {
                        AsyncImage(
                            model = imageRequest,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(Icons.Rounded.PlayCircle, null, tint = Color.White.copy(alpha = .9f),
                            modifier = Modifier.size((38 * scale).dp))
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                    Column(verticalArrangement = Arrangement.spacedBy((5 * scale).dp)) {
                        Text(item.title, color = Color.White, fontWeight = FontWeight.SemiBold,
                            fontSize = (18 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.subtitle, color = Muted, fontSize = (12 * scale).sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.platform, color = accent, fontSize = (11 * scale).sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    LinearProgressIndicator(
                        progress = { item.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height((4 * scale).dp).clip(CircleShape),
                        color = accent,
                        trackColor = Color.White.copy(alpha = .14f)
                    )
                }
            }
        } else {
            // Vertical: poster arriba, texto y progreso abajo.
            Column(
                Modifier.fillMaxSize().padding((10 * scale).dp),
                verticalArrangement = Arrangement.spacedBy((6 * scale).dp)
            ) {
                Box(
                    Modifier.fillMaxWidth().weight(1f)
                        .clip(RoundedCornerShape((14 * scale).dp))
                        .background(Brush.linearGradient(listOf(accent.copy(alpha = .75f), Color(0xFF172C44)))),
                    contentAlignment = Alignment.Center
                ) {
                    if (imageRequest != null) {
                        AsyncImage(
                            model = imageRequest,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(Icons.Rounded.PlayCircle, null, tint = Color.White.copy(alpha = .9f),
                            modifier = Modifier.size((48 * scale).dp))
                    }
                }
                Text(item.title, color = Color.White, fontWeight = FontWeight.SemiBold,
                    fontSize = (14 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.platform, color = accent, fontSize = (10 * scale).sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                LinearProgressIndicator(
                    progress = { item.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height((3 * scale).dp).clip(CircleShape),
                    color = accent,
                    trackColor = Color.White.copy(alpha = .14f)
                )
            }
        }
    }
}

@Composable
private fun TvDialogButton(label: String, initial: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (initial && enabled) requester.requestFocus() }
    Button(onClick, enabled = enabled,
        modifier = Modifier.focusRequester(requester).onFocusChanged { focused = it.isFocused }
            .border(if (focused) 2.dp else 0.dp,
                if (focused) LocalLauncherVisualSettings.current.accent.color else Color.Transparent,
                RoundedCornerShape(24.dp))) { Text(label) }
}
