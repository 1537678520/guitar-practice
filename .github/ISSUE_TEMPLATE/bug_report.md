---
name: 问题报告
about: 报告音色、爆音、崩溃或工具报错
labels: bug
---

**设备与系统**
- 机型：
- Android 版本：
- 音色档位：CLEAN / CRUNCH / LEAD
- 输出方式：外放 / 耳机 / 蓝牙

**现象**
（例如：按住 6 弦 E2 超过 3 秒后出现断续；切换档位时有一声"咔"）

**复现步骤**
1.
2.
3.

**DSP 校验输出**
如果是音色参数问题，请附上 `tools/kotlin-dsp-sim/out/sim-report.txt` 的对应段落。

**日志**
```
adb logcat -s TonePlayer
```
