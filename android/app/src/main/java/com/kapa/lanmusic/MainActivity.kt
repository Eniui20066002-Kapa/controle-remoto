package com.kapa.lanmusic

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player

class MainActivity : Activity() {

    private lateinit var adapter: SongAdapter
    private lateinit var emptyText: TextView
    private lateinit var loadingBox: View
    private lateinit var loadingText: TextView
    private lateinit var nowPlaying: TextView
    private lateinit var seek: SeekBar
    private lateinit var timeCurrent: TextView
    private lateinit var timeTotal: TextView
    private lateinit var btnPlay: ImageButton
    private lateinit var btnShuffle: ImageButton
    private lateinit var btnRepeat: ImageButton

    private var allSongs: List<Song> = emptyList()
    private var visibleSongs: List<Song> = emptyList()
    private var query = ""
    private var base = ""
    private var listLoading = false
    private var dragging = false
    private var player: Player? = null
    private val handler = Handler(Looper.getMainLooper())

    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 500)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            updateControls()
            updateLoading()
        }

        override fun onPlayerError(error: PlaybackException) {
            Toast.makeText(this@MainActivity, R.string.play_error, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        emptyText = findViewById(R.id.emptyText)
        loadingBox = findViewById(R.id.loadingBox)
        loadingText = findViewById(R.id.loadingText)
        nowPlaying = findViewById(R.id.nowPlaying)
        seek = findViewById(R.id.seek)
        timeCurrent = findViewById(R.id.timeCurrent)
        timeTotal = findViewById(R.id.timeTotal)
        btnPlay = findViewById(R.id.btnPlay)
        btnShuffle = findViewById(R.id.btnShuffle)
        btnRepeat = findViewById(R.id.btnRepeat)

        adapter = SongAdapter(this)
        val list = findViewById<ListView>(R.id.list)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> playAt(position) }

        findViewById<View>(R.id.btnRefresh).setOnClickListener { load() }
        findViewById<View>(R.id.btnServer).setOnClickListener { showServerDialog() }

        findViewById<EditText>(R.id.search).addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty()
                applyFilter()
            }
        })

        // ---- botões de reprodução ----
        btnPlay.setOnClickListener { onPlayPause() }
        findViewById<View>(R.id.btnNext).setOnClickListener {
            val p = PlayerHolder.get(this)
            if (p.mediaItemCount > 0) p.seekToNext()
        }
        findViewById<View>(R.id.btnPrev).setOnClickListener {
            val p = PlayerHolder.get(this)
            if (p.mediaItemCount > 0) p.seekToPrevious()
        }
        btnShuffle.setOnClickListener {
            val p = PlayerHolder.get(this)
            p.shuffleModeEnabled = !p.shuffleModeEnabled
            Toast.makeText(
                this,
                if (p.shuffleModeEnabled) R.string.shuffle_on else R.string.shuffle_off,
                Toast.LENGTH_SHORT
            ).show()
            updateControls()
        }
        btnRepeat.setOnClickListener {
            val p = PlayerHolder.get(this)
            val (mode, label) = when (p.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL to R.string.repeat_all
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE to R.string.repeat_one
                else -> Player.REPEAT_MODE_OFF to R.string.repeat_off
            }
            p.repeatMode = mode
            Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
            updateControls()
        }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) timeCurrent.text = formatTime(progress.toLong())
            }

            override fun onStartTrackingTouch(sb: SeekBar) {
                dragging = true
            }

            override fun onStopTrackingTouch(sb: SeekBar) {
                dragging = false
                val p = PlayerHolder.get(this@MainActivity)
                if (p.mediaItemCount > 0) p.seekTo(sb.progress.toLong())
            }
        })

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        base = Prefs.getBase(this)
        if (base.isEmpty()) showServerDialog() else load()
    }

    override fun onStart() {
        super.onStart()
        val p = PlayerHolder.get(this)
        player = p
        p.addListener(playerListener)
        updateControls()
        updateLoading()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        player?.removeListener(playerListener)
        super.onStop()
    }

    // ---------------------------------------------------------------- dados
    private fun load() {
        base = Prefs.getBase(this)
        if (base.isEmpty()) {
            showServerDialog()
            return
        }
        listLoading = true
        updateLoading()
        val address = base
        Thread {
            try {
                val songs = Api.fetchSongs(address)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    listLoading = false
                    allSongs = songs
                    applyFilter()
                    updateLoading()
                    updateProgress()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    listLoading = false
                    updateLoading()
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

    // ---------------------------------------------------------------- reprodução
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

    private fun startPlayback(index: Int) {
        val list = visibleSongs
        if (index !in list.indices) return
        try {
            startService(Intent(this, PlaybackService::class.java))
        } catch (e: Exception) {
            // sem o serviço a música ainda toca, só não continua em segundo plano
        }
        val p = PlayerHolder.get(this)
        val address = base
        p.setMediaItems(list.map { it.toMediaItem(address) }, index, 0L)
        p.prepare()
        p.play()
    }

    private fun playAt(index: Int) = startPlayback(index)

    private fun onPlayPause() {
        val p = PlayerHolder.get(this)
        if (p.mediaItemCount == 0) {
            startPlayback(0) // nada carregado: toca a primeira da lista
            return
        }
        val playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED &&
            p.playbackState != Player.STATE_IDLE
        if (playing) {
            p.pause()
        } else {
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0L)
            p.play()
        }
    }

    // ---------------------------------------------------------------- interface
    private fun updateControls() {
        val p = player ?: return
        val item = p.currentMediaItem
        if (item == null) {
            nowPlaying.text = getString(R.string.nothing_playing)
        } else {
            val title = p.mediaMetadata.title?.toString().orEmpty()
            val artist = p.mediaMetadata.artist?.toString().orEmpty()
            nowPlaying.text = if (artist.isBlank()) title else "$title - $artist"
        }
        adapter.currentId = item?.mediaId

        val playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED &&
            p.playbackState != Player.STATE_IDLE
        btnPlay.setImageResource(
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
        btnShuffle.alpha = if (p.shuffleModeEnabled) 1f else 0.4f
        btnRepeat.alpha = if (p.repeatMode != Player.REPEAT_MODE_OFF) 1f else 0.4f
        updateProgress()
    }

    private fun updateProgress() {
        val p = player ?: return
        if (dragging) return
        val has = p.mediaItemCount > 0
        seek.isEnabled = has
        if (!has) {
            seek.max = 0
            seek.progress = 0
            timeCurrent.text = "0:00"
            timeTotal.text = "--:--"
            return
        }
        var duration = p.duration
        if (duration == C.TIME_UNSET || duration <= 0L) {
            val id = p.currentMediaItem?.mediaId
            duration = allSongs.firstOrNull { it.id == id }?.durationMs ?: 0L
        }
        val position = p.currentPosition.coerceAtLeast(0L)
        seek.max = duration.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        seek.progress = position.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        timeCurrent.text = formatTime(position)
        timeTotal.text = if (duration > 0) formatTime(duration) else "--:--"
    }

    /** Caixa central com a barra fina: lista, música, tudo que estiver carregando. */
    private fun updateLoading() {
        val p = player
        when {
            listLoading -> showLoading(getString(R.string.loading_list))
            p != null && p.mediaItemCount > 0 && p.playWhenReady &&
                p.playbackState == Player.STATE_BUFFERING -> {
                val title = p.mediaMetadata.title?.toString().orEmpty()
                showLoading(getString(R.string.loading_song, title))
            }
            else -> loadingBox.visibility = View.GONE
        }
    }

    private fun showLoading(text: String) {
        loadingText.text = text
        loadingBox.visibility = View.VISIBLE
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
        val pad = (16 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input, FrameLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.server_title)
            .setMessage(R.string.server_message)
            .setView(container)
            .setPositiveButton(R.string.save) { _, _ ->
                val value = Api.normalizeBase(input.text.toString())
                if (value.isNotEmpty()) {
                    Prefs.setBase(this, value)
                    allSongs = emptyList()
                    applyFilter()
                    load()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
