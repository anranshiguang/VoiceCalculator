package com.example.voicecalculator

import android.content.Context
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import java.util.ArrayDeque
import java.util.Locale

/**
 * 语音播报：完全使用随 APK 内置的真实人声片段，不依赖系统 TTS 引擎，
 * 不联网、不需要中文语音包。任何安装了本软件的设备都能出声。
 *
 * 播报时把中文句子按数字/运算符拆成片段，依次播放，
 * 新播报会打断上一次未播完的队列，避免连续按键排成长队。
 */
class SpeechManager(private val context: Context) {
    private val prefs = context.getSharedPreferences("voice_calc", Context.MODE_PRIVATE)

    private val queue = ArrayDeque<Int>()
    private var player: MediaPlayer? = null
    private var playing = false

    /**
     * 播放代次：每次 stop / 打断时 +1。
     * 旧 MediaPlayer 被 stop() 后仍可能回调 onCompletion，若不加判断会和新队列撞车、
     * 造成重复播放（听感乱）。回调里比对代次，过期回调直接丢弃。
     */
    private var generation = 0

    /** 保留接口兼容，内置语音永远可用，不会触发 */
    var onUnavailable: (() -> Unit)? = null

    // ---------------- 系统语音（更自然，做兜底/升级用） ----------------
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    /** 系统语音是否可用（设置页用它决定开关能不能点） */
    var ttsAvailable: Boolean = false
        private set

    /** TTS 初始化完成回调（可能在主线程异步回调） */
    var onTtsChecked: (() -> Unit)? = null

    /**
     * 是否用系统语音朗读。
     * 内置片段是一个词一个词拼出来的，数字一长（几千几万）就会有「一词一顿」的机械感；
     * 手机如果有中文系统语音，整句交给它读会自然很多。
     */
    var naturalVoice: Boolean
        // 默认 false：统一用内置女声（同一个声音、不挑手机）。
        // 有些手机自带语音也不错，需要时可以在设置里打开当备用。
        get() = prefs.getBoolean("natural_voice", false)
        set(value) {
            prefs.edit().putBoolean("natural_voice", value).apply()
            if (!value) {
                try { tts?.stop() } catch (e: Exception) {}
            }
        }

    fun init() {
        if (tts != null) return
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = try {
                    tts?.setLanguage(Locale.SIMPLIFIED_CHINESE)
                } catch (e: Exception) {
                    null
                }
                ttsAvailable = result != null &&
                    result != TextToSpeech.LANG_MISSING_DATA &&
                    result != TextToSpeech.LANG_NOT_SUPPORTED
                ttsReady = ttsAvailable
                try {
                    tts?.setPitch(1.0f)
                    tts?.setSpeechRate(rate)
                } catch (e: Exception) {
                }
            }
            onTtsChecked?.invoke()
        }
    }

    fun isReady(): Boolean = true

    /** 用于退出时释放 TTS 引擎 */
    fun release() {
        stopSpeaking()
        try { tts?.shutdown() } catch (e: Exception) {}
        tts = null
        ttsReady = false
    }

    var enabled: Boolean
        get() = prefs.getBoolean("speech_master", true)
        set(value) = prefs.edit().putBoolean("speech_master", value).apply()

    var keyEnabled: Boolean
        get() = prefs.getBoolean("key_speech", true)
        set(value) = prefs.edit().putBoolean("key_speech", value).apply()

    var resultEnabled: Boolean
        get() = prefs.getBoolean("result_speech", true)
        set(value) = prefs.edit().putBoolean("result_speech", value).apply()

    /** 语速：0.9 ~ 1.2，默认 1.0 即片段原速，保证咬字清晰不变调 */
    var rate: Float
        get() = prefs.getFloat("speech_rate", 1.0f)
        set(value) = prefs.edit().putFloat("speech_rate", value).apply()

    private fun useTts(): Boolean = naturalVoice && ttsReady && enabled

    fun keySpeak(text: String) {
        if (!enabled || !keyEnabled) return
        if (useTts()) {
            // 按键必须「按一下就出声」：这里用 QUEUE_FLUSH 直接替换掉上一句，
            // 不能用 QUEUE_ADD —— 连续按键会排队，越按越滞后，最后要等好几秒
            try {
                tts?.setSpeechRate(rate)
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "k${System.nanoTime()}")
            } catch (e: Exception) {
            }
            return
        }
        // 内置片段同理：打断上一条，立即播当前这条，不排队
        enqueue(TextToClips.convert(context, text), interrupt = true)
    }

    /**
     * @param slower 长句（完整播报）用略慢一点的速度，不然一口气念下来显得很赶
     */
    fun resultSpeak(text: String, slower: Boolean = false) {
        if (!enabled || !resultEnabled) return
        val speed = if (slower) rate * 0.8f else rate
        if (useTts()) {
            // 结果整句朗读：先掐掉之前的，保证这句完整
            stopSpeaking()
            try {
                tts?.setSpeechRate(speed)
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "r${System.nanoTime()}")
            } catch (e: Exception) {
            }
            return
        }
        enqueue(TextToClips.convert(context, text), interrupt = true, speed = speed)
    }

    /** 测试播报不受开关影响 */
    fun testSpeak(text: String) {
        if (naturalVoice && ttsReady) {
            stopSpeaking()
            try {
                tts?.setSpeechRate(rate)
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "t${System.nanoTime()}")
            } catch (e: Exception) {
            }
            return
        }
        enqueue(TextToClips.convert(context, text), interrupt = true)
    }

    /** 直接播报一个内置提示语片段（不受开关影响） */
    fun tip(name: String) {
        val id = context.resources.getIdentifier(name, "raw", context.packageName)
        if (id == 0) return
        stopSpeaking()
        queue.add(id)
        playNext()
    }

    fun stopSpeaking() {
        generation++          // 让所有在途回调失效
        queue.clear()
        prepared?.release()
        prepared = null
        preparedId = -1
        try {
            player?.stop()
            player?.release()
        } catch (e: Exception) {
            // 忽略
        }
        player = null
        playing = false
        try { tts?.stop() } catch (e: Exception) {}
    }

    /**
     * 把一串片段加入播放队列。
     * - interrupt = true（结果播报）：先打断当前，完整读出整句，不截断。
     * - interrupt = false（按键）：接在队尾，不清空，避免快速连按把前一个字切成碎片；
     *   同时限制队列长度，防止连按太快时声音越积越久。
     */
    /** 当前这段播报的播放速度（倍速），完整播报会调慢一点，句子长听着才不赶 */
    private var currentSpeed: Float = 1f

    private fun enqueue(ids: List<Int>, interrupt: Boolean, speed: Float = rate) {
        if (ids.isEmpty()) return
        currentSpeed = speed
        if (interrupt) {
            stopSpeaking()
            queue.addAll(ids)
        } else {
            for (id in ids) {
                queue.add(id)
                while (queue.size > 8) queue.pollFirst()
            }
        }
        if (!playing) playNext()
    }

    /** 提前备好的下一段：一段念完可以直接播，不用现场解析文件造成停顿 */
    private var prepared: MediaPlayer? = null
    private var preparedId = -1

    private fun prepareNext() {
        val next = queue.peekFirst() ?: return
        if (preparedId == next && prepared != null) return
        prepared?.release()
        prepared = null
        preparedId = -1
        try {
            prepared = MediaPlayer.create(context, next)
            preparedId = next
        } catch (e: Exception) {
            prepared = null
            preparedId = -1
        }
    }

    private fun playNext() {
        val id = queue.pollFirst()
        if (id == null) {
            playing = false
            return
        }
        playing = true
        val myGen = generation
        try {
            val mp = if (preparedId == id && prepared != null) {
                val p = prepared!!
                prepared = null
                preparedId = -1
                p
            } else MediaPlayer.create(context, id)
            if (mp == null) {
                playNext()
                return
            }
            player = mp
            try {
                if (android.os.Build.VERSION.SDK_INT >= 23 && currentSpeed != 1.0f) {
                    val params = android.media.PlaybackParams()
                    params.speed = currentSpeed
                    params.pitch = 1.0f // 锁住音高，只变速度，避免声音发闷发尖
                    mp.playbackParams = params
                }
            } catch (e: Exception) {
                // 旧系统不支持倍速则用原速
            }
            mp.setOnCompletionListener {
                try { it.release() } catch (e: Exception) {}
                if (myGen != generation) return@setOnCompletionListener  // 过期回调，丢弃
                if (player === it) player = null
                playNext()
            }
            mp.setOnErrorListener { m, _, _ ->
                try { m.release() } catch (e: Exception) {}
                if (myGen != generation) return@setOnErrorListener true
                if (player === m) player = null
                playNext()
                true
            }
            mp.start()
            // 趁现在把下一段准备好
            prepareNext()
        } catch (e: Exception) {
            if (myGen == generation) playNext()
        }
    }

    fun shutdown() = release()

    /** 把中文句子转换成内置片段的资源 ID 序列 */
    private object TextToClips {
        private val cn = arrayOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九")

        // 文本 -> 片段文件名（res/raw 中的 mp3）
        private val names = HashMap<String, String>().apply {
            for (i in 0..9) put(cn[i], "d$i")
            put("十", "s10")
            for (i in 1..9) put("十" + cn[i], "s1$i")
            for (t in 2..9) {
                put(cn[t] + "十", "s${t}0")
                for (i in 1..9) put(cn[t] + "十" + cn[i], "s$t$i")
            }
            put("百", "u100")
            put("千", "u1000")
            put("万", "u10000")
            put("亿", "u100000000")
            put("负", "neg")
            put("点", "point")
            put("加", "op_add")
            put("减", "op_sub")
            put("乘", "op_mul")
            put("除以", "op_div")
            put("等于", "op_eq")
            put("百分之", "op_percent")
            put("删除", "w_delete")
            put("清除", "w_clear")
            put("归零", "w_clear")
            put("正在修改", "tip_step_edit")
            put("正在修改最后一个数", "w_edit_last")
            // 改数字时按到了加减乘除/归零：整句提示，别让人觉得算错了
            put("请输入要修改的数字", "w_need_num")
            // 1~50 步整句成段：不再「第」+数字+「步」拼三段，中间没有停顿
            for (i in 1..50) put("正在修改第${ZhNumber.spoken(i.toString())}步", "tip_edit_$i")
            // 改完某一步：整句「修改成功，结果等于」+ 数字，中间不拼接、不断句
            put("修改成功，结果等于", "w_saved2")
            put("没有修改，结果等于", "w_no_change")
            put("退回上一步", "w_undo")
            put("正在修改第", "tip_step_edit2")
            put("修改成功", "w_saved")
            put("该结果统计于", "w_stat")
            put("分", "w_min")
            put("已恢复默认设置", "tip_reset")
            put("修改第", "tip_step_edit")
            put("步", "tip_step")
            put("本机语音不可用，请用数字键输入", "tip_no_engine")
            put("语音测试，计算结果一百二十三", "tip_test")
            put("语音播报已开启", "tip_on")
            put("语音播报已关闭", "tip_off")
            put("本机不支持语音输入，请用数字键输入", "tip_no_recognizer")
            // 逗号/句号读成短停顿，让「完整播报」的每一步之间有呼吸
            put("，", "pause")
            put("。", "pause")
            put("、", "pause")
        }

        // 长词优先匹配，例如先匹配「二十三」再匹配「二十」「三」
        private val keys = names.keys.sortedByDescending { it.length }

        fun convert(context: Context, text: String): List<Int> {
            val result = mutableListOf<Int>()
            var i = 0
            while (i < text.length) {
                val ch = text[i].toString()
                if (ch == " " || ch == "?") {
                    i++
                    continue
                }
                // 阿拉伯数字按位读出（兜底，正常情况下 MainActivity 已转中文）
                if (ch[0] in '0'..'9') {
                    addName(context, result, cn[ch[0] - '0'])
                    i++
                    continue
                }
                // 小数点：读作「点」
                if (ch == ".") {
                    addName(context, result, "点")
                    i++
                    continue
                }
                var matched: String? = null
                for (key in keys) {
                    if (text.startsWith(key, i)) {
                        matched = key
                        break
                    }
                }
                if (matched != null) {
                    addName(context, result, matched)
                    i += matched.length
                } else {
                    i++ // 未收录字符跳过，不中断播报
                }
            }
            return result
        }

        private fun addName(context: Context, out: MutableList<Int>, text: String) {
            val name = names[text] ?: return
            val id = context.resources.getIdentifier(name, "raw", context.packageName)
            if (id != 0) out.add(id)
        }
    }
}
