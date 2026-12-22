@file:OptIn(ExperimentalForeignApi::class)

package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import okio.ByteString
import platform.CoreCrypto.CC_SHA256
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault

/**
 * iOS-реализация [Crypto]: SHA-256 через CommonCrypto (`CC_SHA256`), base64url без паддинга
 * через okio, случайные байты через Keychain-качественный `SecRandomCopyBytes`.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosCrypto @Inject constructor() : Crypto {

    override fun sha256(input: ByteArray): ByteArray = sha256Bytes(input)

    override fun base64UrlNoPad(bytes: ByteArray): String =
        ByteString.of(*bytes).base64Url(includePadding = false)

    override fun randomBytes(size: Int): ByteArray = secureRandomBytes(size)
}

/** SHA-256 через CommonCrypto; буферы закрепляются на время вызова, временных указателей наружу нет. */
internal fun sha256Bytes(input: ByteArray): ByteArray {
    val digest = ByteArray(SHA256_BYTES)
    digest.usePinned { digestPinned ->
        val out = digestPinned.addressOf(0).reinterpret<UByteVar>()
        if (input.isEmpty()) {
            CC_SHA256(null, 0u, out)
        } else {
            input.usePinned { inputPinned ->
                CC_SHA256(inputPinned.addressOf(0), input.size.toUInt(), out)
            }
        }
    }
    return digest
}

/** Криптостойкие случайные байты `SecRandomCopyBytes`; отказ системного ГПСЧ — исключение. */
internal fun secureRandomBytes(size: Int): ByteArray {
    require(size >= 0) { "random size must not be negative: $size" }
    if (size == 0) return ByteArray(0)
    val bytes = ByteArray(size)
    val status = bytes.usePinned { pinned ->
        SecRandomCopyBytes(kSecRandomDefault, size.toULong(), pinned.addressOf(0))
    }
    if (status != errSecSuccess) {
        throw IllegalStateException("secure random failed")
    }
    return bytes
}

private const val SHA256_BYTES = 32
