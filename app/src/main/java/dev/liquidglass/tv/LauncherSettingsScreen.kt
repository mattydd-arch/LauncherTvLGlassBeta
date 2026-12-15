@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class
)
package dev.liquidglass.tv

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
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
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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

/** Colores de acento puros y vivos. [onColor] es el color del texto/icono que va encima del acento. */
enum class LauncherAccent(val title: String, val color: Color, val onColor: Color) {
    ORANGE("Naranja", Color(0xFFFF6A00), Color(0xFF1A0C00)),
    BLUE("Azul", Color(0xFF1F6BFF), Color.White),
    GREEN("Verde", Color(0xFF00D95F), Color(0xFF03140A)),
    PURPLE("Morado", Color(0xFFA62BFF), Color.White),
    YELLOW("Amarillo", Color(0xFFFFD500), Color(0xFF1A1500)),
    RED("Rojo", Color(0xFFFF1F2D), Color.White)
}

enum class LauncherTheme(val title: String) { DARK("Oscuro (negro)"), LIGHT("Claro (blanco)") }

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

internal enum class SettingsCategory(val title: String, val icon: ImageVector) {
    APPEARANCE("Apariencia", Icons.Rounded.Palette),
    BACKGROUND("Fondo y Cristal", Icons.Rounded.Wallpaper),
    APPS("Aplicaciones", Icons.Rounded.Apps),
    WATCH("Continuar Viendo", Icons.Rounded.PlayCircle),
    SYSTEM("Sistema", Icons.Rounded.Settings)
}

internal fun launcherAppCardShape(settings: LauncherVisualSettings, scale: Float): Shape = when (settings.iconShape) {
    LauncherIconShape.ROUNDED -> RoundedCornerShape((settings.cornerDp * scale).dp)
    LauncherIconShape.CIRCLE -> RoundedCornerShape(50)
    LauncherIconShape.SQUARE -> RoundedCornerShape(0.dp)
}

private fun loadLauncherTvBanner(context: Context, packageName: String): Any? {
    val pm = context.packageManager
    val leanback = runCatching { pm.getLeanbackLaunchIntentForPackage(packageName) }.getOrNull()
    val activityBanner = leanback?.let { intent ->
        runCatching { pm.resolveActivity(intent, 0)?.activityInfo?.loadBanner(pm) }.getOrNull()
    }
    return activityBanner ?: runCatching { pm.getApplicationBanner(packageName) }.getOrNull()
}

@Composable
internal fun LauncherAppCover(packageName: String, fallbackIcon: Any?, customIcon: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val banner by produceState<Any?>(null, context, packageName) {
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
    DEFAULT("Predeterminada del sistema"), SANS_SERIF("Sans Serif"), SERIF("Serif"),
    MONOSPACE("Monoespaciada"), CURSIVE("Cursiva"), DISPLAY("Display (res/font/launcher_display)"),
    IMPORTED("Importada del dispositivo")
}

enum class WatchLayout(val title: String) { HORIZONTAL("Horizontal"), VERTICAL("Vertical") }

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
    val accent: LauncherAccent = LauncherAccent.ORANGE,
    val background: LauncherBackground = LauncherBackground.ORIGINAL,
    val wallpaperUri: String? = null,
    val transparency: Float = .65f,
    val borderDp: Float = 1f,
    val cornerDp: Float = 20f,
    val animations: Boolean = true,
    val includeMobile: Boolean = false,
    val iconShape: LauncherIconShape = LauncherIconShape.ROUNDED,
    val customIcons: Map<String, String> = emptyMap(),
    val bottomFade: Float = .65f,
    val blurDp: Float = 18f,
    val theme: LauncherTheme = LauncherTheme.DARK,
    val font: LauncherFont = LauncherFont.DEFAULT,
    val importedFontPath: String? = null,
    val appHeightDp: Float = 65f,
    val appOffsetYDp: Float = 0f,
    val appSpacingDp: Float = 12f,
    val watchHeightDp: Float = 85f,
    val watchOffsetYDp: Float = 0f,
    val watchSpacingDp: Float = 12f,
    val watchLayout: WatchLayout = WatchLayout.HORIZONTAL,
    val rowsGapDp: Float = 24f,
    val showCatalog: Boolean = true
)

internal data class LauncherCardLayout(val watchTop: Float, val appsTop: Float)

internal fun launcherCardLayout(s: LauncherVisualSettings): LauncherCardLayout {
    val watchTop = 240f + s.watchOffsetYDp
    val appsTop = 480f + s.appOffsetYDp
    return LauncherCardLayout(watchTop, appsTop)
}

data class LauncherSettingsApp(val packageName: String, val label: String, val icon: Any?)

class LauncherSettingsStore(context: Context, legacyMobile: Boolean = false, legacyWallpaper: String? = null) {
    private val preferences = context.applicationContext.getSharedPreferences("launcher_visual_settings", Context.MODE_PRIVATE)
    init {
        if (!preferences.contains("schema")) {
            preferences.edit().putInt("schema", 3).putBoolean("mobile", legacyMobile)
                .putString("wallpaper", legacyWallpaper)
                .putString("background", if (legacyWallpaper == null) "ORIGINAL" else "CUSTOM").apply()
        }
    }
    // Los nombres de acento antiguos (CYAN, AMBER, LAVENDER) ya no existen: caen al naranja por defecto.
    private inline fun <reified T : Enum<T>> enum(key: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == preferences.getString(key, default.name) } ?: default

    fun read(): LauncherVisualSettings {
        val icons = runCatching {
            val json = JSONObject(preferences.getString("icons", "{}") ?: "{}")
            buildMap<String, String> { json.keys().forEach { key -> json.optString(key).takeIf { it.isNotBlank() }?.let { put(key, it) } } }
        }.getOrDefault(emptyMap())
        return LauncherVisualSettings(
            accent = enum("accent", LauncherAccent.ORANGE),
            background = enum("background", LauncherBackground.ORIGINAL),
            wallpaperUri = preferences.getString("wallpaper", null),
            transparency = preferences.getFloat("transparency", .65f).coerceIn(0f, 1f),
            borderDp = preferences.getFloat("border", 1f).coerceIn(0f, 3f),
            cornerDp = preferences.getFloat("corner", 20f).coerceIn(0f, 48f),
            animations = preferences.getBoolean("animations", true),
            includeMobile = preferences.getBoolean("mobile", false),
            iconShape = enum("shape", LauncherIconShape.ROUNDED),
            customIcons = icons,
            bottomFade = preferences.getFloat("bottom_fade", .65f).coerceIn(0f, 1f),
            blurDp = preferences.getFloat("blur", 18f).coerceIn(0f, 40f),
            theme = enum("theme", LauncherTheme.DARK),
            font = enum("font", LauncherFont.DEFAULT),
            importedFontPath = preferences.getString("imported_font_path", null),
            appHeightDp = preferences.getFloat("app_height", 65f).coerceIn(50f, 120f),
            appOffsetYDp = preferences.getFloat("app_offset_y", 0f).coerceIn(-300f, 300f),
            appSpacingDp = preferences.getFloat("app_spacing", 12f).coerceIn(8f, 40f),
            watchHeightDp = preferences.getFloat("watch_height", 85f).coerceIn(70f, 150f),
            watchOffsetYDp = preferences.getFloat("watch_offset_y", 0f).coerceIn(-300f, 300f),
            watchSpacingDp = preferences.getFloat("watch_spacing", 12f).coerceIn(8f, 40f),
            watchLayout = enum("watch_layout", WatchLayout.HORIZONTAL),
            rowsGapDp = preferences.getFloat("rows_gap", 24f).coerceIn(16f, 48f),
            showCatalog = preferences.getBoolean("show_catalog", true)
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
            .putFloat("app_height", s.appHeightDp.coerceIn(50f, 120f))
            .putFloat("app_offset_y", s.appOffsetYDp.coerceIn(-300f, 300f))
            .putFloat("app_spacing", s.appSpacingDp.coerceIn(8f, 40f))
            .putFloat("watch_height", s.watchHeightDp.coerceIn(70f, 150f))
            .putFloat("watch_offset_y", s.watchOffsetYDp.coerceIn(-300f, 300f))
            .putFloat("watch_spacing", s.watchSpacingDp.coerceIn(8f, 40f))
            .putString("watch_layout", s.watchLayout.name)
            .putFloat("rows_gap", s.rowsGapDp.coerceIn(16f, 48f))
            .putBoolean("show_catalog", s.showCatalog)
            .apply()
    }

    fun listen(listener: SharedPreferences.OnSharedPreferenceChangeListener) = preferences.registerOnSharedPreferenceChangeListener(listener)
    fun unlisten(listener: SharedPreferences.OnSharedPreferenceChangeListener) = preferences.unregisterOnSharedPreferenceChangeListener(listener)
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
fun SettingsGlassPanel(modifier: Modifier = Modifier, radius: Dp = (LocalLauncherVisualSettings.current.cornerDp * LocalGlassScene.current.scale).dp, focused: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    val s = LocalLauncherVisualSettings.current
    val focusScale by animateFloatAsState(if (focused) 1.035f else 1f, tween(if (s.animations) 140 else 0), label = "glassFocus")
    GlassPanel(modifier.graphicsLayer { scaleX = focusScale; scaleY = focusScale }, radius = radius, focused = focused, content = content)
}

internal fun backgroundGradientColors(background: LauncherBackground): List<Color> = when (background) {
    LauncherBackground.FOREST -> listOf(Color(0xFF193C32), Color(0xFF071D1C), Color(0xFF305147))
    LauncherBackground.SUNSET -> listOf(Color(0xFF643A24), Color(0xFF251B28), Color(0xFFAD7244))
    LauncherBackground.OCEAN -> listOf(Color(0xFF103B55), Color(0xFF081B30), Color(0xFF236475))
    LauncherBackground.NIGHT -> listOf(Color(0xFF3D305E), Color(0xFF15162C), Color(0xFF685287))
    else -> listOf(Color(0xFF132F43), Color(0xFF0A1220), Color(0xFF294B59))
}

@Composable
fun SettingsWallpaper(settings: LauncherVisualSettings, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colors = backgroundGradientColors(settings.background)
    Box(modifier.background(Brush.linearGradient(colors))) {
        if (settings.background == LauncherBackground.CUSTOM && settings.wallpaperUri != null) {
            AsyncImage(ImageRequest.Builder(context).data(settings.wallpaperUri).size(1920, 1080).build(), null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

private fun Typography.withFontFamily(fontFamily: FontFamily): Typography = Typography(
    displayLarge = displayLarge.copy(fontFamily = fontFamily), displayMedium = displayMedium.copy(fontFamily = fontFamily),
    displaySmall = displaySmall.copy(fontFamily = fontFamily), headlineLarge = headlineLarge.copy(fontFamily = fontFamily),
    headlineMedium = headlineMedium.copy(fontFamily = fontFamily), headlineSmall = headlineSmall.copy(fontFamily = fontFamily),
    titleLarge = titleLarge.copy(fontFamily = fontFamily), titleMedium = titleMedium.copy(fontFamily = fontFamily),
    titleSmall = titleSmall.copy(fontFamily = fontFamily), bodyLarge = bodyLarge.copy(fontFamily = fontFamily),
    bodyMedium = bodyMedium.copy(fontFamily = fontFamily), bodySmall = bodySmall.copy(fontFamily = fontFamily),
    labelLarge = labelLarge.copy(fontFamily = fontFamily), labelMedium = labelMedium.copy(fontFamily = fontFamily),
    labelSmall = labelSmall.copy(fontFamily = fontFamily)
)

private val SettingsSuperDark = Color(0xFF040508)

/** Fondo de la pantalla de ajustes: wallpaper pre-desenfocado muy oscurecido + resplandor NEUTRO (sin acento). */
@Composable
private fun SettingsBackdrop(backdrop: ImageBitmap?, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        drawRect(SettingsSuperDark)
        if (backdrop != null) {
            drawImage(
                backdrop,
                dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1)),
                filterQuality = FilterQuality.Low
            )
        }
        drawRect(SettingsSuperDark.copy(alpha = .80f))
        drawRect(Brush.radialGradient(
            listOf(Color.White.copy(alpha = .06f), Color.Transparent),
            center = Offset(size.width * .15f, size.height * .05f), radius = size.width * .65f
        ))
    }
}

@Composable
fun LauncherSettingsScreen(
    store: LauncherSettingsStore, apps: List<LauncherSettingsApp>, onBack: () -> Unit,
    modifier: Modifier = Modifier, updateManifestUrl: String? = null,
    originalWallpaper: @Composable (Modifier) -> Unit = { Wallpaper(null, it) }
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val settings by rememberLauncherVisualSettings(store)
    val scope = rememberCoroutineScope()
    var resetConfirmation by rememberSaveable { mutableStateOf(false) }
    var selectedCategory by rememberSaveable { mutableStateOf(SettingsCategory.APPEARANCE) }
    var pendingIconPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var status by rememberSaveable { mutableStateOf("No se ha comprobado") }
    var checking by remember { mutableStateOf(false) }
    var availableUrl by rememberSaveable { mutableStateOf<String?>(null) }
    val orderedApps = remember(apps) { apps.sortedBy { it.label.lowercase(Locale.ROOT) } }
    val categoryRequesters = remember { SettingsCategory.entries.associateWith { FocusRequester() } }
    var focusedCategory by remember { mutableStateOf(selectedCategory) }
    var contentHasFocus by remember { mutableStateOf(false) }

    val tvPermission = "com.android.tv.permission.READ_TV_LISTINGS"
    var hasTvPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasTvPerm = granted || (ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED)
        Toast.makeText(context, if (hasTvPerm) "Permiso de canales concedido" else "Permiso denegado", Toast.LENGTH_SHORT).show()
    }

    DisposableEffect(context, lifecycle) {
        hasTvPerm = ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasTvPerm = ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    fun update(value: LauncherVisualSettings) = store.write(value)
    fun releaseUnused(old: LauncherVisualSettings, new: LauncherVisualSettings) {
        val retained = new.customIcons.values.toSet() + listOfNotNull(new.wallpaperUri)
        (old.customIcons.values.toSet() + listOfNotNull(old.wallpaperUri)).minus(retained).forEach { value ->
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(value), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }
    fun save(value: LauncherVisualSettings) { val old = store.read(); update(value); releaseUnused(old, value) }
    fun launchIntent(intent: Intent) { runCatching { context.startActivity(intent) }.onFailure { toast("No hay app compatible.") } }

    val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            .onSuccess { save(store.read().copy(background = LauncherBackground.CUSTOM, wallpaperUri = uri.toString())) }
            .onFailure { toast("No se pudo conservar acceso a la imagen.") }
    }
    val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pkg = pendingIconPackage; pendingIconPackage = null
        if (uri != null && pkg != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onSuccess { val latest = store.read(); save(latest.copy(customIcons = latest.customIcons + (pkg to uri.toString()))) }
                .onFailure { toast("No se pudo conservar acceso al ícono.") }
        }
    }
    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            val displayName = queryDisplayName(context, uri) ?: ""
            val lower = displayName.lowercase(Locale.ROOT)
            if (!lower.endsWith(".ttf") && !lower.endsWith(".otf")) { toast("Se requiere .ttf o .otf"); return@runCatching }
            val ext = lower.substringAfterLast('.', "ttf")
            val target = File(context.filesDir, "custom_launcher_font.$ext")
            store.read().importedFontPath?.let { old -> runCatching { File(old).delete() } }
            context.contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
            if (!target.exists() || target.length() == 0L) { toast("Fuente vacía"); return@runCatching }
            save(store.read().copy(font = LauncherFont.IMPORTED, importedFontPath = target.absolutePath))
            toast("Fuente importada: $displayName")
        }.onFailure { toast("No se pudo importar la fuente.") }
    }
    val version = remember(context) { installedLauncherVersion(context) }
    // Atrás: si el foco está en el panel derecho vuelve a la categoría activa; si ya está a la izquierda, sale.
    BackHandler {
        if (contentHasFocus) runCatching { categoryRequesters.getValue(selectedCategory).requestFocus() }
        else onBack()
    }
    LaunchedEffect(Unit) { runCatching { categoryRequesters.getValue(selectedCategory).requestFocus() } }
    // Debounce: al recorrer categorías con el D-pad el panel solo cambia cuando el foco se asienta.
    LaunchedEffect(focusedCategory) {
        if (focusedCategory != selectedCategory) { delay(120); selectedCategory = focusedCategory }
    }
    val uiFontFamily = remember(settings.font, settings.importedFontPath) { settings.font.toFontFamily(settings.importedFontPath) }

    // Ajustes: siempre superoscuros; bordes neutros. El acento solo marca el elemento activo/seleccionado.
    val accent = settings.accent
    val scheme = darkColorScheme(
        primary = accent.color, secondary = accent.color, onPrimary = accent.onColor,
        background = SettingsSuperDark, surface = Color(0xFF0B0D12), onSurface = Color(0xFFEDEFF3),
        onSurfaceVariant = Color(0xFFA9B1BD), outline = Color(0xFF2A2F3A)
    )
    val typography = remember(uiFontFamily) { Typography().withFontFamily(uiFontFamily) }

    MaterialTheme(colorScheme = scheme, typography = typography) {
        CompositionLocalProvider(LocalLauncherVisualSettings provides settings) {
            Surface(modifier.fillMaxSize(), color = SettingsSuperDark) {
                val density = LocalDensity.current
                var rootOrigin by remember { mutableStateOf(IntOffset.Zero) }
                BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned {
                    val p = it.positionInRoot()
                    rootOrigin = IntOffset(p.x.roundToInt(), p.y.roundToInt())
                }) {
                    val widthPx = with(density) { maxWidth.roundToPx() }
                    val heightPx = with(density) { maxHeight.roundToPx() }
                    val backdrop = rememberBlurredBackdrop(settings, widthPx, heightPx)
                    val screenScene = GlassScene(null, widthPx, heightPx, 1f, origin = rootOrigin, blurred = backdrop)

                    CompositionLocalProvider(LocalGlassScene provides screenScene) {
                        SettingsBackdrop(backdrop, Modifier.fillMaxSize())
                        Row(Modifier.fillMaxSize()) {
                            // Columna izquierda: categorías sueltas, sin caja envolvente.
                            Column(
                                Modifier.width(290.dp).fillMaxHeight().padding(start = 28.dp, top = 24.dp, bottom = 24.dp, end = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                SettingsAction(Icons.Rounded.ArrowBack, "Volver", "Guardado automático", onClick = onBack)
                                Spacer(Modifier.height(20.dp))
                                SettingsCategory.entries.forEach { category ->
                                    CategoryPill(
                                        category = category,
                                        selected = selectedCategory == category,
                                        accent = scheme.primary,
                                        modifier = Modifier.focusRequester(categoryRequesters.getValue(category)),
                                        onFocused = { focusedCategory = category },
                                        onClick = { selectedCategory = category; focusedCategory = category }
                                    )
                                }
                            }

                            // Panel derecho: liquid glass grande con vista previa arriba y parámetros con scroll debajo.
                            FrostedPanel(
                                Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp, top = 20.dp, end = 28.dp, bottom = 20.dp),
                                radius = 32.dp,
                                tint = Color(0xFF0B0E14),
                                tintAlpha = .50f
                            ) {
                                Column(
                                    Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 24.dp)
                                        .onFocusChanged { contentHasFocus = it.hasFocus }
                                        // Izquierda desde cualquier ítem (que no consuma ← →) vuelve a la categoría activa.
                                        .focusProperties { left = categoryRequesters.getValue(selectedCategory) }
                                ) {
                                    Text("Vista previa en vivo", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(12.dp))
                                    // Marco exacto 16:9 centrado: la escena lo llena por completo, sin franjas negras.
                                    Box(Modifier.fillMaxWidth().weight(0.46f), contentAlignment = Alignment.Center) {
                                        LauncherLivePreview(settings, orderedApps.firstOrNull(), orderedApps, Modifier.fillMaxHeight().aspectRatio(16f / 9f), originalWallpaper)
                                    }
                                    Spacer(Modifier.height(14.dp))
                                    val listScroll = rememberScrollState()
                                    LaunchedEffect(selectedCategory) { listScroll.scrollTo(0) }
                                    Column(Modifier.fillMaxWidth().weight(0.54f).fadingVerticalEdges(listScroll).verticalScroll(listScroll)) {
                                    when (selectedCategory) {
                                        SettingsCategory.APPEARANCE -> {
                                            SettingsGroup("Apariencia de la interfaz") {
                                                SettingsAction(Icons.Rounded.DarkMode, "Modo de interfaz", if (settings.theme == LauncherTheme.DARK) "Oscuro" else "Claro") { }
                                                ThemeCirclePicker(settings.theme) { update(settings.copy(theme = it)) }
                                                Spacer(Modifier.height(12.dp))
                                                AccentCirclePicker(settings.accent) { update(settings.copy(accent = it)) }
                                                Spacer(Modifier.height(12.dp))
                                                LauncherFont.entries.forEach { font ->
                                                    val isSelected = settings.font == font
                                                    val enabled = (font != LauncherFont.IMPORTED) || (settings.importedFontPath != null)
                                                    SettingsAction(Icons.Rounded.TextFormat, font.title,
                                                        if (!enabled) "Sin fuente" else if (isSelected) "En uso" else "Elegir", enabled = enabled,
                                                        trailing = if (isSelected) { { Icon(Icons.Rounded.CheckCircle, null, tint = scheme.primary, modifier = Modifier.size(20.dp)) } } else null
                                                    ) { update(settings.copy(font = font)) }
                                                }
                                                SettingsAction(Icons.Rounded.Upload, "Importar fuente .ttf/.otf", "Copia el archivo al launcher") {
                                                    runCatching { fontPicker.launch(arrayOf("*/*")) }.onFailure { toast("No hay selector") }
                                                }
                                                if (settings.importedFontPath != null) {
                                                    SettingsAction(Icons.Rounded.Delete, "Eliminar fuente importada", "Vuelve a la predeterminada") {
                                                        settings.importedFontPath?.let { File(it).delete() }
                                                        update(settings.copy(font = LauncherFont.DEFAULT, importedFontPath = null))
                                                    }
                                                }
                                            }
                                        }
                                        SettingsCategory.BACKGROUND -> {
                                            SettingsGroup("Fondo y Cristal") {
                                                CycleSetting(Icons.Rounded.Wallpaper, "Fondo integrado", settings.background.title, LauncherBackground.entries.filter { it != LauncherBackground.CUSTOM }, settings.background) { update(settings.copy(background = it)) }
                                                SettingsAction(Icons.Rounded.Image, "Elegir imagen propia", "Desde el dispositivo") {
                                                    runCatching { wallpaperPicker.launch(arrayOf("image/*")) }.onFailure { toast("No hay selector") }
                                                }
                                                if (settings.wallpaperUri != null) SettingsAction(Icons.Rounded.Image, "Usar imagen guardada", "Volver al último fondo") { update(settings.copy(background = LauncherBackground.CUSTOM)) }
                                                BarStepSetting(Icons.Rounded.Opacity, "Oscurecimiento inferior", "${(settings.bottomFade * 100).roundToInt()} %", settings.bottomFade, 0f, 1f, .05f) { update(settings.copy(bottomFade = it)) }
                                                BarStepSetting(Icons.Rounded.Opacity, "Desenfoque del cristal", "${settings.blurDp.roundToInt()} dp", settings.blurDp, 0f, 40f, 2f) { update(settings.copy(blurDp = it)) }
                                                BarStepSetting(Icons.Rounded.Opacity, "Opacidad del Cristal", "${(settings.transparency * 100).toInt()} %", settings.transparency, 0f, 1f, .05f) { update(settings.copy(transparency = it)) }
                                                BarStepSetting(Icons.Rounded.BorderStyle, "Grosor de borde", String.format(Locale.ROOT, "%.2f dp", settings.borderDp), settings.borderDp, 0f, 3f, .25f) { update(settings.copy(borderDp = it)) }
                                                BarStepSetting(Icons.Rounded.RoundedCorner, "Redondeo de esquinas", "${settings.cornerDp.toInt()} dp", settings.cornerDp, 0f, 48f, 2f) { update(settings.copy(cornerDp = it)) }
                                                ToggleSetting(Icons.Rounded.Animation, "Animaciones", "Transición de foco", settings.animations) { update(settings.copy(animations = it)) }
                                            }
                                        }
                                        SettingsCategory.APPS -> {
                                            SettingsGroup("Aplicaciones e Íconos") {
                                                BarStepSetting(Icons.Rounded.Apps, "Tamaño de tarjetas de apps", "${settings.appHeightDp.roundToInt()} dp", settings.appHeightDp, 50f, 120f, 2f) { update(settings.copy(appHeightDp = it)) }
                                                BarStepSetting(Icons.Rounded.SwapVert, "Mover Apps (Arriba/Abajo)", "${settings.appOffsetYDp.roundToInt()} dp", settings.appOffsetYDp, -300f, 300f, 5f) { update(settings.copy(appOffsetYDp = it)) }
                                                BarStepSetting(Icons.Rounded.SwapHoriz, "Separación entre apps", "${settings.appSpacingDp.roundToInt()} dp", settings.appSpacingDp, 8f, 40f, 2f) { update(settings.copy(appSpacingDp = it)) }
                                                ToggleSetting(Icons.Rounded.Apps, "Incluir apps móviles", "Apps de celular en la TV", settings.includeMobile) { update(settings.copy(includeMobile = it)) }
                                                CycleSetting(Icons.Rounded.Category, "Forma de tarjetas", settings.iconShape.title, LauncherIconShape.entries.toList(), settings.iconShape) { update(settings.copy(iconShape = it)) }
                                                Spacer(Modifier.height(16.dp)); Divider(color = scheme.outline); Spacer(Modifier.height(16.dp))
                                                Text("Para mover apps o cambiar ícono, mantén OK o pulsa Menú sobre la app en el inicio.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                                            }
                                        }
                                        SettingsCategory.WATCH -> {
                                            SettingsGroup("Continuar Viendo y Catálogo") {
                                                val currentPerm = ContextCompat.checkSelfPermission(context, tvPermission) == PackageManager.PERMISSION_GRANTED
                                                hasTvPerm = currentPerm
                                                SettingsAction(
                                                    Icons.Rounded.Lock,
                                                    "Permiso de Canales de TV",
                                                    if (currentPerm) "Concedido (OK)" else "Pulsa para activar el cuadro de Permitir / No permitir"
                                                ) {
                                                    if (currentPerm) {
                                                        toast("Permiso ya concedido")
                                                    } else {
                                                        runCatching { permLauncher.launch(tvPermission) }
                                                            .onFailure { toast("No se pudo abrir el cuadro. Actívalo en Ajustes de la App.") }
                                                    }
                                                }
                                                SettingsAction(
                                                    Icons.Rounded.Notifications,
                                                    "Acceso a Notificaciones (Reproducir ahora)",
                                                    "Abre Permisos especiales para leer notificaciones de medios"
                                                ) {
                                                    val intents = listOf(
                                                        Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                                        Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    )
                                                    var opened = false
                                                    for (i in intents) if (runCatching { context.startActivity(i) }.isSuccess) { opened = true; break }
                                                    if (!opened) toast("No se pudo abrir Acceso a Notificaciones.")
                                                }
                                                SettingsAction(
                                                    Icons.Rounded.Settings,
                                                    "Abrir Ajustes de la App (Permisos)",
                                                    "Por si ya denegaste el cuadro antes y quieres reactivarlo"
                                                ) {
                                                    runCatching {
                                                        context.startActivity(
                                                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                        )
                                                    }.onFailure { toast("No se pudo abrir Ajustes de la App.") }
                                                }

                                                Spacer(Modifier.height(8.dp))
                                                ToggleSetting(
                                                    Icons.Rounded.Movie,
                                                    "Mostrar catálogo y recomendaciones",
                                                    if (currentPerm) "Lee PreviewPrograms de CloudStream/Netflix/TV"
                                                    else "Requiere aceptar el Permiso de Canales de TV arriba",
                                                    settings.showCatalog
                                                ) { checked ->
                                                    update(settings.copy(showCatalog = checked))
                                                }

                                                CycleSetting(Icons.Rounded.ViewAgenda, "Orientación", settings.watchLayout.title, WatchLayout.entries.toList(), settings.watchLayout) { update(settings.copy(watchLayout = it)) }
                                                BarStepSetting(Icons.Rounded.PlayCircle, "Tamaño de tarjetas", "${settings.watchHeightDp.roundToInt()} dp", settings.watchHeightDp, 70f, 150f, 2f) { update(settings.copy(watchHeightDp = it)) }
                                                BarStepSetting(Icons.Rounded.SwapVert, "Mover fila (Arriba/Abajo)", "${settings.watchOffsetYDp.roundToInt()} dp", settings.watchOffsetYDp, -300f, 300f, 5f) { update(settings.copy(watchOffsetYDp = it)) }
                                                BarStepSetting(Icons.Rounded.SwapHoriz, "Separación entre tarjetas", "${settings.watchSpacingDp.roundToInt()} dp", settings.watchSpacingDp, 8f, 40f, 2f) { update(settings.copy(watchSpacingDp = it)) }
                                            }
                                        }
                                        SettingsCategory.SYSTEM -> {
                                            SettingsGroup("Sistema, launcher y actualizaciones") {
                                                SettingsAction(Icons.Rounded.Home, "Forzar Launcher Predeterminado", "Intenta abrir el selector de Inicio de Android TV") {
                                                    var opened = false
                                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                                        runCatching {
                                                            val rm = context.getSystemService(Context.ROLE_SERVICE) as? RoleManager
                                                            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) {
                                                                val intent = rm.createRequestRoleIntent(RoleManager.ROLE_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                                context.startActivity(intent)
                                                                opened = true
                                                            }
                                                        }
                                                    }
                                                    if (!opened) {
                                                        val intents = listOf(
                                                            Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                                            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                                            Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                        )
                                                        for (i in intents) {
                                                            if (runCatching { context.startActivity(i) }.isSuccess) { opened = true; break }
                                                        }
                                                    }
                                                    if (!opened) toast("Tu TV bloquea el acceso directo. Ve a Ajustes > Aplicaciones > Inicio.")
                                                }
                                                SettingsAction(Icons.Rounded.Settings, "Ajustes de la aplicación", "Abre los ajustes de Android") {
                                                    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                                }
                                                SettingsAction(Icons.Rounded.Restore, "Restablecer todo", "Borra apariencia e íconos personalizados") { resetConfirmation = true }
                                                Text("Versión: ${version.first} (${version.second})", Modifier.padding(12.dp), color = scheme.onSurface)
                                                SettingsAction(Icons.Rounded.SystemUpdate, if (checking) "Comprobando..." else "Comprobar actualizaciones", status, enabled = !checking) {
                                                    if (updateManifestUrl == null) status = "Sin servidor configurado."
                                                    else {
                                                        checking = true; availableUrl = null
                                                        scope.launch {
                                                            try {
                                                                val result = withContext(Dispatchers.IO) { fetchLauncherUpdate(updateManifestUrl, version.second) }
                                                                status = result.first; availableUrl = result.second
                                                            } catch (e: Exception) { status = "Error al comprobar." } finally { checking = false }
                                                        }
                                                    }
                                                }
                                                availableUrl?.let { url -> SettingsAction(Icons.Rounded.OpenInNew, "Abrir actualización", url) { launchIntent(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
                                                SettingsAction(Icons.Rounded.Shop, "Ver en Google Play", "Disponibilidad según tu app") {
                                                    val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${context.packageName}"))
                                                    runCatching { context.startActivity(market) }.onFailure { launchIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${context.packageName}"))) }
                                                }
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(24.dp))
                                }
                            }
                            }
                        }
                    }
                }
            }
            if (resetConfirmation) AlertDialog(
                onDismissRequest = { resetConfirmation = false },
                title = { Text("¿Restablecer configuración?") },
                text = { Text("Se borrarán fondos e íconos personalizados. No se desinstalarán apps.") },
                confirmButton = { Button(onClick = { save(LauncherVisualSettings()); resetConfirmation = false }) { Text("Restablecer") } },
                dismissButton = { OutlinedButton(onClick = { resetConfirmation = false }) { Text("Cancelar") } }
            )
        }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    // Sin panel anidado: el cristal ya lo da el contenedor derecho (más ligero en TV).
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.titleSmall, color = Color.White.copy(alpha = .65f))
        content()
    }
}

/** Categoría suelta: píldora blanca translúcida al enfocar; el acento solo en icono + punto de la seleccionada. */
@Composable
private fun CategoryPill(
    category: SettingsCategory, selected: Boolean, accent: Color,
    modifier: Modifier = Modifier, onFocused: () -> Unit, onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val pillScale by animateFloatAsState(if (focused) 1.03f else 1f, tween(120), label = "pill")
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth()
            .graphicsLayer { scaleX = pillScale; scaleY = pillScale; transformOrigin = TransformOrigin(0f, .5f) }
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
            .clip(shape)
            .background(when { focused -> Color.White.copy(alpha = .18f); selected -> Color.White.copy(alpha = .08f); else -> Color.Transparent })
            .then(if (focused) Modifier.border(1.dp, Color.White.copy(alpha = .55f), shape) else Modifier)
            .semantics { role = Role.Button; contentDescription = category.title }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(category.icon, null, tint = if (selected) accent else Color.White.copy(alpha = .85f), modifier = Modifier.size(22.dp))
        Text(
            category.title, Modifier.weight(1f),
            color = if (selected || focused) Color.White else Color.White.copy(alpha = .78f),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        if (selected) Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
    }
}

/** Desvanece arriba/abajo solo cuando hay más contenido en esa dirección. */
private fun Modifier.fadingVerticalEdges(scroll: ScrollState, fade: Dp = 24.dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val f = (fade.toPx() / size.height.coerceAtLeast(1f)).coerceIn(0f, .4f)
        val topFade = scroll.value > 0
        val bottomFade = scroll.canScrollForward
        drawRect(
            Brush.verticalGradient(
                0f to (if (topFade) Color.Transparent else Color.Black),
                (if (topFade) f else 0f) to Color.Black,
                (if (bottomFade) 1f - f else 1f) to Color.Black,
                1f to (if (bottomFade) Color.Transparent else Color.Black)
            ),
            blendMode = BlendMode.DstIn
        )
    }

@Composable
private fun SettingsAction(icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier, enabled: Boolean = true, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.clip(shape)
            .background(if (focused) Color.White.copy(alpha = .14f) else Color.Transparent)
            .border(1.dp, if (focused) Color.White.copy(alpha = .50f) else Color.Transparent, shape)
            .semantics { role = Role.Button; contentDescription = "$title. $subtitle" }
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, null, tint = colors.onSurface.copy(alpha = if (enabled) .85f else .4f), modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface.copy(alpha = if (enabled) 1f else .4f))
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) trailing()
        else Icon(Icons.Rounded.ChevronRight, null, tint = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else .3f), modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SettingsControl(icon: ImageVector, title: String, value: String, onPrevious: () -> Unit, onNext: () -> Unit, enabled: Boolean = true) {
    SettingsAction(icon, title, "$value · ← / → para ajustar", enabled = enabled,
        modifier = Modifier.onPreviewKeyEvent { event ->
            if (enabled && event.type == KeyEventType.KeyDown) when (event.key) {
                Key.DirectionLeft -> { onPrevious(); true }
                Key.DirectionRight -> { onNext(); true }
                else -> false
            } else false
        },
        trailing = { Text("‹  ›", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) },
        onClick = onNext
    )
}

@Composable
private fun <T> CycleSetting(icon: ImageVector, title: String, value: String, options: List<T>, selected: T, onChange: (T) -> Unit) {
    SettingsControl(icon, title, value,
        onPrevious = { onChange(options[Math.floorMod(options.indexOf(selected) - 1, options.size)]) },
        onNext = { onChange(options[(options.indexOf(selected) + 1) % options.size]) }
    )
}

@Composable
private fun BarStepSetting(icon: ImageVector, title: String, valueLabel: String, value: Float, min: Float, max: Float, step: Float, onChange: (Float) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    var trackWidthPx by remember { mutableStateOf(1f) }
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val progress = ((value - min) / (max - min)).coerceIn(0f, 1f)
    Column(
        Modifier.fillMaxWidth().focusable().onFocusChanged { focused = it.isFocused }.clip(shape)
            .background(if (focused) Color.White.copy(alpha = .14f) else Color.Transparent)
            .border(1.dp, if (focused) Color.White.copy(alpha = .50f) else Color.Transparent, shape)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) when (event.key) {
                    Key.DirectionLeft -> { onChange((value - step).coerceIn(min, max)); true }
                    Key.DirectionRight -> { onChange((value + step).coerceIn(min, max)); true }
                    else -> false
                } else false
            }
            .pointerInput(min, max) { detectTapGestures { offset -> onChange(min + (max - min) * (offset.x / trackWidthPx).coerceIn(0f, 1f)) } }
            .pointerInput(min, max) { detectDragGestures { change, _ -> onChange(min + (max - min) * (change.position.x / trackWidthPx).coerceIn(0f, 1f)) } }
            .semantics { role = Role.Button; contentDescription = "$title. $valueLabel" }
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, tint = colors.onSurface.copy(alpha = .85f), modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().height(16.dp).onGloballyPositioned { trackWidthPx = it.size.width.toFloat() }) {
            val trackWidth = maxWidth
            val markerX = (trackWidth - 6.dp) * progress
            Box(Modifier.align(Alignment.CenterStart).fillMaxWidth().height(4.dp).clip(CircleShape).background(colors.onSurfaceVariant.copy(alpha = .25f)))
            Box(Modifier.align(Alignment.CenterStart).width(trackWidth * progress).height(4.dp).clip(CircleShape).background(colors.primary))
            Box(Modifier.align(Alignment.CenterStart).offset(x = markerX).size(width = 6.dp, height = 16.dp).clip(CircleShape).background(colors.onSurface))
        }
    }
}

@Composable
private fun AccentCirclePicker(selected: LauncherAccent, onChange: (LauncherAccent) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Rounded.Palette, null, tint = colors.onSurface.copy(alpha = .85f), modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text("Color de acento", style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                Text("Pulsa OK o ← → para elegir", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LauncherAccent.entries.forEach { accent -> AccentCircle(accent, accent == selected, onChange) }
        }
    }
}

@Composable
private fun AccentCircle(accent: LauncherAccent, selected: Boolean, onClick: (LauncherAccent) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(Modifier.size(44.dp).onFocusChanged { focused = it.isFocused }.clickable { onClick(accent) }.semantics { role = Role.Button; contentDescription = accent.title }, contentAlignment = Alignment.Center) {
        val size = when { focused -> 40.dp; selected -> 36.dp; else -> 32.dp }
        Box(Modifier.size(size).clip(CircleShape).background(accent.color).border(when { focused -> 3.dp; selected -> 2.dp; else -> 0.dp }, when { focused -> Color.White; selected -> Color.White.copy(alpha = .85f); else -> Color.Transparent }, CircleShape), contentAlignment = Alignment.Center) {
            if (selected) Icon(Icons.Rounded.Check, null, tint = accent.onColor, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun ThemeCirclePicker(selected: LauncherTheme, onChange: (LauncherTheme) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        LauncherTheme.entries.forEach { theme -> ThemeCircle(theme, theme == selected, onChange) }
    }
}

@Composable
private fun ThemeCircle(theme: LauncherTheme, selected: Boolean, onClick: (LauncherTheme) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val fill = if (theme == LauncherTheme.DARK) Color(0xFF101318) else Color(0xFFF5F7FA)
    val checkTint = if (theme == LauncherTheme.DARK) Color.White else Color(0xFF14201D)
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(84.dp).onFocusChanged { focused = it.isFocused }.clickable { onClick(theme) }.padding(4.dp).semantics { role = Role.Button; contentDescription = theme.title }) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(fill).border(when { focused -> 3.dp; selected -> 3.dp; else -> 1.dp }, when { focused -> Color.White; selected -> colors.primary; else -> colors.outline.copy(alpha = .6f) }, CircleShape), contentAlignment = Alignment.Center) {
            if (selected) Icon(Icons.Rounded.Check, null, tint = checkTint, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(theme.title, style = MaterialTheme.typography.labelSmall, color = if (selected) colors.primary else colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ToggleSetting(icon: ImageVector, title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingsAction(icon, title, "$subtitle · ${if (checked) "Activado" else "Desactivado"}",
        trailing = { Switch(checked = checked, onCheckedChange = null, modifier = Modifier.scale(0.8f)) },
        onClick = { onChange(!checked) })
}

@Composable
private fun LauncherLivePreview(s: LauncherVisualSettings, selected: LauncherSettingsApp?, apps: List<LauncherSettingsApp>, modifier: Modifier, originalWallpaper: @Composable (Modifier) -> Unit) {
    val density = LocalDensity.current
    var origin by remember { mutableStateOf(IntOffset.Zero) }
    BoxWithConstraints(modifier.clip(RoundedCornerShape(20.dp)).border(1.dp, Color.White.copy(alpha = .22f), RoundedCornerShape(20.dp))) {
        val scale = min(maxWidth.value / 1280f, maxHeight.value / 720f)
        fun d(value: Float) = (value * scale).dp
        val sceneWidth = d(1280f); val sceneHeight = d(720f)
        val background: @Composable (Modifier) -> Unit = { m -> LauncherWallpaper(s, m, originalWallpaper) }
        val sceneWidthPx = with(density) { sceneWidth.roundToPx() }
        val sceneHeightPx = with(density) { sceneHeight.roundToPx() }
        val previewBlurred = rememberBlurredBackdrop(s, sceneWidthPx, sceneHeightPx)
        val scene = GlassScene(s.wallpaperUri.takeIf { s.background == LauncherBackground.CUSTOM }, sceneWidthPx, sceneHeightPx, scale, origin = origin, background = background, blurred = previewBlurred)
        val geometry = launcherCardLayout(s)
        val previewFont = remember(s.font, s.importedFontPath) { s.font.toFontFamily(s.importedFontPath) }
        val isDark = s.theme == LauncherTheme.DARK
        val textOnGlass = if (isDark) Color.White else Color(0xFF1B2430)
        val textOnGlassSecondary = if (isDark) Muted else Color(0xFF536070)

        Box(Modifier.align(Alignment.Center).size(sceneWidth, sceneHeight).clip(RoundedCornerShape(d(12f))).onGloballyPositioned { val p = it.positionInRoot(); origin = IntOffset(p.x.roundToInt(), p.y.roundToInt()) }) {
            CompositionLocalProvider(LocalGlassScene provides scene, LocalLauncherVisualSettings provides s, androidx.compose.material3.LocalTextStyle provides androidx.compose.material3.LocalTextStyle.current.copy(fontFamily = previewFont)) {
                background(Modifier.fillMaxSize())
                val sideBarBg = if (isDark) Color(0xFF1E1E24) else Color(0xFFE2E2E5)
                Box(Modifier.offset(d(50f), d(160f)).size(d(80f), d(400f)).clip(RoundedCornerShape(d(40f))).background(sideBarBg)) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                        listOf(Icons.Rounded.Home, Icons.Rounded.Star, Icons.Rounded.Settings).forEach { icon -> Icon(icon, null, tint = textOnGlass.copy(alpha = 0.7f), modifier = Modifier.size(d(26f))) }
                    }
                }
                SettingsGlassPanel(Modifier.offset(d(160f), d(42f)).size(d(640f), d(104f))) {
                    Column(Modifier.padding(d(20f))) {
                        Text("Tu Android TV", fontSize = (28f * scale).sp, color = textOnGlass)
                        Text("Vista previa del launcher", fontSize = (15f * scale).sp, color = textOnGlassSecondary)
                    }
                }
                LauncherClock(scale = scale, primary = textOnGlass, secondary = textOnGlassSecondary, modifier = Modifier.align(Alignment.TopEnd).padding(end = d(34f), top = d(42f)).width(d(240f)))
                Text("Continuar viendo", Modifier.offset(d(160f), d(geometry.watchTop - 40f)), color = textOnGlass, fontSize = (22f * scale).sp)
                val watchCardW = if (s.watchLayout == WatchLayout.HORIZONTAL) 360f else 180f
                val watchCardH = if (s.watchLayout == WatchLayout.HORIZONTAL) s.watchHeightDp else 280f
                Row(Modifier.offset(d(170f), d(geometry.watchTop + 8f)), horizontalArrangement = Arrangement.spacedBy(d(s.watchSpacingDp))) {
                    repeat(2) { index ->
                        SettingsGlassPanel(Modifier.size(d(watchCardW), d(watchCardH)), focused = index == 0) {
                            Row(Modifier.fillMaxSize().padding(d(10f)), horizontalArrangement = Arrangement.spacedBy(d(12f))) {
                                Box(Modifier.width(d(120f)).fillMaxHeight().clip(RoundedCornerShape(d(10f))).background(s.accent.color.copy(alpha = .35f)), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.PlayCircle, null, tint = Color.White, modifier = Modifier.size(d(30f)))
                                }
                                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                                    Column {
                                        Text("Tu serie", color = textOnGlass, fontWeight = FontWeight.Bold, fontSize = (15f * scale).sp, maxLines = 1)
                                        Text("T1: E${index + 1}", color = textOnGlassSecondary, fontSize = (12f * scale).sp, maxLines = 1)
                                    }
                                    LinearProgressIndicator(progress = { .55f }, color = s.accent.color, modifier = Modifier.fillMaxWidth().height(d(3f)))
                                }
                            }
                        }
                    }
                }
                Text("Apps", Modifier.offset(d(160f), d(geometry.appsTop - 40f)), color = textOnGlass, fontSize = (22f * scale).sp)
                val samples = (listOfNotNull(selected) + apps).distinctBy { it.packageName }.take(8)
                val cardShape = launcherAppCardShape(s, scale)
                Row(Modifier.offset(d(170f), d(geometry.appsTop + 8f)), horizontalArrangement = Arrangement.spacedBy(d(s.appSpacingDp))) {
                    repeat(if (samples.isEmpty()) 8 else samples.size) { index ->
                        val app = samples.getOrNull(index)
                        val isFocused = index == 0
                        Column(Modifier.size(d(s.appHeightDp * 16f / 9f), d(s.appHeightDp + 22f)), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.weight(1f).fillMaxWidth().clip(cardShape).then(if (isFocused || s.borderDp > 0f) Modifier.border((if (isFocused) max(2f, s.borderDp) else s.borderDp).times(scale).dp, if (isFocused) s.accent.color else Color.White.copy(alpha = .18f), cardShape) else Modifier), contentAlignment = Alignment.Center) {
                                if (app == null) Icon(Icons.Rounded.Apps, null, tint = s.accent.color, modifier = Modifier.size(d(40f)))
                                else LauncherAppCover(app.packageName, app.icon, s.customIcons[app.packageName], Modifier.fillMaxSize())
                            }
                            Box(Modifier.fillMaxWidth().height((22 * scale).dp), contentAlignment = Alignment.Center) {
                                if (isFocused) Text(app?.label ?: "App", color = textOnGlass, fontSize = (12f * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    return (info.versionName ?: "Sin nombre") to (if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong())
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
            val output = java.io.ByteArrayOutputStream(); val buffer = ByteArray(4096)
            while (true) { val count = input.read(buffer); if (count < 0) break; require(output.size() + count <= 65536); output.write(buffer, 0, count) }
            output.toByteArray()
        }
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        val remoteCode = json.getLong("versionCode"); require(remoteCode > 0)
        if (remoteCode <= installedCode) return "Estás al día." to null
        val destination = json.getString("url"); require(URL(destination).protocol == "https")
        return "Disponible: ${json.optString("versionName", remoteCode.toString())}" to destination
    } finally { connection.disconnect() }
}
