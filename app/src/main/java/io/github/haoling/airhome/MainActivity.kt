package io.github.haoling.airhome

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.haoling.airhome.kiosk.Kiosk
import io.github.haoling.airhome.ui.AlbumScreen
import io.github.haoling.airhome.ui.HomeScreen
import io.github.haoling.airhome.ui.LiveViewScreen
import io.github.haoling.airhome.ui.PhotoScreen
import io.github.haoling.airhome.ui.RawDevelopScreen
import io.github.haoling.airhome.ui.SettingsScreen

enum class Screen { HOME, LIVEVIEW, ALBUM, PHOTO, RAW_DEVELOP, SETTINGS }

/** ホームアプリ（ランチャー）本体。HOME ボタンでもここに戻る */
class MainActivity : ComponentActivity() {
    private val app get() = application as AirHomeApp
    private val controller get() = app.controller

    private var screen by mutableStateOf(Screen.HOME)
    private var photo by mutableStateOf<String?>(null)
    private var rawPath by mutableStateOf<String?>(null)

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val denied = result.filterValues { !it }.keys
            if (denied.isNotEmpty()) controller.log("権限が許可されていません: ${denied.joinToString()}")
            autoConnectIfUnlocked("起動")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString("screen")?.let { screen = Screen.valueOf(it) }
        photo = savedInstanceState?.getString("photo")
        rawPath = savedInstanceState?.getString("rawPath")
        if (!requestPermissionsIfNeeded() && savedInstanceState == null) autoConnectIfUnlocked("起動")
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
              // Surface で文字色を背景に合う色（onBackground）にする。無いと暗い背景に黒い文字になる
              Surface(color = MaterialTheme.colorScheme.background) {
                val back: () -> Unit = {
                    screen = when (screen) {
                        Screen.PHOTO -> Screen.ALBUM
                        Screen.RAW_DEVELOP -> Screen.PHOTO
                        else -> Screen.HOME
                    }
                }
                // ホーム画面では戻るボタンを無視する（ランチャーなので閉じない）
                BackHandler(enabled = true) {
                    if (screen == Screen.LIVEVIEW) controller.stopLiveView()
                    if (screen != Screen.HOME) back()
                }
                when (screen) {
                    Screen.HOME -> HomeScreen(app, onNavigate = { screen = it })
                    Screen.LIVEVIEW -> LiveViewScreen(controller, onBack = { controller.stopLiveView(); back() })
                    Screen.ALBUM -> AlbumScreen(controller, onBack = back, onOpen = { f ->
                        photo = f.path; screen = Screen.PHOTO
                    })
                    Screen.PHOTO -> PhotoScreen(controller, photo, onBack = back, onDevelopRaw = { p ->
                        rawPath = p; screen = Screen.RAW_DEVELOP
                    })
                    Screen.RAW_DEVELOP -> RawDevelopScreen(controller, rawPath, onBack = back)
                    Screen.SETTINGS -> SettingsScreen(this, onBack = back)
                }
              }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("screen", screen.name)
        outState.putString("photo", photo)
        outState.putString("rawPath", rawPath)
    }

    /** HOME ボタン：ホーム画面に戻す */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME) && screen != Screen.SETTINGS) {
            if (screen == Screen.LIVEVIEW) controller.stopLiveView()
            screen = Screen.HOME
        }
    }

    override fun onResume() {
        super.onResume()
        Kiosk.enterIfEnabled(this, A01Settings.load(this).kioskEnabled)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) controller.onAppBackground()
    }

    private fun autoConnectIfUnlocked(reason: String) {
        if (!getSystemService(KeyguardManager::class.java).isKeyguardLocked) controller.autoConnect(reason)
    }

    /** 足りない権限があれば確認を出す。出したら true（デバイスオーナーなら自動で許可済み） */
    private fun requestPermissionsIfNeeded(): Boolean {
        val perms = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN); add(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (perms.isEmpty()) return false
        permissionLauncher.launch(perms.toTypedArray())
        return true
    }
}
