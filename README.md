# Guitar Practice · 手机里的电吉他

**这个仓库不是一个完整的 Android App，而是一套"用代码从零合成电吉他音色"的音频引擎 + 配套的展示站点 + 一组可复现的分析工具。**

原项目 `com.guitar.practice` v1.0 是一个 Jetpack Compose 写的电吉他练习 App：屏幕上竖排六根弦，按住发声；另有调音器、节拍器、音色切换。App 的 UI 层没有随仓库开源，这里公开的是它最有价值的部分 —— **手机端实时电吉他合成器**，以及这套音色是怎么被设计、验证、调出来的。

```
一根弦的信号链（全部由代码实时计算，无任何采样包）

  拨片噪声脉冲
    → Karplus-Strong 延时线（长度 = 采样率 / 基频，带线性插值分数延时）
    → 一阶低通反馈（弦阻尼：高音衰减更快）
    → 一阶全通（非谐和色散：给泛音一点"金属味"）
    → 拾音器（二阶低通 + 中频峰 + 高通）
    → 箱头（前级增益 → 非对称 tanh 软削波 → 中频提升）
    → 4x12 箱体（三个共振峰 + 高频断崖 + 隔直流）
    → 总线累加
```

## 它做到了什么

| 指标 | 实现方式 | 实测（见 `tools/kotlin-dsp-sim/out/sim-report.txt`） |
|---|---|---|
| 零素材 | 无 WAV/OGG 采样，纯数学生成 | 仓库内不含任何音频素材（`samples/` 只有一段用于对拍的参考录音） |
| 低延迟 | 常驻 `AudioTrack` + 常驻渲染线程，256 样本一块（≈5.8 ms） | 按下即出声，不等 buffer 满 |
| 复音 | 6 个独立 voice，每弦独立延时线/滤波器状态 | 最多 6 音同时发声，互不串扰 |
| 三档音色 | CLEAN / CRUNCH / LEAD，各自独立的拾音器与箱体系数 | 高频滚降 6200/4300/3400 Hz，中频峰 2.6k+3.5dB / 1.7k+5dB / 1.3k+6.5dB |
| 逐弦音色 | 弦粗细 `thickness` 参与谐波配比、阻尼、激励亮度 | 粗弦更厚、收得更快；细弦更亮、延音更长 |

> 说明：上表右列数字都由仓库内 `tools/kotlin-dsp-sim` 跑出来，可自行复现；没有"大概觉得好听"这类描述。

## 快速开始

### 1. 把引擎接进你自己的 Android 工程

```bash
# 只需要一个文件
cp audio/TonePlayer.kt  app/src/main/java/com/your/app/audio/
```

```kotlin
import com.guitarpractice.audio.TonePlayer

// 按住发声
TonePlayer.press(stringIndex = 0, freq = 82.41f, thickness = 4.6f)   // 6 弦 E2
// 松开收音
TonePlayer.release(0)
// 拨一下（不用按住）
TonePlayer.pluck(stringIndex = 5, freq = 329.63f, thickness = 1.4f)  // 1 弦 E4
// 切音色
TonePlayer.setTone(TonePlayer.Tone.LEAD)
// 退出页面
TonePlayer.stopAll()   // 只停弦
TonePlayer.shutdown()  // 释放引擎与 AudioTrack
```

包名改成你自己的即可，没有其他依赖。`minSdk 24`，`AudioTrack.Builder` 在该版本可用。

### 2. 校验 DSP 参数（不需要手机）

```bash
cd tools/kotlin-dsp-sim
kotlinc BiquadSim.kt -include-runtime -d out/sim.jar   # 需要 JDK 17 + kotlinc
java -jar out/sim.jar
```

输出六段：低通/高通/中频峰的幅度响应、`tanhFast` 与真实 `tanh` 的偏差、六根弦的延时线音高偏差、包络衰减时间。

### 3. 分析参考录音的频谱

```bash
python3 tools/analyze_wav.py samples/guitar_ref.wav
```

纯标准库实现（`wave` + 自写 FFT），不依赖 numpy。用于对比合成音和真实电吉他的频段分布、频谱重心、低频基频峰。

### 4. 直接装 APK 试听

原 App 的 v1.0 安装包（`com.guitar.practice`，7.2 MB，Android 7.0+）：

**[⬇ guitar-practice-1.0.apk](https://github.com/1537678520/guitar-practice/releases/download/v1.1.0/guitar-practice-1.0.apk)**

SHA-256 `2e657dd3925328ee23a74c4ac8d83bf97df7e12256546539337546e062041cdf`，校验方法见 [releases/1.0/README.md](releases/1.0/README.md)。

### 5. 看展示站点

在线版：**https://1537678520.github.io/guitar-practice/**（GitHub Pages，`gh-pages` 分支）

本地版：

```bash
cd web && python3 -m http.server 8000
# 浏览器打开 http://localhost:8000
```

中英双语，右上角切换，选择记在 `localStorage` 的 `gp-lang` 键里。

> 发布机制：`main` 分支里是源码，`web/` 目录是站点源文件；发布时把 `web/` 的内容推到 `gh-pages` 分支根目录。
> 之所以不用「main 分支 /docs 目录」方案，是因为 `docs/` 已被工程文档占用。

## 仓库结构

```
guitar-practice/
├── audio/
│   └── TonePlayer.kt        # 电吉他合成引擎（单文件，无外部依赖）
├── tools/
│   ├── analyze_wav.py       # 频谱分析（纯 Python 标准库）
│   └── kotlin-dsp-sim/      # DSP 参数离线校验（JVM 可跑）
│       ├── BiquadSim.kt
│       └── out/sim-report.txt
├── web/                     # 展示站点（静态 HTML，无构建步骤）
│   ├── index.html
│   ├── privacy.html
│   └── assets/
├── samples/
│   └── guitar_ref.wav       # 参考录音（22.05 kHz 单声道，供分析对拍）
└── docs/
    ├── ENGINE.md            # 信号链逐级说明
    ├── PARAMETERS.md        # 全部可调参数与取值依据
    └── FINDINGS.md          # 实测发现与已知偏差
```

## 已知偏差（诚实记录）

- **音高不是绝对准的**：延时线走"整数长度 + 分数插值"，但反馈环里的一阶低通会带来额外相位延迟，实测 E2 偏高 **+3.8 音分**、E4 偏高 **+11.7 音分**（`tools/kotlin-dsp-sim` 第 5 段）。人耳对 10 音分以内基本无感，但需要严格音准时应当把 `loopDamp` 的相位延迟从 `lineLen` 里扣掉。详见 `docs/FINDINGS.md`。
- **包络比物理模型衰减快**：`loopGain ≈ 0.998` 意味着纯环路 -60 dB 只要 56–122 ms，实际延音主要由包络项撑住（约 2.1 s 到 -60 dB）。想更"吉他味"，应当把 `loopGain` 提到 0.999 以上再从别处抑制啸叫。
- **6 弦 82 Hz 在手机小喇叭上放不出来**，属于物理限制；原 App 里叠了一条高八度补偿支路，本仓库的引擎文件保留了该设计的注释但接口层未包含。

以上三条都是实测，不是猜测；改法写在 `docs/FINDINGS.md`。

## 许可

代码以 [MIT](LICENSE) 发布。`web/assets/` 下的截图来自原 App 真机截图，一并按 MIT 提供；`samples/guitar_ref.wav` 为项目自用参考录音。

## 致谢

- Karplus & Strong, *Digital Synthesis of Plucked-String and Drum Timbres* (1983) —— 延时线模型
- RBJ Audio EQ Cookbook —— 全部 biquad 系数
- 非对称软削波与箱体共振峰的参数取法参考了常见的箱膜喇叭模拟思路
