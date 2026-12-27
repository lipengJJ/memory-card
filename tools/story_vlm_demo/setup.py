import concurrent.futures,json,pathlib,urllib.request,tarfile,re,time
root=pathlib.Path.home()/'.cache/memory-card-vlm';root.mkdir(parents=True,exist_ok=True)
req=urllib.request.Request('https://api.github.com/repos/ggml-org/llama.cpp/releases?per_page=10',headers={'User-Agent':'memory-card-demo'})
releases=json.load(urllib.request.urlopen(req));assets=[a for j in releases for a in j['assets'] if 'macos-arm64' in a['name'].lower() and a['name'].endswith('.tar.gz')]
assert assets,'No macOS ARM64 release found'
a=assets[0]
base='https://huggingface.co/Qwen/Qwen3-VL-2B-Instruct-GGUF/resolve/main/'
items=[(a['name'],a['browser_download_url']),('Qwen3VL-2B-Instruct-Q4_K_M.gguf',base+'Qwen3VL-2B-Instruct-Q4_K_M.gguf'),('mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf',base+'mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf')]
def download(item):
 name,url=item;p=root/name
 if p.exists():return p
 print('Downloading '+name,flush=True);temp=p.with_suffix(p.suffix+'.part')
 if not name.endswith('.gguf'):
  urllib.request.urlretrieve(url,temp);temp.rename(p);return p
 req=urllib.request.Request(url+'?probe=1',headers={'Range':'bytes=0-0'})
 with urllib.request.urlopen(req,timeout=60) as r:
  assert r.status==206
  total=int(r.headers['Content-Range'].split('/')[-1])
 start=temp.stat().st_size if temp.exists() else 0
 chunks=[(n,min(n+16*1024*1024-1,total-1)) for n in range(start,total,16*1024*1024)]
 def chunk(bounds):
  a,b=bounds;out=root/(name+f'.chunk-{a}')
  if out.exists() and out.stat().st_size==b-a+1:return out
  for attempt in range(4):
   try:
    req=urllib.request.Request(url+f'?chunk={a}',headers={'Range':f'bytes={a}-{b}'})
    with urllib.request.urlopen(req,timeout=120) as r:
     assert r.status==206 and r.headers['Content-Range'].startswith(f'bytes {a}-{b}/')
     with out.open('wb') as f:
      while data:=r.read(1024*1024):f.write(data)
    assert out.stat().st_size==b-a+1
    return out
   except Exception:
    if attempt==3:raise
    time.sleep(2)
 with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:files=list(pool.map(chunk,chunks))
 with temp.open('ab') as f:
  for file in files:
   with file.open('rb') as src:
    while data:=src.read(1024*1024):f.write(data)
   file.unlink()
 assert temp.stat().st_size==total
 temp.rename(p);print('Ready '+name,flush=True);return p
with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:list(pool.map(download,items))
with tarfile.open(root/a['name']) as tar:tar.extractall(root/'runtime',filter='data')
print('Runtime and models ready in '+str(root),flush=True)
