package ru.agimate.mobile.core.auth

import dev.zacsweers.metro.Inject
import ru.agimate.mobile.core.platform.Crypto

/**
 * PKCE S256. Требования сервера жёсткие и проверяются молча: challenge неверной длины или с
 * символами вне base64url просто игнорируется, и вход заканчивается `?error=invalid_request` — без
 * объяснения, что именно не так.
 *
 * - verifier — 43–128 символов из `A–Z a–z 0–9 - . _ ~`; 32 случайных байта в base64url без
 *   паддинга дают ровно 43;
 * - challenge — base64url-без-паддинга от SHA-256(ASCII(verifier)), ровно 43 символа;
 * - метод только S256; параметр `code_challenge_method` сервер не читает вовсе.
 */
class Pkce @Inject constructor(private val crypto: Crypto) {

    fun createVerifier(): String = crypto.base64UrlNoPad(crypto.randomBytes(VERIFIER_BYTES))

    fun challengeOf(verifier: String): String =
        crypto.base64UrlNoPad(crypto.sha256(verifier.toByteArray(Charsets.US_ASCII)))

    private companion object {
        const val VERIFIER_BYTES = 32
    }
}
