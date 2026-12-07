# 参考录音

`guitar_ref.wav` 是为对拍合成音而录的参考电吉他片段，原为 44.1 kHz / 16 bit / 单声道、15.64 s。

为控制仓库体积，这里存的是**降采样到 22.05 kHz** 的版本（先做一阶低通抗混叠再 2:1 抽取，未做抖动量化）：

```
duration = 15.64 s
format   = PCM 16 bit, 22050 Hz, mono
peak     = 7389 (0.23 full scale)
```

它只用于验证分析工具能跑通，不代表合成器的目标音色（原录音电平较低，主要用于看频段分布与频谱重心）。

## 用法

```bash
python3 tools/analyze_wav.py samples/guitar_ref.wav
```

22.05 kHz 采样率意味着分析上限是 11.025 kHz，`analyze_wav.py` 里 12000–16000 Hz 与 16000–22050 Hz 两个频段读数为 0，属正常现象。
