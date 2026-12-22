@file:OptIn(ExperimentalForeignApi::class)

package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import platform.CoreCrypto.CCCrypt
import platform.CoreCrypto.CCHmac
import platform.CoreCrypto.CCOperation
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCDecrypt
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCHmacAlgSHA256
import platform.CoreCrypto.kCCOptionPKCS7Padding
import platform.CoreCrypto.kCCSuccess
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.create
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecDuplicateItem
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.posix.memcpy

/**
 * Хранилище мастер-ключей шифра секретов на iOS.
 *
 * Абстракция нужна тестам: реальный `KeychainIosKeyStore` трогает Keychain, а шифр обязан
 * проверяться без него. Боевой биндинг интерфейса — `@Provides` в `IosBindings`; у
 * [IosSecretCipher] нет дефолтного параметра, чтобы Metro не пытался подставить реализацию сам.
 */
interface IosKeyStore {
    /** Вернуть существующий ключ alias или создать и сохранить новый. */
    fun readOrCreate(alias: String): ByteArray

    /** Прочитать существующий ключ alias, не создавая новый; отсутствие — `null`. */
    fun read(alias: String): ByteArray?

    /** Удалить ключ alias; отсутствие ключа — не ошибка. */
    fun drop(alias: String)
}

/**
 * Keychain-реализация [IosKeyStore]: 32-байтный ключ на alias в generic password item.
 *
 * Атрибут `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` делает ключ доступным фоновым
 * задачам после первой разблокировки и не уезжает в бэкап на другое устройство. Запросы
 * собираются через `CFDictionaryCreateMutable`/`CFDictionarySetValue`, а не через Kotlin-Map:
 * Security API ждёт `CFDictionaryRef`, и мост через NSDictionary здесь не нужен. Все созданные
 * CoreFoundation-объекты освобождаются после вызова.
 */
class KeychainIosKeyStore : IosKeyStore {

    override fun readOrCreate(alias: String): ByteArray {
        read(alias)?.let { return it }
        val key = secureRandomBytes(KEY_BYTES)
        val status = add(alias, key)
        if (status == errSecSuccess) return key
        if (status == errSecDuplicateItem) {
            // Параллельный вызов успел создать item — читаем его, а не перезаписываем.
            read(alias)?.let { return it }
            if (update(alias, key) == errSecSuccess) return key
        }
        throw IllegalStateException("keychain key write failed: $status")
    }

    override fun drop(alias: String) {
        val query = baseQuery(alias) ?: return
        SecItemDelete(query)
        CFRelease(query)
    }

    override fun read(alias: String): ByteArray? = readKey(alias)

    private fun readKey(alias: String): ByteArray? = memScoped {
        val query = baseQuery(alias) ?: return null
        CFDictionarySetValue(query, kSecReturnData, kCFBooleanTrue)
        CFDictionarySetValue(query, kSecMatchLimit, kSecMatchLimitOne)
        val result = alloc<COpaquePointerVar>()
        result.value = null
        val status = SecItemCopyMatching(query, result.ptr)
        CFRelease(query)
        if (status != errSecSuccess) return null
        val data = CFBridgingRelease(result.value) as? NSData ?: return null
        val length = data.length.toInt()
        if (length == 0) return null
        val source = data.bytes ?: return null
        ByteArray(length).also { bytes ->
            bytes.usePinned { pinned ->
                memcpy(pinned.addressOf(0), source, data.length)
            }
        }
    }

    private fun add(alias: String, key: ByteArray): Int {
        val attributes = baseQuery(alias) ?: return -1
        CFDictionarySetValue(attributes, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
        val retainedData = CFBridgingRetain(key.toNSData())
        CFDictionarySetValue(attributes, kSecValueData, retainedData)
        val status = SecItemAdd(attributes, null)
        retainedData?.let { CFRelease(it) }
        CFRelease(attributes)
        return status
    }

    private fun update(alias: String, key: ByteArray): Int {
        val query = baseQuery(alias) ?: return -1
        val changes = CFDictionaryCreateMutable(
            null,
            0,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr,
        ) ?: run {
            CFRelease(query)
            return -1
        }
        val retainedData = CFBridgingRetain(key.toNSData())
        CFDictionarySetValue(changes, kSecValueData, retainedData)
        val status = SecItemUpdate(query, changes)
        retainedData?.let { CFRelease(it) }
        CFRelease(changes)
        CFRelease(query)
        return status
    }

    private fun baseQuery(alias: String): CFMutableDictionaryRef? {
        val dict = CFDictionaryCreateMutable(
            null,
            0,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr,
        ) ?: return null
        CFDictionarySetValue(dict, kSecClass, kSecClassGenericPassword)
        val service: CFStringRef? = CFStringCreateWithCString(null, SERVICE, kCFStringEncodingUTF8)
        val account: CFStringRef? = CFStringCreateWithCString(null, alias, kCFStringEncodingUTF8)
        if (service == null || account == null) {
            service?.let { CFRelease(it) }
            account?.let { CFRelease(it) }
            CFRelease(dict)
            return null
        }
        CFDictionarySetValue(dict, kSecAttrService, service)
        CFDictionarySetValue(dict, kSecAttrAccount, account)
        // Словарь с kCFTypeDictionary*CallBacks уже удержал строки; свои ссылки отпускаем.
        CFRelease(service)
        CFRelease(account)
        return dict
    }

    private fun ByteArray.toNSData(): NSData {
        if (isEmpty()) return NSData.create(bytes = null, length = 0uL)
        return usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
        }
    }

    private companion object {
        const val SERVICE = "ru.agimate.chat.secret"
        const val KEY_BYTES = 32
    }
}

/**
 * iOS-реализация [SecretCipher]: AES-256-CBC/PKCS7 + HMAC-SHA256 (encrypt-then-MAC) с мастер-ключом
 * в Keychain.
 *
 * Общий [ru.agimate.mobile.core.auth.KeystoreTokenStore] хранит в [SettingsStore] только
 * шифротекст и получает ключ через этот [SecretCipher], поэтому второго биндинга `TokenStore` не
 * нужно: и токены, и черновики защищены одним механизмом, а мастер-ключ привязан к alias и не
 * покидает Keychain. Формат iOS не обязан совпадать с Android (`iv || ciphertext`): совместимость
 * формата требуется только между версиями Android. Здесь формат версионированный:
 * `v1.<iv>.<ciphertext>.<mac>` в base64url без паддинга, MAC считается по `v1 || iv || ciphertext`.
 *
 * Ключи шифрования и MAC выводятся из мастер-ключа разными доменами (`SHA256(master + "enc")` и
 * `SHA256(master + "mac")`). Любая порча: неверная версия, алфавит, длины, MAC или AES-паддинг —
 * даёт `null`, без исключений и без логирования содержимого.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosSecretCipher @Inject constructor(
    private val keyStore: IosKeyStore,
) : SecretCipher {

    override fun encrypt(alias: String, plain: String): String {
        val master = keyStore.readOrCreate(alias)
        check(master.size == MASTER_KEY_BYTES) { "keychain key has wrong size" }
        val encKey = sha256Bytes(master + SUFFIX_ENC)
        val macKey = sha256Bytes(master + SUFFIX_MAC)
        val iv = secureRandomBytes(IV_BYTES)
        val ciphertext = aesCrypt(kCCEncrypt, encKey, iv, plain.encodeToByteArray())
            ?: throw IllegalStateException("aes encrypt failed")
        val mac = hmacSha256(macKey, VERSION_BYTES + iv + ciphertext)
        return "$VERSION.${encodeBase64Url(iv)}.${encodeBase64Url(ciphertext)}.${encodeBase64Url(mac)}"
    }

    override fun decrypt(alias: String, encoded: String): String? = runCatching {
        val parts = encoded.split('.')
        if (parts.size != 4 || parts[0] != VERSION) return@runCatching null
        val iv = decodeBase64Url(parts[1]) ?: return@runCatching null
        val ciphertext = decodeBase64Url(parts[2]) ?: return@runCatching null
        val mac = decodeBase64Url(parts[3]) ?: return@runCatching null
        if (iv.size != IV_BYTES || mac.size != MAC_BYTES || ciphertext.isEmpty()) {
            return@runCatching null
        }
        // Расшифровка не создаёт ключ: после dropKey старый шифротекст не должен воскрешать
        // новый ключ в Keychain — просто null.
        val master = keyStore.read(alias) ?: return@runCatching null
        if (master.size != MASTER_KEY_BYTES) return@runCatching null
        val encKey = sha256Bytes(master + SUFFIX_ENC)
        val macKey = sha256Bytes(master + SUFFIX_MAC)
        val expected = hmacSha256(macKey, VERSION_BYTES + iv + ciphertext)
        if (!constantTimeEquals(expected, mac)) return@runCatching null
        val plain = aesCrypt(kCCDecrypt, encKey, iv, ciphertext) ?: return@runCatching null
        plain.decodeToString()
    }.getOrNull()

    override fun dropKey(alias: String) {
        keyStore.drop(alias)
    }

    private fun aesCrypt(
        operation: CCOperation,
        key: ByteArray,
        iv: ByteArray,
        input: ByteArray,
    ): ByteArray? {
        // Буфер вывода с запасом на блок PKCS7; для пустого входа закрепляем один фиктивный байт,
        // чтобы addressOf(0) не выходил за границы массива.
        val output = ByteArray(input.size + BLOCK_BYTES)
        val actualInput = if (input.isEmpty()) ByteArray(1) else input
        return memScoped {
            val moved = alloc<ULongVar>()
            moved.value = 0uL
            val status = key.usePinned { keyPinned ->
                iv.usePinned { ivPinned ->
                    actualInput.usePinned { inputPinned ->
                        output.usePinned { outputPinned ->
                            CCCrypt(
                                operation,
                                kCCAlgorithmAES,
                                kCCOptionPKCS7Padding,
                                keyPinned.addressOf(0),
                                key.size.toULong(),
                                ivPinned.addressOf(0),
                                inputPinned.addressOf(0),
                                input.size.toULong(),
                                outputPinned.addressOf(0),
                                output.size.toULong(),
                                moved.ptr,
                            )
                        }
                    }
                }
            }
            if (status != kCCSuccess) return@memScoped null
            output.copyOf(moved.value.toInt())
        }
    }

    private fun hmacSha256(key: ByteArray, message: ByteArray): ByteArray {
        val mac = ByteArray(MAC_BYTES)
        key.usePinned { keyPinned ->
            message.usePinned { messagePinned ->
                mac.usePinned { macPinned ->
                    CCHmac(
                        kCCHmacAlgSHA256,
                        keyPinned.addressOf(0),
                        key.size.toULong(),
                        messagePinned.addressOf(0),
                        message.size.toULong(),
                        macPinned.addressOf(0),
                    )
                }
            }
        }
        return mac
    }

    private fun encodeBase64Url(bytes: ByteArray): String =
        ByteString.of(*bytes).base64Url(includePadding = false)

    private fun decodeBase64Url(part: String): ByteArray? {
        if (part.isEmpty() || !BASE64_URL.matches(part)) return null
        return part.decodeBase64()?.toByteArray()
    }

    /** Сравнение MAC постоянного времени: без раннего выхода и без `contentEquals`. */
    private fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var difference = 0
        for (index in a.indices) {
            difference = difference or (a[index].toInt() xor b[index].toInt())
        }
        return difference == 0
    }

    private companion object {
        const val VERSION = "v1"
        const val MASTER_KEY_BYTES = 32
        const val IV_BYTES = 16
        const val MAC_BYTES = 32
        const val BLOCK_BYTES = 16

        val VERSION_BYTES = VERSION.encodeToByteArray()
        val SUFFIX_ENC = "enc".encodeToByteArray()
        val SUFFIX_MAC = "mac".encodeToByteArray()
        val BASE64_URL = Regex("[A-Za-z0-9_-]+")
    }
}
