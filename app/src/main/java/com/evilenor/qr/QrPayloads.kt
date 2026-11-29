// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import java.net.URI
import java.util.Locale

/**
 * Build and parse the standard QR payloads (Wi-Fi, vCard, SMS) and classify scanned text.
 * Pure Kotlin, no Android classes, so it is covered by plain JVM unit tests.
 */
object QrPayloads {

    // ---- kinds ----

    const val KIND_URL = "url"
    const val KIND_WIFI = "wifi"
    const val KIND_TEL = "tel"
    const val KIND_MAIL = "mail"
    const val KIND_SMS = "sms"
    const val KIND_GEO = "geo"
    const val KIND_CONTACT = "contact"
    const val KIND_PRODUCT = "product"
    const val KIND_TEXT = "text"

    fun kindOf(text: String): String {
        val t = text.trimStart()
        return when {
            t.startsWith("http://", true) || t.startsWith("https://", true) -> KIND_URL
            t.startsWith("WIFI:", true) -> KIND_WIFI
            t.startsWith("tel:", true) -> KIND_TEL
            t.startsWith("mailto:", true) -> KIND_MAIL
            t.startsWith("sms:", true) || t.startsWith("smsto:", true) || t.startsWith("mms:", true) || t.startsWith("mmsto:", true) -> KIND_SMS
            t.startsWith("geo:", true) -> KIND_GEO
            t.startsWith("BEGIN:VCARD", true) -> KIND_CONTACT
            isGtin(t.trim()) -> KIND_PRODUCT
            else -> KIND_TEXT
        }
    }

    /** True for a retail barcode number (GTIN-8/12/13/14) whose check digit is correct. */
    fun isGtin(s: String): Boolean {
        if (s.length != 8 && s.length != 12 && s.length != 13 && s.length != 14) return false
        var sum = 0
        for (i in s.indices) {
            val d = s[i] - '0'
            if (d < 0 || d > 9) return false
            if (i < s.length - 1) sum += d * (if ((s.length - 1 - i) % 2 == 1) 3 else 1)
        }
        return (10 - sum % 10) % 10 == s[s.length - 1] - '0'
    }

    // ---- links ----

    const val URL_OK = 0
    const val URL_HTTP = 1
    const val URL_SUSPICIOUS = 2

    /** Quick, offline sanity check of a link: plain http, user-info tricks, punycode or raw IP hosts. */
    fun urlRisk(text: String): Int {
        val t = text.trim()
        val uri = try { URI(t) } catch (_: Exception) { return URL_SUSPICIOUS }
        val host = uri.host?.lowercase(Locale.ROOT) ?: return URL_SUSPICIOUS
        if (uri.rawUserInfo != null) return URL_SUSPICIOUS
        if (host.split('.').any { it.startsWith("xn--") }) return URL_SUSPICIOUS
        if (Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(host)) return URL_SUSPICIOUS
        return if (uri.scheme.equals("http", true)) URL_HTTP else URL_OK
    }

    // ---- Wi-Fi ----

    data class Wifi(val ssid: String, val security: String, val password: String, val hidden: Boolean) {
        /** Normalised security: OPEN, WPA2, WPA3, WEP or UNSUPPORTED (enterprise etc.). */
        val mode: String
            get() {
                val s = security.trim().uppercase(Locale.ROOT)
                val kind = when (s) {
                    "", "NOPASS", "NONE", "OPEN" -> "OPEN"
                    "WPA", "WPA2", "WPA/WPA2", "WPA2-PSK", "WPA-PSK", "WPA2/WPA3" -> "WPA2"
                    "WPA3", "SAE", "WPA3-SAE" -> "WPA3"
                    "WEP" -> "WEP"
                    else -> "UNSUPPORTED"
                }
                // A password-less "WPA" code is really an open network.
                return if ((kind == "WPA2" || kind == "WPA3") && password.isEmpty()) "OPEN"
                else if (kind == "OPEN" && password.isNotEmpty()) "WPA2"
                else kind
            }
    }

    private fun unescape(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) { out.append(s[i + 1]); i += 2 } else { out.append(c); i++ }
        }
        return out.toString()
    }

    private fun escape(s: String): String {
        val out = StringBuilder()
        for (c in s) {
            if (c == ';' || c == ',' || c == ':' || c == '\\' || c == '"') out.append('\\')
            out.append(c)
        }
        return out.toString()
    }

    /** Splits on ';' but not on an escaped "\;" so passwords containing semicolons survive. */
    private fun splitFields(body: String): List<String> {
        val parts = ArrayList<String>()
        val sb = StringBuilder()
        var i = 0
        while (i < body.length) {
            val c = body[i]
            if (c == '\\' && i + 1 < body.length) {
                sb.append(c).append(body[i + 1]); i += 2
            } else if (c == ';') {
                parts.add(sb.toString()); sb.setLength(0); i++
            } else {
                sb.append(c); i++
            }
        }
        if (sb.isNotEmpty()) parts.add(sb.toString())
        return parts
    }

    /** Parse "WIFI:T:WPA;S:MyNet;P:secret;H:false;;" — returns null when there is no SSID. */
    fun parseWifi(text: String): Wifi? {
        val t = text.trim()
        if (!t.startsWith("WIFI:", true)) return null
        var ssid = ""
        var sec = ""
        var pass = ""
        var hidden = false
        for (part in splitFields(t.substring(5))) {
            if (part.length < 2 || part[1] != ':') continue
            val value = unescape(part.substring(2))
            when (part[0].uppercaseChar()) {
                'S' -> ssid = value
                'T' -> sec = value
                'P' -> pass = value
                'H' -> hidden = value.equals("true", true)
            }
        }
        if (ssid.isEmpty()) return null
        return Wifi(ssid, sec, pass, hidden)
    }

    fun buildWifi(ssid: String, password: String): String {
        return if (password.isEmpty()) "WIFI:T:nopass;S:${escape(ssid)};;"
        else "WIFI:T:WPA;S:${escape(ssid)};P:${escape(password)};;"
    }

    // ---- contact ----

    data class Contact(val name: String, val phone: String, val email: String)

    private fun vEscape(s: String): String =
        s.trim().replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r", "").replace("\n", "\\n")

    private fun vUnescape(s: String): String =
        s.replace("\\n", "\n").replace("\\N", "\n").replace("\\;", ";").replace("\\,", ",").replace("\\\\", "\\")

    fun buildVCard(name: String, phone: String, email: String): String {
        val sb = StringBuilder("BEGIN:VCARD\nVERSION:3.0\n")
        if (name.isNotBlank()) sb.append("FN:").append(vEscape(name)).append("\n")
        if (phone.isNotBlank()) sb.append("TEL:").append(phone.trim()).append("\n")
        if (email.isNotBlank()) sb.append("EMAIL:").append(email.trim()).append("\n")
        sb.append("END:VCARD")
        return sb.toString()
    }

    /** Minimal vCard read: first FN (or N), first TEL, first EMAIL. */
    fun parseVCard(text: String): Contact {
        var name = ""
        var phone = ""
        var email = ""
        for (raw in text.lines()) {
            val line = raw.trim()
            if (!line.contains(':')) continue
            val key = line.substringBefore(":").substringBefore(";").uppercase(Locale.ROOT)
            val value = line.substringAfter(":", "")
            when (key) {
                "FN" -> if (name.isEmpty()) name = vUnescape(value)
                // N is "Family;Given;Additional;Prefix;Suffix": show it as "Given Family".
                "N" -> if (name.isEmpty()) {
                    val p = value.split(";")
                    name = (listOf(p.getOrNull(3), p.getOrNull(1), p.getOrNull(2), p.getOrNull(0), p.getOrNull(4)))
                        .filter { !it.isNullOrBlank() }.joinToString(" ") { vUnescape(it!!) }
                }
                "TEL" -> if (phone.isEmpty()) phone = value
                "EMAIL" -> if (email.isEmpty()) email = value
            }
        }
        return Contact(name.trim(), phone.trim(), email.trim())
    }

    // ---- SMS ----

    data class Sms(val number: String, val body: String)

    /** Reads "smsto:123:hello", "sms:123?body=hello" and "sms:123". */
    fun parseSms(text: String): Sms {
        val rest = text.trim().substringAfter(":")
        if (rest.contains('?')) {
            val number = rest.substringBefore('?')
            val body = rest.substringAfter('?').split('&')
                .firstOrNull { it.startsWith("body=", true) }?.substringAfter('=')
                ?.let { try { java.net.URLDecoder.decode(it, "UTF-8") } catch (_: Exception) { it } } ?: ""
            return Sms(number, body)
        }
        return Sms(rest.substringBefore(':'), if (rest.contains(':')) rest.substringAfter(':') else "")
    }

    // ---- creating ----

    /** Normalises what the user typed in the "Link" field. Blank in, null out. */
    fun normalizeUrl(input: String): String? {
        val u = input.trim()
        if (u.isEmpty()) return null
        return if (u.startsWith("http://", true) || u.startsWith("https://", true)) u else "https://$u"
    }

    /** "geo:lat,lng" when both numbers are valid coordinates, otherwise null. */
    fun buildGeo(lat: String, lng: String): String? {
        val la = lat.trim().replace(',', '.').toDoubleOrNull() ?: return null
        val ln = lng.trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (la < -90.0 || la > 90.0 || ln < -180.0 || ln > 180.0) return null
        return "geo:" + trimNumber(la) + "," + trimNumber(ln)
    }

    private fun trimNumber(d: Double): String {
        val s = String.format(Locale.ROOT, "%.6f", d).trimEnd('0').trimEnd('.')
        return if (s == "-0") "0" else s
    }
}
