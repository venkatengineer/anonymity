package com.veil.vault.core.crypto

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Serialized Argon2id parameter profile stored alongside each credential verifier.
 */
data class Argon2Params(
    val memoryKiB: Int = CryptoConstants.ARGON2_DEFAULT_MEMORY_KIB,
    val iterations: Int = CryptoConstants.ARGON2_DEFAULT_ITERATIONS,
    val parallelism: Int = CryptoConstants.ARGON2_DEFAULT_PARALLELISM,
    val hashLengthBytes: Int = CryptoConstants.ARGON2_DEFAULT_HASH_LENGTH,
    val version: Int = CryptoConstants.ARGON2_VERSION_13
) {
    init {
        require(memoryKiB >= 8) { "Argon2 memory must be >= 8 KiB" }
        require(iterations >= 1) { "Argon2 iterations must be >= 1" }
        require(parallelism >= 1) { "Argon2 parallelism must be >= 1" }
        require(hashLengthBytes >= 16) { "Argon2 output length must be >= 16 bytes" }
    }

    fun serialize(): String =
        "v=$version;m=$memoryKiB;t=$iterations;p=$parallelism;l=$hashLengthBytes"

    companion object {
        fun deserialize(encoded: String): Argon2Params {
            val parts = encoded.split(";").associate { token ->
                val kv = token.split("=", limit = 2)
                require(kv.size == 2) { "Malformed Argon2 parameter string." }
                kv[0] to kv[1].toInt()
            }
            return Argon2Params(
                version = parts.getValue("v"),
                memoryKiB = parts.getValue("m"),
                iterations = parts.getValue("t"),
                parallelism = parts.getValue("p"),
                hashLengthBytes = parts.getValue("l")
            )
        }
    }
}

/**
 * Password-based key derivation using BouncyCastle's RFC 9106 Argon2id generator
 * and domain-separated HMAC-SHA256 subkey expansion.
 */
interface PasswordKeyDerivator {
    val defaultParams: Argon2Params

    fun deriveMasterMaterial(
        password: CharArray,
        salt: ByteArray,
        params: Argon2Params = defaultParams
    ): ByteArray

    fun deriveAuthVerifier(
        masterMaterial: ByteArray,
        credentialTypeName: String,
        credentialId: String
    ): ByteArray

    fun deriveVaultKek(
        masterMaterial: ByteArray,
        vaultKeyId: String
    ): ByteArray

    fun constantTimeEquals(expected: ByteArray, actual: ByteArray): Boolean
}

@Singleton
class BouncyCastleArgon2KeyDerivator(
    override val defaultParams: Argon2Params
) : PasswordKeyDerivator {

    @Inject
    constructor() : this(Argon2Params())

    override fun deriveMasterMaterial(
        password: CharArray,
        salt: ByteArray,
        params: Argon2Params
    ): ByteArray {
        require(password.isNotEmpty()) { "Password must not be empty." }
        require(salt.size >= 16) { "Salt must be at least 16 bytes." }

        val passwordBytes = encodeCharsToUtf8Bytes(password)
        return try {
            val builder = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(params.version)
                .withSalt(salt)
                .withMemoryAsKB(params.memoryKiB)
                .withIterations(params.iterations)
                .withParallelism(params.parallelism)
            val generator = Argon2BytesGenerator()
            generator.init(builder.build())
            val output = ByteArray(params.hashLengthBytes)
            generator.generateBytes(passwordBytes, output)
            output
        } finally {
            MemoryCleaner.wipe(passwordBytes)
        }
    }

    override fun deriveAuthVerifier(
        masterMaterial: ByteArray,
        credentialTypeName: String,
        credentialId: String
    ): ByteArray {
        val context = "veil:auth-verifier:v1|$credentialTypeName|$credentialId"
            .toByteArray(StandardCharsets.UTF_8)
        return hmacSha256(masterMaterial, context)
    }

    override fun deriveVaultKek(
        masterMaterial: ByteArray,
        vaultKeyId: String
    ): ByteArray {
        val context = "veil:vault-kek:v1|$vaultKeyId".toByteArray(StandardCharsets.UTF_8)
        return hmacSha256(masterMaterial, context)
    }

    override fun constantTimeEquals(expected: ByteArray, actual: ByteArray): Boolean {
        return MessageDigest.isEqual(expected, actual)
    }

    private fun hmacSha256(key: ByteArray, info: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(info)
    }

    private fun encodeCharsToUtf8Bytes(chars: CharArray): ByteArray {
        val encoder = StandardCharsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val byteBuffer = encoder.encode(CharBuffer.wrap(chars))
        val result = ByteArray(byteBuffer.remaining())
        byteBuffer.get(result)
        if (byteBuffer.hasArray()) {
            MemoryCleaner.wipe(byteBuffer.array())
        }
        return result
    }
}
