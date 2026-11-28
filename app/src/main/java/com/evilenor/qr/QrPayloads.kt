// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

/** Build and parse the standard QR payloads: Wi-Fi and vCard. Text, URL, tel, mail and geo need no parsing. */
object QrPayloads {

    data class Wifi(val ssid: String, val security: String, val password: String, val hidden: Boolean)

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
            if (c == ';' || c == ',' || c == ':' || c == '\\') out.append('\\')
            out.append(c)
        }
        return out.toString()
    }

    /** Parse "WIFI:T:WPA;S:MyNet;P:secret;H:false;;" — returns null when there is no SSID. */
    fun parseWifi(text: String): Wifi? {
        if (!text.startsWith("WIFI:", true)) return null
        val body = text.substring(5)
        var ssid = ""
        var sec = "WPA"
        var pass = ""
        var hidden = false
        for (part in body.split(";")) {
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

    fun buildVCard(name: String, phone: String, email: String): String {
        val sb = StringBuilder("BEGIN:VCARD\nVERSION:3.0\n")
        if (name.isNotBlank()) sb.append("FN:").append(name.trim()).append("\n")
        if (phone.isNotBlank()) sb.append("TEL:").append(phone.trim()).append("\n")
        if (email.isNotBlank()) sb.append("EMAIL:").append(email.trim()).append("\n")
        sb.append("END:VCARD")
        return sb.toString()
    }

    data class Contact(val name: String, val phone: String, val email: String)

    /** Minimal vCard read: first FN (or N), first TEL, first EMAIL. */
    fun parseVCard(text: String): Contact {
        var name = ""
        var phone = ""
        var email = ""
        for (raw in text.lines()) {
            val line = raw.trim()
            val key = line.substringBefore(":").substringBefore(";").uppercase()
            val value = line.substringAfter(":", "")
            when (key) {
                "FN" -> if (name.isEmpty()) name = value
                "N" -> if (name.isEmpty()) name = value.split(";").filter { it.isNotBlank() }.joinToString(" ")
                "TEL" -> if (phone.isEmpty()) phone = value
                "EMAIL" -> if (email.isEmpty()) email = value
            }
        }
        return Contact(name, phone, email)
    }
}
