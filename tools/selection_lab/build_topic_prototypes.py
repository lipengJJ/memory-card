"""Build offline topic prototypes using the text encoder paired with our image ONNX.

Run: .venv/bin/python tools/selection_lab/build_topic_prototypes.py
Requires tokenizers==0.21.4 and the existing selection-lab dependencies.
Downloads public model weights only; never uploads photos.
"""
from __future__ import annotations

import hashlib
import json
import urllib.request
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
from tokenizers import Tokenizer

REVISION = '2a4361b87cd76f8493625cc31f36031ee9d52110'
MODEL = 'RuteNL/MobileCLIP2-S0-OpenCLIP-ONNX'
FILES = {
    'text.onnx': 'f073494cc3c1c383f5f8396572f97e7b73b5d6116657ebb71aba80b7fea0b171',
    'text.onnx.data': '52f21c52cf421b2af19eea9f942ea8fac606c7d5e937929342c1acf3f40f3da8',
    'tokenizer.json': '43d4281659ce30b6aca2c7485944b3d73925bb7f87c7234daf3b6b094a6d618c',
}
# Distinct axes: a screenshot of a pet can match both screenshot and animal.
CATEGORIES = [
    ('format', 'photo', '实拍照片', ['a photograph of a real life scene', 'a photo taken with a camera', 'a personal photograph of everyday life']),
    ('format', 'screenshot', '截图', ['a smartphone screenshot of an app interface', 'a screenshot of a mobile phone screen', 'a screenshot of a website on a phone']),
    ('format', 'chat', '聊天界面', ['a screenshot of a chat conversation with message bubbles', 'a screenshot of a messaging app conversation', 'a screenshot of a WeChat conversation']),
    ('format', 'document', '文档', ['a photograph of a printed document with text', 'a scanned page of a document', 'a photograph of a page of written notes']),
    ('format', 'identity', '证件卡片', ['a photograph of an identity card with a portrait and text', 'a photograph of a passport identification page', 'a photograph of a Chinese national identity card']),
    ('format', 'receipt', '票据', ['a photograph of a shopping receipt', 'a photograph of a printed invoice', 'a photograph of a ticket with printed information']),
    ('format', 'illustration', '插画动漫', ['a cartoon illustration', 'an anime drawing', 'a colorful digital illustration']),
    ('format', 'id_portrait', '证件照', ['a formal ID portrait against a plain white background', 'a passport style headshot against a plain blue background', 'a formal identification portrait against a plain red background']),
    ('topic', 'animal', '动物', ['a photograph of an animal', 'a photograph of a pet cat or dog', 'a photograph of wildlife or birds']),
    ('topic', 'group', '多人合照', ['a group photo of people posing together', 'a family group portrait', 'a photograph of friends standing together']),
    ('topic', 'portrait', '单人人像', ['a portrait photograph of one person', 'a selfie of one person', 'a photograph of a person posing for the camera']),
    ('topic', 'landscape', '自然风景', ['a landscape photograph of mountains and forests', 'a photograph of a beach and the ocean', 'a scenic photograph of a lake and sunset']),
    ('topic', 'food', '美食', ['a photograph of food on a plate', 'a photograph of a meal and drinks', 'a photograph of a cake or dessert']),
    ('topic', 'building', '建筑街景', ['a photograph of buildings and architecture', 'a photograph of a city street', 'a photograph of a city skyline']),
    ('topic', 'plant', '花草植物', ['a photograph of flowers', 'a photograph of green plants', 'a close up photograph of a flower or leaves']),
    ('topic', 'object', '日常物品', ['a photograph of an everyday object', 'a photograph of household items', 'a photograph of a product on a table']),
    ('topic', 'text', '文字界面', ['an image mainly consisting of written text', 'a computer or mobile app user interface', 'a page of text and interface buttons']),
]


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open('rb') as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b''):
            h.update(chunk)
    return h.hexdigest()


def build() -> None:
    root = Path(__file__).resolve().parents[2]
    cache = root / 'tools/output/selection-lab/models/mobileclip2_s0'
    cache.mkdir(parents=True, exist_ok=True)
    for name, expected in FILES.items():
        target = cache / name
        if not target.is_file() or sha256(target) != expected:
            print('Downloading', name, flush=True)
            request = urllib.request.Request(
                f'https://huggingface.co/{MODEL}/resolve/{REVISION}/{name}',
                headers={'User-Agent': 'memory-card-topic-builder'},
            )
            temporary = target.with_suffix(target.suffix + '.download')
            with urllib.request.urlopen(request, timeout=180) as response, temporary.open('wb') as output:
                while chunk := response.read(1024 * 1024):
                    output.write(chunk)
            if sha256(temporary) != expected:
                temporary.unlink()
                raise ValueError(f'Checksum mismatch: {name}')
            temporary.replace(target)
    tokenizer = Tokenizer.from_file(str(cache / 'tokenizer.json'))
    tokenizer.enable_truncation(max_length=77)
    # This exported OpenCLIP transformer uses zero-filled context after the first
    # EOS (OpenCLIP convention), not repeated HF EOS padding. With non-causal
    # attention, changing these context tokens changes every text embedding.
    tokenizer.enable_padding(length=77, pad_id=0, pad_token='!')
    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    # ORT 1.19 arm64 lacks integer ArgMax. Token IDs are <=49407 and exactly
    # representable in float32; cast only the pooling-index branch, not embedding IDs.
    graph = onnx.load(str(cache / 'text.onnx'), load_external_data=False)
    nodes = []
    for node in graph.graph.node:
        if node.op_type == 'ArgMax' and node.input[0] == 'input_ids':
            nodes.append(onnx.helper.make_node('Cast', ['input_ids'], ['pooling_ids_float'],
                                                to=onnx.TensorProto.FLOAT))
            node.input[0] = 'pooling_ids_float'
        nodes.append(node)
    del graph.graph.node[:]
    graph.graph.node.extend(nodes)
    compatible = cache / 'text-ort119.onnx'
    onnx.save(graph, str(compatible))
    session = ort.InferenceSession(str(compatible), sess_options=options,
                                   providers=['CPUExecutionProvider'])
    print('Text inputs:', [(i.name, i.shape, i.type) for i in session.get_inputs()], flush=True)
    categories = []
    for axis, key, label, prompts in CATEGORIES:
        tokens = tokenizer.encode_batch(prompts)
        if any(t.ids[0] != 49406 or 49407 not in t.ids for t in tokens):
            raise ValueError('Missing CLIP start/end tokens')
        if any(any(t.ids[t.ids.index(49407) + 1:]) for t in tokens):
            raise ValueError('OpenCLIP context must be zero-padded after EOS')
        values = {
            'input_ids': np.array([t.ids for t in tokens], dtype=np.int64),
            'attention_mask': np.array([t.attention_mask for t in tokens], dtype=np.int64),
        }
        feeds = {}
        for item in session.get_inputs():
            source = values.get(item.name)
            if source is None:
                raise ValueError(f'Unexpected text input: {item.name}')
            feeds[item.name] = source.astype(np.int32 if item.type == 'tensor(int32)' else np.int64)
        vectors = session.run(None, feeds)[0]
        if vectors.shape != (len(prompts), 512) or not np.isfinite(vectors).all():
            raise ValueError(f'Invalid text output: {vectors.shape}')
        vectors = vectors / np.maximum(np.linalg.norm(vectors, axis=1, keepdims=True), 1e-12)
        mean = vectors.mean(axis=0)
        mean /= np.linalg.norm(mean)
        categories.append(dict(axis=axis, id=key, label=label, prompts=prompts,
                               vector=[round(float(v), 8) for v in mean]))
    signature = hashlib.sha256(json.dumps(categories, sort_keys=True).encode()).hexdigest()[:12]
    payload = dict(version=f'topics-v1-{signature}', model=MODEL, revision=REVISION, dimension=512,
                   image_preprocessing='shortest-256-center-crop-rgb-0-1',
                   visual_sha256='917e5494a5d2f47d4be34aef6d522f640f0553da22da218d02f49e2ee438533b',
                   visual_data_sha256='0090fa77264217b1993ae9de50068f151f7efea2fc19412441605b22e12c6342',
                   source_checksums=FILES, minimum_score=0.22, minimum_margin=0.015,
                   text_padding_id=0, context_length=77,
                   categories=categories)
    output = root / 'app/src/main/assets/models/topic_prototypes.json'
    output.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + '\n')
    print(f'Wrote {len(categories)} categories: {output}', flush=True)


if __name__ == '__main__':
    build()
