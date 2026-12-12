# Android MCP Core

在 Android 12 及以上设备上，用 MCP 读取已授权应用的前台页面、点击控件、输入文字、滚动和返回。手机端可以随时接管。只安装 Core 就能使用这些功能。

应用适配插件单独安装、单独授权。此仓库和发行包仅包含通用基底。MIT 许可只覆盖本仓库中的代码。

## 从手机连接

1. 下载 [Release](https://github.com/LIghtJUNction/android-mcp-core/releases/latest) 中的 APK 和 SHA256SUMS，在同一目录运行以下命令。

   ```sh
   sha256sum -c SHA256SUMS
   adb install -r android-mcp-core-1.0.0.apk
   ```

2. 打开 Android MCP Core，允许通知。进入「无障碍」，选择允许控制的应用并在系统设置中启用服务。默认关闭远程管理应用范围的权限。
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

## 启用插件

插件在服务进程中运行，具有 Android shell 权限。它可以访问服务可见的数据和资源。仅加载可信开发者提供的插件，并从可信渠道核对 APK 的 SHA-256。工具组只限制路由，无法隔离恶意代码。

用 `adb install -r adapter.apk` 安装单 APK 插件。在上述 Main 后追加以下参数，每个工具组传一次，替换尖括号及其中的内容。

```text
--plugin=<插件包名>:<64位小写SHA256>:<工具组>
```

重启服务后，在 `tools/list` 中查找 `ext_<工具组>_<工具名>`。移除参数再重启即可停用。更新插件后需重新核对摘要。摘要不符、入口错误或组名重复时，服务会拒绝启动。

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
