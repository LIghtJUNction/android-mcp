import base64
import importlib.util
import io
import unittest
from pathlib import Path

path = Path(__file__).resolve().parents[2] / "tools" / "camera-frames.py"
spec = importlib.util.spec_from_file_location("camera_frames", path)
camera = importlib.util.module_from_spec(spec)
spec.loader.exec_module(camera)
FRAME = b"\xff\xd8" + bytes(70_000) + b"\xff\xd9"


class Receiver:
    def __init__(self):
        self.calls = []

    def call(self, name, **args):
        self.calls.append((name, args))
        return dict(cameraId="v0_1", remainingMs=60_000, fps=30, sourceType="push")


class Frames(unittest.TestCase):
    def test_split_frame(self):
        data = FRAME + FRAME
        self.assertEqual(list(camera.frames(io.BytesIO(data))), [FRAME, FRAME])

    def test_reject_incomplete_and_oversized(self):
        for bad in (FRAME[:-1], b"bad\xff\xd9", b"\xff\xd8" + bytes(180000) + b"\xff\xd9"):
            with self.assertRaises(ValueError):
                list(camera.frames(io.BytesIO(bad)))

    def test_owned_camera_closed_on_failure(self):
        receiver = Receiver()
        with self.assertRaises(ValueError):
            camera.send(receiver, io.BytesIO(FRAME + b"bad"), 30, 60, None)
        self.assertEqual([name for name, _ in receiver.calls], ["start", "frame", "stop"])
        self.assertEqual(receiver.calls[-1][1], {"cameraId": "v0_1"})

    def test_existing_camera(self):
        receiver = Receiver()
        camera.send(receiver, io.BytesIO(FRAME), 10, 60, "v0_1")
        self.assertEqual([name for name, _ in receiver.calls], ["status", "frame"])
        self.assertEqual(base64.b64decode(receiver.calls[-1][1]["data"]), FRAME)
        with self.assertRaises(ValueError):
            camera.send(receiver, io.BytesIO(FRAME), 10, 60, "other")


if __name__ == "__main__":
    unittest.main()
