package com.kapa.lanmusic

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class SongAdapter(private val onClick: (Int) -> Unit) :
    RecyclerView.Adapter<SongAdapter.VH>() {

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

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.itemTitle)
        val subtitle: TextView = view.findViewById(R.id.itemSubtitle)
        val duration: TextView = view.findViewById(R.id.itemDuration)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_song, parent, false)
        return VH(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val song = items[position]
        holder.title.text = song.title
        holder.subtitle.text = listOf(song.artist, song.album)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
            .ifEmpty { song.ext.uppercase() }
        holder.duration.text = if (song.durationMs > 0) formatTime(song.durationMs) else "--:--"
        holder.itemView.isActivated = song.id == currentId
        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onClick(pos)
        }
    }
}
