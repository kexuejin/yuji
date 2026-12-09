package app.yuji.atlas.core

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlock
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import kotlin.experimental.ExperimentalNativeApi

/**
 * iOS：Keychain（kSecClassGenericPassword）。
 *
 * 只做最小必要路径：put = 先 delete 再 add，get = copyMatching，
 * clear = delete。Keychain 项默认随设备解锁后可用（AfterFirstUnlock），
 * 不做 iCloud 同步（kSecAttrSynchronizable 不设）。
 */
@OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)
private class IosKeychainSecretStore : SecretStore {
    private val service = "app.yuji.atlas"

    override fun get(key: String): String? = memScoped {
        val query = newQuery(key)
        add(query, kSecReturnData, kCFBooleanTrue)
        add(query, kSecMatchLimit, kSecMatchLimitOne)
        val result = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(query, result.ptr)
        CFRelease(query)
        if (status != errSecSuccess) return null
        val data = (result.value as CFDataRef?) ?: return null
        try {
            val length = CFDataGetLength(data).toInt()
            val bytes = CFDataGetBytePtr(data)
            if (bytes == null || length <= 0) null else bytes.readBytes(length).decodeToString()
        } finally {
            CFRelease(data)
        }
    }

    override fun put(key: String, value: String) {
        clear(key)
        val payload = value.encodeToByteArray()
        val data = if (payload.isEmpty()) {
            CFDataCreate(null, null, 0L)
        } else {
            payload.usePinned { CFDataCreate(null, it.addressOf(0).reinterpret<UByteVar>(), payload.size.toLong()) }
        }
        val query = newQuery(key)
        try {
            if (data != null) add(query, kSecValueData, data)
            SecItemAdd(query, null)
        } finally {
            CFRelease(query)
            if (data != null) CFRelease(data)
        }
    }

    override fun clear(key: String) {
        val query = newQuery(key)
        SecItemDelete(query)
        CFRelease(query)
    }

    private fun newQuery(key: String): CFDictionaryRef {
        val query = CFDictionaryCreateMutable(
            null,
            6,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr,
        )
        val cls: CFStringRef? = kSecClassGenericPassword
        val svc = CFStringCreateWithCString(null, service, kCFStringEncodingUTF8)
        val account = CFStringCreateWithCString(null, key, kCFStringEncodingUTF8)
        add(query, kSecClass, cls)
        add(query, kSecAttrService, svc)
        add(query, kSecAttrAccount, account)
        add(query, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlock)
        CFRelease(svc)
        CFRelease(account)
        return query!!
    }

    private fun add(dict: CFDictionaryRef?, key: CFTypeRef?, value: CFTypeRef?) {
        CFDictionaryAddValue(dict, key, value)
    }
}

actual fun platformSecretStore(): SecretStore = IosKeychainSecretStore()
