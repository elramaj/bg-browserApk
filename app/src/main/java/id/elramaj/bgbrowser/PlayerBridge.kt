package id.elramaj.bgbrowser

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import java.lang.ref.WeakReference

/**
 * Penghubung antara WebView (halaman web) dan PlaybackService (notifikasi).
 */
object PlayerBridge {
    private val main = Handler(Looper.getMainLooper())

    var webViewRef: WeakReference<WebView>? = null
    var isPlaying: Boolean = false
        private set
    var title: String = ""
        private set

    /** Dipanggil tiap status/judul berubah (dipakai service buat update notifikasi). */
    var listener: (() -> Unit)? = null

    fun play() = runJs(BgScript.PLAY)
    fun pause() = runJs(BgScript.PAUSE)
    fun toggle() = if (isPlaying) pause() else play()

    fun updateTitle(newTitle: String?) {
        title = newTitle.orEmpty()
        listener?.invoke()
    }

    private fun setPlaying(playing: Boolean) {
        if (isPlaying == playing) return
        isPlaying = playing
        listener?.invoke()
    }

    private fun runJs(code: String) {
        val wv = webViewRef?.get() ?: return
        main.post { wv.evaluateJavascript(code, null) }
    }

    /** Object yang dipasang ke halaman dengan nama `BgBridge`. */
    class JsInterface {
        @JavascriptInterface
        fun onState(playing: Boolean) {
            main.post { setPlaying(playing) }
        }
    }
}
