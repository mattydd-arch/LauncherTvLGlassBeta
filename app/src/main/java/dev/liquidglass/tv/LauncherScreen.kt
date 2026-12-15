@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class
)
package dev.liquidglass.tv

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.graphics.painter.Painter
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class Section { HOME, FAVORITES, GAMES }

private data class LauncherWatchItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val platform: String,
    val progress: Float
)

private data class WatchMedia(
    val thumbnailUrl: String?,
    val posterUrl: String?,
    val intentUri: String
)

private fun watchNextIntent(uri: String): Intent? = runCatching {
    Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}.getOrNull()

private fun launchWatchNext(context: Context, uri: String): Boolean {
    val intent = watchNextIntent(uri) ?: Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { context.startActivity(intent) }.isSuccess
}

@Suppress("NewApi")
private fun loadWatchNext(context: Context): Pair<List<LauncherWatchItem>, Map<String, WatchMedia>> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return emptyList<LauncherWatchItem>() to emptyMap<String, WatchMedia>()
    val items = mutableListOf<LauncherWatchItem>()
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
            TvContract.WatchNextPrograms.COLUMN_INTENT_URI,
            TvContract.WatchNextPrograms.COLUMN_BROWSABLE,
            TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS
        )
        context.contentResolver.query(
            TvContract.WatchNextPrograms.CONTENT_URI,
            projection, null, null,
            "${TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS} DESC"
        )?.use { c ->
            val idI = c.getColumnIndexOrThrow(TvContract.WatchNextPrograms._ID)
            val titleI = c.getColumnIndexOrThrow(TvContract.WatchNextPrograms.COLUMN_TITLE)
            val descI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_SHORT_DESCRIPTION)
            val posterI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI)
            val thumbI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_THUMBNAIL_URI)
            val posI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS)
            val durI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS)
            val intentI = c.getColumnIndexOrThrow(TvContract.WatchNextPrograms.COLUMN_INTENT_URI)
            val browsableI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_BROWSABLE)
            while (c.moveToNext()) {
                if (browsableI >= 0 && !c.isNull(browsableI) && c.getInt(browsableI) == 0) continue
                val title = c.getString(titleI)?.takeIf { it.isNotBlank() } ?: continue
                val intent = c.getString(intentI)?.takeIf { it.isNotBlank() } ?: continue
                val poster = if (posterI >= 0) c.getString(posterI)?.takeIf { it.isNotBlank() } else null
                val thumb = if (thumbI >= 0) c.getString(thumbI)?.takeIf { it.isNotBlank() } else null
                val pos = if (posI >= 0) c.getLong(posI).coerceAtLeast(0L) else 0L
                val dur = if (durI >= 0) c.getLong(durI) else 0L
                val desc = if (descI >= 0) c.getString(descI).orEmpty() else ""
                val key = "wn_${c.getLong(idI)}"
                items.add(LauncherWatchItem(
                    id = key, title = title, subtitle = desc,
                    platform = "Continuar viendo",
                    progress = if (dur > 0L) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
                ))
                media[key] = WatchMedia(thumb, poster, intent)
            }
        }
    } catch (e: SecurityException) {
        Log.w("LauncherWatchNext", "Sin permiso READ_TV_LISTINGS", e)
    } catch (e: Exception) {
        Log.w("LauncherWatchNext", "Watch Next no disponible", e)
    }
    return items to media
}

@Suppress("NewApi")
private fun loadPreviewPrograms(context: Context): Pair<List<LauncherWatchItem>, Map<String, WatchMedia>> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return emptyList<LauncherWatchItem>() to emptyMap<String, WatchMedia>()
    val items = mutableListOf<LauncherWatchItem>()
    val media = mutableMapOf<String, WatchMedia>()
    try {
        val projection = arrayOf(
            TvContract.PreviewPrograms._ID,
            TvContract.PreviewPrograms.COLUMN_TITLE,
            TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION,
            TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI,
            TvContract.PreviewPrograms.COLUMN_THUMBNAIL_URI,
            TvContract.PreviewPrograms.COLUMN_INTENT_URI
        )
        context.contentResolver.query(
            TvContract.PreviewPrograms.CONTENT_URI,
            projection, null, null, null
        )?.use { c ->
            val idI = c.getColumnIndexOrThrow(TvContract.PreviewPrograms._ID)
            val titleI = c.getColumnIndexOrThrow(TvContract.PreviewPrograms.COLUMN_TITLE)
            val descI = c.getColumnIndex(TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION)
            val posterI = c.getColumnIndex(TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI)
            val thumbI = c.getColumnIndex(TvContract.PreviewPrograms.COLUMN_THUMBNAIL_URI)
            val intentI = c.getColumnIndex(TvContract.PreviewPrograms.COLUMN_INTENT_URI)
            while (c.moveToNext()) {
                val title = c.getString(titleI)?.takeIf { it.isNotBlank() } ?: continue
                val intent = (if (intentI >= 0) c.getString(intentI)?.takeIf { it.isNotBlank() } else null) ?: continue
                val poster = if (posterI >= 0) c.getString(posterI)?.takeIf { it.isNotBlank() } else null
                val thumb = if (thumbI >= 0) c.getString(thumbI)?.takeIf { it.isNotBlank() } else null
                val desc = if (descI >= 0) c.getString(descI).orEmpty() else ""
                val key = "pr_${c.getLong(idI)}"
                items.add(LauncherWatchItem(
                    id = key, title = title, subtitle = desc,
                    platform = "Catálogo", progress = 0f
                ))
                media[key] = WatchMedia(thumb, poster, intent)
            }
        }
    } catch (e: Exception) {
        Log.w("LauncherPreview", "PreviewPrograms no disponible", e)
    }
    return items to media
}

@Suppress("NewApi")
private fun registerTvObserver(context: Context, observer: ContentObserver): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && runCatching {
        context.contentResolver.registerContentObserver(TvContract.WatchNextPrograms.CONTENT_URI, true, observer)
        context.contentResolver.registerContentObserver(TvContract.PreviewPrograms.CONTENT_URI, true, observer)
    }.isSuccess

// Permiso real de runtime que define el TvProvider de Android (android.permission.READ_TV_LISTINGS).
private const val TV_LISTINGS_PERMISSION = "android.permission.READ_TV_LISTINGS"

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun LauncherScreen() {
    val context = LocalContext.current
    val lifecycle = remember(context) { (context.findActivity() as? LifecycleOwner)?.lifecycle }
    val prefs = remember { LauncherPreferences(context) }
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf(emptyList<TvApp>()) }
    var watching by remember { mutableStateOf(emptyList<LauncherWatchItem>()) }
    var catalog by remember { mutableStateOf(emptyList<LauncherWatchItem>()) }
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
        name = prefs.name
        subtitle = prefs.subtitle
    }
    var section by remember { mutableStateOf(Section.HOME) }
    var search by remember { mutableStateOf("") }
    var dialog by remember { mutableStateOf<String?>(null) }
    var lastApp by remember { mutableStateOf<String?>(null) }
    var restoreApp by remember { mutableStateOf<String?>(null) }
    var focusEpoch by remember { mutableIntStateOf(0) }
    val dockFocus = remember { List(5) { FocusRequester() } }
    val watchFocus = remember(watching) { watching.map { FocusRequester() } }
    val emptyWatchFocus = remember { FocusRequester() }
    val displayed = remember(apps, favorites, section, search) {
        orderApps(apps, favorites).filter {
            (section != Section.FAVORITES || it.packageName in favorites) &&
            (section != Section.GAMES || it.isGame) &&
            (search.isBlank() || it.label.contains(search, ignoreCase = true))
        }
    }
    val appFocus = remember(displayed.map { it.packageName }) { displayed.associate { it.packageName to FocusRequester() } }
    val appsState = rememberLazyListState()
    val watchState = rememberLazyListState()
    fun notify(text: String) { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
    fun dismissDialog() { dialog = null; focusEpoch++ }
    fun persistFavorites(value: List<String>) { favorites = value; prefs.favorites = value }

    val tvPermission = TV_LISTINGS_PERMISSION
    val watchNextSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    var hasTvPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED)
    }
    var permissionBlocked by remember { mutableStateOf(false) }
    var requestedAt by remember { mutableLongStateOf(0L) }

    fun openAppDetailsSettings() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { notify("No se pudieron abrir los ajustes de la app.") }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val ok = granted ||
            ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED
        hasTvPermission = ok
        if (ok) {
            permissionBlocked = false
            notify("Permiso concedido.")
            refresh++
        } else {
            // Si Android responde casi al instante es que no llegó a mostrar el cuadro
            // (denegado de forma permanente): la única vía es activarlo en Ajustes.
            val answeredInstantly = SystemClock.elapsedRealtime() - requestedAt < 600L
            if (answeredInstantly) {
                permissionBlocked = true
                notify("Android no mostró el cuadro de permiso. Actívalo en los ajustes de la app.")
                openAppDetailsSettings()
            } else {
                notify("Permiso denegado. Sin él no se puede cargar Continuar viendo.")
            }
        }
    }

    fun onWatchPanelClick() {
        if (!watchNextSupported) return
        val granted = ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED
        hasTvPermission = granted
        when {
            granted -> { refresh++ }
            permissionBlocked -> openAppDetailsSettings()
            else -> {
                requestedAt = SystemClock.elapsedRealtime()
                runCatching { permissionLauncher.launch(tvPermission) }.onFailure {
                    permissionBlocked = true
                    openAppDetailsSettings()
                }
            }
        }
    }

    fun contentFocus() {
        scope.launch {
            if (displayed.isNotEmpty()) {
                appsState.scrollToItem(0)
                withFrameNanos { }
                runCatching { appFocus[displayed.first().packageName]?.requestFocus() }
            } else if (watching.isNotEmpty()) {
                watchState.scrollToItem(0)
                withFrameNanos { }
                runCatching { watchFocus.first().requestFocus() }
            } else runCatching { dockFocus.first().requestFocus() }
        }
    }

    LaunchedEffect(refresh, includeMobile, visualSettings.showCatalog) {
        loading = true
        try {
            apps = withContext(Dispatchers.IO) { discoverApps(context, includeMobile) }
            val permGranted = ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED
            hasTvPermission = permGranted
            if (permGranted) permissionBlocked = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && permGranted) {
                val (realItems, realMedia) = withContext(Dispatchers.IO) { loadWatchNext(context) }
                if (visualSettings.showCatalog) {
                    val (prevItems, prevMedia) = withContext(Dispatchers.IO) { loadPreviewPrograms(context) }
                    watchMedia = realMedia + prevMedia
                    watching = realItems
                    catalog = prevItems.distinctBy { it.title }.take(20)
                } else {
                    watchMedia = realMedia
                    watching = realItems
                    catalog = emptyList()
                }
            } else {
                watching = emptyList()
                catalog = emptyList()
                watchMedia = emptyMap<String, WatchMedia>()
            }
        } finally {
            loading = false
        }
    }

    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { refresh++ }
        }
        val registered = registerTvObserver(context, observer)
        onDispose {
            if (registered) context.contentResolver.unregisterContentObserver(observer)
        }
    }

    DisposableEffect(context, lifecycle) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { refresh++ }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED); addDataScheme("package")
        }, ContextCompat.RECEIVER_EXPORTED)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasTvPermission = ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED
                refresh++
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { context.unregisterReceiver(receiver); lifecycle?.removeObserver(observer) }
    }

    LaunchedEffect(displayed.map { it.packageName }, loading, focusEpoch, showSettings) {
        if (!showSettings && dialog == null && !loading) {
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
            dialog != null -> dismissDialog()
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
            if (lastApp != null) false else { showSettings = true; true }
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

        val fontChoice: LauncherFont = visualSettings.font
        val fontImportedPath: String? = visualSettings.importedFontPath
        val uiFontFamily: FontFamily = remember(fontChoice, fontImportedPath) {
            fontChoice.toFontFamily(fontImportedPath)
        }
        val isDarkTheme = visualSettings.theme == LauncherTheme.DARK
        val textOnGlass = if (isDarkTheme) Color.White else Color(0xFF1B2430)
        val textOnGlassSecondary = if (isDarkTheme) Muted else Color(0xFF536070)
        val sideBarBg = if (isDarkTheme) Color(0xFF1E1E24) else Color(0xFFE2E2E5)
        val sideBarFocusedBg = if (isDarkTheme) Color(0xFF3A3A44) else Color(0xFFC5C5D0)
        val sideBarIconColor = if (isDarkTheme) Color.White.copy(alpha = 0.7f) else Color.Black.copy(alpha = 0.7f)

        CompositionLocalProvider(
            LocalGlassScene provides scene,
            LocalLauncherVisualSettings provides visualSettings,
            androidx.compose.material3.LocalTextStyle provides
                androidx.compose.material3.LocalTextStyle.current.copy(fontFamily = uiFontFamily)
        ) {
            LauncherWallpaper(visualSettings, Modifier.fillMaxSize())

            // Barra lateral sólida
            Box(
                Modifier.offset(x0 + d(50), y0 + d(160))
                    .size(d(80), d(400))
                    .clip(RoundedCornerShape(d(40)))
                    .background(sideBarBg)
                    .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(d(40)))
            ) {
                Column(Modifier.fillMaxSize().padding(vertical = d(20)), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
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
                        Box(Modifier.size(d(50)).focusRequester(dockFocus[i])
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
                            .background(if (focused) sideBarFocusedBg else Color.Transparent)
                            .semantics { contentDescription = labels[i]; role = Role.Button }
                            .clickable {
                                when (i) {
                                    0 -> { section = Section.HOME; search = ""; focusEpoch++ }
                                    1 -> dialog = "search"
                                    2 -> { section = Section.FAVORITES; search = ""; focusEpoch++ }
                                    3 -> dialog = "categories"
                                    4 -> { dialog = null; showSettings = true }
                                }
                            }, contentAlignment = Alignment.Center) {
                            Icon(icon, null, tint = if (focused || active) (if (isDarkTheme) Color.White else Color.Black) else sideBarIconColor, modifier = Modifier.size(d(28)))
                        }
                    }
                }
            }

            // Saludo
            SettingsGlassPanel(Modifier.offset(x0 + d(160), y0 + d(42)).size(d(640), d(104)), radius = df(visualSettings.cornerDp.toFloat())) {
                Column(Modifier.padding(horizontal = d(28), vertical = d(20)), verticalArrangement = Arrangement.spacedBy(d(7))) {
                    val greeting = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) { in 5..11 -> "Buenos días"; in 12..19 -> "Buenas tardes"; else -> "Buenas noches" }
                    Text(if (name.isBlank()) greeting else "$greeting, $name", fontSize = (28 * scale).sp, fontWeight = FontWeight.SemiBold, color = textOnGlass, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, fontSize = (15 * scale).sp, color = textOnGlassSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            // Reloj
            LauncherClock(
                scale = scale,
                primary = textOnGlass,
                secondary = textOnGlassSecondary,
                modifier = Modifier.align(Alignment.TopEnd).padding(end = d(34), top = d(42)).width(d(240))
            )

            // Continuar viendo
            val watchLayout = visualSettings.watchLayout
            val watchCardW = if (watchLayout == WatchLayout.HORIZONTAL) 360f else 180f
            val watchCardH: Float = if (watchLayout == WatchLayout.HORIZONTAL) visualSettings.watchHeightDp.toFloat() else 280f
            val watchRowH = watchCardH + 16f

            Text("Continuar viendo", Modifier.offset(x0 + d(160), y0 + df(cardLayout.watchTop - 40f)),
                fontSize = (22 * scale).sp, fontWeight = FontWeight.SemiBold, color = textOnGlass)
            Text(if (watching.isNotEmpty()) "ANDROID TV" else "",
                Modifier.offset(x0 + d(1025), y0 + df(cardLayout.watchTop - 34f)),
                fontSize = (11 * scale).sp, color = textOnGlassSecondary)

            if (watching.isNotEmpty()) {
                LazyRow(
                    Modifier.offset(x0 + d(160), y0 + df(cardLayout.watchTop)).size(d(1094), df(watchRowH)),
                    state = watchState,
                    contentPadding = PaddingValues(d(8)),
                    horizontalArrangement = Arrangement.spacedBy(df(visualSettings.watchSpacingDp.toFloat()))
                ) {
                    itemsIndexed(watching, key = { _, item -> item.id }) { index, item ->
                        val itemMedia: WatchMedia? = watchMedia.get(item.id)
                        WatchCard(
                            item = item,
                            media = itemMedia,
                            layout = watchLayout,
                            scale = scale,
                            modifier = Modifier.size(d(watchCardW.toInt()), df(watchCardH))
                                .focusRequester(watchFocus[index])
                                .focusProperties {
                                    left = if (index == 0) dockFocus[0] else watchFocus[index - 1]
                                    right = if (index == watching.lastIndex) FocusRequester.Cancel else watchFocus[index + 1]
                                    up = FocusRequester.Cancel
                                }
                                .onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) false
                                    else when (event.key) {
                                        Key.DirectionDown -> {
                                            scope.launch {
                                                val targetIndex = min(index, displayed.lastIndex)
                                                val target = displayed.getOrNull(targetIndex)
                                                if (target != null) {
                                                    appsState.scrollToItem(targetIndex)
                                                    withFrameNanos { }
                                                    runCatching { appFocus[target.packageName]?.requestFocus() }
                                                } else runCatching { dockFocus[0].requestFocus() }
                                            }
                                            true
                                        }
                                        Key.DirectionLeft, Key.DirectionRight -> {
                                            val targetIndex = index + if (event.key == Key.DirectionLeft) -1 else 1
                                            scope.launch {
                                                if (targetIndex < 0) runCatching { dockFocus[0].requestFocus() }
                                                else if (targetIndex <= watching.lastIndex) {
                                                    watchState.scrollToItem(targetIndex)
                                                    withFrameNanos { }
                                                    runCatching { watchFocus.getOrNull(targetIndex)?.requestFocus() }
                                                }
                                            }
                                            true
                                        }
                                        else -> false
                                    }
                                }
                        ) {
                            val intentUri: String? = itemMedia?.intentUri
                            if (intentUri == null || !launchWatchNext(context, intentUri)) {
                                notify("El contenido ya no está disponible en su aplicación.")
                                refresh++
                            }
                        }
                    }
                }
            } else {
                var emptyFocused by remember { mutableStateOf(false) }
                val emptyTitle = when {
                    loading -> "Cargando Continuar viendo…"
                    !watchNextSupported -> "Continuar viendo no está disponible en esta versión de Android."
                    !hasTvPermission -> "Continuar viendo necesita permiso para leer los programas de Android TV."
                    else -> "No hay contenido para continuar viendo."
                }
                val emptyHint = when {
                    loading || !watchNextSupported -> ""
                    !hasTvPermission && permissionBlocked -> "Pulsa OK para abrir los ajustes de la app y activar el permiso."
                    !hasTvPermission -> "Pulsa OK para solicitar el permiso."
                    else -> "Pulsa OK para actualizar."
                }
                SettingsGlassPanel(
                    Modifier.offset(x0 + d(170), y0 + df(cardLayout.watchTop + 8f))
                        .size(d(1078), df(watchCardH))
                        .focusRequester(emptyWatchFocus)
                        .focusProperties { left = dockFocus[0] }
                        .onFocusChanged { emptyFocused = it.hasFocus }
                        .semantics { role = Role.Button }
                        .clickable { onWatchPanelClick() },
                    radius = df(visualSettings.cornerDp.toFloat()),
                    focused = emptyFocused
                ) {
                    Column(
                        Modifier.fillMaxSize().padding(d(24)),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(d(8), Alignment.CenterVertically)
                    ) {
                        Text(emptyTitle, color = textOnGlass, fontSize = (18 * scale).sp, textAlign = TextAlign.Center)
                        if (emptyHint.isNotEmpty()) {
                            Text(emptyHint, color = textOnGlassSecondary, fontSize = (13 * scale).sp, textAlign = TextAlign.Center)
                        }
                    }
                }
            }

            // Catálogo / Recomendaciones
            var appsTopUsed: Float = cardLayout.appsTop.toFloat()
            if (visualSettings.showCatalog && catalog.isNotEmpty()) {
                val catalogTop: Float = cardLayout.watchTop.toFloat() + (if (watchLayout == WatchLayout.VERTICAL) 280f else visualSettings.watchHeightDp.toFloat()) + 52f
                Text("Catálogo y recomendaciones", Modifier.offset(x0 + d(160), y0 + df(catalogTop - 36f)),
                    fontSize = (20 * scale).sp, fontWeight = FontWeight.SemiBold, color = textOnGlass)
                LazyRow(
                    Modifier.offset(x0 + d(160), y0 + df(catalogTop)).size(d(1094), df(watchRowH)),
                    contentPadding = PaddingValues(d(8)),
                    horizontalArrangement = Arrangement.spacedBy(df(visualSettings.watchSpacingDp.toFloat()))
                ) {
                    itemsIndexed(catalog, key = { _, item -> item.id }) { _, item ->
                        val itemMedia: WatchMedia? = watchMedia.get(item.id)
                        WatchCard(
                            item = item,
                            media = itemMedia,
                            layout = watchLayout,
                            scale = scale,
                            modifier = Modifier.size(d(watchCardW.toInt()), df(watchCardH))
                        ) {
                            val intentUri: String? = itemMedia?.intentUri
                            if (intentUri == null || !launchWatchNext(context, intentUri)) {
                                notify("No se pudo abrir el catálogo.")
                            }
                        }
                    }
                }
                appsTopUsed = max(appsTopUsed, catalogTop + watchCardH + 56f)
            }

            // Fila de Apps
            val title = when {
                search.isNotBlank() -> "Apps · $search"
                section == Section.FAVORITES -> "Apps · Favoritos"
                section == Section.GAMES -> "Apps · Juegos"
                else -> "Apps"
            }
            Text(title, Modifier.offset(x0 + d(160), y0 + df(appsTopUsed - 40f)).width(d(900)),
                fontSize = (22 * scale).sp, fontWeight = FontWeight.SemiBold, color = textOnGlass, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${displayed.size} instaladas", Modifier.offset(x0 + d(1090), y0 + df(appsTopUsed - 34f)),
                fontSize = (12 * scale).sp, color = textOnGlassSecondary)

            LazyRow(
                Modifier.offset(x0 + d(160), y0 + df(appsTopUsed)).size(d(1070), df(visualSettings.appHeightDp + 34f)),
                state = appsState,
                contentPadding = PaddingValues(d(8)),
                horizontalArrangement = Arrangement.spacedBy(df(visualSettings.appSpacingDp.toFloat()))
            ) {
                itemsIndexed(displayed, key = { _, app -> app.packageName }) { index, app ->
                    AppCard(
                        app = app,
                        pinned = app.packageName in favorites,
                        currentFavorites = favorites,
                        scale = scale,
                        modifier = Modifier.size(df(visualSettings.appHeightDp * 16f / 9f), df(visualSettings.appHeightDp + 22f))
                            .focusRequester(appFocus.getValue(app.packageName))
                            .focusProperties {
                                if (index == 0) left = dockFocus[0]
                                if (index == displayed.lastIndex) right = FocusRequester.Cancel
                                up = if (watching.isNotEmpty()) watchFocus.getOrNull(min(index, watchFocus.lastIndex)) ?: dockFocus[0] else emptyWatchFocus
                                down = FocusRequester.Cancel
                            }
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                                    scope.launch {
                                        if (watching.isNotEmpty()) {
                                            val targetIndex = min(index, watching.lastIndex)
                                            if (targetIndex >= 0) {
                                                watchState.scrollToItem(targetIndex)
                                                withFrameNanos { }
                                                runCatching { watchFocus.getOrNull(targetIndex)?.requestFocus() }
                                            } else runCatching { dockFocus[0].requestFocus() }
                                        } else runCatching { emptyWatchFocus.requestFocus() }
                                    }
                                    true
                                } else false
                            },
                        onFocused = { lastApp = app.packageName },
                        onOpen = {
                            restoreApp = app.packageName
                            if (!openApp(context, app)) notify("No se pudo abrir ${app.label}.")
                        },
                        onUpdateFavorites = { persistFavorites(it) },
                        onOpenSettings = { showSettings = true }
                    )
                }
            }

            if (displayed.isEmpty()) Text(
                if (loading) "Cargando aplicaciones…" else "No hay apps en esta vista.",
                Modifier.offset(x0 + d(172), y0 + df(appsTopUsed + 48f)),
                fontSize = (17 * scale).sp, color = textOnGlassSecondary)

            Text("OK Abrir · Arriba Continuar viendo · Izquierda Menú · Mantén OK / Menú Opciones",
                Modifier.offset(x0 + d(160), y0 + d(680)).width(d(1094)),
                fontSize = (13 * scale).sp, color = textOnGlassSecondary.copy(alpha = .85f), maxLines = 1)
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
            text = { Text("Juegos utiliza la categoría declarada por cada aplicación.") },
            confirmButton = { TvDialogButton("Juegos", initial = true) { section = Section.GAMES; search = ""; dismissDialog() } },
            dismissButton = { TvDialogButton("Todas las apps") { section = Section.HOME; search = ""; dismissDialog() } })
    }
}

@Composable
private fun LauncherAppCover(
    packageName: String,
    fallbackIcon: Any?,
    customIcon: Any?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var banner by remember(packageName) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(packageName) {
        banner = withContext(Dispatchers.IO) {
            runCatching {
                val drawable = context.packageManager.getApplicationBanner(packageName) ?: return@runCatching null
                drawableToImageBitmap(drawable)
            }.getOrNull()
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val customBitmap = customIcon as? ImageBitmap
        val customPainter = customIcon as? Painter
        val customPath = customIcon as? String
        val fallbackDrawable = fallbackIcon as? android.graphics.drawable.Drawable
        val fallbackBitmap = remember(fallbackDrawable) {
            fallbackDrawable?.let { runCatching { drawableToImageBitmap(it) }.getOrNull() }
        }
        when {
            customBitmap != null -> Image(customBitmap, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            customPainter != null -> Image(customPainter, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            !customPath.isNullOrBlank() -> AsyncImage(ImageRequest.Builder(context).data(customPath).crossfade(true).build(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            banner != null -> Image(banner!!, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            fallbackIcon is ImageVector -> Icon(fallbackIcon, null, tint = Color.Unspecified, modifier = Modifier.size(56.dp))
            fallbackBitmap != null -> Image(fallbackBitmap, null, contentScale = ContentScale.Fit, modifier = Modifier.size(64.dp))
            fallbackIcon is Painter -> Icon(fallbackIcon, null, tint = Color.Unspecified, modifier = Modifier.size(56.dp))
            else -> {
                val pmBitmap by produceState<ImageBitmap?>(null, packageName) {
                    value = withContext(Dispatchers.IO) {
                        runCatching { drawableToImageBitmap(context.packageManager.getApplicationIcon(packageName)) }.getOrNull()
                    }
                }
                if (pmBitmap != null) Image(pmBitmap!!, null, contentScale = ContentScale.Fit, modifier = Modifier.size(64.dp))
            }
        }
    }
}

private fun drawableToImageBitmap(drawable: android.graphics.drawable.Drawable): ImageBitmap {
    val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 320
    val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 180
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, w, h)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}

@Composable
private fun AppCard(
    app: TvApp,
    pinned: Boolean,
    currentFavorites: List<String>,
    scale: Float,
    modifier: Modifier,
    onFocused: () -> Unit,
    onOpen: () -> Unit,
    onUpdateFavorites: (List<String>) -> Unit,
    onOpenSettings: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    val s = LocalLauncherVisualSettings.current
    val context = LocalContext.current
    val sceneScale = LocalGlassScene.current.scale
    val focusScale by animateFloatAsState(if (focused) 1.035f else 1f, tween(if (s.animations) 140 else 0), label = "appFocus")
    val cardShape = launcherAppCardShape(s, sceneScale)
    val labelHeight = (22 * sceneScale).dp
    val borderWidthDp = ((if (focused) max(2f, s.borderDp.toFloat()) else s.borderDp.toFloat()) * sceneScale).dp
    val labelColor = if (s.theme == LauncherTheme.DARK) Color.White else Color(0xFF1B2430)
    val borderColor = if (focused) s.accent.color else labelColor.copy(alpha = .18f)

    Box {
        Column(
            modifier
                .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
                .semantics { contentDescription = "${app.label}${if (pinned) ", favorita" else ""}"; role = Role.Button }
                .combinedClickable(onClick = onOpen, onLongClick = { showMenu = true }, onLongClickLabel = "Opciones")
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_MENU) {
                        showMenu = true; true
                    } else false
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .graphicsLayer { scaleX = focusScale; scaleY = focusScale }
                    .clip(cardShape)
                    .then(if (borderWidthDp > 0.dp) Modifier.border(borderWidthDp, borderColor, cardShape) else Modifier),
                contentAlignment = Alignment.Center
            ) {
                LauncherAppCover(app.packageName, app.icon, s.customIcons[app.packageName], Modifier.fillMaxSize())
                if (pinned) Icon(Icons.Rounded.Star, null, tint = s.accent.color,
                    modifier = Modifier.align(Alignment.TopEnd).padding((6 * sceneScale).dp).size((14 * sceneScale).dp))
            }
            Box(Modifier.fillMaxWidth().height(labelHeight), contentAlignment = Alignment.Center) {
                if (focused) Text(app.label, color = labelColor, fontSize = (12 * sceneScale).sp,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = (4 * sceneScale).dp))
            }
        }

        DropdownMenu(
            expanded = showMenu,
            onDismissRequest = { showMenu = false },
            modifier = Modifier
                .background(if (s.theme == LauncherTheme.DARK) Color(0xFF2A2A35) else Color.White)
                .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(12.dp))
                .clip(RoundedCornerShape(12.dp))
        ) {
            val textColor = if (s.theme == LauncherTheme.DARK) Color.White else Color.Black
            DropdownMenuItem(
                text = { Text(if (pinned) "Quitar de favoritos" else "Fijar en favoritos", color = textColor) },
                onClick = {
                    onUpdateFavorites(if (pinned) currentFavorites - app.packageName else currentFavorites + app.packageName)
                    showMenu = false
                },
                leadingIcon = { Icon(Icons.Rounded.Star, null, tint = s.accent.color) }
            )
            DropdownMenuItem(
                text = { Text("Mover a la izquierda ←", color = textColor) },
                onClick = {
                    val target = if (pinned) currentFavorites else currentFavorites + app.packageName
                    onUpdateFavorites(moveFavorite(target, app.packageName, -1))
                    showMenu = false
                },
                leadingIcon = { Icon(Icons.Rounded.ArrowBack, null, tint = s.accent.color) }
            )
            DropdownMenuItem(
                text = { Text("Mover a la derecha →", color = textColor) },
                onClick = {
                    val target = if (pinned) currentFavorites else currentFavorites + app.packageName
                    onUpdateFavorites(moveFavorite(target, app.packageName, 1))
                    showMenu = false
                },
                leadingIcon = { Icon(Icons.Rounded.ArrowForward, null, tint = s.accent.color) }
            )
            HorizontalDivider(color = Color.Gray.copy(alpha = 0.3f))
            DropdownMenuItem(
                text = { Text("Apariencia e íconos", color = textColor) },
                onClick = { showMenu = false; onOpenSettings() },
                leadingIcon = { Icon(Icons.Rounded.Palette, null, tint = textColor) }
            )
            DropdownMenuItem(
                text = { Text("Información de la app", color = textColor) },
                onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}"))) }
                    showMenu = false
                },
                leadingIcon = { Icon(Icons.Rounded.Info, null, tint = textColor) }
            )
        }
    }
}

@Composable
private fun WatchCard(
    item: LauncherWatchItem,
    media: WatchMedia?,
    layout: WatchLayout,
    scale: Float,
    modifier: Modifier,
    onOpen: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val s = LocalLauncherVisualSettings.current
    val primary = if (s.theme == LauncherTheme.DARK) Color.White else Color(0xFF1B2430)
    val secondary = if (s.theme == LauncherTheme.DARK) Muted else Color(0xFF536070)
    val accent = s.accent.color
    val context = LocalContext.current
    val isHorizontal = layout == WatchLayout.HORIZONTAL
    val imageUrl = (media?.posterUrl ?: media?.thumbnailUrl) ?: (if (isHorizontal) media?.thumbnailUrl else media?.posterUrl)
    val imageRequest = remember(imageUrl) {
        imageUrl?.let {
            ImageRequest.Builder(context)
                .data(it)
                .size(Size.ORIGINAL)
                .crossfade(true)
                .build()
        }
    }

    SettingsGlassPanel(
        modifier
            .onFocusChanged { focused = it.isFocused }
            .semantics { role = Role.Button }
            .clickable(onClick = onOpen),
        radius = (s.cornerDp * scale).dp,
        focused = focused
    ) {
        if (isHorizontal) {
            Row(Modifier.fillMaxSize().padding((10 * scale).dp), horizontalArrangement = Arrangement.spacedBy((12 * scale).dp)) {
                Box(
                    Modifier.width((110 * scale).dp).fillMaxHeight()
                        .clip(RoundedCornerShape((10 * scale).dp))
                        .background(Color(0xFF1B2A3A)),
                    contentAlignment = Alignment.Center
                ) {
                    if (imageRequest != null) {
                        AsyncImage(model = imageRequest, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(Icons.Rounded.PlayCircle, null, tint = Color.White.copy(alpha = .9f), modifier = Modifier.size((28 * scale).dp))
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                    Column(verticalArrangement = Arrangement.spacedBy((3 * scale).dp)) {
                        Text(item.title, color = primary, fontWeight = FontWeight.SemiBold, fontSize = (14 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.subtitle, color = secondary, fontSize = (11 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.platform, color = accent, fontSize = (10 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (item.progress > 0f) {
                        LinearProgressIndicator(
                            progress = { item.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height((3 * scale).dp).clip(CircleShape),
                            color = accent,
                            trackColor = Color.White.copy(alpha = .14f)
                        )
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding((8 * scale).dp), verticalArrangement = Arrangement.spacedBy((4 * scale).dp)) {
                Box(
                    Modifier.fillMaxWidth().weight(1f)
                        .clip(RoundedCornerShape((10 * scale).dp))
                        .background(Color(0xFF1B2A3A)),
                    contentAlignment = Alignment.Center
                ) {
                    if (imageRequest != null) {
                        AsyncImage(model = imageRequest, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(Icons.Rounded.PlayCircle, null, tint = Color.White.copy(alpha = .9f), modifier = Modifier.size((38 * scale).dp))
                    }
                }
                Text(item.title, color = primary, fontWeight = FontWeight.SemiBold, fontSize = (12 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.platform, color = accent, fontSize = (9 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (item.progress > 0f) {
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
@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class
)
package dev.liquidglass.tv

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.graphics.painter.Painter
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class Section { HOME, FAVORITES, GAMES }

private data class LauncherWatchItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val platform: String,
    val progress: Float
)

private data class WatchMedia(
    val thumbnailUrl: String?,
    val posterUrl: String?,
    val intentUri: String
)

private fun watchNextIntent(uri: String): Intent? = runCatching {
    Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}.getOrNull()

private fun launchWatchNext(context: Context, uri: String): Boolean {
    val intent = watchNextIntent(uri) ?: Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { context.startActivity(intent) }.isSuccess
}

@Suppress("NewApi")
private fun loadWatchNext(context: Context): Pair<List<LauncherWatchItem>, Map<String, WatchMedia>> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return emptyList<LauncherWatchItem>() to emptyMap<String, WatchMedia>()
    val items = mutableListOf<LauncherWatchItem>()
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
            TvContract.WatchNextPrograms.COLUMN_INTENT_URI,
            TvContract.WatchNextPrograms.COLUMN_BROWSABLE,
            TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS
        )
        context.contentResolver.query(
            TvContract.WatchNextPrograms.CONTENT_URI,
            projection, null, null,
            "${TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS} DESC"
        )?.use { c ->
            val idI = c.getColumnIndexOrThrow(TvContract.WatchNextPrograms._ID)
            val titleI = c.getColumnIndexOrThrow(TvContract.WatchNextPrograms.COLUMN_TITLE)
            val descI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_SHORT_DESCRIPTION)
            val posterI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI)
            val thumbI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_THUMBNAIL_URI)
            val posI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS)
            val durI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS)
            val intentI = c.getColumnIndexOrThrow(TvContract.WatchNextPrograms.COLUMN_INTENT_URI)
            val browsableI = c.getColumnIndex(TvContract.WatchNextPrograms.COLUMN_BROWSABLE)
            while (c.moveToNext()) {
                if (browsableI >= 0 && !c.isNull(browsableI) && c.getInt(browsableI) == 0) continue
                val title = c.getString(titleI)?.takeIf { it.isNotBlank() } ?: continue
                val intent = c.getString(intentI)?.takeIf { it.isNotBlank() } ?: continue
                val poster = if (posterI >= 0) c.getString(posterI)?.takeIf { it.isNotBlank() } else null
                val thumb = if (thumbI >= 0) c.getString(thumbI)?.takeIf { it.isNotBlank() } else null
                val pos = if (posI >= 0) c.getLong(posI).coerceAtLeast(0L) else 0L
                val dur = if (durI >= 0) c.getLong(durI) else 0L
                val desc = if (descI >= 0) c.getString(descI).orEmpty() else ""
                val key = "wn_${c.getLong(idI)}"
                items.add(LauncherWatchItem(
                    id = key, title = title, subtitle = desc,
                    platform = "Continuar viendo",
                    progress = if (dur > 0L) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
                ))
                media[key] = WatchMedia(thumb, poster, intent)
            }
        }
    } catch (e: SecurityException) {
        Log.w("LauncherWatchNext", "Sin permiso READ_TV_LISTINGS", e)
    } catch (e: Exception) {
        Log.w("LauncherWatchNext", "Watch Next no disponible", e)
    }
    return items to media
}

@Suppress("NewApi")
private fun loadPreviewPrograms(context: Context): Pair<List<LauncherWatchItem>, Map<String, WatchMedia>> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return emptyList<LauncherWatchItem>() to emptyMap<String, WatchMedia>()
    val items = mutableListOf<LauncherWatchItem>()
    val media = mutableMapOf<String, WatchMedia>()
    try {
        val projection = arrayOf(
            TvContract.PreviewPrograms._ID,
            TvContract.PreviewPrograms.COLUMN_TITLE,
            TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION,
            TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI,
            TvContract.PreviewPrograms.COLUMN_THUMBNAIL_URI,
            TvContract.PreviewPrograms.COLUMN_INTENT_URI
        )
        context.contentResolver.query(
            TvContract.PreviewPrograms.CONTENT_URI,
            projection, null, null, null
        )?.use { c ->
            val idI = c.getColumnIndexOrThrow(TvContract.PreviewPrograms._ID)
            val titleI = c.getColumnIndexOrThrow(TvContract.PreviewPrograms.COLUMN_TITLE)
            val descI = c.getColumnIndex(TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION)
            val posterI = c.getColumnIndex(TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI)
            val thumbI = c.getColumnIndex(TvContract.PreviewPrograms.COLUMN_THUMBNAIL_URI)
            val intentI = c.getColumnIndex(TvContract.PreviewPrograms.COLUMN_INTENT_URI)
            while (c.moveToNext()) {
                val title = c.getString(titleI)?.takeIf { it.isNotBlank() } ?: continue
                val intent = (if (intentI >= 0) c.getString(intentI)?.takeIf { it.isNotBlank() } else null) ?: continue
                val poster = if (posterI >= 0) c.getString(posterI)?.takeIf { it.isNotBlank() } else null
                val thumb = if (thumbI >= 0) c.getString(thumbI)?.takeIf { it.isNotBlank() } else null
                val desc = if (descI >= 0) c.getString(descI).orEmpty() else ""
                val key = "pr_${c.getLong(idI)}"
                items.add(LauncherWatchItem(
                    id = key, title = title, subtitle = desc,
                    platform = "Catálogo", progress = 0f
                ))
                media[key] = WatchMedia(thumb, poster, intent)
            }
        }
    } catch (e: Exception) {
        Log.w("LauncherPreview", "PreviewPrograms no disponible", e)
    }
    return items to media
}

@Suppress("NewApi")
private fun registerTvObserver(context: Context, observer: ContentObserver): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && runCatching {
        context.contentResolver.registerContentObserver(TvContract.WatchNextPrograms.CONTENT_URI, true, observer)
        context.contentResolver.registerContentObserver(TvContract.PreviewPrograms.CONTENT_URI, true, observer)
    }.isSuccess

// Permiso real de runtime que define el TvProvider de Android (android.permission.READ_TV_LISTINGS).
private const val TV_LISTINGS_PERMISSION = "android.permission.READ_TV_LISTINGS"

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun LauncherScreen() {
    val context = LocalContext.current
    val lifecycle = remember(context) { (context.findActivity() as? LifecycleOwner)?.lifecycle }
    val prefs = remember { LauncherPreferences(context) }
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf(emptyList<TvApp>()) }
    var watching by remember { mutableStateOf(emptyList<LauncherWatchItem>()) }
    var catalog by remember { mutableStateOf(emptyList<LauncherWatchItem>()) }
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
        name = prefs.name
        subtitle = prefs.subtitle
    }
    var section by remember { mutableStateOf(Section.HOME) }
    var search by remember { mutableStateOf("") }
    var dialog by remember { mutableStateOf<String?>(null) }
    var lastApp by remember { mutableStateOf<String?>(null) }
    var restoreApp by remember { mutableStateOf<String?>(null) }
    var focusEpoch by remember { mutableIntStateOf(0) }
    val dockFocus = remember { List(5) { FocusRequester() } }
    val watchFocus = remember(watching) { watching.map { FocusRequester() } }
    val emptyWatchFocus = remember { FocusRequester() }
    val displayed = remember(apps, favorites, section, search) {
        orderApps(apps, favorites).filter {
            (section != Section.FAVORITES || it.packageName in favorites) &&
            (section != Section.GAMES || it.isGame) &&
            (search.isBlank() || it.label.contains(search, ignoreCase = true))
        }
    }
    val appFocus = remember(displayed.map { it.packageName }) { displayed.associate { it.packageName to FocusRequester() } }
    val appsState = rememberLazyListState()
    val watchState = rememberLazyListState()
    fun notify(text: String) { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
    fun dismissDialog() { dialog = null; focusEpoch++ }
    fun persistFavorites(value: List<String>) { favorites = value; prefs.favorites = value }

    val tvPermission = TV_LISTINGS_PERMISSION
    val watchNextSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    var hasTvPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED)
    }
    var permissionBlocked by remember { mutableStateOf(false) }
    var requestedAt by remember { mutableLongStateOf(0L) }

    fun openAppDetailsSettings() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { notify("No se pudieron abrir los ajustes de la app.") }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val ok = granted ||
            ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED
        hasTvPermission = ok
        if (ok) {
            permissionBlocked = false
            notify("Permiso concedido.")
            refresh++
        } else {
            // Si Android responde casi al instante es que no llegó a mostrar el cuadro
            // (denegado de forma permanente): la única vía es activarlo en Ajustes.
            val answeredInstantly = SystemClock.elapsedRealtime() - requestedAt < 600L
            if (answeredInstantly) {
                permissionBlocked = true
                notify("Android no mostró el cuadro de permiso. Actívalo en los ajustes de la app.")
                openAppDetailsSettings()
            } else {
                notify("Permiso denegado. Sin él no se puede cargar Continuar viendo.")
            }
        }
    }

    fun onWatchPanelClick() {
        if (!watchNextSupported) return
        val granted = ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED
        hasTvPermission = granted
        when {
            granted -> { refresh++ }
            permissionBlocked -> openAppDetailsSettings()
            else -> {
                requestedAt = SystemClock.elapsedRealtime()
                runCatching { permissionLauncher.launch(tvPermission) }.onFailure {
                    permissionBlocked = true
                    openAppDetailsSettings()
                }
            }
        }
    }

    fun contentFocus() {
        scope.launch {
            if (displayed.isNotEmpty()) {
                appsState.scrollToItem(0)
                withFrameNanos { }
                runCatching { appFocus[displayed.first().packageName]?.requestFocus() }
            } else if (watching.isNotEmpty()) {
                watchState.scrollToItem(0)
                withFrameNanos { }
                runCatching { watchFocus.first().requestFocus() }
            } else runCatching { dockFocus.first().requestFocus() }
        }
    }

    LaunchedEffect(refresh, includeMobile, visualSettings.showCatalog) {
        loading = true
        try {
            apps = withContext(Dispatchers.IO) { discoverApps(context, includeMobile) }
            val permGranted = ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED
            hasTvPermission = permGranted
            if (permGranted) permissionBlocked = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && permGranted) {
                val (realItems, realMedia) = withContext(Dispatchers.IO) { loadWatchNext(context) }
                if (visualSettings.showCatalog) {
                    val (prevItems, prevMedia) = withContext(Dispatchers.IO) { loadPreviewPrograms(context) }
                    watchMedia = realMedia + prevMedia
                    watching = realItems
                    catalog = prevItems.distinctBy { it.title }.take(20)
                } else {
                    watchMedia = realMedia
                    watching = realItems
                    catalog = emptyList()
                }
            } else {
                watching = emptyList()
                catalog = emptyList()
                watchMedia = emptyMap<String, WatchMedia>()
            }
        } finally {
            loading = false
        }
    }

    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { refresh++ }
        }
        val registered = registerTvObserver(context, observer)
        onDispose {
            if (registered) context.contentResolver.unregisterContentObserver(observer)
        }
    }

    DisposableEffect(context, lifecycle) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { refresh++ }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED); addDataScheme("package")
        }, ContextCompat.RECEIVER_EXPORTED)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasTvPermission = ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED
                refresh++
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { context.unregisterReceiver(receiver); lifecycle?.removeObserver(observer) }
    }

    LaunchedEffect(displayed.map { it.packageName }, loading, focusEpoch, showSettings) {
        if (!showSettings && dialog == null && !loading) {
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
            dialog != null -> dismissDialog()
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
            if (lastApp != null) false else { showSettings = true; true }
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

        val fontChoice: LauncherFont = visualSettings.font
        val fontImportedPath: String? = visualSettings.importedFontPath
        val uiFontFamily: FontFamily = remember(fontChoice, fontImportedPath) {
            fontChoice.toFontFamily(fontImportedPath)
        }
        val isDarkTheme = visualSettings.theme == LauncherTheme.DARK
        val textOnGlass = if (isDarkTheme) Color.White else Color(0xFF1B2430)
        val textOnGlassSecondary = if (isDarkTheme) Muted else Color(0xFF536070)
        val sideBarBg = if (isDarkTheme) Color(0xFF1E1E24) else Color(0xFFE2E2E5)
        val sideBarFocusedBg = if (isDarkTheme) Color(0xFF3A3A44) else Color(0xFFC5C5D0)
        val sideBarIconColor = if (isDarkTheme) Color.White.copy(alpha = 0.7f) else Color.Black.copy(alpha = 0.7f)

        CompositionLocalProvider(
            LocalGlassScene provides scene,
            LocalLauncherVisualSettings provides visualSettings,
            androidx.compose.material3.LocalTextStyle provides
                androidx.compose.material3.LocalTextStyle.current.copy(fontFamily = uiFontFamily)
        ) {
            LauncherWallpaper(visualSettings, Modifier.fillMaxSize())

            // Barra lateral sólida
            Box(
                Modifier.offset(x0 + d(50), y0 + d(160))
                    .size(d(80), d(400))
                    .clip(RoundedCornerShape(d(40)))
                    .background(sideBarBg)
                    .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(d(40)))
            ) {
                Column(Modifier.fillMaxSize().padding(vertical = d(20)), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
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
                        Box(Modifier.size(d(50)).focusRequester(dockFocus[i])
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
                            .background(if (focused) sideBarFocusedBg else Color.Transparent)
                            .semantics { contentDescription = labels[i]; role = Role.Button }
                            .clickable {
                                when (i) {
                                    0 -> { section = Section.HOME; search = ""; focusEpoch++ }
                                    1 -> dialog = "search"
                                    2 -> { section = Section.FAVORITES; search = ""; focusEpoch++ }
                                    3 -> dialog = "categories"
                                    4 -> { dialog = null; showSettings = true }
                                }
                            }, contentAlignment = Alignment.Center) {
                            Icon(icon, null, tint = if (focused || active) (if (isDarkTheme) Color.White else Color.Black) else sideBarIconColor, modifier = Modifier.size(d(28)))
                        }
                    }
                }
            }

            // Saludo
            SettingsGlassPanel(Modifier.offset(x0 + d(160), y0 + d(42)).size(d(640), d(104)), radius = df(visualSettings.cornerDp.toFloat())) {
                Column(Modifier.padding(horizontal = d(28), vertical = d(20)), verticalArrangement = Arrangement.spacedBy(d(7))) {
                    val greeting = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) { in 5..11 -> "Buenos días"; in 12..19 -> "Buenas tardes"; else -> "Buenas noches" }
                    Text(if (name.isBlank()) greeting else "$greeting, $name", fontSize = (28 * scale).sp, fontWeight = FontWeight.SemiBold, color = textOnGlass, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, fontSize = (15 * scale).sp, color = textOnGlassSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            // Reloj
            LauncherClock(
                scale = scale,
                primary = textOnGlass,
                secondary = textOnGlassSecondary,
                modifier = Modifier.align(Alignment.TopEnd).padding(end = d(34), top = d(42)).width(d(240))
            )

            // Continuar viendo
            val watchLayout = visualSettings.watchLayout
            val watchCardW = if (watchLayout == WatchLayout.HORIZONTAL) 360f else 180f
            val watchCardH: Float = if (watchLayout == WatchLayout.HORIZONTAL) visualSettings.watchHeightDp.toFloat() else 280f
            val watchRowH = watchCardH + 16f

            Text("Continuar viendo", Modifier.offset(x0 + d(160), y0 + df(cardLayout.watchTop - 40f)),
                fontSize = (22 * scale).sp, fontWeight = FontWeight.SemiBold, color = textOnGlass)
            Text(if (watching.isNotEmpty()) "ANDROID TV" else "",
                Modifier.offset(x0 + d(1025), y0 + df(cardLayout.watchTop - 34f)),
                fontSize = (11 * scale).sp, color = textOnGlassSecondary)

            if (watching.isNotEmpty()) {
                LazyRow(
                    Modifier.offset(x0 + d(160), y0 + df(cardLayout.watchTop)).size(d(1094), df(watchRowH)),
                    state = watchState,
                    contentPadding = PaddingValues(d(8)),
                    horizontalArrangement = Arrangement.spacedBy(df(visualSettings.watchSpacingDp.toFloat()))
                ) {
                    itemsIndexed(watching, key = { _, item -> item.id }) { index, item ->
                        val itemMedia: WatchMedia? = watchMedia.get(item.id)
                        WatchCard(
                            item = item,
                            media = itemMedia,
                            layout = watchLayout,
                            scale = scale,
                            modifier = Modifier.size(d(watchCardW.toInt()), df(watchCardH))
                                .focusRequester(watchFocus[index])
                                .focusProperties {
                                    left = if (index == 0) dockFocus[0] else watchFocus[index - 1]
                                    right = if (index == watching.lastIndex) FocusRequester.Cancel else watchFocus[index + 1]
                                    up = FocusRequester.Cancel
                                }
                                .onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) false
                                    else when (event.key) {
                                        Key.DirectionDown -> {
                                            scope.launch {
                                                val targetIndex = min(index, displayed.lastIndex)
                                                val target = displayed.getOrNull(targetIndex)
                                                if (target != null) {
                                                    appsState.scrollToItem(targetIndex)
                                                    withFrameNanos { }
                                                    runCatching { appFocus[target.packageName]?.requestFocus() }
                                                } else runCatching { dockFocus[0].requestFocus() }
                                            }
                                            true
                                        }
                                        Key.DirectionLeft, Key.DirectionRight -> {
                                            val targetIndex = index + if (event.key == Key.DirectionLeft) -1 else 1
                                            scope.launch {
                                                if (targetIndex < 0) runCatching { dockFocus[0].requestFocus() }
                                                else if (targetIndex <= watching.lastIndex) {
                                                    watchState.scrollToItem(targetIndex)
                                                    withFrameNanos { }
                                                    runCatching { watchFocus.getOrNull(targetIndex)?.requestFocus() }
                                                }
                                            }
                                            true
                                        }
                                        else -> false
                                    }
                                }
                        ) {
                            val intentUri: String? = itemMedia?.intentUri
                            if (intentUri == null || !launchWatchNext(context, intentUri)) {
                                notify("El contenido ya no está disponible en su aplicación.")
                                refresh++
                            }
                        }
                    }
                }
            } else {
                var emptyFocused by remember { mutableStateOf(false) }
                val emptyTitle = when {
                    loading -> "Cargando Continuar viendo…"
                    !watchNextSupported -> "Continuar viendo no está disponible en esta versión de Android."
                    !hasTvPermission -> "Continuar viendo necesita permiso para leer los programas de Android TV."
                    else -> "No hay contenido para continuar viendo."
                }
                val emptyHint = when {
                    loading || !watchNextSupported -> ""
                    !hasTvPermission && permissionBlocked -> "Pulsa OK para abrir los ajustes de la app y activar el permiso."
                    !hasTvPermission -> "Pulsa OK para solicitar el permiso."
                    else -> "Pulsa OK para actualizar."
                }
                SettingsGlassPanel(
                    Modifier.offset(x0 + d(170), y0 + df(cardLayout.watchTop + 8f))
                        .size(d(1078), df(watchCardH))
                        .focusRequester(emptyWatchFocus)
                        .focusProperties { left = dockFocus[0] }
                        .onFocusChanged { emptyFocused = it.hasFocus }
                        .semantics { role = Role.Button }
                        .clickable { onWatchPanelClick() },
                    radius = df(visualSettings.cornerDp.toFloat()),
                    focused = emptyFocused
                ) {
                    Column(
                        Modifier.fillMaxSize().padding(d(24)),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(d(8), Alignment.CenterVertically)
                    ) {
                        Text(emptyTitle, color = textOnGlass, fontSize = (18 * scale).sp, textAlign = TextAlign.Center)
                        if (emptyHint.isNotEmpty()) {
                            Text(emptyHint, color = textOnGlassSecondary, fontSize = (13 * scale).sp, textAlign = TextAlign.Center)
                        }
                    }
                }
            }

            // Catálogo / Recomendaciones
            var appsTopUsed: Float = cardLayout.appsTop.toFloat()
            if (visualSettings.showCatalog && catalog.isNotEmpty()) {
                val catalogTop: Float = cardLayout.watchTop.toFloat() + (if (watchLayout == WatchLayout.VERTICAL) 280f else visualSettings.watchHeightDp.toFloat()) + 52f
                Text("Catálogo y recomendaciones", Modifier.offset(x0 + d(160), y0 + df(catalogTop - 36f)),
                    fontSize = (20 * scale).sp, fontWeight = FontWeight.SemiBold, color = textOnGlass)
                LazyRow(
                    Modifier.offset(x0 + d(160), y0 + df(catalogTop)).size(d(1094), df(watchRowH)),
                    contentPadding = PaddingValues(d(8)),
                    horizontalArrangement = Arrangement.spacedBy(df(visualSettings.watchSpacingDp.toFloat()))
                ) {
                    itemsIndexed(catalog, key = { _, item -> item.id }) { _, item ->
                        val itemMedia: WatchMedia? = watchMedia.get(item.id)
                        WatchCard(
                            item = item,
                            media = itemMedia,
                            layout = watchLayout,
                            scale = scale,
                            modifier = Modifier.size(d(watchCardW.toInt()), df(watchCardH))
                        ) {
                            val intentUri: String? = itemMedia?.intentUri
                            if (intentUri == null || !launchWatchNext(context, intentUri)) {
                                notify("No se pudo abrir el catálogo.")
                            }
                        }
                    }
                }
                appsTopUsed = max(appsTopUsed, catalogTop + watchCardH + 56f)
            }

            // Fila de Apps
            val title = when {
                search.isNotBlank() -> "Apps · $search"
                section == Section.FAVORITES -> "Apps · Favoritos"
                section == Section.GAMES -> "Apps · Juegos"
                else -> "Apps"
            }
            Text(title, Modifier.offset(x0 + d(160), y0 + df(appsTopUsed - 40f)).width(d(900)),
                fontSize = (22 * scale).sp, fontWeight = FontWeight.SemiBold, color = textOnGlass, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${displayed.size} instaladas", Modifier.offset(x0 + d(1090), y0 + df(appsTopUsed - 34f)),
                fontSize = (12 * scale).sp, color = textOnGlassSecondary)

            LazyRow(
                Modifier.offset(x0 + d(160), y0 + df(appsTopUsed)).size(d(1070), df(visualSettings.appHeightDp + 34f)),
                state = appsState,
                contentPadding = PaddingValues(d(8)),
                horizontalArrangement = Arrangement.spacedBy(df(visualSettings.appSpacingDp.toFloat()))
            ) {
                itemsIndexed(displayed, key = { _, app -> app.packageName }) { index, app ->
                    AppCard(
                        app = app,
                        pinned = app.packageName in favorites,
                        currentFavorites = favorites,
                        scale = scale,
                        modifier = Modifier.size(df(visualSettings.appHeightDp * 16f / 9f), df(visualSettings.appHeightDp + 22f))
                            .focusRequester(appFocus.getValue(app.packageName))
                            .focusProperties {
                                if (index == 0) left = dockFocus[0]
                                if (index == displayed.lastIndex) right = FocusRequester.Cancel
                                up = if (watching.isNotEmpty()) watchFocus.getOrNull(min(index, watchFocus.lastIndex)) ?: dockFocus[0] else emptyWatchFocus
                                down = FocusRequester.Cancel
                            }
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                                    scope.launch {
                                        if (watching.isNotEmpty()) {
                                            val targetIndex = min(index, watching.lastIndex)
                                            if (targetIndex >= 0) {
                                                watchState.scrollToItem(targetIndex)
                                                withFrameNanos { }
                                                runCatching { watchFocus.getOrNull(targetIndex)?.requestFocus() }
                                            } else runCatching { dockFocus[0].requestFocus() }
                                        } else runCatching { emptyWatchFocus.requestFocus() }
                                    }
                                    true
                                } else false
                            },
                        onFocused = { lastApp = app.packageName },
                        onOpen = {
                            restoreApp = app.packageName
                            if (!openApp(context, app)) notify("No se pudo abrir ${app.label}.")
                        },
                        onUpdateFavorites = { persistFavorites(it) },
                        onOpenSettings = { showSettings = true }
                    )
                }
            }

            if (displayed.isEmpty()) Text(
                if (loading) "Cargando aplicaciones…" else "No hay apps en esta vista.",
                Modifier.offset(x0 + d(172), y0 + df(appsTopUsed + 48f)),
                fontSize = (17 * scale).sp, color = textOnGlassSecondary)

            Text("OK Abrir · Arriba Continuar viendo · Izquierda Menú · Mantén OK / Menú Opciones",
                Modifier.offset(x0 + d(160), y0 + d(680)).width(d(1094)),
                fontSize = (13 * scale).sp, color = textOnGlassSecondary.copy(alpha = .85f), maxLines = 1)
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
            text = { Text("Juegos utiliza la categoría declarada por cada aplicación.") },
            confirmButton = { TvDialogButton("Juegos", initial = true) { section = Section.GAMES; search = ""; dismissDialog() } },
            dismissButton = { TvDialogButton("Todas las apps") { section = Section.HOME; search = ""; dismissDialog() } })
    }
}

@Composable
private fun LauncherAppCover(
    packageName: String,
    fallbackIcon: Any?,
    customIcon: Any?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var banner by remember(packageName) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(packageName) {
        banner = withContext(Dispatchers.IO) {
            runCatching {
                val drawable = context.packageManager.getApplicationBanner(packageName) ?: return@runCatching null
                drawableToImageBitmap(drawable)
            }.getOrNull()
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val customBitmap = customIcon as? ImageBitmap
        val customPainter = customIcon as? Painter
        val customPath = customIcon as? String
        val fallbackDrawable = fallbackIcon as? android.graphics.drawable.Drawable
        val fallbackBitmap = remember(fallbackDrawable) {
            fallbackDrawable?.let { runCatching { drawableToImageBitmap(it) }.getOrNull() }
        }
        when {
            customBitmap != null -> Image(customBitmap, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            customPainter != null -> Image(customPainter, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            !customPath.isNullOrBlank() -> AsyncImage(ImageRequest.Builder(context).data(customPath).crossfade(true).build(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            banner != null -> Image(banner!!, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            fallbackIcon is ImageVector -> Icon(fallbackIcon, null, tint = Color.Unspecified, modifier = Modifier.size(56.dp))
            fallbackBitmap != null -> Image(fallbackBitmap, null, contentScale = ContentScale.Fit, modifier = Modifier.size(64.dp))
            fallbackIcon is Painter -> Icon(fallbackIcon, null, tint = Color.Unspecified, modifier = Modifier.size(56.dp))
            else -> {
                val pmBitmap by produceState<ImageBitmap?>(null, packageName) {
                    value = withContext(Dispatchers.IO) {
                        runCatching { drawableToImageBitmap(context.packageManager.getApplicationIcon(packageName)) }.getOrNull()
                    }
                }
                if (pmBitmap != null) Image(pmBitmap!!, null, contentScale = ContentScale.Fit, modifier = Modifier.size(64.dp))
            }
        }
    }
}

private fun drawableToImageBitmap(drawable: android.graphics.drawable.Drawable): ImageBitmap {
    val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 320
    val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 180
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawable.setBounds(0, 0, w, h)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}

@Composable
private fun AppCard(
    app: TvApp,
    pinned: Boolean,
    currentFavorites: List<String>,
    scale: Float,
    modifier: Modifier,
    onFocused: () -> Unit,
    onOpen: () -> Unit,
    onUpdateFavorites: (List<String>) -> Unit,
    onOpenSettings: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    val s = LocalLauncherVisualSettings.current
    val context = LocalContext.current
    val sceneScale = LocalGlassScene.current.scale
    val focusScale by animateFloatAsState(if (focused) 1.035f else 1f, tween(if (s.animations) 140 else 0), label = "appFocus")
    val cardShape = launcherAppCardShape(s, sceneScale)
    val labelHeight = (22 * sceneScale).dp
    val borderWidthDp = ((if (focused) max(2f, s.borderDp.toFloat()) else s.borderDp.toFloat()) * sceneScale).dp
    val labelColor = if (s.theme == LauncherTheme.DARK) Color.White else Color(0xFF1B2430)
    val borderColor = if (focused) s.accent.color else labelColor.copy(alpha = .18f)

    Box {
        Column(
            modifier
                .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
                .semantics { contentDescription = "${app.label}${if (pinned) ", favorita" else ""}"; role = Role.Button }
                .combinedClickable(onClick = onOpen, onLongClick = { showMenu = true }, onLongClickLabel = "Opciones")
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_MENU) {
                        showMenu = true; true
                    } else false
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .graphicsLayer { scaleX = focusScale; scaleY = focusScale }
                    .clip(cardShape)
                    .then(if (borderWidthDp > 0.dp) Modifier.border(borderWidthDp, borderColor, cardShape) else Modifier),
                contentAlignment = Alignment.Center
            ) {
                LauncherAppCover(app.packageName, app.icon, s.customIcons[app.packageName], Modifier.fillMaxSize())
                if (pinned) Icon(Icons.Rounded.Star, null, tint = s.accent.color,
                    modifier = Modifier.align(Alignment.TopEnd).padding((6 * sceneScale).dp).size((14 * sceneScale).dp))
            }
            Box(Modifier.fillMaxWidth().height(labelHeight), contentAlignment = Alignment.Center) {
                if (focused) Text(app.label, color = labelColor, fontSize = (12 * sceneScale).sp,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = (4 * sceneScale).dp))
            }
        }

        DropdownMenu(
            expanded = showMenu,
            onDismissRequest = { showMenu = false },
            modifier = Modifier
                .background(if (s.theme == LauncherTheme.DARK) Color(0xFF2A2A35) else Color.White)
                .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(12.dp))
                .clip(RoundedCornerShape(12.dp))
        ) {
            val textColor = if (s.theme == LauncherTheme.DARK) Color.White else Color.Black
            DropdownMenuItem(
                text = { Text(if (pinned) "Quitar de favoritos" else "Fijar en favoritos", color = textColor) },
                onClick = {
                    onUpdateFavorites(if (pinned) currentFavorites - app.packageName else currentFavorites + app.packageName)
                    showMenu = false
                },
                leadingIcon = { Icon(Icons.Rounded.Star, null, tint = s.accent.color) }
            )
            DropdownMenuItem(
                text = { Text("Mover a la izquierda ←", color = textColor) },
                onClick = {
                    val target = if (pinned) currentFavorites else currentFavorites + app.packageName
                    onUpdateFavorites(moveFavorite(target, app.packageName, -1))
                    showMenu = false
                },
                leadingIcon = { Icon(Icons.Rounded.ArrowBack, null, tint = s.accent.color) }
            )
            DropdownMenuItem(
                text = { Text("Mover a la derecha →", color = textColor) },
                onClick = {
                    val target = if (pinned) currentFavorites else currentFavorites + app.packageName
                    onUpdateFavorites(moveFavorite(target, app.packageName, 1))
                    showMenu = false
                },
                leadingIcon = { Icon(Icons.Rounded.ArrowForward, null, tint = s.accent.color) }
            )
            HorizontalDivider(color = Color.Gray.copy(alpha = 0.3f))
            DropdownMenuItem(
                text = { Text("Apariencia e íconos", color = textColor) },
                onClick = { showMenu = false; onOpenSettings() },
                leadingIcon = { Icon(Icons.Rounded.Palette, null, tint = textColor) }
            )
            DropdownMenuItem(
                text = { Text("Información de la app", color = textColor) },
                onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}"))) }
                    showMenu = false
                },
                leadingIcon = { Icon(Icons.Rounded.Info, null, tint = textColor) }
            )
        }
    }
}

@Composable
private fun WatchCard(
    item: LauncherWatchItem,
    media: WatchMedia?,
    layout: WatchLayout,
    scale: Float,
    modifier: Modifier,
    onOpen: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val s = LocalLauncherVisualSettings.current
    val primary = if (s.theme == LauncherTheme.DARK) Color.White else Color(0xFF1B2430)
    val secondary = if (s.theme == LauncherTheme.DARK) Muted else Color(0xFF536070)
    val accent = s.accent.color
    val context = LocalContext.current
    val isHorizontal = layout == WatchLayout.HORIZONTAL
    val imageUrl = (media?.posterUrl ?: media?.thumbnailUrl) ?: (if (isHorizontal) media?.thumbnailUrl else media?.posterUrl)
    val imageRequest = remember(imageUrl) {
        imageUrl?.let {
            ImageRequest.Builder(context)
                .data(it)
                .size(Size.ORIGINAL)
                .crossfade(true)
                .build()
        }
    }

    SettingsGlassPanel(
        modifier
            .onFocusChanged { focused = it.isFocused }
            .semantics { role = Role.Button }
            .clickable(onClick = onOpen),
        radius = (s.cornerDp * scale).dp,
        focused = focused
    ) {
        if (isHorizontal) {
            Row(Modifier.fillMaxSize().padding((10 * scale).dp), horizontalArrangement = Arrangement.spacedBy((12 * scale).dp)) {
                Box(
                    Modifier.width((110 * scale).dp).fillMaxHeight()
                        .clip(RoundedCornerShape((10 * scale).dp))
                        .background(Color(0xFF1B2A3A)),
                    contentAlignment = Alignment.Center
                ) {
                    if (imageRequest != null) {
                        AsyncImage(model = imageRequest, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(Icons.Rounded.PlayCircle, null, tint = Color.White.copy(alpha = .9f), modifier = Modifier.size((28 * scale).dp))
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                    Column(verticalArrangement = Arrangement.spacedBy((3 * scale).dp)) {
                        Text(item.title, color = primary, fontWeight = FontWeight.SemiBold, fontSize = (14 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.subtitle, color = secondary, fontSize = (11 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.platform, color = accent, fontSize = (10 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (item.progress > 0f) {
                        LinearProgressIndicator(
                            progress = { item.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height((3 * scale).dp).clip(CircleShape),
                            color = accent,
                            trackColor = Color.White.copy(alpha = .14f)
                        )
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding((8 * scale).dp), verticalArrangement = Arrangement.spacedBy((4 * scale).dp)) {
                Box(
                    Modifier.fillMaxWidth().weight(1f)
                        .clip(RoundedCornerShape((10 * scale).dp))
                        .background(Color(0xFF1B2A3A)),
                    contentAlignment = Alignment.Center
                ) {
                    if (imageRequest != null) {
                        AsyncImage(model = imageRequest, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(Icons.Rounded.PlayCircle, null, tint = Color.White.copy(alpha = .9f), modifier = Modifier.size((38 * scale).dp))
                    }
                }
                Text(item.title, color = primary, fontWeight = FontWeight.SemiBold, fontSize = (12 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.platform, color = accent, fontSize = (9 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (item.progress > 0f) {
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
