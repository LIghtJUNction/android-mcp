# 用 Echo 做第一个 ZIP 插件

Echo 只回显你传入的文字。它不保留消息，也不读取手机数据。工具逻辑在 [Echo.java](Echo.java) 中。构建时会生成 API v1 入口 `org.example.echo.McpPlugin`，工具组是 `echo`。需要支持 ZIP 和配置的 Android MCP 版本。

## 本地试用

准备 JDK 21、Python 3、Android SDK 平台 36 和 Build Tools 35.0.0。在项目根目录执行以下命令。其他 SDK 版本可通过 `ANDROID_API` 和 `BUILD_TOOLS` 指定。

```sh
ANDROID_HOME=/opt/android-sdk bash examples/zip-plugin/build.sh
```

把 `examples/zip-plugin/dist/echo-1.0.0.zip` 传到手机，在「插件管理 → 导入 ZIP」核对工具组、版本和构建时打印的 SHA-256，再点「信任并导入」。插件以 Android shell 权限运行，只导入你信任的构建。

刷新 `tools/list` 后，调用 `ext_echo_say`，参数填 `{"message":"  你好  "}`。默认返回 `{"text":"回声 · 你好"}`。在「配置」里把重复次数设为 2，保存后再试一次，结果应有两行。

## 用仓库分发和更新

为每次发布指定固定的 ZIP 下载地址。先把示例中的 `OWNER/REPO` 换成自己的仓库。

```sh
ANDROID_HOME=/opt/android-sdk VERSION_CODE=2 VERSION_NAME=1.1.0 \
RELEASE_URL=https://github.com/OWNER/REPO/releases/download/v1.1.0/echo-1.1.0.zip \
bash examples/zip-plugin/build.sh
```

1. 把 `dist/echo-1.1.0.zip` 作为 GitHub 或 Codeberg 的发行附件，或作为 GitLab Release 的公开可下载资源。使用版本固定、无需登录的 HTTPS 直链。构建脚本只生成本地文件。
2. 把同次构建的 `dist/android-mcp.json` 放在插件仓库默认分支的根目录，ZIP 留在发行页。也可把清单和 ZIP 放在同一个 HTTPS 目录，这种情况下省略 `RELEASE_URL`，脚本会写入相对路径。
3. 在「从 Git 安装」粘贴仓库地址或清单直链。已手动导入的插件可用「设置 Git 更新源」绑定地址。以后点「检查更新」，核对版本和摘要后再确认。

保持包名和工具组不变。只要 ZIP 内容有变就递增 `VERSION_CODE`，同步更新 `VERSION_NAME` 和下载地址。清单里的 SHA-256 校验整个 ZIP，包内的 `dexSha256` 校验 `classes.dex`。请通过可信渠道核实发布者和摘要。
