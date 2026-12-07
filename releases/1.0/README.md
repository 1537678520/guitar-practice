# Guitar Practice v1.0 安装包

| 项 | 值 |
|---|---|
| 文件名 | `guitar-practice-1.0.apk` |
| 包名 | `com.guitar.practice` |
| 版本 | versionName 1.0 |
| 大小 | 7.2 MB (7,475,729 字节) |
| SHA-256 | `2e657dd3925328ee23a74c4ac8d83bf97df7e12256546539337546e062041cdf` |
| MD5 | `6dd71d7af4962b8d7a2d118737e5e7be` |
| 架构 | arm64-v8a / armeabi-v7a / x86 / x86_64 |
| 签名 | v1 (JAR 签名，`META-INF/CERT.RSA`) |
| minSdk / targetSdk | 24 / 36 |

**权限**：`RECORD_AUDIO`（调音拾音）、`MODIFY_AUDIO_SETTINGS`、`FOREGROUND_SERVICE`、`WAKE_LOCK`。
不联网、无广告、无统计。

## 校验

```bash
sha256sum guitar-practice-1.0.apk
# 对照上表，不一致就不要安装
```

## 安装

```bash
adb install -r guitar-practice-1.0.apk
```

或把文件传到手机后点击安装（需允许「安装未知应用」）。

> 这个包是用原项目的 release keystore 签的。如果你之前装过同包名的版本，签名必须一致才能覆盖升级——
> 那个 keystore **不在**本仓库里。
