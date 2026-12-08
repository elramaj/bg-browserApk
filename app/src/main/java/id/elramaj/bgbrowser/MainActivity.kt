package id.elramaj.bgbrowser

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.TextViewCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.lang.ref.WeakReference

class MainActivity : AppCompatActivity() {

    private lateinit var webView: BgWebView
    private lateinit var urlInput: EditText
    private lateinit var progress: ProgressBar
    private lateinit var bgPill: TextView
    private lateinit var browserRoot: View
    private lateinit var fullscreenContainer: FrameLayout

    // Beranda
    private lateinit var homeView: View
    private lateinit var shortcutGrid: LinearLayout
    private lateinit var recentLabel: TextView
    private lateinit var recentList: LinearLayout

    // Mini player
    private lateinit var miniPlayer: View
    private lateinit var miniArt: ImageView
    private lateinit var miniTitle: TextView
    private lateinit var miniArtist: TextView
    private lateinit var miniProgress: ProgressBar
    private lateinit var miniPlayPause: ImageButton

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var store: BrowserStore
    private val prefs by lazy { getSharedPreferences("bgbrowser", MODE_PRIVATE) }

    private var bgMode: Boolean
        get() = prefs.getBoolean(KEY_BG_MODE, true)
        set(value) = prefs.edit().putBoolean(KEY_BG_MODE, value).apply()

    private val homeVisible: Boolean
        get() = homeView.visibility == View.VISIBLE

    private val bridgeListener: () -> Unit = { updateMiniPlayer() }

    private val ticker = object : Runnable {
        override fun run() {
            updateMiniProgress()
            if (miniPlayer.visibility == View.VISIBLE && PlayerBridge.isPlaying) {
                handler.postDelayed(this, 500)
            }
        }
    }

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { askBatteryExemptionOnce() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        store = BrowserStore(this)

        webView = findViewById(R.id.webView)
        urlInput = findViewById(R.id.urlInput)
        progress = findViewById(R.id.progress)
        bgPill = findViewById(R.id.bgPill)
        browserRoot = findViewById(R.id.browserRoot)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)
        homeView = findViewById(R.id.homeView)
        shortcutGrid = findViewById(R.id.shortcutGrid)
        recentLabel = findViewById(R.id.recentLabel)
        recentList = findViewById(R.id.recentList)
        miniPlayer = findViewById(R.id.miniPlayer)
        miniArt = findViewById(R.id.miniArt)
        miniTitle = findViewById(R.id.miniTitle)
        miniArtist = findViewById(R.id.miniArtist)
        miniProgress = findViewById(R.id.miniProgress)
        miniPlayPause = findViewById(R.id.miniPlayPause)

        // Edge-to-edge: kasih jarak buat status bar, navigation bar & keyboard
        ViewCompat.setOnApplyWindowInsetsListener(browserRoot) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        miniArt.clipToOutline = true

        setupWebView()
        setupBottomBar()
        setupMiniPlayer()
        setupBack()

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
            if (savedInstanceState.getBoolean(KEY_HOME_VISIBLE, true)) showHome() else hideHome()
        } else {
            val start = urlFromIntent(intent)
            if (start != null) openUrl(start) else showHome()
        }

        askNotificationPermission()
    }

    // ================================================================ WebView

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun setupWebView() {
        webView.keepAlive = bgMode
        PlayerBridge.webViewRef = WeakReference(webView)

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            // Hilangkan penanda "; wv" biar situs memperlakukan seperti Chrome biasa
            userAgentString = userAgentString.replace("; wv", "")
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.addJavascriptInterface(PlayerBridge.JsInterface(), "BgBridge")

        val hasDocStartScript = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (hasDocStartScript) {
            WebViewCompat.addDocumentStartJavaScript(webView, BgScript.CODE, setOf("*"))
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme?.lowercase()
                // http/https dibuka di sini; skema lain (intent://, vnd.youtube://, dll.) diblok
                // supaya situs nggak "melempar" kita ke aplikasi lain.
                return scheme != "http" && scheme != "https"
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (!hasDocStartScript) view.evaluateJavascript(BgScript.CODE, null)
                showUrl(url)
                // Halaman baru dimuat penuh → hapus judul/thumbnail lama
                PlayerBridge.clearMetadata()
                PlayerBridge.updatePage(url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                // Cadangan, kalau script di awal belum sempat terpasang
                view.evaluateJavascript(BgScript.CODE, null)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                // YouTube pindah halaman tanpa reload (SPA) → update address bar di sini
                showUrl(url)
                PlayerBridge.updatePage(url)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress < 100) View.VISIBLE else View.INVISIBLE
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                PlayerBridge.updateTitle(title)
                // Catat ke "Terakhir dibuka"
                val url = view.url
                if (url != null && url.startsWith("http") && !title.isNullOrBlank() && title != url) {
                    store.addRecent(Link(title, url))
                }
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                enterFullscreen(view, callback)
            }

            override fun onHideCustomView() {
                exitFullscreen()
            }
        }
    }

    private fun hasPage(): Boolean = webView.url?.startsWith("http") == true

    private fun showUrl(url: String) {
        if (!urlInput.hasFocus()) urlInput.setText(url)
    }

    private fun openUrl(url: String) {
        webView.loadUrl(url)
        hideHome()
    }

    // ================================================================ Bar bawah

    private fun setupBottomBar() {
        urlInput.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || enter) {
                val text = urlInput.text.toString().trim()
                urlInput.clearFocus()
                getSystemService(InputMethodManager::class.java)
                    .hideSoftInputFromWindow(urlInput.windowToken, 0)
                if (text.isNotEmpty()) openUrl(toUrl(text))
                true
            } else false
        }

        findViewById<ImageButton>(R.id.btnHome).setOnClickListener {
            if (homeVisible && hasPage()) hideHome() else showHome()
        }
        findViewById<ImageButton>(R.id.btnReload).setOnClickListener {
            if (hasPage()) {
                webView.reload()
                hideHome()
            }
        }

        updateBgPill()
        bgPill.setOnClickListener {
            bgMode = !bgMode
            webView.keepAlive = bgMode
            if (bgMode) {
                PlaybackService.start(this)
                Toast.makeText(this, R.string.bg_on, Toast.LENGTH_SHORT).show()
            } else {
                PlaybackService.stop(this)
                Toast.makeText(this, R.string.bg_off, Toast.LENGTH_SHORT).show()
            }
            updateBgPill()
        }
    }

    private fun updateBgPill() {
        val on = bgMode
        bgPill.setBackgroundResource(if (on) R.drawable.pill_on else R.drawable.pill_off)
        val color = ContextCompat.getColor(this, if (on) R.color.accent_text else R.color.text_dim)
        bgPill.setTextColor(color)
        TextViewCompat.setCompoundDrawableTintList(bgPill, ColorStateList.valueOf(color))
    }

    private fun toUrl(input: String): String {
        val t = input.trim()
        return when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            !t.contains(' ') && t.contains('.') -> "https://$t"
            else -> "https://www.google.com/search?q=" + Uri.encode(t)
        }
    }

    // ================================================================ Beranda

    private fun showHome() {
        homeView.visibility = View.VISIBLE
        buildShortcuts()
        buildRecents()
        updateMiniPlayer()
    }

    private fun hideHome() {
        homeView.visibility = View.GONE
        updateMiniPlayer()
    }

    private fun buildShortcuts() {
        shortcutGrid.removeAllViews()
        val items: List<Link?> = store.shortcuts() + listOf(null) // null = tombol "Tambah"
        items.chunked(4).forEachIndexed { rowIndex, row ->
            val rowLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEachIndexed { i, link -> rowLayout.addView(shortcutTile(link, rowIndex * 4 + i, rowLayout)) }
            repeat(4 - row.size) {
                rowLayout.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            }
            shortcutGrid.addView(rowLayout)
        }
    }

    private fun shortcutTile(link: Link?, index: Int, parent: LinearLayout): View {
        val v = layoutInflater.inflate(R.layout.item_shortcut, parent, false)
        val tile = v.findViewById<View>(R.id.tile)
        val letter = v.findViewById<TextView>(R.id.tileLetter)
        val icon = v.findViewById<ImageView>(R.id.tileIcon)
        val name = v.findViewById<TextView>(R.id.tileName)

        if (link == null) {
            tile.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.field))
            icon.visibility = View.VISIBLE
            icon.setImageResource(R.drawable.ic_add)
            icon.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.text_dim))
            name.setText(R.string.add)
            v.setOnClickListener { showAddShortcutDialog() }
            return v
        }

        val (bg, fg) = TILE_COLORS[index % TILE_COLORS.size]
        tile.backgroundTintList = ColorStateList.valueOf(bg)
        letter.text = link.title.firstOrNull()?.uppercase() ?: "?"
        letter.setTextColor(fg)
        name.text = link.title
        v.setOnClickListener { openUrl(link.url) }
        v.setOnLongClickListener {
            AlertDialog.Builder(this)
                .setMessage(getString(R.string.delete_shortcut, link.title))
                .setPositiveButton(R.string.delete) { _, _ ->
                    store.removeShortcut(link.url)
                    buildShortcuts()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
            true
        }
        return v
    }

    private fun showAddShortcutDialog() {
        val nameField = EditText(this).apply {
            hint = getString(R.string.shortcut_name)
            setSingleLine()
            if (hasPage()) setText(webView.title.orEmpty())
        }
        val urlField = EditText(this).apply {
            hint = "https://…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            if (hasPage()) setText(webView.url)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(nameField)
            addView(urlField)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.add_shortcut)
            .setView(box)
            .setPositiveButton(R.string.save) { _, _ ->
                val raw = urlField.text.toString().trim()
                if (raw.isEmpty()) return@setPositiveButton
                val url = toUrl(raw)
                val name = nameField.text.toString().trim()
                    .ifBlank { Uri.parse(url).host?.removePrefix("www.") ?: url }
                store.addShortcut(Link(name, url))
                buildShortcuts()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun buildRecents() {
        recentList.removeAllViews()
        val recents = store.recents().take(8)
        recentLabel.visibility = if (recents.isEmpty()) View.GONE else View.VISIBLE
        recents.forEach { link ->
            val v = layoutInflater.inflate(R.layout.item_recent, recentList, false)
            v.findViewById<TextView>(R.id.recentTitle).text = link.title
            v.findViewById<TextView>(R.id.recentHost).text =
                Uri.parse(link.url).host?.removePrefix("www.")?.removePrefix("m.") ?: link.url
            v.setOnClickListener { openUrl(link.url) }
            v.setOnLongClickListener {
                AlertDialog.Builder(this)
                    .setMessage(R.string.delete_recent)
                    .setPositiveButton(R.string.delete) { _, _ ->
                        store.removeRecent(link.url)
                        buildRecents()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
                true
            }
            recentList.addView(v)
        }
    }

    // ================================================================ Mini player

    private fun setupMiniPlayer() {
        miniPlayer.setOnClickListener { hideHome() }
        miniPlayPause.setOnClickListener { PlayerBridge.toggle() }
    }

    /** Mini player muncul di beranda kalau ada media yang lagi/pernah diputar di halaman. */
    private fun updateMiniPlayer() {
        val b = PlayerBridge
        val show = homeVisible && hasPage() && b.hasMedia && b.title.isNotBlank()
        miniPlayer.visibility = if (show) View.VISIBLE else View.GONE
        handler.removeCallbacks(ticker)
        if (!show) return

        miniTitle.text = b.title
        miniArtist.text = b.artist
        miniArtist.visibility = if (b.artist.isBlank()) View.GONE else View.VISIBLE
        val art = b.artwork
        if (art != null) miniArt.setImageBitmap(art) else miniArt.setImageDrawable(null)
        miniPlayPause.setImageResource(if (b.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        miniPlayPause.contentDescription =
            getString(if (b.isPlaying) R.string.action_pause else R.string.action_play)

        updateMiniProgress()
        if (b.isPlaying) handler.postDelayed(ticker, 500)
    }

    private fun updateMiniProgress() {
        val b = PlayerBridge
        if (b.durationMs > 0) {
            miniProgress.visibility = View.VISIBLE
            miniProgress.progress = (b.currentPositionMs() * 1000 / b.durationMs).toInt().coerceIn(0, 1000)
        } else {
            miniProgress.visibility = View.INVISIBLE
        }
    }

    // ================================================================ Back

    private fun setupBack() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> exitFullscreen()
                    // Di beranda: keluar. Mode BG cuma "minimize", biar audio tetap jalan
                    homeVisible -> if (bgMode) moveTaskToBack(true) else finish()
                    webView.canGoBack() -> webView.goBack()
                    else -> showHome()
                }
            }
        })
    }

    // ================================================================ Fullscreen video

    private fun enterFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }
        customView = view
        customViewCallback = callback
        fullscreenContainer.addView(
            view,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
        )
        fullscreenContainer.visibility = View.VISIBLE
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun exitFullscreen() {
        val view = customView ?: return
        fullscreenContainer.removeView(view)
        fullscreenContainer.visibility = View.GONE
        WindowInsetsControllerCompat(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
        customViewCallback?.onCustomViewHidden()
        customView = null
        customViewCallback = null
    }

    // ================================================================ Lifecycle

    override fun onStart() {
        super.onStart()
        // Service harus dinyalakan selagi aplikasi kelihatan (aturan Android 12+)
        if (bgMode) PlaybackService.start(this)
        PlayerBridge.addListener(bridgeListener)
        updateMiniPlayer()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        webView.resumeTimers()
    }

    override fun onPause() {
        super.onPause()
        // Kuncinya di sini: kalau mode BG aktif, WebView TIDAK ikut dijeda
        if (!bgMode) webView.onPause()
    }

    override fun onStop() {
        super.onStop()
        PlayerBridge.removeListener(bridgeListener)
        handler.removeCallbacks(ticker)
        if (!bgMode) webView.pauseTimers()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
        outState.putBoolean(KEY_HOME_VISIBLE, homeVisible)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        urlFromIntent(intent)?.let { openUrl(it) }
    }

    override fun onDestroy() {
        PlaybackService.stop(this)
        PlayerBridge.webViewRef = null
        webView.destroy()
        super.onDestroy()
    }

    // ================================================================ Helpers

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun urlFromIntent(intent: Intent?): String? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.dataString
        Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            ?.let { Regex("https?://\\S+").find(it)?.value }
        else -> null
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            askBatteryExemptionOnce()
        }
    }

    /** Minta izin "abaikan optimasi baterai" sekali saja, biar nggak dimatikan sistem. */
    @SuppressLint("BatteryLife")
    private fun askBatteryExemptionOnce() {
        if (prefs.getBoolean(KEY_ASKED_BATTERY, false)) return
        prefs.edit().putBoolean(KEY_ASKED_BATTERY, true).apply()
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) return
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:$packageName"))
            )
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val KEY_BG_MODE = "bg_mode"
        private const val KEY_ASKED_BATTERY = "asked_battery"
        private const val KEY_HOME_VISIBLE = "home_visible"

        /** Warna kotak pintasan: (latar, huruf) */
        private val TILE_COLORS = listOf(
            0xFF3A1E1E.toInt() to 0xFFFF6B5B.toInt(),
            0xFF2E2238.toInt() to 0xFFC9A7F5.toInt(),
            0xFF3A2A1A.toInt() to 0xFFF5B86B.toInt(),
            0xFF0F3B30.toInt() to 0xFF5DCAA5.toInt(),
            0xFF1A2A3A.toInt() to 0xFF85B7EB.toInt(),
            0xFF3A1E2C.toInt() to 0xFFED93B1.toInt(),
        )
    }
}
