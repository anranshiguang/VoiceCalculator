package com.example.voicecalculator

import java.math.BigDecimal
import java.math.RoundingMode

enum class Op(val symbol: String, val speech: String) {
    PLUS("+", "加"),
    MINUS("−", "减"),
    TIMES("×", "乘"),
    DIV("÷", "除以");

    companion object {
        fun fromSymbol(symbol: String): Op? = values().find { it.symbol == symbol }
    }
}

data class Step(var op: Op?, var number: String)

data class CalcResult(val value: BigDecimal?, val error: String? = null)

/**
 * 显示行里的一个数字。
 * [stepIndex] 不为 null 表示它对应界面上真实输入的数字，可以点开修改；
 * 为 null 表示这是算出来的中间值（比如某一项的 10），只用来读，不给点。
 */
data class RowPiece(val stepIndex: Int?, val text: String)

/**
 * 界面上的一行：一串数字（用 [ops] 连接）+ 这一行的结果。
 * [ops][0] 恒为 null，[ops][k] 是第 k 个数字前面的运算符。
 */
data class DisplayRow(
    val pieces: List<RowPiece>,
    val ops: List<Op?>,
    val value: BigDecimal?,
    val error: String? = null
)

/**
 * 计算引擎：全部使用 BigDecimal，加减乘都是精确运算，不引入浮点误差。
 *
 * 三条硬规则：
 * 1. 某一步出错（除零、结果太长、运算符缺失）后，这条算式整体作废，后面步骤一律显示「—」。
 *    绝不拿上一步的旧结果接着算 —— 否则「10 ÷ 0 + 5」会算出 15 这种假答案。
 * 2. 除法内部保留 [DIV_SCALE] 位，只在显示时舍到 [DISPLAY_SCALE] 位。
 *    这样 1÷3×3 得到 1，而不是 0.9999999999。
 * 3. 整数部分超过 [MAX_INT_DIGITS] 位直接报错，不做四舍五入后照样显示
 *    —— 宁可说「太长」，也不能显示一个和真实值不一样的数。
 */
class CalcEngine {
    companion object {
        /** 显示时保留的小数位 */
        private const val DISPLAY_SCALE = 10

        /** 除法内部保留的位数，远多于显示位数，用于吸收连除连乘的舍入误差 */
        private const val DIV_SCALE = 40

        /** 结果整数部分最多几位，超过就不再计算（16 位已覆盖到千万亿） */
        private const val MAX_INT_DIGITS = 16

        /** 极小值显示时最多放宽到多少位小数（只用于避免把非零值显示成 0） */
        private const val MAX_SHOW_SCALE = 24

        private val ZERO: BigDecimal = BigDecimal.ZERO

        fun recalc(steps: List<Step>): List<CalcResult> {
            val out = mutableListOf<CalcResult>()
            // 出错后整条算式作废：后面的步骤一律没有结果
            var broken = false

            // 先乘除后加减：把式子按「项」处理。
            // doneTotal 是已经算完的那些项（带正负号）的合计；
            // term 是当前这一项（可能是一串乘除，如 3×6÷2）的值；
            // termSign 是这一项前面的正负号。
            var doneTotal: BigDecimal = ZERO
            var term: BigDecimal? = null
            var termSign = 1

            for ((index, step) in steps.withIndex()) {
                if (broken) {
                    out.add(CalcResult(null))
                    continue
                }

                // 末尾带小数点是输入过程中的正常状态（「5.」就是 5），
                // 不能当成格式错误，否则「5. + 3」会算不出来
                val raw = if (step.number.endsWith(".")) step.number.dropLast(1) else step.number
                if (raw.isBlank() || raw == "." || raw == "-") {
                    // 只有「最后一步还没输完」才是正常的占位；中间夹着空数字
                    // （编辑时把某个数删空了）绝不能跳过去接着算：
                    // 否则 3 + (空) × 5 会跳过空数字得出 15，是实打实的错答案
                    if (index == steps.lastIndex) {
                        out.add(CalcResult(null))
                        continue
                    }
                    broken = true
                    out.add(CalcResult(null, "请输入完整的数字"))
                    continue
                }

                val number = try {
                    BigDecimal(raw)
                } catch (e: NumberFormatException) {
                    broken = true
                    out.add(CalcResult(null, "数字格式错误"))
                    continue
                }

                if (index == 0) {
                    term = number
                    out.add(CalcResult(term))
                    continue
                }

                val current = term
                if (current == null) {
                    // 前面已经出错，整条算式作废，不再往下算
                    out.add(CalcResult(null))
                    continue
                }

                val op = step.op
                if (op == null) {
                    broken = true
                    out.add(CalcResult(null, "运算符缺失"))
                    continue
                }

                if (op == Op.DIV && number.compareTo(ZERO) == 0) {
                    // 除零之后必须断链，否则下一步会拿除零前的数字凑出一个假答案
                    broken = true
                    out.add(CalcResult(null, "除数不能为零"))
                    continue
                }

                if (op == Op.TIMES || op == Op.DIV) {
                    // 乘除先算：并进当前这一项，不碰前面的合计
                    val next = if (op == Op.TIMES) current.multiply(number)
                    else current.divide(number, DIV_SCALE, RoundingMode.HALF_UP).stripTrailingZeros()
                    if (intDigits(next) > MAX_INT_DIGITS) {
                        broken = true
                        out.add(CalcResult(null, "结果超过 $MAX_INT_DIGITS 位，请分步计算"))
                        continue
                    }
                    term = next
                    val running = doneTotal.add(if (termSign > 0) next else next.negate())
                    if (intDigits(running) > MAX_INT_DIGITS) {
                        broken = true
                        out.add(CalcResult(null, "结果超过 $MAX_INT_DIGITS 位，请分步计算"))
                        continue
                    }
                    out.add(CalcResult(running))
                    continue
                }

                // 加减：把当前这一项结掉，开启新的一项
                doneTotal = doneTotal.add(if (termSign > 0) current else current.negate())
                if (intDigits(doneTotal) > MAX_INT_DIGITS) {
                    broken = true
                    out.add(CalcResult(null, "结果超过 $MAX_INT_DIGITS 位，请分步计算"))
                    continue
                }
                termSign = if (op == Op.MINUS) -1 else 1
                term = number
                val running = doneTotal.add(if (termSign > 0) number else number.negate())
                if (intDigits(running) > MAX_INT_DIGITS) {
                    broken = true
                    out.add(CalcResult(null, "结果超过 $MAX_INT_DIGITS 位，请分步计算"))
                    continue
                }
                out.add(CalcResult(running))
            }
            return out
        }

        /**
         * 把步骤按「项」分组，返回每一项包含的步骤下标。
         * + 和 − 开新的一项，× 和 ÷ 留在同一项里 —— 界面上就是这样显示成一条的，
         * 例如 3 + 3×6 + 5 显示成两行：3 + 3×6、21 + 5。
         */
        fun terms(steps: List<Step>): List<List<Int>> {
            val groups = mutableListOf<MutableList<Int>>()
            steps.forEachIndexed { index, step ->
                val startNew = index == 0 || step.op == Op.PLUS || step.op == Op.MINUS ||
                    step.op == null || groups.isEmpty()
                if (startNew) groups.add(mutableListOf(index))
                else groups.last().add(index)
            }
            return groups
        }

        /**
         * 把一个算式拆成界面上要显示的若干行。
         *
         * 规则（跟 recalc 一样先乘除后加减，保证每行的小结果都对）：
         * 1. 乘除连在一起的（2×5）单独一行，例如「2 × 5 = 10」；
         * 2. 单个数字按顺序两两合并成一行，例如「3 + 3 = 6」；
         * 3. 每一项算完后与前面的合计合并一行，例如「6 + 10 = 16」。
         *
         * 3+3+2×5 会拆成三行：3+3=6、2×5=10、6+10=16，每个数字都能单独点开改。
         * 纯加减仍是两数一步（3+3+2 → 3+3=6、6+2=8），纯乘除仍是一整行（5×5×5=125）。
         */
        fun displayRows(steps: List<Step>): List<DisplayRow> {
            val rows = mutableListOf<DisplayRow>()
            var acc: BigDecimal? = null      // 已经合并好的合计
            var accIdx: Int? = null          // 合计若来自某个原始数字，记下它，好显示原样
            var broken = false

            for (g in terms(steps)) {
                if (broken) break

                // 先把这一项里每个数字读出来；有一个没输完就先不显示这一项
                val parsed = ArrayList<BigDecimal?>(g.size)
                var unfinishedIdx = -1
                var formatError = false
                for (idx in g) {
                    val raw = steps[idx].number.let { if (it.endsWith(".")) it.dropLast(1) else it }
                    if (raw.isBlank() || raw == "." || raw == "-") {
                        unfinishedIdx = idx
                        break
                    }
                    val v = try {
                        BigDecimal(raw)
                    } catch (e: NumberFormatException) {
                        formatError = true
                        break
                    }
                    parsed.add(v)
                }
                if (unfinishedIdx >= 0) {
                    // 末尾那一步还没输完：由「输入数字」占位行负责，这里先不出行。
                    // 中间夹着空数字（编辑时删空了）：不能整行消失让人没法改回来，
                    // 把空的那格显示成「?」并标错，留着还能点开继续改
                    if (unfinishedIdx != steps.lastIndex) {
                        val pieces = g.map { RowPiece(it, steps[it].number.ifBlank { "?" }) }
                        val ops = g.mapIndexed { k, idx -> if (k == 0) null else steps[idx].op }
                        rows.add(DisplayRow(pieces, ops, null, "请输入完整的数字"))
                    }
                    break
                }
                if (formatError) {
                    rows.add(DisplayRow(emptyList(), emptyList(), null, "数字格式错误"))
                    break
                }

                // 算这一项自己的值（组内连乘连除）
                var termValue: BigDecimal = parsed[0]!!
                var termError: String? = null
                for (k in 1 until g.size) {
                    val op = steps[g[k]].op
                    val n = parsed[k]!!
                    if (op == null) { termError = "运算符缺失"; break }
                    if (op == Op.DIV && n.compareTo(ZERO) == 0) { termError = "除数不能为零"; break }
                    val next = if (op == Op.TIMES) termValue.multiply(n)
                    else termValue.divide(n, DIV_SCALE, RoundingMode.HALF_UP).stripTrailingZeros()
                    if (intDigits(next) > MAX_INT_DIGITS) {
                        termError = "结果超过 $MAX_INT_DIGITS 位，请分步计算"
                        break
                    }
                    termValue = next
                }

                val isProduct = g.size > 1

                // 乘除项：先单独占一行（左边是原始数字，能点）
                if (isProduct) {
                    val pieces = g.map { RowPiece(it, steps[it].number) }
                    val ops = g.mapIndexed { k, idx -> if (k == 0) null else steps[idx].op }
                    if (termError != null) {
                        rows.add(DisplayRow(pieces, ops, null, termError))
                        break
                    }
                    rows.add(DisplayRow(pieces, ops, termValue))
                }

                if (acc == null) {
                    // 这一项就是全算式的开头，先记着，等下一项再合并成一行
                    acc = termValue
                    accIdx = if (isProduct) null else g[0]
                    continue
                }

                // 与前面的合计合并成一行
                val firstOp = if (g[0] == 0) Op.PLUS else steps[g[0]].op
                if (firstOp == null) {
                    rows.add(DisplayRow(emptyList(), emptyList(), null, "运算符缺失"))
                    break
                }
                val negative = firstOp == Op.MINUS
                val base = acc ?: ZERO
                val merged = base.add(if (negative) termValue.negate() else termValue)
                if (intDigits(merged) > MAX_INT_DIGITS) {
                    rows.add(DisplayRow(emptyList(), emptyList(), null, "结果超过 $MAX_INT_DIGITS 位，请分步计算"))
                    break
                }
                val accText = accIdx?.let { steps[it].number } ?: fmt(acc)
                val termText = if (isProduct) fmt(termValue) else steps[g[0]].number
                rows.add(
                    DisplayRow(
                        listOf(RowPiece(accIdx, accText), RowPiece(if (isProduct) null else g[0], termText)),
                        listOf(null, firstOp),
                        merged
                    )
                )
                acc = merged
                accIdx = null
            }
            return rows
        }

        /** 整数部分的位数，用于判断结果是否过长 */
        private fun intDigits(value: BigDecimal): Int {
            val plain = value.abs().toPlainString()
            return plain.substringBefore('.').trimStart('0').length
        }

        /**
         * 把输入中间态规范成干净的数字文本：`5.` → `5`，`-.5` → `-0.5`，`.5` → `0.5`。
         * 历史记录保存前用它，这样「5. + 3」存成「5 + 3」，详情能正常拆步；
         * 负数续算、删到一半留下的半成品也一并整理掉。
         */
        fun cleanNumber(text: String): String {
            var s = text.trim()
            if (s.startsWith("-.")) s = "-0" + s.substring(1)
            else if (s.startsWith(".")) s = "0$s"
            if (s.endsWith(".")) s = s.dropLast(1)
            return s
        }

        /**
         * 显示用：小数最多 [DISPLAY_SCALE] 位，去掉末尾多余的零。
         * 只对小数位舍入，整数部分原样输出，不会改动数值大小。
         *
         * 特意处理「非零却舍成 0」：0.000001×0.000005 = 5e-12，10 位小数会被舍成 0，
         * 那就等于把答案显示成 0，是实打实的错。这种情况把小数位放宽，
         * 直到能看见第一个有效数字（最多 [MAX_SHOW_SCALE] 位）。
         */
        fun fmt(value: BigDecimal?): String {
            if (value == null) return "—"
            var scale = DISPLAY_SCALE
            var scaled = value.setScale(scale, RoundingMode.HALF_UP)
            while (scaled.signum() == 0 && value.signum() != 0 && scale < MAX_SHOW_SCALE) {
                scale = minOf(scale + 4, MAX_SHOW_SCALE)
                scaled = value.setScale(scale, RoundingMode.HALF_UP)
            }
            scaled = scaled.stripTrailingZeros()
            if (scaled.signum() == 0) return "0"
            val text = scaled.toPlainString()
            return if (text == "-0") "0" else text
        }

        /**
         * 内部衔接用：不做任何舍入的精确值，用于把「上一步结果」变成下一步的起始数。
         * 若用 fmt 会被截到 10 位小数，接着算就会攒出误差。
         */
        fun plain(value: BigDecimal?): String {
            if (value == null) return "0"
            val stripped = value.stripTrailingZeros()
            return if (stripped.signum() == 0) "0" else stripped.toPlainString()
        }

        /**
         * 「还没输数字」那行占位左边该写什么。
         *
         * 加减：写前面已经合并好的合计（3+3 再按 + → 显示「6 + 输入数字」）。
         * 乘除：写当前这一项自己的值，不能写合计——3+3 再按 ×，
         *      算式其实是 3 + 3×?，左边必须是那个 3，写成 6 就变成 6×? 了。
         */
        fun pendingBase(steps: List<Step>): BigDecimal? {
            val stop = steps.indexOfLast { it.number.isNotBlank() }
            if (stop < 0) return null
            val group = terms(steps.subList(0, stop + 1)).lastOrNull() ?: return null
            var value: BigDecimal? = null
            for (idx in group) {
                val raw = steps[idx].number.let { if (it.endsWith(".")) it.dropLast(1) else it }
                val n = try {
                    BigDecimal(raw)
                } catch (e: NumberFormatException) {
                    return null
                }
                val prev = value
                value = if (prev == null) n else when (steps[idx].op) {
                    Op.TIMES -> prev.multiply(n)
                    Op.DIV -> if (n.compareTo(ZERO) == 0) return null
                    else prev.divide(n, DIV_SCALE, RoundingMode.HALF_UP).stripTrailingZeros()
                    else -> n
                }
            }
            return value
        }

        fun expression(steps: List<Step>): String = buildString {
            steps.forEachIndexed { index, step ->
                if (index > 0) append(" ").append(step.op?.symbol ?: "+").append(" ")
                append(step.number.ifBlank { "?" })
            }
        }

        /**
         * [expression] 的反操作：把「3 + 3 + 2 × 5」读回每一步。
         * 历史记录只存了这串式子，详情要按步摊开就得先拼回去；
         * 式子格式坏掉（读不出数字/运算符）时返回空列表，界面退化成「式子 = 结果」一行。
         */
        fun parseExpression(expr: String): List<Step> {
            val tokens = expr.split(' ').filter { it.isNotBlank() }
            if (tokens.isEmpty()) return emptyList()
            val out = mutableListOf<Step>()
            for (i in tokens.indices step 2) {
                val number = tokens[i]
                // 兼容旧记录：`5.`（尾点）和 `-.5` / `.5` 也算合法数字
                if (!number.matches(Regex("-?(?:\\d+(?:\\.\\d*)?|\\.\\d+)"))) return emptyList()
                val op = if (i == 0) null else Op.fromSymbol(tokens.getOrNull(i - 1) ?: "")
                if (i > 0 && op == null) return emptyList()
                out.add(Step(op, cleanNumber(number)))
            }
            return out
        }
    }
}
