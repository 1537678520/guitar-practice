# 引擎信号链逐级说明

对应源码：`audio/TonePlayer.kt`
凡是标注的数值都与源码里的常量一致，改源码时请同步改这里。

## 0. 线程与缓冲

```
AudioTrack(MODE_STREAM, PCM_16BIT, 44100 Hz, MONO)
  bufferSizeInBytes = CHUNK * 4 * 4      // CHUNK = 256 样本 → ≈ 23 ms 的硬件缓冲
  渲染线程 TonePlayerRender, Thread.MAX_PRIORITY
```

- **为什么是常驻而不是每次 new**：老实现每按一次弦 `new AudioTrack()`，初始化要几十毫秒，表现为"第一下吞音"。常驻后声卡永不断流，按下那一刻就能出块。
- **为什么 CHUNK＝256**：256 / 44100 ≈ 5.8 ms，一块一写；再小会让 `AudioTrack.write` 调用过密，在低端机上更容易出现毛刺。
- **线程优先级**：`MAX_PRIORITY` 是为了让写块不被 GC 或 UI 抢占；注意 Android 上这个优先级需要自己兜底，系统不保证。

## 1. 激励：拨片撞弦

```kotlin
val rnd   = Random(v.freq.toInt() * 7919 + 13)   // 固定种子：同频同弦音色稳定
val bright = 0.86f - 0.42f * thickNorm           // 越细的弦激励越亮
val pickPos = 0.13f + 0.10f * thickNorm          // 拨弦位置：越粗越靠近中段
line[i] = lp * sin(PI * t) * posBoost * strength
```

三件事决定了"这是拨片不是正弦淡入"：

1. **噪声而非正弦**：延时线里塞的是低通白噪声，天然包含宽频成分，弹拨瞬间的"啪"来自这里。
2. **两端乘 sin 半窗**：避免延时线首尾突变产生咔哒声。
3. **梳状增益 `posBoost`**：`1 + 0.35·cos(2π·pickPos·i)` 模拟拨弦点造成的梳状滤波——靠近琴桥偏亮、靠近中段偏圆，这是真实吉他"拨弦位置改变音色"的来源。

`thickNorm = (thickness - 1.2) / 3.4`，即 `thickness` 取值域 1.2 ~ 4.6。

## 2. 环路：Karplus-Strong + 三处修正

每样本的处理（`fillBuffer` 内）：

```kotlin
// ① 读延时线（线性插值分数延时）
readPos = writePos - lineLen - readFrac
delayed = line[i0] + (line[i1] - line[i0]) * frac

// ② 反馈一阶低通 = 弦阻尼
loopLp += loopDamp * (delayed - loopLp)
looped  = loopLp * loopGain

// ③ 一阶全通 = 非谐和色散
apOut = inharm * apIn + apX1 - inharm * apY1
line[writePos] = apOut
```

三者各有分工：

| 环节 | 缺少时的听感 | 参数 |
|---|---|---|
| 分数延时 | 音高只能落在整数采样点上，低音区误差可达几十音分 | `readFrac = (SR/freq) - lineLen` |
| 一阶低通 | 所有谐波等速衰减，听起来像风琴 | `loopDamp`、`loopGain` |
| 一阶全通 | 谐波是整数倍 → 电子味；真实刚性弦泛音偏高 → 金属味 | `inharm` |

### 参数如何随弦变化

```kotlin
freqNorm  = ((freq - 80) / 900).coerceIn(0, 1)
thickNorm = ((thickness - 1.2) / 3.4).coerceIn(0, 1)

loopGain = 0.9993 - 0.0055 * freqNorm - 0.0012 * thickNorm
loopDamp = 0.24 + 0.46 * thickNorm + 0.24 * freqNorm
inharm   = 0.00010 + 0.00022 * thickNorm
```

- `loopGain` 越小衰减越快：高音（`freqNorm` 大）衰减快，符合真实琴弦。
- `loopDamp` 越大低通越松：粗弦更闷，符合直觉。
- `inharm` 只有粗弦明显：细弦足够接近理想弦，粗弦的刚性更明显。

## 3. 拾音器

每档音色三枚 biquad 串联：

| 档 | 低通 | 中频峰 | 高通 | 想表达 |
|---|---|---|---|---|
| CLEAN | 6200 Hz Q0.62 | 2600 Hz +3.5 dB Q1.1 | 70 Hz Q0.7 | 单线圈，亮、干净 |
| CRUNCH | 4300 Hz Q0.70 | 1700 Hz +5.0 dB Q0.95 | 85 Hz Q0.7 | 双线圈，中频厚、微过载 |
| LEAD | 3400 Hz Q0.75 | 1300 Hz +6.5 dB Q0.9 | 105 Hz Q0.75 | 高增益，窄频带、中频突出 |

这三组数值的响应曲线由 `tools/kotlin-dsp-sim` 第 1–3 段验证，例如 LEAD 档在 15 kHz 处已衰减 **-34.7 dB**，可有效抑制高增益下的刺耳感。

> **滤波器状态必须逐弦独立**。如果 6 个 voice 共用一个 biquad 实例，多弦同时发声会互相调制出互调失真——这是很多玩具合成器的通病。

## 4. 箱头：前级增益与非对称削波

| 档 | drive | outGain | asymBias |
|---|---|---|---|
| CLEAN | 1.0 | 0.62 | 1.00 |
| CRUNCH | 4.2 | 0.50 | 1.12 |
| LEAD | 11.0 | 0.40 | 1.18 |

```kotlin
var pre = s * drive * 3.2f
pre = if (pre >= 0f) pre else pre * asymBias        // 负半周多压一点 → 偶次谐波 → 暖
var amp = tanhFast(pre)
amp /= tanhFast(drive * 3.2f * 0.55f)               // 削波掉音量，补回来
```

`tanhFast` 是有理近似：

```kotlin
x * (27 + x²) / (27 + 9x²)   // 当 |x| > 3 直接截到 ±1
```

实测与 `Math.tanh` 的最大误差 **2.0e-2**（在 x≈2 处），对 16 bit 输出（LSB = 3e-5）完全够用，而省掉了 Double 往返。

## 5. 箱体 4x12

```kotlin
cab = cabP1 → cabP2 → cabP3 → cabLp → cabHp
```

三个 `Peak` 放共振峰（低频"鼓"，高频"塑料感"），`cabLp` 做高频断崖，`cabHp` 隔直流。以 CRUNCH 为例：105 Hz +3.5 dB、430 Hz +2.5 dB、1650 Hz +2.0 dB，再在 4600 Hz 处低通，就是典型 4x12 封闭箱的轮廓。

## 6. 包络

```kotlin
if (releasing)                          env -= dtMs / RELEASE_MS     // 线性 260 ms
else if (elapsed > MAX_HOLD_MS)         releasing = true             // 8 s 强制收音
else                                    env *= 1 - (3.5e-5 * (1 + elapsed/1000))  // 逐渐加速的指数衰减
```

- 按住越久，衰减越快（`1 + elapsed/1000` 让系数随时间线性增长）——模拟弦能量耗散。
- 实测：**-20 dB 在 996 ms，-40 dB 在 1641 ms，-60 dB 在 2156 ms**。

## 7. 复音与抢占

`pickVoice` 的三级策略：

1. 同一根弦已在发声 → 复用它（重新激励，表现为"再弹一次"）
2. 有空闲 voice → 用它
3. 都在响 → 抢 `elapsed` 最大的（最老的）那个

第 1 条很关键：没有它，快速连弹同一根弦会瞬间吃光 6 个 voice，其它弦就没声音了。

## 8. 对外 API

```kotlin
TonePlayer.press(stringIndex, freq, thickness = 2.8f)
TonePlayer.release(stringIndex)
TonePlayer.pluck(stringIndex, freq, thickness = 2.8f)
TonePlayer.stopAll()
TonePlayer.shutdown()
TonePlayer.setTone(TonePlayer.Tone)
TonePlayer.toggleTone()

// 兼容旧调用点
TonePlayer.play(context, freq)   // = pluck(freqHash(freq), freq)
TonePlayer.stop()                // = stopAll()
```

`press / pluck` 都会做 20 Hz ~ 5000 Hz 的频率合法性检查，越界只打日志不抛异常——UI 层给错参数不应让 App 崩。
