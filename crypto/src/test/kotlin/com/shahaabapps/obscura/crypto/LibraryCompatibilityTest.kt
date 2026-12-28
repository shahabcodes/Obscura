package com.shahaabapps.obscura.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.Properties

/**
 * A library update must never change what a passphrase turns into, or lose an old file. The
 * expected values were recorded with the libraries 0.24.0 shipped with; never regenerate them.
 */
class LibraryCompatibilityTest {
    private val recorded = Properties().apply {
        load(requireNotNull(LibraryCompatibilityTest::class.java.getResourceAsStream("/compat-0.24.0.properties")))
    }

    private fun bytes(name: String): ByteArray = recorded.getProperty(name).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val phrase = "compatibility phrase"

    @Test
    fun aPassphraseStillMakesTheSameKey() {
        val salt = ByteArray(16) { it.toByte() }
        val costs = recorded.stringPropertyNames().filter { it.startsWith("argon2.") }
        assertEquals(4, costs.size)
        for (name in costs) {
            val (memory, iterations, lanes) = name.removePrefix("argon2.").split(".").map { it.toInt() }
            assertArrayEquals(name, bytes(name), Argon2Kdf.derive(phrase.toByteArray(), salt, KdfParams(memory, iterations, lanes)))
        }
    }

    @Test
    fun anOldVaultStillOpensWithItsPassphraseAndRecoveryKeyAndReadsItsFiles() {
        val header = VaultHeader.fromBytes(bytes("header"))
        val opened = listOf(
            Vault.unlock(header, phrase.toCharArray()),
            Vault.unlock(header, RecoveryKey.parse(recorded.getProperty("recovery"))),
        )
        for (keys in opened) keys.use {
            assertArrayEquals(bytes("indexKey"), it.deriveKey("index-db"))
            val sealed = bytes("sealed")
            val text = it.fileCipher.decryptingStream(bytes("wrappedFileKey"), "old-file", ByteArrayInputStream(sealed)).use { s -> s.readBytes() }
            assertEquals("Sealed before the update.", String(text))
            val file = Files.createTempFile("old", ".enc")
            try {
                Files.write(file, sealed)
                Files.newByteChannel(file).use { raw ->
                    val channel = it.fileCipher.seekableChannel(bytes("wrappedFileKey"), "old-file", raw)
                    channel.position(7)
                    val some = ByteBuffer.allocate(6)
                    while (some.hasRemaining() && channel.read(some) > 0) Unit
                    assertEquals("before", String(some.array()))
                }
            } finally {
                Files.delete(file)
            }
        }
    }
}
