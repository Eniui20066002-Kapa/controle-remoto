package com.kapa.lanmusic

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/** Conexão única com o PlaybackService, compartilhada pelas telas. */
object PlayerConnection {
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    fun connect(context: Context, onReady: (MediaController) -> Unit) {
        val app = context.applicationContext

        val current = controller
        if (current != null && !current.isConnected) {
            controller = null
            future = null
        } else if (current != null) {
            onReady(current)
            return
        }

        val pending = future ?: MediaController.Builder(
            app,
            SessionToken(app, ComponentName(app, PlaybackService::class.java))
        ).buildAsync().also { future = it }

        pending.addListener({
            try {
                val mc = pending.get()
                controller = mc
                onReady(mc)
            } catch (e: Exception) {
                future = null
            }
        }, ContextCompat.getMainExecutor(app))
    }
}
