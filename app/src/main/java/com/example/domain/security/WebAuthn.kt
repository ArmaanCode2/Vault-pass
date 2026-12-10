package com.example.domain.security

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import kotlin.io.encoding.Base64

/**
 * A minimal CBOR encoder (RFC 8949) for what WebAuthn needs: integers, byte strings, text strings and maps. Maps are
 * written in the order given, so callers pass them in CTAP2 canonical order (shorter keys first, then bytewise).
 */
object Cbor {
    fun encode(value: Any): ByteArray = ByteArrayOutputStream().also { write(it, value) }.toByteArray()

    private fun write(out: ByteArrayOutputStream, value: Any) {
        when (value) {
            is Int -> writeInteger(out, value.toLong())
            is Long -> writeInteger(out, value)
            is ByteArray -> {
                head(out, 2, value.size.toLong())
                out.write(value)
            }
            is String -> {
                val bytes = value.toByteArray(Charsets.UTF_8)
                head(out, 3, bytes.size.toLong())
                out.write(bytes)
            }
            is Map<*, *> -> {
                head(out, 5, value.size.toLong())
                for ((key, item) in value) {
                    write(out, requireNotNull(key))
                    write(out, requireNotNull(item))
                }
            }
            else -> throw IllegalArgumentException("Unsupported CBOR value: ${value::class.java.simpleName}")
        }
    }

    private fun writeInteger(out: ByteArrayOutputStream, value: Long) =
        if (value >= 0) head(out, 0, value) else head(out, 1, -1 - value)

    private fun head(out: ByteArrayOutputStream, major: Int, length: Long) {
        // Additional information: the length itself below 24, else 24/25/26/27 for a 1/2/4/8-byte length that follows.
        val (info, extraBytes) = when {
            length < 24 -> length.toInt() to 0
            length < 0x100 -> 24 to 1
            length < 0x10000 -> 25 to 2
            length < 0x100000000L -> 26 to 4
            else -> 27 to 8
        }
        out.write((major shl 5) or info)
        for (i in extraBytes - 1 downTo 0) out.write((length ushr (8 * i)).toInt() and 0xFF)
    }
}

/**
 * WebAuthn for VaultPass passkeys: ES256 (P-256) keys, "none" attestation, sign count 0, and the JSON that Android's
 * Credential Manager passes between the requesting app (or browser) and VaultPass.
 *
 * VaultPass passkeys are synced and backed up with the vault, so they are marked backup eligible and backed up (BE, BS),
 * like Google Password Manager's. The private key is a software key stored in the encrypted vault (PKCS#8).
 */
object WebAuthn {
    const val ALG_ES256 = -7
    const val TYPE_CREATE = "webauthn.create"
    const val TYPE_GET = "webauthn.get"

    const val FLAG_UP = 0x01
    const val FLAG_UV = 0x04
    const val FLAG_BE = 0x08
    const val FLAG_BS = 0x10
    const val FLAG_AT = 0x40

    /** 32 random bytes, like Android's sample provider. */
    const val CREDENTIAL_ID_BYTES = 32

    /** "None" attestation: no authenticator model is claimed. */
    private val AAGUID = ByteArray(16)

    private val base64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)
    private val base64Standard = Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(bytes: ByteArray): String = base64Url.encode(bytes)

    /** Base64url (padding optional), or standard base64 some sites send; null when it is neither. */
    fun decode(text: String?): ByteArray? {
        val value = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return try {
            base64Url.decode(value)
        } catch (e: IllegalArgumentException) {
            try {
                base64Standard.decode(value)
            } catch (e: IllegalArgumentException) {
                null
            }
        }
    }

    /** The same id written as base64url without padding; null when it isn't base64url. */
    fun normalizeId(text: String?): String? = decode(text)?.let { encode(it) }

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    /** The origin Android gives an app: its signing certificate's SHA-256, base64url. */
    fun appOrigin(signingCertificate: ByteArray): String = "android:apk-key-hash:" + encode(sha256(signingCertificate))

    fun newCredentialId(random: SecureRandom = SecureRandom()): ByteArray = ByteArray(CREDENTIAL_ID_BYTES).also { random.nextBytes(it) }

    fun generateKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), SecureRandom()) }.generateKeyPair()

    fun privateKey(pkcs8: ByteArray): PrivateKey = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(pkcs8))

    /** rpIdHash | flags | signCount (big-endian) | attested credential data (registration only, sets AT). */
    fun authenticatorData(rpId: String, flags: Int, signCount: Long = 0, attestedCredentialData: ByteArray? = null): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(sha256(rpId.toByteArray(Charsets.UTF_8)))
        out.write((flags or if (attestedCredentialData != null) FLAG_AT else 0) and 0xFF)
        for (i in 3 downTo 0) out.write((signCount ushr (8 * i)).toInt() and 0xFF)
        attestedCredentialData?.let { out.write(it) }
        return out.toByteArray()
    }

    /** AAGUID | credentialId length (2 bytes) | credentialId | COSE public key. */
    fun attestedCredentialData(credentialId: ByteArray, publicKey: ECPublicKey): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(AAGUID)
        out.write((credentialId.size shr 8) and 0xFF)
        out.write(credentialId.size and 0xFF)
        out.write(credentialId)
        out.write(coseKey(publicKey))
        return out.toByteArray()
    }

    /** The public key as a COSE_Key: EC2 (1: 2), ES256 (3: -7), P-256 (-1: 1), x (-2), y (-3). */
    fun coseKey(publicKey: ECPublicKey): ByteArray = Cbor.encode(
        linkedMapOf<Any, Any>(
            1 to 2,
            3 to ALG_ES256,
            -1 to 1,
            -2 to fixed32(publicKey.w.affineX),
            -3 to fixed32(publicKey.w.affineY)
        )
    )

    /** `{"fmt": "none", "attStmt": {}, "authData": ...}`. */
    fun attestationObject(authenticatorData: ByteArray): ByteArray = Cbor.encode(
        linkedMapOf<Any, Any>("fmt" to "none", "attStmt" to emptyMap<Any, Any>(), "authData" to authenticatorData)
    )

    /** The client data an app's request is signed over ([packageName] is added like Google Password Manager does). */
    fun clientDataJson(type: String, challenge: String, origin: String, packageName: String? = null): ByteArray =
        buildJsonObject {
            put("type", type)
            put("challenge", challenge)
            put("origin", origin)
            if (packageName != null) put("androidPackageName", packageName)
        }.toString().toByteArray(Charsets.UTF_8)

    /** ES256 signature (DER) over authenticatorData | clientDataHash. */
    fun sign(privateKey: PrivateKey, authenticatorData: ByteArray, clientDataHash: ByteArray): ByteArray =
        Signature.getInstance("SHA256withECDSA").run {
            initSign(privateKey)
            update(authenticatorData)
            update(clientDataHash)
            sign()
        }

    private fun fixed32(value: BigInteger): ByteArray {
        val bytes = value.toByteArray()
        return when {
            bytes.size == 32 -> bytes
            bytes.size > 32 -> bytes.copyOfRange(bytes.size - 32, bytes.size)
            else -> ByteArray(32 - bytes.size) + bytes
        }
    }

    /** What VaultPass reads from a registration request (`PublicKeyCredentialCreationOptions` as JSON). */
    data class CreationOptions(
        val rpId: String?,
        val rpName: String,
        val userHandle: ByteArray,
        val userName: String,
        val userDisplayName: String,
        val challenge: String,
        /** Algorithms the site accepts; empty means the defaults (ES256 among them). */
        val algorithms: List<Int>,
        val excludeCredentialIds: Set<String>,
        val userVerification: String?,
        val credProps: Boolean
    ) {
        val supportsEs256: Boolean get() = algorithms.isEmpty() || ALG_ES256 in algorithms
        val userVerificationRequired: Boolean get() = userVerification == "required"
    }

    /** What VaultPass reads from a sign-in request (`PublicKeyCredentialRequestOptions` as JSON). */
    data class RequestOptions(
        val rpId: String?,
        val challenge: String,
        /** Empty: any of the site's passkeys may be used. */
        val allowCredentialIds: Set<String>,
        val userVerification: String?
    ) {
        val userVerificationRequired: Boolean get() = userVerification == "required"
    }

    /**
     * Names are kept to [MAX_NAME] characters (WebAuthn lets authenticators shorten them to 64 bytes), so a passkey
     * always fits in one synced custom field.
     */
    const val MAX_NAME = 64

    /** WebAuthn's limit for a user handle. */
    const val MAX_USER_HANDLE_BYTES = 64

    /**
     * Null when the JSON is not a usable request (no challenge, a user id missing or over 64 bytes, or ids that aren't
     * base64url).
     */
    fun parseCreationOptions(text: String): CreationOptions? = try {
        val root = json.parseToJsonElement(text) as JsonObject
        val rp = root["rp"] as? JsonObject
        val user = root["user"] as JsonObject
        val userHandle = decode(user.string("id"))?.takeIf { it.size <= MAX_USER_HANDLE_BYTES } ?: return null
        val challenge = normalizeId(root.string("challenge")) ?: return null
        val algorithms = (root["pubKeyCredParams"] as? JsonArray).orEmpty().mapNotNull { item ->
            val param = item as? JsonObject ?: return@mapNotNull null
            if (param.string("type") != null && param.string("type") != "public-key") return@mapNotNull null
            param["alg"]?.jsonPrimitive?.intOrNull
        }
        val selection = root["authenticatorSelection"] as? JsonObject
        val extensions = root["extensions"] as? JsonObject
        CreationOptions(
            rpId = rp?.string("id")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
            rpName = rp?.string("name").orEmpty().take(MAX_NAME),
            userHandle = userHandle,
            userName = user.string("name").orEmpty().take(MAX_NAME),
            userDisplayName = user.string("displayName").orEmpty().take(MAX_NAME),
            challenge = challenge,
            algorithms = algorithms,
            excludeCredentialIds = credentialIds(root["excludeCredentials"]),
            userVerification = selection?.string("userVerification"),
            credProps = (extensions?.get("credProps") as? JsonPrimitive)?.booleanOrNull == true
        )
    } catch (e: Exception) {
        null
    }

    fun parseRequestOptions(text: String): RequestOptions? = try {
        val root = json.parseToJsonElement(text) as JsonObject
        val challenge = normalizeId(root.string("challenge")) ?: return null
        RequestOptions(
            rpId = root.string("rpId")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
            challenge = challenge,
            allowCredentialIds = credentialIds(root["allowCredentials"]),
            userVerification = root.string("userVerification")
        )
    } catch (e: Exception) {
        null
    }

    /** Normalised ids; one that can't be read stays as it is (it matches no passkey, but the list isn't empty). */
    private fun credentialIds(element: Any?): Set<String> = (element as? JsonArray).orEmpty().mapNotNull { item ->
        (item as? JsonObject)?.string("id")?.let { normalizeId(it) ?: it }
    }.toSet()

    private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** The registration result (`PublicKeyCredential` with an attestation response) as Credential Manager expects it. */
    fun registrationResponseJson(
        credentialId: ByteArray,
        clientDataJson: ByteArray,
        authenticatorData: ByteArray,
        publicKeySpki: ByteArray,
        credProps: Boolean
    ): String {
        val id = encode(credentialId)
        return buildJsonObject {
            put("id", id)
            put("rawId", id)
            put("type", "public-key")
            put("authenticatorAttachment", "platform")
            put("response", buildJsonObject {
                put("clientDataJSON", encode(clientDataJson))
                put("attestationObject", encode(attestationObject(authenticatorData)))
                put("authenticatorData", encode(authenticatorData))
                put("transports", buildJsonArray {
                    add(JsonPrimitive("internal"))
                    add(JsonPrimitive("hybrid"))
                })
                put("publicKeyAlgorithm", ALG_ES256)
                put("publicKey", encode(publicKeySpki))
            })
            put("clientExtensionResults", buildJsonObject {
                if (credProps) put("credProps", buildJsonObject { put("rk", true) })
            })
        }.toString()
    }

    /** The sign-in result (`PublicKeyCredential` with an assertion response). */
    fun assertionResponseJson(
        credentialId: ByteArray,
        clientDataJson: ByteArray,
        authenticatorData: ByteArray,
        signature: ByteArray,
        userHandle: ByteArray
    ): String {
        val id = encode(credentialId)
        return buildJsonObject {
            put("id", id)
            put("rawId", id)
            put("type", "public-key")
            put("authenticatorAttachment", "platform")
            put("response", buildJsonObject {
                put("clientDataJSON", encode(clientDataJson))
                put("authenticatorData", encode(authenticatorData))
                put("signature", encode(signature))
                put("userHandle", encode(userHandle))
            })
            put("clientExtensionResults", buildJsonObject { })
        }.toString()
    }
}
