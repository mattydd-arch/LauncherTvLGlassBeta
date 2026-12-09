package dev.liquidglass.tv

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import kotlin.math.roundToInt

val Ice = Color(0xFFB1F3E8)
val Muted = Color(0xFFD4DCE5)
data class GlassScene(val wallpaper: String?, val widthPx: Int, val heightPx: Int, val scale: Float)
val LocalGlassScene = staticCompositionLocalOf { GlassScene(null, 1280, 720, 1f) }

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
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha=.06f),Color.Black.copy(alpha=.38f)))))
    }
}

/** Only the wallpaper is blurred; foreground text, icons and progress remain sharp. */
@Composable
fun GlassPanel(modifier: Modifier = Modifier, radius: Dp = 28.dp, focused: Boolean = false,
               content: @Composable BoxScope.() -> Unit) {
    val scene = LocalGlassScene.current
    val density = LocalDensity.current
    var origin by remember { mutableStateOf(IntOffset.Zero) }
    val shape = RoundedCornerShape(radius)
    Box(modifier
        .onGloballyPositioned { val p=it.positionInRoot(); origin=IntOffset(p.x.roundToInt(),p.y.roundToInt()) }
        .clip(shape)) {
        Layout(content = {
            Wallpaper(scene.wallpaper, Modifier.fillMaxSize().graphicsLayer {
                if (Build.VERSION.SDK_INT >= 31) {
                    val blur = with(density) { (18f * scene.scale).dp.toPx() }
                    renderEffect = BlurEffect(blur, blur, TileMode.Clamp)
                }
            })
        }, modifier=Modifier.matchParentSize()) { measurables, constraints ->
            val background = measurables.single().measure(Constraints.fixed(scene.widthPx.coerceAtLeast(1),scene.heightPx.coerceAtLeast(1)))
            layout(constraints.maxWidth,constraints.maxHeight) { background.place(-origin.x,-origin.y) }
        }
        Box(Modifier.matchParentSize().background(Color(0xFF09121E).copy(alpha=if(focused) .58f else .70f)))
        Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(Color.White.copy(alpha=if(focused) .12f else .07f),Color.White.copy(alpha=.015f)))))
        content()
        Box(Modifier.matchParentSize().border(if(focused) 2.dp else 1.dp,
            Brush.linearGradient(listOf(if(focused) Ice else Color.White.copy(alpha=.27f),
                if(focused) Ice.copy(alpha=.5f) else Color.White.copy(alpha=.07f))), shape))
    }
}
