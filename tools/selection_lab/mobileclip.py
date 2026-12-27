"""MobileCLIP2-S0 image embeddings for the local selection lab.

Only the image encoder is used. The 512-d embeddings are reused for similarity
grouping and for the small aesthetic head experiment. The ONNX export is the
OpenCLIP wrapper from RuteNL/MobileCLIP2-S0-OpenCLIP-ONNX; upstream weights are
Apple's MobileCLIP2-S0 (apple-amlr license).
"""
from __future__ import annotations

import hashlib
import time
import urllib.request
from pathlib import Path

import numpy as np
from PIL import Image, ImageOps

MODEL_ID = 'MobileCLIP2-S0-OpenCLIP-ONNX'
BASE_URL = 'https://huggingface.co/RuteNL/MobileCLIP2-S0-OpenCLIP-ONNX/resolve/main/'
FILES = {
    'visual.onnx': '917e5494a5d2f47d4be34aef6d522f640f0553da22da218d02f49e2ee438533b',
    'visual.onnx.data': '0090fa77264217b1993ae9de50068f151f7efea2fc19412441605b22e12c6342',
}
EMBEDDING_DIM = 512
IMAGE_SIZE = 256


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with open(path, 'rb') as handle:
        for block in iter(lambda: handle.read(1024 * 1024), b''):
            digest.update(block)
    return digest.hexdigest()


def ensure_model(target: Path) -> Path:
    target.mkdir(parents=True, exist_ok=True)
    for name, expected in FILES.items():
        path = target / name
        if not path.is_file() or sha256(path) != expected:
            request = urllib.request.Request(BASE_URL + name, headers={'User-Agent': 'memory-card-lab'})
            with urllib.request.urlopen(request, timeout=180) as response:
                path.write_bytes(response.read())
            if sha256(path) != expected:
                path.unlink(missing_ok=True)
                raise RuntimeError(f'MobileCLIP weight hash mismatch: {name}')
    return target / 'visual.onnx'


def preprocess(path: str | Path) -> np.ndarray:
    with Image.open(path) as source:
        image = ImageOps.exif_transpose(source).convert('RGB')
    width, height = image.size
    scale = IMAGE_SIZE / min(width, height)
    new_width, new_height = max(1, round(width * scale)), max(1, round(height * scale))
    if (new_width, new_height) != (width, height):
        image = image.resize((new_width, new_height), Image.Resampling.BILINEAR)
    left, top = (new_width - IMAGE_SIZE) // 2, (new_height - IMAGE_SIZE) // 2
    image = image.crop((left, top, left + IMAGE_SIZE, top + IMAGE_SIZE))
    array = np.asarray(image, dtype=np.float32) / 255.0
    return np.ascontiguousarray(array.transpose(2, 0, 1)[None, ...])


class MobileClipEncoder:
    def __init__(self, model_path: Path, threads: int = 4):
        import onnxruntime as ort
        options = ort.SessionOptions()
        options.intra_op_num_threads = threads
        options.inter_op_num_threads = 1
        self.session = ort.InferenceSession(str(model_path), sess_options=options,
                                            providers=['CPUExecutionProvider'])
        self.input_name = self.session.get_inputs()[0].name

    def embed_paths(self, paths: list[str | Path], batch_size: int = 8) -> tuple[np.ndarray, float]:
        started = time.perf_counter()
        embeddings = []
        for offset in range(0, len(paths), batch_size):
            batch = np.concatenate([preprocess(path) for path in paths[offset:offset + batch_size]], axis=0)
            output = self.session.run(None, {self.input_name: batch.astype(np.float32)})[0]
            norms = np.linalg.norm(output, axis=1, keepdims=True)
            embeddings.append((output / np.maximum(norms, 1e-12)).astype(np.float32))
        if not embeddings:
            return np.zeros((0, EMBEDDING_DIM), dtype=np.float32), (time.perf_counter() - started) * 1000
        return np.concatenate(embeddings, axis=0), (time.perf_counter() - started) * 1000
