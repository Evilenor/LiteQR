// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Scan history kept only on this device, in private prefs. No account, no sync, no upload. */
object HistoryStore {
    private const val KEY = "history_json"
    private const val MAX = 200

    data class Item(val text: String, val time: Long, val kind: String)

    fun kindOf(text: String): String = when {
        text.startsWith("http://", true) || text.startsWith("https://", true) -> "url"
        text.startsWith("WIFI:", true) -> "wifi"
        text.startsWith("tel:", true) -> "tel"
        text.startsWith("mailto:", true) -> "mail"
        text.startsWith("geo:", true) -> "geo"
        text.startsWith("BEGIN:VCARD", true) -> "contact"
        else -> "text"
    }

    fun load(ctx: Context): MutableList<Item> {
        val out = mutableListOf<Item>()
        val raw = ctx.getSharedPreferences("liteqr", Context.MODE_PRIVATE).getString(KEY, null) ?: return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Item(o.optString("t"), o.optLong("time"), o.optString("k", "text")))
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun add(ctx: Context, text: String) {
        val list = load(ctx)
        // Same code twice in a row: keep one entry, refresh its time.
        if (list.firstOrNull()?.text == text) {
            list[0] = Item(text, System.currentTimeMillis(), kindOf(text))
        } else {
            list.add(0, Item(text, System.currentTimeMillis(), kindOf(text)))
        }
        while (list.size > MAX) list.removeAt(list.lastIndex)
        save(ctx, list)
    }

    fun removeAt(ctx: Context, index: Int) {
        val list = load(ctx)
        if (index in list.indices) {
            list.removeAt(index)
            save(ctx, list)
        }
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences("liteqr", Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    private fun save(ctx: Context, list: List<Item>) {
        val arr = JSONArray()
        for (it in list) {
            arr.put(JSONObject().put("t", it.text).put("time", it.time).put("k", it.kind))
        }
        ctx.getSharedPreferences("liteqr", Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}
