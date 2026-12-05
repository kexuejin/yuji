package app.yuji.atlas.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SecretStoreTest {
    @Test
    fun memoryRoundTrip() {
        val store = InMemorySecretStore()
        store.put(SecretStore.LLM_API_KEY, "sk-test-123")
        assertEquals("sk-test-123", store.get(SecretStore.LLM_API_KEY))
    }

    @Test
    fun clearRemovesValue() {
        val store = InMemorySecretStore()
        store.put(SecretStore.LLM_API_KEY, "sk-test-123")
        store.clear(SecretStore.LLM_API_KEY)
        assertNull(store.get(SecretStore.LLM_API_KEY))
    }

    @Test
    fun keysAreStable() {
        assertEquals("llm.apiKey", SecretStore.LLM_API_KEY)
        assertEquals("llm.provider", SecretStore.LLM_PROVIDER)
    }
}
