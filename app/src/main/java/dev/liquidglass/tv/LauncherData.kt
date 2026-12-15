package dev.liquidglass.tv

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import java.util.Locale

data class TvApp(val packageName: String, val label: String, val icon: Drawable?, val isGame: Boolean)
data class WatchItem(val id: String, val title: String, val subtitle: String, val platform: String,
                     val progress: Float, val accent: Long, val packageName: String? = null,
                     val deepLink: String? = null)

/** Replace this provider with an authorized integration; other apps' private history is not queried. */
interface ContinueWatchingProvider { suspend fun load(): List<WatchItem> }
class DemoContinueWatchingProvider : ContinueWatchingProvider {
    override suspend fun load() = listOf(
        WatchItem("demo-1", "Horizontes", "Episodio 4 · 22 min restantes", "Contenido de demostración", .64f, 0xFF8FD6D1),
        WatchItem("demo-2", "Órbita", "Episodio 2 · 38 min restantes", "Contenido de demostración", .32f, 0xFFC8AFEE),
        WatchItem("demo-3", "El viaje", "Película · 46 min restantes", "Contenido de demostración", .48f, 0xFFEAC592)
    )
}

class LauncherPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    var name: String
        get() = prefs.getString("name", "Andy") ?: "Andy"
        set(value) { prefs.edit().putString("name", value.trim().take(40)).apply() }
    var subtitle: String
        get() = prefs.getString("subtitle", "Tu próximo momento empieza aquí.") ?: ""
        set(value) { prefs.edit().putString("subtitle", value.take(100)).apply() }
    var wallpaper: String?
        get() = prefs.getString("wallpaper", null)
        set(value) { prefs.edit().putString("wallpaper", value).apply() }
    var includeMobile: Boolean
        get() = prefs.getBoolean("includeMobile", false)
        set(value) { prefs.edit().putBoolean("includeMobile", value).apply() }
    var favorites: List<String>
        get() = runCatching {
            val array = JSONArray(prefs.getString("favorites", "[]"))
            (0 until array.length()).map { array.getString(it) }.distinct()
        }.getOrDefault(emptyList())
        set(value) { prefs.edit().putString("favorites", JSONArray(value.distinct()).toString()).apply() }
}

@Suppress("DEPRECATION")
fun discoverApps(context: Context, includeMobile: Boolean): List<TvApp> {
    val pm = context.packageManager
    val categories = if (includeMobile) listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
                     else listOf(Intent.CATEGORY_LEANBACK_LAUNCHER)
    val queryFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PackageManager.MATCH_ALL else 0
    return categories.flatMap { category ->
        val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
        runCatching { pm.queryIntentActivities(intent, queryFlags) }.getOrDefault(emptyList())
    }.mapNotNull { info ->
        val ai = info.activityInfo?.applicationInfo ?: return@mapNotNull null
        if (ai.packageName == context.packageName || !ai.enabled || !info.activityInfo.enabled) return@mapNotNull null
        val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(ai.packageName)
        val icon = runCatching { info.loadIcon(pm) }.getOrNull()
        TvApp(
            packageName = ai.packageName,
            label = label,
            icon = icon,
            isGame = ai.category == ApplicationInfo.CATEGORY_GAME || (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0
        )
    }.distinctBy { it.packageName }.sortedBy { it.label.lowercase(Locale.ROOT) }
}

fun orderApps(apps: List<TvApp>, favorites: List<String>): List<TvApp> {
    val ranks = favorites.withIndex().associate { it.value to it.index }
    return apps.sortedWith(compareBy<TvApp> { ranks[it.packageName] ?: Int.MAX_VALUE }
        .thenBy { it.label.lowercase(Locale.ROOT) })
}

fun moveFavorite(items: List<String>, packageName: String, delta: Int): List<String> {
    val index = items.indexOf(packageName)
    if (index < 0) return items
    val target = (index + delta).coerceIn(0, items.lastIndex)
    return items.toMutableList().apply { removeAt(index); add(target, packageName) }
}

fun openApp(context: Context, app: TvApp): Boolean = runCatching {
    val pm = context.packageManager
    val intent = pm.getLeanbackLaunchIntentForPackage(app.packageName)
        ?: pm.getLaunchIntentForPackage(app.packageName)
        ?: return false
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
}.getOrDefault(false)

fun openWatchItem(context: Context, item: WatchItem): Boolean = runCatching {
    val intent = item.deepLink
        ?.takeIf { it.isNotBlank() }
        ?.let { Intent(Intent.ACTION_VIEW, Uri.parse(it)) }
        ?: item.packageName
            ?.takeIf { it.isNotBlank() }
            ?.let { context.packageManager.getLeanbackLaunchIntentForPackage(it) }
        ?: return false
    item.packageName?.takeIf { it.isNotBlank() }?.let { intent.setPackage(it) }
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
}.getOrDefault(false)
