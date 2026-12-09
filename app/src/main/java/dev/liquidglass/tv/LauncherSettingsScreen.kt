@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package dev.liquidglass.tv

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

// Archivo independiente: no necesita conocer TvApp ni la implementación de GlassPanel.
enum class LauncherAccent(val title: String, val color: Color) {
    GREEN("Verde", Color(0xFFA5D6A7)),
    AMBER("Ámbar cálido", Color(0xFFFFCC80)),
    CYAN("Azul / cian", Color(0xFF80DEEA)),
    LAVENDER("Lavanda", Color(0xFFCEB9FF))
}
enum class LauncherBackground(val title: String) {
    ORIGINAL("Original del launcher"), FOREST("Bosque"), SUNSET("Atardecer"),
    OCEAN("Océano"), NIGHT("Noche lavanda"), CUSTOM("Imagen propia")
}
enum class LauncherIconShape(val title: String) {
    ROUNDED("Cuadrado redondeado"), CIRCLE("Círculo"), SQUARE("Cuadrado");
    fun shape(): Shape = when (this) {
        ROUNDED -> RoundedCornerShape(24)
        CIRCLE -> CircleShape
        SQUARE -> RoundedCornerShape(0.dp)
    }
}
data class LauncherVisualSettings(
    val accent: LauncherAccent = LauncherAccent.CYAN,
    val background: LauncherBackground = LauncherBackground.ORIGINAL,
    val wallpaperUri: String? = null,
    // Transparencia 0 = opaco; 1 = transparente. Es la superficie, no el contenido.
    val transparency: Float = .65f,
    val borderDp: Float = 1f,
    val cornerDp: Float = 27f,
    val animations: Boolean = true,
    val includeMobile: Boolean = false,
    val iconShape: LauncherIconShape = LauncherIconShape.ROUNDED,
    val customIcons: Map<String, String> = emptyMap()
)
data class LauncherSettingsApp(val packageName: String, val label: String, val icon: Any?)

/** Archivo exclusivo de ajustes; no borra favoritos ni otros datos del launcher. */
class LauncherSettingsStore(context: Context, legacyMobile: Boolean = false, legacyWallpaper: String? = null) {
    private val preferences = context.applicationContext.getSharedPreferences("launcher_visual_settings", Context.MODE_PRIVATE)
    init {
        if (!preferences.contains("schema")) {
            preferences.edit().putInt("schema", 1).putBoolean("mobile", legacyMobile)
                .putString("wallpaper", legacyWallpaper)
                .putString("background", if (legacyWallpaper == null) "ORIGINAL" else "CUSTOM").apply()
        }
    }
    private inline fun <reified T : Enum<T>> enum(key: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == preferences.getString(key, default.name) } ?: default
    fun read(): LauncherVisualSettings {
        val icons = runCatching {
            val json = JSONObject(preferences.getString("icons", "{}") ?: "{}")
            buildMap<String, String> { json.keys().forEach { key ->
                json.optString(key).takeIf { it.isNotBlank() }?.let { put(key, it) }
            } }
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
            iconShape = enum("shape", LauncherIconShape.ROUNDED), customIcons = icons
        )
    }
    fun write(s: LauncherVisualSettings) {
        preferences.edit().putString("accent", s.accent.name).putString("background", s.background.name)
            .putString("wallpaper", s.wallpaperUri).putFloat("transparency", s.transparency.coerceIn(0f, 1f))
            .putFloat("border", s.borderDp.coerceIn(0f, 3f)).putFloat("corner", s.cornerDp.coerceIn(0f, 48f))
            .putBoolean("animations", s.animations).putBoolean("mobile", s.includeMobile)
            .putString("shape", s.iconShape.name).putString("icons", JSONObject(s.customIcons).toString()).apply()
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

/** La misma superficie se usa en la vista previa y en el launcher real.
 * Cristal translúcido sin blur: compatible con API 26; no simula un shader Liquid Glass.
 */
@Composable
fun SettingsGlassPanel(
    modifier: Modifier = Modifier,
    radius: Dp = LocalLauncherVisualSettings.current.cornerDp.dp,
    focused: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val s = LocalLauncherVisualSettings.current
    val scale by animateFloatAsState(if (focused) 1.035f else 1f,
        animationSpec = tween(if (s.animations) 140 else 0), label = "glassFocus")
    val shape = RoundedCornerShape(radius)
    Box(modifier.graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(shape)
        .background(Color(0xFF17212B).copy(alpha = 1f - s.transparency))
        .then(if (s.borderDp > 0f) Modifier.border(s.borderDp.dp,
            if (focused) s.accent.color else s.accent.color.copy(alpha = .55f), shape) else Modifier)
        // Mantiene una señal de foco incluso si el grosor es cero.
        .then(if (focused) Modifier.background(s.accent.color.copy(alpha = .14f)) else Modifier), content = content)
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
            AsyncImage(ImageRequest.Builder(context).data(settings.wallpaperUri).size(1920, 1080).build(),
                contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        }
    }
}

@Composable
fun LauncherSettingsScreen(
    store: LauncherSettingsStore,
    apps: List<LauncherSettingsApp>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    // HTTPS JSON: {"versionCode":42,"versionName":"1.2.0","url":"https://..."}
    updateManifestUrl: String? = null,
    originalWallpaper: @Composable (Modifier) -> Unit = { SettingsWallpaper(LauncherVisualSettings(), it) }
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
    // Solo se liberan permisos concedidos por esta pantalla y ya no referenciados.
    fun releaseUnused(old: LauncherVisualSettings, new: LauncherVisualSettings) {
        val retained = new.customIcons.values.toSet() + listOfNotNull(new.wallpaperUri)
        (old.customIcons.values.toSet() + listOfNotNull(old.wallpaperUri)).minus(retained).forEach { value ->
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(value), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }
    fun save(value: LauncherVisualSettings) { val old = store.read(); update(value); releaseUnused(old, value) }
    fun launchIntent(intent: Intent) {
        runCatching { context.startActivity(intent) }.onFailure { toast("No hay una aplicación compatible para abrir esta opción.") }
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
                .onSuccess { val latest = store.read(); save(latest.copy(customIcons = latest.customIcons + (pkg to uri.toString()))) }
                .onFailure { toast("No se pudo conservar el acceso al ícono.") }
        }
    }
    val version = remember(context) { installedLauncherVersion(context) }
    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) { firstFocus.requestFocus() }
    val scheme = darkColorScheme(primary = settings.accent.color, secondary = settings.accent.color,
        onPrimary = Color(0xFF14201D), background = Color(0xFF101318), surface = Color(0xFF1A1F26),
        onSurface = Color(0xFFE6E9EF), onSurfaceVariant = Color(0xFFBCC4CF))
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalLauncherVisualSettings provides settings) {
            Surface(modifier.fillMaxSize(), color = scheme.background) {
                // La vista previa es hermana del área desplazable: nunca se desplaza con los controles.
                Row(Modifier.fillMaxSize().padding(24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.weight(1.25f).fillMaxHeight()) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            SettingsAction(Icons.Rounded.ArrowBack, "Volver", "Los cambios se guardan automáticamente",
                                Modifier.weight(1f).focusRequester(firstFocus), onClick = onBack)
                        }
                        Spacer(Modifier.height(12.dp))
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            SettingsGroup("1. Pantalla y aspecto (Liquid Glass & Material You)") {
                                CycleSetting(Icons.Rounded.Palette, "Tema / color de acento", settings.accent.title,
                                    LauncherAccent.entries.toList(), settings.accent) { update(settings.copy(accent = it)) }
                                CycleSetting(Icons.Rounded.Wallpaper, "Fondo integrado", settings.background.title,
                                    LauncherBackground.entries.filter { it != LauncherBackground.CUSTOM }, settings.background) {
                                    // Conserva la imagen propia para volver a seleccionarla.
                                    update(settings.copy(background = it))
                                }
                                SettingsAction(Icons.Rounded.Image, "Elegir imagen propia", "Desde el dispositivo · acceso persistente") {
                                    runCatching { wallpaperPicker.launch(arrayOf("image/*")) }
                                        .onFailure { toast("Este TV no tiene selector de documentos. Instala uno compatible con Storage Access Framework.") }
                                }
                                if (settings.wallpaperUri != null) SettingsAction(Icons.Rounded.Image, "Usar imagen guardada", "Volver al último fondo propio") {
                                    update(settings.copy(background = LauncherBackground.CUSTOM))
                                }
                                StepSetting(Icons.Rounded.Opacity, "Transparencia", "${(settings.transparency * 100).toInt()} %", settings.transparency, 0f, 1f, .05f) {
                                    update(settings.copy(transparency = it))
                                }
                                StepSetting(Icons.Rounded.BorderStyle, "Grosor de borde", String.format(Locale.ROOT, "%.2f dp", settings.borderDp), settings.borderDp, 0f, 3f, .25f) {
                                    update(settings.copy(borderDp = it))
                                }
                                StepSetting(Icons.Rounded.RoundedCorner, "Redondeo de esquinas", "${settings.cornerDp.toInt()} dp", settings.cornerDp, 0f, 48f, 2f) {
                                    update(settings.copy(cornerDp = it))
                                }
                                ToggleSetting(Icons.Rounded.Animation, "Animaciones", "Transición del foco en tarjetas", settings.animations) { update(settings.copy(animations = it)) }
                            }
                            SettingsGroup("2. Aplicaciones e íconos") {
                                ToggleSetting(Icons.Rounded.Apps, "Incluir apps móviles", "Algunas requieren ratón o no admiten mando", settings.includeMobile) { update(settings.copy(includeMobile = it)) }
                                CycleSetting(Icons.Rounded.Category, "Forma de los íconos", settings.iconShape.title,
                                    LauncherIconShape.entries.toList(), settings.iconShape) { update(settings.copy(iconShape = it)) }
                                SettingsControl(Icons.Rounded.Apps, "Aplicación a personalizar", selectedApp?.label ?: "No hay aplicaciones",
                                    onPrevious = {
                                        if (orderedApps.isNotEmpty()) selectedPackage = orderedApps[Math.floorMod(orderedApps.indexOf(selectedApp) - 1, orderedApps.size)].packageName
                                    }, onNext = {
                                        if (orderedApps.isNotEmpty()) selectedPackage = orderedApps[(orderedApps.indexOf(selectedApp) + 1) % orderedApps.size].packageName
                                    }, enabled = orderedApps.isNotEmpty())
                                SettingsAction(Icons.Rounded.Edit, "Asignar ícono personalizado", selectedApp?.packageName ?: "Selecciona una aplicación",
                                    enabled = selectedApp != null) {
                                    pendingIconPackage = selectedApp?.packageName
                                    runCatching { iconPicker.launch(arrayOf("image/*")) }.onFailure {
                                        pendingIconPackage = null; toast("No hay selector de documentos compatible en este TV.")
                                    }
                                }
                                SettingsAction(Icons.Rounded.Restore, "Restablecer ícono original", "Solo cambia la aplicación seleccionada",
                                    enabled = selectedApp?.packageName in settings.customIcons.keys) {
                                    selectedApp?.let { save(settings.copy(customIcons = settings.customIcons - it.packageName)) }
                                }
                            }
                            SettingsGroup("3. Sistema, respaldo y actualizaciones") {
                                SettingsAction(Icons.Rounded.Restore, "Restablecer configuración", "Restablece apariencia, filtros e íconos; conserva favoritos") { resetConfirmation = true }
                                Text("Versión instalada: ${version.first} (${version.second})", Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                                SettingsAction(Icons.Rounded.SystemUpdate, if (checking) "Comprobando…" else "Comprobar actualizaciones", status, enabled = !checking) {
                                    if (updateManifestUrl == null) {
                                        status = "Sin servidor configurado. Consulta la ficha de la tienda."
                                    } else {
                                        checking = true; availableUrl = null
                                        scope.launch {
                                            try {
                                                val result = withContext(Dispatchers.IO) { fetchLauncherUpdate(updateManifestUrl, version.second) }
                                                status = result.first; availableUrl = result.second
                                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (_: Exception) { status = "No se pudo comprobar. Revisa la conexión y el servidor HTTPS." } finally { checking = false }
                                        }
                                    }
                                }
                                availableUrl?.let { url -> SettingsAction(Icons.Rounded.OpenInNew, "Abrir actualización", "Abre la página HTTPS; no instala APK automáticamente") {
                                    launchIntent(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                } }
                                SettingsAction(Icons.Rounded.Shop, "Ver ficha en Google Play", "Disponibilidad según cómo distribuyas tu app") {
                                    val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${context.packageName}"))
                                    runCatching { context.startActivity(market) }.onFailure {
                                        launchIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${context.packageName}")))
                                    }
                                }
                                Text("SharedPreferences guarda los ajustes localmente. Esta pantalla no exporta respaldos ni sustituye la copia de seguridad del sistema.",
                                    Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                            }
                        }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Vista previa en vivo", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        Text("Siempre visible · cada cambio se aplica al instante", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                        LauncherLivePreview(settings, selectedApp, orderedApps, Modifier.weight(1f).fillMaxWidth(), originalWallpaper)
                        Text("↑ ↓ Navegar   ·   ← → Ajustar   ·   OK Cambiar   ·   Atrás Volver",
                            style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                }
            }
            if (resetConfirmation) AlertDialog(onDismissRequest = { resetConfirmation = false },
                title = { Text("¿Restablecer configuración?") },
                text = { Text("Se eliminarán los fondos e íconos personalizados guardados en estos ajustes. No se desinstalarán aplicaciones ni se borrarán favoritos.") },
                confirmButton = { Button(onClick = { save(LauncherVisualSettings()); resetConfirmation = false }) { Text("Restablecer") } },
                dismissButton = { OutlinedButton(onClick = { resetConfirmation = false }) { Text("Cancelar") } })
        }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().border(1.dp, Color(0xFF46505E), RoundedCornerShape(20.dp))
        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(20.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, Modifier.padding(8.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
private fun SettingsAction(icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier,
    enabled: Boolean = true, trailing: @Composable (() -> Unit)? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.clip(shape)
        .background(if (focused) colors.primary.copy(alpha = .16f) else Color.Transparent)
        .border(2.dp, if (focused) colors.primary else Color.Transparent, shape)
        .semantics { role = Role.Button; contentDescription = "$title. $subtitle" }
        .clickable(enabled = enabled, onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = colors.primary.copy(alpha = if (enabled) 1f else .4f), modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface.copy(alpha = if (enabled) 1f else .4f))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) trailing() else Icon(Icons.Rounded.ChevronRight, null, tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun SettingsControl(icon: ImageVector, title: String, value: String, onPrevious: () -> Unit,
    onNext: () -> Unit, enabled: Boolean = true) {
    SettingsAction(icon, title, "$value · ← / → para ajustar", enabled = enabled,
        modifier = Modifier.onPreviewKeyEvent { event ->
            if (enabled && event.type == KeyEventType.KeyDown) when (event.key) {
                Key.DirectionLeft -> { onPrevious(); true }
                Key.DirectionRight -> { onNext(); true }
                else -> false
            } else false
        }, trailing = { Text("‹  ›", color = MaterialTheme.colorScheme.primary) }, onClick = onNext)
}
@Composable
private fun <T> CycleSetting(icon: ImageVector, title: String, value: String, options: List<T>, selected: T, onChange: (T) -> Unit) {
    SettingsControl(icon, title, value,
        onPrevious = { onChange(options[Math.floorMod(options.indexOf(selected) - 1, options.size)]) },
        onNext = { onChange(options[(options.indexOf(selected) + 1) % options.size]) })
}
@Composable
private fun StepSetting(icon: ImageVector, title: String, label: String, value: Float, min: Float, max: Float, step: Float, onChange: (Float) -> Unit) {
    SettingsControl(icon, title, label,
        onPrevious = { onChange((value - step).coerceIn(min, max)) },
        onNext = { onChange((value + step).coerceIn(min, max)) })
}
@Composable
private fun ToggleSetting(icon: ImageVector, title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingsAction(icon, title, "$subtitle · ${if (checked) "Activado" else "Desactivado"}",
        trailing = { Switch(checked = checked, onCheckedChange = null) }, onClick = { onChange(!checked) })
}

@Composable
private fun LauncherLivePreview(s: LauncherVisualSettings, selected: LauncherSettingsApp?, apps: List<LauncherSettingsApp>,
    modifier: Modifier, originalWallpaper: @Composable (Modifier) -> Unit) {
    Box(modifier.clip(RoundedCornerShape(20.dp)).border(1.dp, Color(0xFF46505E), RoundedCornerShape(20.dp))) {
        if (s.background == LauncherBackground.ORIGINAL) originalWallpaper(Modifier.fillMaxSize())
        else SettingsWallpaper(s, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsGlassPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp)) {
                    Text("Tu Android TV", style = MaterialTheme.typography.titleLarge, color = Color.White)
                    Text("Liquid Glass & Material You", style = MaterialTheme.typography.bodySmall, color = Color(0xFFE1E5EC))
                }
            }
            SettingsGlassPanel(Modifier.fillMaxWidth().weight(1f)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Rounded.PlayCircle, null, tint = s.accent.color, modifier = Modifier.size(40.dp))
                    Text("Continuar viendo", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Text("Superficies, bordes y esquinas reales", color = Color(0xFFE1E5EC), style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(progress = { .55f }, color = s.accent.color, modifier = Modifier.fillMaxWidth())
                }
            }
            val samples = (listOfNotNull(selected) + apps).distinctBy { it.packageName }.take(3)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (samples.isEmpty()) {
                    SettingsGlassPanel(Modifier.weight(1f).height(112.dp)) {
                        Icon(Icons.Rounded.Apps, null, tint = s.accent.color, modifier = Modifier.align(Alignment.Center).size(44.dp).clip(s.iconShape.shape()))
                    }
                } else samples.forEach { app ->
                    var focused by remember(app.packageName) { mutableStateOf(false) }
                    SettingsGlassPanel(Modifier.weight(1f).height(124.dp).onFocusChanged { focused = it.isFocused }
                        .clickable { /* Permite ensayar la animación con el mando sin abrir apps. */ }, focused = focused) {
                        Column(Modifier.fillMaxSize().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AsyncImage(s.customIcons[app.packageName] ?: app.icon, null,
                                modifier = Modifier.size(56.dp).clip(s.iconShape.shape()).background(s.accent.color.copy(alpha = .15f)),
                                contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                            Text(app.label, color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
private fun installedLauncherVersion(context: Context): Pair<String, Long> {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    return (info.versionName ?: "Sin nombre") to if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
}

/** Solo consulta metadatos, sin descarga ni instalación. Se ejecuta en Dispatchers.IO. */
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
