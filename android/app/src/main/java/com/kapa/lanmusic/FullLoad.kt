package com.kapa.lanmusic

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.security.MessageDigest

/** Progresso do download da música inteira (lido pela tela para a barra). */
object FullLoad {
    @Volatile var active = false
    @Volatile var done = 0L
    @Volatile var total = -1L
}

/**
 * Fonte de dados que baixa o arquivo COMPLETO para um cache temporário antes
 * de entregá-lo ao player. Como o arquivo fica local, avançar/voltar funciona
 * mesmo quando o servidor está convertendo o bitrate.
 */
@UnstableApi
class FullLoadDataSource(
    private val context: Context,
    private val upstream: DataSource
) : DataSource {

    private var file: RandomAccessFile? = null
    private var uri: Uri? = null
    private var remaining = 0L

    override fun addTransferListener(transferListener: TransferListener) {}

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        val dir = File(context.cacheDir, "fullload").apply { mkdirs() }
        val target = File(dir, key(dataSpec.uri) + ".bin")
        if (!target.exists() || target.length() == 0L) download(dataSpec.uri, dir, target)
        target.setLastModified(System.currentTimeMillis())

        val raf = RandomAccessFile(target, "r")
        val length = raf.length()
        if (dataSpec.position > length) {
            raf.close()
            throw IOException("posição fora do arquivo")
        }
        raf.seek(dataSpec.position)
        file = raf
        remaining = length - dataSpec.position
        if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            remaining = minOf(remaining, dataSpec.length)
        }
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val n = file?.read(buffer, offset, minOf(remaining, length.toLong()).toInt()) ?: -1
        if (n == -1) return C.RESULT_END_OF_INPUT
        remaining -= n
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try {
            file?.close()
        } catch (e: IOException) {
            // ignora
        }
        file = null
        uri = null
    }

    private fun download(source: Uri, dir: File, target: File) {
        val part = File(dir, target.name + ".part")
        FullLoad.done = 0L
        FullLoad.total = -1L
        FullLoad.active = true
        var out: FileOutputStream? = null
        try {
            val length = upstream.open(DataSpec(source))
            FullLoad.total = if (length == C.LENGTH_UNSET.toLong()) -1L else length
            out = FileOutputStream(part)
            val buf = ByteArray(32 * 1024)
            var written = 0L
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
                val n = upstream.read(buf, 0, buf.size)
                if (n == C.RESULT_END_OF_INPUT) break
                out.write(buf, 0, n)
                written += n
                FullLoad.done = written
            }
            out.close()
            out = null
            if (FullLoad.total >= 0 && written != FullLoad.total) throw IOException("download incompleto")
            if (!part.renameTo(target)) throw IOException("não consegui salvar a música")
            prune(dir, target)
        } catch (e: Exception) {
            try {
                out?.close()
            } catch (ignored: IOException) {
            }
            out = null
            part.delete()
            throw e
        } finally {
            try {
                upstream.close()
            } catch (ignored: Exception) {
            }
            FullLoad.active = false
        }
    }

    /** Mantém só as 6 músicas mais recentes no cache. */
    private fun prune(dir: File, keep: File) {
        val files = dir.listFiles { f -> f.name.endsWith(".bin") } ?: return
        files.sortedByDescending { it.lastModified() }
            .drop(6)
            .filter { it != keep }
            .forEach { it.delete() }
    }

    private fun key(uri: Uri): String {
        val raw = uri.toString() + "|" + Api.kbps
        val digest = MessageDigest.getInstance("MD5").digest(raw.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }
}
