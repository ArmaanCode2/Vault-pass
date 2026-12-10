package com.example.service

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.InputStream
import java.security.SecureRandom

/**
 * A site's password rules in Apple's Password Rules language ("minlength: 8; maxlength: 16; required: lower, upper;
 * required: digit; allowed: [-_.]; max-consecutive: 2"), and a generator that follows them. Only printable ASCII
 * (no space) is ever generated; characters of a rule outside it are dropped.
 */
data class PasswordRules(
    val minLength: Int? = null,
    val maxLength: Int? = null,
    /** Each set needs at least one character. */
    val required: List<Set<Char>> = emptyList(),
    /** Characters allowed besides the required ones; empty with no required sets: all printable ASCII. */
    val allowed: Set<Char> = emptySet(),
    val maxConsecutive: Int? = null
) {
    companion object {
        private const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
        private const val DIGIT = "0123456789"
        /** Apple's "special" class (its space is left out). */
        private const val SPECIAL = "-~!@#$%^&*_+=`|(){}[:;\"'<>,.?]/\\"
        private val ASCII_PRINTABLE: Set<Char> = (0x21..0x7E).map { it.toChar() }.toSet()

        const val DEFAULT_LENGTH = 20

        /** Parses a rules string; unknown rules are ignored. */
        fun parse(text: String): PasswordRules {
            var minLength: Int? = null
            var maxLength: Int? = null
            var maxConsecutive: Int? = null
            val required = mutableListOf<Set<Char>>()
            val allowed = mutableSetOf<Char>()
            for (rule in splitOutsideBrackets(text, ';')) {
                val name = rule.substringBefore(':').trim().lowercase()
                val value = rule.substringAfter(':', "").trim()
                when (name) {
                    "minlength" -> minLength = value.toIntOrNull()?.takeIf { it > 0 }
                    "maxlength" -> maxLength = value.toIntOrNull()?.takeIf { it > 0 }
                    "max-consecutive" -> maxConsecutive = value.toIntOrNull()?.takeIf { it > 0 }
                    "required" -> classes(value).takeIf { it.isNotEmpty() }?.let { required += it }
                    "allowed" -> allowed += classes(value)
                }
            }
            if (minLength != null && maxLength != null && minLength > maxLength) maxLength = null
            return PasswordRules(minLength, maxLength, required, allowed, maxConsecutive)
        }

        /** The characters of a comma-separated list of classes (upper, lower, digit, special, ascii-printable, [..]). */
        private fun classes(value: String): Set<Char> = splitOutsideBrackets(value, ',').flatMap { item ->
            val token = item.trim()
            when {
                token.startsWith("[") && token.endsWith("]") && token.length >= 2 ->
                    token.substring(1, token.length - 1).toSet()
                token.equals("upper", true) -> UPPER.toSet()
                token.equals("lower", true) -> LOWER.toSet()
                token.equals("digit", true) -> DIGIT.toSet()
                token.equals("special", true) -> SPECIAL.toSet()
                token.equals("ascii-printable", true) || token.equals("unicode", true) -> ASCII_PRINTABLE
                else -> emptySet()
            }
        }.filter { it in ASCII_PRINTABLE }.toSet()

        /**
         * Splits [text] at [separator] outside custom classes. A custom class ends at the "]" that isn't directly
         * followed by another "]" (so "[-.]]" holds "-", "." and "]").
         */
        internal fun splitOutsideBrackets(text: String, separator: Char): List<String> {
            val parts = mutableListOf<String>()
            val current = StringBuilder()
            var inClass = false
            var i = 0
            while (i < text.length) {
                val c = text[i]
                when {
                    inClass && c == ']' && text.getOrNull(i + 1) == ']' -> {
                        current.append(c)
                    }
                    inClass && c == ']' -> {
                        current.append(c)
                        inClass = false
                    }
                    !inClass && c == '[' -> {
                        current.append(c)
                        inClass = true
                    }
                    !inClass && c == separator -> {
                        parts += current.toString()
                        current.clear()
                    }
                    else -> current.append(c)
                }
                i++
            }
            if (current.isNotBlank()) parts += current.toString()
            return parts.filter { it.isNotBlank() }
        }
    }

    /** The length a generated password gets: [DEFAULT_LENGTH] within the site's limits. */
    val length: Int
        get() {
            var length = DEFAULT_LENGTH
            minLength?.let { length = maxOf(length, it) }
            maxLength?.let { length = minOf(length, it) }
            return maxOf(length, required.size, 1)
        }

    /** All characters a password may contain. */
    val alphabet: Set<Char>
        get() = if (required.isEmpty() && allowed.isEmpty()) ASCII_PRINTABLE else required.flatten().toSet() + allowed

    /** A random password following these rules: one character of each required set, the rest from [alphabet]. */
    fun generate(random: SecureRandom = SecureRandom()): String {
        val pool = alphabet.toList()
        repeat(100) {
            val chars = ArrayList<Char>(length)
            required.forEach { set -> chars += set.toList()[random.nextInt(set.size)] }
            while (chars.size < length) chars += pool[random.nextInt(pool.size)]
            for (i in chars.indices.reversed()) {
                val j = random.nextInt(i + 1)
                val tmp = chars[i]; chars[i] = chars[j]; chars[j] = tmp
            }
            val password = String(chars.toCharArray())
            if (respectsMaxConsecutive(password)) return password
        }
        return String(CharArray(length) { pool[random.nextInt(pool.size)] })
    }

    /** No character repeated more than [maxConsecutive] times in a row. */
    fun respectsMaxConsecutive(password: String): Boolean {
        val max = maxConsecutive ?: return true
        var run = 1
        for (i in 1 until password.length) {
            run = if (password[i] == password[i - 1]) run + 1 else 1
            if (run > max) return false
        }
        return true
    }
}

/**
 * Apple's password-rules list (MIT licence), bundled as assets/password_rules.json (source and date in
 * assets/licenses/password_rules_NOTICE.txt): sites whose sign-up forms reject passwords that don't follow their
 * rules. A site's rules apply to its subdomains too, unless the list says "exact-domain-match-only".
 */
class PasswordRulesList private constructor(private val rules: Map<String, Pair<String, Boolean>>) {

    /** The rules for [host] (or its nearest listed parent domain); null when the site has none. */
    fun forHost(host: String): PasswordRules? {
        var domain = host.lowercase().trimEnd('.')
        var exact = true
        while (true) {
            rules[domain]?.let { (text, exactOnly) -> if (exact || !exactOnly) return PasswordRules.parse(text) }
            val dot = domain.indexOf('.')
            if (dot < 0 || domain.indexOf('.', dot + 1) < 0) return null
            domain = domain.substring(dot + 1)
            exact = false
        }
    }

    companion object {
        const val ASSET_NAME = "password_rules.json"

        @Volatile
        private var loaded: PasswordRulesList? = null

        /** The bundled list, parsed once. Reads an asset: call off the main thread. */
        fun get(context: Context): PasswordRulesList {
            loaded?.let { return it }
            return synchronized(this) {
                loaded ?: context.applicationContext.assets.open(ASSET_NAME).use { parse(it) }.also { loaded = it }
            }
        }

        fun parse(input: InputStream): PasswordRulesList {
            val root = Json.parseToJsonElement(input.bufferedReader(Charsets.UTF_8).readText()) as JsonObject
            val rules = HashMap<String, Pair<String, Boolean>>()
            for ((domain, value) in root) {
                val entry = value as? JsonObject ?: continue
                val text = entry["password-rules"]?.jsonPrimitive?.content ?: continue
                val exactOnly = entry["exact-domain-match-only"]?.jsonPrimitive?.content?.toBoolean() == true
                rules[domain.lowercase()] = text to exactOnly
            }
            return PasswordRulesList(rules)
        }
    }
}
