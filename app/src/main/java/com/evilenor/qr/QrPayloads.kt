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

    /** A schemeless "example.com" or "www.example.com/path": a bare domain the user expects to open. */
    private val BARE_DOMAIN = Regex(
        "^(www\\.)?[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)*" +
            "\\.[A-Za-z]{2,}(:\\d{1,5})?([/?#]\\S*)?$"
    )

    fun kindOf(text: String): String {
        // Some generators prefix the payload with a byte-order mark; it is not whitespace, so strip it first.
        val t = text.trimStart().trimStart('\uFEFF')
        return when {
            t.startsWith("http://", true) || t.startsWith("https://", true) -> KIND_URL
            t.startsWith("WIFI:", true) -> KIND_WIFI
            t.startsWith("tel:", true) -> KIND_TEL
            t.startsWith("mailto:", true) -> KIND_MAIL
            t.startsWith("sms:", true) || t.startsWith("smsto:", true) || t.startsWith("mms:", true) || t.startsWith("mmsto:", true) -> KIND_SMS
            t.startsWith("geo:", true) -> KIND_GEO
            t.startsWith("BEGIN:VCARD", true) -> KIND_CONTACT
            isGtin(t.trim()) -> KIND_PRODUCT
            isBareDomain(t.trim()) -> KIND_URL
            else -> KIND_TEXT
        }
    }

    /** True for a bare domain (no spaces, a letter TLD): "example.com", "www.example.com/a?b=c". */
    fun isBareDomain(s: String): Boolean {
        if (s.isEmpty() || s.any { it.isWhitespace() }) return false
        return BARE_DOMAIN.matches(s)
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
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return URL_SUSPICIOUS
        // java.net.URI keeps the brackets on an IPv6 literal ("[::1]"); strip them for the checks below.
        val host = uri.host?.lowercase(Locale.ROOT)?.removeSurrounding("[", "]") ?: return URL_SUSPICIOUS
        if (uri.rawUserInfo != null) return URL_SUSPICIOUS
        if (host.split('.').any { it.startsWith("xn--") }) return URL_SUSPICIOUS
        // A raw IP host is a classic phishing disguise — unless it is a private/local address
        // (a home router or a local service), which is not a phishing signal.
        if (isIpLiteral(host) && !isPrivateOrLocalIp(host)) return URL_SUSPICIOUS
        return if (scheme == "http") URL_HTTP else URL_OK
    }

    /** True for IP-literal hosts in any form browsers accept: dotted-decimal, hex, octal, decimal, IPv6. */
    fun isIpLiteral(host: String): Boolean {
        val h = host.lowercase(Locale.ROOT)
        if (h.contains(':')) return true // IPv6 literal (brackets stripped in urlRisk)
        if (h.matches(Regex("^\\d+$"))) return true // single decimal integer, e.g. 2130706433
        val parts = h.split('.')
        if (parts.size == 4) {
            // Each octet may be decimal, hex (0x7f) or octal (0177).
            if (parts.all { it.matches(Regex("^(0x[0-9a-f]+|0[0-7]+|[0-9]+)$")) }) return true
        }
        return false
    }

    /** RFC 1918 / loopback / link-local addresses (home routers, local services). */
    fun isPrivateOrLocalIp(host: String): Boolean {
        val h = host.lowercase(Locale.ROOT)
        if (h.contains(':')) return h == "::1" || h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd")
        val parts = h.split('.')
        if (parts.size != 4) return false
        val n = parts.map { it.toIntOrNull() ?: return false }
        if (n.any { it < 0 || it > 255 }) return false
        return n[0] == 10 || n[0] == 127 || (n[0] == 172 && n[1] in 16..31) ||
            (n[0] == 192 && n[1] == 168) || (n[0] == 169 && n[1] == 254)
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

    /** Splits on [sep] but not on an escaped "\;" so values containing it survive. */
    private fun splitUnescaped(s: String, sep: Char): List<String> {
        val parts = ArrayList<String>()
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) { sb.append(c).append(s[i + 1]); i += 2 }
            else if (c == sep) { parts.add(sb.toString()); sb.setLength(0); i++ }
            else { sb.append(c); i++ }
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

    fun buildWifi(ssid: String, password: String): String = buildWifi(ssid, password, "WPA", false)

    /**
     * Build a Wi-Fi payload. [security] is "WPA" (WPA/WPA2), "WPA3", "WEP" or "nopass" for an open
     * network; [hidden] adds "H:true". An empty password always means an open network.
     */
    fun buildWifi(ssid: String, password: String, security: String, hidden: Boolean): String {
        // An empty password is an open network, whatever security was asked for:
        // a "WPA" network with no password cannot be connected to and confuses
        // other scanners, even though this app reads it back as open.
        val sec = if (password.isEmpty()) "nopass" else when (security.trim().uppercase(Locale.ROOT)) {
            "WPA3", "SAE", "WPA3-SAE" -> "WPA3"
            "WEP" -> "WEP"
            "NOPASS", "NONE", "OPEN" -> "nopass"
            else -> "WPA"
        }
        val sb = StringBuilder("WIFI:T:").append(sec).append(";S:").append(escape(ssid)).append(';')
        if (sec != "nopass" && password.isNotEmpty()) sb.append("P:").append(escape(password)).append(';')
        if (hidden) sb.append("H:true;")
        sb.append(';')
        return sb.toString()
    }

    /** A WPA/WPA2/WPA3 passphrase must be 8-63 characters, or the receiving phone cannot connect. */
    fun isWifiPasswordLengthOk(security: String, password: String): Boolean {
        val sec = security.trim().uppercase(Locale.ROOT)
        if (sec != "WPA" && sec != "WPA2" && sec != "WPA3" && sec != "SAE") return true
        return password.isEmpty() || password.length in 8..63
    }

    /**
     * The same Wi-Fi payload with its password replaced by bullets, for lists where
     * shoulder-surfing matters (history). Open networks and non-Wi-Fi text are unchanged.
     */
    fun maskWifiPassword(text: String): String {
        if (kindOf(text) != KIND_WIFI) return text
        val w = parseWifi(text) ?: return text
        if (w.password.isEmpty()) return text
        return buildWifi(w.ssid, "••••••••", w.security, w.hidden)
    }

    // ---- contact ----

    data class Contact(val name: String, val phone: String, val email: String)

    private fun vEscape(s: String): String =
        s.trim().replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r", "").replace("\n", "\\n")

    /**
     * Single-pass unescape: chained replace() calls mis-decode a literal backslash followed by 'n'
     * (encoded "\\n") into a newline. This reads each escape once, left to right.
     */
    private fun vUnescape(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    'n', 'N' -> out.append('\n')
                    else -> out.append(s[i + 1])
                }
                i += 2
            } else {
                out.append(c); i++
            }
        }
        return out.toString()
    }

    fun buildVCard(name: String, phone: String, email: String): String {
        val sb = StringBuilder("BEGIN:VCARD\r\nVERSION:3.0\r\n")
        if (name.isNotBlank()) sb.append("FN:").append(vEscape(name)).append("\r\n")
        if (phone.isNotBlank()) sb.append("TEL:").append(vEscape(phone.trim())).append("\r\n")
        if (email.isNotBlank()) sb.append("EMAIL:").append(vEscape(email.trim())).append("\r\n")
        sb.append("END:VCARD")
        return sb.toString()
    }

    /** Minimal vCard read: first FN (or N), first TEL, first EMAIL. */
    fun parseVCard(text: String): Contact {
        var name = ""
        var phone = ""
        var email = ""
        // RFC 2426: a line starting with a space or tab continues the previous line.
        val unfolded = ArrayList<String>()
        for (raw in text.lines()) {
            if ((raw.startsWith(' ') || raw.startsWith('\t')) && unfolded.isNotEmpty()) {
                unfolded[unfolded.lastIndex] = unfolded.last() + raw.substring(1)
            } else {
                unfolded.add(raw)
            }
        }
        for (raw in unfolded) {
            val line = raw.trim()
            if (!line.contains(':')) continue
            val key = line.substringBefore(":").substringBefore(";").uppercase(Locale.ROOT)
            val value = line.substringAfter(":", "")
            when (key) {
                "FN" -> if (name.isEmpty()) name = vUnescape(value)
                // N is "Family;Given;Additional;Prefix;Suffix": show it as "Given Family".
                "N" -> if (name.isEmpty()) {
                    val p = splitUnescaped(value, ';')
                    name = (listOf(p.getOrNull(3), p.getOrNull(1), p.getOrNull(2), p.getOrNull(0), p.getOrNull(4)))
                        .filter { !it.isNullOrBlank() }.joinToString(" ") { vUnescape(it!!) }
                }
                "TEL" -> if (phone.isEmpty()) phone = vUnescape(value)
                "EMAIL" -> if (email.isEmpty()) email = vUnescape(value)
            }
        }
        return Contact(name.trim(), phone.trim(), email.trim())
    }

    // ---- SMS ----

    data class Sms(val number: String, val body: String)

    private fun urlDecode(s: String): String =
        try { java.net.URLDecoder.decode(s, "UTF-8") } catch (_: Exception) { s }

    /** Like [urlDecode], but a literal '+' stays a plus (the colon form is not form-encoded). */
    private fun urlDecodePreservingPlus(s: String): String =
        urlDecode(s.replace("+", "%2B"))

    /** Reads "smsto:123:hello", "sms:123?body=hello" and "sms:123". */
    fun parseSms(text: String): Sms {
        val rest = text.trim().substringAfter(":")
        if (rest.contains('?')) {
            val number = rest.substringBefore('?')
            val body = rest.substringAfter('?').split('&')
                .firstOrNull { it.startsWith("body=", true) }?.substringAfter('=')
                ?.let { urlDecode(it) } ?: ""
            return Sms(number, body)
        }
        val number = rest.substringBefore(':')
        val body = if (rest.contains(':')) urlDecodePreservingPlus(rest.substringAfter(':')) else ""
        return Sms(number, body)
    }

    /** Builds an "smsto:number:body" payload. The body is optional; an empty number is not a message. */
    fun buildSms(number: String, body: String): String? {
        val n = cleanPhone(number)
        if (n.isEmpty()) return null
        return if (body.isBlank()) "smsto:$n" else "smsto:$n:${body.trim()}"
    }

    /** SMS numbers allow short codes (3-5 digits) as well as full phone numbers. */
    fun isValidSmsNumber(raw: String): Boolean {
        val n = cleanPhone(raw)
        return n.matches(Regex("^\\+?[0-9]{3,15}$"))
    }

    // ---- phone / email (Create form) ----

    /** Loose phone check: optional leading +, 6-15 digits after stripping spaces, dashes, dots, parens. */
    fun isValidPhone(raw: String): Boolean {
        val n = raw.trim().replace(Regex("[\\s\\-().]"), "")
        return n.matches(Regex("^\\+?[0-9]{6,15}$"))
    }

    /** Strips the separators [isValidPhone] ignores, so "tel:" gets a clean number. */
    fun cleanPhone(raw: String): String = raw.trim().replace(Regex("[\\s\\-().]"), "")

    /** Minimal email check: one @, a dot after it, no spaces. */
    fun isValidEmail(raw: String): Boolean {
        val m = raw.trim()
        return m.matches(Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$"))
    }

    // ---- creating ----

    /**
     * Normalises what the user typed in the "Link" field. Blank or invalid in, null out.
     * Input that already has a scheme (http://, ftp://, tel:, ...) is returned as-is, never
     * double-prefixed; a bare domain gets "https://".
     */
    fun normalizeUrl(input: String): String? {
        val u = input.trim()
        if (u.isEmpty()) return null
        val schemeEnd = u.indexOf(':')
        // Never prepend a scheme to input that already has one (http://, ftp://, tel:, ...).
        // A "host:port" like localhost:8080 is not a scheme: only known scheme names count.
        val scheme = if (schemeEnd > 0) u.substring(0, schemeEnd).lowercase(Locale.ROOT) else ""
        val knownSchemes = setOf(
            "http", "https", "ftp", "ftps", "tel", "mailto", "sms", "smsto", "mms", "mmsto",
            "geo", "file", "data", "intent", "bitcoin", "magnet", "skype", "facetime"
        )
        if (u.contains("://") || scheme in knownSchemes) return u
        val withScheme = "https://$u"
        val uri = try { URI(withScheme) } catch (_: Exception) { return null }
        val host = uri.host ?: return null
        if (host.isEmpty() || uri.rawUserInfo != null) return null
        return withScheme
    }

    /** "geo:lat,lng" parsed and range-checked, or null. Shared by Create (buildGeo) and the result sheet. */
    fun parseGeo(text: String): Pair<Double, Double>? {
        val rest = text.trim().substringAfter(':').substringBefore('?').trim()
        val parts = rest.split(',')
        if (parts.size != 2) return null
        val la = parts[0].trim().toDoubleOrNull() ?: return null
        val ln = parts[1].trim().toDoubleOrNull() ?: return null
        if (la < -90.0 || la > 90.0 || ln < -180.0 || ln > 180.0) return null
        return la to ln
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
