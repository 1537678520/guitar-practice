# 变更记录

## v1.1.0 — 2026-12-07

开源首版。

**音频引擎**
- 公开 `audio/TonePlayer.kt`：Karplus-Strong 物理建模电吉他合成器（拨片激励 → 延时线 → 弦阻尼 → 非谐和全通 → 拾音器 → 箱头 → 4x12 箱体）。
- 三档音色 CLEAN / CRUNCH / LEAD，各自独立的滤波器与增益参数。
- 6 声部复音，单弦复用与最老 voice 抢占策略。

**工具**
- 新增 `tools/analyze_wav.py`：纯标准库频谱分析，支持 8/16/24/32 bit 与多声道，命令行传参。
- 新增 `tools/kotlin-dsp-sim`：在 JVM 上复算全部 biquad 系数、削波误差、延时线音高偏差、包络衰减，输出 `out/sim-report.txt`。

**文档**
- `docs/ENGINE.md` 信号链逐级说明
- `docs/PARAMETERS.md` 参数总表
- `docs/FINDINGS.md` 实测偏差与修法

**展示站点**
- 收纳 `web/`（中英双语静态站），移除原站点中的线上地址，改为示例域名。

**移除**
- 未收录 release keystore、服务器口令、部署脚本、UI dump 与构建副产物。

## v1.0 — 2026-11

原 App `com.guitar.practice` v1.0：练习 / 调音 / 节拍 / 音色四面板，Jetpack Compose + Miuix 0.9.0，minSdk 24 / targetSdk 36。
