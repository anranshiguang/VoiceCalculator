import com.example.voicecalculator.CalcEngine
import com.example.voicecalculator.Op
import com.example.voicecalculator.Step
import com.example.voicecalculator.ZhNumber
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import kotlin.random.Random

/**
 * 计算正确性验证（纯 JVM，直接编译 app 里真实的 CalcEngine.kt / ZhNumber.kt）。
 *
 * 参照实现用 BigInteger 分数（精确有理数），与生产代码的 BigDecimal 路线完全不同，
 * 是真正的「互相印证」，不是自己跟自己对答案。
 *
 * 核心判定（日常计算最重要的一条）：
 *   引擎要么给出**正确四舍五入**的结果，要么明确报错；
 *   绝不允许显示一个错的数字。
 *
 * 随机分母以日常金额（0~99 万，最多 2 位小数）和数量（整数）为主，2~8 步；
 * 另用少量极端值做「不许出错」检查：超长就报错，报错也算合格。
 */
private class Q(val n: BigInteger, val d: BigInteger) {
    companion object {
        val ONE = BigInteger.ONE
        val ZERO = Q(BigInteger.ZERO, ONE)
        fun of(text: String): Q {
            val neg = text.startsWith("-")
            val t = text.trimStart('-')
            val dot = t.indexOf('.')
            return if (dot < 0) Q(if (neg) BigInteger(t).negate() else BigInteger(t), ONE) else {
                val intPart = t.substring(0, dot).ifEmpty { "0" }
                val dec = t.substring(dot + 1)
                val num = BigInteger(intPart + dec)
                val den = BigInteger.TEN.pow(dec.length)
                if (neg) Q(num.negate(), den) else Q(num, den)
            }
        }
    }

    private fun norm(): Q {
        var num = n
        var den = d
        if (den.signum() < 0) { num = num.negate(); den = den.negate() }
        val g = num.gcd(den)
        return if (g > ONE) Q(num / g, den / g) else Q(num, den)
    }

    fun add(o: Q) = Q(n * o.d + o.n * d, d * o.d).norm()
    fun sub(o: Q) = Q(n * o.d - o.n * d, d * o.d).norm()
    fun mul(o: Q) = Q(n * o.n, d * o.d).norm()
    fun div(o: Q) = Q(n * o.d, d * o.n).norm()
    fun toBigDecimal(scale: Int) = BigDecimal(n).divide(BigDecimal(d), scale, RoundingMode.HALF_UP)
    fun intDigits(): Int {
        val whole = BigDecimal(n).divide(BigDecimal(d), 0, RoundingMode.DOWN).abs().toBigInteger()
        return whole.toString().trimStart('0').length
    }
}

private var failures = 0
private var checks = 0
private var valuedCount = 0
private var erroredCount = 0
private val failSamples = mutableListOf<String>()

private fun fail(msg: String) {
    failures++
    if (failSamples.size < 25) failSamples.add(msg)
}

private fun buildSteps(expr: String): List<Step> {
    val tokens = expr.trim().split(Regex("\\s+"))
    val steps = mutableListOf<Step>()
    var pendingOp: Op? = null
    for (t in tokens) {
        val op = when (t) {
            "+" -> Op.PLUS
            "-", "\u2212" -> Op.MINUS
            "×", "*" -> Op.TIMES
            "÷", "/" -> Op.DIV
            else -> null
        }
        if (op != null) pendingOp = op else { steps.add(Step(pendingOp, t)); pendingOp = null }
    }
    return steps
}

/**
 * 精确求值：返回 (终值, 出错原因, 每一步之后的精确值)
 *
 * 必须和引擎一样按「先乘除后加减」算：加减开新项、乘除并进当前项。
 * running[i] 是「前 i+1 个数按先乘除后加减算出来的值」，混合算式的中间值和
 * 引擎的逐步结果一一对应（比如 3 + 3×6 在第 2 步是 21，不是 6+6）。
 */
private fun exact(steps: List<Step>): Triple<Q?, String?, List<Q>> {
    var done: Q = Q.ZERO        // 已经结掉的各项合计
    var term: Q? = null         // 当前这一项（连乘连除）
    var sign = 1                // 当前这一项前面的正负号
    val running = mutableListOf<Q>()
    for ((i, s) in steps.withIndex()) {
        if (s.number.isBlank()) return Triple(null, "空输入", running)
        val v = Q.of(s.number)
        if (i == 0) {
            term = v
            sign = 1
            running.add(v)
            continue
        }
        val t = term ?: return Triple(null, "前面出错", running)
        when (s.op) {
            Op.TIMES -> term = t.mul(v)
            Op.DIV -> {
                if (v.n.signum() == 0) return Triple(null, "除数不能为零", running)
                term = t.div(v)
            }
            Op.PLUS, Op.MINUS -> {
                // 加减：结掉当前项，开新的一项
                done = if (sign > 0) done.add(t) else done.sub(t)
                sign = if (s.op == Op.MINUS) -1 else 1
                term = v
            }
            null -> return Triple(null, "运算符缺失", running)
        }
        val t2 = term
        running.add(if (sign > 0) done.add(t2) else done.sub(t2))
    }
    val t = term ?: return Triple(null, "空输入", running)
    return Triple(if (sign > 0) done.add(t) else done.sub(t), null, running)
}

private fun decimalPlaces(text: String): Int {
    val dot = text.indexOf('.')
    return if (dot < 0) 0 else text.length - dot - 1
}

/** 显示值必须等于「精确值按同样小数位四舍五入」的结果 */
private fun displayMatches(shown: String, exactValue: Q): Boolean {
    val dp = decimalPlaces(shown)
    val rounded = exactValue.toBigDecimal(dp)
    val shownDec = BigDecimal(shown)
    if (shownDec.compareTo(rounded) == 0) return true
    // 精确值正好落在 0.5 边界上时，容许差一个最小单位
    val ulp = BigDecimal.ONE.movePointLeft(dp)
    return shownDec.subtract(rounded).abs().compareTo(ulp) == 0 &&
        exactValue.toBigDecimal(dp + 15).subtract(rounded).abs().compareTo(ulp.divide(BigDecimal(2))) < 0
}

/**
 * 核心断言：算式要么算对，要么明确报错。
 * @param strictOverflow true 时按引擎规则（中间结果超 16 位必须报错）
 */
private fun verifyExpr(expr: String, strictOverflow: Boolean = false): Boolean {
    checks++
    val steps = buildSteps(expr)
    val results = CalcEngine.recalc(steps)
    val (exp, err, running) = exact(steps)
    val engineErr = results.firstOrNull { it.error != null }?.error
    val engineFinal = results.lastOrNull { it.value != null }?.value
    if (engineErr != null) erroredCount++

    if (err != null) {
        if (engineErr == null) {
            fail("$expr：参照判定「$err」，引擎却给出结果 ${CalcEngine.fmt(engineFinal)}")
            return false
        }
        return true
    }
    val e = exp!!

    // 中间结果超过 16 位时引擎必须报错（不允许悄悄截断）
    val overflowStep = running.indexOfFirst { it.intDigits() > 16 }
    if (overflowStep >= 0) {
        if (strictOverflow && engineErr == null) {
            fail("$expr：第 ${overflowStep + 1} 步结果超 16 位，引擎没有报错")
            return false
        }
        return true
    }

    if (engineErr != null || engineFinal == null) {
        fail("$expr：期望 ${CalcEngine.fmt(e.toBigDecimal(10))}，引擎却报错「$engineErr」")
        return false
    }

    val shown = CalcEngine.fmt(engineFinal)
    valuedCount++
    if (shown == "0" && e.n.signum() != 0) {
        fail("$expr：非零却显示成 0（精确 ${e.toBigDecimal(24)}）")
        return false
    }
    if (!displayMatches(shown, e)) {
        fail("$expr：显示 $shown，正确应为 ${e.toBigDecimal(maxOf(decimalPlaces(shown), 10))}")
        return false
    }

    // 界面上的拆行结果必须和引擎最终值完全一致，并且每个输入的数字都要出现在某一行里
    val rows = CalcEngine.displayRows(steps)
    val rowFinal = rows.lastOrNull { it.value != null }?.value
    if (rowFinal == null || rowFinal.compareTo(engineFinal) != 0) {
        fail("$expr：拆行后最后一行 ${CalcEngine.fmt(rowFinal)}，与结果 ${CalcEngine.fmt(engineFinal)} 不一致")
        return false
    }
    val covered = rows.flatMap { row -> row.pieces.mapNotNull { it.stepIndex } }.sorted()
    val expectedIdx = steps.indices.filter { steps[it].number.isNotBlank() }
    if (covered != expectedIdx) {
        fail("$expr：拆行后数字覆盖 ${covered}，应为 ${expectedIdx}")
        return false
    }
    // 每一行自己的值也要对：用行里显示的数字和运算符重算一遍，按显示精度比对
    for (row in rows) {
        val v = row.value ?: continue
        if (row.pieces.size < 2) continue
        var accQ = Q.of(row.pieces[0].text)
        var ok = true
        for (k in 1 until row.pieces.size) {
            val op = row.ops[k]
            val b = Q.of(row.pieces[k].text)
            accQ = when (op) {
                Op.PLUS -> accQ.add(b)
                Op.MINUS -> accQ.sub(b)
                Op.TIMES -> accQ.mul(b)
                Op.DIV -> if (b.n.signum() == 0) { ok = false; accQ } else accQ.div(b)
                null -> { ok = false; accQ }
            }
            if (!ok) break
        }
        if (!ok) continue
        // 行里显示的是已舍入的两位数，小数位可能很多（极小的值会放宽到 20 多位），
        // 所以按该行实际显示的小数位来比对，误差只容许最后一位
        val shown = CalcEngine.fmt(v)
        val wantText = CalcEngine.fmt(accQ.toBigDecimal(maxOf(decimalPlaces(shown), 10)))
        if (shown != wantText) {
            val diff = BigDecimal(shown).subtract(BigDecimal(wantText)).abs()
            val ulp = BigDecimal.ONE.movePointLeft(decimalPlaces(shown))
            if (diff.compareTo(ulp) > 0) {
                fail("$expr：行「${row.pieces.joinToString(" ") { it.text }}」显示 $shown，重算应为 $wantText")
                return false
            }
        }
    }
    return true
}

private fun expectDisplay(expr: String, expected: String) {
    checks++
    val shown = CalcEngine.fmt(CalcEngine.recalc(buildSteps(expr)).lastOrNull { it.value != null }?.value)
    if (shown != expected) fail("$expr 期望显示 $expected，实际 $shown")
}

private fun expectError(expr: String, keyword: String? = null) {
    checks++
    val results = CalcEngine.recalc(buildSteps(expr))
    val err = results.firstOrNull { it.error != null }?.error
    if (err == null) fail("$expr 应该报错，却没有报错（显示 ${CalcEngine.fmt(results.lastOrNull { it.value != null }?.value)}）")
    else if (keyword != null && !err.contains(keyword)) fail("$expr 错误信息不含「$keyword」：$err")
}

private fun expectZh(num: String, expected: String) {
    checks++
    val got = ZhNumber.spoken(num)
    if (got != expected) fail("读法 $num 期望「$expected」，实际「$got」")
}

/** 日常金额：0 ~ 999999.99，最多两位小数 */
private fun money(rnd: Random): String {
    val cents = rnd.nextInt(0, 100_000_00)
    return BigDecimal(cents).movePointLeft(2).stripTrailingZeros().toPlainString()
}

/** 日常数量：1 ~ 999 的整数 */
private fun qty(rnd: Random): String = rnd.nextInt(1, 1000).toString()

private fun exprOf(steps: List<Step>): String = buildString {
    steps.forEachIndexed { i, s ->
        if (i > 0) append(' ').append(s.op!!.symbol).append(' ')
        append(s.number)
    }
}

fun main() {
    println("== 1. 日常手工用例 ==")
    expectDisplay("2 + 3", "5")
    expectDisplay("0.1 + 0.2", "0.3")
    expectDisplay("0.3 - 0.1", "0.2")
    expectDisplay("19.9 + 0.1", "20")
    expectDisplay("100 - 99.99", "0.01")
    expectDisplay("3 × 19.9", "59.7")
    expectDisplay("12.5 × 8", "100")
    expectDisplay("1.1 × 1.1", "1.21")
    expectDisplay("2.35 × 3", "7.05")
    expectDisplay("1234.56 + 7890.12", "9124.68")
    expectDisplay("500 - 125.5", "374.5")
    expectDisplay("100 ÷ 8", "12.5")
    expectDisplay("1000 ÷ 3", "333.3333333333")
    expectDisplay("45.67 ÷ 2", "22.835")
    expectDisplay("0.01 × 0.02", "0.0002")
    expectDisplay("99 × 99", "9801")
    expectDisplay("1 ÷ 3", "0.3333333333")
    expectDisplay("2 ÷ 3", "0.6666666667")
    expectDisplay("1 ÷ 3 × 3", "1")
    expectDisplay("2 ÷ 7 × 7", "2")
    expectDisplay("3 - 5", "-2")
    expectDisplay("100 - 100", "0")
    expectDisplay("0 × 12345", "0")
    expectDisplay("5.", "5")
    expectDisplay("5. + 3", "8")
    expectError("1 ÷ 0", "除数")
    expectError("5 ÷ 0 + 3", "除数")
    expectError("9999999999999999 + 1", "超过")

    println("== 2. 断链：出错后不得拿旧结果接着算 ==")
    run {
        checks++
        val r = CalcEngine.recalc(buildSteps("10 ÷ 0 + 5"))
        if (r.last().value != null) fail("10÷0+5 最后一步仍有值 ${CalcEngine.fmt(r.last().value)}")
        if (r.none { it.error != null }) fail("10÷0+5 没有报错")
    }

    println("== 3. 50 步连加不攒误差 ==")
    run {
        checks++
        val steps = mutableListOf(Step(null, "0"))
        repeat(50) { steps.add(Step(Op.PLUS, "0.01")) }
        val shown = CalcEngine.fmt(CalcEngine.recalc(steps).last().value)
        if (shown != "0.5") fail("0.01 连加 50 次显示 $shown，应为 0.5")

        checks++
        val s2 = mutableListOf(Step(null, "0.1"))
        repeat(9) { s2.add(Step(Op.PLUS, "0.1")) }
        val shown2 = CalcEngine.fmt(CalcEngine.recalc(s2).last().value)
        if (shown2 != "1") fail("0.1 连加 10 次显示 $shown2，应为 1")
    }

    println("== 4. 数字读法（含大数、小数） ==")
    expectZh("0", "零")
    expectZh("12", "十二")
    expectZh("112", "一百一十二")
    expectZh("10001", "一万零一")
    expectZh("100010000", "一亿零一万")
    expectZh("100100000", "一亿零一十万")
    expectZh("-8", "负八")
    expectZh("0.5", "零点五")
    expectZh("-3.25", "负三点二五")
    expectZh("0.3333333333", "零点三三三三三三三三三三")
    expectZh("9999999999999999", "九千九百九十九万亿九千九百九十九亿九千九百九十九万九千九百九十九")
    expectZh("-", "-")

    println("== 4b. 边界：空数字 / 尾点 / 历史解析往返 / 负数续算 ==")
    run {
        fun errOf(steps: List<Step>) = CalcEngine.recalc(steps).firstOrNull { it.error != null }?.error
        fun lastVal(steps: List<Step>) = CalcEngine.recalc(steps).lastOrNull { it.value != null }?.value

        // 中间夹着空数字（编辑时把某个数删空）：必须报错，绝不能跳过接着算出假答案
        checks++
        val mid = listOf(Step(null, "3"), Step(Op.PLUS, ""), Step(Op.TIMES, "5"))
        if (errOf(mid) == null) {
            fail("3 + (空) × 5 应报错，却给出 ${CalcEngine.fmt(lastVal(mid))}")
        } else {
            // 出错那一步之后不得再有任何值（前面已算好的 3 可以留着）
            val rs = CalcEngine.recalc(mid)
            val at = rs.indexOfFirst { it.error != null }
            if (rs.drop(at + 1).any { it.value != null }) {
                fail("3 + (空) × 5 报错后后面仍带值")
            }
        }
        checks++
        val midRows = CalcEngine.displayRows(mid)
        val lastMid = midRows.lastOrNull()
        if (lastMid == null || lastMid.error == null ||
            lastMid.pieces.none { it.text == "?" } || lastMid.pieces.none { it.stepIndex == 1 }
        ) {
            fail("3 + (空) × 5 拆行应保留一格「?」可点、并标错，实际 $lastMid")
        }
        checks++
        val lead = listOf(Step(null, ""), Step(Op.PLUS, "5"))
        if (errOf(lead) == null) fail("(空) + 5 应报错，却给出 ${CalcEngine.fmt(lastVal(lead))}")

        // 尾部空步（刚按运算符还没输数字）仍可容忍：返回已有结果、不报错；
        // 界面按等号时会把尾部空步裁掉存，不会留下「?」
        checks++
        val tail = listOf(Step(null, "3"), Step(Op.PLUS, "2"), Step(Op.TIMES, ""))
        if (errOf(tail) != null) fail("3 + 2 × (尾空) 不该报错：${errOf(tail)}")
        if (CalcEngine.fmt(lastVal(tail)) != "5") fail("3 + 2 × (尾空) 结果应为 5，实际 ${CalcEngine.fmt(lastVal(tail))}")
        checks++
        val tailCleaned = tail.dropLastWhile { it.number.isBlank() }
        if (CalcEngine.expression(tailCleaned) != "3 + 2") {
            fail("裁掉尾空后表达式应为「3 + 2」，实际「${CalcEngine.expression(tailCleaned)}」")
        }

        // 数字规范化 + 历史解析往返：尾点 5.、-.5、.5 都要能读回，详情才能拆步
        for ((raw, want) in listOf("5." to "5", "-.5" to "-0.5", ".5" to "0.5", "0." to "0", "-2" to "-2", "12.30" to "12.30")) {
            checks++
            val got = CalcEngine.cleanNumber(raw)
            if (got != want) fail("cleanNumber($raw) = $got，应为 $want")
        }
        checks++
        val oldRec = CalcEngine.parseExpression("5. + 3")
        if (oldRec.size != 2 || oldRec[0].number != "5" || oldRec[1].number != "3") {
            fail("旧记录「5. + 3」解析失败：${oldRec.map { it.number }}")
        }
        checks++
        val negRec = CalcEngine.parseExpression("-.5 + 1")
        if (negRec.size != 2 || negRec[0].number != "-0.5") fail("「-.5 + 1」解析失败")
        checks++
        val dirty = CalcEngine.parseExpression("3 + 2 + ?")
        if (dirty.isNotEmpty()) fail("带 ? 的脏式子不该解析出步骤")
        // 正常记录解析后每一步与保存前一致
        val rnd0 = Random(99)
        repeat(2000) {
            checks++
            val n = rnd0.nextInt(2, 7)
            val src = mutableListOf<Step>()
            for (i in 0 until n) {
                val num = if (i == 0) money(rnd0).let { if (rnd0.nextBoolean()) "$it." else it }
                else qty(rnd0).toString()
                val op = if (i == 0) null else listOf(Op.PLUS, Op.MINUS, Op.TIMES, Op.DIV)[rnd0.nextInt(0, 4)]
                src.add(Step(op, num))
            }
            val cleaned = src.map { Step(it.op, CalcEngine.cleanNumber(it.number)) }
            val back = CalcEngine.parseExpression(CalcEngine.expression(cleaned))
            if (back != cleaned) fail("解析往返不一致：${CalcEngine.expression(cleaned)} -> ${back.map { it.op?.symbol to it.number }}")
        }

        // 负结果续算（按运算符接着算第一步会写入 "-2"）与小数续算精度
        checks++
        val minusTwo = lastVal(buildSteps("3 - 5"))!!
        val cont = listOf(Step(null, CalcEngine.plain(minusTwo)), Step(Op.PLUS, "3"))
        if (CalcEngine.fmt(lastVal(cont)) != "1") fail("3-5 续算 +3 应为 1，实际 ${CalcEngine.fmt(lastVal(cont))}")
        checks++
        val third = lastVal(buildSteps("1 ÷ 3"))!!
        val again = listOf(Step(null, CalcEngine.plain(third)), Step(Op.TIMES, "3"))
        if (CalcEngine.fmt(lastVal(again)) != "1") fail("1÷3 续算 ×3 应为 1，实际 ${CalcEngine.fmt(lastVal(again))}")

        // 随机续算：上一条结果经 plain 变成下一条首数，再随机续几项，仍不能出错
        val rnd1 = Random(4321)
        var contOk = 0
        repeat(3000) {
            val n = rnd1.nextInt(2, 6)
            val first = mutableListOf<Step>()
            for (i in 0 until n) {
                val s = if (rnd1.nextInt(100) < 70) money(rnd1) else qty(rnd1)
                val op = if (i == 0) null else listOf(Op.PLUS, Op.MINUS, Op.TIMES, Op.DIV)[rnd1.nextInt(0, 4)]
                first.add(Step(op, s))
            }
            val firstRes = CalcEngine.recalc(first)
            if (firstRes.any { it.error != null }) return@repeat
            val base = firstRes.lastOrNull { it.value != null }?.value ?: return@repeat
            val next = mutableListOf(Step(null, CalcEngine.plain(base)))
            val m = rnd1.nextInt(1, 4)
            for (i in 0 until m) {
                next.add(Step(listOf(Op.PLUS, Op.MINUS, Op.TIMES, Op.DIV)[rnd1.nextInt(0, 4)], if (rnd1.nextBoolean()) money(rnd1) else qty(rnd1)))
            }
            if (verifyExpr(exprOf(next), strictOverflow = true)) contOk++
        }
        println("  续算随机用例：3000 条，通过 $contOk 条")
    }

    println("== 5. 日常随机对拍（金额 / 数量，2~8 步） ==")
    var daily = 0
    var dailyOk = 0
    run {
        val rnd = Random(20261130)
        repeat(40000) {
            val steps = mutableListOf<Step>()
            val n = rnd.nextInt(2, 9)
            for (i in 0 until n) {
                var s = if (rnd.nextInt(100) < 70) money(rnd) else qty(rnd)
                if (rnd.nextInt(100) < 3) s = "0"
                val op = if (i == 0) null else listOf(Op.PLUS, Op.MINUS, Op.TIMES, Op.DIV)[rnd.nextInt(0, 4)]
                steps.add(Step(op, s))
            }
            daily++
            if (verifyExpr(exprOf(steps), strictOverflow = true)) dailyOk++
        }
    }
    println("  日常用例：$daily 条，通过 $dailyOk 条（其中真正算出结果 $valuedCount 条，明确报错 $erroredCount 条）")

    println("== 6. 极端值随机对拍（只要不显示错数就算合格） ==")
    var wild = 0
    var wildOk = 0
    run {
        val rnd = Random(777)
        repeat(20000) {
            val steps = mutableListOf<Step>()
            val n = rnd.nextInt(2, 7)
            for (i in 0 until n) {
                val intLen = rnd.nextInt(1, 10)
                val decLen = if (rnd.nextInt(100) < 50) rnd.nextInt(0, 7) else 0
                var s = buildString {
                    for (k in 0 until intLen) append(rnd.nextInt(0, 10))
                    if (decLen > 0) { append('.'); for (k in 0 until decLen) append(rnd.nextInt(0, 10)) }
                }
                if (s.none { it in '1'..'9' }) s = "7"
                val op = if (i == 0) null else listOf(Op.PLUS, Op.MINUS, Op.TIMES, Op.DIV)[rnd.nextInt(0, 4)]
                steps.add(Step(op, s))
            }
            wild++
            if (verifyExpr(exprOf(steps), strictOverflow = false)) wildOk++
        }
    }
    println("  极端用例：$wild 条，通过 $wildOk 条")

    println("== 7. 显示与取数一致性 ==")
    run {
        val rnd = Random(2026)
        repeat(20000) {
            checks++
            val v = BigDecimal(rnd.nextLong(0, Long.MAX_VALUE))
                .divide(BigDecimal.TEN.pow(rnd.nextInt(0, 13)), 40, RoundingMode.HALF_UP)
            val shown = CalcEngine.fmt(v)
            if (!displayMatches(shown, Q(v.unscaledValue(), BigInteger.TEN.pow(v.scale())))) {
                fail("fmt 舍入不正确：$v -> $shown")
            }
            if (CalcEngine.fmt(BigDecimal(CalcEngine.plain(v))) != shown) {
                fail("plain 后重新取数不一致：$v -> $shown / ${CalcEngine.fmt(BigDecimal(CalcEngine.plain(v)))}")
            }
        }
    }

    println()
    if (failSamples.isNotEmpty()) {
        println("失败样例（最多 25 条）：")
        failSamples.forEach { println("  [FAIL] $it") }
        println()
    }
    if (failures == 0) println("全部通过：$checks 项检查，0 个问题")
    else {
        println("发现 $failures 个问题（共 $checks 项检查）")
        throw IllegalStateException("计算验证未通过")
    }
}
