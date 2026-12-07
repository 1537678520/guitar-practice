# CI 配置

`ci.yml` 暂时没有放在 `.github/workflows/` 下：推送时使用的 classic PAT 只有 `repo` scope，
GitHub 拒绝任何包含 workflow 文件的推送。

恢复方式（任选一）：

1. 给 token 补上 `workflow` scope，然后把下面内容存成 `.github/workflows/ci.yml`；
2. 直接在 GitHub 网页端新建该文件（网页端不受 token scope 限制）；
3. 改用 GitHub App / SSH key 推送。

## ci.yml 内容

```yaml
name: CI

on:
  push:
    branches: [main]
  pull_request:

jobs:
  python-tools:
    name: analyze_wav.py 冒烟测试
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-python@v5
        with:
          python-version: '3.11'
      - name: 语法检查
        run: python -m py_compile tools/analyze_wav.py
      - name: 跑一遍参考录音
        run: python tools/analyze_wav.py samples/guitar_ref.wav > /tmp/report.txt && head -20 /tmp/report.txt

  kotlin-dsp:
    name: DSP 参数回归
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - uses: fwilhe2/setup-kotlin@main
      - name: 编译并运行
        working-directory: tools/kotlin-dsp-sim
        run: |
          mkdir -p out
          kotlinc BiquadSim.kt -include-runtime -d out/sim.jar
          java -jar out/sim.jar | tee out/sim-report.txt
      - name: 音高偏差阈值检查（不得超过 25 音分）
        working-directory: tools/kotlin-dsp-sim
        run: |
          python3 - <<'PY'
          import re, sys
          txt = open('out/sim-report.txt', encoding='utf-8').read()
          bad = [float(m) for m in re.findall(r'cents=([+-][\d.]+)', txt)]
          if not bad:
              sys.exit('没有读到音高数据')
          worst = max(abs(x) for x in bad)
          print(f'音高偏差最大值 {worst:.2f} 音分')
          if worst > 25:
              sys.exit(f'超过阈值：{worst:.2f} > 25 音分')
          PY
```
