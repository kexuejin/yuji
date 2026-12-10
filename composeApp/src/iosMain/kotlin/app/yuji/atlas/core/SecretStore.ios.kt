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
import platform.Security.SecItemUpdate
import platform.Security.errSecItemNotFound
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
 * put 优先走 SecItemUpdate（仅在 errSecItemNotFound 时带 kSecAttrAccessible 走 SecItemAdd），
 * 查询/删除字典不混入 kSecAttrAccessible，避免与历史条目属性不一致导致查不到或删不掉。
 */
@OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)
private class IosKeychainSecretStore : SecretStore {
    private val service = "app.yuji.atlas"

    override fun get(key: String): String? = memScoped {
        val query = newQuery(key, capacity = 5)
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
        val payload = value.encodeToByteArray()
        val data = if (payload.isEmpty()) {
            CFDataCreate(null, null, 0L)
        } else {
            payload.usePinned { CFDataCreate(null, it.addressOf(0).reinterpret<UByteVar>(), payload.size.toLong()) }
        }
        val query = newQuery(key, capacity = 4)
        val updateAttrs = CFDictionaryCreateMutable(
            null,
            2,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr,
        )
        try {
            if (data != null) {
                add(updateAttrs, kSecValueData, data)
            }
            val updateStatus = SecItemUpdate(query, updateAttrs)
            if (updateStatus == errSecSuccess) return
            if (updateStatus != errSecItemNotFound) {
                error("Keychain 更新失败（OSStatus=$updateStatus）")
            }
            val addQuery = newQuery(key, capacity = 5)
            try {
                add(addQuery, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlock)
                if (data != null) add(addQuery, kSecValueData, data)
                val addStatus = SecItemAdd(addQuery, null)
                if (addStatus != errSecSuccess) {
                    error("Keychain 写入失败（OSStatus=$addStatus）")
                }
            } finally {
                CFRelease(addQuery)
            }
        } finally {
            if (updateAttrs != null) CFRelease(updateAttrs)
            CFRelease(query)
            if (data != null) CFRelease(data)
        }
    }

    override fun clear(key: String) {
        val query = newQuery(key, capacity = 3)
        SecItemDelete(query)
        CFRelease(query)
    }

    private fun newQuery(key: String, capacity: Long): CFDictionaryRef {
        val query = CFDictionaryCreateMutable(
            null,
            capacity,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr,
        )
        val cls: CFStringRef? = kSecClassGenericPassword
        val svc = CFStringCreateWithCString(null, service, kCFStringEncodingUTF8)
        val account = CFStringCreateWithCString(null, key, kCFStringEncodingUTF8)
        add(query, kSecClass, cls)
        add(query, kSecAttrService, svc)
        add(query, kSecAttrAccount, account)
        CFRelease(svc)
        CFRelease(account)
        return query!!
    }

    private fun add(dict: CFDictionaryRef?, key: CFTypeRef?, value: CFTypeRef?) {
        CFDictionaryAddValue(dict, key, value)
    }
}

actual fun platformSecretStore(): SecretStore = IosKeychainSecretStore()
