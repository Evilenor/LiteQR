// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import org.junit.Assert.assertEquals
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
    fun normalizeUrlAddsHttps() {
        assertEquals("https://example.com", QrPayloads.normalizeUrl("example.com"))
        assertEquals("http://example.com", QrPayloads.normalizeUrl(" http://example.com "))
        assertNull(QrPayloads.normalizeUrl("   "))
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
    fun vcardRoundTrips() {
        val card = QrPayloads.buildVCard("Ali; Reza", "+98 912 000 0000", "a@b.co")
        val c = QrPayloads.parseVCard(card)
        assertEquals("Ali; Reza", c.name)
        assertEquals("+98 912 000 0000", c.phone)
        assertEquals("a@b.co", c.email)
        assertTrue(card.startsWith("BEGIN:VCARD"))
    }
}
