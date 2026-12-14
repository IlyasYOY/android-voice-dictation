package io.github.ilyasyoy.voicedictation.data

import java.io.InputStream
import java.nio.ByteBuffer

/** Editable UTF-8 text shared with macOS. Private ledger format is not part of the contract. */
internal object VocabularyTransfer {
    private const val MAX_TRANSFER_BYTES = 512 * 1024

    fun read(input: InputStream): List<String> {
        val buffer = ByteArray(8192)
        val bytes = java.io.ByteArrayOutputStream()
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (bytes.size() + n > MAX_TRANSFER_BYTES) throw VocabularyFailure(VocabularyIssue.FILE)
            bytes.write(buffer, 0, n)
        }
        val text = try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString() }
        catch (_: java.nio.charset.CharacterCodingException) { throw VocabularyFailure(VocabularyIssue.FILE) }
        return text.removePrefix("\uFEFF").lineSequence()
            .filter { it.all { c -> c == ' ' }.not() }
            .toList()
    }

    fun encode(words: List<String>): ByteArray =
        if (words.isEmpty()) byteArrayOf() else words.joinToString("\n", postfix = "\n").toByteArray(Charsets.UTF_8)
}
