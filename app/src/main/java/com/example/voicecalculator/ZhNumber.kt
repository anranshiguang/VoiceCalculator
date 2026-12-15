package com.example.voicecalculator

/**
 * 阿拉伯数字 -> 中文读法。纯逻辑，不碰 Android，方便用 JVM 直接跑单元测试。
 *
 * 覆盖三种日常会遇到的情况：
 * 1. 整数：「12」= 十二（不读一十二）、「10001」= 一万零一、「100010000」= 一亿零一万
 * 2. 小数：「0.5」= 零点五、「-3.25」= 负三点二五（小数逐位读，不做四舍五入）
 * 3. 负数：「-8」= 负八
 *
 * 16 位以内（到千万亿）按「四位一节 + 节单位」读；再长就逐位念数字，
 * 保证任何结果都能读出来，不会念成一串看不懂的东西。
 */
object ZhNumber {
    private val CN = arrayOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九")
    private val UNITS = arrayOf("", "十", "百", "千")
    private val SECTIONS = arrayOf("", "万", "亿", "万亿")

    /** 最多按节读多少位（4 节 = 16 位 = 到千万亿） */
    private const val MAX_SECTION_DIGITS = 16

    fun spoken(raw: String): String {
        var text = raw.trim()
        if (text.isEmpty()) return text
        // 「5.」这种输入中间态按 5 读
        if (text.endsWith(".")) text = text.dropLast(1)
        if (text.isEmpty()) return text
        if (text == ".") return "点"

        var negative = false
        if (text.startsWith("-")) {
            negative = true
            text = text.substring(1)
            // 只有一个负号（删数字删到一半的残态）没有可读内容，原样返回
            if (text.isEmpty()) return raw
        }
        if (!text.matches(Regex("[0-9]*\\.?[0-9]*"))) return raw

        val dot = text.indexOf('.')
        val intPart = if (dot >= 0) text.substring(0, dot) else text
        val decPart = if (dot >= 0) text.substring(dot + 1) else ""

        val intText = readInteger(intPart)
        val body = if (decPart.isEmpty()) intText
        else intText + "点" + decPart.map { CN[it - '0'] }.joinToString("")

        return (if (negative) "负" else "") + body
    }

    private fun readInteger(intPart: String): String {
        val digits = intPart.trimStart('0')
        if (digits.isEmpty()) return "零"
        // 太长就不按节读了，逐位念更不容易读错
        if (digits.length > MAX_SECTION_DIGITS) return digits.map { CN[it - '0'] }.joinToString("")

        // 从低位往高位每 4 位切一节，groups[0] 是最高位那一节
        val groups = ArrayList<String>()
        var rest = digits
        while (rest.isNotEmpty()) {
            val take = if (rest.length >= 4) 4 else rest.length
            groups.add(0, rest.substring(rest.length - take))
            rest = rest.substring(0, rest.length - take)
        }

        val out = StringBuilder()
        for ((gi, g) in groups.withIndex()) {
            val sec = groups.size - 1 - gi
            var part = ""
            var zero = false
            for (j in g.indices) {
                val d = g[j] - '0'
                val pos = g.length - 1 - j
                if (d == 0) {
                    zero = true
                } else {
                    if (zero && part.isNotEmpty()) part += "零"
                    part += CN[d] + UNITS[pos]
                    zero = false
                }
            }
            if (part.isEmpty()) {
                // 整节是 0：后面还有非零时，高位要留一个零占位（如 一亿零一）
                if (out.isNotEmpty() && groups.drop(gi + 1).any { s -> s.any { it != '0' } }) {
                    if (!out.endsWith("零")) out.append("零")
                }
                continue
            }
            // 本节高位缺位（如 1|0001 里的 0001），已有内容时补零
            if (out.isNotEmpty() && g[0] == '0' && !out.endsWith("零")) out.append("零")
            out.append(part)
            if (sec > 0) out.append(SECTIONS[sec])
        }

        var s = if (out.isEmpty()) "零" else out.toString()
        // 12 读「十二」，不读「一十二」；112 仍念「一百一十二」
        if (s.startsWith("一十")) s = s.substring(1)
        return s
    }
}
