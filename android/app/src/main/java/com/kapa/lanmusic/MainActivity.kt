package com.kapa.lanmusic

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class MainActivity : AppCompatActivity() {

    private lateinit var adapter: SongAdapter
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var emptyText: TextView
    private lateinit var miniPlayer: View
    private lateinit var miniTitle: TextView
    private lateinit var miniArtist: TextView
    private lateinit var miniPlay: ImageButton

    private var allSongs: List<Song> = emptyList()
    private var visibleSongs: List<Song> = emptyList()
    private var query = ""
    private var base = ""
    private var controller: MediaController? = null

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            updateMini()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        setSupportActionBar(findViewById(R.id.toolbar))

        swipe = findViewById(R.id.swipe)
        emptyText = findViewById(R.id.emptyText)
        miniPlayer = findViewById(R.id.miniPlayer)
        miniTitle = findViewById(R.id.miniTitle)
        miniArtist = findViewById(R.id.miniArtist)
        miniPlay = findViewById(R.id.miniPlay)

        adapter = SongAdapter { position -> playAt(position) }
        val recycler = findViewById<RecyclerView>(R.id.recycler)
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter

        swipe.setOnRefreshListener { load() }

        miniPlayer.setOnClickListener { startActivity(Intent(this, PlayerActivity::class.java)) }
        miniPlay.setOnClickListener {
            controller?.let { if (it.isPlaying) it.pause() else it.play() }
        }
        findViewById<ImageButton>(R.id.miniNext).setOnClickListener { controller?.seekToNext() }

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        base = Prefs.getBase(this)
        if (base.isEmpty()) showServerDialog() else load()
    }

    override fun onStart() {
        super.onStart()
        PlayerConnection.connect(this) { mc ->
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@connect
            controller?.removeListener(playerListener)
            controller = mc
            mc.addListener(playerListener)
            updateMini()
        }
    }

    override fun onStop() {
        controller?.removeListener(playerListener)
        controller = null
        super.onStop()
    }

    // ---------------------------------------------------------------- menu
    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        val searchView = menu.findItem(R.id.action_search).actionView as SearchView
        searchView.queryHint = getString(R.string.search)
        searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(text: String?): Boolean = false
            override fun onQueryTextChange(newText: String?): Boolean {
                query = newText.orEmpty()
                applyFilter()
                return true
            }
        })
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.action_refresh -> { load(); true }
        R.id.action_server -> { showServerDialog(); true }
        else -> super.onOptionsItemSelected(item)
    }

    // ---------------------------------------------------------------- dados
    private fun load() {
        base = Prefs.getBase(this)
        if (base.isEmpty()) {
            swipe.isRefreshing = false
            showServerDialog()
            return
        }
        swipe.isRefreshing = true
        val address = base
        Thread {
            try {
                val songs = Api.fetchSongs(address)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    swipe.isRefreshing = false
                    allSongs = songs
                    applyFilter()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    swipe.isRefreshing = false
                    if (allSongs.isEmpty()) {
                        showMessage(getString(R.string.connect_error, address))
                    } else {
                        Toast.makeText(this, R.string.refresh_error, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }.start()
    }

    private fun applyFilter() {
        val q = query.trim()
        visibleSongs = if (q.isEmpty()) allSongs else allSongs.filter {
            it.title.contains(q, ignoreCase = true) ||
                it.artist.contains(q, ignoreCase = true) ||
                it.album.contains(q, ignoreCase = true)
        }
        adapter.submit(visibleSongs)
        when {
            allSongs.isEmpty() -> showMessage(getString(R.string.empty_no_songs))
            visibleSongs.isEmpty() -> showMessage(getString(R.string.empty_filter))
            else -> emptyText.visibility = View.GONE
        }
    }

    private fun showMessage(text: String) {
        emptyText.text = text
        emptyText.visibility = View.VISIBLE
    }

    // ---------------------------------------------------------------- player
    private fun playAt(index: Int) {
        val list = visibleSongs
        val address = base
        if (index !in list.indices) return
        PlayerConnection.connect(this) { mc ->
            mc.setMediaItems(list.map { it.toMediaItem(address) }, index, 0L)
            mc.prepare()
            mc.play()
            startActivity(Intent(this, PlayerActivity::class.java))
        }
    }

    private fun Song.toMediaItem(address: String): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setUri(Api.streamUrl(address, id))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist.ifBlank { null })
                    .setAlbumTitle(album.ifBlank { null })
                    .build()
            )
            .build()

    private fun updateMini() {
        val mc = controller
        if (mc == null || mc.mediaItemCount == 0) {
            miniPlayer.visibility = View.GONE
            adapter.currentId = null
            return
        }
        val md = mc.mediaMetadata
        miniTitle.text = md.title ?: ""
        miniArtist.text = md.artist ?: ""
        miniPlay.setImageResource(
            if (mc.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
        miniPlayer.visibility = View.VISIBLE
        adapter.currentId = mc.currentMediaItem?.mediaId
    }

    // ---------------------------------------------------------------- servidor
    private fun showServerDialog() {
        val input = EditText(this).apply {
            setText(Prefs.getBase(this@MainActivity).removePrefix("http://"))
            hint = getString(R.string.server_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            setSelection(text.length)
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(
                input,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.server_title)
            .setMessage(R.string.server_message)
            .setView(container)
            .setPositiveButton(R.string.save) { _, _ ->
                val value = Api.normalizeBase(input.text.toString())
                if (value.isNotEmpty()) {
                    Prefs.setBase(this, value)
                    allSongs = emptyList()
                    load()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
