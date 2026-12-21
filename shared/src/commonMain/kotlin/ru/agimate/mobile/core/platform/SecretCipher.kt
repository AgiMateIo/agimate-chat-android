package ru.agimate.mobile.core.platform

/**
 * Шифрование секретов, которые не должны лежать на диске открытыми: токенов и черновиков.
 *
 * `alias` — имя ключа, оно же часть формата хранения: `agimate.tokens.v1` для токенов входа,
 * `agimate.drafts.key` для черновиков. Формат шифротекста тоже менять нельзя: Android пишет
 * `iv || ciphertext` в base64 (1 байт длины IV, IV, затем шифротекст, AES-256-GCM).
 *
 * [decrypt] возвращает `null`, если расшифровать не удалось: ключ перевыпущен системой, данные
 * повреждены или бэкап приехал с чужого устройства. Это не ошибка, а признак «секрета нет».
 *
 * Временная Android-реализация — `KeystoreSecretCipher` (Android Keystore, AES-256-GCM).
 */
interface SecretCipher {
    fun encrypt(alias: String, plain: String): String
    fun decrypt(alias: String, encoded: String): String?
    fun dropKey(alias: String)
}
