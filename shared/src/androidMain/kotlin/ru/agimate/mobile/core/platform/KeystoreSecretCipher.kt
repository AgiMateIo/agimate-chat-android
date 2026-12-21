package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ru.agimate.mobile.core.auth.KeystoreCipher

/**
 * Временная Android-реализация [SecretCipher]: делегирует [KeystoreCipher] с тем же alias.
 * Формат шифротекста и имена ключей не меняются.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class KeystoreSecretCipher @Inject constructor() : SecretCipher {

    override fun encrypt(alias: String, plain: String): String = KeystoreCipher(alias).encrypt(plain)

    override fun decrypt(alias: String, encoded: String): String? = KeystoreCipher(alias).decrypt(encoded)

    override fun dropKey(alias: String) {
        KeystoreCipher(alias).dropKey()
    }
}
