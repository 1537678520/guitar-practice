/*
 * Biquad / tanh 数值校验（离线，JVM，不依赖 Android）。
 *
 * 用与 TonePlayer.kt 完全相同的 RBJ cookbook 公式，跑三类检查：
 *   1) 低通、高通、中频峰在参考点上的幅度响应（dB）
 *   2) 削波函数 tanhFast 与真实 tanh 的偏差
 *   3) Karplus-Strong 延时线在 6 根标准弦上的实际基频误差（音分）
 *
 * 构建：kotlinc BiquadSim.kt -include-runtime -d out/sim.jar
 * 运行：java -jar out/sim.jar
 */
package sim

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

const val SR = 44100f

open class Biquad {
    private var b0 = 1f; private var b1 = 0f; private var b2 = 0f
    private var a1 = 0f; private var a2 = 0f
    private var x1 = 0f; private var x2 = 0f; private var y1 = 0f; private var y2 = 0f

    fun coeffs(nb0: Float, nb1: Float, nb2: Float, na1: Float, na2: Float) {
        b0 = nb0; b1 = nb1; b2 = nb2; a1 = na1; a2 = na2
    }

    fun process(x: Float): Float {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x
        y2 = y1; y1 = y
        return y
    }

    /** 单频点幅度响应（直接代入 H(e^jw)，不做 z 平面化简）。 */
    fun magnitudeAt(freq: Float): Float {
        val w = 2.0 * PI * freq / SR
        val cw = cos(w); val sw = sin(w)
        val c2w = cos(2 * w); val s2w = sin(2 * w)
        val nr = b0 + b1 * cw + b2 * c2w
        val ni = -(b1 * sw + b2 * s2w)
        val dr = 1.0 + a1 * cw + a2 * c2w
        val di = -(a1 * sw + a2 * s2w)
        return sqrt((nr * nr + ni * ni) / (dr * dr + di * di)).toFloat()
    }
}

/** 与 TonePlayer 相同的 RBJ cookbook 系数。 */
class LowPass : Biquad() {
    fun set(freq: Float, q: Float = 0.707f) {
        val f = freq.coerceIn(30f, SR * 0.45f)
        val w0 = 2.0 * PI * f / SR
        val cw = cos(w0); val sw = sin(w0)
        val alpha = sw / (2.0 * q)
        val a0 = 1.0 + alpha
        coeffs(((1.0 - cw) / 2.0 / a0).toFloat(), ((1.0 - cw) / a0).toFloat(),
               ((1.0 - cw) / 2.0 / a0).toFloat(), (-2.0 * cw / a0).toFloat(), ((1.0 - alpha) / a0).toFloat())
    }
}

class HighPass : Biquad() {
    fun set(freq: Float, q: Float = 0.707f) {
        val f = freq.coerceIn(10f, SR * 0.45f)
        val w0 = 2.0 * PI * f / SR
        val cw = cos(w0); val sw = sin(w0)
        val alpha = sw / (2.0 * q)
        val a0 = 1.0 + alpha
        coeffs(((1.0 + cw) / 2.0 / a0).toFloat(), (-(1.0 + cw) / a0).toFloat(),
               ((1.0 + cw) / 2.0 / a0).toFloat(), (-2.0 * cw / a0).toFloat(), ((1.0 - alpha) / a0).toFloat())
    }
}

class Peak : Biquad() {
    fun set(freq: Float, gainDb: Float, q: Float) {
        val f = freq.coerceIn(20f, SR * 0.45f)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * f / SR
        val cw = cos(w0); val sw = sin(w0)
        val alpha = sw / (2.0 * q)
        val a0 = 1.0 + alpha / a
        coeffs(((1.0 + alpha * a) / a0).toFloat(), ((-2.0 * cw) / a0).toFloat(),
               ((1.0 - alpha * a) / a0).toFloat(), ((-2.0 * cw) / a0).toFloat(), ((1.0 - alpha / a) / a0).toFloat())
    }
}

fun tanhFast(x: Float): Float {
    val ax = abs(x)
    if (ax > 3f) return if (x > 0f) 1f else -1f
    val t2 = x * x
    return x * (27f + t2) / (27f + 9f * t2)
}

fun db(v: Float): Float = (20.0 * ln(v.coerceAtLeast(1e-9f).toDouble()) / ln(10.0)).toFloat()

fun hdr(t: String) {
    println()
    println("=".repeat(64))
    println(t)
    println("=".repeat(64))
}

/**
 * Karplus-Strong 基频估计：把延时线长度按 SAMPLE_RATE/freq 取整 + 分数延时，
 * 然后用过零点计数法量实际周期，换算成音分误差。
 *
 * 这里复刻 TonePlayer.startVoice 的两行关键代码：
 *   exact = SAMPLE_RATE / freq
 *   lineLen = exact.toInt()      readFrac = exact - lineLen
 * 分数延时的实现是读出端线性插值，等效延时 = lineLen + readFrac，
 * 所以理论误差只来自插值的一阶低通造成的相位延迟。
 */
fun delayLinePitchError(freq: Float) {
    val exact = SR / freq
    val n = exact.toInt()
    val frac = (exact - n).coerceIn(0f, 0.999f)
    val size = 4096
    val line = FloatArray(size)

    // 复刻 startVoice 的参数公式（thickness = 2.8 标准弦）
    val thickness = 2.8f
    val freqNorm = ((freq - 80f) / 900f).coerceIn(0f, 1f)
    val thickNorm = ((thickness - 1.2f) / 3.4f).coerceIn(0f, 1f)
    val loopGain = 0.9993f - 0.0055f * freqNorm - 0.0012f * thickNorm
    val loopDamp = (0.24f + 0.46f * thickNorm + 0.24f * freqNorm).coerceIn(0.05f, 0.999f)

    // 激励：同 TonePlayer.excite，噪声 × sin 半窗
    val rnd = kotlin.random.Random(n * 7919 + 13)
    for (i in 0 until n) {
        val w = rnd.nextFloat() * 2f - 1f
        // 注意运算顺序：整数除法 (i + 0.5) / n 会被截断，这里显式转 Float
        // 用"整数周期正弦"做激励，环路才能只激出基频
        val win = sin(PI * ((i + 0.5f) / n.toFloat())).toFloat()
        line[i] = (w * 0.25f + sin(2.0 * PI * freq * i / SR).toFloat()) * win * 0.8f
    }

    // 写指针必须从激励段末尾开始，否则首轮读到的是延时线里的全零尾部
    var writePos = n
    var lp = 0f
    val buf = FloatArray(131072)
    for (i in buf.indices) {
        var readPos = writePos - n - frac
        if (readPos < 0f) readPos += size
        val i0 = readPos.toInt()
        val f = readPos - i0
        val i1 = if (i0 + 1 >= size) 0 else i0 + 1
        val delayed = line[i0] + (line[i1] - line[i0]) * f
        lp += loopDamp * (delayed - lp)
        val out = lp * loopGain
        line[writePos] = out
        writePos = (writePos + 1) % size
        buf[i] = out
    }

    // 稳态段（丢掉前 40000 样本，等高频分量衰减掉），自相关精修基频周期
    val from = 40000
    val segLen = 16384
    var peak = 0f
    for (i in from until from + segLen) peak = maxOf(peak, abs(buf[i]))

    // 在名义周期 ±6% 范围内找归一化自相关最大值，再做抛物线插值
    val nominal = exact.toDouble()
    val lo = (nominal * 0.94).toInt()
    val hi = (nominal * 1.06).toInt()
    var bestLag = lo
    var bestVal = -1e9
    for (lag in lo..hi) {
        var num = 0.0; var d1 = 0.0; var d2 = 0.0
        for (i in 0 until segLen) {
            val a = buf[from + i].toDouble()
            val b = buf[from + i + lag].toDouble()
            num += a * b; d1 += a * a; d2 += b * b
        }
        val r = num / kotlin.math.sqrt(d1 * d2 + 1e-12)
        if (r > bestVal) { bestVal = r; bestLag = lag }
    }
    fun rAt(lag: Int): Double {
        var num = 0.0; var d1 = 0.0; var d2 = 0.0
        for (i in 0 until segLen) {
            val a = buf[from + i].toDouble()
            val b = buf[from + i + lag].toDouble()
            num += a * b; d1 += a * a; d2 += b * b
        }
        return num / kotlin.math.sqrt(d1 * d2 + 1e-12)
    }
    val ym = rAt(bestLag - 1); val y0 = bestVal; val yp = rAt(bestLag + 1)
    val shift = 0.5 * (ym - yp) / (ym - 2 * y0 + yp)
    val measured = (bestLag + shift).toFloat()
    val cents = 1200.0 * kotlin.math.log2(measured / exact.toDouble()).toFloat()
    val dbg = "R(f0)=%.4f".format(y0)
    val lnG = ln(loopGain.toDouble())
    val lnMille = ln(0.001)
    val dB60 = lnMille / lnG / SR.toDouble() * 1000.0
    println("  %8.2f Hz  n=%4d frac=%.3f  T=%.4f samp  cents=%+.2f  gain=%.4f damp=%.2f  peak=%.3f  %s".format(
        freq, n, frac, measured, cents, loopGain, loopDamp, peak, dbg))
    println("    -60dB 时间 ≈ %.0f ms".format(dB60))
}

fun main() {
    hdr("1) 低通响应（拾音器滚降 / 箱体断崖）")
    for (cfg in listOf(Triple(6200f, 0.62f, "CLEAN puLp"), Triple(4300f, 0.70f, "CRUNCH puLp"), Triple(3400f, 0.75f, "LEAD puLp"), Triple(7200f, 0.70f, "CLEAN cabLp"))) {
        val lp = LowPass(); lp.set(cfg.first, cfg.second)
        val at = listOf(100f, 1000f, cfg.first, cfg.first * 2, 15000f)
        val s = at.joinToString("  ") { "%.0fHz:%+.1fdB".format(it, db(lp.magnitudeAt(it))) }
        println("  %-12s fc=%.0f Q=%.2f | %s".format(cfg.third, cfg.first, cfg.second, s))
    }

    hdr("2) 中频峰（拾音器色彩）")
    for (cfg in listOf(Triple(2600f, 3.5f, "CLEAN 2.6k+3.5dB"), Triple(1700f, 5.0f, "CRUNCH 1.7k+5dB"), Triple(1300f, 6.5f, "LEAD 1.3k+6.5dB"))) {
        val pk = Peak(); pk.set(cfg.first, cfg.second, 1.0f)
        val s = listOf(200f, 500f, cfg.first, 5000f, 8000f).joinToString("  ") { "%.0fHz:%+.1fdB".format(it, db(pk.magnitudeAt(it))) }
        println("  %-16s | %s".format(cfg.third, s))
    }

    hdr("3) 高通（隔直流 / 低音收紧）")
    for (cfg in listOf(70f to "CLEAN", 85f to "CRUNCH", 105f to "LEAD")) {
        val hp = HighPass(); hp.set(cfg.first, 0.7f)
        val s = listOf(20f, 50f, cfg.first, 200f, 1000f).joinToString("  ") { "%.0fHz:%+.1fdB".format(it, db(hp.magnitudeAt(it))) }
        println("  %-7s fc=%.0f | %s".format(cfg.second, cfg.first, s))
    }

    hdr("4) tanhFast 与真实 tanh 的偏差")
    for (x in listOf(0.25f, 0.5f, 1.0f, 2.0f, 2.9f, 3.5f)) {
        val real = Math.tanh(x.toDouble()).toFloat()
        val fast = tanhFast(x)
        println("  x=%4.2f  tanh=%.6f  fast=%.6f  err=%.2e".format(x, real, fast, abs(real - fast)))
    }

    hdr("5) 标准调音六弦的延时线音高误差")
    val strings = listOf("E2" to 82.41f, "A2" to 110.00f, "D3" to 146.83f,
                         "G3" to 196.00f, "B3" to 246.94f, "E4" to 329.63f)
    for ((name, f) in strings) {
        println("  $name:")
        delayLinePitchError(f)
    }

    hdr("6) 包络：按住期间自然衰减（TonePlayer 同款公式）")
    var env = 1f
    val dt = 1000f / SR
    var ms = 0f
    var t20 = -1f; var t40 = -1f; var t60 = -1f
    while (ms < 9000f) {
        env *= 1f - (0.000035f * (1f + ms / 1000f))
        ms += dt
        val d = db(env)
        if (t20 < 0f && d <= -20f) t20 = ms
        if (t40 < 0f && d <= -40f) t40 = ms
        if (t60 < 0f && d <= -60f) t60 = ms
    }
    println("  env 到 -20dB: %.0f ms   -40dB: %.0f ms   -60dB: %.0f ms".format(t20, t40, t60))
    println("  (MAX_HOLD_MS 到达后转为释放，RELEASE_MS 260ms 线性归零)")

}
