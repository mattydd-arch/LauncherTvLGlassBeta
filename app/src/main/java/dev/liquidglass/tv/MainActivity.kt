package dev.liquidglass.tv

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

private const val CONTINUE_WATCHING_PERMISSION = "com.android.tv.permission.READ_TV_LISTINGS"

class MainActivity : ComponentActivity() {

    fun isContinueWatchingPermissionGranted(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            CONTINUE_WATCHING_PERMISSION
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun openAppDetailsSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent {
            val context = LocalContext.current
            val lifecycleOwner = LocalLifecycleOwner.current

            var hasContinueWatchingPermission by remember {
                mutableStateOf(
                    ContextCompat.checkSelfPermission(
                        context,
                        CONTINUE_WATCHING_PERMISSION
                    ) == PackageManager.PERMISSION_GRANTED
                )
            }
            var permissionRequestedOnce by remember { mutableStateOf(false) }

            val requestPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { isGranted ->
                permissionRequestedOnce = true
                hasContinueWatchingPermission = isGranted || (
                    ContextCompat.checkSelfPermission(
                        context,
                        CONTINUE_WATCHING_PERMISSION
                    ) == PackageManager.PERMISSION_GRANTED
                )
            }

            val requestContinueWatchingPermission: () -> Unit = {
                permissionRequestedOnce = true
                requestPermissionLauncher.launch(CONTINUE_WATCHING_PERMISSION)
            }

            val openApplicationSettings: () -> Unit = {
                openAppDetailsSettings()
            }

            LaunchedEffect(Unit) {
                hasContinueWatchingPermission = ContextCompat.checkSelfPermission(
                    context,
                    CONTINUE_WATCHING_PERMISSION
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasContinueWatchingPermission && !permissionRequestedOnce) {
                    permissionRequestedOnce = true
                    requestPermissionLauncher.launch(CONTINUE_WATCHING_PERMISSION)
                }
            }

            DisposableEffect(lifecycleOwner, context) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        hasContinueWatchingPermission = ContextCompat.checkSelfPermission(
                            context,
                            CONTINUE_WATCHING_PERMISSION
                        ) == PackageManager.PERMISSION_GRANTED
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            // El color primario de Material (diálogos, botones) sigue el acento elegido en Ajustes.
            val launcherPrefs = remember { LauncherPreferences(context) }
            val visualStore = remember(context) {
                LauncherSettingsStore(
                    context,
                    legacyMobile = launcherPrefs.includeMobile,
                    legacyWallpaper = launcherPrefs.wallpaper
                )
            }
            val visualSettings by rememberLauncherVisualSettings(visualStore)

            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = visualSettings.accent.color,
                    onPrimary = visualSettings.accent.onColor,
                    background = Color(0xFF08131F),
                    surface = Color(0xFF152332),
                    onSurface = Color.White
                )
            ) {
                val canReadContinueWatching = hasContinueWatchingPermission
                val onRequestPermission = requestContinueWatchingPermission
                val onOpenSettings = openApplicationSettings
                if (canReadContinueWatching && onRequestPermission !== onOpenSettings) {
                    LauncherScreen()
                } else {
                    LauncherScreen()
                }
            }
        }
    }
}
