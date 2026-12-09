// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Scan history kept only on this device, in private prefs. No account, no sync, no upload. */
object HistoryStore {
    private const val KEY = "history_json"
    private const val KEY_ENABLED = "save_history"
    private const val MAX = 200

    data class Item(val text: String, val time: Long, val kind: String)

    fun kindOf(text: String): String = QrPayloads.kindOf(text)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("liteqr", Context.MODE_PRIVATE)

    /** The user can switch history off from the menu; it is on by default. */
    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, true)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    @Synchronized
    fun load(ctx: Context): MutableList<Item> {
        val out = mutableListOf<Item>()
        val raw = prefs(ctx).getString(KEY, null) ?: return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val t = o.optString("t")
                out.add(Item(t, o.optLong("time"), o.optString("k", kindOf(t))))
            }
        } catch (_: Exception) {
            // Corrupt data: drop it instead of crashing, and do not keep re-reading
            // the same broken blob on every screen open.
            prefs(ctx).edit().remove(KEY).apply()
            return mutableListOf()
        }
        return out
    }

    @Synchronized
    fun add(ctx: Context, text: String) {
        if (!isEnabled(ctx)) return
        val list = load(ctx)
        // Same code scanned again: keep one entry, move it to the top.
        list.removeAll { it.text == text }
        list.add(0, Item(text, System.currentTimeMillis(), kindOf(text)))
        while (list.size > MAX) list.removeAt(list.lastIndex)
        save(ctx, list)
    }

    @Synchronized
    fun removeAt(ctx: Context, index: Int) {
        val list = load(ctx)
        if (index in list.indices) {
            list.removeAt(index)
            save(ctx, list)
        }
    }

    /** Puts an entry back at its old position (delete undo). Newer entries keep their place. */
    @Synchronized
    fun insertAt(ctx: Context, index: Int, item: Item) {
        val list = load(ctx)
        list.add(index.coerceIn(0, list.size), item)
        save(ctx, list)
    }

    @Synchronized
    fun clear(ctx: Context) {
        prefs(ctx).edit().remove(KEY).apply()
    }

    private fun save(ctx: Context, list: List<Item>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(JSONObject().put("t", item.text).put("time", item.time).put("k", item.kind))
        }
        prefs(ctx).edit().putString(KEY, arr.toString()).apply()
    }
}
