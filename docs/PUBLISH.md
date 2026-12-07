# 展示站点发布说明

## 线上地址

**https://1537678520.github.io/guitar-practice/**

## 结构

```
main 分支
  web/index.html       ← 站点源文件（改这里）
  web/privacy.html
  web/assets/*.webp|svg

gh-pages 分支（发布用，内容 = web/ 的拷贝）
  index.html
  privacy.html
  assets/
```

GitHub Pages 源：`gh-pages` 分支 `/` 根目录，构建方式 legacy（不需要 Actions）。

## 为什么不用 main /docs

GitHub Pages 只接受两个源：`/` 和 `/docs`。本仓库的 `docs/` 已经放了工程文档（ENGINE/PARAMETERS/FINDINGS/CI），
把站点塞进去会把文档全部公开成网页，不符合预期，所以改用 `gh-pages` 分支。

## 为什么不用 Actions 部署

推送用的 classic PAT 只有 `repo` scope，GitHub 拒绝任何包含 `.github/workflows/` 的推送
（需要 `workflow` scope）。改用 `gh-pages` 分支后完全绕开这个限制。

## 更新站点的步骤

```bash
cd /root/workspace/guitar-practice
# 1. 先改 web/ 下的文件并提交到 main
git add web && git commit -m "docs: 更新展示站点" && git push

# 2. 把 web/ 同步到 gh-pages 分支
git worktree add -B gh-pages /tmp/ghp
rm -rf /tmp/ghp/* && cp -r web/. /tmp/ghp/
cd /tmp/ghp && git add -A && git commit -m "deploy: 站点更新"
git push origin GH_PAGES_BRANCH
cd - && git worktree remove /tmp/ghp
```

推送后 30–60 秒生效，Pages 会自动重建。

## 自定义域名（可选）

如果以后用 `lorelai.cn` 之类：
1. 在 `web/` 里放 `CNAME` 文件，内容为裸域名
2. DNS 加一条 CNAME 指向 `1537678520.github.io`
3. 同步到 `gh-pages` 分支
4. 仓库 Settings → Pages 里勾上 Enforce HTTPS

## 注意

- 站点里 `com.guitar.practice`、截图等都随仓库一起公开（MIT）。
- 原来的线上 IP 与服务器口令**没有**进入任何分支，已替换为示例域名。
- `gh-pages` 是发布分支，不要在上面直接改，改了下次同步会被覆盖。
