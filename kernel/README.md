# Android MCP 内核模块 1.2.0 技术报告

同一个按钮在两次读屏之间可能已变成另一项操作。Android MCP 把每次页面观察和下一次动作绑定起来。一个动作一旦取走页面版本，即使应用超时，也要先观察新页面才能继续。

[下载 Magisk 包和校验清单](https://github.com/LIghtJUNction/android-mcp/releases/tag/kernel-v1.2.0) · [通用控制插件](../extensions/android/) · [构建工作流](../.github/workflows/android-gki.yml)

## 运行边界

通用控制插件通过 Core 检查用户授权的应用范围、副屏、接管状态和操作频率。Android 用户空间读取控件、生成页面版本、执行点击和输入。内核负责维护一次操作的状态。它无法判断按钮的业务含义，页面版本也不能保证动作执行瞬间布局一定没变。涉及对外发布、付款等操作时，仍需确认用户意图和实际结果。

```mermaid
sequenceDiagram
    participant P as 通用控制插件
    participant C as Android MCP Core
    participant K as 内核模块
    P->>C: 请求读屏
    C->>K: 开始一次观察
    C->>C: 读取页面并计算版本
    C->>K: 登记页面版本
    K-->>C: 返回一次操作凭据
    P->>C: 请求操作
    C->>K: 核对范围、时限和凭据
    K-->>C: 消耗凭据并返回原版本
    C->>C: 复核权限和页面后执行
```

## 内核怎样处理并发

`amcp_session.ko` 为每个命令通道保存独立状态。开始新观察时，上一页随即失效。页面版本登记成功后，下一步操作必须来自同一范围，并在开始观察后的 45 秒内提交。时钟包含设备休眠时间。内核在返回前清除这一页的状态。重复操作、错误范围和超时请求都会被拒绝。

`amcp_broker.ko` 串行处理同一通道的状态转换。ABI 1 保持固定长度，命令帧 192 字节，聚合状态 32 字节。帧中包含操作编号、时间、范围摘要、一次操作凭据和页面版本。界面截图、聊天正文、输入文本均留在用户空间。

只读观察者通过 `poll` 等待变化。每个观察者保存各自的已读序号。慢读者拿到最新状态，序号可以跳跃，因此状态流适合显示活动度，不能用来还原逐条操作。运行 `amcp-bridge --status` 只读出通道数、序号、接受数和拒绝数。接受数代表协议请求通过，无法证明目标应用最终完成操作。

## 安装前核对

本次发布只提供一个 ARM64 组合。先在设备终端执行 `uname -m`、`uname -r` 和 `getconf PAGE_SIZE`，逐项比对。

| 项目 | 构建目标 |
| --- | --- |
| 系统 | Android 12 或更高版本，允许加载外部模块 |
| 架构和页大小 | aarch64，4096 字节 |
| 内核模块接口 KMI | 5.10-android12-9 |
| 参考内核 | 5.10.236，android12-5.10-2025-05_r1 |
| AOSP 构建 | [13436420](https://ci.android.com/builds/submitted/13436420/kernel_aarch64/latest) |
| 内核提交 | [b97c62c4e7d1](https://android.googlesource.com/kernel/common/+/b97c62c4e7d1e80fb6a2cb0cb381f03bbcd26a4e) |

系统版本号无法单独确定兼容性。即使 KMI 匹配，厂商仍可能要求指定签名或限制可用符号。参考内核仅用于构建外部模块，不需要替换设备内核。

1. 从同一 Release 下载 Magisk ZIP、`metadata.json` 和 `SHA256SUMS`，在下载目录执行 `sha256sum -c SHA256SUMS`。保留原始文件名，校验失败时停止安装。
2. 确认有可用的设备恢复方式，在 Magisk 的模块页从本地安装 ZIP。安装阶段检查架构、页大小、内核标识以及两只模块和桥接程序的摘要。安装阶段不会插入模块。
3. 保存工作后重启。启动脚本等待系统开机完成，依次加载 session、broker 并做协议检查。发生异常时检查模块目录下的 `status` 和 `disable`。遇到不匹配或厂商拒绝加载，保留禁用状态。
4. 在 Android MCP 的插件管理页连接内核模块，只授权需要的应用。使用独立版通用控制插件时按插件文档导入，已内置该工具组的版本无需重复安装。
5. 需要回退时，在 Magisk 中禁用或移除该模块并重启，不强行卸载正在使用的模块。系统更新后重新核对兼容性。

## 构建和复验

主分支及 PR 检查脚本语法、桥接程序和模拟安装。手动执行 [Android MCP kernel](https://github.com/LIghtJUNction/android-mcp/actions/workflows/android-gki.yml) 或推送匹配 `module.prop` 的版本标签会启动完整构建。工作流以只读权限运行，输出安装包、元数据和 SHA-256 清单。

构建脚本校验 GKI 头文件、符号版本表、清单和 Kbuild 文件的固定摘要。两只模块使用同一内核配置和 LLVM，桥接程序单独使用 Android NDK 编译。打包前后检查版本、依赖、符号 CRC、CFI 标识、文件清单和摘要。发布包不含设备配置、APK 或私有适配器。

请使用完整 NDK。Kbuild 会用反汇编结果生成 CFI 符号表。只复制编译器会让部分工具来自宿主系统，产生不同的符号地址和文件摘要。发布文件使用 GitHub Actions 的完整工具链构建。对照发布包时请使用同一份校验清单。

在已安装工作流指定依赖的 Linux 上，从仓库根目录执行以下命令，输出目录须尚不存在。

```bash
export GITHUB_SHA="$(git rev-parse HEAD)"
export GKI_LLVM="$ANDROID_HOME/ndk/23.0.7599858/toolchains/llvm/prebuilt/linux-x86_64/bin"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/30.0.16248370"
bash kernel/tests/boot.sh
bash kernel/ci/build-release.sh "$PWD/kernel/build/release-1.2.0"
(cd kernel/build/release-1.2.0 && sha256sum -c SHA256SUMS)
```

## 验证结果与限制

| 测试 | 结果 | 能证明什么 |
| --- | --- | --- |
| 安装和启动模拟 | 58 项通过 | 覆盖拒绝不匹配组合、损坏文件、启动中断及失败处理 |
| 隔离 x86_64 QEMU 客机 | 状态、状态转换、事件三组通过 | 在客机真实加载模块，验证只读查询、并发读者和重复请求处理 |
| ARM64 构建 | session 4 项、broker 23 项符号版本匹配 | 核对参考 GKI 和模块间依赖，包含 CFI 标识 |
| 独立目录重复构建 | 固定输入和工具链下 ZIP 逐字节一致 | 验证构建目录变化不影响本地结果 |
| 负向测试 | 错误标签、损坏的符号版本表、混装旧模块均拒绝 | 发布检查能识别这些特定错误 |

可用 `bash kernel/tests/event-vm.sh` 在配有 KVM、QEMU、匹配的内核开发文件和可用内核映像的主机复验客机测试。该脚本在无网络客机里加载测试模块。

本版未在 ARM64 手机上重启实测。以上数据不能证明全部机型兼容，也没有对帧率、功耗或任务完成率作性能结论。

内核模块采用 [GPL-2.0-only](COPYING)。用户空间桥接器与构建脚本沿用仓库的 [MIT 许可证](../LICENSE)，带 SPDX 声明的文件以文件内声明为准。
