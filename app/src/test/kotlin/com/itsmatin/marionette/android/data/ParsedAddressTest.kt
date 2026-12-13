package com.itsmatin.marionette.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParsedAddressTest {
    @Test
    fun parsesTheFormsTheEditorAccepts() {
        val cases = mapOf(
            "studio-mac.local" to ParsedAddress("studio-mac.local"),
            "  192.168.1.20:5901 " to ParsedAddress("192.168.1.20", 5901),
            "alex@mini.example.com" to ParsedAddress("mini.example.com", username = "alex"),
            "vnc://alex@mini.example.com:5902/" to ParsedAddress("mini.example.com", 5902, "alex"),
            "RFB://host" to ParsedAddress("host"),
            "[fe80::1]:5900" to ParsedAddress("fe80::1", 5900),
            "fe80::1" to ParsedAddress("fe80::1"),
            "@host" to ParsedAddress("host"),
        )
        for ((text, expected) in cases) assertEquals(text, expected, ParsedAddress.parse(text))
    }

    @Test
    fun rejectsWhatIsNotAnAddress() {
        val bad = listOf("", "   ", "host:notaport", "host:0", "host:65536", "host:", "two words", "https://example.com", "[fe80::1", "[fe80::1]x")
        for (text in bad) assertNull(text, ParsedAddress.parse(text))
    }
}
