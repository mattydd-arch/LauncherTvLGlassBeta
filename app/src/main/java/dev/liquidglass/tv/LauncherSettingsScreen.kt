@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class
)
package dev.liquidglass.tv

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ─────────────────────────────────────────────────────────────────────────────
// Enums y modelos compartidos.
// ─────────────────────────────────────────────────────────────────────────────
enum class LauncherAccent(val title: String, val color: Color) {
    GREEN("Verde", Color(0xFFA5D6A7)),
    AMBER("Ámbar cálido", Color(0xFFFFCC80)),
    CYAN("Azul / cian", Color(0xFF80DEEA)),
    LAVENDER("Lavanda", Color(0xFFCEB9FF))
}

enum class LauncherTheme(val title: String) {
    DARK("Oscuro (negro)"),
    LIGHT("Claro (blanco)")
}

enum class LauncherBackground(val title: String) {
    ORIGINAL("Original del launcher"), FOREST("Bosque"), SUNSET("Atardecer"),
    OCEAN("Océano"), NIGHT("Noche lavanda"), CUSTOM("Imagen propia")
}

enum class LauncherIconShape(val title: String) {
    ROUNDED("Rectangular redondeada"), CIRCLE("Ovalada"), SQUARE("Rectangular sin redondeo");
    fun shape(): Shape = when (this) {
        ROUNDED -> RoundedCornerShape(24)
        CIRCLE -> RoundedCornerShape(50)
        SQUARE -> RoundedCornerShape(0.dp)
    }
}

/** Misma forma en el launcher y la vista previa; nunca recorta un icono interno. */
internal fun launcherAppCardShape(settings: LauncherVisualSettings, scale: Float): Shape = when (settings.iconShape) {
    LauncherIconShape.ROUNDED -> RoundedCornerShape((settings.cornerDp * scale).dp)
    LauncherIconShape.CIRCLE -> RoundedCornerShape(50)
    LauncherIconShape.SQUARE -> RoundedCornerShape(0.dp)
}

/** Busca primero el banner de la actividad Leanback y después el de la aplicación. */
private fun loadLauncherTvBanner(context: Context, packageName: String): Any? {
    val pm = context.packageManager
    val leanback = runCatching { pm.getLeanbackLaunchIntentForPackage(packageName) }.getOrNull()
    val activityBanner = leanback?.let { intent ->
        runCatching {
            pm.resolveActivity(intent, 0)?.activityInfo?.loadBanner(pm)
        }.getOrNull()
    }
    return activityBanner ?: runCatching { pm.getApplicationBanner(packageName) }.getOrNull()
}

/** Un único artwork completo, sin fondo ni recuadro alrededor del icono. */
@Composable
internal fun LauncherAppCover(
    packageName: String,
    fallbackIcon: Any?,
    customIcon: String?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val banner by produceState<Any?>(initialValue = null, key1 = context, key2 = packageName) {
        value = withContext(Dispatchers.IO) { loadLauncherTvBanner(context, packageName) }
    }
    val artwork = banner ?: customIcon ?: fallbackIcon
    var failed by remember(artwork) { mutableStateOf(false) }
    AsyncImage(
        model = if (failed) fallbackIcon else artwork,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier,
        onError = { failed = true }
    )
}

enum class LauncherFont(val title: String) {
    DEFAULT("Predeterminada del sistema"),
    SANS_SERIF("Sans Serif"),
    SERIF("Serif"),
    MONOSPACE("Monoespaciada"),
    CURSIVE("Cursiva"),
    DISPLAY("Display (res/font/launcher_display)"),
    IMPORTED("Importada del dispositivo")
}

/** Orientación de las tarjetas de "Continuar viendo". La fila siempre es horizontal. */
enum class WatchLayout(val title: String) {
    HORIZONTAL("Horizontal"),
    VERTICAL("Vertical")
}

fun LauncherFont.toFontFamily(importedPath: String?): FontFamily = when (this) {
    LauncherFont.DEFAULT -> FontFamily.Default
    LauncherFont.SANS_SERIF -> FontFamily.SansSerif
    LauncherFont.SERIF -> FontFamily.Serif
    LauncherFont.MONOSPACE -> FontFamily.Monospace
    LauncherFont.CURSIVE -> FontFamily.Cursive
    LauncherFont.DISPLAY -> resFontFamily("launcher_display")
    LauncherFont.IMPORTED -> {
        val path = importedPath?.takeIf { it.isNotBlank() }
        if (path == null) FontFamily.Default
        else runCatching {
            val file = File(path)
            if (file.exists() && file.length() > 0L) FontFamily(Font(file)) else FontFamily.Default
        }.getOrDefault(FontFamily.Default)
    }
}

private fun resFontFamily(name: String): FontFamily = runCatching {
    val rFont = Class.forName("dev.liquidglass.tv.R\$font")
    val field = rFont.getDeclaredField(name)
    val id = field.getInt(null)
    if (id != 0) FontFamily(Font(id)) else FontFamily.Default
}.getOrDefault(FontFamily.Default)

data class LauncherVisualSettings(
    val accent: LauncherAccent = LauncherAccent.CYAN,
    val background: LauncherBackground = LauncherBackground.ORIGINAL,
    val wallpaperUri: String? = null,
    val transparency: Float = .65f,
    val borderDp: Float = 1f,
    val cornerDp: Float = 27f,
    val animations: Boolean = true,
    val includeMobile: Boolean = false,
    val iconShape: LauncherIconShape = LauncherIconShape.ROUNDED,
    val customIcons: Map<String, String> = emptyMap(),
    val bottomFade: Float = .65f,
    val blurDp: Float = 18f,
    // Apariencia global del launcher (incluido el cristal) y de los ajustes.
    val theme: LauncherTheme = LauncherTheme.DARK,
    // Tipografía compartida por launcher + preview + ajustes.
    val font: LauncherFont = LauncherFont.DEFAULT,
    val importedFontPath: String? = null,
    // Medidas del lienzo 1280x720.
    val appHeightDp: Float = 130f,
    val appOffsetYDp: Float = 0f,
    val appSpacingDp: Float = 18f,
    val watchHeightDp: Float = 152f,
    val watchOffsetYDp: Float = 0f,
    val watchSpacingDp: Float = 18f,
    val watchLayout: WatchLayout = WatchLayout.HORIZONTAL,
    val rowsGapDp: Float = 42f
)

internal data class LauncherCardLayout(val watchTop: Float, val appsTop: Float)

internal fun launcherCardLayout(s: LauncherVisualSettings): LauncherCardLayout {
    val watchTop = 224f + s.watchOffsetYDp
    // Si las tarjetas son verticales, la fila es más alta y empuja las apps.
    val effectiveWatchHeight = if (s.watchLayout == WatchLayout.VERTICAL) 280f else s.watchHeightDp
    val automaticAppsTop = watchTop + effectiveWatchHeight + 16f + s.rowsGapDp + 40f
    val appsTop = min(
        max(automaticAppsTop + s.appOffsetYDp, watchTop + effectiveWatchHeight + 72f),
        688f - s.appHeightDp - 34f
    )
    return LauncherCardLayout(watchTop, appsTop)
}

data class LauncherSettingsApp(val packageName: String, val label: String, val icon: Any?)

class LauncherSettingsStore(
    context: Context,
    legacyMobile: Boolean = false,
    legacyWallpaper: String? = null
) {
    private val preferences = context.applicationContext.getSharedPreferences("launcher_visual_settings", Context.MODE_PRIVATE)
    init {
        if (!preferences.contains("schema")) {
            preferences.edit().putInt("schema", 3).putBoolean("mobile", legacyMobile)
                .putString("wallpaper", legacyWallpaper)
                .putString("background", if (legacyWallpaper == null) "ORIGINAL" else "CUSTOM").apply()
        }
    }
    private inline fun <reified T : Enum<T>> enum(key: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == preferences.getString(key, default.name) } ?: default

    fun read(): LauncherVisualSettings {
        val icons = runCatching {
            val json = JSONObject(preferences.getString("icons", "{}") ?: "{}")
            buildMap<String, String> {
                json.keys().forEach { key ->
                    json.optString(key).takeIf { it.isNotBlank() }?.let { put(key, it) }
                }
            }
        }.getOrDefault(emptyMap())
        return LauncherVisualSettings(
            accent = enum("accent", LauncherAccent.CYAN),
            background = enum("background", LauncherBackground.ORIGINAL),
            wallpaperUri = preferences.getString("wallpaper", null),
            transparency = preferences.getFloat("transparency", .65f).coerceIn(0f, 1f),
            borderDp = preferences.getFloat("border", 1f).coerceIn(0f, 3f),
            cornerDp = preferences.getFloat("corner", 27f).coerceIn(0f, 48f),
            animations = preferences.getBoolean("animations", true),
            includeMobile = preferences.getBoolean("mobile", false),
            iconShape = enum("shape", LauncherIconShape.ROUNDED),
            customIcons = icons,
            bottomFade = preferences.getFloat("bottom_fade", .65f).coerceIn(0f, 1f),
            blurDp = preferences.getFloat("blur", 18f).coerceIn(0f, 40f),
            theme = enum("theme", LauncherTheme.DARK),
            font = enum("font", LauncherFont.DEFAULT),
            importedFontPath = preferences.getString("imported_font_path", null),
            appHeightDp = preferences.getFloat("app_height", 130f).coerceIn(110f, 160f),
            appOffsetYDp = preferences.getFloat("app_offset_y", 0f).coerceIn(-24f, 24f),
            appSpacingDp = preferences.getFloat("app_spacing", 18f).coerceIn(8f, 40f),
            watchHeightDp = preferences.getFloat("watch_height", 152f).coerceIn(120f, 184f),
            watchOffsetYDp = preferences.getFloat("watch_offset_y", 0f).coerceIn(-24f, 24f),
            watchSpacingDp = preferences.getFloat("watch_spacing", 18f).coerceIn(8f, 40f),
            watchLayout = enum("watch_layout", WatchLayout.HORIZONTAL),
            rowsGapDp = preferences.getFloat("rows_gap", 42f).coerceIn(16f, 48f)
        )
    }

    fun write(s: LauncherVisualSettings) {
        preferences.edit()
            .putString("accent", s.accent.name)
            .putString("background", s.background.name)
            .putString("wallpaper", s.wallpaperUri)
            .putFloat("transparency", s.transparency.coerceIn(0f, 1f))
            .putFloat("border", s.borderDp.coerceIn(0f, 3f))
            .putFloat("corner", s.cornerDp.coerceIn(0f, 48f))
            .putBoolean("animations", s.animations)
            .putBoolean("mobile", s.includeMobile)
            .putString("shape", s.iconShape.name)
            .putString("icons", JSONObject(s.customIcons).toString())
            .putFloat("bottom_fade", s.bottomFade.coerceIn(0f, 1f))
            .putFloat("blur", s.blurDp.coerceIn(0f, 40f))
            .putString("theme", s.theme.name)
            .putString("font", s.font.name)
            .putString("imported_font_path", s.importedFontPath)
            .putFloat("app_height", s.appHeightDp.coerceIn(110f, 160f))
            .putFloat("app_offset_y", s.appOffsetYDp.coerceIn(-24f, 24f))
            .putFloat("app_spacing", s.appSpacingDp.coerceIn(8f, 40f))
            .putFloat("watch_height", s.watchHeightDp.coerceIn(120f, 184f))
            .putFloat("watch_offset_y", s.watchOffsetYDp.coerceIn(-24f, 24f))
            .putFloat("watch_spacing", s.watchSpacingDp.coerceIn(8f, 40f))
            .putString("watch_layout", s.watchLayout.name)
            .putFloat("rows_gap", s.rowsGapDp.coerceIn(16f, 48f))
            .apply()
    }

    fun listen(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        preferences.registerOnSharedPreferenceChangeListener(listener)
    fun unlisten(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
}

@Composable
fun rememberLauncherVisualSettings(store: LauncherSettingsStore): State<LauncherVisualSettings> {
    val state = remember(store) { mutableStateOf(store.read()) }
    DisposableEffect(store) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> state.value = store.read() }
        store.listen(listener)
        state.value = store.read()
        onDispose { store.unlisten(listener) }
    }
    return state
}

val LocalLauncherVisualSettings = staticCompositionLocalOf { LauncherVisualSettings() }

@Composable
fun SettingsGlassPanel(
    modifier: Modifier = Modifier,
    radius: Dp = (LocalLauncherVisualSettings.current.cornerDp * LocalGlassScene.current.scale).dp,
    focused: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val s = LocalLauncherVisualSettings.current
    val focusScale by animateFloatAsState(
        if (focused) 1.035f else 1f,
        animationSpec = tween(if (s.animations) 140 else 0), label = "glassFocus"
    )
    GlassPanel(
        modifier.graphicsLayer { scaleX = focusScale; scaleY = focusScale },
        radius = radius, focused = focused, content = content
    )
}

/** Tarjeta sólida simple para la lista de apps en ajustes (no usa cristal). */
@Composable
fun SettingsAppPanel(
    modifier: Modifier = Modifier,
    focused: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val s = LocalLauncherVisualSettings.current
    val sceneScale = LocalGlassScene.current.scale
    val focusScale by animateFloatAsState(
        if (focused) 1.035f else 1f,
        animationSpec = tween(if (s.animations) 140 else 0), label = "appFocus"
    )
    val shape = RoundedCornerShape((s.cornerDp.coerceAtMost(14f) * sceneScale).dp)
    Box(
        modifier.graphicsLayer { scaleX = focusScale; scaleY = focusScale }.clip(shape)
            .background(if (focused) Color(0xFF263749) else Color(0xFF17212B))
            .then(
                if (focused || s.borderDp > 0f) Modifier.border(
                    (if (focused) max(2f, s.borderDp) else s.borderDp).times(sceneScale).dp,
                    if (focused) s.accent.color else Color.White.copy(alpha = .18f), shape
                ) else Modifier
            ),
        content = content
    )
}

@Composable
fun SettingsWallpaper(settings: LauncherVisualSettings, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colors = when (settings.background) {
        LauncherBackground.FOREST -> listOf(Color(0xFF193C32), Color(0xFF071D1C), Color(0xFF305147))
        LauncherBackground.SUNSET -> listOf(Color(0xFF643A24), Color(0xFF251B28), Color(0xFFAD7244))
        LauncherBackground.OCEAN -> listOf(Color(0xFF103B55), Color(0xFF081B30), Color(0xFF236475))
        LauncherBackground.NIGHT -> listOf(Color(0xFF3D305E), Color(0xFF15162C), Color(0xFF685287))
        else -> listOf(Color(0xFF132F43), Color(0xFF0A1220), Color(0xFF294B59))
    }
    Box(modifier.background(Brush.linearGradient(colors))) {
        if (settings.background == LauncherBackground.CUSTOM && settings.wallpaperUri != null) {
            AsyncImage(
                ImageRequest.Builder(context).data(settings.wallpaperUri).size(1920, 1080).build(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        }
    }
}

private fun Typography.withFontFamily(fontFamily: FontFamily): Typography = Typography(
    displayLarge = displayLarge.copy(fontFamily = fontFamily),
    displayMedium = displayMedium.copy(fontFamily = fontFamily),
    displaySmall = displaySmall.copy(fontFamily = fontFamily),
    headlineLarge = headlineLarge.copy(fontFamily = fontFamily),
    headlineMedium = headlineMedium.copy(fontFamily = fontFamily),
    headlineSmall = headlineSmall.copy(fontFamily = fontFamily),
    titleLarge = titleLarge.copy(fontFamily = fontFamily),
    titleMedium = titleMedium.copy(fontFamily = fontFamily),
    titleSmall = titleSmall.copy(fontFamily = fontFamily),
    bodyLarge = bodyLarge.copy(fontFamily = fontFamily),
    bodyMedium = bodyMedium.copy(fontFamily = fontFamily),
    bodySmall = bodySmall.copy(fontFamily = fontFamily),
    labelLarge = labelLarge.copy(fontFamily = fontFamily),
    labelMedium = labelMedium.copy(fontFamily = fontFamily),
    labelSmall = labelSmall.copy(fontFamily = fontFamily)
)

@Composable
fun LauncherSettingsScreen(
    store: LauncherSettingsStore,
    apps: List<LauncherSettingsApp>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    updateManifestUrl: String? = null,
    originalWallpaper: @Composable (Modifier) -> Unit = { Wallpaper(null, it) }
) {
    val context = LocalContext.current
    val settings by rememberLauncherVisualSettings(store)
    val scope = rememberCoroutineScope()
    var resetConfirmation by rememberSaveable { mutableStateOf(false) }
    var selectedPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingIconPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var status by rememberSaveable { mutableStateOf("No se ha comprobado") }
    var checking by remember { mutableStateOf(false) }
    var availableUrl by rememberSaveable { mutableStateOf<String?>(null) }
    val orderedApps = remember(apps) { apps.sortedBy { it.label.lowercase(Locale.ROOT) } }
    val selectedApp = orderedApps.firstOrNull { it.packageName == selectedPackage } ?: orderedApps.firstOrNull()
    val firstFocus = remember { FocusRequester() }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    fun update(value: LauncherVisualSettings) = store.write(value)
    fun releaseUnused(old: LauncherVisualSettings, new: LauncherVisualSettings) {
        val retained = new.customIcons.values.toSet() + listOfNotNull(new.wallpaperUri)
        (old.customIcons.values.toSet() + listOfNotNull(old.wallpaperUri)).minus(retained).forEach { value ->
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(value), Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
    }
    fun save(value: LauncherVisualSettings) {
        val old = store.read(); update(value); releaseUnused(old, value)
    }
    fun launchIntent(intent: Intent) {
        runCatching { context.startActivity(intent) }
            .onFailure { toast("No hay una aplicación compatible para abrir esta opción.") }
    }

    val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onSuccess { save(store.read().copy(background = LauncherBackground.CUSTOM, wallpaperUri = uri.toString())) }
                .onFailure { toast("No se pudo conservar el acceso a la imagen. Elige un proveedor de documentos compatible.") }
        }
    }
    val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pkg = pendingIconPackage
        pendingIconPackage = null
        if (uri != null && pkg != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onSuccess {
                    val latest = store.read()
                    save(latest.copy(customIcons = latest.customIcons + (pkg to uri.toString())))
                }
                .onFailure { toast("No se pudo conservar el acceso al ícono.") }
        }
    }
    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val displayName = queryDisplayName(context, uri) ?: ""
                val lower = displayName.lowercase(Locale.ROOT)
                if (!lower.endsWith(".ttf") && !lower.endsWith(".otf")) {
                    toast("Formato no compatible: se requiere .ttf o .otf")
                    return@runCatching
                }
                val ext = lower.substringAfterLast('.', "ttf")
                val target = File(context.filesDir, "custom_launcher_font.$ext")
                store.read().importedFontPath?.let { old -> runCatching { File(old).delete() } }
                context.contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                if (!target.exists() || target.length() == 0L) {
                    toast("La fuente no se pudo leer o está vacía.")
                    return@runCatching
                }
                save(store.read().copy(font = LauncherFont.IMPORTED, importedFontPath = target.absolutePath))
                toast("Fuente importada: $displayName")
            }.onFailure { toast("No se pudo importar la fuente: ${it.message ?: "error desconocido"}") }
        }
    }
    val version = remember(context) { installedLauncherVersion(context) }
    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) { firstFocus.requestFocus() }

    val uiFontFamily = remember(settings.font, settings.importedFontPath) {
        settings.font.toFontFamily(settings.importedFontPath)
    }

    val scheme = if (settings.theme == LauncherTheme.DARK) {
        darkColorScheme(
            primary = settings.accent.color, secondary = settings.accent.color,
            onPrimary = Color(0xFF14201D),
            background = Color(0xFF101318), surface = Color(0xFF1A1F26),
            onSurface = Color(0xFFE6E9EF), onSurfaceVariant = Color(0xFFBCC4CF),
            outline = Color(0xFF46505E)
        )
    } else {
        lightColorScheme(
            primary = settings.accent.color, secondary = settings.accent.color,
            onPrimary = Color(0xFF14201D),
            background = Color(0xFFF5F7FA), surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF1A1F26), onSurfaceVariant = Color(0xFF4F5965),
            outline = Color(0xFFBAC3CF)
        )
    }
    val typography = remember(uiFontFamily) { Typography().withFontFamily(uiFontFamily) }

    MaterialTheme(colorScheme = scheme, typography = typography) {
        CompositionLocalProvider(LocalLauncherVisualSettings provides settings) {
            Surface(modifier.fillMaxSize(), color = scheme.background) {
                Row(Modifier.fillMaxSize().padding(24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.weight(1.25f).fillMaxHeight()) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            SettingsAction(
                                Icons.Rounded.ArrowBack, "Volver",
                                "Los cambios se guardan automáticamente",
                                Modifier.weight(1f).focusRequester(firstFocus), onClick = onBack
                            )
                        }
                        Spacer(Modifier.height(18.dp))
                        Column(
                            Modifier.weight(1f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(24.dp)
                        ) {

                            SettingsGroup("1. Apariencia de la interfaz") {
                                SettingsAction(
                                    Icons.Rounded.DarkMode, "Modo de interfaz",
                                    if (settings.theme == LauncherTheme.DARK)
                                        "Oscuro · cristal oscuro también en el launcher"
                                    else "Claro · cristal blanco translúcido también en el launcher"
                                ) { /* control justo debajo */ }
                                ThemeCirclePicker(settings.theme) { update(settings.copy(theme = it)) }
                            }

                            SettingsGroup("2. Color de acento (Material You)") {
                                Text(
                                    "Elige el color de acento con el control remoto. Se aplica al launcher y a los ajustes.",
                                    Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant
                                )
                                AccentCirclePicker(settings.accent) { update(settings.copy(accent = it)) }
                            }

                            SettingsGroup("3. Fondo y cristal") {
                                CycleSetting(
                                    Icons.Rounded.Wallpaper, "Fondo integrado", settings.background.title,
                                    LauncherBackground.entries.filter { it != LauncherBackground.CUSTOM },
                                    settings.background
                                ) { update(settings.copy(background = it)) }
                                SettingsAction(
                                    Icons.Rounded.Image, "Elegir imagen propia",
                                    "Desde el dispositivo · acceso persistente"
                                ) {
                                    runCatching { wallpaperPicker.launch(arrayOf("image/*")) }
                                        .onFailure { toast("Este TV no tiene selector de documentos. Instala uno compatible con Storage Access Framework.") }
                                }
                                if (settings.wallpaperUri != null) SettingsAction(
                                    Icons.Rounded.Image, "Usar imagen guardada",
                                    "Volver al último fondo propio"
                                ) {
                                    update(settings.copy(background = LauncherBackground.CUSTOM))
                                }
                                BarStepSetting(
                                    Icons.Rounded.Opacity, "Oscurecimiento inferior",
                                    "${(settings.bottomFade * 100).roundToInt()} %",
                                    settings.bottomFade, 0f, 1f, .05f
                                ) { update(settings.copy(bottomFade = it)) }
                                BarStepSetting(
                                    Icons.Rounded.Opacity, "Desenfoque del cristal",
                                    "${settings.blurDp.roundToInt()} dp",
                                    settings.blurDp, 0f, 40f, 2f
                                ) { update(settings.copy(blurDp = it)) }
                                Text(
                                    if (Build.VERSION.SDK_INT >= 31)
                                        "El desenfoque afecta solo al fondo del cristal, nunca a íconos o texto."
                                    else
                                        "API ${Build.VERSION.SDK_INT}: el cristal usa capas de degradado para simular el desenfoque (el nativo requiere Android 12 / API 31).",
                                    Modifier.padding(horizontal = 12.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant
                                )
                                BarStepSetting(
                                    Icons.Rounded.Opacity, "Transparencia del cristal",
                                    "${(settings.transparency * 100).toInt()} %",
                                    settings.transparency, 0f, 1f, .05f
                                ) { update(settings.copy(transparency = it)) }
                                BarStepSetting(
                                    Icons.Rounded.BorderStyle, "Grosor de borde",
                                    String.format(Locale.ROOT, "%.2f dp", settings.borderDp),
                                    settings.borderDp, 0f, 3f, .25f
                                ) { update(settings.copy(borderDp = it)) }
                                BarStepSetting(
                                    Icons.Rounded.RoundedCorner, "Redondeo de esquinas",
                                    "${settings.cornerDp.toInt()} dp",
                                    settings.cornerDp, 0f, 48f, 2f
                                ) { update(settings.copy(cornerDp = it)) }
                                ToggleSetting(
                                    Icons.Rounded.Animation, "Animaciones",
                                    "Transición del foco en tarjetas",
                                    settings.animations
                                ) { update(settings.copy(animations = it)) }
                            }

                            SettingsGroup("4. Tipografía") {
                                Text(
                                    "Selecciona la fuente del launcher y de la vista previa. La opción Display usa " +
                                        "app/src/main/res/font/launcher_display.ttf (o .otf); si no existe, se usa la predeterminada.",
                                    Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant
                                )
                                LauncherFont.entries.forEach { font ->
                                    val isSelected = settings.font == font
                                    val enabled = (font != LauncherFont.IMPORTED) || (settings.importedFontPath != null)
                                    val trailing: (@Composable () -> Unit)? = if (isSelected) {
                                        { Icon(Icons.Rounded.CheckCircle, null, tint = scheme.primary) }
                                    } else null
                                    SettingsAction(
                                        icon = Icons.Rounded.TextFormat,
                                        title = font.title,
                                        subtitle = when {
                                            !enabled -> "Sin fuente importada todavía"
                                            isSelected -> "En uso"
                                            else -> "Pulsa OK para elegir"
                                        },
                                        enabled = enabled,
                                        trailing = trailing
                                    ) { update(settings.copy(font = font)) }
                                }
                                SettingsAction(
                                    Icons.Rounded.Upload, "Importar fuente .ttf / .otf",
                                    "Copia el archivo al almacenamiento interno del launcher"
                                ) {
                                    runCatching { fontPicker.launch(arrayOf("*/*")) }
                                        .onFailure { toast("No hay selector de documentos compatible en este TV.") }
                                }
                                if (settings.importedFontPath != null) {
                                    SettingsAction(
                                        Icons.Rounded.Delete, "Eliminar fuente importada",
                                        "Borra el archivo y vuelve a la predeterminada"
                                    ) {
                                        settings.importedFontPath?.let { path -> runCatching { File(path).delete() } }
                                        update(settings.copy(
                                            font = if (settings.font == LauncherFont.IMPORTED) LauncherFont.DEFAULT else settings.font,
                                            importedFontPath = null
                                        ))
                                    }
                                }
                            }

                            SettingsGroup("5. Aplicaciones e íconos") {
                                BarStepSetting(
                                    Icons.Rounded.Apps, "Altura de tarjetas de apps",
                                    "${settings.appHeightDp.roundToInt()} dp",
                                    settings.appHeightDp, 110f, 160f, 4f
                                ) { update(settings.copy(appHeightDp = it)) }
                                BarStepSetting(
                                    Icons.Rounded.Apps, "Posición vertical de apps",
                                    "${settings.appOffsetYDp.roundToInt()} dp respecto a la posición automática",
                                    settings.appOffsetYDp, -24f, 24f, 4f
                                ) { update(settings.copy(appOffsetYDp = it)) }
                                BarStepSetting(
                                    Icons.Rounded.Apps, "Separación horizontal de apps",
                                    "${settings.appSpacingDp.roundToInt()} dp",
                                    settings.appSpacingDp, 8f, 40f, 2f
                                ) { update(settings.copy(appSpacingDp = it)) }
                                ToggleSetting(
                                    Icons.Rounded.Apps, "Incluir apps móviles",
                                    "Algunas requieren ratón o no admiten mando",
                                    settings.includeMobile
                                ) { update(settings.copy(includeMobile = it)) }
                                CycleSetting(
                                    Icons.Rounded.Category, "Forma de las tarjetas", settings.iconShape.title,
                                    LauncherIconShape.entries.toList(), settings.iconShape
                                ) { update(settings.copy(iconShape = it)) }
                                SettingsControl(
                                    Icons.Rounded.Apps, "Aplicación a personalizar",
                                    selectedApp?.label ?: "No hay aplicaciones",
                                    onPrevious = {
                                        if (orderedApps.isNotEmpty()) selectedPackage =
                                            orderedApps[Math.floorMod(orderedApps.indexOf(selectedApp) - 1, orderedApps.size)].packageName
                                    },
                                    onNext = {
                                        if (orderedApps.isNotEmpty()) selectedPackage =
                                            orderedApps[(orderedApps.indexOf(selectedApp) + 1) % orderedApps.size].packageName
                                    },
                                    enabled = orderedApps.isNotEmpty()
                                )
                                SettingsAction(
                                    Icons.Rounded.Edit, "Asignar ícono personalizado",
                                    "Se usa solo si no hay banner de TV. " + (selectedApp?.label ?: "Selecciona una aplicación"),
                                    enabled = selectedApp != null
                                ) {
                                    pendingIconPackage = selectedApp?.packageName
                                    runCatching { iconPicker.launch(arrayOf("image/*")) }.onFailure {
                                        pendingIconPackage = null; toast("No hay selector de documentos compatible en este TV.")
                                    }
                                }
                                SettingsAction(
                                    Icons.Rounded.Restore, "Restablecer ícono original",
                                    "Solo cambia el respaldo de la aplicación seleccionada; conserva su banner de TV",
                                    enabled = selectedApp?.packageName in settings.customIcons.keys
                                ) {
                                    selectedApp?.let { save(settings.copy(customIcons = settings.customIcons - it.packageName)) }
                                }
                            }

                            SettingsGroup("6. Continuar viendo") {
                                Text(
                                    "La fila siempre es horizontal. La opción Horizontal usa la miniatura 16:9; la Vertical usa el poster 2:3. Los datos reales provienen de TvContractCompat.WatchNextPrograms. Si el sistema no comparte programas con este launcher, se muestra un estado vacío. Los ejemplos de esta vista previa no son contenido reproducible.",
                                    Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant
                                )
                                CycleSetting(
                                    Icons.Rounded.ViewAgenda, "Orientación de tarjeta",
                                    settings.watchLayout.title,
                                    WatchLayout.entries.toList(), settings.watchLayout
                                ) { update(settings.copy(watchLayout = it)) }
                                BarStepSetting(
                                    Icons.Rounded.PlayCircle, "Altura de Continuar viendo (horizontal)",
                                    "${settings.watchHeightDp.roundToInt()} dp",
                                    settings.watchHeightDp, 120f, 184f, 4f
                                ) { update(settings.copy(watchHeightDp = it)) }
                                BarStepSetting(
                                    Icons.Rounded.PlayCircle, "Posición vertical de Continuar viendo",
                                    "${settings.watchOffsetYDp.roundToInt()} dp",
                                    settings.watchOffsetYDp, -24f, 24f, 4f
                                ) { update(settings.copy(watchOffsetYDp = it)) }
                                BarStepSetting(
                                    Icons.Rounded.PlayCircle, "Separación horizontal de Continuar viendo",
                                    "${settings.watchSpacingDp.roundToInt()} dp",
                                    settings.watchSpacingDp, 8f, 40f, 2f
                                ) { update(settings.copy(watchSpacingDp = it)) }
                                BarStepSetting(
                                    Icons.Rounded.Apps, "Separación vertical entre filas",
                                    "${settings.rowsGapDp.roundToInt()} dp",
                                    settings.rowsGapDp, 16f, 48f, 2f
                                ) { update(settings.copy(rowsGapDp = it)) }
                                Text(
                                    "Las filas evitan solaparse automáticamente. Tarjetas de apps sin desenfoque (superficie sólida); Continuar viendo y barra lateral con cristal.",
                                    Modifier.padding(horizontal = 12.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant
                                )
                            }

                            SettingsGroup("7. Sistema, launcher y actualizaciones") {
                                Text(
                                    "Las siguientes acciones abren pantallas del sistema. Son seguras: no desinstalan nada por sí solas.",
                                    Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant
                                )
                                SettingsAction(
                                    Icons.Rounded.Home, "Cambiar launcher / Volver al inicio anterior",
                                    "Abre la selección de launcher predeterminado (ACTION_HOME_SETTINGS)"
                                ) {
                                    runCatching { context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
                                        .onFailure {
                                            runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                                                .onFailure { toast("Este dispositivo no permite abrir la configuración del launcher.") }
                                        }
                                }
                                SettingsAction(
                                    Icons.Rounded.Settings, "Ajustes de la aplicación / Desactivar",
                                    "Abre la ficha de esta app en el sistema (ACTION_APPLICATION_DETAILS_SETTINGS)"
                                ) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.parse("package:${context.packageName}"))
                                        )
                                    }.onFailure { toast("No se pudo abrir la configuración de la app.") }
                                }
                                SettingsAction(
                                    Icons.Rounded.Restore, "Restablecer configuración",
                                    "Restablece apariencia, filtros e íconos; conserva favoritos"
                                ) { resetConfirmation = true }
                                Text(
                                    "Versión instalada: ${version.first} (${version.second})",
                                    Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = scheme.onSurface
                                )
                                SettingsAction(
                                    Icons.Rounded.SystemUpdate,
                                    if (checking) "Comprobando…" else "Comprobar actualizaciones",
                                    status, enabled = !checking
                                ) {
                                    if (updateManifestUrl == null) {
                                        status = "Sin servidor configurado. Consulta la ficha de la tienda."
                                    } else {
                                        checking = true; availableUrl = null
                                        scope.launch {
                                            try {
                                                val result = withContext(Dispatchers.IO) {
                                                    fetchLauncherUpdate(updateManifestUrl, version.second)
                                                }
                                                status = result.first; availableUrl = result.second
                                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                                throw cancelled
                                            } catch (_: Exception) {
                                                status = "No se pudo comprobar. Revisa la conexión y el servidor HTTPS."
                                            } finally { checking = false }
                                        }
                                    }
                                }
                                availableUrl?.let { url ->
                                    SettingsAction(
                                        Icons.Rounded.OpenInNew, "Abrir actualización",
                                        "Abre la página HTTPS; no instala APK automáticamente"
                                    ) { launchIntent(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                }
                                SettingsAction(
                                    Icons.Rounded.Shop, "Ver ficha en Google Play",
                                    "Disponibilidad según cómo distribuyas tu app"
                                ) {
                                    val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${context.packageName}"))
                                    runCatching { context.startActivity(market) }.onFailure {
                                        launchIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${context.packageName}")))
                                    }
                                }
                            }
                        }
                    }

                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Vista previa en vivo", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Siempre visible · cada cambio se aplica al instante",
                            style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant
                        )
                        LauncherLivePreview(
                            settings, selectedApp, orderedApps,
                            Modifier.weight(1f).fillMaxWidth(),
                            originalWallpaper
                        )
                        Text(
                            "↑ ↓ Navegar   ·   ← → Ajustar   ·   OK Cambiar / Elegir   ·   Atrás Volver",
                            style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (resetConfirmation) AlertDialog(
                onDismissRequest = { resetConfirmation = false },
                title = { Text("¿Restablecer configuración?") },
                text = { Text("Se eliminarán los fondos e íconos personalizados guardados en estos ajustes, y el modo de interfaz volverá a oscuro. No se desinstalarán aplicaciones ni se borrarán favoritos.") },
                confirmButton = { Button(onClick = { save(LauncherVisualSettings()); resetConfirmation = false }) { Text("Restablecer") } },
                dismissButton = { OutlinedButton(onClick = { resetConfirmation = false }) { Text("Cancelar") } }
            )
        }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(20.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(title, Modifier.padding(8.dp), style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
private fun SettingsAction(
    icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier,
    enabled: Boolean = true, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.clip(shape)
            .background(if (focused) colors.primary.copy(alpha = .16f) else Color.Transparent)
            .border(2.dp, if (focused) colors.primary else Color.Transparent, shape)
            .semantics { role = Role.Button; contentDescription = "$title. $subtitle" }
            .clickable(enabled = enabled, onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, null, tint = colors.primary.copy(alpha = if (enabled) 1f else .4f), modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurface.copy(alpha = if (enabled) 1f else .4f))
            Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) trailing()
        else Icon(Icons.Rounded.ChevronRight, null,
            tint = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else .3f))
    }
}

@Composable
private fun SettingsControl(
    icon: ImageVector, title: String, value: String,
    onPrevious: () -> Unit, onNext: () -> Unit, enabled: Boolean = true
) {
    SettingsAction(
        icon, title, "$value · ← / → para ajustar", enabled = enabled,
        modifier = Modifier.onPreviewKeyEvent { event ->
            if (enabled && event.type == KeyEventType.KeyDown) when (event.key) {
                Key.DirectionLeft -> { onPrevious(); true }
                Key.DirectionRight -> { onNext(); true }
                else -> false
            } else false
        },
        trailing = { Text("‹  ›", color = MaterialTheme.colorScheme.primary) },
        onClick = onNext
    )
}

@Composable
private fun <T> CycleSetting(
    icon: ImageVector, title: String, value: String,
    options: List<T>, selected: T, onChange: (T) -> Unit
) {
    SettingsControl(
        icon, title, value,
        onPrevious = { onChange(options[Math.floorMod(options.indexOf(selected) - 1, options.size)]) },
        onNext = { onChange(options[(options.indexOf(selected) + 1) % options.size]) }
    )
}

@Composable
private fun BarStepSetting(
    icon: ImageVector, title: String, valueLabel: String,
    value: Float, min: Float, max: Float, step: Float,
    onChange: (Float) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val progress = ((value - min) / (max - min)).coerceIn(0f, 1f)
    Column(
        Modifier.fillMaxWidth().focusable().onFocusChanged { focused = it.isFocused }
            .clip(shape)
            .background(if (focused) colors.primary.copy(alpha = .16f) else Color.Transparent)
            .border(2.dp, if (focused) colors.primary else Color.Transparent, shape)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) when (event.key) {
                    Key.DirectionLeft -> { onChange((value - step).coerceIn(min, max)); true }
                    Key.DirectionRight -> { onChange((value + step).coerceIn(min, max)); true }
                    else -> false
                } else false
            }
            .semantics { role = Role.Button; contentDescription = "$title. $valueLabel" }
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, tint = colors.primary, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
                Text(valueLabel, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(10.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().height(22.dp)) {
            val trackWidth = maxWidth
            val markerX = (trackWidth - 6.dp) * progress
            Box(Modifier.align(Alignment.CenterStart).fillMaxWidth().height(4.dp).clip(CircleShape)
                .background(colors.onSurfaceVariant.copy(alpha = .25f)))
            Box(Modifier.align(Alignment.CenterStart).width(trackWidth * progress).height(4.dp).clip(CircleShape)
                .background(colors.primary))
            Box(Modifier.align(Alignment.CenterStart).offset(x = markerX)
                .size(width = 6.dp, height = 22.dp).clip(CircleShape)
                .background(if (focused) colors.primary else colors.onSurface))
        }
    }
}

@Composable
private fun AccentCirclePicker(selected: LauncherAccent, onChange: (LauncherAccent) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(Icons.Rounded.Palette, null, tint = colors.primary, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f)) {
                Text("Color de acento", style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
                Text("Pulsa OK o ← → para elegir", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LauncherAccent.entries.forEach { accent ->
                AccentCircle(accent, accent == selected, onChange)
            }
        }
    }
}

@Composable
private fun AccentCircle(accent: LauncherAccent, selected: Boolean, onClick: (LauncherAccent) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.size(52.dp).onFocusChanged { focused = it.isFocused }
            .clickable { onClick(accent) }
            .semantics { role = Role.Button; contentDescription = accent.title },
        contentAlignment = Alignment.Center
    ) {
        val size = when { focused -> 46.dp; selected -> 44.dp; else -> 40.dp }
        Box(
            Modifier.size(size).clip(CircleShape).background(accent.color)
                .border(
                    width = when { focused -> 3.dp; selected -> 2.dp; else -> 0.dp },
                    color = when { focused -> colors.primary; selected -> Color.White; else -> Color.Transparent },
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) Icon(Icons.Rounded.Check, null, tint = Color(0xFF14201D), modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun ThemeCirclePicker(selected: LauncherTheme, onChange: (LauncherTheme) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        LauncherTheme.entries.forEach { theme ->
            ThemeCircle(theme, theme == selected, onChange)
        }
    }
}

@Composable
private fun ThemeCircle(theme: LauncherTheme, selected: Boolean, onClick: (LauncherTheme) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val fill = if (theme == LauncherTheme.DARK) Color(0xFF101318) else Color(0xFFF5F7FA)
    val checkTint = if (theme == LauncherTheme.DARK) Color.White else Color(0xFF14201D)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(96.dp).onFocusChanged { focused = it.isFocused }
            .clickable { onClick(theme) }.padding(4.dp)
            .semantics { role = Role.Button; contentDescription = theme.title }
    ) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(fill)
                .border(
                    width = when { focused -> 3.dp; selected -> 3.dp; else -> 1.dp },
                    color = when { focused -> colors.primary; selected -> colors.primary; else -> colors.outline.copy(alpha = .6f) },
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) Icon(Icons.Rounded.Check, null, tint = checkTint, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            theme.title, style = MaterialTheme.typography.bodySmall,
            color = if (selected) colors.primary else colors.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ToggleSetting(
    icon: ImageVector, title: String, subtitle: String,
    checked: Boolean, onChange: (Boolean) -> Unit
) {
    SettingsAction(
        icon, title, "$subtitle · ${if (checked) "Activado" else "Desactivado"}",
        trailing = { Switch(checked = checked, onCheckedChange = null) },
        onClick = { onChange(!checked) }
    )
}

/**
 * Vista previa fija: refleja tema (incluido el cristal claro/oscuro), tipografía,
 * tamaño/posición de filas, orientación de tarjetas de Continuar viendo,
 * ancho del borde, redondeo y nombre de app solo al enfocar.
 */
@Composable
private fun LauncherLivePreview(
    s: LauncherVisualSettings,
    selected: LauncherSettingsApp?,
    apps: List<LauncherSettingsApp>,
    modifier: Modifier,
    originalWallpaper: @Composable (Modifier) -> Unit
) {
    val density = LocalDensity.current
    var origin by remember { mutableStateOf(IntOffset.Zero) }
    BoxWithConstraints(
        modifier.clip(RoundedCornerShape(20.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
    ) {
        val scale = min(maxWidth.value / 1280f, maxHeight.value / 720f)
        fun d(value: Float) = (value * scale).dp
        val sceneWidth = d(1280f)
        val sceneHeight = d(720f)
        val background: @Composable (Modifier) -> Unit = { m -> LauncherWallpaper(s, m, originalWallpaper) }
        val scene = GlassScene(
            s.wallpaperUri.takeIf { s.background == LauncherBackground.CUSTOM },
            with(density) { sceneWidth.roundToPx() },
            with(density) { sceneHeight.roundToPx() },
            scale, origin = origin, background = background
        )
        val geometry = launcherCardLayout(s)
        val previewFont = remember(s.font, s.importedFontPath) {
            s.font.toFontFamily(s.importedFontPath)
        }
        val isDark = s.theme == LauncherTheme.DARK
        val textOnGlass = if (isDark) Color.White else Color(0xFF1B2430)
        val textOnGlassSecondary = if (isDark) Muted else Color(0xFF536070)
        val watchLayout = s.watchLayout

        Box(Modifier.align(Alignment.Center).size(sceneWidth, sceneHeight)
            .clip(RoundedCornerShape(d(20f)))
            .onGloballyPositioned {
                val p = it.positionInRoot(); origin = IntOffset(p.x.roundToInt(), p.y.roundToInt())
            }) {
            CompositionLocalProvider(
                LocalGlassScene provides scene,
                LocalLauncherVisualSettings provides s,
                androidx.compose.material3.LocalTextStyle provides
                    androidx.compose.material3.LocalTextStyle.current.copy(fontFamily = previewFont)
            ) {
                background(Modifier.fillMaxSize())
                // Barra lateral
                SettingsGlassPanel(Modifier.offset(d(30f), d(162f)).size(d(76f), d(396f))) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                        listOf(Icons.Rounded.Home, Icons.Rounded.Star, Icons.Rounded.Settings).forEach { icon ->
                            Icon(icon, null, tint = s.accent.color, modifier = Modifier.size(d(26f)))
                        }
                    }
                }
                // Panel de saludo
                SettingsGlassPanel(Modifier.offset(d(138f), d(42f)).size(d(640f), d(104f))) {
                    Column(Modifier.padding(d(20f))) {
                        Text("Tu Android TV", fontSize = (28f * scale).sp, color = textOnGlass)
                        Text("Vista previa del launcher", fontSize = (15f * scale).sp, color = textOnGlassSecondary)
                    }
                }
                // Reloj
                LauncherClock(
                    scale = scale,
                    primary = textOnGlass,
                    secondary = textOnGlassSecondary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = d(34f), top = d(42f))
                        .width(d(240f))
                )
                Text("Continuar viendo · vista previa", Modifier.offset(d(138f), d(geometry.watchTop - 40f)),
                    color = textOnGlass, fontSize = (22f * scale).sp)
                // Fila de Continuar viendo
                val watchCardW = if (watchLayout == WatchLayout.HORIZONTAL) 346f else 180f
                val watchCardH = if (watchLayout == WatchLayout.HORIZONTAL) s.watchHeightDp else 280f
                Row(
                    Modifier.offset(d(146f), d(geometry.watchTop + 8f)),
                    horizontalArrangement = Arrangement.spacedBy(d(s.watchSpacingDp))
                ) {
                    repeat(2) { index ->
                        SettingsGlassPanel(Modifier.size(d(watchCardW), d(watchCardH)), focused = index == 0) {
                            if (watchLayout == WatchLayout.HORIZONTAL) {
                                Row(Modifier.fillMaxSize().padding(d(14f)),
                                    horizontalArrangement = Arrangement.spacedBy(d(16f))) {
                                    Box(Modifier.width(d(150f)).fillMaxHeight()
                                        .clip(RoundedCornerShape(d(14f)))
                                        .background(s.accent.color.copy(alpha = .35f)),
                                        contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.PlayCircle, null, tint = Color.White,
                                            modifier = Modifier.size(d(38f)))
                                    }
                                    Column(Modifier.weight(1f).fillMaxHeight(),
                                        verticalArrangement = Arrangement.SpaceBetween) {
                                        Column {
                                            Text("Tu serie", color = textOnGlass, fontSize = (18f * scale).sp, maxLines = 1)
                                            Text("Episodio de ejemplo", color = textOnGlassSecondary, fontSize = (12f * scale).sp, maxLines = 1)
                                        }
                                        LinearProgressIndicator(progress = { .55f }, color = s.accent.color,
                                            modifier = Modifier.fillMaxWidth().height(d(4f)))
                                    }
                                }
                            } else {
                                Column(Modifier.fillMaxSize().padding(d(10f)),
                                    verticalArrangement = Arrangement.spacedBy(d(6f))) {
                                    Box(Modifier.fillMaxWidth().weight(1f)
                                        .clip(RoundedCornerShape(d(14f)))
                                        .background(s.accent.color.copy(alpha = .35f)),
                                        contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.PlayCircle, null, tint = Color.White,
                                            modifier = Modifier.size(d(48f)))
                                    }
                                    Text("Tu serie", color = textOnGlass, fontSize = (14f * scale).sp, maxLines = 1)
                                    Text("Capítulo 1", color = textOnGlassSecondary, fontSize = (10f * scale).sp, maxLines = 1)
                                    LinearProgressIndicator(progress = { .55f }, color = s.accent.color,
                                        modifier = Modifier.fillMaxWidth().height(d(3f)))
                                }
                            }
                        }
                    }
                }
                // Fila de Apps (rectangulares, nombre solo al enfocar)
                Text("Apps", Modifier.offset(d(138f), d(geometry.appsTop - 40f)),
                    color = textOnGlass, fontSize = (22f * scale).sp)
                val samples = (listOfNotNull(selected) + apps).distinctBy { it.packageName }.take(5)
                val cardShape = launcherAppCardShape(s, scale)
                val labelHeight = (22 * scale).dp
                Row(
                    Modifier.offset(d(146f), d(geometry.appsTop + 8f)),
                    horizontalArrangement = Arrangement.spacedBy(d(s.appSpacingDp))
                ) {
                    repeat(if (samples.isEmpty()) 3 else samples.size) { index ->
                        val app = samples.getOrNull(index)
                        val isFocused = index == 0
                        Column(Modifier.size(d(s.appHeightDp * 16f / 9f), d(s.appHeightDp + 22f)),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier.weight(1f).fillMaxWidth().clip(cardShape)
                                    .then(
                                        if (isFocused || s.borderDp > 0f) Modifier.border(
                                            (if (isFocused) max(2f, s.borderDp) else s.borderDp).times(scale).dp,
                                            if (isFocused) s.accent.color else Color.White.copy(alpha = .18f),
                                            cardShape
                                        ) else Modifier
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (app == null) Icon(Icons.Rounded.Apps, null, tint = s.accent.color,
                                    modifier = Modifier.size(d(60f)))
                                else LauncherAppCover(
                                    packageName = app.packageName,
                                    fallbackIcon = app.icon,
                                    customIcon = s.customIcons[app.packageName],
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Box(Modifier.fillMaxWidth().height(labelHeight), contentAlignment = Alignment.Center) {
                                if (isFocused) Text(
                                    app?.label ?: "Aplicación",
                                    color = textOnGlass,
                                    fontSize = (12f * scale).sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = d(4f))
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (col >= 0 && cursor.moveToFirst()) cursor.getString(col) else null
    }
}.getOrNull()

@Suppress("DEPRECATION")
private fun installedLauncherVersion(context: Context): Pair<String, Long> {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    return (info.versionName ?: "Sin nombre") to
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
}

private fun fetchLauncherUpdate(manifestUrl: String, installedCode: Long): Pair<String, String?> {
    val url = URL(manifestUrl)
    require(url.protocol == "https")
    val connection = url.openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 8000; connection.readTimeout = 8000
        connection.instanceFollowRedirects = false
        require(connection.responseCode == 200)
        val bytes = connection.inputStream.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= 65536)
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        val remoteCode = json.getLong("versionCode")
        require(remoteCode > 0)
        if (remoteCode <= installedCode) return "Estás al día según el servidor configurado." to null
        val destination = json.getString("url")
        require(URL(destination).protocol == "https")
        return "Disponible: ${json.optString("versionName", remoteCode.toString())}" to destination
    } finally { connection.disconnect() }
}
