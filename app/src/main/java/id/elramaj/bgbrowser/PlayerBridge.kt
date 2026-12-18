package id.elramaj.bgbrowser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.JavascriptInterface
import android.webkit.WebView
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Penghubung antara WebView (halaman web), PlaybackService (notifikasi,
 * lock screen, earphone/Bluetooth), dan mini player di MainActivity.
 */
object PlayerBridge {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    var webViewRef: WeakReference<WebView>? = null

    var isPlaying = false
        private set

    // Info halaman
    private var pageTitle = ""
    private var pageUrl = ""

    // Info dari Media Session situs (kalau situsnya menyediakan)
    private var metaTitle = ""
    private var metaArtist = ""
    private var metaArt = ""

    // Posisi pemutaran
    var positionMs = 0L
        private set
    var durationMs = -1L
        private set
    var rate = 1f
        private set
    var positionUpdatedAt = 0L
        private set

    /** Thumbnail yang sudah di-download (dipakai notifikasi & mini player). */
    var artwork: Bitmap? = null
        private set
    private var artworkFor: String? = null

    /** Apakah halaman ini punya media yang pernah diputar. */
    val hasMedia: Boolean
        get() = isPlaying || positionUpdatedAt > 0

    private val listeners = mutableSetOf<() -> Unit>()

    // ------------------------------------------------------------- hook dari Activity

    /** Penyimpanan posisi terakhir (diisi MainActivity). */
    var store: BrowserStore? = null

    /** Fitur "lanjut dari posisi terakhir" nyala/mati (dari Pengaturan). */
    var resumeEnabled: () -> Boolean = { true }

    /** Dipanggil saat video dilanjutkan dari posisi tersimpan (buat nampilin toast). */
    var onResumed: ((Long) -> Unit)? = null

    /** Dipanggil saat video benar-benar selesai (bukan iklan) → putar antrean. */
    var onEnded: (() -> Unit)? = null

    /** Putar item antrean berikutnya. Return false kalau antrean kosong. */
    var queueNext: (() -> Boolean)? = null

    /** Setelah membuka item antrean: putar otomatis begitu videonya siap. */
    var autoplayPending = false

    private var lastKey: String? = null

    /** Didaftarkan service (notifikasi) & activity (mini player). */
    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    val title: String
        get() = metaTitle.ifBlank { pageTitle.removeSuffix(" - YouTube") }

    val artist: String
        get() = metaArtist.ifBlank {
            runCatching { Uri.parse(pageUrl).host }.getOrNull()
                ?.removePrefix("www.")?.removePrefix("m.").orEmpty()
        }

    val artworkUrl: String
        get() = metaArt.ifBlank { youtubeThumb(pageUrl) }

    // ------------------------------------------------------------- perintah

    fun play() = runJs("window.__bg&&__bg.play()")
    fun pause() = runJs("window.__bg&&__bg.pause()")
    fun toggle() = if (isPlaying) pause() else play()
    /** Next: kalau ada antrean, putar antrean dulu; kalau kosong, "next"-nya situs. */
    fun next() {
        if (queueNext?.invoke() == true) return
        runJs("window.__bg&&__bg.next()")
    }
    fun previous() = runJs("window.__bg&&__bg.prev()")
    fun seekTo(ms: Long) = runJs("window.__bg&&__bg.seek(${ms / 1000.0})")
    fun setVolume(v: Float) = runJs("window.__bg&&__bg.volume($v)")

    /** Kualitas YouTube: "tiny" (144p), "small" (240p), "medium" (360p), "auto". */
    fun setQuality(q: String) = runJs("window.__bg&&__bg.quality('$q')")
    fun scrollToTop() = runJs("window.__bg&&__bg.top()")

    // ------------------------------------------------------------- update dari Activity

    fun updateTitle(newTitle: String?) {
        pageTitle = newTitle.orEmpty()
        notifyChanged()
    }

    fun updatePage(url: String) {
        if (url == pageUrl) return
        pageUrl = url
        notifyChanged()
    }

    /** Dipanggil saat halaman baru dimuat penuh, biar judul/thumbnail lama nggak nyangkut. */
    fun clearMetadata() {
        metaTitle = ""; metaArtist = ""; metaArt = ""
        positionMs = 0; durationMs = -1; positionUpdatedAt = 0
        lastKey = null
        notifyChanged()
    }

    /** Posisi sekarang (diperkirakan dari laporan terakhir + waktu yang sudah lewat). */
    fun currentPositionMs(): Long {
        if (!isPlaying || positionUpdatedAt == 0L) return positionMs
        val elapsed = SystemClock.elapsedRealtime() - positionUpdatedAt
        val pos = positionMs + (elapsed * rate).toLong()
        return if (durationMs > 0) pos.coerceAtMost(durationMs) else pos
    }

    // ------------------------------------------------------------- internal

    /**
     * Logika "lanjut dari posisi terakhir":
     * - Video baru (kunci berubah) → kalau ada posisi tersimpan, lompat ke sana.
     * - Selama diputar → simpan posisi (hanya video >= 5 menit, biar lagu nggak ikut).
     */
    private fun handlePosition(key: String) {
        if (key.isBlank() || durationMs <= 0) return
        val s = store ?: return

        if (key != lastKey) {
            lastKey = key
            val hasTimeParam = Regex("[?&#]t=").containsMatchIn(pageUrl)
            if (resumeEnabled() && positionMs < 5_000 && !hasTimeParam) {
                val saved = s.getPosition(key)
                if (saved != null && saved.positionMs > 0 &&
                    kotlin.math.abs(saved.durationMs - durationMs) < 5_000
                ) {
                    seekTo(saved.positionMs)
                    onResumed?.invoke(saved.positionMs)
                }
            }
            if (autoplayPending && !isPlaying) play()
            return
        }

        if (!resumeEnabled()) return
        when {
            durationMs < MIN_RESUME_DURATION -> Unit
            positionMs >= durationMs - 30_000 -> s.clearPosition(key)
            positionMs > 30_000 -> s.savePosition(key, positionMs, durationMs)
        }
    }

    /** Video selesai. Iklan YouTube juga memicu "ended", jadi tunggu sebentar dulu. */
    private fun handleEnded(key: String) {
        if (key.isNotBlank()) store?.clearPosition(key)
        val urlAtEnd = pageUrl
        main.postDelayed({
            // Masih di halaman yang sama & sudah muter lagi → itu iklan, bukan video selesai
            if (pageUrl == urlAtEnd && isPlaying) return@postDelayed
            onEnded?.invoke()
        }, 1_500)
    }

    private fun notifyChanged() {
        ensureArtwork()
        listeners.toList().forEach { it() }
    }

    private fun ensureArtwork() {
        val url = artworkUrl
        if (url == artworkFor) return
        artworkFor = url
        artwork = null
        if (url.isBlank()) return

        io.execute {
            val bitmap = runCatching {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 10_000
                }
                conn.inputStream.use { BitmapFactory.decodeStream(it) }?.let { prepareArtwork(it, url) }
            }.getOrNull()
            main.post {
                if (artworkFor == url && bitmap != null) {
                    artwork = bitmap
                    listeners.toList().forEach { it() }
                }
            }
        }
    }

    private fun prepareArtwork(src: Bitmap, url: String): Bitmap {
        // Thumbnail "hqdefault" YouTube ada garis hitam atas-bawah → potong jadi 16:9
        var bmp = src
        if (url.contains("i.ytimg.com") && url.contains("hqdefault")) {
            val h = bmp.width * 9 / 16
            if (h < bmp.height) bmp = Bitmap.createBitmap(bmp, 0, (bmp.height - h) / 2, bmp.width, h)
        }
        // Kecilkan biar hemat memori (maks 512px)
        val max = 512
        if (bmp.width > max || bmp.height > max) {
            val scale = max.toFloat() / maxOf(bmp.width, bmp.height)
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
        }
        return bmp
    }

    private fun runJs(code: String) {
        val wv = webViewRef?.get() ?: return
        main.post { wv.evaluateJavascript(code, null) }
    }

    private fun youtubeThumb(url: String): String {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return ""
        val host = uri.host ?: return ""
        val id = runCatching {
            when {
                host.endsWith("youtu.be") -> uri.pathSegments.firstOrNull()
                host.contains("youtube.com") -> uri.getQueryParameter("v")
                    ?: uri.pathSegments.takeIf { it.size >= 2 && it[0] == "shorts" }?.get(1)
                else -> null
            }
        }.getOrNull() ?: return ""
        return "https://i.ytimg.com/vi/$id/hqdefault.jpg"
    }

    private const val MIN_RESUME_DURATION = 5 * 60_000L

    /** Object yang dipasang ke halaman dengan nama `BgBridge`. */
    class JsInterface {
        @JavascriptInterface
        fun onState(playing: Boolean) {
            main.post {
                if (playing) autoplayPending = false
                if (isPlaying != playing) {
                    isPlaying = playing
                    notifyChanged()
                }
            }
        }

        @JavascriptInterface
        fun onPosition(position: Double, duration: Double, playbackRate: Double, key: String?) {
            main.post {
                positionMs = (position * 1000).toLong()
                durationMs = if (duration > 0) (duration * 1000).toLong() else -1L
                rate = playbackRate.toFloat()
                positionUpdatedAt = SystemClock.elapsedRealtime()
                notifyChanged()
                handlePosition(key.orEmpty())
            }
        }

        @JavascriptInterface
        fun onEnded(key: String?) {
            main.post { handleEnded(key.orEmpty()) }
        }

        @JavascriptInterface
        fun onMetadata(title: String?, artist: String?, artwork: String?) {
            main.post {
                metaTitle = title.orEmpty()
                metaArtist = artist.orEmpty()
                metaArt = artwork.orEmpty()
                notifyChanged()
            }
        }
    }
}
