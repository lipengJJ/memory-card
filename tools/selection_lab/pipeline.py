from __future__ import annotations

import hashlib
import json
import math
import re
import time
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageOps

POLICY_VERSION = 'lab-v1'
NAME_EXCLUDE = re.compile(r'screenshot|screenrecord|截[屏图]|聊天截图|身份证|护照|passport|identity.?card|收据|发票|快递面单', re.I)


def quality(image: Image.Image) -> dict:
    small = ImageOps.contain(image, (256, 256)).convert('L')
    grey = np.asarray(small, dtype=np.uint8)
    return {
        'brightness': float(grey.mean()),
        'sharpness': float(cv2.Laplacian(grey, cv2.CV_64F).var()),
        'dark_fraction': float((grey < 12).mean()),
        'light_fraction': float((grey > 245).mean()),
    }


def difference_hash(image: Image.Image) -> str:
    pixels = np.asarray(image.convert('L').resize((9, 8), Image.Resampling.LANCZOS))
    bits = (pixels[:, 1:] > pixels[:, :-1]).flatten()
    return f'{sum(int(v) << i for i, v in enumerate(bits)):016x}'


def content_reasons(metadata: str, ocr: dict, width: int, height: int) -> list[str]:
    reasons = []
    if NAME_EXCLUDE.search(metadata):
        reasons.append('文件名或来源目录疑似截图/文档')
    if ocr.get('sensitive'):
        reasons.append('OCR 检出敏感文字特征')
    if ocr.get('error'):
        reasons.append('OCR 失败，待人工检查')
    if ocr.get('status_time') and height / max(width, 1) > 1.5:
        reasons.append('顶部时钟与长屏比例疑似界面截图')
    if ocr.get('ui_word_count', 0) >= 3 and ocr.get('lines', 0) >= 8:
        reasons.append('多项界面文字疑似聊天/软件界面')
    if ocr.get('text_area', 0) > .13 and ocr.get('characters', 0) > 120:
        reasons.append('密集文字疑似文档/网页')
    return reasons


def quality_reasons(metrics: dict, width: int, height: int) -> list[str]:
    reasons = []
    if min(width, height) < 128:
        reasons.append('分辨率过低')
    if metrics['brightness'] < 28 or metrics['dark_fraction'] > .65:
        reasons.append('严重欠曝')
    if metrics['light_fraction'] > .85:
        reasons.append('大面积过曝/纯白')
    if metrics['sharpness'] < 25:
        reasons.append('清晰度不足')
    return reasons


def rank_and_select(records: list[dict], threshold: float = 5.2, hash_distance: int = 6) -> list[dict]:
    """Best-score-first, deterministic representatives. No seven-photo or overall count cap."""
    rows = [dict(row, selected=False, duplicate_of=None, decision_reasons=list(row['filter_reasons'])) for row in records]
    ranked = sorted(rows, key=lambda r: (-round(r.get('nima', -1), 4), r.get('cohort') == 'control', r['id']))
    representatives = []
    for row in ranked:
        if row['decision_reasons']:
            continue
        if row['nima'] < threshold:
            row['decision_reasons'].append('美学分低于当前门槛')
            continue
        duplicate = next((other for other in representatives
            if row['group_day'] == other['group_day']
            and abs(math.log(max(row['aspect'], .01) / max(other['aspect'], .01))) < .15
            and (row['content_sha256'] == other['content_sha256'] or (
                abs(row['quality']['brightness'] - other['quality']['brightness']) <= 25
                and (int(row['dhash'], 16) ^ int(other['dhash'], 16)).bit_count() <= hash_distance))), None)
        if duplicate:
            row['duplicate_of'] = duplicate['id']
            row['decision_reasons'].append('相似照片中保留了评分更高的一张')
        else:
            row['selected'] = True
            representatives.append(row)
    return rows


def build_nima(weights: Path):
    import tensorflow as tf
    tf.config.threading.set_intra_op_parallelism_threads(4)
    tf.config.threading.set_inter_op_parallelism_threads(2)
    base = tf.keras.applications.MobileNet(input_shape=(224, 224, 3), weights=None, include_top=False, pooling='avg')
    output = tf.keras.layers.Dense(10, activation='softmax')(tf.keras.layers.Dropout(0)(base.output))
    model = tf.keras.Model(base.inputs, output)
    # Strict topological loading. A random/unloaded model must never generate a report.
    model.load_weights(str(weights))
    return model


def nima_scores(model, images: list[np.ndarray]) -> tuple[np.ndarray, float]:
    started = time.perf_counter()
    all_probs = []
    for offset in range(0, len(images), 8):
        batch = np.stack(images[offset:offset+8]).astype(np.float32) / 127.5 - 1.0
        prediction = model(batch, training=False).numpy()
        if not np.isfinite(prediction).all() or not np.allclose(prediction.sum(1), 1, atol=1e-4):
            raise ValueError('NIMA output failed probability validation')
        all_probs.extend(prediction.tolist())
    return np.array(all_probs), (time.perf_counter() - started) * 1000
