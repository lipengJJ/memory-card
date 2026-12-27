import base64,json,pathlib,time,urllib.request,urllib.error
from http.server import ThreadingHTTPServer,BaseHTTPRequestHandler
ROOT=pathlib.Path(__file__).resolve().parents[2]
PROMPT='分析全部图片，按输入顺序逐张给出不超过12字的可见事实，再综合输出简体中文短标题和一句描述。必须覆盖不同图片内容，不能只描述第一张。图片不一定是同一事件或同一批人物。禁止推测地点、人物身份关系、时间和经历，禁止使用情侣、夫妻、家人、新人、第一次等词。标题6到10字，描述15到30字。只返回JSON，字段facts（逐图事实字符串数组）、title、description，不要其他文字。'
class Handler(BaseHTTPRequestHandler):
 def send(self,status,value,mime='application/json; charset=utf-8'):
  data=value.encode() if isinstance(value,str) else json.dumps(value,ensure_ascii=False).encode();self.send_response(status);self.send_header('Content-Type',mime);self.send_header('Content-Length',str(len(data)));self.end_headers();self.wfile.write(data)
 def do_GET(self):
  if self.path=='/':return self.send(200,(ROOT/'tools/story_vlm_demo/index.html').read_text(),'text/html; charset=utf-8')
  if self.path=='/health':
   try:
    with urllib.request.urlopen('http://127.0.0.1:8089/health',timeout=2) as r:return self.send(200,json.load(r))
   except Exception:return self.send(503,{'status':'模型正在加载或尚未启动'})
  self.send(404,{'error':'Not found'})
 def do_POST(self):
  if self.path!='/generate':return self.send(404,{})
  try:
   length=int(self.headers.get('Content-Length',0))
   if length>25*1024*1024:return self.send(413,{'error':'图片总量过大'})
   payload=json.loads(self.rfile.read(length));images=payload.get('images',[])
   if not images:
    images=['data:image/webp;base64,'+base64.b64encode((ROOT/f'app/src/main/res/drawable-nodpi/welcome_{i}.webp').read_bytes()).decode() for i in [4,1,3]]
   if len(images)>5:return self.send(400,{'error':'最多选择5张图片'})
   if any(not isinstance(i,str) or not i.startswith('data:image/') for i in images):return self.send(400,{'error':'只支持本地图片'})
   parts=[{'type':'text','text':PROMPT}]+[{'type':'image_url','image_url':{'url':i}} for i in images]
   request=urllib.request.Request('http://127.0.0.1:8089/v1/chat/completions',data=json.dumps({'messages':[{'role':'user','content':parts}],'temperature':.2,'max_tokens':320}).encode(),headers={'Content-Type':'application/json'})
   start=time.monotonic()
   with urllib.request.urlopen(request,timeout=240) as r:result=json.load(r)
   text=result['choices'][0]['message']['content'];answer={'text':text,'seconds':round(time.monotonic()-start,2),'images':len(images),'model':'Qwen3-VL-2B-Instruct Q4_K_M + vision Q8_0'}
   (ROOT/'tools/story_vlm_demo/latest-result.json').write_text(json.dumps(answer,ensure_ascii=False,indent=2));self.send(200,answer)
  except Exception as e:self.send(500,{'error':str(e)})
print('Demo: http://127.0.0.1:8879',flush=True)
ThreadingHTTPServer(('127.0.0.1',8879),Handler).serve_forever()
