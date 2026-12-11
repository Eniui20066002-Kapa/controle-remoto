package com.kapa.lanmusic

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val ext: String
)

object Prefs {
    private const val FILE = "lanmusic"
    private const val KEY_BASE = "base_url"

    fun getBase(context: Context): String =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_BASE, "") ?: ""

    fun setBase(context: Context, value: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putString(KEY_BASE, value).apply()
    }
}

object Api {
    /** "192.168.0.10:8000" -> "http://192.168.0.10:8000" */
    fun normalizeBase(raw: String): String {
        var s = raw.trim().trimEnd('/')
        if (s.isEmpty()) return ""
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
        return s
    }

    fun streamUrl(base: String, id: String): String = "$base/stream/$id"

    /** Chamada de rede: rode fora da thread principal. */
    fun fetchSongs(base: String): List<Song> {
        val conn = URL("$base/api/songs").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 5000
            conn.readTimeout = 15000
            if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val array = JSONObject(text).getJSONArray("songs")
            val result = ArrayList<Song>(array.length())
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                result.add(
                    Song(
                        id = o.getString("id"),
                        title = o.optString("title"),
                        artist = o.optString("artist"),
                        album = o.optString("album"),
                        durationMs = o.optLong("durationMs", 0L),
                        ext = o.optString("ext")
                    )
                )
            }
            return result
        } finally {
            conn.disconnect()
        }
    }
}

fun formatTime(ms: Long): String {
    val totalSeconds = if (ms < 0) 0 else ms / 1000
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}
