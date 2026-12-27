"""Download a pinned third-party NIMA MobileNet implementation's published AVA weights."""
import hashlib
import urllib.request
from pathlib import Path

WEIGHTS_SHA256 = 'e563ad91b3d47410e45f7238f07ab8f6abd1bd0c4b18a4b0af9c681a21a91cb2'
COMMIT = 'dceaf7c2d218bc6e80b21d6e147e3b56a21b7f31'
ORIGIN = f'https://raw.githubusercontent.com/idealo/image-quality-assessment/{COMMIT}'


def ensure_weights(directory: Path) -> Path:
    directory.mkdir(parents=True, exist_ok=True)
    target = directory / 'nima-mobilenet-aesthetic.hdf5'
    if not target.exists():
        temporary = target.with_suffix('.download')
        urllib.request.urlretrieve(f'{ORIGIN}/models/MobileNet/weights_mobilenet_aesthetic_0.07.hdf5', temporary)
        if hashlib.sha256(temporary.read_bytes()).hexdigest() != WEIGHTS_SHA256:
            raise ValueError('Downloaded NIMA weights have an unexpected checksum')
        temporary.replace(target)
    if hashlib.sha256(target.read_bytes()).hexdigest() != WEIGHTS_SHA256:
        raise ValueError('NIMA weights checksum mismatch')
    license_path = directory / 'LICENSE.idealo.txt'
    if not license_path.exists():
        urllib.request.urlretrieve(f'{ORIGIN}/LICENSE', license_path)
    return target
