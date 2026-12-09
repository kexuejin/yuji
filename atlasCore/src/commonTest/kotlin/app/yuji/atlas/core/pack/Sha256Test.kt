package app.yuji.atlas.core.pack

import kotlin.test.Test
import kotlin.test.assertEquals

class Sha256Test {
    @Test
    fun matchesStandardFipsVectors() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            Sha256.hex(ByteArray(0)),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Sha256.hex("abc".encodeToByteArray()),
        )
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            Sha256.hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()),
        )
    }

    @Test
    fun handlesMultiBlockPayloads() {
        val payload = ByteArray(200) { (it * 31 + 7).toByte() }
        val first = Sha256.hex(payload)
        assertEquals(64, first.length)
        assertEquals(first, Sha256.hex(payload.copyOf()))
        // Verify another standard multi-block string: 1000 * 'a'
        val thousandA = ByteArray(1000) { 'a'.code.toByte() }
        assertEquals(
            "41edece42d63e8d9bf515a9ba6932e1c20cbc9f5a5d134645adb5db1b9737ea3",
            Sha256.hex(thousandA),
        )
    }
}
