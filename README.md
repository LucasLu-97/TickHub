# TickHub

[![CI](https://github.com/luxxcas/TickHub/actions/workflows/build-release.yml/badge.svg)](https://github.com/luxxcas/TickHub/actions/workflows/build-release.yml)
[![Release](https://img.shields.io/github/v/release/luxxcas/TickHub)](https://github.com/luxxcas/TickHub/releases)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Android%208%2B-green.svg)](#quick-start)

[English](README_EN.md) · 简体中文

**把手机变成 GitHub Actions 的本地定时调度中心。**

GitHub 的 `on.schedule` 在高峰期可能延迟或跳过。TickHub 把“什么时候触发”放到你的手机上：到点调用 GitHub 的 `workflow_dispatch`。工作流仍然写在 GitHub 里，不需要改逻辑。

## 为什么需要 TickHub

- **本地调度**：每天、每周、每隔 N 天、一次性规则，支持多个时间点、随机漂移和法定节假日。
- **不惧断网**：网络不可用时等待恢复，而不是直接把本次触发判成失败。
- **错过可补跑**：关机、离线或 App 被清理后恢复时，按规则补上遗漏的触发。
- **失败可追踪**：区分请求失败和工作流执行失败，重试只覆盖真正失败的工作流。
- **结果可回看**：记录触发时间、HTTP 状态、耗时和最终结果。
- **单一触发源**：关闭仓库里的 `on.schedule` 后，TickHub 是唯一的定时入口。
- **默认低耗**：没有常驻轮询；调试日志默认关闭。

## 快速开始

### 1. 关闭仓库里的 `on.schedule`

如果仓库已经有 `on.schedule`，先注释掉或删除。否则 GitHub 云端和 TickHub 会各触发一次。

```yaml
on:
  # schedule:
  #   - cron: '0 0 * * *'
  workflow_dispatch:
```

从上游同步后也检查一遍，合并可能把 `schedule` 带回来。

<details>
<summary>让 coding agent 帮你改</summary>

```text
请检查这个 GitHub 仓库中的所有工作流文件，关闭 on.schedule（包括 cron），只保留 workflow_dispatch。另建一个独立工作流，只负责定期检测上游更新：发现更新后合并到当前分支，合并后再次关闭被带回的 schedule；触发仓库里原本由 schedule 驱动的工作流时，统一走这个独立入口，并按原时间表通过 workflow_dispatch 或 workflow_call 依次触发。先给我看 diff，确认后再提交。
```

</details>

### 2. 安装

从 [Releases](https://github.com/luxxcas/TickHub/releases) 下载最新 APK，需要 Android 8.0 以上。

> 当前 1.0.11 重新签名过，旧版无法直接覆盖安装。请先卸载旧版本，再安装当前 1.0.11。卸载会清空本地规则和登录态。

### 3. 登录 GitHub

打开 App，点击“使用 GitHub 登录”，在浏览器输入设备码并在 GitHub 官方页面授权，然后切回 App。

授权页显示应用名是 “GitHub CLI” 属于正常现象，本项目使用 GitHub 官方公开 Client ID。

### 4. 打开必要权限

在「设置」页开启：

- 忽略电池优化 / 电池无限制
- 自启动
- 允许设置精确闹钟

国产 ROM 上尤其重要；未开启时，App 被清理后台后闹钟可能不会响。

### 5. 选择工作流并建规则

在「仓库」页扫描并选择要管理的工作流，可以先点“立即触发”验证连通性。

在「规则」页创建规则，选择工作流、时间和周期，按需添加随机漂移。一条规则可以包含多个时间点。

### 6. 查看结果

「历史」页记录每次触发的状态、HTTP 结果和用时。开启结果追踪后，还能回看 GitHub Actions run 的最终状态。

## 工作原理

```mermaid
flowchart LR
    A[AlarmManager / 手动触发] --> B[WorkManager]
    B --> C[DispatchEngine]
    C --> D[GitHub workflow_dispatch API]
    D --> E[RunTracker]
    E --> F[历史与通知]
    G[(DataStore)] <--> C
    G <--> F
```

- **DataStore 是业务真相源**：规则、触发记录、扫描结果和设置都持久化在本地。
- **AlarmManager 只负责到点唤醒**：闹钟丢失不会永久停摆，启动、开机、时区变化后会自愈。
- **WorkManager 负责后台执行**：网络约束、重试和进程死亡恢复由它兜底。
- **状态迁移集中处理**：调度、重试、补跑和手动触发不会互相覆盖。

## 适用边界

- 需要一台 Android 8.0+ 设备，并允许精确闹钟和后台运行。
- 数据只保存在本机，不提供云同步；卸载会清空本地规则与登录态。
- 任务本身仍然运行在 GitHub Actions 上；TickHub 只负责按时触发和追踪。
- 对秒级精度、服务端高可用有硬要求的场景，仍应使用 GitHub 原生 `on.schedule` 或自有调度服务。

## 排障

到「设置」打开「调试日志」，复现一次，再到日志页导出。日志会记录闹钟注册与触发、网络等待、每次请求的状态码。

日志不含 token 和设备码，但可能包含 GitHub 用户名、仓库名和工作流名；分享前请检查。调试日志默认关闭，只有打开时才会写文件。

## 卡片操作

- 左滑卡片，点击出现的删除图标删除；点卡片取消。
- 长按卡片进入多选，顶部出现全选、删除、取消。
- 长按拖拽手柄排序，顺序会保存。

## 隐私与安全

- token 保存在 Android Keystore，不写入日志，不上传。
- App 只在规则触发时向 GitHub 发 HTTPS 请求。
- OAuth Client ID 是 GitHub 官方公开值，不是密钥。
- 调试日志默认关闭，可随时导出并手动检查。

## 项目结构

```text
app/src/main/java/com/luxxcas/tickhub/
├── data/        数据模型、DataStore、TokenStore
├── di/          依赖图与进程级服务容器
├── domain/      纯规则引擎与节假日判定
├── network/     GitHub OAuth 与 REST API
├── repository/  状态聚合、缓存、状态迁移
├── scheduler/   闹钟、WorkManager、派发与结果追踪
├── ui/          Compose 页面、ViewModel、UI 状态
└── util/        日志、通知、多语言等工具
```

`domain` 不依赖 Android，因此可直接 JVM 单测；`scheduler` 与 `repository` 的关键状态迁移也拆成了可测的纯函数或策略类。

## 参与开发

需要 JDK 21 和 Android SDK。

```bash
./gradlew :app:test
./gradlew :app:assembleRelease -PtickhubDevBuild=true \
  -PversionName=1.0.11-dev-local -PversionCode=1
```

`-PtickhubDevBuild=true` 使用 debug 签名，不会触碰正式密钥，仅供本地调试。正式发布由 tag 推送触发 GitHub Actions，自动跑单测、校验关键 R8 keep 规则、签名并发布。

更多设计、数据模型与发布说明见 [`docs/TickHub-开发需求文档.md`](docs/TickHub-开发需求文档.md)。

## 许可

本项目以 [Apache License 2.0](LICENSE) 开源。第三方依赖许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
