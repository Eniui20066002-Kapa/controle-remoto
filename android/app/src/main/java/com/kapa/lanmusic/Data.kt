package com.kapa.lanmusic

import android.content.Context
import android.graphics.Color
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
    val ext: String,
    val bitrateKbps: Int,
    val color: Int // cor da capa vinda do servidor; 0 = sem cor
)

/** Um lote da lista de músicas. */
data class SongPage(val total: Int, val songs: List<Song>, val kbps: Int)

object Prefs {
    private const val FILE = "lanmusic"
    private const val KEY_BASE = "base_url"
    private const val KEY_FULL_LOAD = "full_load"

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun getBase(context: Context): String = prefs(context).getString(KEY_BASE, "") ?: ""

    fun setBase(context: Context, value: String) {
        prefs(context).edit().putString(KEY_BASE, value).apply()
    }

    /** Baixar a música inteira antes de começar a tocar. */
    fun getFullLoad(context: Context): Boolean = prefs(context).getBoolean(KEY_FULL_LOAD, false)

    fun setFullLoad(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_FULL_LOAD, value).apply()
    }
}

object Api {
    /** kbit/s de conversão configurado no servidor (0 = original). Última lista recebida. */
    @Volatile
    var kbps: Int = 0

    /** "192.168.0.10:8000" -> "http://192.168.0.10:8000" */
    fun normalizeBase(raw: String): String {
        var s = raw.trim().trimEnd('/')
        if (s.isEmpty()) return ""
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
        return s
    }

    fun streamUrl(base: String, id: String): String = "$base/stream/$id"

    /** Chamada de rede: rode fora da thread principal. */
    fun fetchPage(base: String, offset: Int, limit: Int): SongPage {
        val conn = URL("$base/api/songs?offset=$offset&limit=$limit").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 5000
            conn.readTimeout = 30000
            if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(text)
            val array = root.getJSONArray("songs")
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
                        ext = o.optString("ext"),
                        bitrateKbps = o.optInt("bitrate", 0),
                        color = parseColor(o.optString("color"))
                    )
                )
            }
            return SongPage(root.optInt("total", result.size), result, root.optInt("kbps", 0))
        } finally {
            conn.disconnect()
        }
    }
}

fun parseColor(text: String): Int =
    try {
        if (text.isBlank()) 0 else Color.parseColor(text)
    } catch (e: IllegalArgumentException) {
        0
    }

/** Escurece (factor < 1) uma cor. */
fun shade(color: Int, factor: Float): Int =
    Color.rgb(
        (Color.red(color) * factor).toInt(),
        (Color.green(color) * factor).toInt(),
        (Color.blue(color) * factor).toInt()
    )

fun formatTime(ms: Long): String {
    val totalSeconds = if (ms < 0) 0 else ms / 1000
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}
