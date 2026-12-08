package id.elramaj.bgbrowser

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.webkit.WebView

/**
 * WebView yang "pura-pura" selalu kelihatan.
 *
 * Bawaannya, waktu layar mati / aplikasi ke background, WebView dapat sinyal
 * window-nya nggak kelihatan → Chromium nandain halaman "hidden" dan media
 * bisa di-pause. Di sini sinyal itu kita tahan selama [keepAlive] = true.
 */
class BgWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : WebView(context, attrs) {

    var keepAlive: Boolean = true

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (keepAlive && visibility != View.VISIBLE) {
            super.onWindowVisibilityChanged(View.VISIBLE)
        } else {
            super.onWindowVisibilityChanged(visibility)
        }
    }
}
