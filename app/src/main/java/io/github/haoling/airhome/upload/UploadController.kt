package io.github.haoling.airhome.upload

import android.content.Context
import android.content.Intent
import android.net.TrafficStats
import io.github.haoling.airhome.A01Controller
import io.github.haoling.airhome.A01Settings
import io.github.haoling.airhome.ConnState
import io.github.haoling.airhome.MainActivity
import io.github.haoling.airhome.wifi.InternetWifi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class UploadPhase { IDLE, SWITCHING, WAITING_MANUAL_WIFI, UPLOADING, RETURNING }

data class UploadState(
    val phase: UploadPhase = UploadPhase.IDLE,
    /** 直近の送信速度（バイト/秒） */
    val rate: Long = 0,
    /** 開始からの送信量（バイト） */
    val sent: Long = 0,
    val elapsedSec: Int = 0,
)

/**
 * アップロードの間だけインターネット側 Wi-Fi に切り替える。
 *
 * 1. A01 との接続を切る（電源は切らない）
 * 2. インターネット側 Wi-Fi に接続（デバイスオーナーなら登録して接続。でなければ Android に保存済みの
 *    Wi-Fi への自動接続を待ち、30 秒でつながらなければ Wi-Fi 画面を開く）
 * 3. Google フォトを開いて同期を促す
 * 4. 端末全体の送信量を見て、しばらく送信が止まったら終わったとみなす（専用端末なので送信のほとんどは同期）
 * 5. インターネット側 Wi-Fi を削除して、A01 に戻る（切り替え前に接続していたか、自動接続がオンなら再接続）
 */
class UploadController(
    context: Context,
    private val camera: A01Controller,
    private val internet: InternetWifi,
) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private val _state = MutableStateFlow(UploadState())
    val state: StateFlow<UploadState> = _state.asStateFlow()

    val active get() = _state.value.phase != UploadPhase.IDLE

    fun start() {
        if (active) return
        job = scope.launch {
            val s = A01Settings.load(app)
            val wasConnected = camera.state.value.conn == ConnState.CONNECTED
            var finishedNormally = false
            camera.autoConnectSuspended = true
            _state.value = UploadState(UploadPhase.SWITCHING)
            UploadService.start(app)
            try {
                if (wasConnected) camera.disconnect().join()

                if (internet.canManage && s.internetSsid.isNotBlank()) {
                    internet.connect(s.internetSsid, s.internetPassword)
                } else if (internet.current() == null &&
                    runCatching { internet.waitForInternet(AUTO_JOIN_MS) }.isFailure
                ) {
                    // デバイスオーナーでないとき: A01 を離すと Android に保存済みの Wi-Fi に自動でつながるはず。
                    // つながらなければ Wi-Fi 画面を開いて手動で選んでもらう
                    camera.log("インターネット側 Wi-Fi を Android の画面で選んでください")
                    _state.update { it.copy(phase = UploadPhase.WAITING_MANUAL_WIFI) }
                    withContext(Dispatchers.Main) {
                        app.startActivity(
                            Intent(android.provider.Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                    internet.waitForInternet(5 * 60_000)
                }
                camera.log("インターネットに接続しました")
                _state.update { it.copy(phase = UploadPhase.UPLOADING) }
                if (s.openPhotosOnUpload) openPhotos()
                monitor()
                finishedNormally = true
                camera.log("送信が落ち着いたのでアップロードを終わります")
            } catch (e: TimeoutCancellationException) {
                camera.log("インターネット側 Wi-Fi につながりませんでした")
            } catch (e: CancellationException) {
                camera.log("アップロードを終了します")
            } catch (e: Exception) {
                camera.log("アップロード失敗: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                withContext(NonCancellable) {
                    _state.update { it.copy(phase = UploadPhase.RETURNING) }
                    internet.remove()
                    UploadService.stop(app)
                    if (finishedNormally) camera.resetSavedCount()
                    bringHomeToFront()
                    camera.autoConnectSuspended = false
                    _state.value = UploadState()
                    if (wasConnected) camera.powerOnAndConnect() else camera.autoConnect("アップロード後")
                }
            }
        }
    }

    /** 手動で終了して A01 に戻る */
    fun stop() {
        job?.cancel()
    }

    private suspend fun monitor() {
        val start = System.currentTimeMillis()
        val startTx = TrafficStats.getTotalTxBytes()
        var lastTx = startTx
        var idleSince = start
        while (true) {
            delay(SAMPLE_MS)
            val now = System.currentTimeMillis()
            val tx = TrafficStats.getTotalTxBytes()
            val rate = (tx - lastTx) * 1000 / SAMPLE_MS
            lastTx = tx
            if (rate >= IDLE_RATE) idleSince = now
            val elapsed = ((now - start) / 1000).toInt()
            _state.update { it.copy(rate = rate, sent = tx - startTx, elapsedSec = elapsed) }
            val minDone = now - start >= MIN_MS
            if (minDone && now - idleSince >= IDLE_MS) return
            if (now - start >= MAX_MS) {
                camera.log("最大時間（${MAX_MS / 60_000} 分）になったので終わります")
                return
            }
        }
    }

    private suspend fun openPhotos() = withContext(Dispatchers.Main) {
        val i = app.packageManager.getLaunchIntentForPackage(PHOTOS) ?: run {
            camera.log("Google フォトが入っていません")
            return@withContext
        }
        runCatching { app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private suspend fun bringHomeToFront() = withContext(Dispatchers.Main) {
        runCatching {
            app.startActivity(
                Intent(app, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
        }
    }

    companion object {
        const val PHOTOS = "com.google.android.apps.photos"
        private const val SAMPLE_MS = 2_000L
        /** これより遅い送信は「止まっている」とみなす（バイト/秒） */
        private const val IDLE_RATE = 16 * 1024L
        /** 開始から最低これだけは待つ（同期が始まるまでの猶予） */
        private const val MIN_MS = 60_000L
        /** 送信がこれだけ止まったら終わり */
        private const val IDLE_MS = 60_000L
        private const val MAX_MS = 30 * 60_000L
        /** デバイスオーナーでないとき、保存済み Wi-Fi への自動接続を待つ時間 */
        private const val AUTO_JOIN_MS = 30_000L
    }
}
