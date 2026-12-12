# Android MCP

<!-- readmeter:views -->
![README](https://github.com/LIghtJUNction/gh-readmeter/releases/download/portfolio-readmeters/repo-1494349897.gif)![README views (estimated)](https://img.shields.io/badge/dynamic/json?url=https%3A%2F%2Fapi.github.com%2Frepos%2FLIghtJUNction%2Fgh-readmeter%2Freleases%2Fassets%2F872095268&query=%24.download_count&label=README%20%E6%9F%A5%E7%9C%8B%E6%AC%A1%E6%95%B0%EF%BC%88%E4%BC%B0%E7%AE%97%EF%BC%89&style=flat-square&labelColor=24292f&color=087f70)
<!-- /readmeter:views -->

Android MCP 把手机上的操作开放为 MCP 工具。你可以在手机上安装插件、确认授权，随时停用不再需要的工具。需要自己操作时，点「立即接管」暂停助手，只有你能从手机端交还控制权。

<p align="center">
  <a href="https://github.com/LIghtJUNction/android-mcp/releases/download/v1.1.0/android-mcp-1080p.mp4"><img src="https://github.com/LIghtJUNction/android-mcp/releases/download/v1.1.0/android-mcp-overview.gif" width="100%" alt="Android MCP 控制页，点击下载 48 秒完整演示"></a>
</p>

**[完整演示 · 48 秒 · 1080p60](https://github.com/LIghtJUNction/android-mcp/releases/download/v1.1.0/android-mcp-1080p.mp4)**　·　[下载 APK](https://github.com/LIghtJUNction/android-mcp/releases/latest)　·　[连接手机](#从手机连接)　·　[插件管理](#插件管理)　·　[插件 API](#插件-api-v1)

Android 12 及以上设备安装框架后，就能读取已授权应用的前台页面、点击控件、输入文字、滚动和返回。通用框架以 MIT 许可开源。具体应用的适配插件闭源，需单独安装和授权。

## 从安装插件到接管手机

下面用 **Echo** 演示一次完整调用。它是为这次演示编译的测试插件，只提供一个返回 `pong` 的工具，发行包不含 Echo。画面采自运行 Android MCP 1.1.0 的 Android 13 模拟器，剪去了部分等待时间。圆圈标出点击位置，工具名和返回值取自这次测试。

<table>
<tr>
<td width="50%" valign="top" align="center">
<strong>安装 APK</strong><br><br>
<img src="https://github.com/LIghtJUNction/android-mcp/releases/download/v1.1.0/android-mcp-install.gif" width="320" alt="在插件管理中选择 Echo.apk，在 Android 安装框确认"><br>
<p align="left">从「插件管理」选择 APK，在系统安装框确认。已安装的插件可以直接添加。</p>
</td>
<td width="50%" valign="top" align="center">
<strong>核对并授权</strong><br><br>
<img src="https://github.com/LIghtJUNction/android-mcp/releases/download/v1.1.0/android-mcp-trust.gif" width="320" alt="检查 org.example.echo 和工具组 echo，核对版本与 SHA-256 后信任并启用"><br>
<p align="left">核对包名、工具组、版本和 SHA-256。插件以 Android shell 权限运行，只信任来源可靠的 APK。</p>
</td>
</tr>
<tr>
<td width="50%" valign="top" align="center">
<strong>从 MCP 启停工具</strong><br><br>
<img src="https://github.com/LIghtJUNction/android-mcp/releases/download/v1.1.0/android-mcp-toggle.gif" width="320" alt="禁用后工具从目录消失，重新启用后调用 ext_echo_ping 返回 pong"><br>
<p align="left">禁用后，<code>ext_echo_ping</code> 从工具目录消失。再次启用并刷新目录，调用结果为 <code>pong</code>。</p>
</td>
<td width="50%" valign="top" align="center">
<strong>在手机上接管</strong><br><br>
<img src="https://github.com/LIghtJUNction/android-mcp/releases/download/v1.1.0/android-mcp-takeover.gif" width="320" alt="从立即接管到你已接管，点交还给助手并确认后回到等待任务"><br>
<p align="left">点「立即接管」暂停助手。处理完后点「交还给助手」，再点「确认交还」。发送或发布仍需单独确认。</p>
</td>
</tr>
</table>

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

本体只构建 `:app` 模块。应用适配插件在本机 `plugins/` 目录独立开发、测试和构建。Git 忽略整个目录，公开源码包和本体 APK 均不包含这些插件。

使用 JDK 21、Gradle 8.10.2、Android SDK 36 和 Build Tools 35.0.0。设置 ANDROID_HOME，另将 JSON_JAR 指向 org.json:json:20250107 的 JAR。

```sh
./test.sh
gradle :app:assembleRelease
```

本地构建生成未签名 APK。正式发行使用独立签名密钥。
