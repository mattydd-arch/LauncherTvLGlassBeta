package dev.liquidglass.tv

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

val Ice = Color(0xFFB1F3E8)
val Muted = Color(0xFFD4DCE5)

data class GlassScene(
    val wallpaper: String?, val widthPx: Int, val heightPx: Int, val scale: Float,
    val origin: IntOffset = IntOffset.Zero,
    val background: (@Composable (Modifier) -> Unit)? = null
)
val LocalGlassScene = staticCompositionLocalOf { GlassScene(null, 1280, 720, 1f) }

/** Color principal para texto sobre cristal según el tema. */
@Composable
fun onGlassPrimary(dark: Boolean): Color =
    if (dark) Color.White else Color(0xFF1B2430)

/** Color secundario para texto sobre cristal según el tema. */
@Composable
fun onGlassSecondary(dark: Boolean): Color =
    if (dark) Muted else Color(0xFF536070)

@Composable
fun Wallpaper(uri: String?, modifier: Modifier = Modifier) {
    Box(modifier.background(Color(0xFF08131F))) {
        Canvas(Modifier.matchParentSize()) {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF285667), Color(0xFF172B48), Color(0xFF080E1A))))
            drawCircle(Brush.radialGradient(listOf(Color(0xFFD5E6D5).copy(alpha=.24f), Color.Transparent),
                center=Offset(size.width*.76f,size.height*.18f), radius=size.width*.28f),
                radius=size.width*.28f, center=Offset(size.width*.76f,size.height*.18f))
            drawCircle(Color(0xFFCADDD5).copy(alpha=.82f), size.height*.037f, Offset(size.width*.76f,size.height*.18f))
            for (layer in 0..3) {
                val path = Path().apply {
                    moveTo(0f,size.height)
                    lineTo(0f,size.height*(.50f+layer*.10f))
                    cubicTo(size.width*.18f,size.height*(.26f+layer*.12f),size.width*.30f,size.height*(.85f-layer*.03f),size.width*.48f,size.height*(.54f+layer*.08f))
                    cubicTo(size.width*.67f,size.height*(.22f+layer*.14f),size.width*.86f,size.height*(.68f+layer*.03f),size.width,size.height*(.47f+layer*.10f))
                    lineTo(size.width,size.height); close()
                }
                drawPath(path, listOf(Color(0xFF214255),Color(0xFF1B3545),Color(0xFF142B38),Color(0xFF0C202B))[layer])
            }
        }
        if (uri != null) AsyncImage(model=uri, contentDescription=null, contentScale=ContentScale.Crop,
            modifier=Modifier.matchParentSize())
    }
}

@Composable
fun BottomWallpaperFade(intensity: Float, modifier: Modifier = Modifier) {
    val alpha = intensity.coerceIn(0f, 1f)
    Box(modifier.background(Brush.verticalGradient(
        0f to Color.Transparent,
        .30f to Color.Transparent,
        .60f to Color.Black.copy(alpha = alpha * .20f),
        .80f to Color.Black.copy(alpha = alpha * .55f),
        1f to Color.Black.copy(alpha = alpha)
    )))
}

@Composable
fun LauncherWallpaper(
    settings: LauncherVisualSettings,
    modifier: Modifier = Modifier,
    originalWallpaper: @Composable (Modifier) -> Unit = { Wallpaper(null, it) }
) {
    Box(modifier) {
        if (settings.background == LauncherBackground.ORIGINAL) originalWallpaper(Modifier.matchParentSize())
        else SettingsWallpaper(settings, Modifier.matchParentSize())
        BottomWallpaperFade(settings.bottomFade, Modifier.matchParentSize())
    }
}

@Composable
fun LauncherClock(
    scale: Float,
    modifier: Modifier = Modifier,
    primary: Color = Color.White,
    secondary: Color = Muted
) {
    val context = LocalContext.current
    val now by produceState(initialValue = LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            delay(15_000L)
        }
    }
    val is24 = remember { android.text.format.DateFormat.is24HourFormat(context) }
    val timeFormatter = remember(is24) {
        DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a", Locale.getDefault())
    }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()) }
    val dateText = remember(now) {
        val formatted = now.format(dateFormatter)
        formatted.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
    }
    Column(modifier, horizontalAlignment = Alignment.End) {
        Text(
            now.format(timeFormatter),
            fontSize = (32 * scale).sp,
            fontWeight = FontWeight.SemiBold,
            color = primary,
            maxLines = 1
        )
        Text(
            dateText,
            fontSize = (14 * scale).sp,
            color = secondary,
            maxLines = 1
        )
    }
}

/**
 * Cristal temático:
 *  - Tema DARK  -> superficie azul/negra translúcida con brillo blanco (aspecto original).
 *  - Tema LIGHT -> superficie blanca/clara translúcida con degradado vertical suave y
 *                  sombra sutil en la parte inferior para dar profundidad.
 *  - API 31+    -> RenderEffect BlurEffect real.
 *  - API 30-    -> se simula el desenfoque con capas de degradados (highlight + glow + shadow)
 *                  y aviso de compatibilidad (respeta transparencia/oscurecimiento y acento).
 */
@Composable
fun GlassPanel(modifier: Modifier = Modifier, radius: Dp = 28.dp, focused: Boolean = false,
               content: @Composable BoxScope.() -> Unit) {
    val scene = LocalGlassScene.current
    val settings = LocalLauncherVisualSettings.current
    val density = LocalDensity.current
    var origin by remember { mutableStateOf(IntOffset.Zero) }
    val shape = RoundedCornerShape(radius)
    val isDark = settings.theme == LauncherTheme.DARK
    val supportsBlur = Build.VERSION.SDK_INT >= 31 && settings.blurDp > 0f

    Box(modifier
        .onGloballyPositioned {
            val p = it.positionInRoot()
            origin = IntOffset(p.x.roundToInt(), p.y.roundToInt())
        }
        .clip(shape)) {
        Layout(content = {
            val backgroundModifier = Modifier.fillMaxSize().graphicsLayer {
                if (Build.VERSION.SDK_INT >= 31 && settings.blurDp > 0f) {
                    val blur = with(density) { (settings.blurDp * scene.scale).dp.toPx() }
                    renderEffect = BlurEffect(blur, blur, TileMode.Clamp)
                } else renderEffect = null
            }
            val background = scene.background
            if (background != null) background(backgroundModifier)
            else LauncherWallpaper(settings, backgroundModifier)
        }, modifier = Modifier.matchParentSize()) { measurables, constraints ->
            val wallpaper = measurables.single().measure(Constraints.fixed(
                scene.widthPx.coerceAtLeast(1), scene.heightPx.coerceAtLeast(1)))
            layout(constraints.maxWidth, constraints.maxHeight) {
                wallpaper.place(scene.origin.x - origin.x, scene.origin.y - origin.y)
            }
        }

        val opacity = 1f - settings.transparency.coerceIn(0f, 1f)
        if (isDark) {
            // --- Cristal oscuro (comportamiento original) ---
            Box(Modifier.matchParentSize().background(Color(0xFF09121E).copy(alpha = opacity)))
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
                Color.White.copy(alpha = (opacity * if (focused) .24f else .14f).coerceIn(0f, 1f)),
                Color.White.copy(alpha = (opacity * .02f).coerceIn(0f, 1f))
            ))))
            if (!supportsBlur) {
                // Simulación de profundidad para API < 31: brillo superior + sombra inferior.
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
                    Color.White.copy(alpha = (opacity * .06f).coerceIn(0f, 1f)),
                    Color.Transparent,
                    Color.Black.copy(alpha = (opacity * .12f).coerceIn(0f, 1f))
                ))))
            }
        } else {
            // --- Cristal claro / blanco translúcido con profundidad ---
            Box(Modifier.matchParentSize().background(
                Color(0xFFEAF2FA).copy(alpha = (opacity * .78f).coerceIn(0f, 1f))))
            // Highlight superior (reflejo de luz)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
                Color.White.copy(alpha = (opacity * if (focused) .55f else .42f).coerceIn(0f, 1f)),
                Color.White.copy(alpha = (opacity * .18f).coerceIn(0f, 1f)),
                Color.Transparent
            ))))
            // Sombra inferior sutil para dar "grosor" al cristal
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
                Color.Transparent,
                Color(0xFF7E93A8).copy(alpha = (opacity * .06f).coerceIn(0f, 1f)),
                Color(0xFF5D7288).copy(alpha = (opacity * .16f).coerceIn(0f, 1f))
            ))))
            if (!supportsBlur) {
                // Bloom difuso adicional para simular el "frosted" sin RenderEffect.
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
                    Color.White.copy(alpha = (opacity * .10f).coerceIn(0f, 1f)),
                    Color.Transparent,
                    Color(0xFF889DB2).copy(alpha = (opacity * .06f).coerceIn(0f, 1f))
                ))))
            }
        }
        content()
        // Borde: acento al enfocar; fino en reposo con el color de acento tenue.
        val borderColorInactive = if (isDark) Color.White.copy(alpha = .38f)
        else Color.White.copy(alpha = .72f)
        val border = (if (focused) maxOf(2f, settings.borderDp) else settings.borderDp) * scene.scale
        if (border > 0f) Box(Modifier.matchParentSize().border(border.dp,
            Brush.linearGradient(listOf(
                if (focused) settings.accent.color else borderColorInactive,
                if (focused) settings.accent.color.copy(alpha = .80f) else settings.accent.color.copy(alpha = .18f))), shape))
    }
}
