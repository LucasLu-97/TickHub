# TickHub

用手机上的闹钟触发 GitHub Actions。

[English](README_EN.md) · 简体中文

## 它解决什么

GitHub 的 `on.schedule` 在高峰期经常延迟甚至跳过。如果你靠它做每日签到、定时拉取这类任务，就会时不时漏掉一次。

TickHub 把定时这件事挪到手机上：到点由系统闹钟唤醒，调用 GitHub 的 `workflow_dispatch` 接口触发你的工作流。断网了会等网络恢复，失败了会重试，关机期间错过的会补上。触发完还能看到工作流真正跑了多久、成功还是失败。

换句话说，GitHub 上那个工作流还是照常写，只是"什么时候跑"这件事改由你的手机说了算。

## 先做一件事：关掉仓库自带的定时任务

如果你是从别人那里复刻（fork）或克隆这个仓库，或者自己的仓库里本来就写了 `on.schedule`，请把它关掉：

```yaml
on:
  # schedule:
  #   - cron: '0 0 * * *'   # 注释掉，或者整段删掉
  workflow_dispatch:
```

不关的话，GitHub 云端和你的手机会各触发一次，同一个任务一天跑两遍。签到类工作流重复跑可能被目标站点判异常。

后续从上游同步更新也一样——每次合并完记得回头检查一遍 `schedule` 有没有被带回来。

**不想手动改？** 把下面这段直接发给 Claude、Codex、Cursor 之类的 agent，让它替你做：

> 帮我把这个 GitHub 仓库里所有工作流文件中的 `on.schedule`（含 `cron`）全部关掉，只保留 `workflow_dispatch`。同时新建一个独立的工作流，专门定期检测上游仓库更新：发现更新就自动合并到我当前的分支，合并后再次检查并关掉被上游重新带进来的 `schedule`，最后用这个独立工作流作为统一入口，按原来的时间表依次触发仓库里那些原本由 schedule 触发的工作流（用 `workflow_dispatch` 或 `workflow_call`）。改完给我看 diff，确认没问题再提交。

这样手机上装的 TickHub 就是唯一的调度入口，云端那套自动检测更新的机制也不会和它抢着触发。

## 安装

到 [Releases](https://github.com/LucasLu-97/TickHub/releases) 下载最新的 APK 安装。需要 Android 8.0 以上。

如果你装过旧版本（包名 `com.lucaslu.tickhub`），先卸载再装新的。两个版本同时装在手机上会各自触发一次签到。

## 上手步骤

1. **登录**：打开 App，点「使用 GitHub 登录」，浏览器会显示一个设备码，在 GitHub 官方页面输入并授权，再切回 App。授权页显示应用名是「GitHub CLI」是正常的，用的是 GitHub 官方公开的 Client ID。
2. **给权限**：到「设置」页开启「电池无限制」「自启动」「精确闹钟」。国产 ROM 上这三步不做，划掉后台后闹钟就不会响。
3. **选工作流**：到「仓库」页扫描，展开仓库，勾选你要触发的工作流。可以先点「立即触发」试一下通不通。
4. **建规则**：到「规则」页新建，选工作流、设定时间和周期，需要的话加随机漂移。一个规则可以配多个时间点。
5. **看结果**：到「历史」页看每次触发的状态和用时。

到点没触发时，到「设置」页打开「调试日志」，复现一次，然后回到日志页导出。日志里记录了闹钟注册与触发、网络等待、每次请求的状态码。日志不含 token 和设备码，但可能有你的用户名和仓库名，发给别人之前看一眼。

调试日志默认关闭，只有你打开时才写文件。

## 卡片怎么操作

- 左滑卡片，出现删除图标，点图标删除，点卡片取消。
- 长按卡片进入多选，顶部会出现全选、删除、取消。
- 长按拖拽手柄可以拖动排序，顺序会保存。

## 隐私

token 存在 Android Keystore 里，不写进日志，也不上传到任何地方。App 只在触发时向 GitHub 发 HTTPS 请求。签到本身的结果还是走你仓库原本的推送渠道。

调试日志不含 token 和设备码，但可能包含 GitHub 用户名、仓库名、工作流名。分享前确认一下接收方是谁。

本项目以 [Apache License 2.0](LICENSE) 开源。OAuth Client ID 是 GitHub 官方公开值，不是密钥，可以直接用。

## 自己构建

```bash
git tag v1.0.0 && git push origin v1.0.0
```

GitHub Actions 会自动跑单测、校验 R8 keep 规则、签名并发布 APK。签名密钥放在仓库 Secrets 里。

也可以在 Actions 页手动触发，产出测试用的 artifact。这种测试包版本号很低，如果手机上已经装了正式版，需要用 `adb install -r -d <apk>` 允许降级安装，或者先卸载。

本地构建需要 Android SDK：

```bash
./gradlew assembleRelease \
  -PversionName=1.0.0 -PversionCode=1000100 \
  -PgithubClientId=<你的 GitHub OAuth Client ID>
```

## 文档

需求、架构、数据模型、API 契约和迁移说明都在 [`docs/TickHub-开发需求文档.md`](docs/TickHub-开发需求文档.md)。
