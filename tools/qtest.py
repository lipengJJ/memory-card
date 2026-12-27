#!/usr/bin/env python3
"""Week 1 生图效果测试脚本 (qtest.py).

用法示例:
  1. 先用 --dry-run 检查待测照片与费用估算（不联网）:
     python3 tools/qtest.py --input-dir tools/photos --dry-run

  2. 单张联调（核对 Gemini Interactions API 返回结构）:
     GEMINI_API_KEY="your-key" python3 tools/qtest.py --input-dir tools/photos --limit 1 --dump-response

  3. 批量测试 20 张照片并生成对比报告:
     GEMINI_API_KEY="your-key" python3 tools/qtest.py --input-dir tools/photos --limit 20
"""

from __future__ import annotations

import argparse
import base64
import html
import io
import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from dataclasses import asdict, dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Callable

API_URL = "https://generativelanguage.googleapis.com/v1beta/interactions"
GENERATE_CONTENT_URL_TMPL = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
API_REVISION = "2026-05-20"

DEFAULT_MODEL = "gemini-nano-banana-3"
DEFAULT_STORY_MODEL = "gemini-3.5-flash-lite"
MODEL_COST_USD: dict[str, float] = {
    "gemini-nano-banana-3": 0.0336,
    "gemini-3-pro-image": 0.134,
}
DEFAULT_STORY_PROMPT = (
    "请根据这张照片的画面氛围，用温柔、日常的中文写一句不超过35字的回忆卡片小故事。"
    "不要加引号，不要编造照片里没有的人名或地名，直接输出这一句话。"
)

STYLE_PROMPTS: dict[str, str] = {
    "q": (
        "把这张照片画成可爱的 Q 版插画：大头小身、线条柔和、色彩温暖。"
        "必须让本人认得出来：保留每个人的脸型特征、发型、眼镜、衣服和姿势，人数不变。"
        "如果原图里没有人，就只画原图里的风景或物体，不要凭空添加人物。"
        "背景保留原来的场景和主要物体。不要丑化，不要添加文字。"
    ),
    "watercolor": (
        "把这张照片画成清新的日系水彩插画：水彩晕染质感、光线通透、色彩温柔。"
        "必须让本人认得出来：保留每个人的脸型特征、发型、眼镜、衣服和姿势，人数不变。"
        "如果原图里没有人，就只画原图里的风景或物体，不要凭空添加人物。"
        "背景保留原来的场景和主要物体。不要丑化，不要添加文字。"
    ),
    "film": (
        "把这张照片画成温暖的复古胶片插画：颗粒质感、柔和胶片色调、怀旧氛围。"
        "必须让本人认得出来：保留每个人的脸型特征、发型、眼镜、衣服和姿势，人数不变。"
        "如果原图里没有人，就只画原图里的风景或物体，不要凭空添加人物。"
        "背景保留原来的场景和主要物体。不要丑化，不要添加文字。"
    ),
    "sketch": (
        "把这张照片画成细腻的手绘线稿插画：干净钢笔线条、浅淡暖色点缀、绘本感。"
        "必须让本人认得出来：保留每个人的脸型特征、发型、眼镜、衣服和姿势，人数不变。"
        "如果原图里没有人，就只画原图里的风景或物体，不要凭空添加人物。"
        "背景保留原来的场景和主要物体。不要丑化，不要添加文字。"
    ),
}

SUPPORTED_EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp", ".heic", ".heif"}


@dataclass
class GenerationRecord:
    filename: str
    source_path: str
    output_path: str | None
    model: str
    style: str
    result: str  # READY | FAILED | DRY_RUN | SKIPPED_BUDGET
    error: str | None
    cost_usd: float
    duration_ms: int
    attempts: int
    created_at: str
    story: str | None = None


def discover_images(input_dir: Path, limit: int) -> list[Path]:
    """Find image files in input_dir sorted by name, capped at limit."""
    if not input_dir.exists() or not input_dir.is_dir():
        return []
    files = [
        p
        for p in sorted(input_dir.iterdir(), key=lambda x: x.name.lower())
        if p.is_file() and p.suffix.lower() in SUPPORTED_EXTENSIONS
    ]
    return files[:limit] if limit > 0 else files


def preprocess_image(image_path: Path, max_side: int = 1536) -> bytes:
    """Fix EXIF orientation, resize longest side to max_side, and re-encode JPEG without EXIF."""
    try:
        from PIL import Image, ImageOps

        with Image.open(image_path) as img:
            transposed = ImageOps.exif_transpose(img)
            rgb = transposed.convert("RGB")
            w, h = rgb.size
            if max(w, h) > max_side:
                rgb.thumbnail((max_side, max_side), Image.Resampling.LANCZOS)
            buf = io.BytesIO()
            rgb.save(buf, format="JPEG", quality=90, optimize=True)
            return buf.getvalue()
    except ImportError:
        return _preprocess_with_sips(image_path, max_side=max_side)


def _preprocess_with_sips(image_path: Path, max_side: int = 1536) -> bytes:
    """macOS sips fallback when Pillow is unavailable."""
    if shutil.which("sips") is None:
        raise RuntimeError(
            "未安装 Pillow 且系统缺少 sips；请运行: python3 -m pip install -r tools/requirements.txt"
        )
    with tempfile.TemporaryDirectory() as tmpdir:
        tmp = Path(tmpdir)
        # Step 1: Read EXIF orientation before stripping metadata
        ori_proc = subprocess.run(
            ["sips", "-g", "orientation", str(image_path)],
            capture_output=True,
            text=True,
            check=False,
        )
        orientation = 1
        for line in ori_proc.stdout.splitlines():
            if "orientation:" in line:
                val = line.split("orientation:", 1)[1].strip()
                if val.isdigit():
                    orientation = int(val)

        # Step 2: Convert to PNG intermediate to strip EXIF (GPS/camera metadata)
        mid_png = tmp / "mid.png"
        conv_proc = subprocess.run(
            ["sips", "-s", "format", "png", "-Z", str(max_side), str(image_path), "--out", str(mid_png)],
            capture_output=True,
            text=True,
            check=False,
        )
        if conv_proc.returncode != 0 or not mid_png.exists():
            raise RuntimeError(f"sips 预处理图片失败 ({image_path.name}): {conv_proc.stderr.strip()}")

        # Step 3: Apply orientation correction if needed
        ops: list[str] = []
        if orientation == 2:
            ops = ["-f", "horizontal"]
        elif orientation == 3:
            ops = ["-r", "180"]
        elif orientation == 4:
            ops = ["-f", "vertical"]
        elif orientation == 5:
            ops = ["-f", "horizontal", "-r", "270"]
        elif orientation == 6:
            ops = ["-r", "90"]
        elif orientation == 7:
            ops = ["-f", "horizontal", "-r", "90"]
        elif orientation == 8:
            ops = ["-r", "270"]
        if ops:
            subprocess.run(["sips", *ops, str(mid_png)], capture_output=True, text=True, check=False)

        # Step 4: Encode clean JPEG
        out_jpg = tmp / "clean.jpg"
        jpg_proc = subprocess.run(
            ["sips", "-s", "format", "jpeg", "-s", "formatOptions", "90", str(mid_png), "--out", str(out_jpg)],
            capture_output=True,
            text=True,
            check=False,
        )
        if jpg_proc.returncode != 0 or not out_jpg.exists():
            raise RuntimeError(f"sips 编码 JPEG 失败 ({image_path.name}): {jpg_proc.stderr.strip()}")
        return out_jpg.read_bytes()


def build_request_payload(
    jpeg_bytes: bytes,
    prompt: str,
    model: str = DEFAULT_MODEL,
    aspect_ratio: str = "3:4",
    image_size: str = "1K",
) -> dict[str, Any]:
    """Build Gemini Interactions API request body."""
    return {
        "model": model,
        "input": [
            {"type": "text", "text": prompt},
            {
                "type": "image",
                "mime_type": "image/jpeg",
                "data": base64.b64encode(jpeg_bytes).decode("ascii"),
            },
        ],
        "response_format": {
            "type": "image",
            "aspect_ratio": aspect_ratio,
            "image_size": image_size,
        },
    }


def build_story_payload(jpeg_bytes: bytes, prompt: str = DEFAULT_STORY_PROMPT) -> dict[str, Any]:
    """Build Gemini generateContent multimodal request body for short story text."""
    return {
        "contents": [
            {
                "parts": [
                    {"text": prompt},
                    {
                        "inline_data": {
                            "mime_type": "image/jpeg",
                            "data": base64.b64encode(jpeg_bytes).decode("ascii"),
                        }
                    },
                ]
            }
        ],
        "generationConfig": {"temperature": 0.7, "maxOutputTokens": 120},
    }


def extract_story_from_response(resp_json: dict[str, Any]) -> str:
    """Extract story text from Gemini generateContent response."""
    candidates = resp_json.get("candidates")
    if isinstance(candidates, list):
        for cand in candidates:
            content = cand.get("content") if isinstance(cand, dict) else None
            parts = content.get("parts") if isinstance(content, dict) else None
            if isinstance(parts, list):
                texts = [p.get("text", "").strip() for p in parts if isinstance(p, dict) and p.get("text")]
                joined = "".join(texts).strip()
                if joined:
                    return joined
    raise ValueError("故事生成响应中未找到文本内容 (期待 candidates[].content.parts[].text)")


def extract_image_from_response(resp_json: dict[str, Any]) -> tuple[bytes, str]:
    """Extract generated image bytes and mime_type from Interactions API response.

    Primary path per doc:
      steps[] (type == "model_output") -> content[] (type == "image") -> data
    Also handles common alternate fields (`outputs`, `mimeType`) if returned by API.
    """
    steps = resp_json.get("steps")
    if isinstance(steps, list):
        for step in steps:
            if not isinstance(step, dict):
                continue
            if step.get("type") not in (None, "model_output"):
                continue
            for item in step.get("content", []) or []:
                if isinstance(item, dict) and item.get("type") == "image" and item.get("data"):
                    mime = item.get("mime_type") or item.get("mimeType") or "image/png"
                    return base64.b64decode(item["data"]), mime

    outputs = resp_json.get("outputs")
    if isinstance(outputs, list):
        for item in outputs:
            if isinstance(item, dict) and item.get("type") == "image" and item.get("data"):
                mime = item.get("mime_type") or item.get("mimeType") or "image/png"
                return base64.b64decode(item["data"]), mime

    raise ValueError(
        "响应中未找到生成的图片数据 (期待 steps[].content[].data)，可用 --dump-response 查看返回结构"
    )


def redact_base64_for_debug(obj: Any) -> Any:
    """Return a copy of JSON structure with large base64 strings truncated for logging."""
    if isinstance(obj, dict):
        out = {}
        for k, v in obj.items():
            if k == "data" and isinstance(v, str) and len(v) > 80:
                out[k] = f"<base64:{len(v)} chars>"
            else:
                out[k] = redact_base64_for_debug(v)
        return out
    if isinstance(obj, list):
        return [redact_base64_for_debug(i) for i in obj]
    return obj


def _post_json(
    url: str,
    api_key: str,
    payload: dict[str, Any],
    timeout_sec: int = 90,
    extra_headers: dict[str, str] | None = None,
) -> dict[str, Any]:
    body = json.dumps(payload).encode("utf-8")
    headers = {
        "x-goog-api-key": api_key,
        "Content-Type": "application/json",
    }
    if extra_headers:
        headers.update(extra_headers)
    req = urllib.request.Request(url, data=body, method="POST", headers=headers)
    with urllib.request.urlopen(req, timeout=timeout_sec) as resp:
        return json.loads(resp.read().decode("utf-8"))


def post_interactions(
    api_key: str,
    payload: dict[str, Any],
    timeout_sec: int = 90,
) -> dict[str, Any]:
    """Perform HTTP POST to Gemini Interactions API."""
    return _post_json(
        API_URL,
        api_key,
        payload,
        timeout_sec=timeout_sec,
        extra_headers={"Api-Revision": API_REVISION},
    )


def post_generate_content(
    api_key: str,
    payload: dict[str, Any],
    timeout_sec: int = 90,
    model: str = DEFAULT_STORY_MODEL,
) -> dict[str, Any]:
    """Perform HTTP POST to Gemini generateContent API for multimodal story text."""
    url = GENERATE_CONTENT_URL_TMPL.format(model=model)
    return _post_json(url, api_key, payload, timeout_sec=timeout_sec)


class ApiCallError(Exception):
    def __init__(self, message: str, attempts: int) -> None:
        super().__init__(message)
        self.attempts = attempts


class RetryableApiError(ApiCallError):
    pass


class NonRetryableApiError(ApiCallError):
    pass


def generate_with_retry(
    api_key: str,
    payload: dict[str, Any],
    max_retries: int = 2,
    timeout_sec: int = 90,
    sender: Callable[[str, dict[str, Any], int], dict[str, Any]] | None = None,
    sleeper: Callable[[float], None] = time.sleep,
) -> tuple[dict[str, Any], int]:
    """Call API with exponential backoff on network errors, 429, and 5xx; fail fast on other 4xx."""
    send_fn = sender or post_interactions
    attempts = 0
    while True:
        attempts += 1
        try:
            return send_fn(api_key, payload, timeout_sec), attempts
        except urllib.error.HTTPError as exc:
            err_body = ""
            try:
                err_body = exc.read().decode("utf-8", errors="replace")[:500]
            except Exception:
                pass
            retryable = exc.code == 429 or 500 <= exc.code < 600
            msg = f"HTTP {exc.code}: {err_body or exc.reason}"
            if retryable and attempts <= max_retries:
                sleeper(float(2 ** (attempts - 1)))
                continue
            if retryable:
                raise RetryableApiError(msg, attempts) from exc
            raise NonRetryableApiError(msg, attempts) from exc
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            if attempts <= max_retries:
                sleeper(float(2 ** (attempts - 1)))
                continue
            raise RetryableApiError(f"网络错误: {exc}", attempts) from exc


def load_existing_spend(log_path: Path) -> float:
    """Sum cost_usd from previous real runs in generation_log.jsonl."""
    if not log_path.exists():
        return 0.0
    total = 0.0
    for line in log_path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line:
            continue
        try:
            row = json.loads(line)
            total += float(row.get("cost_usd", 0.0))
        except Exception:
            continue
    return total


def append_log(log_path: Path, record: GenerationRecord) -> None:
    log_path.parent.mkdir(parents=True, exist_ok=True)
    with log_path.open("a", encoding="utf-8") as f:
        f.write(json.dumps(asdict(record), ensure_ascii=False) + "\n")


def write_comparison_html(
    output_dir: Path,
    records: list[GenerationRecord],
    model: str,
    style: str,
    total_cost: float,
) -> Path:
    """Write a local HTML comparison report to review original vs generated images."""
    report_path = output_dir / "report.html"
    rows_html = []
    for rec in records:
        src_rel = os.path.relpath(rec.source_path, output_dir)
        out_html = (
            f'<img src="{html.escape(os.path.relpath(rec.output_path, output_dir))}" alt="generated" />'
            if rec.output_path
            else f'<div class="placeholder">{html.escape(rec.result)}<br/><small>{html.escape(rec.error or "")}</small></div>'
        )
        story_block = (
            f'<div class="story-preview">故事：{html.escape(rec.story)}</div>'
            if rec.story
            else ""
        )
        rows_html.append(
            f"""
            <div class="item">
              <div class="item-head">
                <strong>{html.escape(rec.filename)}</strong>
                <span class="badge {html.escape(rec.result.lower())}">{html.escape(rec.result)} · ${rec.cost_usd:.4f} · {rec.duration_ms}ms</span>
              </div>
              <div class="pair">
                <div class="pane"><span>原图</span><img src="{html.escape(src_rel)}" alt="original" /></div>
                <div class="pane"><span>生成图</span>{out_html}</div>
              </div>
              {story_block}
              <div class="notes">
                <label><input type="checkbox" /> 认得出是本人</label>
                <input type="text" placeholder="记录满意/不满意原因（仅本地浏览记录）" />
              </div>
            </div>
            """
        )

    doc = f"""<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8" />
<title>记忆日签 Week 1 生图评测报告</title>
<style>
  body {{ font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif; background: #f2f2f7; color: #1c1c1e; margin: 0; padding: 24px; }}
  .wrap {{ max-width: 960px; margin: 0 auto; }}
  .summary {{ background: #fff; border-radius: 18px; padding: 18px 22px; margin-bottom: 18px; box-shadow: 0 2px 12px rgba(0,0,0,0.04); }}
  .item {{ background: #fff; border-radius: 18px; padding: 16px 20px; margin-bottom: 14px; box-shadow: 0 2px 12px rgba(0,0,0,0.04); }}
  .item-head {{ display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }}
  .badge {{ font-size: 12px; padding: 4px 10px; border-radius: 999px; background: #eef4ff; color: #0066cc; font-weight: 600; }}
  .badge.failed {{ background: #ffecec; color: #c62828; }}
  .pair {{ display: grid; grid-template-columns: 1fr 1fr; gap: 14px; }}
  .pane {{ background: #f8f8fa; border-radius: 12px; padding: 10px; text-align: center; }}
  .pane span {{ display: block; font-size: 12px; color: #5c5c61; margin-bottom: 8px; }}
  .pane img {{ max-width: 100%; max-height: 360px; border-radius: 10px; object-fit: contain; }}
  .placeholder {{ height: 220px; display: flex; flex-direction: column; align-items: center; justify-content: center; color: #8e8e93; font-size: 13px; }}
  .notes {{ margin-top: 12px; display: flex; gap: 12px; align-items: center; }}
  .story-preview {{ margin-top: 12px; padding: 10px 12px; border-radius: 10px; background: #f8f8fa; font-size: 14px; color: #1c1c1e; }}
  .notes input[type=text] {{ flex: 1; padding: 8px 12px; border-radius: 10px; border: 1px solid #e5e5ea; font-size: 13px; }}
</style>
</head>
<body>
  <div class="wrap">
    <div class="summary">
      <h2>记忆日签 Week 1 生图评测报告</h2>
      <p>模型: <code>{html.escape(model)}</code> · 风格: <code>{html.escape(style)}</code> · 本次样本: {len(records)} 张 · 累计费用: <strong>${total_cost:.4f}</strong></p>
    </div>
    {''.join(rows_html)}
  </div>
</body>
</html>
"""
    report_path.write_text(doc, encoding="utf-8")
    return report_path


def resolve_api_key(env_paths: list[Path] | None = None) -> str:
    """Read GEMINI_API_KEY from environment or fallback .env files."""
    env_key = os.environ.get("GEMINI_API_KEY", "").strip()
    if env_key:
        return env_key
    candidates = env_paths or [
        Path.cwd() / ".env",
        Path(__file__).resolve().parent.parent / ".env",
    ]
    for path in candidates:
        if not path.is_file():
            continue
        for raw_line in path.read_text(encoding="utf-8").splitlines():
            line = raw_line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, v = line.split("=", 1)
            if k.strip() == "GEMINI_API_KEY":
                val = v.strip().strip('"').strip("'")
                if val:
                    return val
    return ""


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="记忆日签 Week 1 生图效果批量测试脚本")
    parser.add_argument("--input-dir", type=Path, default=Path("tools/photos"), help="测试照片目录（建议放 20 张）")
    parser.add_argument("--output-dir", type=Path, default=Path("tools/output"), help="生成结果输出目录")
    parser.add_argument("--model", default=DEFAULT_MODEL, choices=sorted(MODEL_COST_USD.keys()), help="Gemini 生图模型")
    parser.add_argument("--style", default="q", choices=sorted(STYLE_PROMPTS.keys()), help="插画风格")
    parser.add_argument("--prompt", default="", help="自定义提示词（覆盖 --style 默认提示词）")
    parser.add_argument("--limit", type=int, default=20, help="最多测试张数（默认 20）")
    parser.add_argument("--files", default="", help="只处理指定文件名（逗号分隔，例如 a.jpg,b.jpg）")
    parser.add_argument("--max-cost", type=float, default=3.0, help="累计费用上限（美元，默认 3.0）")
    parser.add_argument("--max-side", type=int, default=1536, help="上传前长边最大像素（默认 1536）")
    parser.add_argument("--dry-run", action="store_true", help="只做图片预处理与费用估算，不实际请求 API")
    parser.add_argument("--dump-response", action="store_true", help="打印脱敏后的 API 响应结构用于首次联调核对")
    parser.add_argument("--with-story", action="store_true", help="同时调 Gemini 多模态生成一句话初始小故事")
    parser.add_argument("--story-model", default=DEFAULT_STORY_MODEL, help="故事生成模型（默认 gemini-3.5-flash-lite）")
    parser.add_argument("--story-prompt", default="", help="自定义故事提示词")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    if args.files.strip():
        wanted = {name.strip() for name in args.files.split(",") if name.strip()}
        images = [p for p in discover_images(args.input_dir, 0) if p.name in wanted]
    else:
        images = discover_images(args.input_dir, args.limit)
    if not images:
        print(f"[提示] 在 {args.input_dir} 未找到测试图片。", file=sys.stderr)
        print("请放入约 20 张测试照片（单人、多人、室内、夜景、宠物、风景）后重试。", file=sys.stderr)
        return 1

    api_key = resolve_api_key()
    if not args.dry_run and not api_key:
        print("[错误] 未找到 GEMINI_API_KEY（可在环境变量或仓库根目录 .env 中配置）。", file=sys.stderr)
        return 2

    prompt = args.prompt.strip() or STYLE_PROMPTS[args.style]
    unit_cost = MODEL_COST_USD[args.model]
    run_dir = args.output_dir / args.style
    run_dir.mkdir(parents=True, exist_ok=True)
    log_path = args.output_dir / "generation_log.jsonl"
    spent = load_existing_spend(log_path)

    print(f"准备测试 {len(images)} 张照片 | 模型: {args.model} (${unit_cost:.4f}/张) | 当前累计费用: ${spent:.4f} / 上限 ${args.max_cost:.2f}")
    if args.dry_run:
        print(f"预计本次最高费用: ${len(images) * unit_cost:.4f} (DRY RUN 模式，不发送网络请求)")

    records: list[GenerationRecord] = []
    for idx, img_path in enumerate(images, start=1):
        t0 = time.monotonic()
        now_iso = datetime.now(timezone.utc).isoformat()
        if not args.dry_run and spent + unit_cost > args.max_cost + 1e-9:
            print(f"[{idx}/{len(images)}] 跳过 {img_path.name}: 将超出费用上限 ${args.max_cost:.2f}")
            rec = GenerationRecord(
                filename=img_path.name,
                source_path=str(img_path),
                output_path=None,
                model=args.model,
                style=args.style,
                result="SKIPPED_BUDGET",
                error=f"超出费用上限 ${args.max_cost:.2f}",
                cost_usd=0.0,
                duration_ms=0,
                attempts=0,
                created_at=now_iso,
            )
            records.append(rec)
            break

        try:
            jpeg_bytes = preprocess_image(img_path, max_side=args.max_side)
        except Exception as exc:
            rec = GenerationRecord(
                filename=img_path.name,
                source_path=str(img_path),
                output_path=None,
                model=args.model,
                style=args.style,
                result="FAILED",
                error=f"预处理失败: {exc}",
                cost_usd=0.0,
                duration_ms=int((time.monotonic() - t0) * 1000),
                attempts=0,
                created_at=now_iso,
            )
            records.append(rec)
            if not args.dry_run:
                append_log(log_path, rec)
            print(f"[{idx}/{len(images)}] ✗ {img_path.name}: {rec.error}")
            continue

        if args.dry_run:
            rec = GenerationRecord(
                filename=img_path.name,
                source_path=str(img_path),
                output_path=None,
                model=args.model,
                style=args.style,
                result="DRY_RUN",
                error=None,
                cost_usd=0.0,
                duration_ms=int((time.monotonic() - t0) * 1000),
                attempts=0,
                created_at=now_iso,
            )
            records.append(rec)
            print(f"[{idx}/{len(images)}] [DRY RUN] {img_path.name} -> 预处理后 JPEG {len(jpeg_bytes) // 1024} KB")
            continue

        payload = build_request_payload(jpeg_bytes, prompt=prompt, model=args.model)
        try:
            resp_json, attempts = generate_with_retry(api_key=api_key, payload=payload)
            if args.dump_response:
                print("--- API 响应结构（已脱敏 base64） ---")
                print(json.dumps(redact_base64_for_debug(resp_json), ensure_ascii=False, indent=2))
            img_bytes, mime = extract_image_from_response(resp_json)
            ext = ".jpg" if "jpeg" in mime.lower() else ".png"
            out_file = run_dir / f"{img_path.stem}{ext}"
            out_file.write_bytes(img_bytes)
            spent += unit_cost
            story_text: str | None = None
            if args.with_story:
                s_prompt = args.story_prompt.strip() or DEFAULT_STORY_PROMPT
                s_payload = build_story_payload(jpeg_bytes, prompt=s_prompt)
                try:
                    s_resp, _ = generate_with_retry(
                        api_key=api_key,
                        payload=s_payload,
                        sender=lambda k, p, t: post_generate_content(k, p, timeout_sec=t, model=args.story_model),
                    )
                    story_text = extract_story_from_response(s_resp)
                except (ApiCallError, ValueError) as story_exc:
                    story_text = f"[故事生成失败: {story_exc}]"
            rec = GenerationRecord(
                filename=img_path.name,
                source_path=str(img_path),
                output_path=str(out_file),
                model=args.model,
                style=args.style,
                result="READY",
                error=None,
                cost_usd=unit_cost,
                duration_ms=int((time.monotonic() - t0) * 1000),
                attempts=attempts,
                created_at=now_iso,
                story=story_text,
            )
            print(f"[{idx}/{len(images)}] ✓ {img_path.name} -> {out_file} ({rec.duration_ms}ms, {attempts}次)")
        except (ApiCallError, ValueError) as exc:
            attempts = exc.attempts if isinstance(exc, ApiCallError) else 1
            rec = GenerationRecord(
                filename=img_path.name,
                source_path=str(img_path),
                output_path=None,
                model=args.model,
                style=args.style,
                result="FAILED",
                error=str(exc),
                cost_usd=0.0,
                duration_ms=int((time.monotonic() - t0) * 1000),
                attempts=attempts,
                created_at=now_iso,
            )
            print(f"[{idx}/{len(images)}] ✗ {img_path.name}: {rec.error}")

        records.append(rec)
        append_log(log_path, rec)

    report = write_comparison_html(args.output_dir, records, args.model, args.style, spent)
    print(f"完成！对比报告已生成: {report}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
