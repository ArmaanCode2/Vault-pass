package com.example.domain.security

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * A time-based one-time password setup (TOTP, RFC 6238): the shared key as Base32 and the code parameters, as in an
 * `otpauth://totp/...` setup link (Google Authenticator's key URI format). [toString] never shows the key.
 */
data class TotpConfig(
    val secretBase32: String,
    val algorithm: Algorithm = Algorithm.SHA1,
    val digits: Int = 6,
    val period: Int = 30,
    val issuer: String? = null,
    val account: String? = null
) {
    enum class Algorithm(val macName: String) {
        SHA1("HmacSHA1"),
        SHA256("HmacSHA256"),
        SHA512("HmacSHA512")
    }

    /** The normalised `otpauth://totp/...` link stored for an entry (defaults left out). */
    fun toUri(): String {
        val label = listOfNotNull(issuer?.takeIf { it.isNotBlank() }, account?.takeIf { it.isNotBlank() })
            .joinToString(":") { Totp.encode(it) }
        val params = buildList {
            add("secret=$secretBase32")
            issuer?.takeIf { it.isNotBlank() }?.let { add("issuer=${Totp.encode(it)}") }
            if (algorithm != Algorithm.SHA1) add("algorithm=${algorithm.name}")
            if (digits != 6) add("digits=$digits")
            if (period != 30) add("period=$period")
        }
        return "otpauth://totp/$label?${params.joinToString("&")}"
    }

    override fun toString(): String = "TotpConfig(issuer=$issuer, algorithm=$algorithm, digits=$digits, period=$period)"
}

/** TOTP codes (RFC 6238 over RFC 4226's HOTP) and parsing of setup links and keys. */
object Totp {
    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    /** 16 Base32 characters (80 bits), the shortest keys sites hand out; shorter text is a typo or a pasted code. */
    const val MIN_KEY_CHARS = 16

    /**
     * The setup in [input]: an `otpauth://totp/...` link or a bare Base32 key (spaces, dashes and lowercase allowed).
     * Null when it isn't valid, and for `otpauth://hotp` (counter-based codes, not supported).
     */
    fun parse(input: String): TotpConfig? {
        val text = input.trim()
        if (text.startsWith("otpauth://", ignoreCase = true)) return parseUri(text)
        val key = normalizeKey(text) ?: return null
        return TotpConfig(key)
    }

    private fun parseUri(text: String): TotpConfig? {
        val rest = text.substring("otpauth://".length)
        val type = rest.takeWhile { it != '/' && it != '?' }.lowercase()
        if (type != "totp") return null
        // The label is optional ("otpauth://totp?secret=...").
        val afterType = rest.substring(type.length).removePrefix("/")
        val label = decode(afterType.substringBefore('?'))
        val params = afterType.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.associate { part ->
            part.substringBefore('=').lowercase() to decode(part.substringAfter('=', ""))
        }
        val secret = normalizeKey(params["secret"] ?: return null) ?: return null
        val algorithm = params["algorithm"]?.let { name ->
            TotpConfig.Algorithm.values().firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return null
        } ?: TotpConfig.Algorithm.SHA1
        val digits = params["digits"]?.let { it.toIntOrNull()?.takeIf { d -> d in 6..8 } ?: return null } ?: 6
        val period = params["period"]?.let { it.toIntOrNull()?.takeIf { p -> p in 1..300 } ?: return null } ?: 30
        val labelIssuer = label.substringBefore(':', "").trim().takeIf { label.contains(':') && it.isNotEmpty() }
        val account = (if (label.contains(':')) label.substringAfter(':') else label).trim().takeIf { it.isNotEmpty() }
        val issuer = params["issuer"]?.trim()?.takeIf { it.isNotEmpty() } ?: labelIssuer
        return TotpConfig(secret, algorithm, digits, period, issuer, account)
    }

    /** Uppercase Base32 without padding, spaces or dashes; null when it isn't valid Base32 or shorter than [MIN_KEY_CHARS]. */
    fun normalizeKey(key: String): String? {
        val cleaned = key.filterNot { it.isWhitespace() || it == '-' }.trimEnd('=').uppercase()
        if (cleaned.length < MIN_KEY_CHARS || cleaned.any { it !in BASE32_ALPHABET }) return null
        val bytes = base32Decode(cleaned) ?: return null
        return if (bytes.isEmpty()) null else cleaned
    }

    /** RFC 4648 Base32 (no padding); null on a character outside the alphabet. */
    fun base32Decode(text: String): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        for (c in text.trimEnd('=').uppercase()) {
            val value = BASE32_ALPHABET.indexOf(c)
            if (value < 0) return null
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                out.write((buffer shr (bits - 8)) and 0xFF)
                bits -= 8
            }
        }
        return out.toByteArray()
    }

    /** The code for [config] at [timeMillis] (Unix time in milliseconds). */
    fun code(config: TotpConfig, timeMillis: Long): String {
        val key = base32Decode(config.secretBase32) ?: error("Invalid key")
        return hotp(key, Math.floorDiv(timeMillis / 1000, config.period.toLong()), config.digits, config.algorithm)
    }

    /** RFC 4226: HMAC of the 8-byte big-endian [counter], dynamic truncation, [digits] decimal digits. */
    fun hotp(key: ByteArray, counter: Long, digits: Int, algorithm: TotpConfig.Algorithm): String {
        val mac = Mac.getInstance(algorithm.macName)
        mac.init(SecretKeySpec(key, algorithm.macName))
        val message = ByteArray(8) { i -> (counter ushr (56 - 8 * i)).toByte() }
        val hash = mac.doFinal(message)
        val offset = hash[hash.size - 1].toInt() and 0x0F
        val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)
        var modulus = 1
        repeat(digits) { modulus *= 10 }
        return (binary % modulus).toString().padStart(digits, '0')
    }

    /** Seconds until the code for [config] changes (1..period). */
    fun secondsRemaining(config: TotpConfig, timeMillis: Long): Int =
        config.period - (Math.floorMod(timeMillis / 1000, config.period.toLong())).toInt()

    /** "123 456" / "1234 5678": easier to read and type. */
    fun formatForDisplay(code: String): String = if (code.length < 6) code else {
        val half = (code.length + 1) / 2
        code.substring(0, half) + " " + code.substring(half)
    }

    /** Percent-encoding for link labels and the issuer (RFC 3986 unreserved characters kept). */
    internal fun encode(value: String): String = buildString {
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val c = byte.toInt().toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-._~@") append(c)
            else append('%').append("%02X".format(byte.toInt() and 0xFF))
        }
    }

    /** Percent-decoding that keeps "+" (a literal plus in a label, unlike form encoding). */
    private fun decode(value: String): String {
        val bytes = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%' && i + 2 < value.length) {
                val hex = value.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    bytes.write(hex)
                    i += 3
                    continue
                }
            }
            bytes.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return bytes.toString(Charsets.UTF_8.name())
    }
}
