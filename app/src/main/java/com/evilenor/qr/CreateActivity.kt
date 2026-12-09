// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream

/** Create a QR code: pick a type, fill in a few fields, see the code live, then save or share it. */
class CreateActivity : Activity() {

    private companion object {
        const val T_TEXT = 0
        const val T_LINK = 1
        const val T_WIFI = 2
        const val T_PHONE = 3
        const val T_EMAIL = 4
        const val T_CONTACT = 5
        const val T_GEO = 6
        const val T_SMS = 7
        const val REQ_STORAGE = 31
        const val PREVIEW_PX = 720
        const val EXPORT_PX = 1024
        const val SHARE_FILE = "liteqr.png"
    }

    private val ui = Handler(Looper.getMainLooper())
    private var type = T_TEXT
    private var current: String? = null
    private val chips = ArrayList<TextView>()

    private lateinit var inMain: EditText
    private lateinit var inSsid: EditText
    private lateinit var inPass: EditText
    private lateinit var inName: EditText
    private lateinit var inPhone: EditText
    private lateinit var inEmail: EditText
    private lateinit var inLat: EditText
    private lateinit var inLng: EditText
    private lateinit var inSmsBody: EditText
    private lateinit var qrImage: ImageView
    private lateinit var qrHint: TextView
    private lateinit var saveBtn: Button
    private lateinit var shareBtn: Button

    private val regenerate = Runnable { generate() }

    private val watcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
        override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) {
            ui.removeCallbacks(regenerate)
            ui.postDelayed(regenerate, 200)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(this)
        setContentView(R.layout.activity_create)
        Ui.padForBars(findViewById(R.id.root))

        findViewById<ImageButton>(R.id.back_btn).setOnClickListener { finish() }
        inMain = findViewById(R.id.in_main)
        inSsid = findViewById(R.id.in_ssid)
        inPass = findViewById(R.id.in_pass)
        inName = findViewById(R.id.in_name)
        inPhone = findViewById(R.id.in_phone)
        inEmail = findViewById(R.id.in_email)
        inLat = findViewById(R.id.in_lat)
        inLng = findViewById(R.id.in_lng)
        inSmsBody = findViewById(R.id.in_sms_body)
        qrImage = findViewById(R.id.qr_image)
        qrHint = findViewById(R.id.qr_hint)
        saveBtn = findViewById(R.id.save_btn)
        shareBtn = findViewById(R.id.share_btn)

        for (e in listOf(inMain, inSsid, inPass, inName, inPhone, inEmail, inLat, inLng, inSmsBody)) e.addTextChangedListener(watcher)

        buildChips()
        saveBtn.setOnClickListener { save() }
        shareBtn.setOnClickListener { share() }

        // Restore the chosen type after a rotation or process death. Typed text is restored by the views themselves.
        val start = savedInstanceState?.getInt("type", T_TEXT) ?: T_TEXT
        selectType(start, focus = savedInstanceState == null)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("type", type)
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---- type chips ----

    private fun buildChips() {
        val row = findViewById<LinearLayout>(R.id.type_row)
        val names = resources.getStringArray(R.array.create_types)
        val h = Ui.dp(this, 40f)
        val gap = Ui.dp(this, 8f)
        for ((i, name) in names.withIndex()) {
            val tv = TextView(this)
            tv.text = name
            tv.setBackgroundResource(R.drawable.bg_chip)
            tv.setTextColor(0xFFFFFFFF.toInt())
            tv.textSize = 14f
            tv.gravity = Gravity.CENTER
            tv.setPadding(Ui.dp(this, 16f), 0, Ui.dp(this, 16f), 0)
            tv.isClickable = true
            tv.isFocusable = true
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, h)
            lp.marginEnd = gap
            lp.bottomMargin = gap
            tv.layoutParams = lp
            tv.setOnClickListener { selectType(i, focus = true) }
            row.addView(tv)
            chips.add(tv)
        }
    }

    private fun selectType(t: Int, focus: Boolean) {
        type = t
        for ((i, c) in chips.withIndex()) c.isSelected = i == t

        val show = { v: View, on: Boolean -> v.visibility = if (on) View.VISIBLE else View.GONE }
        show(inMain, t == T_TEXT || t == T_LINK || t == T_PHONE || t == T_EMAIL || t == T_SMS)
        show(inSsid, t == T_WIFI)
        show(inPass, t == T_WIFI)
        show(inName, t == T_CONTACT)
        show(inPhone, t == T_CONTACT)
        show(inEmail, t == T_CONTACT)
        show(inLat, t == T_GEO)
        show(inLng, t == T_GEO)
        show(inSmsBody, t == T_SMS)

        when (t) {
            T_TEXT -> configMain(R.string.create_hint, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 3)
            T_LINK -> configMain(R.string.create_hint_url, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, 1)
            T_PHONE -> configMain(R.string.create_hint_tel, InputType.TYPE_CLASS_PHONE, 1)
            T_EMAIL -> configMain(R.string.create_hint_mail, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, 1)
            T_SMS -> configMain(R.string.create_hint_sms, InputType.TYPE_CLASS_PHONE, 1)
        }
        // Spacing between the visible fields.
        val gap = Ui.dp(this, 10f)
        for (e in listOf(inMain, inSsid, inPass, inName, inPhone, inEmail, inLat, inLng, inSmsBody)) {
            val lp = e.layoutParams as LinearLayout.LayoutParams
            lp.topMargin = gap
            e.layoutParams = lp
        }
        generate()
        if (focus) {
            val first = when (t) {
                T_WIFI -> inSsid
                T_CONTACT -> inName
                T_GEO -> inLat
                else -> inMain
            }
            first.requestFocus()
        }
    }

    private fun configMain(hint: Int, inputType: Int, minLines: Int) {
        inMain.setHint(hint)
        inMain.inputType = inputType
        inMain.setMinLines(minLines)
        inMain.maxLines = if (minLines > 1) 8 else 1
    }

    // ---- generate ----

    // Returns the payload plus, when the input is present but invalid, the
    // string to show instead of the preview (null error = just empty so far).
    private fun payload(): Pair<String?, Int?> {
        return when (type) {
            T_TEXT -> inMain.text.toString().trim().ifEmpty { null } to null
            T_LINK -> {
                val raw = inMain.text.toString()
                val url = QrPayloads.normalizeUrl(raw)
                if (url != null) url to null
                else if (raw.isBlank()) null to null
                else null to R.string.create_invalid_url
            }
            T_WIFI -> {
                val ssid = inSsid.text.toString().trim()
                val pass = inPass.text.toString()
                when {
                    ssid.isEmpty() -> null to null
                    pass.isNotEmpty() && !QrPayloads.isWifiPasswordLengthOk("WPA", pass) ->
                        null to R.string.create_wifi_password_length
                    else -> QrPayloads.buildWifi(ssid, pass) to null
                }
            }
            T_PHONE -> {
                val n = QrPayloads.cleanPhone(inMain.text.toString())
                when {
                    n.isEmpty() -> null to null
                    !QrPayloads.isValidPhone(n) -> null to R.string.create_invalid_phone
                    else -> "tel:$n" to null
                }
            }
            T_EMAIL -> {
                val m = inMain.text.toString().trim()
                when {
                    m.isEmpty() -> null to null
                    !QrPayloads.isValidEmail(m) -> null to R.string.create_invalid_email
                    else -> "mailto:$m" to null
                }
            }
            T_SMS -> {
                val n = inMain.text.toString()
                when {
                    QrPayloads.cleanPhone(n).isEmpty() -> null to null
                    !QrPayloads.isValidSmsNumber(n) -> null to R.string.create_invalid_phone
                    else -> QrPayloads.buildSms(n, inSmsBody.text.toString()) to null
                }
            }
            T_CONTACT -> {
                val n = inName.text.toString()
                val p = inPhone.text.toString()
                val e = inEmail.text.toString()
                when {
                    n.isBlank() && p.isBlank() && e.isBlank() -> null to null
                    p.isNotBlank() && !QrPayloads.isValidPhone(p) -> null to R.string.create_invalid_phone
                    e.isNotBlank() && !QrPayloads.isValidEmail(e) -> null to R.string.create_invalid_email
                    else -> QrPayloads.buildVCard(n, p, e) to null
                }
            }
            T_GEO -> {
                val geo = QrPayloads.buildGeo(inLat.text.toString(), inLng.text.toString())
                if (geo != null) geo to null
                else if (inLat.text.isBlank() && inLng.text.isBlank()) null to null
                else null to R.string.create_invalid
            }
            else -> null to null
        }
    }

    private fun generate() {
        val (text, error) = payload()
        val bmp = if (text == null) null else QrCodec.encode(text, PREVIEW_PX)
        if (bmp == null) {
            current = null
            qrImage.visibility = View.GONE
            qrHint.visibility = View.VISIBLE
            qrHint.setText(error ?: if (text == null) R.string.create_preview_hint else R.string.create_too_long)
        } else {
            current = text
            qrImage.setImageBitmap(bmp)
            qrImage.visibility = View.VISIBLE
            qrHint.visibility = View.GONE
        }
        saveBtn.isEnabled = bmp != null
        shareBtn.isEnabled = bmp != null
    }

    // ---- save / share ----

    private fun exportBitmap(): Bitmap? = current?.let { QrCodec.encode(it, EXPORT_PX) }

    private fun share() {
        val bmp = exportBitmap() ?: return
        try {
            val dir = File(cacheDir, "qr")
            dir.mkdirs()
            // One reused file: sharing never piles up copies.
            FileOutputStream(File(dir, SHARE_FILE)).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, QrShareProvider.qrUri(SHARE_FILE))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, getString(R.string.share)))
        } catch (_: Exception) {
            Ui.toast(this, R.string.save_failed)
        }
    }

    private fun save() {
        // Android 6-9 ask at runtime; 5.x grants at install; 10+ needs no permission (scoped storage).
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE)
            return
        }
        val bmp = exportBitmap() ?: return
        val ok = try {
            if (Build.VERSION.SDK_INT >= 29) saveScoped(bmp) else saveLegacy(bmp)
        } catch (_: Exception) {
            false
        }
        Ui.toast(this, if (ok) R.string.saved else R.string.save_failed)
    }

    private fun saveScoped(bmp: Bitmap): Boolean {
        val name = "LiteQR_" + System.currentTimeMillis() + ".png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/LiteQR")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        return try {
            contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: throw IllegalStateException()
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
            true
        } catch (e: Exception) {
            contentResolver.delete(uri, null, null) // don't leave a half-written entry behind
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(bmp: Bitmap): Boolean {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "LiteQR")
        if (!dir.isDirectory && !dir.mkdirs()) return false
        val f = File(dir, "LiteQR_" + System.currentTimeMillis() + ".png")
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        MediaScannerConnection.scanFile(this, arrayOf(f.absolutePath), arrayOf("image/png"), null)
        return true
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_STORAGE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) save()
            else Ui.toast(this, R.string.storage_denied)
        }
    }
}
