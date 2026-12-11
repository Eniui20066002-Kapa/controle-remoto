package com.kapa.lanmusic

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView

class SongAdapter(private val activity: Activity) : BaseAdapter() {

    private var items: List<Song> = emptyList()

    var currentId: String? = null
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    fun submit(list: List<Song>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getCount(): Int = items.size
    override fun getItem(position: Int): Song = items[position]
    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: activity.layoutInflater.inflate(R.layout.item_song, parent, false)
        val song = items[position]

        val artist = song.artist.ifBlank { activity.getString(R.string.unknown_artist) }
        view.findViewById<TextView>(R.id.itemTitle).text = song.title
        view.findViewById<TextView>(R.id.itemSubtitle).text = artist + " • " + song.ext.uppercase()
        view.findViewById<TextView>(R.id.itemDuration).text =
            if (song.durationMs > 0) formatTime(song.durationMs) else "--:--"
        view.isActivated = song.id == currentId
        return view
    }
}
