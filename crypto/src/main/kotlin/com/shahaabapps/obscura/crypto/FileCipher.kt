package com.shahaabapps.obscura.crypto

import com.google.crypto.tink.StreamingAead
import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.SeekableByteChannel

/**
 * Encrypts file contents with Tink's AES-256-GCM-HKDF streaming AEAD in 1 MiB segments.
 *
 * Every file gets its own random key, wrapped by the master key and stored in the encrypted
 * index. Segmenting lets the video player decrypt from any offset without reading the whole
 * file, and each segment is authenticated, so tampering or truncation is detected.
 * The file id is bound in as associated data, so ciphertexts cannot be swapped between files.
 */
class FileCipher internal constructor(private val keys: VaultKeys) {

    /** Creates a fresh key for a new file and returns it wrapped by the master key. */
    fun newWrappedFileKey(fileId: String): ByteArray {
        val fileKey = randomBytes(FILE_KEY_SIZE)
        try {
            return KeyWrap.wrap(keys.master(), fileKey, fileKeyAad(fileId))
        } finally {
            fileKey.wipe()
        }
    }

    /**
     * Wraps [output]; everything written is encrypted. Close the returned stream to finish the file.
     * [part] separates the file's contents from derived data such as its thumbnail: each part is
     * bound to its own associated data, so one can never be swapped in for the other.
     */
    fun encryptingStream(wrappedKey: ByteArray, fileId: String, output: OutputStream, part: String = PART_CONTENT): OutputStream =
        streamingAead(wrappedKey, fileId).newEncryptingStream(output, partAad(fileId, part))

    /** Reads plaintext from an encrypted [input]. Throws an IOException on tampering. */
    fun decryptingStream(wrappedKey: ByteArray, fileId: String, input: InputStream, part: String = PART_CONTENT): InputStream =
        streamingAead(wrappedKey, fileId).newDecryptingStream(input, partAad(fileId, part))

    /** Random-access plaintext view over an encrypted [channel], used for seeking in media. */
    fun seekableChannel(wrappedKey: ByteArray, fileId: String, channel: SeekableByteChannel, part: String = PART_CONTENT): SeekableByteChannel =
        streamingAead(wrappedKey, fileId).newSeekableDecryptingChannel(channel, partAad(fileId, part))

    private fun streamingAead(wrappedKey: ByteArray, fileId: String): StreamingAead {
        val fileKey = KeyWrap.unwrap(keys.master(), wrappedKey, fileKeyAad(fileId))
        // Tink keeps its own copy; this one is wiped rather than left for the garbage collector.
        return try {
            AesGcmHkdfStreaming(fileKey, "HmacSha256", FILE_KEY_SIZE, SEGMENT_SIZE, 0)
        } finally {
            fileKey.wipe()
        }
    }

    private fun fileKeyAad(fileId: String) = Vault.aad("obscura/file-key/v1:$fileId", keys.vaultId)

    /** "obscura/content/v1:<id>" for contents (the 0.1 format), "obscura/thumbnail/v1:<id>" etc. */
    private fun partAad(fileId: String, part: String) = "obscura/$part/v1:$fileId".toByteArray()

    companion object {
        const val FILE_KEY_SIZE = 32
        const val SEGMENT_SIZE = 1 shl 20
        const val PART_CONTENT = "content"
        const val PART_THUMBNAIL = "thumbnail"
    }
}
