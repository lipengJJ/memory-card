import base64
import io
import json
import struct
import tempfile
import unittest
import urllib.error
import zlib
from pathlib import Path
from unittest import mock

import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))
import qtest


def make_tiny_png(width: int = 4, height: int = 4) -> bytes:
    def chunk(tag: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    raw = b"".join(b"\x00" + (b"\x40\x80\xc0" * width) for _ in range(height))
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b"")


class QTestUnitTests(unittest.TestCase):
    def test_build_request_payload_matches_spec(self) -> None:
        raw_jpeg = b"\xff\xd8\xff\xe0test"
        payload = qtest.build_request_payload(raw_jpeg, prompt="Q版", model="gemini-nano-banana-3")
        self.assertEqual(payload["model"], "gemini-nano-banana-3")
        self.assertEqual(payload["input"][0], {"type": "text", "text": "Q版"})
        self.assertEqual(payload["input"][1]["type"], "image")
        self.assertEqual(payload["input"][1]["mime_type"], "image/jpeg")
        self.assertEqual(base64.b64decode(payload["input"][1]["data"]), raw_jpeg)
        self.assertEqual(
            payload["response_format"],
            {"type": "image", "aspect_ratio": "3:4", "image_size": "1K"},
        )

    def test_extract_image_from_steps_model_output(self) -> None:
        img_bytes = b"fake-png-bytes"
        resp = {
            "steps": [
                {"type": "thought", "content": [{"type": "text", "text": "..."}]},
                {
                    "type": "model_output",
                    "content": [
                        {"type": "text", "text": "ok"},
                        {
                            "type": "image",
                            "mime_type": "image/png",
                            "data": base64.b64encode(img_bytes).decode("ascii"),
                        },
                    ],
                },
            ]
        }
        got_bytes, mime = qtest.extract_image_from_response(resp)
        self.assertEqual(got_bytes, img_bytes)
        self.assertEqual(mime, "image/png")

    def test_extract_image_raises_when_missing(self) -> None:
        with self.assertRaises(ValueError):
            qtest.extract_image_from_response({"steps": []})

    def test_retry_on_429_and_500_then_succeed(self) -> None:
        calls = 0
        sleeps: list[float] = []

        def fake_sender(_key: str, _payload: dict, _timeout: int) -> dict:
            nonlocal calls
            calls += 1
            if calls == 1:
                raise urllib.error.HTTPError(qtest.API_URL, 429, "Too Many Requests", {}, io.BytesIO(b"rate limit"))
            if calls == 2:
                raise urllib.error.HTTPError(qtest.API_URL, 503, "Unavailable", {}, io.BytesIO(b"server err"))
            return {"steps": []}

        resp, attempts = qtest.generate_with_retry(
            "k", {}, max_retries=2, sender=fake_sender, sleeper=sleeps.append
        )
        self.assertEqual(resp, {"steps": []})
        self.assertEqual(attempts, 3)
        self.assertEqual(sleeps, [1.0, 2.0])

    def test_no_retry_on_400(self) -> None:
        calls = 0

        def fake_sender(_key: str, _payload: dict, _timeout: int) -> dict:
            nonlocal calls
            calls += 1
            raise urllib.error.HTTPError(qtest.API_URL, 400, "Bad Request", {}, io.BytesIO(b"invalid"))

        with self.assertRaises(qtest.NonRetryableApiError) as ctx:
            qtest.generate_with_retry("k", {}, max_retries=2, sender=fake_sender, sleeper=lambda _: None)
        self.assertEqual(calls, 1)
        self.assertEqual(ctx.exception.attempts, 1)

    def test_preprocess_and_dry_run_pipeline(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            root = Path(tmpdir)
            photos = root / "photos"
            out = root / "output"
            photos.mkdir()
            (photos / "01.png").write_bytes(make_tiny_png(16, 12))
            (photos / "notes.txt").write_text("ignore", encoding="utf-8")

            rc = qtest.main(["--input-dir", str(photos), "--output-dir", str(out), "--dry-run"])
            self.assertEqual(rc, 0)
            self.assertTrue((out / "report.html").exists())

    def test_budget_limit_stops_execution(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            root = Path(tmpdir)
            photos = root / "photos"
            out = root / "output"
            photos.mkdir()
            (photos / "01.png").write_bytes(make_tiny_png())
            (photos / "02.png").write_bytes(make_tiny_png())

            fake_png = base64.b64encode(b"img-data").decode("ascii")
            fake_resp = {
                "steps": [
                    {
                        "type": "model_output",
                        "content": [{"type": "image", "mime_type": "image/png", "data": fake_png}],
                    }
                ]
            }

            with mock.patch.dict("os.environ", {"GEMINI_API_KEY": "test-key"}):
                with mock.patch.object(qtest, "post_interactions", return_value=fake_resp) as mocked_post:
                    rc = qtest.main(
                        [
                            "--input-dir",
                            str(photos),
                            "--output-dir",
                            str(out),
                            "--max-cost",
                            "0.04",
                        ]
                    )
            self.assertEqual(rc, 0)
            self.assertEqual(mocked_post.call_count, 1)
            log_lines = (out / "generation_log.jsonl").read_text(encoding="utf-8").splitlines()
            self.assertEqual(len(log_lines), 1)
            self.assertEqual(json.loads(log_lines[0])["result"], "READY")

    def test_with_story_generates_and_logs_story(self) -> None:
        raw_jpeg = b"\xff\xd8\xff\xe0test"
        s_payload = qtest.build_story_payload(raw_jpeg, prompt="写一句故事")
        self.assertEqual(s_payload["contents"][0]["parts"][0]["text"], "写一句故事")
        self.assertEqual(
            base64.b64decode(s_payload["contents"][0]["parts"][1]["inline_data"]["data"]),
            raw_jpeg,
        )

        with tempfile.TemporaryDirectory() as tmpdir:
            root = Path(tmpdir)
            photos = root / "photos"
            out = root / "output"
            photos.mkdir()
            (photos / "01.png").write_bytes(make_tiny_png())

            fake_png = base64.b64encode(b"img-data").decode("ascii")
            fake_img_resp = {
                "steps": [
                    {
                        "type": "model_output",
                        "content": [{"type": "image", "mime_type": "image/png", "data": fake_png}],
                    }
                ]
            }
            fake_story_resp = {
                "candidates": [{"content": {"parts": [{"text": "晚风把落日吹成了温柔的橘色。"}]}}]
            }

            with mock.patch.dict("os.environ", {"GEMINI_API_KEY": "test-key"}):
                with mock.patch.object(qtest, "post_interactions", return_value=fake_img_resp):
                    with mock.patch.object(qtest, "post_generate_content", return_value=fake_story_resp):
                        rc = qtest.main(
                            [
                                "--input-dir",
                                str(photos),
                                "--output-dir",
                                str(out),
                                "--with-story",
                            ]
                        )
            self.assertEqual(rc, 0)
            log_row = json.loads((out / "generation_log.jsonl").read_text(encoding="utf-8").splitlines()[0])
            self.assertEqual(log_row["story"], "晚风把落日吹成了温柔的橘色。")
            report_text = (out / "report.html").read_text(encoding="utf-8")
            self.assertIn("晚风把落日吹成了温柔的橘色。", report_text)

    def test_resolve_api_key_from_dotenv(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            env_file = Path(tmpdir) / ".env"
            env_file.write_text('# comment\nGEMINI_API_KEY="abc-123"\n', encoding="utf-8")
            with mock.patch.dict("os.environ", {}, clear=True):
                self.assertEqual(qtest.resolve_api_key([env_file]), "abc-123")


if __name__ == "__main__":
    unittest.main()
