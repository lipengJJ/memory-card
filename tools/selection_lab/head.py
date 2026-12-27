"""Small linear heads over MobileCLIP2-S0 embeddings.

The aesthetic head distils the existing NIMA aesthetic score for offline
evaluation. The preference head trains on labels exported from report.html
(keep/reject/unsure). Both are tiny and can later be shipped with the encoder.
"""
from __future__ import annotations

import argparse
import json
import math
from datetime import datetime
from pathlib import Path

import numpy as np


def load_embeddings(path: Path) -> dict[str, np.ndarray]:
    data = np.load(path, allow_pickle=False)
    ids = [str(value) for value in data['ids']]
    return {item_id: row.astype(np.float64) for item_id, row in zip(ids, data['embeddings'])}


def _ridge_fit(X: np.ndarray, y: np.ndarray, alpha: float) -> tuple[np.ndarray, float]:
    design = np.concatenate([X, np.ones((len(X), 1))], axis=1)
    regularizer = np.eye(design.shape[1]) * alpha
    regularizer[-1, -1] = 0.0
    theta = np.linalg.solve(design.T @ design + regularizer, design.T @ y)
    return theta[:-1], float(theta[-1])


def _predict(X: np.ndarray, weights: np.ndarray, bias: float) -> np.ndarray:
    return X @ weights + bias


def _cross_validate(X: np.ndarray, y: np.ndarray, alpha: float, folds: int = 5) -> tuple[float, float, np.ndarray]:
    order = np.random.default_rng(0).permutation(len(X))
    fold_ids = np.empty(len(X), dtype=int)
    fold_ids[order] = np.arange(len(X)) % folds
    predictions = np.empty(len(X))
    for fold in range(folds):
        test = fold_ids == fold
        train = ~test
        weights, bias = _ridge_fit(X[train], y[train], alpha)
        predictions[test] = _predict(X[test], weights, bias)
    mae = float(np.mean(np.abs(predictions - y)))
    variance = float(np.sum((y - y.mean()) ** 2))
    r2 = 1.0 - float(np.sum((predictions - y) ** 2)) / variance if variance > 0 else 0.0
    return mae, r2, predictions


def train_aesthetic_head(results_path: Path, embeddings_path: Path, output_path: Path) -> dict:
    results = json.loads(results_path.read_text())
    embeddings = load_embeddings(embeddings_path)
    rows = [r for r in results['records'] if r.get('id') in embeddings and 'nima' in r]
    X = np.stack([embeddings[r['id']] for r in rows])
    y = np.array([r['nima'] for r in rows], dtype=np.float64)
    best = None
    for alpha in (0.01, 0.1, 1.0, 10.0, 100.0, 1000.0):
        mae, r2, _ = _cross_validate(X, y, alpha)
        if best is None or mae < best[0]:
            best = (mae, r2, alpha)
    cv_mae, cv_r2, alpha = best
    weights, bias = _ridge_fit(X, y, alpha)
    payload = {
        'target': 'nima_aesthetic',
        'model': 'MobileCLIP2-S0 + linear head',
        'embedding_dim': int(X.shape[1]),
        'alpha': alpha,
        'samples': len(y),
        'cv_mae': round(cv_mae, 5),
        'cv_r2': round(cv_r2, 5),
        'weights': [round(float(value), 8) for value in weights],
        'bias': round(bias, 8),
        'created': datetime.now().astimezone().isoformat(),
    }
    output_path.write_text(json.dumps(payload, ensure_ascii=False, indent=2))
    return payload


def _sigmoid(values: np.ndarray) -> np.ndarray:
    return 1.0 / (1.0 + np.exp(-np.clip(values, -30, 30)))


def _logistic_fit(X: np.ndarray, y: np.ndarray, l2: float = 1.0, steps: int = 3000, lr: float = 0.5):
    weights = np.zeros(X.shape[1])
    bias = 0.0
    for _ in range(steps):
        predicted = _sigmoid(X @ weights + bias)
        error = predicted - y
        gradient = X.T @ error / len(y) + l2 * weights / len(y)
        weights -= lr * gradient
        bias -= lr * float(np.mean(error))
    return weights, float(bias)


def _auc(y: np.ndarray, scores: np.ndarray) -> float | None:
    positives = y == 1
    negatives = y == 0
    if positives.sum() == 0 or negatives.sum() == 0:
        return None
    ranks = np.argsort(np.argsort(scores)) + 1
    return float((ranks[positives].sum() - positives.sum() * (positives.sum() + 1) / 2)
                 / (positives.sum() * negatives.sum()))


def train_preference_head(marks_path: Path, embeddings_path: Path, output_path: Path) -> dict:
    marks = json.loads(marks_path.read_text())
    labels = marks.get('labels', [])
    embeddings = load_embeddings(embeddings_path)
    rows = [
        (embeddings[item['id']], 1.0 if item['label'] == 'keep' else 0.0)
        for item in labels
        if item.get('label') in ('keep', 'reject') and item.get('id') in embeddings
    ]
    if len(rows) < 10:
        raise SystemExit('至少需要 10 个「我会保留 / 我会排除」标记来训练偏好头。')
    X = np.stack([row[0] for row in rows])
    y = np.array([row[1] for row in rows], dtype=np.float64)
    order = np.random.default_rng(0).permutation(len(X))
    fold_ids = np.empty(len(X), dtype=int)
    fold_ids[order] = np.arange(len(X)) % 5
    predictions = np.empty(len(X))
    for fold in range(5):
        test = fold_ids == fold
        train = ~test
        if len(set(y[train])) < 2:
            predictions[test] = float(y[train].mean())
            continue
        weights, bias = _logistic_fit(X[train], y[train])
        predictions[test] = _sigmoid(X[test] @ weights + bias)
    accuracy = float(np.mean((predictions >= 0.5) == (y >= 0.5)))
    auc = _auc(y, predictions)
    weights, bias = _logistic_fit(X, y)
    payload = {
        'target': 'user_keep_reject',
        'model': 'MobileCLIP2-S0 + logistic head',
        'embedding_dim': int(X.shape[1]),
        'samples': len(y),
        'keep': int(y.sum()),
        'reject': int((y == 0).sum()),
        'cv_accuracy': round(accuracy, 5),
        'cv_auc': None if auc is None else round(auc, 5),
        'weights': [round(float(value), 8) for value in weights],
        'bias': round(bias, 8),
        'created': datetime.now().astimezone().isoformat(),
    }
    output_path.write_text(json.dumps(payload, ensure_ascii=False, indent=2))
    return payload


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--results', type=Path, default=Path('tools/output/selection-lab/results.json'))
    parser.add_argument('--embeddings', type=Path, default=Path('tools/output/selection-lab/embeddings.npz'))
    parser.add_argument('--marks', type=Path)
    parser.add_argument('--output-dir', type=Path, default=Path('tools/output/selection-lab'))
    args = parser.parse_args()
    if args.marks:
        payload = train_preference_head(args.marks, args.embeddings,
                                        args.output_dir / 'preference_head.json')
    else:
        payload = train_aesthetic_head(args.results, args.embeddings,
                                       args.output_dir / 'aesthetic_head.json')
    print(json.dumps({k: v for k, v in payload.items() if k not in ('weights',)}, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
