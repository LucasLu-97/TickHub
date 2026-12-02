# TickHub

把手机变成 GitHub Actions 的定时任务调度中心。

[English](README_EN.md) · 简体中文

GitHub 的 `on.schedule` 在高峰期可能延迟甚至跳过。签到、定时同步、定时拉取这类任务，漏掉一次就很烦。

TickHub 是一个 Android App，把"什么时候触发"这件事放到你的手机上：到点调用 GitHub 的 `workflow_dispatch` 接口。工作流仍然写在 GitHub 仓库里，不用改逻辑；手机只负责按时把它叫醒。断网时会等待网络恢复，请求失败会重试，关机或离线期间错过的触发会在恢复后补跑。

## 为什么用它

- **本地调度**：支持每天、每周、每隔 N 天和一次性规则，也能配多个时间点、随机漂移和法定节假日。
- **离线不丢触发**：网络不可用时不会直接把这一次判成失败，联网后继续。
- **失败有追踪**：区分请求失败和工作流执行失败，重试链可以跟进。
- **错过可补跑**：设备关机或离线期间错过的触发，恢复后按规则补上。
- **结果可回看**：记录触发时间、HTTP 状态、工作流耗时和最终结果；结果追踪可按需开启。
- **单一触发源**：按说明关掉仓库里的 `on.schedule` 后，TickHub 就是唯一的定时入口。
- **排障不常驻**：调试日志默认关闭，遇到问题再打开。

## 快速开始

### 1. 先关掉仓库里的 `on.schedule`

如果你从模板复刻，或自己的仓库已经写了 `on.schedule`，先把它关掉。否则 GitHub 云端和 TickHub 会各触发一次，同一个任务一天跑两遍；签到类工作流尤其容易被目标站点判异常。

```yaml
on:
  # schedule:
  #   - cron: '0 0 * * *'   # 注释掉，或者整段删掉
  workflow_dispatch:
```

从上游同步后也检查一遍：合并可能把 `schedule` 带回来。

<details>
<summary>让 agent 帮你改</summary>

把下面这段发给 Claude、Codex、Cursor 等 coding agent：

```text
请检查这个 GitHub 仓库中的所有工作流文件，关闭 on.schedule（包括 cron），只保留 workflow_dispatch。另建一个独立工作流，只负责定期检测上游更新：发现更新后合并到当前分支，合并后再次关闭被带回的 schedule；触发仓库里原本由 schedule 驱动的工作流时，统一走这个独立入口，并按原时间表通过 workflow_dispatch 或 workflow_call 依次触发。先给我看 diff，确认后再提交。
```

</details>

### 2. 安装 APK

到 [Releases](https://github.com/luxxcas/TickHub/releases) 下载最新版本，需要 Android 8.0 以上。各版本改动见 [CHANGELOG.md](CHANGELOG.md)。

> 从 1.0.9 起包名改为 `com.luxxcas.tickhub`；1.0.11 重新生成了正式签名证书。若你装过 1.0.10 或旧 1.0.11，必须先卸载再安装当前 1.0.11（签名不同，无法直接覆盖；卸载会清空本地规则与登录态）。从当前新 1.0.11 起，后续同签名版本可正常覆盖升级。

### 3. 登录 GitHub

打开 App，点"使用 GitHub 登录"。浏览器会显示设备码，在 GitHub 官方页面输入并授权，再切回 App。

授权页显示应用名是"GitHub CLI"是正常的，这里用的是 GitHub 官方公开的 Client ID。

### 4. 打开必要权限

到「设置」页开启：

- 忽略电池优化 / 电池无限制
- 自启动
- 允许设置精确闹钟

国产 ROM 上这几项很关键。没打开的话，App 被划掉后台后闹钟可能不会响。

### 5. 选工作流并建规则

到「仓库」页扫描，展开仓库，勾选要触发的工作流。可以先点"立即触发"试一下通不通。

到「规则」页新建规则，选择工作流、设定时间和周期，需要的话加随机漂移。一条规则可以配多个时间点。

### 6. 查看结果

「历史」页会显示每次触发的状态、HTTP 结果和用时。工作流最终跑成功还是失败，可以在开启结果追踪后回看。

## 到点没触发？

先在「设置」里打开「调试日志」，复现一次，再到日志页导出。

日志会记录闹钟注册与触发、网络等待、每次请求的状态码。它不含 token 和设备码，但可能有 GitHub 用户名、仓库名和工作流名；发给别人前先看一眼。

调试日志默认关闭，只有你打开时才会写文件。

## 卡片怎么操作

- 左滑卡片，出现删除图标后点图标删除，点卡片取消。
- 长按卡片进入多选，顶部会出现全选、删除、取消。
- 长按拖拽手柄可以排序，顺序会保存。

## 隐私与安全

token 保存在 Android Keystore 里，不写进日志，也不上传到任何地方。App 只在规则触发时向 GitHub 发 HTTPS 请求。签到或其他任务的结果通知，仍由你仓库里的工作流自己负责。

OAuth Client ID 使用的是 GitHub 官方公开值，不是密钥，可以直接使用。

## 自己构建

打 tag 后推送，GitHub Actions 会自动跑单测、校验 R8 keep 规则、签名并发布 APK。签名密钥放在仓库 Secrets 里。

```bash
git tag v1.0.11 && git push origin v1.0.11
```

也可以在 Actions 页手动触发，产出测试用的 artifact。手动触发走 dev 构建路径：release variant 使用 debug 签名（不碰正式密钥），版本号带 `-dev` 标记且 versionCode 很低，产物名也含 `dev`；仅供调试。由于签名与正式版不同，安装前请先卸载当前版本（无法直接覆盖安装）。

本地构建需要 Android SDK。正式签名需要 4 个环境变量（密钥只放在本地/CI Secrets，不要提交进仓库）：

| 环境变量 | 说明 |
| --- | --- |
| `KEYSTORE_BASE64` | 正式 keystore 的 base64 内容，产物任务会解码到 `app/build/tickhub-release.p12` |
| `KEYSTORE_PASSWORD` | keystore 密码 |
| `KEY_PASSWORD` | 私钥密码 |
| `KEY_ALIAS` | 私钥别名 |

`KEYSTORE_TYPE` 可选，默认 `PKCS12`。缺少签名环境变量时正式产物任务会直接失败，避免产出错误签名的 APK；`./gradlew test` 等非产物任务不要求密钥。

```bash
export KEYSTORE_BASE64='<正式 keystore 的 base64>'
export KEYSTORE_PASSWORD='<keystore 密码>'
export KEY_PASSWORD='<私钥密码>'
export KEY_ALIAS='<私钥别名>'
./gradlew assembleRelease \
  -PversionName=1.0.11 -PversionCode=1001200 \
  -PgithubClientId=<你的 GitHub OAuth Client ID>
```

本地调试可加 `-PtickhubDevBuild=true`：release variant 改用 debug 签名，不触碰正式密钥，版本号带 `-dev` 且 versionCode 很低，仅供调试。签名与正式版不同，安装前请先卸载当前版本。

```bash
./gradlew assembleRelease -PtickhubDevBuild=true \
  -PversionName=1.0.11-dev-local -PversionCode=1 \
  -PgithubClientId=<你的 GitHub OAuth Client ID>
```

## 文档

需求、架构、数据模型、API 契约和迁移说明都在 [`docs/TickHub-开发需求文档.md`](docs/TickHub-开发需求文档.md)。

## 许可

本项目以 [Apache License 2.0](LICENSE) 开源。
