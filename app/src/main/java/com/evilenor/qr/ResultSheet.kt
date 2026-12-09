// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.provider.ContactsContract
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** The bottom sheet shown for a scanned (or history) code: what it is, one clear main action, copy and share. */
object ResultSheet {

    // `run` is last so call sites can use a trailing lambda with `opensUrl = true`.
    private class Act(val label: Int, val opensUrl: Boolean = false, val run: () -> Unit)

    fun show(activity: Activity, text: String, onDismiss: (() -> Unit)? = null) {
        if (activity.isFinishing || activity.isDestroyed) {
            onDismiss?.invoke()
            return
        }
        val dialog = Dialog(activity, R.style.Theme_LiteQR_Sheet)
        val v = activity.layoutInflater.inflate(R.layout.sheet_result, null)
        dialog.setContentView(v)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
        }
        bind(activity, dialog, v, text.trim())
        dialog.setOnDismissListener { onDismiss?.invoke() }
        try {
            dialog.show()
        } catch (_: Exception) {
            Ui.toast(activity, R.string.cannot_open)
            onDismiss?.invoke()
        }
    }

    private fun bind(a: Activity, dialog: Dialog, v: android.view.View, text: String) {
        val kindView = v.findViewById<TextView>(R.id.sheet_kind)
        val content = v.findViewById<TextView>(R.id.sheet_content)
        val extra = v.findViewById<TextView>(R.id.sheet_extra)
        val warn = v.findViewById<TextView>(R.id.sheet_warn)
        val primaryBtn = v.findViewById<Button>(R.id.sheet_primary)
        val row = v.findViewById<LinearLayout>(R.id.sheet_row)
        val sec1 = v.findViewById<Button>(R.id.sheet_sec1)
        val sec2 = v.findViewById<Button>(R.id.sheet_sec2)
        val row2 = v.findViewById<LinearLayout>(R.id.sheet_row2)
        val sec3 = v.findViewById<Button>(R.id.sheet_sec3)
        val sec4 = v.findViewById<Button>(R.id.sheet_sec4)

        val copy = Act(R.string.copy) { copyText(a, text) }
        val share = Act(R.string.share) { shareText(a, text) }

        // An empty "tel:" / "mailto:" / "sms:" / "geo:" has nothing to act on: show it as plain text.
        var kind = QrPayloads.kindOf(text)
        if (kind == QrPayloads.KIND_TEL || kind == QrPayloads.KIND_MAIL ||
            kind == QrPayloads.KIND_SMS || kind == QrPayloads.KIND_GEO
        ) {
            if (text.substringAfter(':').substringBefore('?').trim().isEmpty()) kind = QrPayloads.KIND_TEXT
        }

        var shown = text
        var primary: Act = copy
        var secondary: List<Act> = listOf(share)
        // A suspicious link needs a second, deliberate tap before it opens.
        var needsConfirm = false

        when (kind) {
            QrPayloads.KIND_URL -> {
                kindView.setText(R.string.kind_link)
                // A bare domain ("example.com") opens as https://example.com.
                val openUrl = QrPayloads.normalizeUrl(text) ?: text
                val risk = QrPayloads.urlRisk(openUrl)
                primary = Act(R.string.act_open_link, opensUrl = true) { launch(a, Intent(Intent.ACTION_VIEW, Uri.parse(openUrl))) }
                val openWith = Act(R.string.act_open_with, opensUrl = true) {
                    val view = Intent(Intent.ACTION_VIEW, Uri.parse(openUrl))
                    launch(a, Intent.createChooser(view, a.getString(R.string.act_open_with)))
                }
                secondary = if (risk == QrPayloads.URL_HTTP) {
                    val openHttps = Act(R.string.act_open_https, opensUrl = true) {
                        val https = openUrl.replaceFirst("http", "https", ignoreCase = true)
                        launch(a, Intent(Intent.ACTION_VIEW, Uri.parse(https)))
                    }
                    listOf(copy, share, openWith, openHttps)
                } else {
                    listOf(copy, share, openWith)
                }
                when (risk) {
                    QrPayloads.URL_HTTP -> showWarn(warn, a.getString(R.string.warn_http))
                    QrPayloads.URL_SUSPICIOUS -> {
                        showWarn(warn, a.getString(R.string.warn_suspicious))
                        needsConfirm = true
                    }
                }
            }
            QrPayloads.KIND_TEL -> {
                kindView.setText(R.string.kind_phone)
                shown = text.substringAfter(':').trim()
                primary = Act(R.string.act_call) { launch(a, Intent(Intent.ACTION_DIAL, Uri.parse(text))) }
                secondary = listOf(Act(R.string.copy) { copyText(a, shown) }, share)
            }
            QrPayloads.KIND_MAIL -> {
                kindView.setText(R.string.kind_email)
                shown = text.substringAfter(':').substringBefore('?').trim()
                primary = Act(R.string.act_email) { launch(a, Intent(Intent.ACTION_SENDTO, Uri.parse(text))) }
                secondary = listOf(Act(R.string.copy) { copyText(a, shown) }, share)
                // Show the hidden subject/body before the user sends the email.
                val mailUri = Uri.parse(text)
                val mailLines = ArrayList<String>()
                mailUri.getQueryParameter("subject")?.takeIf { it.isNotBlank() }?.let {
                    mailLines.add(a.getString(R.string.mail_subject_line, it))
                }
                mailUri.getQueryParameter("body")?.takeIf { it.isNotBlank() }?.let {
                    mailLines.add(a.getString(R.string.mail_body_line, it.take(100)))
                }
                if (mailLines.isNotEmpty()) {
                    extra.text = mailLines.joinToString("\n")
                    extra.visibility = android.view.View.VISIBLE
                }
            }
            QrPayloads.KIND_SMS -> {
                kindView.setText(R.string.kind_sms)
                val sms = QrPayloads.parseSms(text)
                shown = if (sms.body.isEmpty()) sms.number else sms.number + "\n" + sms.body
                primary = Act(R.string.act_message) {
                    // Keep '+' and ',' (multi-recipient) unencoded; everything else is encoded per number.
                    val numbers = sms.number.split(',').joinToString(",") { Uri.encode(it.trim(), "+") }
                    val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + numbers))
                    if (sms.body.isNotEmpty()) i.putExtra("sms_body", sms.body)
                    launch(a, i)
                }
                secondary = listOf(Act(R.string.copy) { copyText(a, shown) }, share)
            }
            QrPayloads.KIND_GEO -> {
                kindView.setText(R.string.kind_location)
                shown = text.substringAfter(':').substringBefore('?').trim()
                primary = Act(R.string.act_open_map) { launch(a, Intent(Intent.ACTION_VIEW, Uri.parse(text))) }
                secondary = listOf(Act(R.string.copy) { copyText(a, shown) }, share)
                val geo = QrPayloads.parseGeo(text)
                if (geo == null) {
                    showWarn(warn, a.getString(R.string.geo_invalid))
                    primary = copy
                    shown = text
                } else {
                    Uri.parse(text).getQueryParameter("q")?.takeIf { it.isNotBlank() }?.let {
                        extra.text = a.getString(R.string.geo_label_line, it)
                        extra.visibility = android.view.View.VISIBLE
                    }
                }
            }
            QrPayloads.KIND_PRODUCT -> {
                kindView.setText(R.string.kind_product)
                primary = Act(R.string.act_search_web) { searchWeb(a, text) }
                secondary = listOf(copy, share)
            }
            QrPayloads.KIND_CONTACT -> {
                kindView.setText(R.string.kind_contact)
                val c = QrPayloads.parseVCard(text)
                shown = listOf(c.name, c.phone, c.email).filter { it.isNotBlank() }.joinToString("\n").ifEmpty { text }
                primary = Act(R.string.act_add_contact) { addContact(a, c) }
                secondary = listOf(Act(R.string.copy) { copyText(a, shown) }, share)
            }
            QrPayloads.KIND_WIFI -> {
                kindView.setText(R.string.kind_wifi)
                val w = QrPayloads.parseWifi(text)
                if (w == null) {
                    primary = copy
                } else {
                    shown = w.ssid
                    val sec = when (w.mode) {
                        "OPEN" -> a.getString(R.string.wifi_open_network)
                        "WPA3" -> a.getString(R.string.wifi_wpa3)
                        "WEP" -> a.getString(R.string.wifi_wep)
                        else -> a.getString(R.string.wifi_wpa)
                    }
                    val lines = ArrayList<String>()
                    lines.add(sec + if (w.hidden) " · " + a.getString(R.string.wifi_hidden) else "")
                    // The password is masked on screen; Copy password is how the user reveals it.
                    if (w.password.isNotEmpty()) lines.add(a.getString(R.string.wifi_password_line, "••••••••"))
                    extra.text = lines.joinToString("\n")
                    extra.visibility = android.view.View.VISIBLE

                    val copyName = Act(R.string.act_copy_name) { copyText(a, w.ssid) }
                    val copyPass = Act(R.string.act_copy_password) { copyText(a, w.password) }
                    val passwordOk = QrPayloads.isWifiPasswordLengthOk(w.mode, w.password)
                    val canConnect = Build.VERSION.SDK_INT >= 29 &&
                        (w.mode == "OPEN" || w.mode == "WPA2" || w.mode == "WPA3") && passwordOk
                    if (canConnect) {
                        primary = Act(R.string.act_connect) { connectWifi(a, w) }
                        secondary = if (w.password.isNotEmpty()) listOf(copyPass, copyName, share)
                        else listOf(copyName, share)
                    } else {
                        if (w.mode == "WEP" || w.mode == "UNSUPPORTED") {
                            showWarn(warn, a.getString(R.string.wifi_unsupported))
                        } else if (!passwordOk) {
                            showWarn(warn, a.getString(R.string.wifi_password_short))
                        }
                        if (w.password.isNotEmpty()) {
                            primary = copyPass
                            secondary = listOf(copyName, share)
                        } else {
                            primary = copyName
                            secondary = listOf(share)
                        }
                    }
                }
            }
            else -> {
                kindView.setText(R.string.kind_text)
                primary = copy
                secondary = listOf(Act(R.string.act_search_web) { searchWeb(a, text) }, share)
            }
        }

        content.text = shown
        // A long result can be tapped to expand it fully instead of stopping at 6 lines.
        var expanded = false
        content.setOnClickListener {
            expanded = !expanded
            content.maxLines = if (expanded) Int.MAX_VALUE else 6
        }
        primaryBtn.setText(primary.label)
        var confirmed = false
        // A suspicious link needs a second, deliberate tap before it opens, on
        // every button that would open it — not just the main one.
        fun runAct(act: Act) {
            if (needsConfirm && act.opensUrl && !confirmed) {
                confirmed = true
                primaryBtn.setText(R.string.act_open_anyway)
                return
            }
            dialog.dismiss()
            act.run()
        }
        primaryBtn.setOnClickListener { runAct(primary) }

        fillRow(dialog, row, sec1, sec2, secondary.take(2), ::runAct)
        fillRow(dialog, row2, sec3, sec4, secondary.drop(2), ::runAct)
    }

    /** One row of up to two secondary actions; a row with a single action stretches it full-width. */
    private fun fillRow(dialog: Dialog, row: LinearLayout, b1: Button, b2: Button, acts: List<Act>, onAct: (Act) -> Unit) {
        if (acts.isEmpty()) {
            row.visibility = android.view.View.GONE
            return
        }
        row.visibility = android.view.View.VISIBLE
        b1.setText(acts[0].label)
        b1.setOnClickListener { onAct(acts[0]) }
        if (acts.size > 1) {
            b2.visibility = android.view.View.VISIBLE
            b2.setText(acts[1].label)
            b2.setOnClickListener { onAct(acts[1]) }
        } else {
            b2.visibility = android.view.View.GONE
            val lp = b1.layoutParams as LinearLayout.LayoutParams
            lp.weight = 2f
            lp.marginEnd = 0
            b1.layoutParams = lp
        }
    }

    private fun showWarn(view: TextView, message: String) {
        view.text = message
        view.visibility = android.view.View.VISIBLE
    }

    // ---- actions ----

    private fun launch(a: Activity, intent: Intent) {
        try {
            a.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Ui.toast(a, R.string.cannot_open)
        } catch (_: SecurityException) {
            Ui.toast(a, R.string.cannot_open)
        }
    }

    private fun searchWeb(a: Activity, text: String) {
        launch(a, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(text))))
    }

    fun copyText(ctx: Context, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("LiteQR", text))
        // Android 13+ already shows its own "copied" confirmation.
        if (Build.VERSION.SDK_INT < 33) Ui.toast(ctx, R.string.copied)
    }

    private fun shareText(a: Activity, text: String) {
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        launch(a, Intent.createChooser(i, a.getString(R.string.share)))
    }

    private fun addContact(a: Activity, c: QrPayloads.Contact) {
        val i = Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI).apply {
            if (c.name.isNotBlank()) putExtra(ContactsContract.Intents.Insert.NAME, c.name)
            if (c.phone.isNotBlank()) putExtra(ContactsContract.Intents.Insert.PHONE, c.phone)
            if (c.email.isNotBlank()) putExtra(ContactsContract.Intents.Insert.EMAIL, c.email)
        }
        try {
            a.startActivity(i)
        } catch (_: Exception) {
            Ui.toast(a, R.string.cannot_add_contact)
        }
    }

    /** Android 11+: the system's own "Save network?" dialog. Android 10: a network suggestion. Older: not possible for apps. */
    private fun connectWifi(a: Activity, w: QrPayloads.Wifi) {
        if (Build.VERSION.SDK_INT < 29) return
        try {
            val b = WifiNetworkSuggestion.Builder().setSsid(w.ssid)
            when (w.mode) {
                "WPA2" -> b.setWpa2Passphrase(w.password)
                "WPA3" -> b.setWpa3Passphrase(w.password)
            }
            if (w.hidden) b.setIsHiddenSsid(true)
            val suggestion = b.build()
            if (Build.VERSION.SDK_INT >= 30) {
                val i = Intent(Settings.ACTION_WIFI_ADD_NETWORKS)
                i.putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(suggestion))
                a.startActivity(i)
            } else {
                val wm = a.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val r = wm.addNetworkSuggestions(listOf(suggestion))
                val ok = r == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS ||
                    r == WifiManager.STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_DUPLICATE
                Ui.toast(a, if (ok) R.string.wifi_suggested else R.string.wifi_failed)
            }
        } catch (_: Exception) {
            Ui.toast(a, R.string.wifi_failed)
        }
    }
}
