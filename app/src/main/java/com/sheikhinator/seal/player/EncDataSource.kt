package com.sheikhinator.seal.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.sheikhinator.seal.crypto.Chunked
import com.sheikhinator.seal.data.Vault
import java.io.IOException

/** Feeds the video player straight from the encrypted file, a chunk at a time. Nothing is written out in the clear. */
@OptIn(UnstableApi::class)
class EncDataSource(private val vault: Vault) : BaseDataSource(true) {
    private var reader: Chunked.Reader? = null
    private var uri: Uri? = null
    private var pos = 0L
    private var left = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val id = dataSpec.uri.lastPathSegment ?: throw IOException("No item")
        val r = vault.openReader(id)
        reader = r
        pos = dataSpec.position
        if (pos > r.length) throw IOException("Position out of range")
        left = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else r.length - pos
        opened = true
        transferStarted(dataSpec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left <= 0L) return C.RESULT_END_OF_INPUT
        val r = reader ?: return C.RESULT_END_OF_INPUT
        val n = r.readAt(pos, buffer, offset, minOf(length.toLong(), left).toInt())
        if (n <= 0) return C.RESULT_END_OF_INPUT
        pos += n
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        try {
            reader?.close()
        } finally {
            reader = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    companion object {
        fun factory(vault: Vault): DataSource.Factory = DataSource.Factory { EncDataSource(vault) }
        fun uriFor(id: String): Uri = Uri.parse("seal://item/$id")
    }
}
