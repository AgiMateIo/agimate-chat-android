package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Временная desktop-реализация фазы 4: [Crypto] на стандартных примитивах JCA, как `JcaCrypto`
 * на Android.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopCrypto @Inject constructor() : Crypto {

    private val random = SecureRandom()

    override fun sha256(input: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(input)

    override fun base64UrlNoPad(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    override fun randomBytes(size: Int): ByteArray =
        ByteArray(size).also { random.nextBytes(it) }
}
