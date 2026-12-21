package ru.agimate.mobile.core.platform

/**
 * Криптографические примитивы общего кода: PKCE (`S256`-челлендж), base64url без паддинга и
 * криптостойкие случайные байты для verifier'а.
 *
 * Временная Android-реализация — `JcaCrypto` (`MessageDigest`, `SecureRandom`, `Base64`).
 */
interface Crypto {
    fun sha256(input: ByteArray): ByteArray
    fun base64UrlNoPad(bytes: ByteArray): String
    fun randomBytes(size: Int): ByteArray
}
