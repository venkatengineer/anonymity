package com.veil.vault.core.crypto

/**
 * Typed cryptographic exception hierarchy.
 * Messages intentionally avoid leaking key bytes, nonces, or plaintext fragments.
 */
sealed class VeilCryptoException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

class AuthenticationTagMismatchException(cause: Throwable? = null) :
    VeilCryptoException("AEAD authentication tag verification failed.", cause)

class InvalidEnvelopeException(message: String, cause: Throwable? = null) :
    VeilCryptoException(message, cause)

class KeystoreUnavailableException(message: String, cause: Throwable? = null) :
    VeilCryptoException(message, cause)

class KeyWrappingException(message: String, cause: Throwable? = null) :
    VeilCryptoException(message, cause)

class KeyDestroyedException(message: String = "Required key material is missing or destroyed.") :
    VeilCryptoException(message)
