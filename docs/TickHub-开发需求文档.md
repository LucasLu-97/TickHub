# TickHub 1.0.10 设计文档

| 项目 | 内容 |
| --- | --- |
| 项目 | TickHub，Android 端 GitHub Actions 定时任务调度中心 |
| 版本 | 1.0.10 |
| 仓库 | <https://github.com/luxxcas/TickHub> |
| 包名 | `com.luxxcas.tickhub` |
| 运行环境 | Android 8.0 / API 26 及以上 |
| 技术栈 | Kotlin、Jetpack Compose、DataStore、WorkManager、OkHttp、kotlinx.serialization |
| 发布形态 | GitHub Actions 自动签名 APK，通过 Releases 分发 |
| 测试 | JVM 单测，数量以实测为准，CI 全量执行 |

这份文档描述**当前系统如何工作**，面向接手开发、排障或二次修改的人。用户安装与使用说明以根目录 `README.md` / `README_EN.md` 为准。

---

## 1. 项目定位

GitHub 的 `on.schedule` 在高峰期可能延迟或跳过。对签到、同步、定时拉取这类任务来说，漏掉一次就会影响结果。

TickHub 把「什么时候触发」放到 Android 设备上：按本地规则调用 GitHub 的 `workflow_dispatch` API。GitHub 上的工作流内容保持不变，手机只承担调度职责。

系统边界如下：

- TickHub 负责：登录授权、规则管理、定时唤醒、发起 dispatch、断网等待、失败重试、错过补跑、结果追踪与通知。
- TickHub 不负责：工作流内部业务逻辑、目标站点签到逻辑、GitHub 云端 cron 调度。
- 使用 TickHub 前必须关闭仓库里的 `on.schedule`，否则 GitHub 和手机会各自触发一次，造成重复运行。

---

## 2. 核心概念

| 概念 | 说明 |
| --- | --- |
| Rule | 一条调度规则，包含工作流、时间、周期、漂移和状态 |
| Workflow | GitHub Actions 工作流，由 `workflow_dispatch` 触发 |
| ScanSnapshot | 扫描得到的仓库与工作流清单 |
| TriggerLog | 一次触发的记录，包含计划时间、实际时间、HTTP 结果和后续 run 状态 |
| plannedAt | 规则计算出的基础触发时间，未加随机漂移 |
| effectiveFireAt | 实际注册到闹钟的时间，已应用随机漂移 |
| retryAt | 失败后下一次重试的唤醒时间，持久化保存 |
| retryFailedWfIds | 一次多工作流触发中真正失败的工作流集合，重试只覆盖它们 |
| isMakeup | 标记这次触发是错过后的补跑 |
| isManual | 标记这次触发来自「立即触发」，不能吞掉原定的定时槽位 |

规则类型：

- `ONCE`：一次性
- `DAILY`：每天
- `WEEKLY`：每周指定星期
- `EVERY_N_DAYS`：每隔 N 天
- `LEGAL_WORKDAY`：法定工作日（含调休上班日）
- `LEGAL_HOLIDAY`：法定节假日
- `WEEKDAYS`：兼容旧持久化数据的别名，等价于普通周一至周五

规则状态：`ENABLED`、`DISABLED`、`PAUSED`、`COMPLETED`。

触发状态：`SUCCESS`、`FAILED`、`SKIPPED`、`MAKEUP`。

---

## 3. 总体架构

```text
UI / Compose
  Screen、ViewModel、L10n、通知入口
        |
        v
UI 组合根 AppGraph  ---- 进程基础设施 AppServices
        |                       |
        v                       v
AppUseCases              DispatchEngine / AlarmScheduler
        |                       |
        +-------> AppRepository <-------+
                       |
        +--------------+--------------+
        |                             |
   RuleEngine (纯函数)          HolidayCalendar
        |                             |
        +---------> GitHubApi <-------+
                       |
                  GitHub REST API
```

分层职责：

| 层 | 目录 | 职责 |
| --- | --- | --- |
| data | `app/src/main/java/com/lucas/tickhub/data` | 数据模型、DataStore 持久化、Token 存储、节假日 DTO |
| domain | `.../domain` | 无 Android 依赖的纯逻辑，主要是 `RuleEngine` |
| network | `.../network` | OkHttp 封装、GitHub REST 调用、响应 DTO |
| repository | `.../repository` | 状态聚合、数据一致性、节假日缓存、状态迁移 |
| scheduler | `.../scheduler` | 精确闹钟、BootReceiver、WorkManager Worker、触发状态机 |
| ui | `.../ui` | Compose 界面、ViewModel、UI 状态与交互 |
| util | `.../util` | 日志、通知、双语文本、震动反馈 |
| di | `.../di` | `AppServices` 进程级基础设施与 `AppGraph` UI 组合根 |

`AppServices` 是进程级单例，持有同一份 `GitHubApi`、`TokenStore`、`AppRepository`、`AlarmScheduler` 和 `DispatchEngine`。`AppGraph` 复用这些实例，只补充 UI 状态和业务用例。后台入口（BootReceiver、WorkManager Worker）也通过 `AppServices` 获取依赖，避免各自构造第二套引擎。

401 未授权通过 `AppServices.authExpiredListener` 回调 UI：后台触发遇到 401 时，前台登录态也会立即同步，而不依赖某个特定引擎实例。

---

## 4. 登录与授权

采用 GitHub OAuth Device Flow，默认内置 GitHub CLI 的公开 Client ID，用户无需预先创建 OAuth App。

流程：

1. App 调用 `POST https://github.com/login/device/code` 获取 `device_code` 和 `user_code`。
2. 用户在浏览器打开 `verification_uri`，输入 `user_code` 并授权。
3. App 轮询 `POST https://github.com/login/oauth/access_token`，拿到 `access_token`。
4. 获取用户信息，token 存入 Android Keystore。

要点：

- OAuth Client ID 是公开值，不是密钥。
- token 不写入日志，不上传，只用 HTTPS 请求 GitHub。
- Keystore 不可用时降级为当前进程内存态，并给出明确提示，不明文落盘。
- 401 会清空登录态并回调 UI，避免后台已经失效而前台仍显示已登录。

---

## 5. 仓库与工作流扫描

扫描入口在「仓库」页：

1. `GET /user/repos?affiliation=owner&per_page=100&page=N`，分页读取用户仓库。
2. 对每个标记管理的仓库调用 `GET /repos/{owner}/{repo}/actions/workflows`，分页读取工作流。
3. 合并到 `ScanSnapshot`，保留用户勾选状态。

一致性处理：

- 网络请求失败时保留上次扫描结果，并标记失败，不把「没查到」当作「已删除」。
- 只有成功返回的工作流列表才用于判断远端已删除。
- 确认删除工作流时，同时清理依赖它的规则并取消对应闹钟。
- 扫描有分页上限，避免异常仓库数量导致无限请求。

---

## 6. 调度引擎

### 6.1 闹钟与 Worker

- 使用 Android `AlarmManager` 的精确闹钟能力注册触发点。
- `DispatchReceiver` 接收闹钟广播，启动 `DispatchWorker`。
- `BootReceiver` 在开机后重新校准规则与闹钟。
- WorkManager 承担后台执行和重试调度，规则状态持久化在 DataStore，进程死亡后仍能恢复。

一条规则可以配置多个 `timeSlots`。`RuleEngine.computeNextFire()` 找出所有槽位中最接近的下一个时间点；`applyDrift()` 基于规则 ID 和基础时间计算确定性漂移，保证同一槽位重启后偏移不变。

### 6.2 触发状态机

`DispatchEngine` 是唯一触发入口。每次触发按以下顺序处理：

1. 校验规则仍启用、token 有效、工作流仍存在。
2. 对节假日规则执行前置 guard：没有日历数据或日期不匹配时直接 `SKIPPED`，不能误签。
3. 调用 `workflow_dispatch`。
4. 记录 `TriggerLog`，包含 plannedAt、firedAt、HTTP 状态、错误 Key 与参数。
5. 成功则推进规则到下一次触发；失败则按错误类型决定是否重试。

关键约束：

- 请求失败与工作流执行失败分开处理：前者有重试机会，后者由结果追踪层反映。
- 重试只针对 `retryFailedWfIds` 中的工作流，不重复触发已经成功的部分。
- `retryAt` / `retryPlannedAt` 持久化，避免进程重启后丢失重试链。
- 一次性规则在保存时校验日期和当天剩余时间，过期规则不会成为永不触发的僵尸。
- 手动「立即触发」使用伪规则 ID，不能覆盖原定闹钟。
- 结果追踪按用户开关启用；关闭时轮询立即收敛，不空转。

### 6.3 结果追踪

`RunTrackerWorker` 根据 `TriggerLog.runIds` 查询 GitHub Actions run 状态：

- 只查询已记录且尚未结束的 run。
- 404 / 410 表示 run 不存在，停止追踪；其他错误按有界策略处理。
- 完成后更新日志、真实耗时和结束状态，并发送结果通知。
- 通知文案会显示实际追踪到的工作流数量，而不是把所有选中工作流都算进去。

---

## 7. 法定节假日

`HolidayCalendar` 位于 repository 层，数据源为 `NateScarlet/holiday-cn`，由国务院公告生成。

设计要点：

- 应用不内置固定年份数据。用户首次开启法定节假日规则后才会拉取。
- 每次刷新尝试当前年和次年；任一年成功都算部分成功，但只有当前年有数据才通知「成功」。
- 用户手动关闭再开启节假日开关，视为强制重新拉取。
- 成功拉取后只保留 `当前年` 与 `次年` 两年数据，旧年份和更远年份自动清理。自 1.0.4 起缓存窗口由原先的四年收窄为两年，不再拉取或探测 year+2 及更远年份（核对源码 `HolidayCalendar.refresh()` 的 `targets = listOf(nowYear, nowYear + 1)` 与 `keepRange`）。
- 次年法定节假日公告可能到年末才发布；未发布时次年按普通日历日处理：周末休息、工作日上班，不再进入 30 天探测。
- 刷新结果通过通知明确显示年份。
- 新数据到位后重新计算节假日规则的下一次触发；有在途重试的规则跳过，避免覆盖 retry 闹钟。

`RuleEngine` 的节假日 guard 是硬约束：

- `LEGAL_HOLIDAY`：有该年数据时必须日期命中；该年数据未发布时按普通日历的周末处理。
- `LEGAL_WORKDAY`：有该年数据时按法定工作日（含调休周末）；未发布时按普通周一至周五处理。
- 只有当前年数据缺失才进入 30 天后探测；没有数据时扫描不到下一次触发不代表规则完成，规则保持 `ENABLED` 并等待补数据。

---

## 8. 通知

通知渠道：

- `tickhub_run_result`：`IMPORTANCE_DEFAULT`，不静默、不响铃打扰，承载常规执行结果与节假日刷新。
- `tickhub_alert`：`IMPORTANCE_HIGH`，用于登录失效与执行失败，需要更及时地提醒用户。

配置：

- small icon：`ic_notif_small`，黑白时钟剪影。
- 主题色：`#58A6FF`。
- 不使用 `setLargeIcon`，通知列表由系统展示应用图标。
- 节假日刷新通知带年份，手动与自动刷新文案区分。
- 执行结果通知区分成功、失败、未确认；登录失效与执行失败走 `tickhub_alert` 渠道。

---

## 9. 数据持久化

所有业务数据使用 DataStore 持久化，不依赖 Room。

主要存储：

| 数据 | 内容 |
| --- | --- |
| snapshot | 仓库与工作流扫描结果 |
| rules | 规则列表及闹钟、重试状态 |
| logs | 触发历史与结果追踪字段 |
| settings | 主题、语言、排序、开关、调试日志等 |
| holiday_data_json | 多个年份的节假日数据 |
| holiday_fetched_years | 已成功拉取的年份集合 |
| token | Android Keystore，不进 DataStore 明文 |

序列化使用 `kotlinx.serialization`。解析失败时按空数据处理并写一条 DataIntegrity 日志，不让应用崩溃。

---

## 10. GitHub API 契约

| 用途 | 方法与路径 |
| --- | --- |
| 设备码 | `POST https://github.com/login/device/code` |
| 换取 token | `POST https://github.com/login/oauth/access_token` |
| 当前用户 | `GET https://api.github.com/user` |
| 用户仓库 | `GET /user/repos` |
| 工作流列表 | `GET /repos/{owner}/{repo}/actions/workflows` |
| 触发工作流 | `POST /repos/{owner}/{repo}/actions/workflows/{id}/dispatches` |
| run 列表 | `GET /repos/{owner}/{repo}/actions/workflows/{id}/runs` |
| 单个 run | `GET /repos/{owner}/{repo}/actions/runs/{runId}` |
| 节假日数据 | `NateScarlet/holiday-cn` 原始 JSON |

所有请求使用 OkHttp，统一注入 Authorization Header。错误响应解析为 `ErrorBody`，保留真实 HTTP 状态码用于排障。

---

## 11. UI 与交互

主要页面：

- 登录页：设备码授权入口。
- 仓库页：扫描、展开、勾选工作流、立即触发。
- 规则页：规则列表、编辑、启停、排序。
- 历史页：触发记录、状态、耗时、导出调试日志。
- 设置页：权限引导、语言、主题、节假日、结果追踪、调试日志、退出登录。

交互约定：

- 左滑卡片出现删除图标，点图标删除，点卡片取消。
- 长按卡片进入多选，顶部出现全选、删除、取消。
- 长按拖拽手柄排序，顺序持久化。
- 中英双语通过 `L10n` / `L10nCompose` 统一处理，核心 L10n 不依赖 Compose。

---

## 12. 低功耗与性能

- 精确闹钟只在规则需要时注册，不常驻轮询 GitHub。
- 结果追踪有上限，任务完成后立即停止。
- 调试日志默认关闭，只有用户主动打开才写文件。
- 节假日数据按需拉取并清理旧年份。
- release 构建启用 R8 shrink 与资源裁剪；`-dontobfuscate` 的取舍：放弃混淆带来的额外体积压缩与逆向门槛，换取可读堆栈和反射稳定性。序列化 serializer / companion、WorkDatabase_Impl、WorkManagerInitializer、InputMerger 等框架反射入口靠精确 keep 规则保护，避免误删导致启动崩溃；过宽的整包 keep 已收窄。
- `abiFilters`：项目没有 native 依赖，1.0.10 起不再声明 `arm64-v8a` 过滤，避免无收益的 ABI 限制带来的兼容与构建风险。
- `resourceConfigurations` 限定为 `en` 与 `zh-rCN`，裁剪其它语言的翻译资源。
- 后台与 UI 共享同一套依赖实例，避免重复初始化。

---

## 13. 构建与发布

版本约定：

- 对外版本：`1.0.10`
- `versionCode`：`1001100`
- Android namespace 与 applicationId 均为 `com.luxxcas.tickhub`

CI 工作流 `.github/workflows/build-release.yml`：

1. 检出代码，配置 JDK 21 与 Gradle。
2. 执行 `./gradlew :app:test`。
3. 校验 R8 keep 规则完整（含 1.0.5 闪退相关的四条整包 keep 正向校验），并检查 CHANGELOG 章节存在（前置到构建前）。
4. 构建 release APK，产物路径精确为 `app/build/outputs/apk/release/app-release.apk`。
5. 用 `aapt2 dump badging` 断言 package / versionCode / versionName 与 CI 计算值一致；用 `apksigner` 验证签名：tag 构建拒绝 debug 签名产物并精确比对发布证书 SHA-256，手动触发的 dev 构建则要求 debug 签名；同时把 `sha256sum` 写入 CI 日志（不写入 Release body）。
6. 打 tag 时创建或更新 Release，上传签名 APK。

签名密钥保存在仓库 Secrets，不进入源码。

发布正式版：

```bash
git tag v1.0.10 && git push origin v1.0.10
```

手动触发 Actions 走 dev 构建路径：release variant 使用 debug 签名，不接触正式密钥；版本号带 `-dev`、versionCode 很低，产物名也含 `dev`。仅供调试，签名与正式版不同，安装前请先卸载当前版本（无法直接覆盖安装）。

本地构建：

```bash
./gradlew assembleRelease \
  -PversionName=1.0.10 -PversionCode=1001100 \
  -PgithubClientId=<你的 GitHub OAuth Client ID>
```

本地正式签名 release 构建需要 `KEYSTORE_BASE64` 等签名环境变量，缺失时产物任务会直接失败，避免产出错误签名的 APK；`./gradlew test` 等非产物任务不要求密钥。本地调试可加 `-PtickhubDevBuild=true`，release variant 改用 debug 签名，不触碰正式密钥。

---

## 14. 测试

JVM 单测数量以实测为准，分布在：

- `RuleEngineTest.kt`：基础周期、多时段、漂移、一次性规则校验。
- `RuleEngineHolidayTest.kt`：法定节假日/工作日、缺数据探测、跨年行为。
- `HolidayRulesTest.kt`：节假日 guard 纯函数——调休补班、有数据时周末不回退放假、缺数据时按普通日历处理。
- `ApiResultTest.kt`：403/429 限流判定与设备码终态错误码纯函数。
- `TransitionApplierTest.kt`：规则状态迁移、补跑与重试，含手动触发不覆盖 pending retry。
- `RepositoryPureTest.kt`：排序、日志裁剪与仓库改名同步等纯函数。
- `DispatchPolicyTest.kt`：触发策略与边界条件。
- `L10nTest.kt`：文案占位符替换与双语模板格式化。
- `RuleTypeLabelsTest.kt`：规则类型文案覆盖全部类型（含废弃别名）。

domain 层不依赖 Android，因此可直接单测。scheduler 与 repository 的关键状态迁移通过纯函数与可测策略类拆出。

---

## 15. 排障

到点未触发：

1. 在设置页打开「调试日志」。
2. 复现一次触发。
3. 到日志页导出。
4. 检查闹钟注册、网络等待、HTTP 状态码、规则状态变化。

日志不包含 token 和设备码，但可能包含 GitHub 用户名、仓库名和工作流名。分享前请确认接收方。

国产 ROM 必须开启：

- 自启动
- 忽略电池优化 / 电池无限制
- 允许设置精确闹钟

否则 App 被划到后台后，闹钟可能无法唤醒。

---

## 16. 已知边界

- 用户必须关闭仓库 `on.schedule`，否则云端与手机双触发。
- 节假日数据依赖上游发布，次年数据在公告发布前可能不可用；应用不会猜测法定日期。
- GitHub API 有速率限制，仓库过多或扫描过频可能触发限流。
- 精确闹钟权限被系统拒绝时，触发精度无法保证。
- 当前分发 signed APK，不提供 AAB/商店版本。
- 测试包版本号低于正式版，不能覆盖安装正式版。

---

## 17. 维护入口

| 需求 | 优先修改位置 |
| --- | --- |
| 新增规则类型 | `domain/RuleEngine.kt`、`data/Models.kt`、`ui/RuleEditScreen.kt` |
| 修改调度时机 | `scheduler/AlarmScheduler.kt`、`scheduler/DispatchEngine.kt` |
| 调整重试策略 | `scheduler/DispatchEngine.kt`、`repository/AppRepository.kt` |
| 修改节假日来源 | `repository/HolidayCalendar.kt`、`network/GitHubApi.kt` |
| 调整通知 | `util/NotificationHelper.kt`、`res/drawable/ic_notif_small.xml` |
| 新增 GitHub API | `network/GitHubApi.kt`、对应 DTO |
| 改文案或语言 | `util/L10n.kt`、`util/L10nCompose.kt` |
| 改 Release 说明 | `.github/workflows/build-release.yml` |
| 改用户使用说明 | `README.md`、`README_EN.md` |
