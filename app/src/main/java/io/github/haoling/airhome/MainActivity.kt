package io.github.haoling.airhome

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.haoling.a01.OpcFile
import io.github.haoling.airhome.ui.AlbumScreen
import io.github.haoling.airhome.ui.HomeScreen
import io.github.haoling.airhome.ui.LiveViewScreen
import io.github.haoling.airhome.ui.PhotoScreen
import io.github.haoling.airhome.ui.SettingsScreen

enum class Screen { HOME, LIVEVIEW, ALBUM, PHOTO, SETTINGS }

class MainActivity : ComponentActivity() {
    private val controller get() = (application as AirHomeApp).controller

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val denied = result.filterValues { !it }.keys
            if (denied.isNotEmpty()) controller.log("権限が許可されていません: ${denied.joinToString()}")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestPermissions()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
                var photo by rememberSaveable { mutableStateOf<String?>(null) }
                val back: () -> Unit = {
                    screen = when (screen) {
                        Screen.PHOTO -> Screen.ALBUM
                        else -> Screen.HOME
                    }
                }
                BackHandler(enabled = screen != Screen.HOME) {
                    if (screen == Screen.LIVEVIEW) controller.stopLiveView()
                    back()
                }
                when (screen) {
                    Screen.HOME -> HomeScreen(controller, onNavigate = { screen = it })
                    Screen.LIVEVIEW -> LiveViewScreen(controller, onBack = { controller.stopLiveView(); back() })
                    Screen.ALBUM -> AlbumScreen(controller, onBack = back, onOpen = { f: OpcFile ->
                        photo = f.path; screen = Screen.PHOTO
                    })
                    Screen.PHOTO -> PhotoScreen(controller, photo, onBack = back)
                    Screen.SETTINGS -> SettingsScreen(this, onBack = back)
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) controller.onAppBackground()
    }

    private fun requestPermissions() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        permissionLauncher.launch(perms)
    }
}
