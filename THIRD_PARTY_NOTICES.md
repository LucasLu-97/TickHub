# 第三方声明 / Third-Party Notices

TickHub 使用了以下第三方组件。本项目自身以 [Apache License 2.0](LICENSE) 开源；各第三方组件按其各自许可分发。

## Lucide Icons — ISC License

项目中的 `ic_settings_outlined.xml` 图标源自 Lucide（settings 图标），按 ISC 许可使用。

```
ISC License

Copyright (c) 2026 Lucide Icons and Contributors

Permission to use, copy, modify, and/or distribute this software for any
purpose with or without fee is hereby granted, provided that the above
copyright notice and this permission notice appear in all copies.

THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES
WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR
ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF
OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.
```

项目链接：<https://github.com/lucide-icons/lucide>

## Apache License 2.0 依赖

以下依赖（含其传递依赖）以 Apache License 2.0 授权，许可证全文见 <https://www.apache.org/licenses/LICENSE-2.0>。

| 组件 | 项目链接 | 用途 |
| --- | --- | --- |
| Jetpack Compose / Material3 | <https://developer.android.com/jetpack/compose> · <https://developer.android.com/jetpack/androidx/releases/compose-material3> | UI 工具包与 Material Design 3 组件 |
| WorkManager / Room | <https://developer.android.com/jetpack/androidx/releases/work> · <https://developer.android.com/jetpack/androidx/releases/room> | 后台任务调度与本地数据库（经 WorkManager 传递引入） |
| OkHttp | <https://github.com/square/okhttp> | HTTPS 网络请求 |
| kotlinx.serialization | <https://github.com/Kotlin/kotlinx.serialization> | Kotlin 原生序列化 |
| security-crypto / Tink | <https://developer.android.com/jetpack/androidx/releases/security> · <https://github.com/google/tink> | Android Keystore 封装与加密原语 |
| Reorderable | <https://github.com/Calvin-LL/Reorderable> | Compose 列表长按拖拽排序 |

此外还使用了 Kotlin 标准库、Kotlinx Coroutines、AndroidX Core / Lifecycle / Activity / DataStore 等组件，均按其各自许可（Apache-2.0）分发。
