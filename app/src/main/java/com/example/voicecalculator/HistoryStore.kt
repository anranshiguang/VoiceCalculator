package com.example.voicecalculator

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HistoryItem(val expr: String, val result: String, val time: String)

/** 历史记录保存在手机本地，最多 50 条，不需要网络。 */
class HistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("voice_calc", Context.MODE_PRIVATE)
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)

    fun load(): MutableList<HistoryItem> {
        val list = mutableListOf<HistoryItem>()
        try {
            val array = JSONArray(prefs.getString("history", "[]") ?: "[]")
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                list.add(
                    HistoryItem(
                        expr = obj.optString("expr"),
                        result = obj.optString("result"),
                        time = obj.optString("time")
                    )
                )
            }
        } catch (e: Exception) {
            // 数据损坏时返回空列表，不让应用崩溃
        }
        return list
    }

    fun add(expr: String, result: String) {
        val list = load()
        list.add(0, HistoryItem(expr, result, timeFormat.format(Date())))
        while (list.size > 50) list.removeAt(list.lastIndex)
        save(list)
    }

    fun clear() {
        prefs.edit().putString("history", "[]").apply()
    }

    private fun save(list: List<HistoryItem>) {
        try {
            val array = JSONArray()
            for (item in list) {
                val obj = JSONObject()
                obj.put("expr", item.expr)
                obj.put("result", item.result)
                obj.put("time", item.time)
                array.put(obj)
            }
            prefs.edit().putString("history", array.toString()).apply()
        } catch (e: Exception) {
            // 忽略存储异常
        }
    }
}
