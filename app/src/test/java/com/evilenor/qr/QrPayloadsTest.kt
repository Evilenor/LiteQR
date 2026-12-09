// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrPayloadsTest {

    @Test
    fun wifiPasswordWithEscapedSemicolonIsNotSplit() {
        val w = QrPayloads.parseWifi("WIFI:T:WPA;S:Home;P:pa\\;ss;;")
        assertNotNull(w)
        assertEquals("Home", w!!.ssid)
        assertEquals("pa;ss", w.password)
    }

    @Test
    fun wifiBuildThenParseRoundTrips() {
        val text = QrPayloads.buildWifi("My;Net:work", "p\\a;ss,word")
        val w = QrPayloads.parseWifi(text)
        assertNotNull(w)
        assertEquals("My;Net:work", w!!.ssid)
        assertEquals("p\\a;ss,word", w.password)
    }

    @Test
    fun openWifiHasNoPassword() {
        val w = QrPayloads.parseWifi(QrPayloads.buildWifi("Cafe", ""))
        assertNotNull(w)
        assertEquals("", w!!.password)
    }

    @Test
    fun kindDetection() {
        assertEquals(QrPayloads.KIND_URL, QrPayloads.kindOf("https://example.com"))
        assertEquals(QrPayloads.KIND_WIFI, QrPayloads.kindOf("WIFI:T:WPA;S:a;P:b;;"))
        assertEquals(QrPayloads.KIND_TEL, QrPayloads.kindOf("tel:+123456"))
        assertEquals(QrPayloads.KIND_MAIL, QrPayloads.kindOf("mailto:a@b.co"))
        assertEquals(QrPayloads.KIND_GEO, QrPayloads.kindOf("geo:35.6,51.3"))
        assertEquals(QrPayloads.KIND_CONTACT, QrPayloads.kindOf("BEGIN:VCARD\nVERSION:3.0\nEND:VCARD"))
        assertEquals(QrPayloads.KIND_TEXT, QrPayloads.kindOf("just some words"))
    }

    @Test
    fun urlRisk() {
        assertEquals(QrPayloads.URL_OK, QrPayloads.urlRisk("https://example.com/a"))
        assertEquals(QrPayloads.URL_HTTP, QrPayloads.urlRisk("http://example.com/a"))
        assertEquals(QrPayloads.URL_SUSPICIOUS, QrPayloads.urlRisk("https://"))
    }

    @Test
    fun urlRiskFlagsObfuscatedIpHosts() {
        assertEquals(QrPayloads.URL_SUSPICIOUS, QrPayloads.urlRisk("https://0x7f.0.0.1/"))
        assertEquals(QrPayloads.URL_SUSPICIOUS, QrPayloads.urlRisk("https://0177.0.0.1/"))
        assertEquals(QrPayloads.URL_SUSPICIOUS, QrPayloads.urlRisk("https://2130706433/"))
        assertEquals(QrPayloads.URL_SUSPICIOUS, QrPayloads.urlRisk("https://[2001:db8::1]/"))
        assertEquals(QrPayloads.URL_SUSPICIOUS, QrPayloads.urlRisk("https://8.8.8.8/"))
        assertEquals(QrPayloads.URL_SUSPICIOUS, QrPayloads.urlRisk("ftp://example.com/"))
    }

    @Test
    fun urlRiskPrivateAndLocalIpsAreNotSuspicious() {
        assertEquals(QrPayloads.URL_OK, QrPayloads.urlRisk("https://192.168.1.1/"))
        assertEquals(QrPayloads.URL_OK, QrPayloads.urlRisk("https://10.0.0.5/"))
        assertEquals(QrPayloads.URL_OK, QrPayloads.urlRisk("https://127.0.0.1/"))
        assertEquals(QrPayloads.URL_OK, QrPayloads.urlRisk("https://[::1]/"))
        assertEquals(QrPayloads.URL_HTTP, QrPayloads.urlRisk("http://192.168.1.1/"))
    }

    @Test
    fun bareDomainIsALink() {
        assertEquals(QrPayloads.KIND_URL, QrPayloads.kindOf("example.com"))
        assertEquals(QrPayloads.KIND_URL, QrPayloads.kindOf("www.example.com/path?q=1"))
        assertEquals(QrPayloads.KIND_URL, QrPayloads.kindOf("example.com:8080"))
        assertEquals(QrPayloads.KIND_TEXT, QrPayloads.kindOf("just some words"))
        assertEquals(QrPayloads.KIND_TEXT, QrPayloads.kindOf("v1.2.3"))
        assertEquals(QrPayloads.KIND_TEXT, QrPayloads.kindOf("hello world"))
    }

    @Test
    fun leadingBomIsStripped() {
        assertEquals(QrPayloads.KIND_URL, QrPayloads.kindOf("\uFEFFhttps://example.com"))
        assertEquals(QrPayloads.KIND_CONTACT, QrPayloads.kindOf("\uFEFFBEGIN:VCARD\nVERSION:3.0\nEND:VCARD"))
        assertEquals(QrPayloads.KIND_WIFI, QrPayloads.kindOf("\uFEFFWIFI:T:WPA;S:a;P:b;;"))
    }

    @Test
    fun normalizeUrlAddsHttps() {
        assertEquals("https://example.com", QrPayloads.normalizeUrl("example.com"))
        assertEquals("http://example.com", QrPayloads.normalizeUrl(" http://example.com "))
        assertNull(QrPayloads.normalizeUrl("   "))
    }

    @Test
    fun normalizeUrlRejectsInvalidInput() {
        assertNull(QrPayloads.normalizeUrl("just some words"))
        assertNull(QrPayloads.normalizeUrl("my site"))
        assertNull(QrPayloads.normalizeUrl("example.com/a b"))
        // A scheme the user typed is kept, never double-prefixed.
        assertEquals("ftp://files/x", QrPayloads.normalizeUrl("ftp://files/x"))
        assertEquals("tel:+123456", QrPayloads.normalizeUrl("tel:+123456"))
        // A host:port is not a scheme.
        assertEquals("https://localhost:8080", QrPayloads.normalizeUrl("localhost:8080"))
        assertEquals("https://example.com:8080/a?b=c", QrPayloads.normalizeUrl("example.com:8080/a?b=c"))
    }

    @Test
    fun geoValidation() {
        assertEquals("geo:35.6892,51.389", QrPayloads.buildGeo("35.6892", "51.3890"))
        assertEquals("geo:35.5,51.25", QrPayloads.buildGeo("35,5", "51,25"))
        assertNull(QrPayloads.buildGeo("91", "10"))
        assertNull(QrPayloads.buildGeo("10", "181"))
        assertNull(QrPayloads.buildGeo("abc", "10"))
    }

    @Test
    fun parseGeo() {
        assertEquals(35.6892 to 51.389, QrPayloads.parseGeo("geo:35.6892,51.3890?z=15"))
        assertEquals(0.0 to 0.0, QrPayloads.parseGeo("geo:0,0"))
        assertNull(QrPayloads.parseGeo("geo:999,999"))
        assertNull(QrPayloads.parseGeo("geo:hello"))
        assertNull(QrPayloads.parseGeo("geo:35.6"))
        assertNull(QrPayloads.parseGeo("geo:35.6,51.3,10"))
    }

    @Test
    fun vcardRoundTrips() {
        val card = QrPayloads.buildVCard("Ali; Reza", "+98 912 000 0000", "a@b.co")
        val c = QrPayloads.parseVCard(card)
        assertEquals("Ali; Reza", c.name)
        assertEquals("+98 912 000 0000", c.phone)
        assertEquals("a@b.co", c.email)
        assertTrue(card.startsWith("BEGIN:VCARD"))
    }

    @Test
    fun vcardFoldedLinesAreUnfolded() {
        val c = QrPayloads.parseVCard("BEGIN:VCARD\nFN:Alexander \n the Great\nTEL:+1\nEND:VCARD")
        assertEquals("Alexander the Great", c.name)
        assertEquals("+1", c.phone)
    }

    @Test
    fun vcardNEscapedSemicolonDoesNotSplitTheName() {
        val c = QrPayloads.parseVCard("BEGIN:VCARD\nN:Doe\\;Sr;John;;;\nEND:VCARD")
        assertEquals("John Doe;Sr", c.name)
    }

    @Test
    fun vUnescapeKeepsLiteralBackslashN() {
        // "\n" (backslash + n) is an encoded newline; "\\n" is a literal backslash + n.
        val withNewline = QrPayloads.parseVCard("BEGIN:VCARD\nFN:back\\nslash\nEND:VCARD")
        assertEquals("back\nslash", withNewline.name)
        val withBackslash = QrPayloads.parseVCard("BEGIN:VCARD\nFN:back\\\\nslash\nEND:VCARD")
        assertEquals("back\\nslash", withBackslash.name)
    }

    @Test
    fun smsColonFormDecodesBody() {
        val sms = QrPayloads.parseSms("smsto:123:hello%20world")
        assertEquals("123", sms.number)
        assertEquals("hello world", sms.body)
        val multi = QrPayloads.parseSms("smsto:123,456:hi")
        assertEquals("123,456", multi.number)
        assertEquals("hi", multi.body)
        val plus = QrPayloads.parseSms("smsto:+98912:hello+world")
        assertEquals("hello+world", plus.body)
        val query = QrPayloads.parseSms("sms:123?body=hello+world")
        assertEquals("hello world", query.body)
    }

    @Test
    fun wifiBuildWithSecurityAndHidden() {
        assertEquals(
            "WIFI:T:WPA3;S:Net;P:secret;H:true;;",
            QrPayloads.buildWifi("Net", "secret", "WPA3", true)
        )
        val w = QrPayloads.parseWifi(QrPayloads.buildWifi("Net", "secret", "WPA3", true))
        assertNotNull(w)
        assertEquals("WPA3", w!!.mode)
        assertTrue(w.hidden)
        assertEquals("WIFI:T:WEP;S:Net;P:secret;;", QrPayloads.buildWifi("Net", "secret", "WEP", false))
        assertEquals("WIFI:T:nopass;S:Net;;", QrPayloads.buildWifi("Net", "", "OPEN", false))
        assertEquals("WIFI:T:nopass;S:Net;;", QrPayloads.buildWifi("Net", "ignored", "OPEN", false))
    }

    @Test
    fun wifiPasswordLengthRule() {
        assertTrue(QrPayloads.isWifiPasswordLengthOk("WPA", ""))
        assertTrue(QrPayloads.isWifiPasswordLengthOk("WPA2", "12345678"))
        assertFalse(QrPayloads.isWifiPasswordLengthOk("WPA", "short"))
        assertFalse(QrPayloads.isWifiPasswordLengthOk("WPA3", "1234567"))
        assertTrue(QrPayloads.isWifiPasswordLengthOk("WEP", "abc"))
        assertTrue(QrPayloads.isWifiPasswordLengthOk("nopass", "anything"))
    }

    @Test
    fun maskWifiPasswordHidesThePassword() {
        assertEquals(
            "WIFI:T:WPA;S:Home;P:••••••••;;",
            QrPayloads.maskWifiPassword("WIFI:T:WPA;S:Home;P:MySecret123;;")
        )
        assertEquals("WIFI:T:nopass;S:Cafe;;", QrPayloads.maskWifiPassword("WIFI:T:nopass;S:Cafe;;"))
        assertEquals("hello", QrPayloads.maskWifiPassword("hello"))
    }

    @Test
    fun wifiBuildWithEmptyPasswordIsOpen() {
        assertEquals("WIFI:T:nopass;S:Cafe;;", QrPayloads.buildWifi("Cafe", ""))
        assertEquals("WIFI:T:nopass;S:Cafe;;", QrPayloads.buildWifi("Cafe", "", "WPA", false))
        val w = QrPayloads.parseWifi(QrPayloads.buildWifi("Cafe", ""))
        assertNotNull(w)
        assertEquals("OPEN", w!!.mode)
        assertEquals("", w.password)
    }

    @Test
    fun smsBuildRoundTrips() {
        val text = QrPayloads.buildSms("+98 912 000 0000", "Hello there")
        assertEquals("smsto:+989120000000:Hello there", text)
        val sms = QrPayloads.parseSms(text!!)
        assertEquals("+989120000000", sms.number)
        assertEquals("Hello there", sms.body)
        assertEquals("smsto:123", QrPayloads.buildSms("123", ""))
        assertNull(QrPayloads.buildSms("   ", "hi"))
    }

    @Test
    fun smsNumberAllowsShortCodes() {
        assertTrue(QrPayloads.isValidSmsNumber("40404"))
        assertTrue(QrPayloads.isValidSmsNumber("+98 912 000 0000"))
        assertFalse(QrPayloads.isValidSmsNumber("abc"))
        assertFalse(QrPayloads.isValidSmsNumber("12"))
    }

    @Test
    fun phoneAndEmailValidation() {
        assertTrue(QrPayloads.isValidPhone("+98 912 000 0000"))
        assertTrue(QrPayloads.isValidPhone("021-12345678"))
        assertTrue(QrPayloads.isValidPhone("+1 (555) 123-4567"))
        assertFalse(QrPayloads.isValidPhone("abc"))
        assertFalse(QrPayloads.isValidPhone("123"))
        assertEquals("+989120000000", QrPayloads.cleanPhone("+98 912 000 0000"))
        assertTrue(QrPayloads.isValidEmail("a@b.co"))
        assertFalse(QrPayloads.isValidEmail("not-an-email"))
        assertFalse(QrPayloads.isValidEmail("a@b"))
        assertFalse(QrPayloads.isValidEmail("a b@c.co"))
    }
}
