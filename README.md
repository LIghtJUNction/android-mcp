# Android MCP

<!-- readmeter:views -->
![README](https://github.com/LIghtJUNction/gh-readmeter/releases/download/portfolio-readmeters/repo-1494349897.gif)![README views (estimated)](https://img.shields.io/github/downloads/LIghtJUNction/gh-readmeter/portfolio-readmeters/repo-1494349897.gif.svg?label=README+%E6%9F%A5%E7%9C%8B%E6%AC%A1%E6%95%B0%EF%BC%88%E4%BC%B0%E7%AE%97%EF%BC%89&style=flat-square&labelColor=24292f&color=087f70&displayAssetName=false)
<!-- /readmeter:views -->

Android MCP 把手机上的操作开放为 MCP 工具。你可以在手机上安装插件、确认授权，随时停用不再需要的工具。需要自己操作时，点「立即接管」暂停助手，只有你能从手机端交还控制权。

<p align="center">
  <a href="https://github.com/LIghtJUNction/android-mcp/releases/download/v1.1.0/android-mcp-1080p.mp4"><img src="https://github.com/LIghtJUNction/android-mcp/releases/download/v1.1.0/android-mcp-overview.gif" width="100%" alt="Android MCP 控制页，点击下载 48 秒完整演示"></a>
</p>

**[完整演示 · 48 秒 · 1080p60](https://github.com/LIghtJUNction/android-mcp/releases/download/v1.1.0/android-mcp-1080p.mp4)**　·　[下载 APK](https://github.com/LIghtJUNction/android-mcp/releases/latest)　·　[连接手机](#从手机连接)　·　[插件管理](#插件管理)　·　[插件 API](#插件-api-v1)

Android MCP 支持 Android 12 及以上版本。安装配套插件后，可在副屏操作已授权的应用。Core 采用 MIT 许可。当前源码支持从 ZIP 或公开 Git 仓库安装插件。上面的演示拍摄于 1.1.0，旧版本显示的是 APK 安装流程。

## 试用 ZIP 插件

1. 打开主界面的「插件管理」。本地文件选「导入 ZIP」，可以一次选多个包。网上发布的插件选「从 Git 安装」。
2. 核对工具组、来源、版本和 SHA-256。确认后，Core 将 ZIP 保存在私有目录里，Android 应用列表不会增加图标。
3. 打开「配置」，按需关闭工具或修改插件参数。保存后刷新客户端的工具列表。停用插件会阻止新调用，移除会删除本地副本。
4. 想自己开发插件，可以从 [Echo 示例](examples/zip-plugin) 开始。它只回显传入的文字，适合测试安装、配置和更新。

插件与服务共享 Android shell 权限。请从可信作者处取得校验值，确认后再导入。工具开关控制调用入口，不能隔离第三方代码。

## 夺舍 · 把主屏当前任务移到副屏

在 Android MCP 首页点「夺舍 · 每次验证」打开权限设置。按钮会显示当前策略。安装支持任务转移的副屏插件后，助手可以请求把主屏正在用的应用移到副屏，继续操作当前页面。普通的副屏启动命令不会抢走主屏应用。

| 手机端设置 | 请求到达时 |
| --- | --- |
| 每次验证（默认） | 点开通知，核对应用名和包名，通过系统指纹或锁屏凭据验证。也可在首页查看待处理请求。 |
| 自动批准 | 开启时需在手机上验证一次。之后，副屏授权范围内的应用可直接转移。 |
| 一律禁止 | 拒绝转移请求，不弹出验证提示。 |

每次授权只适用于这一次请求和对应的任务。手机锁屏、用户接管、更改策略或撤销应用权限都会使待用授权失效。请求等待 2 分钟，批准后 45 秒内有效。从控制页批准后，面板会自动收起。请让原应用保持在主屏前台。系统同时标记多个窗口可见时，只能移动主屏上当前获得焦点的应用。若同一应用有多个可见任务，先收起其他窗口。系统可能会按副屏尺寸重新布局页面。

配套插件提供四个操作。先调用 `android_background_transfer_request`，传入 `package`。用返回的 `id` 调用 `android_background_transfer_status` 查看状态，只有在 `approved` 时才调用 `android_background_transfer_apply`。移动成功会返回 `moved` 和 `displayId`。如需放弃，调用 `android_background_transfer_cancel`。停止该副屏时会尝试将原任务送回主屏。转移页面不代表授权发布或发送内容。

## 手机定位和虚拟摄像头

用 `location_status` 查看定位开关和模拟权限。用 `virtual_camera_status` 检查设备能否注册独立镜头。支持的设备可在同一镜头 ID 下切换图片、视频、网络流或外部送帧。详见[定位和虚拟摄像头的调用示例](docs/sensors.md)。

## 主屏引导与问答

要在主屏显示标记或提问，请允许 Android MCP 显示悬浮窗和发送通知，并解锁手机。调用 `guide_status` 检查 `ready`、`width`、`height` 和 `waiting`。这些工具只显示在主屏，不切换副屏。手动接管时暂停引导。使用标准输入输出时保持同一个服务进程，HTTP 可使用主端点或 `/mcp/guide`。

坐标从左上角 `(0,0)` 到右下角 `(1,1)`。例如，把像素坐标除以主屏宽高即可得到 `x` 和 `y`。图案和短提示不拦截触摸。每次显示至少间隔 3 秒，每分钟最多 15 次。显示时长 `durationMs` 默认 10000，可设为 1000 至 30000。

| 工具 | 用法 |
| --- | --- |
| `guide_draw` | `points` 是 2 至 128 个 `{"x":0.2,"y":0.4}` 组成的折线。画矩形或椭圆时，设 `shape` 为 `rect` 或 `ellipse`，只传两个对角点。 |
| `guide_arrow` | 从 `x,y` 指向 `toX,toY`。 |
| `guide_spotlight` | 聚焦 `x,y`，其余位置变暗。半径 `radius` 默认是短边的 0.15 倍。前三种工具都可指定 `color`，如 `#FF814A`。最多叠加 8 个标记。 |
| `guide_notify` | 用 `message` 显示一条短提示，无需回复。 |
| `guide_clear` | 清除标记和提示。已显示的问题仍可回答。 |
| `guide_ask` | 用 `question` 提问，用户最多回复 500 字。 |
| `guide_choose` | 用 `question` 和 2 至 8 个不同的 `options` 提问。默认单选，`multiple: true` 开启多选。用户选择后点提交。 |
| `guide_result`、`guide_cancel` | 按提问返回的 `id` 查询结果或撤回待答问题。 |

例如，先调用 `guide_choose`，将返回的 `id` 原样传给 `guide_result`。

```json
{"question":"下一步看什么？","options":["日志","设置","先停一下"],"timeoutMs":90000}
```

一次只能提一个问题，默认等待 90 秒，可将 `timeoutMs` 设为 10000 至 180000。返回 `pending` 时建议至少等 3 秒再查。只有 `answered` 含回复。文字答复在 `text`，选择题返回 `choices` 和从 0 开始的 `indices`。取消返回 `cancelled`，超时返回 `expired`。回复不改变控制权，也不代替提交或发布所需的确认。

手机端只在内存里保留最近 8 条结果，每条最多 2 分钟。熄屏或手动接管时清除引导和答复。不要索取密码、验证码等敏感信息。

## 从手机连接

1. 从 [Release](https://github.com/LIghtJUNction/android-mcp/releases/latest) 下载 Core APK 和 SHA256SUMS，放在同一目录。下面以 1.4.0 为例。升级后请重启已启动的 MCP 进程，使新工具生效。

   ```sh
   sha256sum -c SHA256SUMS
   adb install -r android-mcp-1.4.0.apk
   ```

2. 打开 Android MCP，允许通知。在「插件管理」确认所需插件已启用。
3. 在已获手机授权的电脑上运行下列命令。它用 Android shell 身份启动标准输入输出服务。每行传一条 JSON 消息，关闭输入即可退出。

   ```sh
   adb shell -T 'CLASSPATH=$(pm path io.github.lightjunction.androidmcp.core | cut -d: -f2) app_process /system/bin io.github.lightjunction.androidmcp.core.Main'
   ```

   ```json
   {"jsonrpc":"2.0","id":1,"method":"tools/list"}
   {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"takeover_status","arguments":{}}}
   ```

操作前先核对接管状态。接管后只能从手机端交还控制权。

如需 HTTP，在 Main 后追加 `--http`，通过标准输入首行提供独立生成的 24 至 256 位可见 ASCII 随机令牌，再关闭输入。服务仅监听 `127.0.0.1:17843/mcp`，请求使用 Bearer 令牌。请勿将端口直接暴露到公网。

## 从旧版升级

1.7.0 移除了主屏无障碍服务、系统放大和主屏单应用接口。旧地址不再接受请求。使用 --app 选项启动会报错，避免把单应用配置意外变为完整服务。升级后请重启 MCP 进程并刷新工具列表。

需要限制到一个应用时，在「插件管理 → 副屏应用」清空搜索框，点「清空」，只勾选目标应用并保存。此名单适用于整台手机的通用副屏工具。配套副屏驱动通过 Android UiAutomation 获取可见控件，无需在系统设置中启用无障碍服务。应用没有提供控件时，读屏会停止。

## 内核连接

[内核模块及技术报告](kernel/README.md)和[通用控制插件](extensions/android/)提供独立源码。普通 Core 构建不内置内核模块或应用适配器。内核负责检查页面版本和一次操作的有效期，Android 用户空间负责读屏、点击与输入。

[Magisk 安装包](https://github.com/LIghtJUNction/android-mcp/releases/tag/kernel-v1.2.0)仅针对 ARM64、4 KiB 页和 `5.10-android12-9` KMI。请先核对内核标识、页大小和 SHA-256。其他设备不要尝试强制加载。

使用配套版本时，先确认设备已经加载匹配的模块。在主屏打开「插件管理」，点「连接内核模块」并在 Root 管理器中授权 Android MCP。插件的启停、工具范围和参数都在手机上设置。

从 1.6.1 起，内核版连接成功后，副屏默认允许所有已启用、有启动入口且受驱动支持的第三方应用，包括之后安装的应用。系统应用和 Android MCP 自身除外。已有手动名单会保留。

在「插件管理 → 副屏应用」中可按名称或包名搜索。搜索时，「全选」「反选」「清空」只修改匹配项，点「保存」后生效。清空后保存会停用所有副屏应用。清除搜索词，点「全选」并保存可恢复默认范围。

从 1.6.3 起，配套的通用副屏插件在启动应用前检查内核连接。读屏后，响应中的 `backend` 为 `lkm`。页面版本只能在同一应用和同一副屏使用一次，45 秒后失效。切换接管状态或页面发生变化后，请重新读屏。断开内核连接后仍可查看状态和释放副屏。

副屏正在绘制、等待窗口或应用没有提供可操作控件时，配套驱动可以返回 `pageState=no_controls` 或 `waiting_for_window`。Core 保留这一状态并返回 `navigationState=NEED_READ`，不签发页面版本。此时不要沿用旧版本或盲点坐标。若别的应用读屏正常，先在同一副屏使用目标应用专用入口复测；仍无控件时核对该应用与配套驱动的版本。

## 每次只操作一步

从 Core 1.2.0 起，读屏成功会返回 `navigationState=READY`。在 45 秒内用最新的 `revision` 执行一次点击、输入、滚动或返回。筛选或翻页后，只能操作这次返回的控件。操作返回 `VERIFY` 后重新读屏，核对结果再继续。窗口、应用、控制权或页面内容改变时，旧版本失效。

同一页面的同一控件连续操作两次后，30 秒内第三次会被拦下。反复打开同一页面再返回，也会触发保护。出现超时、目标不唯一或页面不符时，先核对当前界面，避免重复提交。

| 操作 | 同一应用 | 整台设备 |
| --- | --- | --- |
| 读屏 | 至少间隔 250 毫秒，每分钟最多 60 次 | 每分钟最多 180 次 |
| 点击、输入、滚动、返回等操作 | 至少间隔 3 秒，每分钟最多 15 次 | 至少间隔 750 毫秒，每分钟最多 30 次 |
| 启动应用 | 至少间隔 30 秒 | 至少间隔 5 秒 |

启动也计入操作次数。HTTP、标准输入输出和接入逐步限频的插件共用这些记录。触发限频时，错误中的 `retryAfterMs` 表示最短等待毫秒数。服务不会排队补做。接管、查询状态和停止任务仍然可用。

## 插件管理

内嵌模块的版本只允许在 App 内更改插件设置。下文的远程管理命令适用于已开启相应权限的普通 Core 版本。

### 从 Git 安装与更新

支持 GitHub 的 `作者/仓库` 简写、GitHub、GitLab 和 Codeberg 的公开仓库地址。其他托管服务可以直接提供 HTTPS 清单地址。仓库默认分支的根目录应包含 `android-mcp.json`。清单只有五个字段，分别是工具组 `group`、递增的整数 `versionCode`、显示版本 `versionName`、下载地址 `url` 和 ZIP 的小写 `sha256`。地址可以相对清单，也可以指向具体版本的 HTTPS 发行附件。[示例构建脚本](examples/zip-plugin/build.sh) 会生成清单和 ZIP。

手机读取清单和插件 ZIP，无需检出仓库或运行构建脚本。首次安装后保留仓库来源。点「检查更新」可以核对新版本，确认后替换。已从本地导入的插件可用「从 Git 更新」绑定来源。同一版本只接受相同的文件摘要。更新保留启用状态和工具开关。参数结构发生变化时，确认界面会提示恢复新版本默认值。

### 本机诊断

在「插件管理」中打开「概览」可查看内核控制开关、上次响应时间和副屏授权数量。开关显示本机设置，响应时间来自本次进程收到的内核回复。点插件名称可查看配置、版本来源和该插件的日志。工具搜索框下的批量操作只影响当前匹配项，点保存后生效。

「日志」默认在本机保留最近 200 条事件。记录包含时间、插件组和固定事件类型，连续相同的运行事件在 15 秒内只记一次。列表标注近 30 分钟的加载失败和未读到控件的情况。可以按来源和异常状态筛选，导出 ZIP 包含全部匹配事件及 Core 版本，不包含调用参数、聊天内容、凭证或系统日志。右上角菜单可暂停记录，清空操作需确认并覆盖全部来源。

### 文件结构与设置

ZIP 根目录包含 `plugin.json` 和 `classes.dex`，可额外放入 `config.json`。整个 ZIP 至多 8 MiB，单个 DEX 解压后至多 12 MiB。元数据为 `package`、`group`、`apiVersion`（整数 1）、`versionCode`、`versionName` 和 `dexSha256`。Core 加载前再次核对摘要。

从 Core 1.7.3 起，专用于单个应用的内核版副屏插件可在 `plugin.json` 中加上 `"targetPackage": "com.example.app"`。填写目标应用的完整包名。手机端必须已连接内核、启用插件并允许该应用使用副屏。升级时保留原目标包名。旧版 Core 只支持原有的六个字段。

声明目标后，Core 在加载和调用插件时通过 `PluginEnvironment.scope()` 提供该目标。修改其他应用的授权不会关闭此插件。撤销再授权、重新启用插件或重新连接内核后，请重新启动副屏并读屏。若插件需要等待窗口，请在执行操作前调用 `PluginEnvironment.checkScope()` 复核授权。作用域用于 Core 的调用管理，插件仍共享 Android shell 权限。

配置文件是一个 JSON 数组，最多 8 个字段，支持 `boolean`、`integer` 和 `string`。各字段包含 `key`、`label`、`type` 和 `default`。整数可指定 `min` 与 `max`。插件通过 `public void configure(org.json.JSONObject values)` 接收经过校验的值。请勿把密码等敏感信息当作普通设置保存。远程插件列表不会显示参数值。

### MCP 生命周期

普通 Core 默认开启，手机端可关闭「允许 MCP 管理插件」。配套内核版只允许在手机内管理插件。通过 stdio 或已认证的主端点发起操作。使用 `tools/list` 刷新工具目录，客户端缓存目录时需重新连接。

| 工具 | 参数 | 行为 |
| --- | --- | --- |
| plugin_list | 无 | 返回已授权的组、版本、摘要和实际加载状态 |
| plugin_install | group | 在手机打开 ZIP 选择器，支持新装和升级 |
| plugin_enable | group、versionCode | 启用已信任版本 |
| plugin_disable | group、versionCode | 停止后续路由 |
| plugin_uninstall | group、versionCode | 在手机上请求移除插件 |

返回 pendingApproval 表示仍需手机操作。安装后通过 plugin_list 核实状态。移除不会删除用户下载的原始 ZIP。禁用不会终止已开始的操作，也无法卸载已进入进程的代码。要完全释放插件请重启服务。HTTP 独立工具组端点在服务启动时创建，新增或重新加载后通过主端点使用，重启服务可重建独立端点。

### 命令行兼容模式

插件在服务进程中运行，具有 Android shell 权限。它可以访问服务可见的数据和资源。旧 APK 启动参数仅用于兼容原有部署。使用前应从可信渠道核对 APK 的 SHA-256。工具组只限制路由，无法隔离恶意代码。

用 `adb install -r adapter.apk` 安装单 APK 插件。在上述 Main 后追加以下参数，每个工具组传一次，替换尖括号及其中的内容。

```text
--plugin=<插件包名>:<64位小写SHA256>:<工具组>
```

重启服务后，在 `tools/list` 中查找 `ext_<工具组>_<工具名>`。仅由命令行加载的组，其开关只对当前会话生效。移除参数再重启即可停用。更新插件后需重新核对摘要。摘要不符、入口错误或组名重复时，服务会拒绝启动。

## 插件 API v1

提供名为 `<插件包名>.McpPlugin` 的 public 类，保留下列公共构造器和方法的原始名称。组名以小写英文字母开头，限 32 个小写字母或数字。

```java
public McpPlugin(android.content.Context shell, android.content.Context system, String group)
public int apiVersion()                         // 返回 1
public org.json.JSONArray tools()               // 本组工具定义
public org.json.JSONObject call(String name, org.json.JSONObject args)
```

每组提供 1 至 256 个工具。每个定义包含 name、description 和对象类型的 inputSchema。工具名匹配 `[a-z][a-z0-9_]{0,63}`，调用收到组内原名。插件自行验证参数，避免在异常或日志中输出敏感内容。

### 导航失败时如何判断原因

Core 拒绝导航时，已知原因同时出现在 `result.structuredContent.error_code` 和 `content[0].text` 的方括号前缀中，`isError` 仍为 `true`。`SCREEN_REQUIRED` 表示缺少页面版本，`STALE_REVISION` 表示版本已失效或不适用于本次操作，`CONTROL_BUSY` 表示上一步尚未结束。请先核对页面，不要自动重放操作。

API v1 插件可用 `throw new IllegalArgumentException("AMCP:FOREGROUND_BUSY")` 明确报告目标应用正在其他屏幕使用。也支持完整标记 `AMCP:UNSUPPORTED_PROFILE`（不支持该应用配置）和 `AMCP:STALE_REVISION`。标记不能附加参数。Core 不会从普通参数异常或工具返回的数据猜测原因，旧插件需要主动接入才能报告这些插件侧错误。

### 插件如何共用限频记录

旧版插件按已安装的插件包名计数。Core 把普通调用计为一次操作，把 `screen` 计为一次读屏。需要页面版本的工具应先通过同组 `screen` 返回 `revision`。Core 只向客户端发放一次性版本，执行时再传回原值。缺少读屏校验的旧版导航工具需要升级。

一条调用涉及多步操作或多个应用时，插件可实现以下可选方法，并在混淆时保留方法名。

```java
public void bindActionBudget(java.util.function.ToLongFunction<java.util.Map<String,Object>> reserve)
```

Core 在加载时传入回调。插件在每次实际读屏、操作或启动之前调用 `reserve.applyAsLong`，以目标应用的真实包名传入 `package`。`kind` 取 `READ`、`STEP` 或 `LAUNCH`。`observed` 是该步所依据的读屏时间，类型为 Long。读屏本身和没有前置页面的启动传 `-1L`。回调返回本次计数的单调时钟毫秒数，拒绝时抛出 `IllegalStateException`，插件必须立即停下。

接入回调后，插件负责逐步计数、校验页面和确认操作结果，Core 不再按整条调用重复计数。框架无法检查第三方插件内部的每个动作，请只启用可信的插件。

## 构建与测试

Gradle 默认仅构建 `:app`。内核构建见 [Android MCP kernel](.github/workflows/android-gki.yml)，通用控制插件在 `extensions/android/`，示例在 `examples/zip-plugin/`。设备上的专用应用适配器仍留在本机。

使用 JDK 21、Gradle 8.10.2、Android SDK 36 和 Build Tools 35.0.0。设置 ANDROID_HOME，另将 JSON_JAR 指向 org.json:json:20250107 的 JAR。

```sh
./test.sh
gradle :app:assembleRelease
```

本地构建生成未签名 APK。正式发行使用独立签名密钥。
