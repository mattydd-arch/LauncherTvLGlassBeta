package dev.liquidglass.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.text.format.DateFormat
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

val Ice = Color(0xFFB1F3E8)
val Muted = Color(0xFFD4DCE5)

data class GlassScene(
    val wallpaper: String?, val widthPx: Int, val heightPx: Int, val scale: Float,
    val origin: IntOffset = IntOffset.Zero,
    val background: (@Composable (Modifier) -> Unit)? = null,
    /** Fondo ya desenfocado (pre-generado). Si es null, los paneles usan un tinte sólido. */
    val blurred: ImageBitmap? = null
)
val LocalGlassScene = staticCompositionLocalOf { GlassScene(null, 1280, 720, 1f) }

@Composable
fun onGlassPrimary(dark: Boolean): Color =
    if (dark) Color.White else Color(0xFF1B2430)

@Composable
fun onGlassSecondary(dark: Boolean): Color =
    if (dark) Muted else Color(0xFF536070)

// ---------------------------------------------------------------------------------------------
// Fondo original dibujado como DrawScope (se reutiliza tanto en pantalla como en el blur offscreen)
// ---------------------------------------------------------------------------------------------

internal fun DrawScope.drawOriginalWallpaper() {
    drawRect(Color(0xFF08131F))
    drawRect(Brush.verticalGradient(listOf(Color(0xFF285667), Color(0xFF172B48), Color(0xFF080E1A))))
    drawCircle(
        Brush.radialGradient(
            listOf(Color(0xFFD5E6D5).copy(alpha = .24f), Color.Transparent),
            center = Offset(size.width * .76f, size.height * .18f), radius = size.width * .28f
        ),
        radius = size.width * .28f, center = Offset(size.width * .76f, size.height * .18f)
    )
    drawCircle(Color(0xFFCADDD5).copy(alpha = .82f), size.height * .037f, Offset(size.width * .76f, size.height * .18f))
    for (layer in 0..3) {
        val path = Path().apply {
            moveTo(0f, size.height)
            lineTo(0f, size.height * (.50f + layer * .10f))
            cubicTo(
                size.width * .18f, size.height * (.26f + layer * .12f),
                size.width * .30f, size.height * (.85f - layer * .03f),
                size.width * .48f, size.height * (.54f + layer * .08f)
            )
            cubicTo(
                size.width * .67f, size.height * (.22f + layer * .14f),
                size.width * .86f, size.height * (.68f + layer * .03f),
                size.width, size.height * (.47f + layer * .10f)
            )
            lineTo(size.width, size.height); close()
        }
        drawPath(path, listOf(Color(0xFF214255), Color(0xFF1B3545), Color(0xFF142B38), Color(0xFF0C202B))[layer])
    }
}

internal fun DrawScope.drawBottomFadeOverlay(intensity: Float) {
    val alpha = intensity.coerceIn(0f, 1f)
    if (alpha <= 0f) return
    drawRect(
        Brush.verticalGradient(
            0f to Color.Transparent,
            .30f to Color.Transparent,
            .60f to Color.Black.copy(alpha = alpha * .20f),
            .80f to Color.Black.copy(alpha = alpha * .55f),
            1f to Color.Black.copy(alpha = alpha)
        )
    )
}

private fun DrawScope.drawCenterCrop(image: ImageBitmap) {
    val dstW = size.width.roundToInt().coerceAtLeast(1)
    val dstH = size.height.roundToInt().coerceAtLeast(1)
    val dstAspect = dstW.toFloat() / dstH
    val srcAspect = image.width.toFloat() / image.height
    val srcW: Int
    val srcH: Int
    if (srcAspect > dstAspect) {
        srcH = image.height
        srcW = (image.height * dstAspect).roundToInt().coerceIn(1, image.width)
    } else {
        srcW = image.width
        srcH = (image.width / dstAspect).roundToInt().coerceIn(1, image.height)
    }
    drawImage(
        image,
        srcOffset = IntOffset((image.width - srcW) / 2, (image.height - srcH) / 2),
        srcSize = IntSize(srcW, srcH),
        dstSize = IntSize(dstW, dstH),
        filterQuality = FilterQuality.Low
    )
}

@Composable
fun Wallpaper(uri: String?, modifier: Modifier = Modifier) {
    Box(modifier.background(Color(0xFF08131F))) {
        Canvas(Modifier.matchParentSize()) { drawOriginalWallpaper() }
        if (!uri.isNullOrBlank()) AsyncImage(model = uri, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize())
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

// ---------------------------------------------------------------------------------------------
// Blur PRE-GENERADO (sin RenderEffect en tiempo real): se renderiza el fondo elegido a baja
// resolución, se le aplica un box-blur triple una sola vez y se recorta por panel al dibujar.
// ---------------------------------------------------------------------------------------------

private const val BACKDROP_WIDTH = 320

private data class BackdropKey(
    val background: LauncherBackground,
    val wallpaperUri: String?,
    val blurDp: Float,
    val bottomFade: Float,
    val aspect: Int
)

private val backdropCache = LruCache<BackdropKey, ImageBitmap>(6)

@Composable
fun rememberBlurredBackdrop(settings: LauncherVisualSettings, widthPx: Int, heightPx: Int): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    val key = remember(settings.background, settings.wallpaperUri, settings.blurDp, settings.bottomFade, widthPx, heightPx) {
        BackdropKey(
            background = settings.background,
            wallpaperUri = settings.wallpaperUri.takeIf { settings.background == LauncherBackground.CUSTOM },
            blurDp = settings.blurDp,
            bottomFade = settings.bottomFade,
            aspect = (heightPx * 1000L / max(widthPx, 1)).toInt().coerceAtLeast(1)
        )
    }
    var current by remember { mutableStateOf<ImageBitmap?>(backdropCache.get(key)) }
    LaunchedEffect(key) {
        val cached = backdropCache.get(key)
        if (cached != null) {
            current = cached
            return@LaunchedEffect
        }
        delay(80) // evita regenerar mientras se arrastra un slider
        val rendered = withContext(Dispatchers.Default) { runCatching { renderBackdrop(context, key) }.getOrNull() }
        if (rendered != null) {
            backdropCache.put(key, rendered)
            current = rendered
        }
    }
    return current
}

private suspend fun renderBackdrop(context: Context, key: BackdropKey): ImageBitmap {
    val w = BACKDROP_WIDTH
    val h = (w * key.aspect / 1000f).roundToInt().coerceIn(1, 1024)
    val custom = key.wallpaperUri?.let { loadWallpaperBitmap(context, it) }
    val target = ImageBitmap(w, h)
    val canvas = androidx.compose.ui.graphics.Canvas(target)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, Size(w.toFloat(), h.toFloat())) {
        when (key.background) {
            LauncherBackground.ORIGINAL -> drawOriginalWallpaper()
            else -> {
                drawRect(Brush.linearGradient(backgroundGradientColors(key.background)))
                if (key.background == LauncherBackground.CUSTOM && custom != null) drawCenterCrop(custom)
            }
        }
        drawBottomFadeOverlay(key.bottomFade)
    }
    blurBitmapInPlace(target.asAndroidBitmap(), key.blurDp * w / 1280f)
    return target
}

private suspend fun loadWallpaperBitmap(context: Context, uri: String): ImageBitmap? {
    val request = ImageRequest.Builder(context)
        .data(uri)
        .size(640, 360)
        .scale(Scale.FILL)
        .allowHardware(false)
        .build()
    val drawable = (context.imageLoader.execute(request) as? SuccessResult)?.drawable ?: return null
    val bitmap: Bitmap = (drawable as? BitmapDrawable)?.bitmap ?: run {
        val bw = drawable.intrinsicWidth.takeIf { it > 0 } ?: 640
        val bh = drawable.intrinsicHeight.takeIf { it > 0 } ?: 360
        Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { bmp ->
            val c = android.graphics.Canvas(bmp)
            drawable.setBounds(0, 0, bw, bh)
            drawable.draw(c)
        }
    }
    return bitmap.asImageBitmap()
}

private fun blurBitmapInPlace(bitmap: Bitmap, radius: Float) {
    val r = radius.roundToInt()
    if (r < 1) return
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    val temp = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    repeat(3) {
        boxBlurPass(pixels, temp, w, h, r, horizontal = true)
        boxBlurPass(temp, pixels, w, h, r, horizontal = false)
    }
    bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
}

private fun boxBlurPass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
    val lines = if (horizontal) h else w
    val len = if (horizontal) w else h
    val stride = if (horizontal) 1 else w
    val lineStride = if (horizontal) w else 1
    val div = 2 * r + 1
    for (line in 0 until lines) {
        val base = line * lineStride
        var a = 0
        var rr = 0
        var g = 0
        var b = 0
        for (i in -r..r) {
            val c = src[base + i.coerceIn(0, len - 1) * stride]
            a += c ushr 24
            rr += (c shr 16) and 255
            g += (c shr 8) and 255
            b += c and 255
        }
        for (i in 0 until len) {
            dst[base + i * stride] = ((a / div) shl 24) or ((rr / div) shl 16) or ((g / div) shl 8) or (b / div)
            val add = src[base + (i + r + 1).coerceAtMost(len - 1) * stride]
            val sub = src[base + (i - r).coerceAtLeast(0) * stride]
            a += (add ushr 24) - (sub ushr 24)
            rr += ((add shr 16) and 255) - ((sub shr 16) and 255)
            g += ((add shr 8) and 255) - ((sub shr 8) and 255)
            b += (add and 255) - (sub and 255)
        }
    }
}

/** Dibuja la porción del fondo desenfocado que queda detrás del panel (recorte, sin blur en vivo). */
@Composable
internal fun BlurredBackdropCanvas(
    blurred: ImageBitmap,
    scene: GlassScene,
    panelOrigin: () -> IntOffset,
    modifier: Modifier = Modifier
) {
    Canvas(modifier) {
        val origin = panelOrigin()
        val sx = blurred.width / max(scene.widthPx, 1).toFloat()
        val sy = blurred.height / max(scene.heightPx, 1).toFloat()
        val dstW = size.width.roundToInt().coerceAtLeast(1)
        val dstH = size.height.roundToInt().coerceAtLeast(1)
        val srcX = ((origin.x - scene.origin.x) * sx).roundToInt().coerceIn(0, blurred.width - 1)
        val srcY = ((origin.y - scene.origin.y) * sy).roundToInt().coerceIn(0, blurred.height - 1)
        val srcW = (dstW * sx).roundToInt().coerceIn(1, blurred.width - srcX)
        val srcH = (dstH * sy).roundToInt().coerceIn(1, blurred.height - srcY)
        drawImage(
            blurred,
            srcOffset = IntOffset(srcX, srcY),
            srcSize = IntSize(srcW, srcH),
            dstSize = IntSize(dstW, dstH),
            filterQuality = FilterQuality.Low
        )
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
            val millisUntilNextMinute = ((60 - value.second) * 1000L - value.nano / 1_000_000L)
                .coerceIn(1_000L, 60_000L)
            delay(millisUntilNextMinute)
        }
    }
    val locale = remember { Locale.getDefault() }
    val is24 = remember(context, now.minute) { DateFormat.is24HourFormat(context) }
    val timeFormatter = remember(is24, locale) {
        DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a", locale)
    }
    val dateFormatter = remember(locale) { DateTimeFormatter.ofPattern("EEE d MMM", locale) }
    val dateText = remember(now, dateFormatter, locale) {
        val formatted = now.format(dateFormatter)
        formatted.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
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

@Composable
fun GlassPanel(modifier: Modifier = Modifier, radius: Dp = 28.dp, focused: Boolean = false,
               content: @Composable BoxScope.() -> Unit) {
    val scene = LocalGlassScene.current
    val settings = LocalLauncherVisualSettings.current
    var origin by remember { mutableStateOf(IntOffset.Zero) }
    val shape = RoundedCornerShape(radius)
    val isDark = settings.theme == LauncherTheme.DARK
    val blurred = scene.blurred

    val opacity = if (blurred != null) (1f - settings.transparency).coerceIn(0.3f, 0.9f)
                  else (1f - settings.transparency).coerceIn(0.85f, 1f)

    Box(modifier
        .onGloballyPositioned {
            val p = it.positionInRoot()
            origin = IntOffset(p.x.roundToInt(), p.y.roundToInt())
        }
        .clip(shape)) {

        if (blurred != null) {
            BlurredBackdropCanvas(blurred, scene, { origin }, Modifier.matchParentSize())
        }

        if (isDark) {
            Box(Modifier.matchParentSize().background(Color(0xFF12141A).copy(alpha = opacity)))
        } else {
            Box(Modifier.matchParentSize().background(Color(0xFFF0F4F8).copy(alpha = opacity)))
        }

        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
            Color.White.copy(alpha = if (focused) 0.15f else 0.05f),
            Color.Transparent
        ))))

        content()

        val borderColorInactive = if (isDark) Color.White.copy(alpha = .15f) else Color.White.copy(alpha = .5f)
        val border = (if (focused) maxOf(2f, settings.borderDp) else settings.borderDp) * scene.scale
        if (border > 0f) {
            Box(Modifier.matchParentSize().border(border.dp,
                if (focused) settings.accent.color else borderColorInactive, shape))
        }
    }
}

/**
 * Brillo "liquid glass": degradado vertical (luz arriba, sombra suave abajo) + dos reflejos
 * especulares muy tenues en esquinas opuestas. Se calcula una sola vez por tamaño (drawWithCache).
 */
internal fun Modifier.glassSheen(): Modifier = drawWithCache {
    val vertical = Brush.verticalGradient(
        0f to Color.White.copy(alpha = .10f),
        .30f to Color.White.copy(alpha = .02f),
        .60f to Color.Transparent,
        1f to Color.Black.copy(alpha = .12f)
    )
    val specularTop = Brush.radialGradient(
        listOf(Color.White.copy(alpha = .12f), Color.Transparent),
        center = Offset(size.width * .12f, 0f), radius = size.width * .55f
    )
    val specularBottom = Brush.radialGradient(
        listOf(Color.White.copy(alpha = .05f), Color.Transparent),
        center = Offset(size.width * .95f, size.height), radius = size.width * .40f
    )
    onDrawBehind {
        drawRect(vertical)
        drawRect(specularTop)
        drawRect(specularBottom)
    }
}

/** Borde fino NEUTRO con luz: más brillante en la esquina superior izquierda y tenue en el resto. Nunca usa el acento. */
internal fun Modifier.glassEdge(radius: Dp, width: Dp = 1.dp): Modifier = drawWithCache {
    val w = width.toPx()
    val r = (radius.toPx() - w / 2f).coerceAtLeast(0f)
    val brush = Brush.linearGradient(
        0f to Color.White.copy(alpha = .55f),
        .25f to Color.White.copy(alpha = .16f),
        .60f to Color.White.copy(alpha = .05f),
        .85f to Color.White.copy(alpha = .16f),
        1f to Color.White.copy(alpha = .30f),
        start = Offset.Zero, end = Offset(size.width, size.height)
    )
    onDrawBehind {
        drawRoundRect(
            brush,
            topLeft = Offset(w / 2f, w / 2f),
            size = Size(size.width - w, size.height - w),
            cornerRadius = CornerRadius(r),
            style = Stroke(w)
        )
    }
}

/**
 * Panel "frosted / liquid glass" para Ajustes: backdrop pre-desenfocado + tinte + brillos + borde neutro.
 * [borderColor] se conserva solo por compatibilidad con otros llamadores y se ignora a propósito.
 */
@Composable
fun FrostedPanel(
    modifier: Modifier = Modifier,
    radius: Dp = 16.dp,
    tint: Color = Color(0xFF05070B),
    tintAlpha: Float = .70f,
    @Suppress("UNUSED_PARAMETER") borderColor: Color = Color.Unspecified,
    borderWidth: Dp = 1.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val scene = LocalGlassScene.current
    var origin by remember { mutableStateOf(IntOffset.Zero) }
    val shape = RoundedCornerShape(radius)
    val blurred = scene.blurred

    Box(modifier
        .onGloballyPositioned {
            val p = it.positionInRoot()
            origin = IntOffset(p.x.roundToInt(), p.y.roundToInt())
        }
        .clip(shape)) {
        if (blurred != null) {
            BlurredBackdropCanvas(blurred, scene, { origin }, Modifier.matchParentSize())
        }
        Box(Modifier.matchParentSize().background(tint.copy(alpha = if (blurred != null) tintAlpha else max(tintAlpha, .92f))))
        Box(Modifier.matchParentSize().glassSheen())
        content()
        if (borderWidth > 0.dp) {
            Box(Modifier.matchParentSize().glassEdge(radius, borderWidth))
        }
    }
}
