package com.kapa.lanmusic

import android.content.Context
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Player único do app. A tela usa este mesmo objeto diretamente
 * (mesmo processo), então os botões respondem na hora.
 */
@UnstableApi
object PlayerHolder {
    private var player: ExoPlayer? = null

    private fun createSource(
        app: Context,
        http: DefaultHttpDataSource.Factory
    ): DataSource =
        if (Prefs.getFullLoad(app)) FullLoadDataSource(app, http.createDataSource())
        else http.createDataSource()

    fun get(context: Context): ExoPlayer {
        player?.let { return it }
        val app = context.applicationContext

        val http = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(8000)
            .setReadTimeoutMs(20000)
        val sources = DataSource.Factory { createSource(app, http) }

        // Buffer grande: com a tela apagada o Wi-Fi pode dormir um pouco
        // e a música continua tocando do que já foi baixado.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(60_000, 180_000, 2_500, 5_000)
            .build()

        val p = ExoPlayer.Builder(app)
            .setMediaSourceFactory(DefaultMediaSourceFactory(sources))
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK) // CPU + Wi-Fi acordados enquanto toca
            .build()
        // .mp4 é tocado só como áudio (sem vídeo)
        p.trackSelectionParameters = p.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .build()
        player = p
        return p
    }

    fun release() {
        player?.release()
        player = null
    }
}

/** Mantém a música tocando em segundo plano (com notificação de mídia). */
@UnstableApi
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        session = MediaSession.Builder(this, PlayerHolder.get(this)).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        session?.release()
        session = null
        PlayerHolder.release()
        super.onDestroy()
    }
}
