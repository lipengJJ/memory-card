# Qwen3-VL 本地短文案 Demo

电脑端效果验证，非手机接入或手机性能结论。图片只发往本机 127.0.0.1 的 llama.cpp 服务，无云端推理。

```bash
python3 tools/story_vlm_demo/setup.py
./tools/story_vlm_demo/start.sh
```

打开 http://127.0.0.1:8879 ，支持1–5张 JPEG/PNG/WebP；不选图片时使用项目自带的3张示例插画。输出短标题和一句描述。请求耗时包含图片处理与文本生成，首次可能更慢。

模型为官方 Qwen3-VL-2B-Instruct GGUF：语言 Q4_K_M，视觉组件 Q8_0。模型和 llama.cpp 位于 `~/.cache/memory-card-vlm`，不加入源码仓库。模型为单独下载，约1.6GB；运行内存会高于文件大小。

最近一次结果写入 `latest-result.json`，仅保存模型文字，不保存上传图片。小模型可能误判画面或编造细节，需检查人物关系、地点和活动描述。
