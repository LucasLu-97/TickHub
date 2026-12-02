# 更新日志

## [1.0.11] - 2026-12-02

### 修复

- 头像冷启动首帧：新增与 URL 无关的 `current.png` 稳定本地头像，DataStore 冷 Flow 尚未回灌 `avatarUrl` 时也能直接显示图片，不再先闪字母。
- 头像缓存所有权：区分“精确 URL 缓存”和“当前账号兜底图”，只有精确命中才跳过网络，避免 URL 变化后一直显示旧图。
- 换账号头像残留：换账号清数据时同步清理头像内存与磁盘缓存；退出登录改为完整清理，不再只清磁盘。
- 头像磁盘治理：缓存最多保留 12 个文件并清理 30 天前的旧 URL 文件，避免长期运行后无限增长。
- 日志脱敏：设备码请求、轮询错误、派发失败与手动触发失败的日志不再写服务端原文，只记录错误 key 或未知标记。
- 共享网络客户端：头像下载改用 `GitHubApi.sharedAvatarClient()`，不再为了获取共享 OkHttp 实例而新建 API 对象。
- 签名密钥轮换：重新生成 100 年有效期的发布证书（`O=luxxcas`），本地安全备份并更新 CI 指纹断言与 Secrets；PKCS12 存储密码与 key 密码已对齐，避免重签构建失败；此版本覆盖原 1.0.11 产物，旧包需卸载后安装。
- 版本发布：目标版本 1.0.11，versionCode 1001200。

## [1.0.10] - 2026-12-02

### 变更

- 正式签名证书更新：改用新 keystore，主体为 `O = luxxcas, CN = TickHub`，有效期 100 年（至 2126-11-07），与 GitHub 用户名对齐。CI 发布证书指纹校验同步更新为新值。
- 版本发布：目标版本 1.0.10，versionCode 1001100。

> 升级提示：签名证书已更换，1.0.9 用户无法直接覆盖安装 1.0.10，需先卸载旧版。从 1.0.10 起新证书有效期 100 年，可长期稳定覆盖升级。

## [1.0.9] - 2026-12-01

### 修复

- 头像冷启动闪烁：头像改为内存 + 磁盘两级缓存，重进 App 时首帧直接从本地读图，不再先显示字母、等网络下载完再恢复图片；登出时清理磁盘头像，避免旧账户图片残留。

### 变更

- 包名迁移：applicationId 与 namespace 由 `com.lucas.tickhub` 改为 `com.luxxcas.tickhub`，与 GitHub 用户名 `luxxcas` 对齐。R8 keep 规则、CI 校验与文档同步更新。
- 仓库链接、设计文档中的旧用户名 `LucasLu-97` 统一改为 `luxxcas`。

> 升级提示：包名变更后，Android 会将其视为全新应用。若你已安装 1.0.8 或更早版本，需先卸载旧版再安装 1.0.9，本地规则与登录态无法直接迁移。签名证书保持不变，从 1.0.9 起可正常覆盖升级。

## [1.0.8] - 2026-12-01

### 修复

- 401 后台闹钟链：后台触发遇到 401 时同步清理登录态并收敛后续闹钟，不再让失效 token 留下待触发链。
- pending retry 闹钟：保留在途重试的 `retryAt` / `retryFailedWfIds`，进程恢复后只重试真正失败的工作流。
- 提交后异常丢闹钟：规则提交路径异常时不再丢失已注册的闹钟与槽位状态。
- scan 异常提示：扫描请求失败时给出明确提示并保留上次结果，不再静默失败。
- 设备码错误映射：设备码授权失败映射为可重试文案，不再把错误响应当作授权成功。
- L10n 缺 key：补齐中英双语缺失文案，避免界面直接显示原始 key。
- 日志脱敏：导出日志前收敛敏感字段，分享前提示更明确。
- onAppReady 节流：前台就绪回调增加节流，避免重复初始化与旧状态回写。
- CancellationException：协程取消按取消处理，不再记录为失败或误触发重试。
- 手动触发错误态：手动「立即触发」失败写独立快照，不覆盖原规则的闹钟与槽位状态。
- TYPE_LABELS 去重：规则类型文案收敛为单一来源，消除重复定义。
- CI keep 断言：补上 data / datastore / work.impl / room 四条整包 keep 正向校验，防止 1.0.5 扫描后闪退回归。
- TokenStore lazy：改为惰性初始化，Keystore 异常时统一降级为内存态。
- AppGraph WhileSubscribed：UI 状态流改用 WhileSubscribed，无订阅者时停止后台收集。
- trim 异步：日志裁剪移到异步路径，避免阻塞主线程。
- HolidayRules 测试：新增节假日 guard 纯函数单测，覆盖调休补班与缺数据回退。
- 死代码清理：移除未使用的状态分支与冗余声明。
- 文档一致性：README / README_EN / 需求文档的版本、versionCode、测试清单与构建说明对齐 1.0.8。
- abiFilters 移除：项目无 native 依赖，删除无收益且有潜在风险的 `arm64-v8a` 过滤。
- CI 工具选型：aapt2 / apksigner 按版本排序取最新并打印版本，避免旧版工具误判。
- 版本发布：目标版本 1.0.8，versionCode 1000900。

## [1.0.7] - 2026-12-01

### 修复

- 扫描后闪退（真正根因）：`AppRepository.decodeFlow` 在 JSON 解码失败的 catch 里先 `dataStore.edit` 挂起再 `emit`，订阅者取消后触发 Flow exception transparency 崩溃。改为纯 `map`，catch 只返回空值，不再挂起或二次发射。
- 保留 1.0.6 的 R8 安全 keep、WAKE_LOCK 显式声明和无阻塞冷启动。

## [1.0.6] - 2026-11-30

### 修复

- 扫描后闪退：恢复 `data.**` / `androidx.datastore.**` / `androidx.work.impl.**` / `androidx.room.**` 的安全 keep；1.0.5 的过度收窄会让首次扫描写入 JSON 后反序列化失败，导致扫描完闪退、此后一进仓库页就闪退。
- 冷启动阻塞：移除 `SettingsState` 构造期的 `runBlocking`，stateIn 改用安全默认值并由 DataStore Flow 异步回灌。
- 权限声明：恢复 app 清单里的 `WAKE_LOCK` 显式声明，不再只依赖 WorkManager AAR 合并。
- 构建防线：移除“禁止整包 keep”的 CI 断言，避免再次为体积牺牲运行时正确性。

## [1.0.5] - 2026-11-30

### 修复

- 版本与签名校验：发布版本统一为 1.0.5（versionCode 1000600）；CI 用 `aapt2 dump badging` 断言 package / versionCode / versionName 与计算值一致，tag 构建增加发布证书 SHA-256 精确比对（只进 CI 日志，不写入 Release body），CHANGELOG 章节检查前置到构建前，APK 路径精确为 `app-release.apk` 并记录 `sha256sum`。
- 登录错误码：修正 GitHub OAuth 授权失败时的错误码解析与映射，失败给出可重试提示，不再把错误响应当作授权成功。
- 多仓库编辑：修复多仓库勾选与编辑状态的串扰，局部刷新不再清空其它仓库已勾选的工作流。
- 刷新 finally：扫描与下拉刷新在 finally 分支正确释放刷新标志位，异常路径不再卡住后续刷新。
- 启动阻塞：冷启动不再被同步读取与初始化阻塞，首帧呈现更快。
- dispatch IO：`workflow_dispatch` 调用切换到 IO 调度器，避免阻塞主线程。
- StateFlow：UI 状态收敛为 StateFlow，避免重复收集与旧值回写导致的状态抖动。
- 假日缓存：节假日数据继续按当前年 + 次年两年维护，刷新写入后即时失效旧缓存，跨年切换不再沿用上一年的日期判断。
- RunTracker：结果追踪只查询未结束的 run，404 / 410 及时收敛，通知显示实际追踪到的工作流数量。
- R8：收窄过宽 keep，删除 data / datastore / work.impl / room 整包 keep，仅保留 serializer / companion / WorkDatabase_Impl / WorkManagerInitializer / InputMerger 等精确入口；去除重复 keepattributes；保留 `-dontobfuscate` 并记录取舍。
- resConfigs：`resourceConfigurations` 限定为 `en` 与 `zh-rCN`，裁剪其它语言资源。
- 合规：移除清单中冗余的 WAKE_LOCK 声明；BootReceiver 去掉 `android:permission` 但保留 `exported="true"`；FileProvider 路径改为 `filesDir/logs`；新增 `THIRD_PARTY_NOTICES.md` 汇总第三方许可。
- 构建清理：删除不存在的 androidTest 依赖与 `testInstrumentationRunner`、未使用的 `ui-tooling-preview` 与未被直接引用的 `lifecycle-runtime-ktx`，清理版本目录中失效的别名。
- 测试：补齐 `ApiResultTest.kt` 等 JVM 单测覆盖；文档中的测试数量改为“以实测为准”。

## [1.0.4] - 2026-11-30

### 修复

- 节假日年份窗口：只维护当年与次年两年数据；次年公告未发布时按普通日历日处理（周末休息、工作日上班），不再探测 year+2 或长时间冻结规则。
- 同槽重复触发：同一 plannedAt 的去重窗口从 20 秒扩大到 10 分钟，并增加进程内在途槽位互斥；实测 26 秒间隔的重复 alarm/WorkManager 重投不再造成二次签到。
- 设置图标：设置页签改用 Lucide 开源的 6 齿线条 `settings` 图标，描边微调后与其他三个页签保持一致。
- 签名校验兼容：CI 同时接受新旧 apksigner 证书输出格式（`Signer #1 certificate DN` / `V2 Signer: certificate DN`），避免 runner 升级导致误判。

## [1.0.3] - 2026-11-29

### 修复

- workflow_dispatch tag 绕过：任何手动触发一律走 debug 签名的 dev 构建，即使指定 tag ref 也不创建 Release；versionCode 改为算出最终值后统一校验 Int32 上限。
- 换账号数据隔离：切换 GitHub 账号后清空上一账号的仓库勾选、规则与触发日志，避免跨账号数据混用。
- 假日开关语义：手动关闭再开启节假日开关视为强制重新拉取，不再沿用旧缓存。
- 部分勾选刷新：扫描结果合并时保留未刷新仓库的勾选状态，局部刷新不再把已勾选工作流清空。
- 漂移迟到误判：多时间点规则启用随机漂移后，迟到补跑按实际触发时间匹配槽位，不再把迟到触发误判为已完成。
- 异常重试子集：重试只覆盖真正失败的工作流，异常响应不再回退到触发全部工作流。
- 跨账号 / 仓库改名：仓库 owner/name 变更后按稳定 ID 匹配规则与日志，不再因改名丢失关联。
- 限流纯函数与测试：把 403 / secondary rate limit 判定抽成纯函数并补充单测，普通权限错误不再被误判为限流。
- SwipeableCard 误进多选：左滑删除时不再误触长按进入多选，手势状态互斥。
- 表单错误语言 / 清理：表单校验错误改为可翻译 key，切换语言即时生效；规则编辑关闭时清理残留错误状态。
- ONCE 编辑：一次性规则改到未来日期后重新启用，不再停留在 COMPLETED 永不触发。
- L10n 缺 key：补齐中英双语缺失的文案 key，避免界面显示原始 key 名。
- 通知渠道描述：新增 `tickhub_alert`（`IMPORTANCE_HIGH`）渠道用于登录失效与执行失败，常规结果仍走 `tickhub_run_result`。
- 头像采样：头像加载按 `inSampleSize` 采样并增加有界 LRU 缓存，切换账号时立即清除旧头像。
- PermissionState 死代码：移除未使用的权限状态分支，统一前台返回时的权限刷新入口。

## [1.0.2] - 2026-11-29

### 修复

- 调度迟到补跑：闹钟迟到时按实际触发时间重新计算槽位，不再把迟到触发误判为已完成而吞掉下一次。
- 手动失败快照：手动「立即触发」失败时保存独立快照，不再写回覆盖规则原有的闹钟与槽位状态。
- POST 误判：修正 POST 触发响应被误判为 GET 扫描结果的问题，避免工作流状态与触发记录错位。
- catchUp 突发：设备恢复后的补跑改为按间隔节流，避免一次性涌入大量 dispatch 触发 GitHub 限流。
- 仓库拖拽崩溃：仓库页拖拽排序时列表被并发刷新导致索引越界崩溃，已加锁并稳定索引。
- 编辑失效工作流：编辑规则时若选中的工作流已被远端删除，现在提示并回退选择，不再保存失效 ID。
- 退出登录确认：设置页退出登录增加二次确认，避免误触清空 token 与本地状态。
- 状态栏图标：修正通知小图标在深色主题下显示为白色方块的问题。
- 日志隐私：新增分享前隐私提示，日志仍可能含用户名和私有仓库名。
- TokenStore 落盘：Keystore 不可用时的内存降级不再尝试写入 DataStore，杜绝 token 明文落盘。
- 403 限流：区分 secondary rate limit 与普通权限错误，避免整页扫描失败。
- 备份键清理：损坏 DataStore JSON 写入 backup key，退出登录时清除。
- 节假日缓存：节假日数据刷新后及时失效旧缓存，跨年切换不再短暂沿用上一年的日期判断。
- 设备码错误：设备码授权返回错误时给出可重试提示，不再把失败当作已授权。
- CI 门禁 / 并发 / SDK / 权限：签名守卫收窄到 tag 构建产物任务（仅 tag 构建拒绝 debug 签名产物），versionCode 解析失败即抛异常，keystore 延迟到签名前解码；workflow 增加同 ref 并发取消、30 分钟超时、顶层只读权限（仅 Release 步骤可写）、移除废弃的 sdkmanager 安装步骤并改用 runner 自带 SDK 37、十进制版本算术与 Int32 溢出保护、Release 覆盖上传并由 GitHub 自动判定 latest；手动触发改走 debug 签名的 dev 构建，正式密钥仅用于 tag push。

## [1.0.1] - 2026-11-29

### 修复

- 法定工作日规则不再因次年节假日数据未发布而整年停留在探测状态。
- 手动触发与自动触发并发时不再写回旧规则快照，避免槽位被覆盖后规则停摆。
- 部分工作流在远端被删除后，规则会裁剪失效的工作流 ID，不再持续产生 404。
- 下拉刷新遇到 401 立即清除登录态，不再显示“刷新成功”但 token 已失效。
- TokenStore 在 Keystore 运行时异常时统一降级为内存态，登录、登出和 401 清理不再崩溃。
- 重试子集失效时不再回退到全部工作流，避免重复触发已成功的工作流。
- 多时间点规则启用随机漂移时，相邻槽位不再被漂移吞掉。
- 节假日 guard 改用实际触发时间判断，避免接近午夜的槽位漂移跨日后误判。
- GitHub 403 区分限流与权限拒绝，GET 扫描增加有限重试。
- 通知权限被拒后设置页提供明确提示和恢复入口；返回前台时权限状态会刷新。
- 手动触发增加去重，扫描与下拉刷新互斥，避免重复 dispatch 和规则误取消。
- 错误信息改为可翻译的 key + args，语言切换后不再冻结在旧语言。
- 日期选择器跨月时自动夹取日期，避免滚轮索引越界。
- 损坏的 DataStore JSON 会写入 backup key，避免下一次写入静默丢失用户数据。

### 优化

- 冷启动数据使用一次性读取作为初值，消除空态闪烁。
- 日志页在 IO 线程读取文件，并且只渲染最近 500 行。
- 通知 ID 分段避开固定 ID；通知渠道名随语言更新。
- 清理未使用的启动图标资源，源码树只保留实际使用的图标。
- CI tag 严格白名单校验，run 脚本参数经 env 传递。
- apksigner 校验不再被宽松的 `|| true` 架空；R8 keep 校验去掉宽松 fallback。
- release 底层任务强制检查签名密钥，不再回退 debug 签名。
- Gradle wrapper 固定 SHA-256；GitHub Actions 固定到 commit SHA。

## [1.0.0] - 2026-11-29

- 对外基线版本。
- GitHub OAuth Device Flow 登录，内置公开 Client ID。
- 仓库与工作流扫描、规则管理、精确闹钟调度、断网等待、失败重试、错过补跑。
- 法定节假日与法定工作日规则，节假日数据按需拉取并自动清理旧年份。
- 执行结果追踪、真实耗时统计与通知。
- Kotlin / Compose / DataStore / WorkManager / OkHttp 架构，R8 瘦身，CI 自动签名发布。
