package id.elramaj.bgbrowser

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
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
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.lang.ref.WeakReference

class MainActivity : AppCompatActivity() {

    private lateinit var webView: BgWebView
    private lateinit var urlInput: EditText
    private lateinit var progress: ProgressBar
    private lateinit var bgSwitch: SwitchCompat
    private lateinit var browserRoot: View
    private lateinit var fullscreenContainer: FrameLayout

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val prefs by lazy { getSharedPreferences("bgbrowser", MODE_PRIVATE) }

    private var bgMode: Boolean
        get() = prefs.getBoolean(KEY_BG_MODE, true)
        set(value) = prefs.edit().putBoolean(KEY_BG_MODE, value).apply()

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { askBatteryExemptionOnce() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        urlInput = findViewById(R.id.urlInput)
        progress = findViewById(R.id.progress)
        bgSwitch = findViewById(R.id.bgSwitch)
        browserRoot = findViewById(R.id.browserRoot)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)

        // Edge-to-edge: kasih jarak buat status bar, navigation bar & keyboard
        ViewCompat.setOnApplyWindowInsetsListener(browserRoot) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        setupWebView()
        setupToolbar()
        setupBack()

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
        } else {
            val start = urlFromIntent(intent) ?: prefs.getString(KEY_LAST_URL, null) ?: HOME_URL
            webView.loadUrl(start)
        }

        askNotificationPermission()
    }

    // ---------------------------------------------------------------- WebView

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
            }

            override fun onPageFinished(view: WebView, url: String) {
                // Cadangan, kalau script di awal belum sempat terpasang
                view.evaluateJavascript(BgScript.CODE, null)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                // YouTube pindah halaman tanpa reload (SPA) → update address bar di sini
                showUrl(url)
                prefs.edit().putString(KEY_LAST_URL, url).apply()
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress < 100) View.VISIBLE else View.INVISIBLE
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                PlayerBridge.updateTitle(title)
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                enterFullscreen(view, callback)
            }

            override fun onHideCustomView() {
                exitFullscreen()
            }
        }
    }

    private fun showUrl(url: String) {
        if (!urlInput.hasFocus()) urlInput.setText(url)
    }

    // ---------------------------------------------------------------- Toolbar

    private fun setupToolbar() {
        urlInput.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || enter) {
                webView.loadUrl(toUrl(urlInput.text.toString()))
                urlInput.clearFocus()
                getSystemService(InputMethodManager::class.java)
                    .hideSoftInputFromWindow(urlInput.windowToken, 0)
                webView.requestFocus()
                true
            } else false
        }

        findViewById<ImageButton>(R.id.btnReload).setOnClickListener { webView.reload() }

        bgSwitch.isChecked = bgMode
        bgSwitch.setOnCheckedChangeListener { _, checked ->
            bgMode = checked
            webView.keepAlive = checked
            if (checked) {
                PlaybackService.start(this)
                Toast.makeText(this, R.string.bg_on, Toast.LENGTH_SHORT).show()
            } else {
                PlaybackService.stop(this)
                Toast.makeText(this, R.string.bg_off, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun toUrl(input: String): String {
        val t = input.trim()
        return when {
            t.isEmpty() -> HOME_URL
            t.startsWith("http://") || t.startsWith("https://") -> t
            !t.contains(' ') && t.contains('.') -> "https://$t"
            else -> "https://www.google.com/search?q=" + Uri.encode(t)
        }
    }

    // ---------------------------------------------------------------- Back

    private fun setupBack() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> exitFullscreen()
                    webView.canGoBack() -> webView.goBack()
                    // Mode BG: cuma "minimize", jangan tutup, biar audio tetap jalan
                    bgMode -> moveTaskToBack(true)
                    else -> finish()
                }
            }
        })
    }

    // ---------------------------------------------------------------- Fullscreen video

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

    // ---------------------------------------------------------------- Lifecycle

    override fun onStart() {
        super.onStart()
        // Service harus dinyalakan selagi aplikasi kelihatan (aturan Android 12+)
        if (bgMode) PlaybackService.start(this)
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
        if (!bgMode) webView.pauseTimers()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        urlFromIntent(intent)?.let { webView.loadUrl(it) }
    }

    override fun onDestroy() {
        PlaybackService.stop(this)
        PlayerBridge.webViewRef = null
        webView.destroy()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- Helpers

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
        private const val HOME_URL = "https://m.youtube.com"
        private const val KEY_BG_MODE = "bg_mode"
        private const val KEY_LAST_URL = "last_url"
        private const val KEY_ASKED_BATTERY = "asked_battery"
    }
}
