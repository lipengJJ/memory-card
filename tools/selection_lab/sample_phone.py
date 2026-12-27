#!/usr/bin/env python3
"""Read-only, bounded sample of a connected Android's indexed photos. No photo uploads."""
from __future__ import annotations
import argparse
import json
import random
import re
import subprocess
from pathlib import Path


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial',required=True)
    parser.add_argument('--adb',type=Path,default=Path.home()/'.cache/memory-card-android/sdk/platform-tools/adb')
    parser.add_argument('--output',type=Path,default=Path('tools/output/selection-lab'))
    parser.add_argument('--seed',type=int,default=42)
    parser.add_argument('--recent',type=int,default=24)
    parser.add_argument('--screenshots',type=int,default=12)
    parser.add_argument('--history',type=int,default=12)
    parser.add_argument('--max-file-bytes',type=int,default=6_000_000)
    args=parser.parse_args()
    for n in (args.recent,args.screenshots,args.history):
        if n<0: parser.error('Sample sizes must be non-negative')
    command=[str(args.adb),'-s',args.serial]
    query='content query --uri content://media/external/images/media --projection _id:_display_name:relative_path:_size --sort "date_added DESC"'
    indexed=subprocess.run(command+['shell',query],capture_output=True,text=True,check=True)
    rows=[]
    for line in indexed.stdout.splitlines():
        match=re.match(r'Row: \d+ _id=(\d+), _display_name=(.*?), relative_path=(.*?), _size=(\d+)$',line)
        if not match: continue
        id,name,directory,size=match.groups()
        if 0<int(size)<=args.max_file_bytes and Path(name).suffix.lower() in {'.jpg','.jpeg','.png','.webp','.heic','.heif'}:
            rows.append(dict(id=id,name=name,directory=directory,size=int(size)))
    if not rows: raise SystemExit('No accessible indexed photo metadata returned. Check the phone connection and access.')
    rng=random.Random(args.seed)
    shots=[r for r in rows if re.search('screenshot|截[屏图]',r['name']+r['directory'],re.I)]
    pools=[('recent',rows[:args.recent]),('screenshot',rng.sample(shots,min(args.screenshots,len(shots)))),('history',rng.sample(rows,min(args.history,len(rows))))]
    chosen=[];seen=set()
    for label,pool in pools:
        for row in pool:
            if row['id'] not in seen:
                chosen.append(dict(row,stratum=label));seen.add(row['id'])
    args.output.mkdir(parents=True,exist_ok=True)
    destination=args.output/'phone';destination.mkdir(exist_ok=True)
    manifest=[];failed=[]
    for i,row in enumerate(chosen):
        file=destination/(row['id']+Path(row['name']).suffix.lower())
        if not file.exists() or file.stat().st_size!=row['size']:
            response=subprocess.run(command+['pull','/sdcard/'+row['directory']+row['name'],str(file)],capture_output=True)
            if response.returncode:
                failed.append(row['id']);continue
        manifest.append(dict(row,local=str(file.resolve())))
        print(f'{i+1}/{len(chosen)} copied',flush=True)
    result=args.output/'phone-manifest.json'
    result.write_text(json.dumps(manifest,ensure_ascii=False,indent=2))
    (args.output/'sampling.json').write_text(json.dumps(dict(seed=args.seed,indexed=len(indexed.stdout.splitlines()),eligible=len(rows),copied=len(manifest),failed=failed),indent=2))
    print(f'Saved {len(manifest)} local samples to {result}')


if __name__=='__main__': main()
