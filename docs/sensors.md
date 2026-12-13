# 手机定位和虚拟摄像头

Android MCP 的主入口和两个独立端点都提供这些工具。独立端点分别是 `/mcp/location` 和 `/mcp/virtual_camera`。同一会话中的请求应连接到同一个常驻服务。使用标准输入输出时，保持进程和输入流打开。

## 手机定位

Android 12 及以上版本支持以下操作。先调用 `location_status`，它只报告系统开关、来源和模拟状态。只有 `location_get` 会返回经纬度。

| 工具 | 参数 | 结果 |
| --- | --- | --- |
| `location_status` | 无 | `enabled`、`providers`、`mockAllowed`、`mockActive` |
| `location_set_enabled` | `enabled` 为布尔值 | 设置整台手机的定位开关，并读取系统结果 |
| `location_get` | 可选 `provider`，取 `gps`、`network` 或 `fused` | 经纬度、来源、时间、位置年龄、模拟标记及可用的精度和海拔 |
| `location_mock` | `latitude`、`longitude`，可选 `accuracy`、`durationSec` | 临时向系统 GPS 提供坐标，每秒刷新 |
| `location_stop` | 无 | 结束 GPS 模拟，保留定位开关当前值 |

模拟 GPS 前，先在手机开发者选项的「选择模拟位置信息应用」里选择当前安装的 Android MCP。模拟会影响整台手机上使用 GPS 的应用，系统保留 `Location.isMock()` 标记。网络定位和融合定位可能仍返回其他坐标。默认读取优先选择融合定位，模拟期间优先读取 GPS。缓存超过 10 秒时，服务会等待新结果，最多等 5 秒。

以下示例在测试设备上模拟 30 秒。精度单位为米，默认值为 5。再次调用 `location_mock` 可更新坐标并重新计时。

```jsonl
{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"location_mock","arguments":{"latitude":0,"longitude":0,"accuracy":3,"durationSec":30}}}
{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"location_get","arguments":{"provider":"gps"}}}
{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"location_stop","arguments":{}}}
```

## 虚拟摄像头

需要 Android 15 或更高版本、系统的 `virtual_camera` 服务和 Android shell 的虚拟设备权限。先调用 `virtual_camera_status`。如果 `available` 为 `false`，当前系统没有提供可用服务。

启动后，系统镜头列表中会增加一个独立的 `cameraId`。在取景应用里选中这个 ID。仅使用固定前后摄像头、忽略外接镜头或缓存镜头列表的应用可能无法使用它。必要时在注册镜头后重新打开应用。注册不会修改物理摄像头，也不会自动替应用选择镜头。

| 工具 | 用法 |
| --- | --- |
| `virtual_camera_start` | 传 `source` 注册镜头。默认 1280 × 720、30 fps、外接方向。保留返回的 `cameraId` |
| `virtual_camera_status` | 读取镜头 ID、剩余时间、源类型、是否打开以及已渲染帧数 |
| `virtual_camera_set_source` | 传 `cameraId` 和 `source` 切换输入。镜头 ID、分辨率和到期时间保持不变 |
| `virtual_camera_frame` | 向 `push` 镜头提交 `cameraId` 和 `data`。每帧使用标准 Base64 编码的 JPEG 或 PNG，最多 240000 个字符 |
| `virtual_camera_stop` | 传 `cameraId` 注销镜头并释放播放器和渲染资源 |

`source` 支持以下输入。

- `bars` 生成测试色条，适合先核对应用选中的镜头。
- 共享存储中的图片或视频可传绝对路径、`file://` 地址或 MediaStore 的图片、视频 URI。例如 `/sdcard/Download/demo.mp4` 和 `content://media/external/images/media/42`。
- HTTP、HTTPS 和 RTSP 视频由手机的 MediaPlayer 解码。可播放的容器、编码和直播协议取决于设备。推荐使用 HTTPS，避免在地址里放入凭据。
- `push` 接受外部解码器输出的画面。它可以连接桌面采集、OBS 输出、USB 摄像头或其他视频源。

可选参数包括 `width`、`height`、`fps`、`facing`、`orientation` 和 `loop`。宽高取偶数，帧率为 1 至 30。方向可选 `front`、`back`、`external`，旋转角度可选 0、90、180、270。视频默认静音循环，设置 `loop=false` 可播放一次。画面保持比例，居中裁切至输出大小。

先执行第一条请求，随后用实际返回的 ID 替换示例中的 `v0_1000`。

```jsonl
{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"virtual_camera_start","arguments":{"source":"bars","width":640,"height":480,"durationSec":120}}}
{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"virtual_camera_set_source","arguments":{"cameraId":"v0_1000","source":"/sdcard/Download/demo.mp4"}}}
{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"virtual_camera_status","arguments":{}}}
{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"virtual_camera_stop","arguments":{"cameraId":"v0_1000"}}}
```

`waiting` 表示镜头已注册，正在等应用打开。`waiting_frame` 表示应用已打开镜头，正在等第一帧输入。视频在应用打开镜头时才开始解码。用 `streaming` 和持续增加的 `framesRendered` 核对输出。出现 `decode_error` 或 `no_video_frame` 时，检查视频地址和编码，或切换到 `push`。

## 从电脑送帧

在手机上启动 Android MCP 的 HTTP 服务。电脑通过已授权的 ADB 连接转发本机端口。将与服务启动时相同的令牌放入电脑的 `ANDROID_MCP_TOKEN` 环境变量，勿将令牌写进命令历史。以下示例需要 Python 3.9 及以上版本和 FFmpeg。

```sh
adb forward tcp:17843 tcp:17843
ffmpeg -loglevel error -re -stream_loop -1 -i demo.mp4 -an \
  -vf 'fps=10,scale=640:-2' -c:v mjpeg -q:v 5 -f image2pipe - \
  | python3 tools/camera-frames.py --fps 10 --duration 120
```

脚本打印镜头 ID。将 FFmpeg 输入替换为其他可解码的源，即可复用同一条送帧通道。需要接入已有的 `push` 镜头时，给脚本传 `--camera-id`。脚本退出时只注销自己创建的镜头。用完可执行 `adb forward --remove tcp:17843`。

模拟定位和虚拟镜头默认持续 60 秒，单次可设 5 至 300 秒。接管手机或到期会结束临时会话。正常退出服务时会清理资源。定位总开关是系统设置，会保留最后一次明确设置的值。
