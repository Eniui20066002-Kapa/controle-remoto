package com.kapa.lanmusic

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController

class PlayerActivity : AppCompatActivity() {

    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var album: TextView
    private lateinit var seek: SeekBar
    private lateinit var timeCurrent: TextView
    private lateinit var timeTotal: TextView
    private lateinit var btnPlay: ImageButton
    private lateinit var btnShuffle: ImageButton
    private lateinit var btnRepeat: ImageButton

    private var controller: MediaController? = null
    private var dragging = false
    private val handler = Handler(Looper.getMainLooper())

    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 500)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            updateAll()
        }

        override fun onPlayerError(error: PlaybackException) {
            Toast.makeText(this@PlayerActivity, R.string.play_error, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        title = findViewById(R.id.title)
        artist = findViewById(R.id.artist)
        album = findViewById(R.id.album)
        seek = findViewById(R.id.seek)
        timeCurrent = findViewById(R.id.timeCurrent)
        timeTotal = findViewById(R.id.timeTotal)
        btnPlay = findViewById(R.id.btnPlay)
        btnShuffle = findViewById(R.id.btnShuffle)
        btnRepeat = findViewById(R.id.btnRepeat)

        btnPlay.setOnClickListener {
            controller?.let { if (it.playWhenReady) it.pause() else it.play() }
        }
        findViewById<ImageButton>(R.id.btnNext).setOnClickListener { controller?.seekToNext() }
        findViewById<ImageButton>(R.id.btnPrev).setOnClickListener { controller?.seekToPrevious() }

        btnShuffle.setOnClickListener {
            controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
        }
        btnRepeat.setOnClickListener {
            val mc = controller ?: return@setOnClickListener
            val (next, label) = when (mc.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL to R.string.repeat_all
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE to R.string.repeat_one
                else -> Player.REPEAT_MODE_OFF to R.string.repeat_off
            }
            mc.repeatMode = next
            Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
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
                controller?.seekTo(sb.progress.toLong())
            }
        })
    }

    override fun onStart() {
        super.onStart()
        PlayerConnection.connect(this) { mc ->
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@connect
            controller?.removeListener(playerListener)
            controller = mc
            mc.addListener(playerListener)
            updateAll()
            handler.removeCallbacks(ticker)
            handler.post(ticker)
        }
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        controller?.removeListener(playerListener)
        controller = null
        super.onStop()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun updateAll() {
        val mc = controller ?: return
        val md = mc.mediaMetadata
        title.text = md.title ?: ""
        artist.text = md.artist ?: ""
        album.text = md.albumTitle ?: ""

        val playing = mc.playWhenReady && mc.playbackState != Player.STATE_ENDED
        btnPlay.setImageResource(
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
        btnShuffle.alpha = if (mc.shuffleModeEnabled) 1f else 0.4f
        btnRepeat.alpha = if (mc.repeatMode != Player.REPEAT_MODE_OFF) 1f else 0.4f
        updateProgress()
    }

    private fun updateProgress() {
        val mc = controller ?: return
        if (dragging) return
        val duration = mc.duration
        if (duration > 0) {
            seek.max = duration.toInt()
            timeTotal.text = formatTime(duration)
        }
        val position = mc.currentPosition.coerceAtLeast(0L)
        seek.progress = position.toInt()
        timeCurrent.text = formatTime(position)
    }
}
