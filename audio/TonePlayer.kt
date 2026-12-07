package com.guitarpractice.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 手机电吉他合成器（build27 重写：物理建模版）。
 *
 * 为什么重写：
 *   旧实现是"多个 sin 相加 + tanh 削波"，听起来像电子琴而不是吉他。缺四样东西：
 *     1) 没有拨片激励 —— 起音是纯正弦淡入，没有"啪"的那一下；
 *     2) 谐波是固定的整数倍 —— 真实琴弦是刚性弦，泛音会偏高（非谐和），
 *        所以真实吉他听着"有金属味"，而整数谐波听着"电子味"；
 *     3) 没有拾音器 —— 电吉他的性格一半来自拾音器（低通 + 中频峰 + 高阻高通）；
 *     4) 箱体只有一个一阶低通 —— 真实 4x12 箱体是几个共振峰 + 高频断崖。
 *
 * 新信号链（一根弦）：
 *
 *   拨片噪声脉冲
 *     → Karplus-Strong 延时线（长度 = 采样率/基频，分数延时）
 *     → 一阶低通反馈（弦阻尼）
 *     → 拾音器（低通 + 中频峰 + 高通）
 *     → 音箱头（前级增益 → 非对称软削波 → 中频提升）
 *     → 箱体 4x12（三个 Peak 共振 + 高频断崖 + 直流阻断）
 *     → 累加进输出总线
 *
 * 三档音色：CLEAN 干琴 / CRUNCH 轻失真 / LEAD 重失真。
 *
 * 保留全部旧 API 签名，其他模块零改动即可编译。
 */
object TonePlayer {

    private const val TAG = "TonePlayer"

    /** 输出采样率。手机声卡通用值。 */
    const val SAMPLE_RATE = 44100

    /** 同时发声上限（6 根弦）。 */
    private const val MAX_VOICES = 6

    /** 每次写入的小块样本数：256 样本 ≈ 5.8ms，足够低的延迟。 */
    private const val CHUNK = 256

    /** 单弦最大持续时长（ms），防止按住不放一直响。 */
    private const val MAX_HOLD_MS = 8000f

    /** 松开后的释放时长（ms）。 */
    private const val RELEASE_MS = 260f

    /** 总输出幅度。 */
    private const val MASTER = 0.80f

    // =====================================================================
    // 音色档位
    // =====================================================================

    /** 音色档位。 */
    enum class Tone(val label: String, val desc: String) {
        CLEAN("干琴", "DI 直出 · 拾音器色彩"),
        CRUNCH("轻失真", "箱头微过载 · 动态大"),
        LEAD("重失真", "高增益 · 中频突出"),
        ;

        fun next(): Tone = when (this) {
            CLEAN -> CRUNCH
            CRUNCH -> LEAD
            LEAD -> CLEAN
        }
    }

    /** 当前音色。主线程改、渲染线程读，故用 @Volatile。 */
    @Volatile
    var tone: Tone = Tone.CRUNCH
        private set

    fun toggleTone(): Tone {
        tone = tone.next()
        return tone
    }

    fun setTone(t: Tone) {
        tone = t
    }

    // =====================================================================
    // 基础 DSP：二阶 biquad
    // =====================================================================

    /** 低通（RBJ cookbook）。用于拾音器高频滚降、箱体高频断崖。 */
    private class LowPass {
        private var b0 = 1f
        private var b1 = 0f
        private var b2 = 0f
        private var a1 = 0f
        private var a2 = 0f
        private var x1 = 0f
        private var x2 = 0f
        private var y1 = 0f
        private var y2 = 0f

        fun set(freq: Float, q: Float = 0.707f) {
            val f = freq.coerceIn(30f, SAMPLE_RATE * 0.45f)
            val w0 = 2.0 * PI * f / SAMPLE_RATE
            val cw = cos(w0)
            val sw = sin(w0)
            val alpha = sw / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 - cw) / 2.0 / a0).toFloat()
            b1 = ((1.0 - cw) / a0).toFloat()
            b2 = b0
            a1 = (-2.0 * cw / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
        }

        fun reset() {
            x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f
        }

        fun process(x: Float): Float {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x
            y2 = y1; y1 = y
            return y
        }
    }

    /** 高通。用于拾音器隔掉直流与超低频。 */
    private class HighPass {
        private var b0 = 1f
        private var b1 = 0f
        private var b2 = 0f
        private var a1 = 0f
        private var a2 = 0f
        private var x1 = 0f
        private var x2 = 0f
        private var y1 = 0f
        private var y2 = 0f

        fun set(freq: Float, q: Float = 0.707f) {
            val f = freq.coerceIn(10f, SAMPLE_RATE * 0.45f)
            val w0 = 2.0 * PI * f / SAMPLE_RATE
            val cw = cos(w0)
            val sw = sin(w0)
            val alpha = sw / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cw) / 2.0 / a0).toFloat()
            b1 = (-(1.0 + cw) / a0).toFloat()
            b2 = b0
            a1 = (-2.0 * cw / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
        }

        fun reset() {
            x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f
        }

        fun process(x: Float): Float {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x
            y2 = y1; y1 = y
            return y
        }
    }

    /** 中频峰（peaking EQ）。拾音器色彩、箱体共振、中频提升都靠它。 */
    private class Peak {
        private var b0 = 1f
        private var b1 = 0f
        private var b2 = 0f
        private var a1 = 0f
        private var a2 = 0f
        private var x1 = 0f
        private var x2 = 0f
        private var y1 = 0f
        private var y2 = 0f

        fun set(freq: Float, gainDb: Float, q: Float) {
            val f = freq.coerceIn(20f, SAMPLE_RATE * 0.45f)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * f / SAMPLE_RATE
            val cw = cos(w0)
            val sw = sin(w0)
            val alpha = sw / (2.0 * q)
            val a0 = 1.0 + alpha / a
            b0 = ((1.0 + alpha * a) / a0).toFloat()
            b1 = ((-2.0 * cw) / a0).toFloat()
            b2 = ((1.0 - alpha * a) / a0).toFloat()
            a1 = ((-2.0 * cw) / a0).toFloat()
            a2 = ((1.0 - alpha / a) / a0).toFloat()
        }

        fun reset() {
            x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f
        }

        fun process(x: Float): Float {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x
            y2 = y1; y1 = y
            return y
        }
    }

    /** Float 版软削波（tanh 近似），避免 kotlin.math.tanh 的 Double 往返开销。 */
    private fun tanhFast(x: Float): Float {
        val ax = abs(x)
        if (ax > 3f) return if (x > 0f) 1f else -1f
        val t2 = x * x
        return x * (27f + t2) / (27f + 9f * t2)
    }

    // =====================================================================
    // 单根弦（Karplus-Strong 物理模型）
    // =====================================================================
    private class Voice {
        /** 延时线。长度取 >= 44100/20Hz，最大 2048 足够。 */
        val line = FloatArray(4096)

        /** 延时线整数长度（不含分数延时）。 */
        var lineLen = 200

        /** 分数延时（0..1），用于精确调音。 */
        var readFrac = 0f

        /** 写指针。 */
        var writePos = 0

        /** 该弦属于哪根（用于同弦重复拨时复用）。 */
        var key = -1

        var active = false
        var freq = 0f

        /** 包络：按下期间自然衰减 + 松手后释放。 */
        var env = 0f
        var elapsed = 0f
        var releasing = false

        /** 反馈环里的一阶低通状态（弦阻尼）。 */
        var loopLp = 0f
        /** 反馈增益（<1，决定延音长短）。 */
        var loopGain = 0.998f
        /** 阻尼系数（越大越闷，高音衰减越快）。 */
        var loopDamp = 0.5f
        /** 非谐和系数：泛音偏移量，给一点"金属味"。 */
        var inharm = 0.00018f

        /** 全通相位色散状态。 */
        var apX1 = 0f
        var apY1 = 0f

        /** 拾音器 / 箱体滤波器（每根弦独立，避免多弦共用状态产生互调）。 */
        val puLp = LowPass()
        val puPeak = Peak()
        val puHp = HighPass()
        val cabP1 = Peak()
        val cabP2 = Peak()
        val cabP3 = Peak()
        val cabLp = LowPass()
        val cabHp = HighPass()

        /** 上一档音色，用于判断是否需要重设滤波器系数。 */
        var lastTone: Tone? = null

        fun reset() {
            java.util.Arrays.fill(line, 0f)
            writePos = 0
            readFrac = 0f
            loopLp = 0f
            apX1 = 0f
            apY1 = 0f
            env = 0f
            elapsed = 0f
            releasing = false
            puLp.reset(); puPeak.reset(); puHp.reset()
            cabP1.reset(); cabP2.reset(); cabP3.reset()
            cabLp.reset(); cabHp.reset()
            lastTone = null
        }
    }

    // =====================================================================
    // 引擎状态
    // =====================================================================

    private val lock = Any()
    private val voices = Array(MAX_VOICES) { Voice() }

    @Volatile
    private var running = false

    @Volatile
    private var shutdown = false

    private var thread: Thread? = null
    private var track: AudioTrack? = null

    // =====================================================================
    // 激励：拨片撞弦
    // =====================================================================

    /**
     * 生成拨片激励，写入延时线。
     *
     * 用同一把 0.73mm 拨片，拨得越用力音色越亮 —— brightness 控制噪声的一阶低通强度。
     * 两端乘 sin 半窗，避免延时线首尾突变产生"咔"声。
     */
    private fun excite(v: Voice, thickness: Float, strength: Float) {
        val n = v.lineLen
        if (n <= 2) return
        // 固定种子：同一根弦同频率每次拨弦音色一致，便于调试
        val rnd = Random((v.freq.toInt() * 7919 + 13))
        // 弦越粗，拨片手感越软 → 激励更暗
        val thickNorm = ((thickness - 1.2f) / 3.4f).coerceIn(0f, 1f)
        var lp = 0f
        val bright = (0.86f - 0.42f * thickNorm).coerceIn(0.15f, 0.95f)
        // 拨弦位置：靠近琴桥 → 更亮更薄；靠近中段 → 更圆
        val pickPos = 0.13f + 0.10f * thickNorm
        for (i in 0 until n) {
            val w = rnd.nextFloat() * 2f - 1f
            lp += bright * (w - lp)
            // 两端包络（半窗）
            val t = (i + 0.5f) / n
            val win = sin(PI * t)
            // 拨弦位置的梳状效果：在该点附近增强
            val posBoost = 1f + 0.35f * cos(2f * PI * pickPos * i * 1.0f).toFloat()
            v.line[i] = lp * win * posBoost * strength
        }
        v.writePos = 0
        // 注意：不要在这里改 readFrac，它由 startVoice 按基频算好（调音用）
        v.loopLp = 0f
    }

    /** 按音色设好这根弦的滤波器系数。音色不变就不重算。 */
    private fun configureFilters(v: Voice, t: Tone) {
        if (v.lastTone == t) return
        v.lastTone = t
        when (t) {
            Tone.CLEAN -> {
                // 单线圈拾音器：亮、干净，高频到 6kHz 仍在
                v.puLp.set(6200f, 0.62f)
                v.puPeak.set(2600f, 3.5f, 1.1f)
                v.puHp.set(70f, 0.7f)
                // 箱体：CLEAN 档模拟"开了箱体模拟的 DI"，只做温和滚降
                v.cabP1.set(120f, 2.5f, 1.0f)
                v.cabP2.set(900f, 1.2f, 1.4f)
                v.cabP3.set(2400f, -1.5f, 1.0f)
                v.cabLp.set(7200f, 0.7f)
                v.cabHp.set(75f, 0.7f)
            }
            Tone.CRUNCH -> {
                // 双线圈：中频厚，6k 以上开始滚
                v.puLp.set(4300f, 0.7f)
                v.puPeak.set(1700f, 5f, 0.95f)
                v.puHp.set(85f, 0.7f)
                v.cabP1.set(105f, 3.5f, 1.0f)
                v.cabP2.set(430f, 2.5f, 1.2f)
                v.cabP3.set(1650f, 2.0f, 1.5f)
                v.cabLp.set(4600f, 0.72f)
                v.cabHp.set(88f, 0.72f)
            }
            Tone.LEAD -> {
                // 高增益：拾音器更窄频带，中频突出
                v.puLp.set(3400f, 0.75f)
                v.puPeak.set(1300f, 6.5f, 0.9f)
                v.puHp.set(105f, 0.75f)
                v.cabP1.set(100f, 4f, 1.0f)
                v.cabP2.set(380f, 3f, 1.2f)
                v.cabP3.set(1500f, 3.5f, 1.4f)
                v.cabLp.set(3800f, 0.78f)
                v.cabHp.set(105f, 0.78f)
            }
        }
    }

    // =====================================================================
    // 拨弦入口
    // =====================================================================

    private fun startVoice(v: Voice, key: Int, freq: Float, thickness: Float) {
        v.key = key
        v.freq = freq
        v.active = true
        v.releasing = false
        v.elapsed = 0f
        v.env = 1f

        // 延时线长度：采样率 / 基频。用分数延时做小数部分。
        val exact = SAMPLE_RATE / freq
        v.lineLen = exact.toInt().coerceIn(4, v.line.size - 2)
        v.readFrac = (exact - v.lineLen).coerceIn(0f, 0.999f)

        // 弦越粗、频率越低 → 延音越长；高音衰减快（真实琴弦行为）
        val freqNorm = ((freq - 80f) / 900f).coerceIn(0f, 1f)
        val thickNorm = ((thickness - 1.2f) / 3.4f).coerceIn(0f, 1f)
        v.loopGain = 0.9993f - 0.0055f * freqNorm - 0.0012f * thickNorm
        v.loopDamp = 0.24f + 0.46f * thickNorm + 0.24f * freqNorm
        // 非谐和：真实刚性弦的泛音会略微偏高，这是"金属/木质"的来源
        v.inharm = 0.00010f + 0.00022f * thickNorm

        v.lastTone = null
        configureFilters(v, tone)

        // 激励强度：粗弦更响（物理上粗弦能量大）
        val strength = 0.75f + 0.35f * thickNorm
        v.reset()
        excite(v, thickness, strength)
    }

    // =====================================================================
    // AudioTrack / 线程
    // =====================================================================

    private fun ensureStarted() {
        if (running) return
        synchronized(lock) {
            if (running) return
            shutdown = false
            val bytes = CHUNK * 4
            val t = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bytes * 4)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                    .takeIf { it.state == AudioTrack.STATE_INITIALIZED }
            } catch (e: Throwable) {
                Log.e(TAG, "AudioTrack 构建异常", e)
                null
            }
            if (t == null) {
                Log.e(TAG, "AudioTrack 初始化失败，无法发声")
                return
            }
            track = t
            running = true
            t.play()
            val th = Thread({ renderLoop() }, "TonePlayerRender")
            th.priority = Thread.MAX_PRIORITY
            thread = th
            th.start()
            Log.d(TAG, "引擎已启动")
        }
    }

    /** 渲染主循环：持续产出 PCM，声卡永不断流。 */
    private fun renderLoop() {
        val buf = ShortArray(CHUNK)
        while (!shutdown) {
            val any = fillBuffer(buf)
            val t = track ?: break
            val wrote = try {
                t.write(buf, 0, buf.size)
            } catch (e: Throwable) {
                Log.e(TAG, "write 异常", e)
                -1
            }
            if (wrote < 0) break
            if (!any) Thread.sleep(1)
        }
    }
// =====================================================================
    // 核心：填充一块 PCM
    // =====================================================================

    /**
     * 填充一块 PCM。
     * @return 是否包含非静音内容
     */
    private fun fillBuffer(out: ShortArray): Boolean {
        val curTone = tone
        val dtMs = 1000f / SAMPLE_RATE
        var any = false

        // 按音色取这一块的档位常量（每样本不必再判断）
        // drive: 前级增益    outGain: 档位输出音量
        // cabCut: 箱体高频断崖（在 configureFilters 里已设，这里只是说明）
        // midBoost: 中频提升量（由 cabP3 承担）
        val drive: Float
        val outGain: Float
        val asymBias: Float
        when (curTone) {
            Tone.CLEAN -> { drive = 1.0f; outGain = 0.62f; asymBias = 1.00f }
            Tone.CRUNCH -> { drive = 4.2f; outGain = 0.50f; asymBias = 1.12f }
            Tone.LEAD -> { drive = 11.0f; outGain = 0.40f; asymBias = 1.18f }
        }

        synchronized(lock) {
            out.fill(0)
            for (v in voices) {
                if (!v.active) continue
                configureFilters(v, curTone)

                val n = v.lineLen
                if (n >= v.line.size - 2) { v.active = false; continue }
                val size = v.line.size

                for (i in out.indices) {
                    // ---- 1) 读延时线（线性插值分数延时）----
                    var readPos = v.writePos - n - v.readFrac
                    if (readPos < 0f) readPos += size
                    val i0 = readPos.toInt()
                    val frac = readPos - i0
                    val i1 = if (i0 + 1 >= size) 0 else i0 + 1
                    val delayed = v.line[i0] + (v.line[i1] - v.line[i0]) * frac

                    // ---- 2) 反馈环一阶低通（弦阻尼，高音衰减更快）----
                    v.loopLp += v.loopDamp * (delayed - v.loopLp)
                    val looped = v.loopLp * v.loopGain

                    // ---- 3) 非谐和：一阶全通，给反馈路径一点相位色散 ----
                    //     真实刚性弦的泛音会略微偏高（不是整数倍），
                    //     纯整数谐波听着像电子琴，有了这点色散才有钢弦的"金属味"
                    val apIn = looped
                    val apOut = v.inharm * apIn + v.apX1 - v.inharm * v.apY1
                    v.apX1 = apIn
                    v.apY1 = apOut
                    val disp = apOut
                    v.line[v.writePos] = disp

                    v.writePos++
                    if (v.writePos >= size) v.writePos = 0

                    // ---- 4) 拾音器：低通 → 中频峰 → 高通 ----
                    var s = v.puHp.process(v.puPeak.process(v.puLp.process(disp)))

                    // ---- 5) 包络：按住缓慢衰减，松手快速释放 ----
                    v.elapsed += dtMs
                    if (v.releasing) {
                        v.env -= dtMs / RELEASE_MS
                    } else if (v.elapsed > MAX_HOLD_MS) {
                        v.releasing = true
                    } else {
                        // 弦能量自然耗散：越到后面衰减越快
                        v.env *= 1f - (0.000035f * (1f + v.elapsed / 1000f))
                    }
                    if (v.env <= 0f) {
                        v.active = false
                        v.env = 0f
                        break
                    }
                    s *= v.env

                    // ---- 6) 音箱头：前级增益 → 非对称软削波 ----
                    var pre = s * drive * 3.2f
                    // 非对称：正负半周不对称 → 产生偶次谐波 → "暖"
                    pre = if (pre >= 0f) pre else pre * asymBias
                    var amp = tanhFast(pre)
                    // 削波后掉音量，补回来
                    amp /= tanhFast(drive * 3.2f * 0.55f).coerceAtLeast(0.35f)

                    // ---- 7) 箱体 4x12：三个共振峰 + 高频断崖 + 隔直流 ----
                    var cab = v.cabP1.process(amp)
                    cab = v.cabP2.process(cab)
                    cab = v.cabP3.process(cab)
                    cab = v.cabLp.process(cab)
                    cab = v.cabHp.process(cab)

                    // ---- 8) 累加进总线（多弦不截断）----
                    val sample = cab * outGain * MASTER * 32000f
                    val idx = i
                    val mixed = out[idx] + sample.toInt()
                    out[idx] = mixed.coerceIn(-32768, 32767).toShort()
                    any = true
                }
            }
        }
        return any
    }

    // =====================================================================
    // 对外 API（供 UI 调用）—— 签名与旧版完全一致
    // =====================================================================

    /**
     * 按下某根弦（开始发声或重新拨弦）。
     *
     * @param stringIndex 弦序号 0..5，用于同一根弦重复按时复用同一个 voice
     * @param freq 频率（Hz）
     * @param thickness 弦粗细（1.2 ~ 4.6），决定这根弦的谐波配比与失真量
     */
    fun press(stringIndex: Int, freq: Float, thickness: Float = 2.8f) {
        if (freq <= 20f || freq > 5000f) {
            Log.w(TAG, "频率越界 freq=$freq")
            return
        }
        ensureStarted()
        synchronized(lock) {
            val v = pickVoice(stringIndex)
            startVoice(v, stringIndex, freq, thickness)
            Log.d(TAG, "press idx=$stringIndex freq=$freq thick=$thickness tone=$tone")
        }
    }

    /** 松开某根弦 → 进入自然衰减。 */
    fun release(stringIndex: Int) {
        synchronized(lock) {
            voices.forEach { v ->
                if (v.active && v.key == stringIndex && !v.releasing) {
                    v.releasing = true
                }
            }
        }
    }

    /**
     * 点一下就响（不需要按住）。
     * 由包络自然收尾。
     */
    fun pluck(stringIndex: Int, freq: Float, thickness: Float = 2.8f) {
        if (freq <= 20f || freq > 5000f) return
        ensureStarted()
        synchronized(lock) {
            val v = pickVoice(stringIndex)
            startVoice(v, stringIndex, freq, thickness)
            Log.d(TAG, "pluck idx=$stringIndex freq=$freq thick=$thickness tone=$tone")
        }
    }

    /** 找一个可用 voice：优先同弦，其次空闲，最后抢最老的。 */
    private fun pickVoice(stringIndex: Int): Voice {
        voices.firstOrNull { it.active && it.key == stringIndex }?.let { return it }
        voices.firstOrNull { !it.active }?.let { return it }
        return voices.maxByOrNull { it.elapsed } ?: voices[0]
    }

    /** 全部停掉（退出页面时调用）。 */
    fun stopAll() {
        synchronized(lock) {
            voices.forEach { v ->
                v.active = false
                v.releasing = false
                v.env = 0f
            }
        }
    }

    /** 彻底释放引擎（App 退到后台或销毁时）。 */
    fun shutdown() {
        shutdown = true
        running = false
        try {
            thread?.join(300)
        } catch (_: Throwable) {
        }
        thread = null
        try {
            track?.stop()
            track?.release()
        } catch (_: Throwable) {
        }
        track = null
        Log.d(TAG, "引擎已关闭")
    }

    // ---------------------------------------------------------------------
    // 兼容旧调用点：保留 play/stop 两个名字，内部走新引擎
    // ---------------------------------------------------------------------

    /** 兼容旧签名：点一下发声。stringIndex 用频率推导，避免同频互相打断。 */
    fun play(context: Context?, freq: Float) {
        pluck(freqHash(freq), freq)
    }

    /** 兼容旧签名：停止全部。 */
    fun stop() {
        stopAll()
    }

    private fun freqHash(freq: Float): Int = (freq * 10f).toInt().coerceAtLeast(0)
}