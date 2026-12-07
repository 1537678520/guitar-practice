# 安全说明

## 这个项目里不应该出现的东西

本仓库只包含音频引擎、工具与展示站点，**不包含**任何密钥或访问凭据。

如果你在历史提交或 Issue 里看到以下内容，请立刻私信维护者，不要在公开 Issue 里贴：

- `*.jks`、`*.keystore`、`keystore.properties`
- 服务器 IP、SSH 口令、API token
- 用户设备的 UI 层级 dump

## 关于已发布的 App

原 App `com.guitar.practice` 的签名密钥**不在**本仓库。如果你是从别处拿到了这个密钥文件，请注意：用它可以覆盖安装任何已发布版本——这类文件应当只保存在离线介质上。

## 报告问题

用 GitHub Security Advisory（仓库 → Security → Report a vulnerability）私下报告，不要开公开 Issue。
