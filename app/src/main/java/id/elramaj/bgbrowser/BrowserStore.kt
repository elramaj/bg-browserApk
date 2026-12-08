package id.elramaj.bgbrowser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Link(val title: String, val url: String)

/** Simpan pintasan & riwayat "terakhir dibuka" di SharedPreferences (format JSON). */
class BrowserStore(context: Context) {

    private val prefs = context.getSharedPreferences("bgbrowser_store", Context.MODE_PRIVATE)

    // ------------------------------------------------------------- pintasan

    fun shortcuts(): List<Link> = read(KEY_SHORTCUTS) ?: DEFAULT_SHORTCUTS

    fun addShortcut(link: Link) {
        write(KEY_SHORTCUTS, shortcuts().filterNot { it.url == link.url } + link)
    }

    fun removeShortcut(url: String) {
        write(KEY_SHORTCUTS, shortcuts().filterNot { it.url == url })
    }

    // ------------------------------------------------------------- riwayat

    fun recents(): List<Link> = read(KEY_RECENTS).orEmpty()

    /** Masukkan ke paling atas; kalau URL-nya sudah ada, judulnya di-update. */
    fun addRecent(link: Link) {
        val list = listOf(link) + recents().filterNot { it.url == link.url }
        write(KEY_RECENTS, list.take(MAX_RECENTS))
    }

    fun removeRecent(url: String) {
        write(KEY_RECENTS, recents().filterNot { it.url == url })
    }

    // ------------------------------------------------------------- internal

    private fun read(key: String): List<Link>? {
        val raw = prefs.getString(key, null) ?: return null
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Link(o.optString("title"), o.optString("url"))
            }
        }.getOrNull()
    }

    private fun write(key: String, list: List<Link>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("title", it.title).put("url", it.url)) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    companion object {
        private const val KEY_SHORTCUTS = "shortcuts"
        private const val KEY_RECENTS = "recents"
        private const val MAX_RECENTS = 15

        private val DEFAULT_SHORTCUTS = listOf(
            Link("YouTube", "https://m.youtube.com"),
            Link("YT Music", "https://music.youtube.com"),
            Link("SoundCloud", "https://m.soundcloud.com"),
        )
    }
}
