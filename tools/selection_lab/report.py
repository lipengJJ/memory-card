"""Self-contained local report. Images and annotations never leave the computer."""
import json
from pathlib import Path


def write_report(results: dict, target: Path):
    template = Path(__file__).with_name('report.html').read_text()
    payload = json.dumps(results, ensure_ascii=False).replace('<', '\\u003c')
    target.write_text(template.replace('/*RESULTS*/', payload), encoding='utf8')
