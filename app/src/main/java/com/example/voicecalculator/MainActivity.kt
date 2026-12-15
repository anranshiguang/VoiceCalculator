package com.example.voicecalculator

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    /** 一次计算最多 50 步。50 步大约 500 个视图，列表滑动依然很轻，再往上就没必要了 */
    private val MAX_STEPS = 50

    private lateinit var speech: SpeechManager
    private lateinit var history: HistoryStore

    private val steps = mutableListOf(Step(null, ""))
    private var results: List<CalcResult> = emptyList()
    private var editing: Int? = null
    private var settled = false
    private var scrollToBottom = false
    private var lastError: String? = null

    /** 当前正在编辑的那一行（用于判断点击是否落在编辑行内） */
    private var editingRowView: View? = null
    /** 键盘区域（点击键盘内视为继续编辑，不自动保存） */
    private var keypadView: View? = null
    /** 刚进入编辑，下一次渲染时让数字闪一下 */
    private var pulseOnRender = false
    /** 结果卡柔光层（叠在卡片上层的 Drawable，不改布局高度） */
    private var glowDrawable: android.graphics.drawable.Drawable? = null
    /** 上一次画出来多少条过程行：新多出一行时让它轻滑入，而不是突然蹦出来 */
    private var lastRowCount = 0

    /** 刚从「已结算」里撤回一条：删光最后一个字时不要把这行也删掉，留着继续输 */
    private var restoredFromSettled = false
    /** 进入编辑时置 true：下一次按数字直接整段替换，不用先删 */
    private var replaceOnType = false
    /** true 表示当前结果来自「修改某一步」，结果卡片标签显示「修改结果」 */
    private var resultEdited = false

    /** 进入编辑那一刻的现场指纹：退出编辑时比一下，就知道到底改了没有 */
    private var editStartSig = ""

    /** 店名：标题上显示的就是它，点标题可以改，改名之后下次打开还是新名字 */
    private var shopName = ""
    /** 标题临时切走，显示「祝你天天开心～」 */
    private var nameHidden = false
    /** 上一次点标题的时间，用来识别「5 秒内点两下＝改名」 */
    private var lastTitleTap = 0L
    /** 改数字时标题栏上的提示；为空就正常显示店名 */
    private var editHint = ""
    private lateinit var titleText: TextView

    /**
     * 已经结算完的那几条计算。按等号后不清空，整条过程留在上方可以往上滑回看，
     * 新的一条接着往下排，编号从 1 重新开始、换一种颜色。
     */
    private val settledSeries = mutableListOf<Series>()

    /** 刚结算完的那一条结果，用于「按运算符接着算」和重复按等号 */
    private var lastFinal: java.math.BigDecimal? = null

    /** 最多留几条历史（每条最多 50 步，留太多列表会太长） */
    private val maxSeries = 4

    private data class Series(
        val steps: List<Step>,
        val results: List<CalcResult>,
        val toneIndex: Int
    )

    /**
     * 回退用的现场快照：算式、是否已结算、上一条结果、编号颜色、上面留着的几条计算。
     * 每次按键之前先存一份，按「回退」就退回到上一次按键之前的状态。
     */
    private data class Snapshot(
        val steps: List<Step>,
        val settled: Boolean,
        val lastFinal: java.math.BigDecimal?,
        val calcSeq: Int,
        val series: List<Series>,
        val sig: String
    )

    /** 回退栈，最多留 10 步（误按归零也能退回来） */
    private val undoStack = ArrayDeque<Snapshot>()
    private val maxUndo = 10

    /** 当前是第几条计算，决定步骤编号用哪一色（1 绿、2 蓝、3 橙…循环） */
    private var calcSeq = 0

    /** 每条计算的编号配色，同一色代表同一条 */
    private val stepTones = intArrayOf(
        0xFF16A34A.toInt(), // 绿
        0xFF1769FF.toInt(), // 蓝
        0xFFF59E0B.toInt(), // 橙
        0xFF8B5CF6.toInt(), // 紫
        0xFFEC4899.toInt(), // 粉
        0xFF0891B2.toInt()  // 青
    )

    private lateinit var pageCalc: View
    private lateinit var pageHistory: View
    private lateinit var pageSettings: View
    private lateinit var stepsContainer: LinearLayout
    private lateinit var stepsScroll: ScrollView
    private lateinit var resultText: TextView
    private lateinit var resultLabel: TextView
    private lateinit var exprText: TextView
    private lateinit var btnRepeat: View
    private lateinit var historyContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        // 必须先定主题再建界面：布局里大量颜色引用的是主题属性
        setTheme(
            when (prefs.getString(KEY_THEME, THEME_DAY)) {
                THEME_NIGHT -> R.style.Theme_VoiceCalculator_Night
                THEME_EYE -> R.style.Theme_VoiceCalculator_Eye
                else -> R.style.Theme_VoiceCalculator
            }
        )
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        speech = SpeechManager(this)
        speech.onTtsChecked = { runOnUiThread { syncNaturalAvailability() } }
        speech.init()
        history = HistoryStore(this)

        pageCalc = findViewById(R.id.pageCalc)
        pageHistory = findViewById(R.id.pageHistory)
        pageSettings = findViewById(R.id.pageSettings)
        stepsContainer = findViewById(R.id.stepsContainer)
        stepsScroll = findViewById(R.id.stepsScroll)
        resultText = findViewById(R.id.resultText)
        resultLabel = findViewById(R.id.resultLabel)
        exprText = findViewById(R.id.exprText)
        btnRepeat = findViewById(R.id.btnRepeat)
        historyContainer = findViewById(R.id.historyContainer)
        keypadView = findViewById(R.id.keypad)

        titleText = findViewById(R.id.titleText)
        shopName = prefs.getString(KEY_SHOP_NAME, "")?.takeIf { it.isNotBlank() }
            ?: getString(R.string.title)
        setupTitle()

        setupKeys()
        setupNavigation()
        setupSettings()
        setupThemeOptions()
        applyThemeIcons()
        refreshSpeakerIcon()
        updateNavSelection(0)
        recomputeAndRender()
        refreshHistory()
        showVersion()
        // 末行要比其它行多出装饰带那一截高度，等键盘量完再算
        keypadView?.post { alignBottomRow() }
    }

    /** 给颜色加透明度，做按下变色的那层滤镜 */
    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    /** 从当前主题里取颜色：布局用的属性、代码里要用的颜色，来源是同一个 */
    private fun ac(attr: Int): Int {
        val tv = android.util.TypedValue()
        theme.resolveAttribute(attr, tv, true)
        return if (tv.resourceId != 0) resources.getColor(tv.resourceId) else tv.data
    }

    /** 设置页的三颗主题选项：图标 + 选中浅主色底，点一下立刻换，换完整页重建 */
    private fun setupThemeOptions() {
        val cur = prefs.getString(KEY_THEME, THEME_DAY)
        val icons = mapOf(
            R.id.themeDay to R.drawable.ic_theme_day,
            R.id.themeNight to R.drawable.ic_theme_night,
            R.id.themeEye to R.drawable.ic_theme_eye
        )
        listOf(
            R.id.themeDay to THEME_DAY,
            R.id.themeNight to THEME_NIGHT,
            R.id.themeEye to THEME_EYE
        ).forEach { (id, key) ->
            val v = findViewById<TextView>(id)
            val on = cur == key
            val tint = if (on) ac(R.attr.vcAccent) else ac(R.attr.vcTextSub)
            v.setBackgroundResource(if (on) R.drawable.bg_theme_on else R.drawable.bg_theme_off)
            v.setTextColor(tint)
            v.setCompoundDrawablesRelativeWithIntrinsicBounds(
                null, tintedDrawable(icons.getValue(id), tint), null, null
            )
            v.setOnClickListener {
                if (prefs.getString(KEY_THEME, THEME_DAY) == key) return@setOnClickListener
                prefs.edit().putString(KEY_THEME, key).apply()
                // 主题色是在 setTheme 那一刻定下来的，只能重建界面
                recreate()
            }
        }
    }

    /**
     * 末行高度 = 普通行高 + 装饰带高度：等于号因此比普通键高一截（面积大、好按），
     * 而 0 和 . 依旧和 1/2/3 一样高，不会被压缩。
     * 用权重表达这个比例，五行的基准行高就变成 (键盘高 - 装饰带高) / 5。
     */
    /**
     * 标题就是店名：点一下换成「祝你天天开心～」，5 秒内点两下可以改名。
     * 改数字的时候，标题临时让位给「正在修改第X步」提示——
     * 提示放顶部就不会像底部提示那样挡住键盘。
     */
    private fun setupTitle() {
        renderTitle()
        titleText.setOnClickListener {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastTitleTap in 1L..5000L) {
                lastTitleTap = 0L
                renameShop()
            } else {
                lastTitleTap = now
                nameHidden = !nameHidden
                renderTitle()
            }
        }
    }

    private fun renderTitle() {
        val text = when {
            editHint.isNotEmpty() -> editHint
            nameHidden -> "祝你天天开心～"
            else -> shopName
        }
        titleText.text = text
        titleText.setTextColor(
            when {
                editHint.isNotEmpty() -> ac(R.attr.vcAccent)
                nameHidden -> ac(R.attr.vcTextMute)
                else -> ac(R.attr.vcText)
            }
        )
        titleText.textSize = when {
            editHint.isNotEmpty() -> 15.5f
            nameHidden -> 18f
            else -> 20f
        }
        titleText.post { fitOneLine(titleText) }
    }

    /** 一行放不下就缩字号，宁可小一点，也不要换行或被「…」截断 */
    private fun fitOneLine(tv: TextView, minSp: Float = 10f) {
        tv.maxLines = 1
        val avail = (tv.width - tv.paddingStart - tv.paddingEnd)
            .takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels * 0.5f).toInt()
        val density = resources.displayMetrics.scaledDensity
        val paint = android.graphics.Paint(tv.paint)
        var sp = tv.textSize / density
        while (sp > minSp) {
            paint.textSize = sp * density
            if (paint.measureText(tv.text.toString()) <= avail) break
            sp -= 0.5f
        }
        tv.textSize = sp
    }

    /** 改名：输入框里改完，历史页/设置页的标题也跟着换（它们读的是同一个 shopName） */
    private fun renameShop() {
        val box = android.widget.EditText(this).apply {
            setText(shopName)
            setSelection(text.length)
            setSingleLine()
            textSize = 18f
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        AlertDialog.Builder(this)
            .setTitle("给店铺起个名字")
            .setView(box)
            .setPositiveButton("保存") { _, _ ->
                val v = box.text.toString().trim()
                if (v.isNotEmpty()) {
                    shopName = if (v.length > 16) v.substring(0, 16) else v
                    prefs.edit().putString(KEY_SHOP_NAME, shopName).apply()
                }
                nameHidden = false
                renderTitle()
            }
            .setNegativeButton("取消") { _, _ ->
                nameHidden = false
                renderTitle()
            }
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun alignBottomRow() {
        val keypad = keypadView ?: return
        val area = findViewById<View>(R.id.bottomArea)
        val block = findViewById<View>(R.id.ventBlock)
        val h = keypad.height.toFloat()
        val stripH = block.height.toFloat()
        if (h <= 0f || stripH <= 0f || stripH >= h) return
        val lp = area.layoutParams as LinearLayout.LayoutParams
        val target = 5f * h / (h - stripH) - 4f
        if (Math.abs(lp.weight - target) > 0.005f) {
            lp.weight = target
            area.layoutParams = lp
        }
    }

    /** 设置页底部显示真实版本号，避免改版本时忘记同步文案 */
    private fun showVersion() {
        val name = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: Exception) {
            ""
        }
        findViewById<TextView>(R.id.appVersion).text = "版本 $name"
    }

    private fun setupKeys() {
        val digits = mapOf(
            R.id.btn0 to "0", R.id.btn1 to "1", R.id.btn2 to "2",
            R.id.btn3 to "3", R.id.btn4 to "4", R.id.btn5 to "5",
            R.id.btn6 to "6", R.id.btn7 to "7", R.id.btn8 to "8",
            R.id.btn9 to "9", R.id.btnDot to "."
        )
        digits.forEach { (id, digit) ->
            findViewById<View>(id).setOnClickListener { onDigit(digit) }
        }

        val operators = mapOf(
            R.id.btnAdd to Op.PLUS,
            R.id.btnSub to Op.MINUS,
            R.id.btnMul to Op.TIMES,
            R.id.btnDiv to Op.DIV
        )
        operators.forEach { (id, op) ->
            findViewById<View>(id).setOnClickListener { onOperator(op) }
        }

        findViewById<View>(R.id.btnC).setOnClickListener { onClear() }
        findViewById<View>(R.id.btnBack).setOnClickListener { onBackspace() }
        findViewById<View>(R.id.btnUndo).setOnClickListener { onUndo() }
        findViewById<View>(R.id.btnEquals).setOnClickListener { onEquals() }
        findViewById<View>(R.id.btnRepeat).setOnClickListener { repeatResult() }
        findViewById<View>(R.id.btnTopIcon).setOnClickListener { repeatResult() }

        // 每个键按下都要有「震一下 + 缩一下」的反馈，才敢确定自己按到了
        listOf(
            R.id.btn0, R.id.btn1, R.id.btn2, R.id.btn3, R.id.btn4, R.id.btn5,
            R.id.btn6, R.id.btn7, R.id.btn8, R.id.btn9, R.id.btnDot,
            R.id.btnAdd, R.id.btnSub, R.id.btnMul, R.id.btnDiv,
            R.id.btnC, R.id.btnBack, R.id.btnUndo, R.id.btnEquals
        ).forEach { installKeyFeedback(findViewById(it)) }
    }

    // ---------------- 按键反馈：震动 + 按下动画 ----------------

    private val prefs by lazy { getSharedPreferences("voice_calc", Context.MODE_PRIVATE) }

    private companion object {
        /** 店名存在这里，改名后重开还是新名字；没存过就用 strings 里的默认值 */
        const val KEY_SHOP_NAME = "shop_name"

        /** 主题：白天是默认，和之前的样子一致 */
        const val KEY_THEME = "theme_name"
        const val THEME_DAY = "day"
        const val THEME_NIGHT = "night"
        const val THEME_EYE = "eye"

        /** 改数字时按到运算符/归零，就念这一句 */
        const val NEED_NUMBER = "请输入要修改的数字"

        /** 开源地址：软件里「关于」卡片和 README 用同一个，改仓库名时只改这里 */
        const val REPO_DISPLAY = "github.com/anranshiguang/VoiceCalculator"
        const val REPO_URL = "https://github.com/anranshiguang/VoiceCalculator"
    }

    /** 按键震动总开关，默认开 */
    private var hapticEnabled: Boolean
        get() = prefs.getBoolean("key_haptic", true)
        set(value) = prefs.edit().putBoolean("key_haptic", value).apply()

    /** 震动强度档位，默认「中下」 */
    private var hapticLevel: Int
        get() = prefs.getInt("key_haptic_level", 1)
        set(value) = prefs.edit().putInt("key_haptic_level", value).apply()

    /**
     * 五档强度：振幅和时长一起变。
     * 有些手机没有振幅控制（只有开关式马达），光调振幅听不出差别，
     * 所以每档同时给不同时长 —— 这样任何机器上「强」都比「很轻」明显更长更重。
     */
    private val hapticAmps = intArrayOf(90, 150, 205, 240, 255)
    private val hapticMs = longArrayOf(12, 18, 24, 32, 42)
    private val hapticNames = arrayOf("很轻", "中下", "中", "中上", "强")

    private fun vibrateKey() {
        if (!hapticEnabled) return
        val i = hapticLevel.coerceIn(0, hapticAmps.size - 1)
        val vib = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        if (vib == null || !vib.hasVibrator()) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = if (vib.hasAmplitudeControl()) {
                    VibrationEffect.createOneShot(hapticMs[i], hapticAmps[i])
                } else {
                    // 没有振幅控制：靠时长拉开差距
                    VibrationEffect.createOneShot(hapticMs[i] + i * 12L, VibrationEffect.DEFAULT_AMPLITUDE)
                }
                vib.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(hapticMs[i] + i * 12L)
            }
        } catch (e: Exception) {
            // 个别机器关掉了系统触感反馈，震动失败不能让按键失灵
        }
    }

    /**
     * 按键手感：按下时缩到 0.94 并轻微变暗，松手回弹。
     * 缩放不占布局空间，旁边的键不会跟着跳。
     */
    private fun installKeyFeedback(view: View) {
        val pressedTint = android.graphics.PorterDuffColorFilter(
            withAlpha(ac(R.attr.vcKeyText), 0x2E), android.graphics.PorterDuff.Mode.SRC_ATOP
        )
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    vibrateKey()
                    v.animate().scaleX(0.94f).scaleY(0.94f)
                        .setDuration(60).start()
                    // 按下的那块底色压暗一档，边界一眼可辨；松手立刻还原
                    v.background?.mutate()?.setColorFilter(pressedTint)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(110).start()
                    v.background?.mutate()?.clearColorFilter()
                }
            }
            false   // 交回给 OnClickListener，按键逻辑不变
        }
    }

    private fun setupNavigation() {
        // 底部三个功能区
        findViewById<View>(R.id.navCalc).setOnClickListener { showPage(0) }
        findViewById<View>(R.id.navHistory).setOnClickListener { showPage(1) }
        findViewById<View>(R.id.navSettings).setOnClickListener { showPage(2) }
        // 右上角圆形喇叭 = 语音播报总开关（关闭需二次确认）
        findViewById<View>(R.id.btnTopSpeaker).setOnClickListener { onTopSpeakerClick() }
        // 历史页/设置页左上角返回
    }

    /** 顶部喇叭：直接切换总开关，关闭前二次确认 */
    private fun onTopSpeakerClick() {
        if (!speech.enabled) {
            speech.enabled = true
            refreshSpeakerIcon()
            speech.tip("tip_on")
            toast("语音播报已开启")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("关闭语音播报")
            .setMessage("确定要关闭语音播报吗？关闭后按键和结果都不会朗读。")
            .setPositiveButton("确定关闭") { _, _ ->
                speech.enabled = false
                speech.stopSpeaking()
                refreshSpeakerIcon()
                syncMasterSwitch()
                toast("语音播报已关闭")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 矢量图标里写死的蓝色，放到夜间主题上会发暗、放到护眼主题上又和整体的绿调打架。
     * 所以喇叭这一类图标统一按主题的强调色自己染色：形状不变，颜色跟着主题走。
     */
    private fun tintedDrawable(id: Int, color: Int): android.graphics.drawable.Drawable? =
        resources.getDrawable(id, theme)?.mutate()?.apply {
            setTint(color)
            setTintMode(android.graphics.PorterDuff.Mode.SRC_IN)
        }

    /** 主题相关的图标染色（结果卡片上「播报」胶囊前面的小喇叭，跟卡片绿字同色） */
    private fun applyThemeIcons() {
        (btnRepeat as TextView).setCompoundDrawablesRelativeWithIntrinsicBounds(
            tintedDrawable(R.drawable.ic_speaker_blue, ac(R.attr.vcGreenLabel)), null, null, null
        )
        // 开源地址那一行：链条图标跟主色，箭头跟副字色
        findViewById<ImageView>(R.id.repoIcon)?.setColorFilter(ac(R.attr.vcAccent))
        findViewById<ImageView>(R.id.repoArrow)?.setColorFilter(ac(R.attr.vcTextMute))
    }

    /** 根据开关状态刷新右上角喇叭图标 */
    private fun refreshSpeakerIcon() {
        val on = speech.enabled
        findViewById<ImageView>(R.id.imgTopSpeaker).setImageDrawable(
            tintedDrawable(
                if (on) R.drawable.ic_speaker_blue else R.drawable.ic_speaker_off,
                if (on) ac(R.attr.vcAccent) else ac(R.attr.vcTextMute)
            )
        )
        findViewById<View>(R.id.btnTopSpeaker).alpha = if (on) 1f else 0.55f
    }

    /** 顶部喇叭改了状态后，同步设置页总开关外观 */
    private fun syncMasterSwitch() {
        val sw = findViewById<Switch>(R.id.switchMaster)
        if (sw.isChecked != speech.enabled) sw.isChecked = speech.enabled
    }

    private fun showPage(index: Int) {
        val pages = listOf(pageCalc, pageHistory, pageSettings)
        pages.forEachIndexed { i, p ->
            p.animate().cancel()
            if (i == index) {
                p.visibility = View.VISIBLE
                if (p.alpha < 1f) {
                    p.alpha = 0f
                    p.animate().alpha(1f).setDuration(170)
                        .setInterpolator(DecelerateInterpolator()).start()
                }
            } else {
                p.visibility = View.GONE
                p.alpha = 1f
            }
        }
        // 喇叭是计算页的开关，历史和设置页不显示，页面顶部更干净
        findViewById<View>(R.id.btnTopSpeaker).visibility =
            if (index == 0) View.VISIBLE else View.GONE
        updateNavSelection(index)
        if (index == 1) refreshHistory()
    }

    /** 底部导航：未选中无底无框，选中一格浅主色底 + 主色图标文字 */
    private fun updateNavSelection(index: Int) {
        val active = ac(R.attr.vcAccent)
        val inactive = ac(R.attr.vcTextSub)
        val medium = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        val regular = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
        val items = listOf(
            Triple(R.id.navCalc, R.id.navCalcIcon, R.id.navCalcText) to 0,
            Triple(R.id.navHistory, R.id.navHistoryIcon, R.id.navHistoryText) to 1,
            Triple(R.id.navSettings, R.id.navSettingsIcon, R.id.navSettingsText) to 2
        )
        for ((ids, i) in items) {
            val on = i == index
            val c = if (on) active else inactive
            findViewById<View>(ids.first).setBackgroundResource(
                if (on) R.drawable.bg_nav_selected else R.drawable.bg_nav_item
            )
            findViewById<ImageView>(ids.second).setColorFilter(c)
            findViewById<TextView>(ids.third).apply {
                setTextColor(c)
                // 用真实字重的 medium，不要 BOLD（中文在多数 ROM 上会被合成加粗，边缘发毛）
                setTypeface(if (on) medium else regular)
            }
        }
    }

    private fun setupSettings() {
        val masterSwitch = findViewById<Switch>(R.id.switchMaster)
        masterSwitch.isChecked = speech.enabled
        masterSwitch.setOnCheckedChangeListener { view, checked ->
            if (checked == speech.enabled) return@setOnCheckedChangeListener
            toggleSound(view as Switch)
        }

        val keySwitch = findViewById<Switch>(R.id.switchKey)
        val resultSwitch = findViewById<Switch>(R.id.switchResult)
        keySwitch.isChecked = speech.keyEnabled
        resultSwitch.isChecked = speech.resultEnabled
        keySwitch.setOnCheckedChangeListener { _, checked -> speech.keyEnabled = checked }
        resultSwitch.setOnCheckedChangeListener { _, checked -> speech.resultEnabled = checked }

        // 系统语音只作备用：默认关闭，用内置女声，所有提示同一个声音
        val naturalSwitch = findViewById<Switch>(R.id.switchNatural)
        naturalSwitch.isChecked = speech.naturalVoice
        naturalSwitch.setOnCheckedChangeListener { _, checked ->
            speech.naturalVoice = checked
            syncNaturalAvailability()
            if (checked) {
                speakPreview()
            }
        }
        syncNaturalAvailability()

        val hapticSwitch = findViewById<Switch>(R.id.switchHaptic)
        hapticSwitch.isChecked = hapticEnabled
        hapticSwitch.setOnCheckedChangeListener { _, checked ->
            hapticEnabled = checked
            updateHapticUi(hapticLevel)
            // 打开时立刻震一下，能直接感到当前档位
            if (checked) vibrateKey()
        }
        bindSpeedSeek()
        bindHapticSeek()

        findViewById<View>(R.id.btnTestVoice).setOnClickListener {
            speech.tip("tip_test")
        }
        findViewById<View>(R.id.btnResetDefaults).setOnClickListener { confirmResetDefaults() }
        findViewById<View>(R.id.btnGuide).setOnClickListener { showGuide() }

        // 关于卡片里的开源地址：点一下打开仓库，长按复制链接
        findViewById<View>(R.id.btnRepo).setOnClickListener { openRepo() }
        findViewById<View>(R.id.btnRepo).setOnLongClickListener {
            copyRepoLink()
            true
        }
    }

    /** 打开 GitHub 仓库：手机上有浏览器就跳过去，没有就提示地址 */
    private fun openRepo() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL)))
        } catch (e: Exception) {
            Toast.makeText(this, "打不开浏览器，请手动访问 $REPO_DISPLAY", Toast.LENGTH_LONG).show()
        }
    }

    /** 长按复制开源地址，方便发到电脑或发给朋友 */
    private fun copyRepoLink() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("开源地址", REPO_URL))
            Toast.makeText(this, "已复制开源地址", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------- 语速：5 档，带吸附和跨档轻震 ----------------

    /** 5 档语速。拖动只有 5 个落点，松手一定停在档位上，不会停在不三不四的速度 */
    private val speedStops = floatArrayOf(0.85f, 0.92f, 1.00f, 1.10f, 1.22f)
    private val speedNames = arrayOf("慢", "较慢", "正常", "较快", "快")

    private fun bindSpeedSeek() {
        val seek = findViewById<SeekBar>(R.id.seekSpeed)
        var idx = speedStops.indexOfFirst { Math.abs(it - speech.rate) < 0.05f }
        if (idx < 0) idx = 2
        seek.progress = idx
        updateSpeedUi(idx)
        var last = idx
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                updateSpeedUi(progress)
                // 每跨一档震一下，拖起来有「咔哒」的分段手感
                if (progress != last) {
                    last = progress
                    bar?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                }
            }

            override fun onStartTrackingTouch(bar: SeekBar?) {}

            override fun onStopTrackingTouch(bar: SeekBar?) {
                val p = (bar?.progress ?: 2).coerceIn(0, speedStops.size - 1)
                if (bar != null && bar.progress != p) bar.progress = p
                speech.rate = speedStops[p]
                updateSpeedUi(p)
            }
        })
    }

    // ---------------- 震动力度：5 档，带吸附 ----------------

    private fun bindHapticSeek() {
        val seek = findViewById<SeekBar>(R.id.seekHaptic)
        val idx = hapticLevel.coerceIn(0, hapticAmps.size - 1)
        seek.progress = idx
        updateHapticUi(idx)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                updateHapticUi(progress)
            }

            override fun onStartTrackingTouch(bar: SeekBar?) {}

            override fun onStopTrackingTouch(bar: SeekBar?) {
                val p = (bar?.progress ?: 1).coerceIn(0, hapticAmps.size - 1)
                if (bar != null && bar.progress != p) bar.progress = p
                hapticLevel = p
                updateHapticUi(p)
                // 松手马上试一下这一档的力度，不用回计算器再按
                vibrateKey()
            }
        })
    }

    private fun updateHapticUi(idx: Int) {
        val i = idx.coerceIn(0, hapticNames.size - 1)
        findViewById<TextView>(R.id.hapticLabel).text = hapticNames[i]
        // 关掉震动时把这条调淡，一眼看出当前不生效
        val alpha = if (hapticEnabled) 1f else 0.38f
        findViewById<View>(R.id.seekHaptic).alpha = alpha
        findViewById<View>(R.id.hapticLabel).alpha = alpha
    }

    private fun updateSpeedUi(progress: Int) {
        val p = progress.coerceIn(0, speedStops.size - 1)
        val dots = intArrayOf(
            R.id.speedDot0, R.id.speedDot1, R.id.speedDot2, R.id.speedDot3, R.id.speedDot4
        )
        val names = intArrayOf(
            R.id.speedName0, R.id.speedName1, R.id.speedName2, R.id.speedName3, R.id.speedName4
        )
        for (i in dots.indices) {
            val on = i == p
            findViewById<View>(dots[i]).setBackgroundResource(
                if (on) R.drawable.dot_on else R.drawable.dot_off
            )
            findViewById<TextView>(names[i]).apply {
                setTextColor(if (on) ac(R.attr.vcAccent) else ac(R.attr.vcTextMute))
                setTypeface(
                    android.graphics.Typeface.create(
                        if (on) "sans-serif-medium" else "sans-serif",
                        android.graphics.Typeface.NORMAL
                    )
                )
            }
        }
        findViewById<TextView>(R.id.speedLabel).text = speedNames[p]
    }

    private fun confirmResetDefaults() {
        AlertDialog.Builder(this)
            .setTitle("恢复默认")
            .setMessage("语速和播报开关都会回到初始状态，历史记录不会删除。")
            .setPositiveButton("恢复默认") { _, _ -> resetDefaults() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun resetDefaults() {
        speech.enabled = true
        speech.keyEnabled = true
        speech.resultEnabled = true
        speech.rate = 1.00f
        findViewById<Switch>(R.id.switchMaster).isChecked = true
        findViewById<Switch>(R.id.switchKey).isChecked = true
        findViewById<Switch>(R.id.switchResult).isChecked = true
        val seek = findViewById<SeekBar>(R.id.seekSpeed)
        seek.progress = 2
        updateSpeedUi(2)
        syncNaturalAvailability()
        refreshSpeakerIcon()
        toast("已恢复默认设置")
        speech.tip("tip_reset")
    }

    /** 系统语音是否可用：不可用时把开关置灰并说明；可用时提示随时可以切回内置女声 */
    private fun syncNaturalAvailability() {
        val sw = findViewById<Switch>(R.id.switchNatural) ?: return
        val hint = findViewById<TextView>(R.id.naturalHint) ?: return
        if (speech.ttsAvailable) {
            sw.isEnabled = true
            sw.alpha = 1f
            sw.isChecked = speech.naturalVoice
            hint.text = if (speech.naturalVoice) "正在使用手机语音，关掉即回到内置女声"
            else "默认用内置女声，声音统一；手机语音只作备用"
        } else {
            sw.isEnabled = false
            sw.isChecked = false
            sw.alpha = 0.45f
            hint.text = "本机没有中文系统语音，使用内置女声"
        }
    }

    /** 切换语音方案时念一句，立刻听出区别（内置片段里本来就有这句） */
    private fun speakPreview() {
        speech.testSpeak("语音测试，计算结果一百二十三")
    }

    private fun confirmClearHistory() {
        AlertDialog.Builder(this)
            .setTitle("确认清除")
            .setMessage("确定要删除全部历史记录吗？此操作不可恢复。")
            .setPositiveButton("确定清除") { _, _ ->
                history.clear()
                refreshHistory()
                toast("历史记录已清除")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------------- 语音总开关与语音输入 ----------------

    private fun toggleSound(switch: Switch) {
        if (!speech.enabled) {
            speech.enabled = true
            speech.tip("tip_on")
            refreshSpeakerIcon()
            toast("语音播报已开启")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("关闭语音播报")
            .setMessage("确定要关闭语音播报吗？关闭后按键和结果都不会朗读。")
            .setPositiveButton("确定关闭") { _, _ ->
                speech.enabled = false
                speech.stopSpeaking()
                switch.isChecked = false
                refreshSpeakerIcon()
                toast("语音播报已关闭")
            }
            .setNegativeButton("取消", null)
            .show()
        // 关闭需要二次确认，先恢复开关外观，等用户确认后再改
        switch.isChecked = true
    }

    // ---------------- 按键处理 ----------------

    private fun onDigit(digit: String) {
        pushUndo()
        resultEdited = false
        // 按过等号后再按数字＝开新的一条；上面的历史保留，颜色在等号那里已经换过
        if (settled) {
            settled = false
            editing = null
            replaceOnType = false
            steps.clear()
            steps.add(Step(null, ""))
        }
        val index = editing ?: steps.lastIndex
        val step = steps[index]

        // 整段替换：进入编辑后第一次按数字，直接覆盖原来的数字
        if (replaceOnType) {
            step.number = ""
            replaceOnType = false
        }

        if (digit == "." && step.number.contains(".")) return
        if (step.number.length >= 15) {
            toast("数字太长了")
            return
        }

        step.number = when {
            digit == "." && step.number.isEmpty() -> "0."
            // 负数续算后删数字删到只剩负号：补成 -0. 或 -5，别出现「-.5」这种半成品
            digit == "." && step.number == "-" -> "-0."
            step.number == "-" && digit != "." -> "-$digit"
            step.number == "0" && digit != "." -> digit
            step.number == "-0" && digit != "." -> "-$digit"
            else -> step.number + digit
        }

        speakDigit(digit)
        recomputeAndRender()
    }

    private fun onOperator(op: Op) {
        // 正在改数字时，加减乘除一律不执行：这时候只想让你把数字输完
        if (editing != null) {
            speech.keySpeak(NEED_NUMBER)
            return
        }
        pushUndo()
        resultEdited = false
        replaceOnType = false
        if (settled) {
            val base = lastFinal ?: BigDecimal.ZERO
            steps.clear()
            // 用精确值接着算，不能用 fmt（会截掉 10 位以后的小数）
            steps.add(Step(null, CalcEngine.plain(base)))
            settled = false
        }

        speech.keySpeak(op.speech)
        val index = steps.lastIndex
        val step = steps[index]

        if (step.number.isBlank() || step.number == ".") {
            step.op = op
            recomputeAndRender()
            return
        }

        // 步数没有硬性业务限制，但无限加下去列表会越来越重，
        // 这里留一个足够宽松的上限，超了就提示先结算
        if (steps.size >= MAX_STEPS) {
            toast("已经 $MAX_STEPS 步了，按等号结算后再接着算")
            return
        }
        steps.add(Step(op, ""))
        scrollToBottom = true
        recomputeAndRender()
    }

    private fun onBackspace() {
        // 改数字时：只删这个数最后一位，绝不把整段数字一次抹掉
        val editIdx = editing
        if (editIdx != null) {
            pushUndo()
            resultEdited = false
            replaceOnType = false
            speech.keySpeak("删除")
            val step = steps[editIdx]
            step.number = step.number.dropLast(1)
            if (step.number == "." || step.number == "-") step.number = ""
            recomputeAndRender()
            return
        }

        pushUndo()
        resultEdited = false
        replaceOnType = false
        speech.keySpeak("删除")
        if (settled) restoreLastSeries()

        // 一个字符一个字符往回删：先删末尾刚按下的运算符，再删数字的最后一位。
        // 数字删光了也留着这一格，下一次删除才退掉运算符，这样每一步都能预料到。
        val last = steps.last()
        when {
            steps.size > 1 && last.number.isBlank() -> steps.removeAt(steps.lastIndex)
            last.number.isNotEmpty() -> {
                last.number = last.number.dropLast(1)
                // 删到只剩小数点 / 负号时直接清空，别留个「-」或「.」挡着下一步输入
                if (last.number == "." || last.number == "-") last.number = ""
            }
            steps.size > 1 -> steps.removeAt(steps.lastIndex)
        }
        restoredFromSettled = false
        recomputeAndRender()
    }

    private fun onClear() {
        // 正在改数字时按归零：不整条清掉，只提醒你接着输数字
        if (editing != null) {
            speech.keySpeak(NEED_NUMBER)
            return
        }
        pushUndo()
        resultEdited = false
        speech.keySpeak("归零")
        resetAll()
        recomputeAndRender()
    }

    // ---------------- 回退 ----------------

    /** 当前状态的指纹，用来避免把「没变化」也压进栈里（连按同一个键不会挤掉真正的历史） */
    private fun snapshotSig(): String = buildString {
        steps.forEach { append(it.op?.name ?: "-").append(':').append(it.number).append(',') }
        append('|').append(settled).append('|').append(lastFinal?.toPlainString())
        append('|').append(calcSeq).append('|').append(settledSeries.size)
    }

    /** 每次改动前先存一份现场 */
    private fun pushUndo() {
        val sig = snapshotSig()
        if (undoStack.isNotEmpty() && undoStack.last().sig == sig) return
        undoStack.addLast(
            Snapshot(
                steps = steps.map { Step(it.op, it.number) },
                settled = settled,
                lastFinal = lastFinal,
                calcSeq = calcSeq,
                series = settledSeries.toList(),
                sig = sig
            )
        )
        while (undoStack.size > maxUndo) undoStack.removeFirst()
    }

    /**
     * 回退一步：退回到上一次按键之前的样子。
     * 误按了「C 归零」时按一下就能把整串算式找回来。
     */
    private fun onUndo() {
        // 正在改数字时按退回：同样先让你把数字输完，别把编辑到一半的修改悄悄撤掉
        if (editing != null) {
            speech.keySpeak(NEED_NUMBER)
            return
        }
        var snap: Snapshot? = null
        // 跳过「刚按下运算符、数字还没输」的中间态：那种状态屏幕上没有任何变化，
        // 连按两下才退一步，用起来像卡住了
        while (undoStack.isNotEmpty()) {
            val s = undoStack.removeLast()
            snap = s
            val blank = s.steps.lastOrNull()?.number.isNullOrBlank()
            if (!blank || undoStack.isEmpty()) break
        }
        if (snap == null) {
            speech.keySpeak("没有可以退回的了")
            toast("已经退到头了，没有更早的步骤")
            return
        }
        val shot = snap
        steps.clear()
        shot.steps.forEach { steps.add(Step(it.op, it.number)) }
        settled = shot.settled
        lastFinal = shot.lastFinal
        calcSeq = shot.calcSeq
        settledSeries.clear()
        settledSeries.addAll(shot.series)
        editing = null
        replaceOnType = false
        resultEdited = false
        restoredFromSettled = false
        recomputeAndRender()
        speech.keySpeak("退回上一步")
        toast(if (undoStack.isEmpty()) "已退回上一步" else "已退回上一步，还能退回 ${undoStack.size} 次")
    }

    private fun onEquals() {
        pushUndo()
        // 正在编辑某一步时按等号，等于「保存修改」，播报也说修改结果
        val wasEditing = editing != null || resultEdited
        val changed = snapshotSig() != editStartSig
        resultEdited = false
        recompute()
        // 已经结算过、中间没再输入任何东西：再按一次只是重复听一遍结果，
        // 不能当成新算式再记一条历史（否则会攒出「8 = 8」这种垃圾记录）
        if (settled) {
            val again = lastFinal
            if (again != null) speech.resultSpeak("等于" + chineseNumber(CalcEngine.fmt(again)))
            return
        }
        // 有错误就不结算、也不退出编辑态：否则「10 ÷ 0 + 5」会拿除零前的 10 当结果读出来，
        // 编辑时把数字删空再按等号也会把出错的那一格藏起来、没法接着改
        val err = results.firstOrNull { it.error != null }?.error
        if (err != null) {
            toast("算式里有错误：$err")
            return
        }
        val final = results.lastOrNull { it.value != null }?.value
        if (final == null) {
            toast("请输入完整的计算内容")
            return
        }
        // 等号也算确认：校验通过后才真正收起编辑态，标题恢复店名
        if (editing != null) {
            editing = null
            replaceOnType = false
            editHint = ""
            renderTitle()
        }
        val text = CalcEngine.fmt(final)
        // 末尾停在一个还没输数字的运算符上（按了 + 又直接按等号）：结算只算已经输完的部分。
        // 必须裁掉尾部空步再存，否则历史会记下「3 + 2 + ?」这种带问号的脏记录，详情也拆不开
        val snapshot = steps
            .dropLastWhile { it.number.isBlank() }
            .map { Step(it.op, CalcEngine.cleanNumber(it.number)) }
        history.add(CalcEngine.expression(snapshot), text)

        // 这一条整条留在上方：编号、颜色都保持原样，往上滑还能看到每一步过程
        settledSeries.add(Series(snapshot, CalcEngine.recalc(snapshot), calcSeq))
        while (settledSeries.size > maxSeries) settledSeries.removeAt(0)
        lastFinal = final

        // 下一条换一种编号颜色，编号从 1 重新开始
        calcSeq++
        settled = true
        editing = null
        replaceOnType = false
        // 这条结果是「改出来的」还是「新算的」，决定结果卡标签写「修改结果」还是「计算结果」
        resultEdited = wasEditing && changed
        steps.clear()
        steps.add(Step(null, ""))
        scrollToBottom = true
        recomputeAndRender()
        // 等号只报结果，过程由「完整播报」负责；改过某一步时说「修改结果」，
        // 只是点了某一步没改，就明确说「没有修改，结果等于…」
        val spoken = chineseNumber(text)
        speech.resultSpeak(
            when {
                !wasEditing -> "等于$spoken"
                changed -> "修改成功，结果等于$spoken"
                else -> "没有修改，结果等于$spoken"
            }
        )
        editStartSig = snapshotSig()
    }

    /** 完整播报：从第一步到最后一步，逐步念出「上一步结果 + 运算 + 这一步结果」 */
    private fun repeatResult() {
        // 按过等号后新的一条是空的，要念的是刚结算完那条的完整过程
        val source = if (settled) settledSeries.lastOrNull()?.steps ?: steps else steps
        val valid = source.withIndex().filter { it.value.number.isNotBlank() }
        if (valid.isEmpty()) {
            toast("还没有计算结果")
            return
        }
        // 整条算式连着读，末尾只报一次结果：
        // 「二十五加六减三减五减六加六十六等于八十三」
        val sb = StringBuilder()
        valid.forEach { entry ->
            val index = entry.index
            val step = entry.value
            if (index == 0) {
                sb.append(chineseNumber(step.number))
            } else {
                sb.append(step.op?.speech ?: "加").append(chineseNumber(step.number))
            }
        }
        // 算式有错时只念式子，不念结果，避免把旧值当成答案读出来
        val recalc = CalcEngine.recalc(source)
        val final = if (recalc.any { it.error != null }) null
        else recalc.lastOrNull { it.value != null }?.value
        if (final != null) {
            sb.append("等于").append(chineseNumber(CalcEngine.fmt(final)))
        }
        // 长句放慢一点，念清楚每一步
        speech.resultSpeak(sb.toString(), slower = true)
    }

    /**
     * 把上面某一条「已结算」的计算搬回编辑区，并选中其中某一步。
     * 结算以后想改某个数，直接点那个数就行，不用先按删除把整条退回来。
     */
    private fun editSettled(seriesIdx: Int, stepIndex: Int) {
        val series = settledSeries.getOrNull(seriesIdx) ?: return
        if (editing != null) finishEdit()
        settledSeries.removeAt(seriesIdx)
        steps.clear()
        series.steps.forEach { steps.add(Step(it.op, it.number)) }
        calcSeq = series.toneIndex
        lastFinal = null
        settled = false
        restoredFromSettled = true
        editing = stepIndex
        editStartSig = snapshotSig()
        replaceOnType = true
        pulseOnRender = true
        resultEdited = false
        val rowNo = rowNumberOf(steps, stepIndex) ?: stepIndex
        speech.keySpeak("正在修改第${chineseNumber(rowNo.toString())}步")
        editHint = "改第 $rowNo 步 · 输数字，点 ✓ 保存"
        renderTitle()
        // 搬回来以后必须重算：此时 results 还是「结算后空列表」的值，
        // 直接 render 会让每一行都显示成「—」
        recomputeAndRender()
    }

    /** 某个数字落在第几行（拆行后的行号，从 1 起）；播报和提示都用这个号 */
    private fun rowNumberOf(list: List<Step>, stepIndex: Int): Int? {
        CalcEngine.displayRows(list).forEachIndexed { i, row ->
            if (row.pieces.any { it.stepIndex == stepIndex }) return i + 1
        }
        return null
    }

    private fun startEdit(index: Int) {
        if (editing == index) return
        editStartSig = snapshotSig()
        editing = index
        replaceOnType = true
        settled = false
        pulseOnRender = true
        // 刚开始改还没保存，标签先回到「计算结果」，保存后才变「修改结果」，
        // 避免上一笔的「修改结果」串到这一笔上
        resultEdited = false
        // 混算拆成几行后，一个数字可能落在第几行要按实际拆行算，不能直接用内部下标
        val rowNo = rowNumberOf(steps, index) ?: index
        speech.keySpeak("正在修改第${chineseNumber(rowNo.toString())}步")
        editHint = "改第 $rowNo 步 · 输数字，点 ✓ 保存"
        renderTitle()
        render()
    }

    /** 结束编辑：保存修改、重算，并让结果区闪一下作为提醒 */
    private fun finishEdit() {
        if (editing == null) return
        editing = null
        replaceOnType = false
        resultEdited = true
        pulseOnRender = false
        settled = false
        editHint = ""
        renderTitle()
        recomputeAndRender()
        flashResult()
        val hasError = results.any { it.error != null }
        val latest = if (hasError) null else results.lastOrNull { it.value != null }?.value
        // 只是点了某一步、没真改数字：别谎报「修改成功」
        val changed = snapshotSig() != editStartSig
        val value = if (latest != null) chineseNumber(CalcEngine.fmt(latest)) else ""
        speech.resultSpeak(
            when {
                latest == null -> "修改成功"
                changed -> "修改成功，结果等于$value"
                else -> "没有修改，结果等于$value"
            }
        )
        editStartSig = snapshotSig()
        // 结果显示在顶部标题栏，不再用底部提示（底部会挡住键盘）
        editHint = when {
            hasError -> "已保存 · 算式里有错误"
            latest == null -> "已保存"
            changed -> "修改成功 · 结果 ${CalcEngine.fmt(latest)}"
            else -> "未修改 · 结果 ${CalcEngine.fmt(latest)}"
        }
        renderTitle()
        titleText.postDelayed({
            if (editing == null) {
                editHint = ""
                renderTitle()
            }
        }, 2600)
    }

    /** 结果数字提醒：轻轻放大一次 + 卡片上一道柔光，不再红蓝交替闪三下 */
    private fun flashResult() {
        resultText.animate().cancel()
        resultText.scaleX = 1f
        resultText.scaleY = 1f
        ObjectAnimator.ofPropertyValuesHolder(
            resultText,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.055f, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.055f, 1f)
        ).apply {
            duration = 380
            interpolator = DecelerateInterpolator()
            start()
        }
        val card = findViewById<View?>(R.id.resultCard) ?: return
        if (card.width <= 0 || card.height <= 0) return
        val glow = glowDrawable ?: (resources.getDrawable(R.drawable.bg_result_glow, theme)?.mutate()?.also {
            glowDrawable = it
            card.overlay.add(it)
        }) ?: return
        glow.setBounds(0, 0, card.width, card.height)
        android.animation.ValueAnimator.ofInt(0, 82, 0).apply {
            duration = 520
            interpolator = DecelerateInterpolator()
            addUpdateListener { glow.alpha = it.animatedValue as Int }
            start()
        }
    }

    /** 数字方框刚出现时闪两下，提示这里可以改 */
    private fun pulseNumber(view: View) {
        val anim = ObjectAnimator.ofFloat(view, "alpha", 1f, 0.2f, 1f, 0.2f, 1f)
        anim.duration = 520
        anim.start()
    }

    /**
     * 编辑状态下，点击「键盘以外、且不在当前编辑行内」的任何位置，都视为修改结束，自动保存。
     * 点键盘继续输入；点当前行继续改；点其他步骤行则先保存当前，再切到那一行。
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && editing != null) {
            if (!hitInside(ev, keypadView) && !hitInside(ev, editingRowView)) {
                finishEdit()
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun hitInside(ev: MotionEvent, target: View?): Boolean {
        if (target == null || target.height == 0 || target.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        target.getLocationInWindow(loc)
        return ev.x >= loc[0] && ev.x <= loc[0] + target.width &&
            ev.y >= loc[1] && ev.y <= loc[1] + target.height
    }

    /**
     * 清空回到空白状态。
     * @param newEntry true 表示这是全新的一条计算（换一种编号颜色）；
     *   按等号后紧接输入数字时传 false，因为等号那里已经换过色了，否则会一次跳两色。
     */
    private fun resetAll(newEntry: Boolean = true) {
        resultEdited = false
        steps.clear()
        steps.add(Step(null, ""))
        editing = null
        settled = false
        lastFinal = null
        lastRowCount = 0
        // C 键是「全部归零」：连同上面已经结算的几条一起清掉
        if (newEntry) {
            settledSeries.clear()
            calcSeq++
        }
    }

    /** 按删除键时把最后一条已结算的计算搬回编辑区，方便直接改错的地方 */
    private fun restoreLastSeries() {
        val last = settledSeries.removeLastOrNull() ?: return
        steps.clear()
        last.steps.forEach { steps.add(Step(it.op, it.number)) }
        settled = false
        editing = null
        replaceOnType = false
        calcSeq = last.toneIndex
        lastFinal = null
        restoredFromSettled = true
    }

    private fun speakDigit(digit: String) {
        val word = when (digit) {
            "0" -> "零"
            "1" -> "一"
            "2" -> "二"
            "3" -> "三"
            "4" -> "四"
            "5" -> "五"
            "6" -> "六"
            "7" -> "七"
            "8" -> "八"
            "9" -> "九"
            "." -> "点"
            else -> digit
        }
        speech.keySpeak(word)
    }

    // ---------------- 渲染 ----------------

    private fun recomputeAndRender() {
        recompute()
        render()
    }

    private fun recompute() {
        results = CalcEngine.recalc(steps)
        val error = results.firstOrNull { it.error != null }?.error
        if (error != null && error != lastError) toast(error)
        lastError = error
    }

    /**
     * 步骤序号：用这一条计算的颜色做「实心圆 + 白字」。
     * 原来的淡底彩字在浅色背景上几乎看不出，一组一组之间也分不清，
     * 实心圆一眼就能看出「这是第几条、第几步」。
     */
    private fun styleBadge(badge: TextView, tone: Int, current: Boolean) {
        badge.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            // 当前这一步最实，其它步略淡一点，仍保持同一色系
            setColor(if (current) tone else (tone and 0x00FFFFFF) or 0xB3000000.toInt())
        }
        badge.setTextColor(Color.WHITE)
        badge.textSize = 15f
    }

    /**
     * 一组行共用一个字号、一个「等号列」：
     * 1. 字号按最长那行算，放不下就按比例连续缩小 —— 不再 23→20→17 一级一级跳档，
     *    输长数字时是慢慢变小，不会突然缩一截再弹回来；
     * 2. 等号列按最宽那行定，所有行都补到同一列，只有一两个数的行也照样对齐，
     *    不再出现「这一行对齐、那一行没对齐」的参差；
     * 3. 列宽最多占可用宽度的 62%，特别长的数字只让那一行自己往右长，
     *    整列不会跟着左右抖。
     */
    private data class RowPlan(val size: Float, val bodies: List<Int>, val column: Int)

    /**
     * @param checkRow 正在改的那一行下标（-1 表示没在改）。那一行要额外留出对勾的宽度，
     *                 否则固定宽度装不下，右边的数字会被挤掉一截。
     * @param fixedSize 指定字号：占位行要跟上面几行同一个字号，不能自己另算一个。
     */
    private fun planRows(
        rows: List<DisplayRow>,
        checkRow: Int = -1,
        fixedSize: Float? = null
    ): RowPlan {
        if (rows.isEmpty()) return RowPlan(23f, emptyList(), 0)
        val density = resources.displayMetrics.density
        val screen = resources.displayMetrics.widthPixels
        // 算式之外要占的宽度：页面边距 + 卡片内边距 + 行内边距 + 序号圆 + 两处间距
        val chrome = ((12 * 2 + 8 * 2 + 8 * 2) * density).toInt() + (32 * density).toInt() +
            ((12 + 6) * density).toInt()
        val avail = (screen - chrome).coerceAtLeast((120 * density).toInt())
        val padH = (5 * density).toInt()
        val opPad = (3 * density).toInt()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        fun bodyWidth(row: DisplayRow, size: Float): Float {
            paint.textSize = size * resources.displayMetrics.scaledDensity
            var w = 0f
            row.pieces.forEachIndexed { k, piece ->
                if (k > 0) w += paint.measureText(row.ops.getOrNull(k)?.symbol ?: "") + opPad * 2
                w += paint.measureText(piece.text) + padH * 2
            }
            return w
        }

        fun resultWidth(row: DisplayRow, size: Float): Float {
            val s = if (row.error != null) "= —" else "= " + CalcEngine.fmt(row.value)
            // 和 buildStepRow 里同一个规则：长结果会单独缩一档，这里量的时候也得跟着缩
            paint.textSize = resultSizeOf(size, s) * resources.displayMetrics.scaledDensity
            return paint.measureText(s)
        }

        // 正在改的那一行，结果后面还要塞一个「✓ 保存」胶囊按钮，选字号时要先把它扣掉。
        // 宽度按胶囊里的字实际量一遍（字 + 左右内边距 24 + 左边距 9 + 余量 4），
        // 扣少了按钮就会被挤成两行「✓ 保 / 存」
        val checkW = if (checkRow >= 0) {
            paint.textSize = 13.5f * resources.displayMetrics.scaledDensity
            (paint.measureText("✓ 保存") + (24 + 9 + 4) * density).toInt()
        } else 0
        val availNoCheck = (avail - checkW).coerceAtLeast((100 * density).toInt())

        // 字号：先按最大 23sp 量一次，放不下就按「差多少」等比缩一点，几轮就收敛。
        // 这样输入长数字时字号是连续变小的，不会 23→17→13 跳档。
        // 下限给到 11sp：位数特别多、又要在结果后面塞「✓ 保存」时，也还能挤得下
        val size = fixedSize ?: run {
            var s = 23f
            var guard = 0
            while (guard++ < 8) {
                val need = rows.maxOf { bodyWidth(it, s) } + rows.maxOf { resultWidth(it, s) }
                if (need <= availNoCheck || s <= 11f) break
                s = (s * (availNoCheck / need)).coerceIn(11f, 23f)
            }
            // 落到 0.5sp 的刻度上：太小的小数会让两行基线微微错开
            (s * 2).toInt() / 2f
        }
        paint.textSize = size * resources.displayMetrics.scaledDensity
        val widths = rows.indices.map { bodyWidth(rows[it], size).toInt() }
        // 等号列：所有行统一补到同一宽度（左对齐＋固定缩进）。
        // 上限 62% 可用宽，长数字顶出去时只让那一行往右，列本身不再移动
        val column = widths.max().coerceAtMost((availNoCheck * 0.62f).toInt())
        val bodies = widths.map { if (it <= column) column else it }
        return RowPlan(size, bodies, column)
    }

    /** 结果太长（十几位以上）时单独缩一档，让整行留得下 */
    private fun resultSizeOf(size: Float, text: String): Float =
        if (text.length > 14) (size * 0.8f).coerceAtLeast(11f) else size

    /**
     * 画一行：序号、这一步用到的数字（每个数字单独可点）、结果，全部靠左排。
     * 混合算式也会拆成几行（3+3=6、2×5=10、6+10=16），所以每个数字都改得到。
     */
    private fun buildStepRow(
        row: DisplayRow,
        rowNo: Int,
        tone: Int,
        current: Boolean,
        clicking: Boolean,
        size: Float,
        bodyWidth: Int,
        onEdit: (Int) -> Unit
    ): View {
        val view = LayoutInflater.from(this).inflate(R.layout.item_row, stepsContainer, false)
        val badge = view.findViewById<TextView>(R.id.stepBadge)
        badge.text = rowNo.toString()
        styleBadge(badge, tone, current)

        val body = view.findViewById<LinearLayout>(R.id.rowBody)
        body.removeAllViews()
        // 宽度固定成「最宽那一行」，等号才会对齐
        body.layoutParams = body.layoutParams.apply { width = bodyWidth }

        val density = resources.displayMetrics.density
        val padH = (5 * density).toInt()
        val padV = (2 * density).toInt()

        row.pieces.forEachIndexed { k, piece ->
            if (k > 0) {
                val opView = TextView(this)
                opView.text = row.ops.getOrNull(k)?.symbol ?: ""
                opView.textSize = (size - 3f).coerceAtLeast(11f)
                opView.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                opView.setTextColor(ac(R.attr.vcTextSub))
                opView.setPadding((3 * density).toInt(), 0, (3 * density).toInt(), 0)
                body.addView(opView)
            }

            val numView = TextView(this)
            numView.text = piece.text
            numView.textSize = size
            numView.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            numView.setPadding(padH, padV, padH, padV)
            val index = piece.stepIndex
            // 真实输入的数字是深色，算出来的中间值（比如某一项的 10）用稍浅的蓝灰
            numView.setTextColor(if (index != null) ac(R.attr.vcText) else ac(R.attr.vcTextSub))
            when {
                index != null && editing == index -> {
                    // 正在改的那个数：白底蓝框 + 闪一下
                    numView.setBackgroundResource(R.drawable.bg_number_edit)
                    if (pulseOnRender) {
                        pulseOnRender = false
                        numView.post { pulseNumber(numView) }
                    }
                }
                index != null && clicking -> {
                    // 可点的数给一层很浅的底，一眼看出这块能按
                    numView.setBackgroundResource(R.drawable.bg_number_tap)
                }
            }
            if (index != null && clicking) {
                numView.setOnClickListener { onEdit(index) }
            }
            body.addView(numView)
        }

        val resultView = view.findViewById<TextView>(R.id.rowResult)
        val resultStr = if (row.error != null) "= —" else "= ${CalcEngine.fmt(row.value)}"
        resultView.text = resultStr
        // 结果特别长（十几位以上）时单独缩一档，别把这一行撑出屏幕；
        // 量宽度的时候用的是同一个函数，计划和实际才对得上
        resultView.textSize = resultSizeOf(size, resultStr)

        // 正在改的这一行：结果后面跟一个「✓」按钮，一眼就知道改完要点这里保存
        if (editing != null && row.pieces.any { it.stepIndex == editing }) {
            (view as LinearLayout).addView(buildCheckButton(tone))
        }

        // 点这一行别的地方＝确认修改；平时则是点这一行最后一个数字
        val lastEditable = row.pieces.lastOrNull { it.stepIndex != null }?.stepIndex
        if (editing != null) {
            view.setOnClickListener { finishEdit() }
        } else if (clicking && lastEditable != null) {
            view.setOnClickListener { onEdit(lastEditable) }
        }
        return view
    }

    /**
     * 结果后面的「✓ 保存」按钮。
     * 外观和「播报」那颗胶囊完全一致（白到淡蓝的通透底 + 浅蓝细边），只把文字换成绿色，
     * 这样和左边实心的圆形序号一眼就分得开，也知道这是可以点的按钮。
     */
    private fun buildCheckButton(tone: Int): View {
        val density = resources.displayMetrics.density
        val btn = TextView(this)
        btn.text = "✓ 保存"
        btn.textSize = 13.5f
        btn.maxLines = 1
        btn.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        btn.setTextColor(ac(R.attr.vcGreenLabel))
        btn.gravity = android.view.Gravity.CENTER
        btn.includeFontPadding = false
        btn.setBackgroundResource(R.drawable.bg_pill_save)
        btn.setPadding(
            (11 * density).toInt(), (6 * density).toInt(),
            (13 * density).toInt(), (6 * density).toInt()
        )
        btn.elevation = 1.5f * density
        btn.stateListAnimator = null
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.marginStart = (9 * density).toInt()
        btn.layoutParams = lp
        btn.contentDescription = "保存修改"
        btn.setOnClickListener {
            btn.animate().scaleX(0.92f).scaleY(0.92f).setDuration(70).withEndAction {
                btn.animate().scaleX(1f).scaleY(1f).setDuration(110).start()
            }.start()
            btn.postDelayed({ finishEdit() }, 90)
        }
        return btn
    }

    /** 刚按下运算符、数字还没输：先摆一行占位，免得看着像没反应 */
    private fun buildPendingRow(
        rowNo: Int,
        op: Op?,
        tone: Int,
        prevValue: BigDecimal?,
        size: Float,
        column: Int
    ): View {
        val row = DisplayRow(
            listOf(
                RowPiece(null, if (prevValue != null) CalcEngine.fmt(prevValue) else ""),
                RowPiece(null, "输入数字")
            ),
            listOf(null, op),
            null
        )
        // 字号跟上面几行一致；只有这一行更长、按这个字号装不下时才缩一点，绝不会比上面大
        val useSize = minOf(size, planRows(listOf(row)).size)
        val plan = planRows(listOf(row), fixedSize = useSize)
        val view = buildStepRow(
            row, rowNo, tone, current = true, clicking = false,
            size = useSize, bodyWidth = maxOf(plan.bodies.firstOrNull() ?: 0, column)
        ) {}
        view.setBackgroundResource(R.drawable.bg_step_current)
        val body = view.findViewById<LinearLayout>(R.id.rowBody)
        // 占位那一格用浅灰，表示还没输
        (body.getChildAt(body.childCount - 1) as? TextView)?.let {
            it.setTextColor(ac(R.attr.vcTextMute))
            it.setBackgroundResource(0)
            // 「输入数字」四个字挤不下就缩字号，绝不换行
            it.maxLines = 1
            val avail = (resources.displayMetrics.widthPixels * 0.4f).toInt()
            var sp = it.textSize / resources.displayMetrics.scaledDensity
            val paint = android.graphics.Paint(it.paint)
            while (sp > 9f) {
                paint.textSize = sp * resources.displayMetrics.scaledDensity
                if (paint.measureText(it.text.toString()) <= avail) break
                sp -= 0.5f
            }
            it.textSize = sp
        }
        return view
    }

    private fun render() {
        stepsContainer.removeAllViews()
        editingRowView = null
        val tone = stepTones[calcSeq % stepTones.size]

        // 先把所有要显示的行的算出来，整个过程区共用一个字号和一种宽度，
        // 这样上面几条和正在算的这条，等号也落在同一条竖线上
        val settledRows = settledSeries.map { CalcEngine.displayRows(it.steps) }
        val rows = CalcEngine.displayRows(steps)
        val allRows = settledRows.flatMap { it } + rows
        val offset = allRows.size - rows.size
        val checkIdx = editing?.let { e ->
            rows.indexOfFirst { r -> r.pieces.any { it.stepIndex == e } }
        }?.takeIf { it >= 0 }?.plus(offset) ?: -1
        val plan = planRows(allRows, checkIdx)

        // 已经结算的各条：整条过程都留着，往上滑就能回看
        var cursor = 0
        settledSeries.forEachIndexed { seriesIdx, series ->
            val seriesTone = stepTones[series.toneIndex % stepTones.size]
            val sRows = settledRows[seriesIdx]
            sRows.forEachIndexed { i, row ->
                val view = buildStepRow(
                    row, i + 1, seriesTone, current = false, clicking = true,
                    size = plan.size, bodyWidth = plan.bodies.getOrElse(cursor + i) { 0 }
                ) { stepIndex ->
                    editSettled(seriesIdx, stepIndex)
                }
                view.alpha = 0.92f
                stepsContainer.addView(view)
                if (i < sRows.lastIndex) addDivider(strong = false)
            }
            cursor += sRows.size
            // 两条计算之间用一条稍明显的分隔，颜色用这一条自己的
            if (seriesIdx < settledSeries.lastIndex || steps.any { it.number.isNotBlank() }) {
                addDivider(strong = true)
            }
        }

        var lastLiveRow: View? = null
        rows.forEachIndexed { i, row ->
            val view = buildStepRow(
                row, i + 1, tone, current = i == rows.lastIndex, clicking = true,
                size = plan.size, bodyWidth = plan.bodies.getOrElse(offset + i) { 0 }
            ) { stepIndex ->
                startEdit(stepIndex)
            }
            if (i == rows.lastIndex) view.setBackgroundResource(R.drawable.bg_step_current)
            if (editing != null && row.pieces.any { it.stepIndex == editing }) editingRowView = view
            stepsContainer.addView(view)
            if (i == rows.lastIndex) lastLiveRow = view
            if (i < rows.lastIndex) addDivider(strong = false)
        }

        // 只按了运算符还没输数字：补一行占位
        val hasPending = steps.size > 1 && steps.last().number.isBlank()
        if (hasPending) {
            val pendingOp = steps.last().op
            // 加减接着合计算，乘除接着「这一项」算，两边基数不一样
            val prev = if (pendingOp == Op.TIMES || pendingOp == Op.DIV) {
                CalcEngine.pendingBase(steps.dropLast(1))
            } else {
                results.getOrNull(steps.size - 2)?.value
            }
            val pv = buildPendingRow(rows.size + 1, pendingOp, tone, prev, plan.size, plan.column)
            lastLiveRow = pv
            stepsContainer.addView(pv)
        }

        // 改数字时点过程区的空白处＝确认这次修改
        stepsContainer.setOnClickListener { if (editing != null) finishEdit() }
        stepsScroll.setOnClickListener { if (editing != null) finishEdit() }

        // 空状态：淡色小插画 + 一句话引导，卡片本身不高，不和键盘抢地方
        if (rows.isEmpty() && settledSeries.isEmpty() &&
            steps.size == 1 && steps[0].number.isBlank()
        ) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setPadding(0, dp(22), 0, dp(20))
            }
            val illo = ImageView(this).apply {
                setImageDrawable(tintedDrawable(R.drawable.ic_empty_calc, ac(R.attr.vcTextMute)))
                alpha = 0.75f
                layoutParams = LinearLayout.LayoutParams(dp(68), dp(68))
            }
            emptyBox.addView(illo)
            emptyBox.addView(TextView(this).apply {
                text = "点下面的数字开始计算"
                textSize = 15f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(ac(R.attr.vcTextSub))
                gravity = android.view.Gravity.CENTER
                setPadding(0, dp(10), 0, 0)
            })
            emptyBox.addView(TextView(this).apply {
                text = "算错了，直接点某个数字就能改"
                textSize = 13f
                setTextColor(ac(R.attr.vcTextMute))
                gravity = android.view.Gravity.CENTER
                setPadding(0, dp(5), 0, 0)
            })
            stepsContainer.addView(emptyBox)
        }

        // 新多出来的一行轻滑入：只在原本已有内容时触发，首次打开不播动画
        val shownRows = allRows.size + if (hasPending) 1 else 0
        if (shownRows > lastRowCount && lastRowCount > 0) {
            lastLiveRow?.let { animateRowIn(it) }
        }
        lastRowCount = shownRows

        // 算式有错时结果卡不能显示上一步的旧值，否则看起来像算出来了
        val hasError = results.any { it.error != null }
        val final = when {
            hasError -> null
            // 结算后编辑区已经清空，结果卡要继续显示刚算出的那个数
            settled -> lastFinal
            else -> results.lastOrNull { it.value != null }?.value
        }
        val text = when {
            final != null -> CalcEngine.fmt(final)
            hasError || editing != null -> "—"
            else -> "0"
        }
        resultLabel.text = if (editing != null || resultEdited) "修改结果" else "计算结果"
        // 结果比较长时自动收起「完整播报」按钮，把整行宽度让给数字，字号才够大；
        // 想听播报点左上角圆形图标一样可以
        btnRepeat.visibility = if (text.length > 10) View.GONE else View.VISIBLE
        resultText.text = text
        fitResultText(text, text.length > 10)
        // 过程中只显示已输入数字的步骤，避免出现「25+?」这类占位符；
        // 但中间被删空的数字要保留成「?」并显示出来（配合错误行，方便点回去改）。
        // 按过等号后编辑区已经清空，这里改显示刚结算那条的完整算式
        val typed = steps.dropLastWhile { it.number.isBlank() }
        exprText.text = when {
            settled -> settledSeries.lastOrNull()
                ?.let { CalcEngine.expression(it.steps).replace(" ", "") } ?: ""
            typed.isEmpty() -> ""
            else -> CalcEngine.expression(
                typed.map { if (it.number.isBlank()) Step(it.op, "?") else it }
            ).replace(" ", "")
        }

        if (scrollToBottom) {
            stepsScroll.post { stepsScroll.fullScroll(View.FOCUS_DOWN) }
            scrollToBottom = false
        }
    }

    /** 新一行轻滑入：淡入 + 从下方 8dp 滑到位，约 0.2 秒，不拖沓 */
    private fun animateRowIn(view: View) {
        val dy = 8f * resources.displayMetrics.density
        view.alpha = 0f
        view.translationY = dy
        view.animate().alpha(1f).translationY(0f).setDuration(210)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    /**
     * 结果数字自适应字号：42sp 起，量出来放不下就逐级往下缩到 15sp。
     * 系统的 autoSizeTextType 在这种「宽度靠 weight 分配」的布局里不生效，
     * 长结果会被省略成「0.3…」，所以这里自己按实际可用宽度选字号。
     */
    private fun fitResultText(text: String, wide: Boolean) {
        resultText.post {
            val avail = resultText.width
            if (avail <= 0) return@post
            val paint = android.graphics.Paint(resultText.paint)
            val scaled = resources.displayMetrics.scaledDensity
            // 有播报按钮时不要压到 24sp 以下（太小看着费劲）；按钮收起来后可以更小
            val minSize = if (wide) 15f else 24f
            var size = 38f
            var chosen = minSize
            while (size >= minSize) {
                paint.textSize = size * scaled
                if (paint.measureText(text) <= avail) {
                    chosen = size
                    break
                }
                size -= 1f
            }
            if (resultText.textSize != chosen * scaled) resultText.textSize = chosen
            // 字号变了会重新排版，等新版式出来再对底边，否则算出来的位移是旧的
            resultText.post { alignResultIcon() }
        }
    }

    /**
     * 让对勾圆和左侧标签一样高，视觉上是一个整体。
     * 标签已挪到大数字上方单独一行，不再需要按字体 descent 补底边距。
     */
    private fun alignResultIcon() {
        val label = resultLabel
        val icon = findViewById<View?>(R.id.resultIcon) ?: return
        val labelH = label.height
        if (labelH > 0 && icon.height != labelH) {
            val lp = icon.layoutParams as LinearLayout.LayoutParams
            lp.width = labelH
            lp.height = labelH
            icon.layoutParams = lp
        }
    }

    /** 步骤之间的分隔线；strong=true 用于区分「上一条计算」和「这一条计算」 */
    private fun addDivider(strong: Boolean) {
        val line = View(this)
        line.setBackgroundColor(if (strong) ac(R.attr.vcCardBorder) else ac(R.attr.vcDivider))
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, if (strong) 2 else 1
        )
        if (strong) {
            lp.topMargin = (6 * resources.displayMetrics.density).toInt()
            lp.bottomMargin = (6 * resources.displayMetrics.density).toInt()
        }
        line.layoutParams = lp
        stepsContainer.addView(line)
    }

    /**
     * 使用说明：全部用大白话，配着屏幕上的键名写，点开就能照着做。
     * 不用术语（「先乘除后加减」直接举 3 + 2 × 5 = 13 的例子）。
     */
    private fun showGuide() {
        val sections = listOf(
            "一、怎么开始算" to
                "按屏幕上的数字和「+ − × ÷」，最后按橙色「=」就出结果，同时会念出来。\n" +
                "比如按 3 + 5 = ，会念「等于 8」。\n" +
                "先乘除后加减，跟数学课一样：3 + 2 × 5 先算 2 × 5 = 10，再加 3，等于 13。",
            "二、算错了不用从头再来" to
                "每算一步都记在上面的过程区里。\n" +
                "用手指点某一个算错的数字，它会出现蓝框，这时按数字键就能改，改完整条会重新算。",
            "三、改完怎么确认" to
                "三种方法都行：\n" +
                "① 点结果后面绿色的「✓ 保存」\n" +
                "② 点一下空白的地方\n" +
                "③ 直接按「=」\n" +
                "改的时候按到「+ − × ÷」或「C」，会提醒你「请输入要修改的数字」。",
            "四、三个常用键" to
                "红色「C」：清空重来。\n" +
                "「退回」：退回上一步，按错了能救回来。\n" +
                "「删除键」（C 右边、带删除图标那个）：一个字一个字往前删，不会一下全删光。",
            "五、声音怎么控制" to
                "右上角的小喇叭：语音总开关，关的时候会再问你一次。\n" +
                "绿色结果卡右边的「播报」：把整条计算过程从头念一遍。\n" +
                "想调语速：到底部「设置」里的「朗读速度」。",
            "六、历史和详情" to
                "底部「历史」：算过的都记着。\n" +
                "点每条右边的「详情」，就能看到这条数每一步的数字和结果，比如 3 + 3 = 6、2 × 5 = 10、6 + 10 = 16。",
            "七、换外观和其他设置" to
                "底部「设置」里能换白天 / 夜间 / 护眼三种主题，还能调按键震动、恢复默认。",
            "小彩蛋" to
                "点左上角的店名，会变成「祝你天天开心」；\n" +
                "5 秒内连点两下，可以改成自己的店名。"
        )

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(6))
        }
        sections.forEachIndexed { i, (title, body) ->
            box.addView(TextView(this).apply {
                text = title
                textSize = 16f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(ac(R.attr.vcAccent))
                setPadding(0, if (i == 0) dp(6) else dp(16), 0, dp(4))
            })
            box.addView(TextView(this).apply {
                text = body
                textSize = 15f
                setTextColor(ac(R.attr.vcText))
                setLineSpacing(dp(4).toFloat(), 1f)
            })
        }

        val scroll = ScrollView(this).apply { addView(box) }
        val dlg = AlertDialog.Builder(this)
            .setTitle("使用说明")
            .setView(scroll)
            .setPositiveButton("知道了", null)
            .create()
        dlg.show()
        styleDialog(dlg)
    }

    private fun refreshHistory() {
        historyContainer.removeAllViews()
        val items = history.load()
        if (items.isEmpty()) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setPadding(0, dp(56), 0, dp(24))
            }
            emptyBox.addView(ImageView(this).apply {
                setImageDrawable(tintedDrawable(R.drawable.ic_empty_history, ac(R.attr.vcTextMute)))
                alpha = 0.75f
                layoutParams = LinearLayout.LayoutParams(dp(76), dp(76))
            })
            emptyBox.addView(TextView(this).apply {
                text = "还没有计算记录"
                textSize = 17f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(ac(R.attr.vcTextSub))
                gravity = android.view.Gravity.CENTER
                setPadding(0, dp(12), 0, 0)
            })
            emptyBox.addView(TextView(this).apply {
                text = "算一笔就会自动记在这里"
                textSize = 13f
                setTextColor(ac(R.attr.vcTextMute))
                gravity = android.view.Gravity.CENTER
                setPadding(0, dp(5), 0, 0)
            })
            emptyBox.addView(TextView(this).apply {
                text = "去算一笔"
                textSize = 14f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(ac(R.attr.vcOnAccent))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 19f * resources.displayMetrics.density
                    setColor(ac(R.attr.vcAccent))
                }
                setPadding(dp(22), dp(10), dp(22), dp(10))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.topMargin = dp(18)
                layoutParams = lp
                setOnClickListener { showPage(0) }
            })
            historyContainer.addView(emptyBox)
            return
        }

        val today = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date())
        val inflater = LayoutInflater.from(this)
        var lastGroup = ""
        items.forEach { item ->
            val group = if (item.time.startsWith(today)) "今天" else "更早"
            if (group != lastGroup) {
                val first = lastGroup.isEmpty()
                lastGroup = group
                historyContainer.addView(TextView(this).apply {
                    text = group
                    textSize = 13f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(ac(R.attr.vcTextMute))
                    setPadding(dp(6), if (first) dp(2) else dp(14), 0, dp(8))
                })
            }
            val view = inflater.inflate(R.layout.item_history, historyContainer, false)
            view.findViewById<TextView>(R.id.historyExpr).text = item.expr
            view.findViewById<TextView>(R.id.historyResult).text = "= ${item.result}"
            view.findViewById<TextView>(R.id.historyTime).text = item.time
            val open = View.OnClickListener { showHistoryDetail(item) }
            view.setOnClickListener(open)
            val detail = view.findViewById<TextView>(R.id.historyDetail)
            detail.setOnClickListener(open)
            val arrow = tintedDrawable(R.drawable.ic_arrow_right, ac(R.attr.vcAccent))
            val arrowSize = dp(13)
            arrow?.setBounds(0, 0, arrowSize, arrowSize)
            detail.setCompoundDrawablesRelative(null, null, arrow, null)
            historyContainer.addView(view)
        }

        // 清空历史收到底部，做成低调浅底胶囊，不再占右上角
        historyContainer.addView(TextView(this).apply {
            text = "清空历史记录"
            textSize = 14f
            setTextColor(ac(R.attr.vcKeyRedText))
            gravity = android.view.Gravity.CENTER
            setBackgroundResource(R.drawable.bg_pill_clear)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.gravity = android.view.Gravity.CENTER_HORIZONTAL
            lp.topMargin = dp(6)
            lp.bottomMargin = dp(10)
            layoutParams = lp
            setOnClickListener { confirmClearHistory() }
        })
    }

    /** 历史条目的过程正文：「3 + 3」「2 × 5」这样拼回来 */
    private fun rowBodyText(row: DisplayRow): String = buildString {
        row.pieces.forEachIndexed { k, piece ->
            if (k > 0) append(" ").append(row.ops.getOrNull(k)?.symbol ?: "").append(" ")
            append(piece.text)
        }
    }

    /**
     * 弹窗背景换成主题卡片底（圆角 + 细边）：
     * 系统默认弹窗在夜间主题里是一块灰底，和整页的近黑蓝对不上。
     */
    private fun styleDialog(dlg: AlertDialog) {
        val density = resources.displayMetrics.density
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f * density
            setColor(ac(R.attr.vcCard))
            setStroke((1 * density).toInt().coerceAtLeast(1), ac(R.attr.vcCardBorder))
        }
        dlg.window?.setBackgroundDrawable(bg)
    }

    /** 详情里的一步：序号灰、算式深色、「= 结果」用主题强调色加粗 */    private fun detailLine(no: Int, body: String, result: String, error: Boolean): TextView {
        val ssb = SpannableStringBuilder()
        if (no > 0) {
            val s = ssb.length
            ssb.append("${no}.  ")
            ssb.setSpan(
                ForegroundColorSpan(ac(R.attr.vcTextMute)), s, ssb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        ssb.append(body).append("   ")
        val start = ssb.length
        ssb.append(result)
        ssb.setSpan(
            ForegroundColorSpan(if (error) ac(R.attr.vcTextSub) else ac(R.attr.vcAccent)),
            start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        ssb.setSpan(StyleSpan(Typeface.BOLD), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return TextView(this).apply {
            text = ssb
            textSize = 17f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(ac(R.attr.vcText))
            setLineSpacing(dp(6).toFloat(), 1f)
            setPadding(0, dp(4), 0, dp(4))
        }
    }

    /**
     * 历史「详情」弹窗：时间、原算式，再把每一步拆开列出（3 + 3 = 6、2 × 5 = 10、6 + 10 = 16），
     * 最后一行是最终结果。旧记录只有算式字符串，也按同一格式解析回来，不用迁移数据。
     */
    private fun showHistoryDetail(item: HistoryItem) {
        val steps = CalcEngine.parseExpression(item.expr)
        val rows = if (steps.isNotEmpty()) CalcEngine.displayRows(steps) else emptyList()

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }

        box.addView(TextView(this).apply {
            text = item.time
            textSize = 13f
            setTextColor(ac(R.attr.vcTextMute))
        })
        box.addView(TextView(this).apply {
            text = item.expr.ifBlank { "—" }
            textSize = 19f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(ac(R.attr.vcText))
            setPadding(0, dp(8), 0, dp(12))
            setLineSpacing(dp(4).toFloat(), 1f)
        })
        // 细分隔线
        box.addView(View(this).apply {
            setBackgroundColor(ac(R.attr.vcDivider))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(1))
            )
        })

        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        if (rows.isEmpty()) {
            // 就一个数（或者旧的坏式子）：一行「式子 = 结果」兜底
            list.addView(detailLine(0, item.expr.ifBlank { "—" }, "= ${item.result}", false))
        } else {
            rows.forEachIndexed { i, row ->
                val tail = if (row.error != null) "= —" else "= ${CalcEngine.fmt(row.value)}"
                list.addView(detailLine(i + 1, rowBodyText(row), tail, row.error != null))
            }
        }
        list.addView(TextView(this).apply {
            text = "结果  =  ${item.result}"
            textSize = 21f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(ac(R.attr.vcAccent))
            setPadding(0, dp(12), 0, dp(4))
        })
        box.addView(list)

        val scroll = ScrollView(this).apply { addView(box) }
        val dlg = AlertDialog.Builder(this)
            .setTitle("计算详情")
            .setView(scroll)
            .setPositiveButton("关闭", null)
            .setNegativeButton("播报") { _, _ ->
                val clock = spokenClock(item.time)
                val tail = if (clock.isEmpty()) "" else "，$clock"
                speech.resultSpeak("等于${chineseNumber(item.result)}$tail")
            }
            .create()
        dlg.show()
        styleDialog(dlg)
    }

    /** 把历史里的「2026-11-30 14:20」读成「该结果统计于十四点二十分」 */
    private fun spokenClock(time: String): String {
        val m = Regex("(\\d{1,2}):(\\d{2})").find(time) ?: return ""
        val h = m.groupValues[1].toIntOrNull() ?: return ""
        val mi = m.groupValues[2].toIntOrNull() ?: return ""
        val hh = chineseNumber(h.toString())
        val mm = if (mi < 10) "零" + chineseNumber(mi.toString()) else chineseNumber(mi.toString())
        return "该结果统计于${hh}点${mm}分"
    }

    private fun spokenFormula(): String = steps.mapIndexed { index, step ->
        val num = chineseNumber(step.number.ifBlank { "0" })
        if (index == 0) num
        else "${step.op?.speech ?: "加"}$num"
    }.joinToString("")

    /**
     * 把整数结果读成中文，例如 120 -> 一百二十。
     *
     * 按「四位一节」拆开再拼，节内缺位补零、跨节缺位也补零，
     * 这样 10001 是「一万零一」、1000001 是「一百万零一」、100100000 是「一亿零一十万」，
     * 不会读成「一万一」「一百万一」这种丢零的怪读法。
     * 超过 12 位（万亿以上）就不再转换，直接按位念数字，避免节单位不够用。
     */
    private fun chineseNumber(text: String): String = ZhNumber.spoken(text)

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        speech.shutdown()
        super.onDestroy()
    }
}
