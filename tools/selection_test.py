#!/usr/bin/env python3
"""Run the complete local selection experiment and write an offline review report."""
from __future__ import annotations
import argparse
import hashlib
import json
import os
import subprocess
import shutil
import time
from datetime import datetime
from pathlib import Path

os.environ.setdefault('TF_CPP_MIN_LOG_LEVEL', '2')
import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont, ImageOps
from pillow_heif import register_heif_opener
from selection_lab.models import ensure_weights, WEIGHTS_SHA256, COMMIT
from selection_lab.mobileclip import (MobileClipEncoder, MODEL_ID as MOBILECLIP_MODEL,
    FILES as MOBILECLIP_FILES, EMBEDDING_DIM as MOBILECLIP_DIM, ensure_model as ensure_mobileclip)
from selection_lab.pipeline import build_nima, content_reasons, quality, quality_reasons, difference_hash, nima_scores, rank_and_select
from selection_lab.report import write_report

register_heif_opener()
EXTENSIONS = {'.jpg','.jpeg','.png','.webp','.heic','.heif'}


def fixtures(items, output):
    directory = output / 'controls'; directory.mkdir(exist_ok=True)
    first = next(item for item in items if item['cohort'] == 'project')
    with Image.open(first['path']) as source:
        im = ImageOps.exif_transpose(source).convert('RGB'); im.thumbnail((1200,1200))
        base_day = str(source.getexif().get(36867, 'fixture')).replace(':','-')[:10]
    cases = [
        ('control_dark', Image.fromarray((np.asarray(im)*.025).astype('uint8')), 'quality', False),
        ('control_blur', im.filter(ImageFilter.GaussianBlur(18)), 'quality', False),
    ]
    for name, image, kind, expected in cases:
        file = directory / (name+'.jpg'); image.save(file, quality=95)
        items.append(dict(path=str(file.resolve()), name=name+'.jpg', metadata=name, cohort='control', control=kind,
            expected=expected, source_id=first['id'], group_day=base_day, id=name))
    duplicate_source = next((item for item in items if item['cohort'] == 'project' and item != first), first)
    file = directory / ('control_duplicate' + Path(duplicate_source['path']).suffix.lower())
    shutil.copy2(duplicate_source['path'], file)
    items.append(dict(path=str(file.resolve()),name=file.name,metadata=file.name,cohort='control',control='duplicate',
        expected=None,source_id=duplicate_source['id'],id='control_duplicate'))
    shots = [item for item in items if item.get('stratum') == 'screenshot'][:8]
    for i,item in enumerate(shots):
        file = directory/f'renamed_{i:02d}.jpg'
        with Image.open(item['path']) as src: ImageOps.exif_transpose(src).convert('RGB').save(file,quality=95)
        items.append(dict(path=str(file.resolve()),name=f'photo_{i:02d}.jpg',metadata=f'photo_{i:02d}.jpg',cohort='control',
            control='renamed_screenshot',expected=False,source_id=item['id'],id=f'renamed-{i:02d}'))
    document = Image.new('RGB',(900,1200),'white')
    draw = ImageDraw.Draw(document);font = ImageFont.truetype('/System/Library/Fonts/Supplemental/Arial.ttf',24)
    draw.text((60,40),'MONTHLY EXPENSE STATEMENT',font=font,fill='black')
    for row in range(22):
        draw.text((60,110+row*44),f'{row+1:02d}    Payment record     2026-12-{row+1:02d}      $ 120.00',font=font,fill='black')
    file=directory/'photo_record.png';document.save(file)
    items.append(dict(path=str(file.resolve()),name='photo_record.png',metadata='photo_record.png',cohort='control',control='document',expected=False,id='control-document'))
    return items


def run(args):
    output=args.output.resolve();output.mkdir(parents=True,exist_ok=True)
    thumbs=output/'thumbs';thumbs.mkdir(exist_ok=True)
    ocrdir=output/'ocr-inputs';ocrdir.mkdir(exist_ok=True)
    items=[]
    for directory in args.input_dir:
        for path in sorted(directory.rglob('*')):
            if path.is_file() and path.suffix.lower() in EXTENSIONS:
                items.append(dict(path=str(path.resolve()),name=path.name,metadata=path.name,cohort='project',id=hashlib.sha256(str(path.resolve()).encode()).hexdigest()[:14]))
    if args.phone_manifest:
        for row in json.loads(args.phone_manifest.read_text()):
            items.append(dict(path=row['local'],name=row['name'],metadata=row['directory']+row['name'],cohort='phone',stratum=row['stratum'],id='phone-'+row['id']))
    if args.controls: items=fixtures(items,output)
    if not items: raise SystemExit('No input images found')
    records=[];model_inputs=[];paths=[];failures=[]
    begin=time.perf_counter()
    for item in items:
        try:
            start=time.perf_counter()
            with Image.open(item['path']) as src:
                exif=src.getexif();exif_date=exif.get(36867) or exif.get(306)
                image=ImageOps.exif_transpose(src).convert('RGB')
            width,height=image.size
            group_day=item.get('group_day') or str(exif_date or '').replace(':','-')[:10] or 'unknown:'+item['id']
            content_hash=hashlib.sha256(image.tobytes()).hexdigest()
            thumb=ImageOps.contain(image,(480,480));thumb.save(thumbs/f"{item['id']}.jpg",quality=85)
            ocr_image=ImageOps.contain(image,(1280,1280));ocrpath=ocrdir/f"{item['id']}.jpg";ocr_image.save(ocrpath,quality=95)
            record={**item,'width':width,'height':height,'aspect':width/height,'group_day':group_day,
                'quality':quality(image),'dhash':difference_hash(image),'content_sha256':content_hash,
                'thumb':'thumbs/'+item['id']+'.jpg','decode_quality_ms':(time.perf_counter()-start)*1000}
            records.append(record);paths.append(str(ocrpath));model_inputs.append(np.asarray(image.resize((224,224),Image.Resampling.NEAREST)))
        except Exception as error: failures.append(dict(id=item['id'],name=item['name'],error=str(error)))
    by_id = {record['id']: record for record in records}
    for record in records:
        if record.get('source_id') in by_id and record.get('control') == 'duplicate':
            record['group_day'] = by_id[record['source_id']]['group_day']
    preprocessing_ms=(time.perf_counter()-begin)*1000
    print(f'Prepared {len(records)} images, unreadable {len(failures)}',flush=True)
    executable=output/'ocr-local';swift=Path(__file__).parent/'selection_lab/ocr.swift'
    if not executable.exists() or swift.stat().st_mtime>executable.stat().st_mtime:
        subprocess.run(['swiftc','-O',str(swift),'-o',str(executable)],check=True)
    start=time.perf_counter()
    ocr_run=subprocess.run([str(executable),*paths],capture_output=True,text=True,check=True)
    ocrs={row['path']:row for row in (json.loads(line) for line in ocr_run.stdout.splitlines())}
    ocr_ms=(time.perf_counter()-start)*1000
    for record,path in zip(records,paths):
        record['ocr']=ocrs.get(path,{'error':'Missing OCR output'})
        record['ocr'].pop('path',None)
        record['filter_reasons']=content_reasons(record['metadata'],record['ocr'],record['width'],record['height'])+quality_reasons(record['quality'],record['width'],record['height'])
    weights=ensure_weights(output/'models');start=time.perf_counter();model=build_nima(weights)
    model_load_ms=(time.perf_counter()-start)*1000
    # Prewarm one non-private black image. Actual inference timings exclude model initialization.
    model(np.zeros((1,224,224,3),dtype=np.float32),training=False)
    probabilities,inference_ms=nima_scores(model,model_inputs)
    for record,dist in zip(records,probabilities):
        score=float(dist @ np.arange(1,11));record['nima']=score
        record['nima_std']=float(np.sqrt(dist @ (np.arange(1,11)-score)**2))
        record['distribution']=dist.tolist()
    embedding_ms=None
    duplicate_cosine=None
    if args.mobileclip:
        model_path=ensure_mobileclip(output/'models'/'mobileclip2_s0')
        encoder=MobileClipEncoder(model_path)
        embeddings,embedding_ms=encoder.embed_paths([record['path'] for record in records])
        np.savez_compressed(output/'embeddings.npz',
            ids=np.array([record['id'] for record in records]), embeddings=embeddings)
        by_id={record['id']: index for index,record in enumerate(records)}
        for record in records:
            if record.get('control')=='duplicate' and record.get('source_id') in by_id:
                duplicate_cosine=float(embeddings[by_id[record['id']]] @ embeddings[by_id[record['source_id']]])
                break
    selected=rank_and_select(records,args.threshold)
    timing=dict(preprocessing=preprocessing_ms,ocr=ocr_ms,model_load=model_load_ms,nima=inference_ms)
    if embedding_ms is not None: timing['mobileclip']=embedding_ms
    summary=dict(images=len(records),selected=sum(r['selected'] for r in selected),unreadable=failures,
        threshold=args.threshold,weights_sha256=WEIGHTS_SHA256,upstream_commit=COMMIT,
        model='idealo NIMA MobileNet AVA',preprocessing='RGB; EXIF orientation; 224x224 nearest resize; [-1,1]',
        content_filter='Metadata and Apple Vision OCR heuristics; not a trained screenshot classifier',
        timing_ms=timing,
        created=datetime.now().astimezone().isoformat())
    if args.mobileclip:
        summary['mobileclip_model']=MOBILECLIP_MODEL
        summary['mobileclip_dim']=MOBILECLIP_DIM
        summary['mobileclip_weights_sha256']=MOBILECLIP_FILES
        if duplicate_cosine is not None: summary['mobileclip_duplicate_cosine']=duplicate_cosine
    results=dict(summary=summary,records=selected)
    (output/'results.json').write_text(json.dumps(results,ensure_ascii=False,indent=2))
    write_report(results,output/'report.html')
    print(json.dumps(summary,ensure_ascii=False,indent=2),flush=True)
    print('Report:',output/'report.html',flush=True)


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input-dir',type=Path,action='append',default=[])
    parser.add_argument('--phone-manifest',type=Path)
    parser.add_argument('--output',type=Path,default=Path('tools/output/selection-lab'))
    parser.add_argument('--threshold',type=float,default=5.2)
    parser.add_argument('--controls',action='store_true')
    parser.add_argument('--mobileclip',action='store_true',
        help='Extract MobileCLIP2-S0 512-d embeddings and save embeddings.npz')
    run(parser.parse_args())
