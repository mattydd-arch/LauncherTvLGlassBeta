@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package dev.liquidglass.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import kotlin.math.min
import kotlin.math.roundToInt

private enum class Section { HOME, FAVORITES, GAMES }

@Composable
fun LauncherScreen() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val prefs = remember { LauncherPreferences(context) }
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf(emptyList<TvApp>()) }
    var watching by remember { mutableStateOf(emptyList<WatchItem>()) }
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
    // Compatibilidad con cualquier otra pantalla que todavía use LauncherPreferences.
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
            (search.isBlank() || it.label.contains(search, ignoreCase=true))
        }
    }
    val appFocus = remember(displayed.map { it.packageName }) { displayed.associate { it.packageName to FocusRequester() } }
    val appsState = rememberLazyListState()
    fun notify(text: String) { Toast.makeText(context,text,Toast.LENGTH_SHORT).show() }
    fun dismissDialog() { dialog=null; actionApp=null; focusEpoch++ }
    fun persistFavorites(value: List<String>) { favorites=value; prefs.favorites=value }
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
    LaunchedEffect(refresh, includeMobile) {
        loading=true
        apps=withContext(Dispatchers.IO) { discoverApps(context,includeMobile) }
        watching=DemoContinueWatchingProvider().load()
        loading=false
    }
    DisposableEffect(context,lifecycle) {
        val receiver=object: BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { refresh++ }
        }
        ContextCompat.registerReceiver(context,receiver,IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED); addDataScheme("package")
        },ContextCompat.RECEIVER_EXPORTED)
        val observer=LifecycleEventObserver { _,event -> if(event==Lifecycle.Event.ON_RESUME) refresh++ }
        lifecycle.addObserver(observer)
        onDispose { context.unregisterReceiver(receiver); lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(displayed.map { it.packageName }, loading, focusEpoch, showSettings) {
        if (!showSettings && dialog == null && actionApp == null && !loading) {
            val requested=restoreApp?.takeIf { it in appFocus }
            restoreApp=null
            if (requested != null) {
                appsState.scrollToItem(displayed.indexOfFirst { it.packageName==requested })
                withFrameNanos { }
                runCatching { appFocus[requested]?.requestFocus() }
            } else contentFocus()
        }
    }
    BackHandler(enabled = !showSettings) {
        when {
            dialog!=null || actionApp!=null -> dismissDialog()
            search.isNotEmpty() || section!=Section.HOME -> { search=""; section=Section.HOME; focusEpoch++ }
            else -> contentFocus()
        }
    }
    if (showSettings) {
        LauncherSettingsScreen(
            store = visualStore,
            apps = apps.map { LauncherSettingsApp(it.packageName, it.label, it.icon) },
            onBack = { showSettings = false; focusEpoch++ },
            originalWallpaper = { Wallpaper(null, it) }
            // Para comprobar versiones en tu servidor, añade:
            // , updateManifestUrl = "https://tu-dominio.com/launcher/version.json"
        )
        return
    }
    var sceneOrigin by remember { mutableStateOf(IntOffset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned {
        val p = it.positionInRoot()
        sceneOrigin = IntOffset(p.x.roundToInt(), p.y.roundToInt())
    }.onPreviewKeyEvent { event ->
        if(event.type==KeyEventType.KeyUp && event.nativeKeyEvent.keyCode==android.view.KeyEvent.KEYCODE_MENU) {
            actionApp=apps.find { it.packageName==lastApp }; restoreApp=lastApp
            if(actionApp==null) showSettings=true
            true
        } else false
    }) {
        val density=LocalDensity.current
        val scale=min(maxWidth.value/1280f,maxHeight.value/720f)
        fun d(value: Int)=(value*scale).dp
        fun df(value: Float)=(value*scale).dp
        val cardLayout = launcherCardLayout(visualSettings)
        val x0=(maxWidth-d(1280))/2
        val y0=(maxHeight-d(720))/2
        val scene=GlassScene(wallpaper,with(density){ maxWidth.roundToPx() },with(density){ maxHeight.roundToPx() },scale, origin=sceneOrigin)
        // Fuente elegida por el usuario: aplicada de forma global al launcher y su preview.
        val uiFontFamily: FontFamily = remember(visualSettings.font, visualSettings.importedFontPath) {
            visualSettings.font.toFontFamily(visualSettings.importedFontPath)
        }
        CompositionLocalProvider(
            LocalGlassScene provides scene,
            LocalLauncherVisualSettings provides visualSettings,
            androidx.compose.material3.LocalTextStyle provides
                androidx.compose.material3.LocalTextStyle.current.copy(fontFamily = uiFontFamily)
        ) {
            LauncherWallpaper(visualSettings, Modifier.fillMaxSize())
            SettingsGlassPanel(Modifier.offset(x0+d(30),y0+d(162)).size(d(76),d(396)),radius=df(visualSettings.cornerDp)) {
                Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.SpaceEvenly,horizontalAlignment=Alignment.CenterHorizontally) {
                    val icons=listOf(Icons.Rounded.Home,Icons.Rounded.Search,Icons.Rounded.Star,Icons.Rounded.SportsEsports,Icons.Rounded.Settings)
                    val labels=listOf("Inicio","Buscar","Favoritos","Categorías y juegos","Ajustes")
                    icons.forEachIndexed { i,icon ->
                        var focused by remember { mutableStateOf(false) }
                        val active=when(i) { 0->section==Section.HOME&&search.isBlank(); 2->section==Section.FAVORITES; 3->section==Section.GAMES; else->false }
                        Box(Modifier.size(d(54)).focusRequester(dockFocus[i])
                            .focusProperties { up=if(i==0) FocusRequester.Cancel else dockFocus[i-1]; down=if(i==4) FocusRequester.Cancel else dockFocus[i+1]; left=FocusRequester.Cancel }
                            .onFocusChanged { focused=it.isFocused }
                            .onPreviewKeyEvent {
                                if(it.type==KeyEventType.KeyDown && it.key==Key.DirectionRight) { contentFocus(); true } else false
                            }
                            .clip(CircleShape).background(if(focused) LocalLauncherVisualSettings.current.accent.color.copy(alpha=.20f) else if(active) Color.White.copy(alpha=.10f) else Color.Transparent)
                            .border(if(focused) 2.dp else 1.dp,if(focused) LocalLauncherVisualSettings.current.accent.color else Color.Transparent,CircleShape)
                            .semantics { contentDescription=labels[i]; role=Role.Button }
                            .clickable {
                                when(i) {
                                    0->{ section=Section.HOME; search=""; focusEpoch++ }
                                    1->dialog="search"
                                    2->{ section=Section.FAVORITES; search=""; focusEpoch++ }
                                    3->dialog="categories"
                                    4->{ dialog=null; actionApp=null; showSettings=true }
                                }
                            },contentAlignment=Alignment.Center) {
                            Icon(icon,null,tint=if(focused||active) LocalLauncherVisualSettings.current.accent.color else Color.White,modifier=Modifier.size(d(26)))
                        }
                    }
                }
            }
            SettingsGlassPanel(Modifier.offset(x0+d(138),y0+d(42)).size(d(640),d(104)),radius=df(visualSettings.cornerDp)) {
                Column(Modifier.padding(horizontal=d(28),vertical=d(20)),verticalArrangement=Arrangement.spacedBy(d(7))) {
                    val greeting=when(LocalTime.now().hour) { in 5..11->"Buenos días"; in 12..19->"Buenas tardes"; else->"Buenas noches" }
                    Text(if(name.isBlank()) greeting else "$greeting, $name",fontSize=(28*scale).sp,fontWeight=FontWeight.SemiBold,color=Color.White,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(subtitle,fontSize=(15*scale).sp,color=Muted,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            // Reloj y fecha arriba a la derecha.
            LauncherClock(
                scale = scale,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = d(34), top = d(42))
                    .width(d(240))
            )
            Text("Continuar viendo",Modifier.offset(x0+d(138),y0+df(cardLayout.watchTop-40f)),fontSize=(22*scale).sp,fontWeight=FontWeight.SemiBold,color=Color.White)
            Text("DEMOSTRACIÓN",Modifier.offset(x0+d(1025),y0+df(cardLayout.watchTop-34f)),fontSize=(11*scale).sp,color=Muted)
            LazyRow(Modifier.offset(x0+d(138),y0+df(cardLayout.watchTop)).size(d(1094),df(visualSettings.watchHeightDp+16f)),
                contentPadding=PaddingValues(d(8)),horizontalArrangement=Arrangement.spacedBy(df(visualSettings.watchSpacingDp))) {
                itemsIndexed(watching,key={_,item->item.id}) { index,item ->
                    WatchCard(item,scale,Modifier.size(d(346),df(visualSettings.watchHeightDp)).focusRequester(watchFocus[index])
                        .focusProperties {
                            left=if(index==0) dockFocus[0] else watchFocus[index-1]
                            right=if(index==watching.lastIndex) FocusRequester.Cancel else watchFocus[index+1]
                            up=FocusRequester.Cancel
                        }.onPreviewKeyEvent {
                            if(it.type==KeyEventType.KeyDown && it.key==Key.DirectionDown) {
                                scope.launch {
                                    val target=displayed.getOrNull(min(index,displayed.lastIndex))
                                    if(target!=null) {
                                        appsState.scrollToItem(min(index,displayed.lastIndex)); withFrameNanos { }
                                        runCatching { appFocus[target.packageName]?.requestFocus() }
                                    } else runCatching { dockFocus[0].requestFocus() }
                                }; true
                            } else false
                        }) {
                        if(!openWatchItem(context,item)) { message="Esta tarjeta es una demostración. Conecta un proveedor autorizado para abrir contenido real."; dialog="message" }
                    }
                }
            }
            val title=when { search.isNotBlank()->"Apps · $search"; section==Section.FAVORITES->"Apps · Favoritos"; section==Section.GAMES->"Apps · Juegos"; else->"Apps" }
            Text(title,Modifier.offset(x0+d(138),y0+df(cardLayout.appsTop-40f)).width(d(900)),fontSize=(22*scale).sp,fontWeight=FontWeight.SemiBold,color=Color.White,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text("${displayed.size} instaladas",Modifier.offset(x0+d(1090),y0+df(cardLayout.appsTop-34f)),fontSize=(12*scale).sp,color=Muted)
            LazyRow(Modifier.offset(x0+d(138),y0+df(cardLayout.appsTop)).size(d(1094),df(visualSettings.appHeightDp+16f)),state=appsState,
                contentPadding=PaddingValues(d(8)),horizontalArrangement=Arrangement.spacedBy(df(visualSettings.appSpacingDp))) {
                itemsIndexed(displayed,key={_,app->app.packageName}) { index,app ->
                    AppCard(app,app.packageName in favorites,scale,Modifier.size(d(130),df(visualSettings.appHeightDp)).focusRequester(appFocus.getValue(app.packageName))
                        .focusProperties {
                            if(index==0) left=dockFocus[0]
                            if(index==displayed.lastIndex) right=FocusRequester.Cancel
                            up=watchFocus.getOrNull(min(index,watchFocus.lastIndex)) ?: dockFocus[0]
                            down=FocusRequester.Cancel
                        },onFocused={ lastApp=app.packageName },onOpen={
                            restoreApp=app.packageName
                            if(!openApp(context,app)) notify("No se pudo abrir ${app.label}.")
                        },onActions={ restoreApp=app.packageName; actionApp=app })
                }
            }
            if(displayed.isEmpty()) Text(if(loading) "Cargando aplicaciones…" else "No hay apps en esta vista. Usa el menú para cambiar el filtro.",
                Modifier.offset(x0+d(152),y0+df(cardLayout.appsTop+48f)),fontSize=(17*scale).sp,color=Muted)
            if (cardLayout.appsTop + visualSettings.appHeightDp + 16f < 658f) Text("OK  Abrir    ·    Arriba  Continuar viendo    ·    Izquierda  Menú    ·    Mantén OK / Menú  Opciones",
                Modifier.offset(x0+d(138),y0+d(674)).width(d(1094)),fontSize=(13*scale).sp,color=Muted.copy(alpha=.85f),maxLines=1)
        }
    }
    if(dialog=="search") {
        var draft by remember { mutableStateOf(search) }
        val initial=remember { FocusRequester() }
        LaunchedEffect(Unit) { initial.requestFocus() }
        AlertDialog(onDismissRequest={ dismissDialog() },title={ Text("Buscar aplicaciones") },
            text={ OutlinedTextField(draft,{ draft=it.take(60) },singleLine=true,label={ Text("Nombre de la app") },modifier=Modifier.focusRequester(initial)) },
            confirmButton={ TvDialogButton("Buscar") { search=draft; section=Section.HOME; dismissDialog() } },
            dismissButton={ TvDialogButton("Cancelar") { dismissDialog() } })
    }
    if(dialog=="categories") {
        AlertDialog(onDismissRequest={ dismissDialog() },title={ Text("Categorías") },text={ Text("Juegos utiliza la categoría declarada por cada aplicación. Las apps sin esa categoría siguen disponibles en Todas.") },
            confirmButton={ TvDialogButton("Juegos",initial=true) { section=Section.GAMES; search=""; dismissDialog() } },
            dismissButton={ TvDialogButton("Todas las apps") { section=Section.HOME; search=""; dismissDialog() } })
    }
    if(dialog=="message") AlertDialog(onDismissRequest={ dismissDialog() },title={ Text("Continuar viendo") },text={ Text(message ?: "") },confirmButton={ TvDialogButton("Entendido",initial=true) { dismissDialog() } })
    actionApp?.let { app ->
        val pinned=app.packageName in favorites
        AlertDialog(onDismissRequest={ dismissDialog() },title={ Text(app.label) },text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                TvDialogButton(if(pinned) "Quitar de favoritos" else "Fijar en favoritos",initial=true) {
                    persistFavorites(if(pinned) favorites-app.packageName else favorites+app.packageName); dismissDialog()
                }
                if(pinned) {
                    TvDialogButton("Mover favorito a la izquierda",enabled=favorites.indexOf(app.packageName)>0) { persistFavorites(moveFavorite(favorites,app.packageName,-1)); dismissDialog() }
                    TvDialogButton("Mover favorito a la derecha",enabled=favorites.indexOf(app.packageName)<favorites.lastIndex) { persistFavorites(moveFavorite(favorites,app.packageName,1)); dismissDialog() }
                }
                TvDialogButton("Apariencia e íconos") {
                    dismissDialog(); showSettings=true
                }
                TvDialogButton("Información de la aplicación") {
                    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${app.packageName}"))) }.onFailure { notify("No se pueden abrir los detalles de esta app.") }
                    dismissDialog()
                }
            }
        },confirmButton={ TvDialogButton("Cerrar") { dismissDialog() } })
    }
}

@Composable
private fun AppCard(app: TvApp,pinned: Boolean,scale: Float,modifier: Modifier,
                    onFocused: ()->Unit,onOpen: ()->Unit,onActions: ()->Unit) {
    var focused by remember { mutableStateOf(false) }
    SettingsAppPanel(modifier.onFocusChanged { focused=it.isFocused; if(it.isFocused) onFocused() }
        .semantics { contentDescription="${app.label}${if(pinned) ", favorita" else ""}"; role=Role.Button }
        .combinedClickable(onClick=onOpen,onLongClick=onActions,onLongClickLabel="Opciones de aplicación"),focused=focused) {
        Column(Modifier.fillMaxSize().padding((13*scale).dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.SpaceBetween) {
            AsyncImage(LocalLauncherVisualSettings.current.customIcons[app.packageName] ?: app.icon,
                contentDescription=null,contentScale=androidx.compose.ui.layout.ContentScale.Fit,modifier=Modifier.size((67*scale).dp)
                    .clip(LocalLauncherVisualSettings.current.iconShape.shape())
                    .background(LocalLauncherVisualSettings.current.accent.color.copy(alpha=.15f)))
            Text(app.label,color=Color.White,fontSize=(13*scale).sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        if(pinned) Icon(Icons.Rounded.Star,null,tint=LocalLauncherVisualSettings.current.accent.color,modifier=Modifier.align(Alignment.TopEnd).padding((9*scale).dp).size((15*scale).dp))
    }
}

@Composable
private fun WatchCard(item: WatchItem,scale: Float,modifier: Modifier,onOpen: ()->Unit) {
    var focused by remember { mutableStateOf(false) }
    val accent=Color(item.accent)
    SettingsGlassPanel(modifier.onFocusChanged { focused=it.isFocused }.semantics { role=Role.Button }
        .clickable(onClick=onOpen),radius=(LocalLauncherVisualSettings.current.cornerDp * scale).dp,focused=focused) {
        Row(Modifier.fillMaxSize().padding((14*scale).dp),horizontalArrangement=Arrangement.spacedBy((16*scale).dp)) {
            Box(Modifier.width((100*scale).dp).fillMaxHeight().clip(RoundedCornerShape((17*scale).dp))
                .background(Brush.linearGradient(listOf(accent.copy(alpha=.75f),Color(0xFF172C44)))),contentAlignment=Alignment.Center) {
                Icon(Icons.Rounded.PlayCircle,null,tint=Color.White.copy(alpha=.9f),modifier=Modifier.size((38*scale).dp))
            }
            Column(Modifier.weight(1f).fillMaxHeight(),verticalArrangement=Arrangement.SpaceBetween) {
                Column(verticalArrangement=Arrangement.spacedBy((5*scale).dp)) {
                    Text(item.title,color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=(18*scale).sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(item.subtitle,color=Muted,fontSize=(12*scale).sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(item.platform,color=accent,fontSize=(11*scale).sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                LinearProgressIndicator(progress={ item.progress.coerceIn(0f,1f) },modifier=Modifier.fillMaxWidth().height((4*scale).dp).clip(CircleShape),color=accent,trackColor=Color.White.copy(alpha=.14f))
            }
        }
    }
}

@Composable
private fun TvDialogButton(label: String,initial: Boolean=false,enabled: Boolean=true,onClick: ()->Unit) {
    var focused by remember { mutableStateOf(false) }
    val requester=remember { FocusRequester() }
    LaunchedEffect(Unit) { if(initial&&enabled) requester.requestFocus() }
    Button(onClick,enabled=enabled,modifier=Modifier.focusRequester(requester).onFocusChanged { focused=it.isFocused }
        .border(if(focused) 2.dp else 0.dp,if(focused) LocalLauncherVisualSettings.current.accent.color else Color.Transparent,RoundedCornerShape(24.dp))) { Text(label) }
}
