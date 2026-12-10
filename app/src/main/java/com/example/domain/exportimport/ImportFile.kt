package com.example.domain.exportimport

/** What a file picked for import is, worked out before anything is parsed or a password is asked for. */
sealed interface ImportFile {
    /** A plain JSON or TXT export. */
    data class Plain(val text: String) : ImportFile

    /** An encrypted .vpex backup, decoded from its Base64 text. */
    class Encrypted(val bytes: ByteArray) : ImportFile

    /** Nothing VaultPass exports (an empty file, a photo, some other document). */
    data object Unrecognized : ImportFile

    companion object {
        /** Larger files are refused unread: an export of a very large vault is a few megabytes. */
        const val MAX_BYTES = 16 * 1024 * 1024

        // salt(16) + iv(12) + GCM tag(16): no backup is shorter.
        private const val MIN_BACKUP_BYTES = 16 + 12 + 16

        /** A JSON or TXT export (a UTF-8 BOM in front is allowed). */
        fun isPlaintext(content: String): Boolean {
            val start = content.removePrefix("\uFEFF").trimStart()
            return start.startsWith("{") || start.startsWith("[") || TxtVaultFormat.looksLikeTxt(start)
        }

        /**
         * [content] as one of the kinds above. A backup is Base64 text and nothing else: Android's decoder skips
         * every character outside the alphabet, so any file at all used to "decode" and the user was asked for
         * a backup password, then told it was wrong.
         */
        fun classify(content: String): ImportFile {
            if (isPlaintext(content)) return Plain(content)
            // One pass and no copy (the text can be megabytes): Base64 characters, then at most two '=' at the
            // end; line breaks, spaces and a BOM in between are skipped, as the decoder skips them.
            var characters = 0
            var padding = 0
            for (c in content) {
                when {
                    c.isWhitespace() || c == '\uFEFF' -> Unit
                    c == '=' -> padding++
                    padding > 0 || !(c.isLetterOrDigitAscii() || c == '+' || c == '/') -> return Unrecognized
                    else -> characters++
                }
            }
            if (characters == 0 || padding > 2) return Unrecognized
            val bytes = try {
                android.util.Base64.decode(content, android.util.Base64.DEFAULT)
            } catch (e: IllegalArgumentException) {
                return Unrecognized
            }
            return if (bytes.size >= MIN_BACKUP_BYTES) Encrypted(bytes) else Unrecognized
        }

        private fun Char.isLetterOrDigitAscii(): Boolean = this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9'

        /** The text of [stream], or null when it is longer than [maxBytes] (it is not read to the end then). */
        fun readText(stream: java.io.InputStream, maxBytes: Int = MAX_BYTES): String? {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (out.size() + read > maxBytes) return null
                out.write(buffer, 0, read)
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }
}
