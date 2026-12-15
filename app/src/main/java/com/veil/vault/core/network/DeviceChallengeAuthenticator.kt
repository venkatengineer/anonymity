package com.veil.vault.core.network

import com.veil.vault.core.crypto.AesGcmCipher
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.Security
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Cryptographic challenge-response identity verifier for approved peer devices.
 *
 * Uses Ed25519 (with ECDSA P-256 fallback) X.509 public keys so peer authentication
 * never relies on spoofable Bluetooth names, MAC addresses, or Wi-Fi SSIDs.
 */
@Singleton
class DeviceChallengeAuthenticator @Inject constructor(
    private val aesGcmCipher: AesGcmCipher
) {
    init {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(BouncyCastleProvider())
        }
    }

    fun generateChallengeNonce(): ByteArray = aesGcmCipher.generateRandomBytes(32)

    fun generateEd25519KeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("Ed25519", BouncyCastleProvider.PROVIDER_NAME)
        return kpg.generateKeyPair()
    }

    fun encodePublicKeyBase64(publicKey: PublicKey): String {
        return Base64.getEncoder().encodeToString(publicKey.encoded)
    }

    fun isValidPublicKeyIdentity(publicKeyBase64: String): Boolean {
        return decodePublicKey(publicKeyBase64) != null
    }

    fun signChallenge(privateKey: java.security.PrivateKey, challenge: ByteArray): ByteArray {
        val sig = Signature.getInstance(privateKey.algorithm, BouncyCastleProvider.PROVIDER_NAME)
        sig.initSign(privateKey)
        sig.update(challenge)
        return sig.sign()
    }

    fun verifyChallengeSignature(
        publicKeyBase64: String,
        challenge: ByteArray,
        signatureBytes: ByteArray
    ): Boolean {
        if (challenge.size < 16 || signatureBytes.isEmpty()) return false
        val publicKey = decodePublicKey(publicKeyBase64) ?: return false
        return try {
            val alg = when (publicKey.algorithm.uppercase()) {
                "ED25519", "EDDSA" -> "Ed25519"
                "EC" -> "SHA256withECDSA"
                else -> return false
            }
            val sig = Signature.getInstance(alg, BouncyCastleProvider.PROVIDER_NAME)
            sig.initVerify(publicKey)
            sig.update(challenge)
            sig.verify(signatureBytes)
        } catch (_: Exception) {
            false
        }
    }

    private fun decodePublicKey(publicKeyBase64: String): PublicKey? {
        val bytes = try {
            Base64.getDecoder().decode(publicKeyBase64.trim())
        } catch (_: Exception) {
            return null
        }
        val spec = X509EncodedKeySpec(bytes)
        for (alg in listOf("Ed25519", "EC")) {
            try {
                return KeyFactory.getInstance(alg, BouncyCastleProvider.PROVIDER_NAME)
                    .generatePublic(spec)
            } catch (_: Exception) {
            }
        }
        return null
    }
}
