#!/usr/bin/env python3
"""Pipe FFmpeg's MJPEG image2pipe output into a local Android MCP virtual camera."""

import argparse
import base64
import http.client
import json
import os
import sys
import time

LIMIT = 180_000


def frames(stream):
    """Read FFmpeg's concatenated JPEGs without buffering an entire video."""
    buf = bytearray()
    while chunk := stream.read1(64 * 1024):
        buf.extend(chunk)
        while True:
            end = buf.find(b"\xff\xd9")
            if end < 0:
                break
            if not buf.startswith(b"\xff\xd8") or end + 2 > LIMIT:
                raise ValueError("需要 FFmpeg 输出的 MJPEG，每帧最多 180000 字节")
            yield bytes(buf[:end + 2])
            del buf[:end + 2]
        if len(buf) > LIMIT:
            raise ValueError("请降低输出分辨率或 JPEG 质量")
    if buf:
        raise ValueError("末帧不完整")


class Camera:
    def __init__(self, port, token):
        self.port = port
        self.headers = {"Content-Type": "application/json", "Authorization": "Bearer " + token}
        self.index = 0

    def call(self, action, **args):
        self.index += 1
        request = {"jsonrpc": "2.0", "id": self.index, "method": "tools/call",
                   "params": {"name": "virtual_camera_" + action, "arguments": args}}
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
        try:
            conn.request("POST", "/mcp/virtual_camera", json.dumps(request), self.headers)
            response = conn.getresponse()
            if response.status != 200:
                raise RuntimeError(f"Android MCP HTTP {response.status}")
            reply = json.loads(response.read(1048576))
        finally:
            conn.close()
        result = reply.get("result", {})
        if reply.get("id") != self.index or result.get("isError") or "structuredContent" not in result:
            raise RuntimeError(f"virtual_camera_{action} 调用失败，请检查镜头状态、输入格式和授权")
        return result["structuredContent"]


def send(camera, stream, fps, duration, camera_id):
    created = camera_id is None
    if created:
        info = camera.call("start", source="push", durationSec=duration)
        camera_id = info["cameraId"]
    else:
        info = camera.call("status")
        if info.get("cameraId") != camera_id or info.get("sourceType") != "push":
            raise ValueError("请指定当前 push 镜头的 cameraId")
    try:
        print(f"cameraId={camera_id}", file=sys.stderr, flush=True)
        deadline = time.monotonic() + info["remainingMs"] / 1000 - 0.25
        interval = 1 / min(fps, info["fps"])
        next_send = 0
        sent = 0
        for jpeg in frames(stream):
            time.sleep(max(0, next_send - time.monotonic()))
            if time.monotonic() >= deadline:
                break
            next_send = time.monotonic() + interval
            camera.call("frame", cameraId=camera_id, data=base64.b64encode(jpeg).decode("ascii"))
            sent += 1
        if not sent:
            raise ValueError("未收到可发送的图片")
        print(f"已送入 {sent} 帧", file=sys.stderr)
    finally:
        if created:
            try:
                camera.call("stop", cameraId=camera_id)
            except (OSError, ValueError, RuntimeError, http.client.HTTPException):
                print("未收到停止回执，请用 virtual_camera_status 复核", file=sys.stderr)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=17843)
    parser.add_argument("--fps", type=int, default=10)
    parser.add_argument("--duration", type=int, default=60)
    parser.add_argument("--camera-id", help="使用已创建的 push 镜头，退出时保留它")
    args = parser.parse_args()
    token = os.environ.get("ANDROID_MCP_TOKEN", "")
    if not token or not token.isascii() or any(not 33 <= ord(c) <= 126 for c in token):
        parser.error("请先设置 ANDROID_MCP_TOKEN")
    if not (1 <= args.port <= 65535 and 1 <= args.fps <= 30 and 5 <= args.duration <= 300):
        parser.error("端口应在 1–65535，帧率 1–30，时长 5–300 秒")
    send(Camera(args.port, token), sys.stdin.buffer, args.fps, args.duration, args.camera_id)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)
    except (OSError, ValueError, RuntimeError, http.client.HTTPException) as error:
        sys.exit(str(error))
