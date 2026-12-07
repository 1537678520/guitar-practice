# 参与贡献

## 改音频引擎前

1. 先跑一遍基线：

   ```bash
   cd tools/kotlin-dsp-sim
   kotlinc BiquadSim.kt -include-runtime -d out/sim.jar
   java -jar out/sim.jar > out/sim-report.txt
   ```

2. 改完再跑一次，用 diff 对比。**任何超过 1 音分的音高偏移、超过 1 dB 的频响变化，都必须在 PR 里解释原因。**
3. 真机验证：至少在一台 Android 8（API 26）和一台 Android 14 上听 CLEAN/CRUNCH/LEAD 三档，确认无爆音、无啸叫、切换档位无 click。

## 代码约定

- `audio/TonePlayer.kt` 保持**单文件、零外部依赖**。它是给别人直接拷走的，不要引入 Miuix、Compose 或 kotlinx。
- 所有对外 API 保留旧签名（`play` / `stop`）不删，方便老调用点。
- 新增参数必须在 `docs/PARAMETERS.md` 里登记，并写清取值依据。
- 中文注释保留，但要讲"为什么"而不是"是什么"——源码里 `// 按音色设好这根弦的滤波器系数` 这种不用再写。

## 不要提交

- `*.jks` / `keystore.properties` / 任何口令
- 线上服务器的地址、账号
- 别人的 UI dump、截图里的个人信息
- `build/`、`out/`、`*.bak`（`.gitignore` 已覆盖，别用 `-f` 强推）

## 提交信息

```
<类型>: <一句话>

类型：feat / fix / docs / tools / perf / chore
```

例：`fix: 扣除低通群延迟以修正高音区音高偏高`
