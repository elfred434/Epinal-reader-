package com.epinal.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ReadingPositionCodeTest {
    private val hash = "a".repeat(64)
    private val cfi = "epubcfi(/6/4[chap01]!/4/2/2[para01]/1:0)"

    @Test
    fun roundtrip() {
        val code = ReadingPositionCode(hash, cfi, 0.42).encode()
        assertTrue("prefixe", code.startsWith("EPINAL1."))
        assertEquals(3, code.split(".").size)
        val back = ReadingPositionCode.decode(code)
        assertEquals(hash, back.epubHash)
        assertEquals(cfi, back.cfi)
        assertEquals(0.42, back.progress, 0.0)
    }

    @Test
    fun whitespaceTolerated() {
        val code = ReadingPositionCode(hash, cfi, 1.0).encode()
        val padded = "\n\t $code \n"
        assertEquals(1.0, ReadingPositionCode.decode(padded).progress, 0.0)
    }

    @Test
    fun tamperedPayloadRejected() {
        val code = ReadingPositionCode(hash, cfi, 0.5).encode()
        val parts = code.split(".")
        val tampered = parts[0] + "." + parts[1].dropLast(1) + "A" + "." + parts[2]
        assertThrows(IllegalArgumentException::class.java) {
            ReadingPositionCode.decode(tampered)
        }
    }

    @Test
    fun wrongPrefixRejected() {
        val code = ReadingPositionCode(hash, cfi, 0.5).encode()
        assertThrows(IllegalArgumentException::class.java) {
            ReadingPositionCode.decode("EPINAL2" + code.substring(7))
        }
    }

    @Test
    fun payloadWithDifferentKeyOrderAccepted() {
        // Un payload produit par un autre encodage (clés réordonnées) doit passer.
        val payload = org.json.JSONObject()
            .put("p", 0.25)
            .put("c", cfi)
            .put("h", hash)
        val encoded = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.toString().toByteArray(Charsets.UTF_8))
        val sum = Hashes.sha256Hex("EPINAL1.$encoded".toByteArray()).substring(0, 12)
        val back = ReadingPositionCode.decode("EPINAL1.$encoded.$sum")
        assertEquals(hash, back.epubHash)
        assertEquals(0.25, back.progress, 0.0)
    }

    @Test
    fun invalidPositionsRejected() {
        assertThrows(IllegalArgumentException::class.java) { ReadingPositionCode(hash, cfi, 1.5).encode() }
        assertThrows(IllegalArgumentException::class.java) { ReadingPositionCode(hash, cfi, -0.1).encode() }
        assertThrows(IllegalArgumentException::class.java) { ReadingPositionCode("abc", cfi, 0.5).encode() }
        assertThrows(IllegalArgumentException::class.java) { ReadingPositionCode(hash, "cfi-sans-parenthese", 0.5).encode() }
        assertThrows(IllegalArgumentException::class.java) {
            ReadingPositionCode(hash, "epubcfi(" + "x".repeat(5000) + ")", 0.5).encode()
        }
    }

    @Test
    fun verifyMatchesOnlyIdenticalFile() {
        val code = ReadingPositionCode.decode(ReadingPositionCode(hash, cfi, 0.5).encode())
        ReadingPositionCode.verify(code, hash)
        assertThrows(IllegalArgumentException::class.java) { ReadingPositionCode.verify(code, "b".repeat(64)) }
    }

    @Test
    fun codesForDifferentPositionsDiffer() {
        val a = ReadingPositionCode(hash, cfi, 0.1).encode()
        val b = ReadingPositionCode(hash, cfi, 0.9).encode()
        assertNotEquals(a, b)
    }

    private fun assertTrue(message: String, condition: Boolean) {
        org.junit.Assert.assertTrue(message, condition)
    }
}
