// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView

/** Scan history, stored only on this phone. Tap an entry to act on it again. */
class HistoryActivity : Activity() {

    private var items: MutableList<HistoryStore.Item> = mutableListOf()
    private lateinit var list: ListView
    private lateinit var empty: View
    private lateinit var clearBtn: View
    private lateinit var undoBar: View
    private var pendingUndo: Pair<Int, HistoryStore.Item>? = null
    private val hideUndo = Runnable { if (::undoBar.isInitialized) undoBar.visibility = View.GONE }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: LayoutInflater.from(this@HistoryActivity).inflate(R.layout.item_history, parent, false)
            val item = items[position]
            // Wi-Fi rows show the password masked, like the result sheet does.
            v.findViewById<TextView>(R.id.h_text).text = QrPayloads.maskWifiPassword(item.text.trim())
            // Entries saved before timestamps existed carry time 0; showing
            // "Jan 1970" for them would be a lie, so the date is left off.
            val meta = getString(kindLabel(item.kind))
            if (item.time > 0) {
                val time = DateUtils.formatDateTime(
                    this@HistoryActivity, item.time,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL
                )
                v.findViewById<TextView>(R.id.h_meta).text = getString(R.string.history_meta, meta, time)
            } else {
                v.findViewById<TextView>(R.id.h_meta).text = meta
            }
            v.findViewById<ImageButton>(R.id.h_delete).setOnClickListener {
                // Delete by what the row shows now, not by a position captured earlier.
                val index = items.indexOf(item)
                if (index >= 0) {
                    HistoryStore.removeAt(this@HistoryActivity, index)
                    reload()
                    showUndo(index, item)
                }
            }
            return v
        }
    }

    private fun kindLabel(kind: String): Int = when (kind) {
        QrPayloads.KIND_URL -> R.string.kind_link
        QrPayloads.KIND_WIFI -> R.string.kind_wifi
        QrPayloads.KIND_TEL -> R.string.kind_phone
        QrPayloads.KIND_MAIL -> R.string.kind_email
        QrPayloads.KIND_SMS -> R.string.kind_sms
        QrPayloads.KIND_GEO -> R.string.kind_location
        QrPayloads.KIND_CONTACT -> R.string.kind_contact
        QrPayloads.KIND_PRODUCT -> R.string.kind_product
        else -> R.string.kind_text
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(this)
        setContentView(R.layout.activity_history)
        Ui.padForBars(findViewById(R.id.root))

        findViewById<View>(R.id.back_btn).setOnClickListener { finish() }
        list = findViewById(R.id.history_list)
        empty = findViewById(R.id.empty_view)
        clearBtn = findViewById(R.id.clear_btn)
        undoBar = findViewById(R.id.undo_bar)
        findViewById<View>(R.id.undo_btn).setOnClickListener {
            pendingUndo?.let { (index, item) ->
                HistoryStore.insertAt(this, index, item)
                pendingUndo = null
                undoBar.visibility = View.GONE
                reload()
            }
        }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            if (position in items.indices) ResultSheet.show(this, items[position].text)
        }
        clearBtn.setOnClickListener { confirmClear() }
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    /** Shows the lightweight undo bar for a few seconds after a delete (no Snackbar dependency). */
    private fun showUndo(index: Int, item: HistoryStore.Item) {
        pendingUndo = index to item
        undoBar.visibility = View.VISIBLE
        undoBar.removeCallbacks(hideUndo)
        undoBar.postDelayed(hideUndo, 4000)
    }

    private fun reload() {
        undoBar.visibility = View.GONE
        items = HistoryStore.load(this)
        adapter.notifyDataSetChanged()
        val none = items.isEmpty()
        empty.visibility = if (none) View.VISIBLE else View.GONE
        list.visibility = if (none) View.GONE else View.VISIBLE
        clearBtn.visibility = if (none) View.INVISIBLE else View.VISIBLE
    }

    private fun confirmClear() {
        if (isFinishing) return
        AlertDialog.Builder(this)
            .setTitle(R.string.clear_confirm_title)
            .setMessage(R.string.clear_confirm_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.clear_all) { _, _ ->
                HistoryStore.clear(this)
                reload()
                Ui.toast(this, R.string.history_cleared)
            }
            .show()
    }
}
