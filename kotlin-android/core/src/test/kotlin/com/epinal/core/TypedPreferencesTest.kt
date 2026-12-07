package com.epinal.core

import org.junit.Test
import kotlin.test.*

class TypedPreferencesTest {
    @Test fun `round trips all Android preference types and unknown keys`() {
        val values = mapOf("flutter.library.v2" to "[{\"id\":\"abc\"}]", "flags" to setOf("b", "a"),
            "enabled" to true, "count" to 2, "long" to 9223372036854775806L, "scale" to 1.25f)
        assertEquals(values, TypedPreferences.decode(TypedPreferences.encode(values)))
    }
    @Test fun `rejects unsupported values rather than silently losing them`() {
        assertFails { TypedPreferences.encode(mapOf("unknown" to listOf(1,2))) }
        assertFails { TypedPreferences.encode(mapOf("float" to Float.NaN)) }
        assertFails { TypedPreferences.decode("""{"key":{"type":"future-type","value":1}}""") }
    }
}
