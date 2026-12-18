package id.elramaj.bgbrowser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Link(val title: String, val url: String)

data class SavedPosition(val positionMs: Long, val durationMs: Long)

/** Simpan pintasan, riwayat, antrean & posisi terakhir di SharedPreferences (format JSON). */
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

    // ------------------------------------------------------------- antrean

    fun queue(): List<Link> = read(KEY_QUEUE).orEmpty()

    /** Tambah ke akhir antrean. Return false kalau sudah ada. */
    fun addToQueue(link: Link): Boolean {
        val q = queue()
        if (q.any { it.url == link.url }) return false
        write(KEY_QUEUE, q + link)
        return true
    }

    fun removeFromQueue(url: String) {
        write(KEY_QUEUE, queue().filterNot { it.url == url })
    }

    /** Ambil & hapus item pertama antrean. */
    fun popQueue(): Link? {
        val q = queue()
        if (q.isEmpty()) return null
        write(KEY_QUEUE, q.drop(1))
        return q.first()
    }

    fun clearQueue() = write(KEY_QUEUE, emptyList())

    fun updateQueueTitle(url: String, title: String) {
        write(KEY_QUEUE, queue().map { if (it.url == url) it.copy(title = title) else it })
    }

    // ------------------------------------------------------------- posisi terakhir

    fun getPosition(key: String): SavedPosition? {
        val o = positions().optJSONObject(key) ?: return null
        return SavedPosition(o.optLong("pos"), o.optLong("dur"))
    }

    fun savePosition(key: String, positionMs: Long, durationMs: Long) {
        val all = positions()
        all.put(key, JSONObject().put("pos", positionMs).put("dur", durationMs).put("ts", System.currentTimeMillis()))
        // Simpan maksimal 100 video terakhir
        if (all.length() > MAX_POSITIONS) {
            val oldest = all.keys().asSequence()
                .sortedBy { all.optJSONObject(it)?.optLong("ts") ?: 0L }
                .take(all.length() - MAX_POSITIONS).toList()
            oldest.forEach { all.remove(it) }
        }
        prefs.edit().putString(KEY_POSITIONS, all.toString()).apply()
    }

    fun clearPosition(key: String) {
        val all = positions()
        if (all.has(key)) {
            all.remove(key)
            prefs.edit().putString(KEY_POSITIONS, all.toString()).apply()
        }
    }

    private fun positions(): JSONObject =
        runCatching { JSONObject(prefs.getString(KEY_POSITIONS, "{}") ?: "{}") }.getOrDefault(JSONObject())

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
        private const val KEY_QUEUE = "queue"
        private const val KEY_POSITIONS = "positions"
        private const val MAX_RECENTS = 15
        private const val MAX_POSITIONS = 100

        private val DEFAULT_SHORTCUTS = listOf(
            Link("YouTube", "https://m.youtube.com"),
            Link("YT Music", "https://music.youtube.com"),
            Link("SoundCloud", "https://m.soundcloud.com"),
        )
    }
}
