# Android MCP 通用控制插件

通用控制把已授权的第三方应用放到独立副屏。先启动应用，再读取页面，最后按刚读到的控件操作。每一步都要匹配包名、副屏编号、页面版本和手机端的控制权。手机端点「立即接管」可以暂停助手。

## 副屏尺寸

从通用控制 1.0.1 起，副屏根据主屏长短边比例创建，始终采用竖屏。首个副屏宽度为 720 至 960 像素，后续并发副屏宽度为 720 像素。密度随宽度调整，让可用宽度保持在约 360 dp。开启或关闭其他副屏不会改变已打开页面的尺寸。

例如，主屏为 1240 × 2772 时，首个副屏为 960 × 2146，第二个为 720 × 1610。调用 `start` 或 `status` 查看当前副屏的 `width`、`height` 和 `densityDpi`。请使用 `screen` 返回的当前像素坐标，不要沿用旧会话的坐标。建议配合 1.21.12 或更高版本的 Core 使用，以便在面板、悬浮窗和画中画里按实际比例预览。

## 构建与检查

在仓库根目录使用 Bash、JDK 17 或 21、Python 3、Android SDK Platform 36 和 Build Tools 35.0.0。设置 `ANDROID_HOME` 后执行以下命令。

```sh
bash extensions/android/build.sh
cd extensions/android/build
sha256sum -c android-control.zip.sha256
```

单独编译时，脚本会从同一仓库的 Core 源码生成编译所需的接口。ZIP 只包含 `plugin.json` 和 `classes.dex`。许可证见 [MIT](../../LICENSE)。

运行测试时，回到仓库根目录，将 `JSON_JAR` 指向 `org.json:json:20250107` 的 JAR 文件，然后运行 `bash extensions/android/build.sh --test`。测试通过 Core 解析实际 ZIP、注册工具，再用模拟副屏检查授权范围、错误屏幕编号、控件选择、页面过期、限速、任务转移确认和资源释放。主机测试无法验证厂商 ROM 对独立显示组的支持。

## 在设备上使用

1. 设备须运行 Android 15 或更高版本，支持独立副屏，且已连接与当前内核匹配的 Android MCP 模块。
2. 先在「插件管理」检查是否已有通用控制。若已有内置版本，请沿用原版。若无，核对来源和校验值后导入 `android-control.zip`。插件与服务共享 Android shell 权限。
3. 在「应用范围」中仅保留需要操作的应用。刷新 MCP 工具列表，按客户端显示的名称调用。标准前缀是 `ext_android_background_`，已启用别名的服务可显示为 `android_background_`。
4. 先用 `start` 打开副屏，以 `status` 核对包名和编号，再用 `screen` 读取当前控件。常规操作使用一次性页面版本，45 秒后失效。操作后重新读屏，避免重复提交。结束时调用 `stop`。

| 用途 | 工具后缀 |
| --- | --- |
| 启动、状态、停止 | `start`、`status`、`stop` |
| 读取与操作 | `screen`、`click`、`tap`、`input`、`swipe`、`back` |
| 请求转移主屏任务 | `transfer_request`、`transfer_status`、`transfer_apply`、`transfer_cancel` |
| 识别并切换底部标签 | `ai_inspect`、`ai_select`，仅支持配有 Zuse 图像识别与字形接口的 Core |

通用控制仅接收手机端批准的任务转移。屏幕锁定、目标应用失去授权或窗口归属不明时，插件停止操作。切换底部标签前会比对同一窗口的两帧图像，结果不一致时停止。涉及发送、发布等对外操作，仍需另行征得用户同意。
