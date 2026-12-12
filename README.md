# Android MCP

让 MCP 客户端在 Android 12 及以上设备上读页面、点控件、输入文字、滚动和返回。你在手机上选择允许操作的应用，也可以随时接管。

[![Android MCP 在授权的清单应用中勾选「带伞」，点击查看完整宣传片](https://github.com/LIghtJUNction/android-mcp/releases/download/v1.0.0/hero.gif)](https://github.com/LIghtJUNction/android-mcp/releases/download/v1.0.0/android-mcp.mp4)

**[完整宣传片 · 36 秒 · MP4](https://github.com/LIghtJUNction/android-mcp/releases/download/v1.0.0/android-mcp.mp4)**　·　[下载 APK](https://github.com/LIghtJUNction/android-mcp/releases/latest)　·　[连接手机](#从手机连接)　·　[插件接口](#插件-api-v1)

视频和动图用虚构的清单应用演示操作流程，界面为动画示意。通用功能无需插件。仓库和发行包只提供开源框架，具体应用的适配插件闭源，需单独安装和授权。MIT 许可仅覆盖本仓库代码。

## 一次点击是怎么完成的

假设你对助手说「帮我勾选出门清单里的带伞」。客户端需要先确认能操作哪个应用，再从当前页面找出对应控件。

### 只授权清单

在手机的无障碍设置中启用服务，在 Android MCP 中只勾选清单应用。把清单切到前台。客户端可用 `accessibility_status` 检查服务连接和授权应用数量。

![只打开清单应用的开关，相册和地图保持关闭](https://github.com/LIghtJUNction/android-mcp/releases/download/v1.0.0/scope.gif)

### 从页面找到控件

调用 `accessibility_screen`，传入前台应用的包名。返回的 `nodes` 包含控件文字、索引和可用操作。找到「带伞」后，先检查它是否已经勾选，避免再次点击把它取消。

![扫描清单，在这一版页面中找到索引为 4 的带伞控件](https://github.com/LIghtJUNction/android-mcp/releases/download/v1.0.0/read.gif)

### 点击一次，再确认结果

把同一次读取拿到的 `revision` 和 `index` 传给 `accessibility_click`。页面变化、版本过期或版本已被使用时，重新读取并核对目标。点击后再读一次，检查 `checked` 是否为 `true`。

![点击带伞，完成数量从一项变为两项](https://github.com/LIghtJUNction/android-mcp/releases/download/v1.0.0/click.gif)

<details>
<summary>查看 MCP 请求示例</summary>

以下每行是一条独立请求。将示例包名换成已授权应用的实际包名。收到第一条响应后，用返回的页面版本和目标索引替换第二条中的示例值。

```jsonl
{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"accessibility_screen","arguments":{"package":"org.example.checklist"}}}
{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"accessibility_click","arguments":{"package":"org.example.checklist","revision":"<revision>","index":4}}}
{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"accessibility_screen","arguments":{"package":"org.example.checklist"}}}
```

</details>

### 随时接管

你可以直接在手机上暂停自动操作。开启接管请求通知后，客户端也可以通过 `takeover_request` 请你处理需要人工判断的步骤。客户端用 `takeover_status` 查询状态，等你在手机上交还控制权后再读取页面。交还控制权不代表同意提交。

![手机端接管后自动操作暂停，用户可以选择交还控制权](https://github.com/LIghtJUNction/android-mcp/releases/download/v1.0.0/takeover.gif)

## 从手机连接

1. 下载 [Release](https://github.com/LIghtJUNction/android-mcp/releases/latest) 中的 APK 和 SHA256SUMS，在同一目录运行以下命令。

   ```sh
   sha256sum -c SHA256SUMS
   adb install -r android-mcp-1.1.0.apk
   ```

2. 打开 Android MCP，允许通知。进入「无障碍」，选择允许控制的应用并在系统设置中启用服务。默认关闭远程管理应用范围的权限。
3. 在已获手机授权的电脑上运行下列命令。它用 Android shell 身份启动标准输入输出服务。每行传一条 JSON 消息，关闭输入即可退出。

   ```sh
   adb shell -T 'CLASSPATH=$(pm path io.github.lightjunction.androidmcp.core | cut -d: -f2) app_process /system/bin io.github.lightjunction.androidmcp.core.Main'
   ```

   ```json
   {"jsonrpc":"2.0","id":1,"method":"tools/list"}
   {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"accessibility_status","arguments":{}}}
   ```

操作前先调用 `accessibility_screen`，再用返回的 `revision` 和控件索引操作。页面变化后重新读取。接管后只能从手机端交还控制权。

如需 HTTP，在 Main 后追加 `--http`，通过标准输入首行提供独立生成的 24 至 256 位可见 ASCII 随机令牌，再关闭输入。服务仅监听 `127.0.0.1:17843/mcp`，请求使用 Bearer 令牌。请勿将端口直接暴露到公网。

## 插件管理

在首页打开「插件管理」，选择安装 APK 或添加已安装插件。首次安装时按系统提示允许安装来源，选择文件并确认安装。核对工具组、版本和 SHA-256 后再信任。支持在 APK 清单的 application 中声明工具组，省去手动输入。

```xml
<meta-data android:name="android.mcp.group" android:value="demo" />
```

每个工具组绑定包名、versionCode 和 APK 摘要。升级时增加 versionCode，更新 APK 后在手机上确认新摘要。未确认的替换包无法加载。禁用会阻止后续工具调用。移除授权会删除本地记录，卸载还需在 Android 系统对话框确认。移除授权前请先从启动命令删除相同组的参数。

### MCP 生命周期

默认开启，手机端可关闭「允许 MCP 管理插件」。通过 stdio 或已认证的主端点发起操作。使用 `tools/list` 刷新工具目录，客户端缓存目录时需重新连接。

| 工具 | 参数 | 行为 |
| --- | --- | --- |
| plugin_list | 无 | 返回已授权的组、版本、摘要和实际加载状态 |
| plugin_install | group | 在手机打开 APK 选择器，支持新装和升级 |
| plugin_enable | group、versionCode | 启用已信任版本 |
| plugin_disable | group、versionCode | 停止后续路由 |
| plugin_uninstall | group、versionCode | 发起系统卸载确认 |

返回 pendingApproval 表示仍需手机操作。安装后通过 plugin_list 核实状态。卸载会影响同一 APK 提供的全部工具组。禁用不会终止已开始的操作，也无法卸载已进入进程的代码。要完全释放插件请重启服务。HTTP 独立工具组端点在服务启动时创建，新增或重新加载后通过主端点使用，重启服务可重建独立端点。

### 命令行兼容模式

插件在服务进程中运行，具有 Android shell 权限。它可以访问服务可见的数据和资源。仅加载可信开发者提供的插件，并从可信渠道核对 APK 的 SHA-256。工具组只限制路由，无法隔离恶意代码。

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

## 构建与测试

使用 JDK 21、Gradle 8.10.2、Android SDK 36 和 Build Tools 35.0.0。设置 ANDROID_HOME，另将 JSON_JAR 指向 org.json:json:20250107 的 JAR。

```sh
./test.sh
gradle :app:assembleRelease
```

本地构建生成未签名 APK。正式发行使用独立签名密钥。
