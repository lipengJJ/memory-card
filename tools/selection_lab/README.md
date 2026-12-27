# Memory Card 本机选片验证

在 Mac 上验证「截图和文档过滤 → 画质检查 → NIMA 美学评分 → 同日相似照片择优」，输出离线 HTML 报告。现有 Android 应用的选片逻辑不会被修改，照片不会发往模型服务。

## 已跑通的环境

macOS arm64，Python 3.11，TensorFlow 2.16.2，Apple Vision OCR。Swift 命令行工具用于编译 OCR 辅助程序。模型加载采用完整、严格的权重匹配，不允许以随机权重或规则分数代替 NIMA。

```sh
uv venv --python 3.11 .venv
uv pip install --python .venv/bin/python -r tools/selection_lab/requirements.txt
.venv/bin/python tools/selection_test.py --input-dir tools/photos --controls
```

生成 `tools/output/selection-lab/report.html` 和 `results.json`。模型权重首次从固定版本的公开仓库下载并校验 SHA-256，已有缓存时不需要联网。每次运行会重新处理输入，不复用之前的选片判断。

### MobileCLIP2-S0 嵌入与美学小头

加 `--mobileclip` 会额外加载 MobileCLIP2-S0 图像编码器（RuteNL 的 ONNX 导出，45MB，下载后校验 SHA-256；上游为 Apple 的 MobileCLIP2-S0，apple-amlr 许可），对全部图片输出 512 维 L2 归一化 embedding，保存到 `embeddings.npz`，并在报告「这次实际测试了什么」中加入嵌入耗时。macOS CPU 实测 78 张约 31 秒。

```sh
.venv/bin/python tools/selection_test.py \
  --input-dir tools/photos \
  --phone-manifest tools/output/selection-lab/phone-manifest.json \
  --controls --threshold 5.2 --mobileclip
```

小头实验（默认把 NIMA 美学分作为教师信号，做 5 折交叉验证；78 张样本目前 MAE 0.24、R² 0.30，只能说明有信号，不能替代 NIMA）：

```sh
.venv/bin/python tools/selection_lab/head.py
```

拿到真实人工标记后（在报告里标记并点「导出我的标记」），改练偏好头：

```sh
.venv/bin/python tools/selection_lab/head.py \
  --marks ~/Downloads/memory-card-selection-labels.json
```

偏好头需要至少 10 个「我会保留 / 我会排除」标记；结果写到 `tools/output/selection-lab/preference_head.json`。这里的 ONNX 嵌入只是电脑上的验证路径，Android 端仍需转成 LiteRT/TFLite、量化后再实测体积和发热。

## 抽样手机照片

脚本仅通过 ADB 读取元信息和复制指定样本，不删除或修改手机文件。默认选最近 24 张、截图目录 12 张、历史抽样 12 张，合并去重后数量可能更少。只选择小于 6 MB 的 JPG、PNG、WebP、HEIC/HEIF，部分相机原片会因此被排除。抽样有明确偏向，不能代表整个图库。

```sh
.venv/bin/python tools/selection_lab/sample_phone.py --serial YOUR_DEVICE_SERIAL
.venv/bin/python tools/selection_test.py \
  --input-dir tools/photos \
  --phone-manifest tools/output/selection-lab/phone-manifest.json \
  --controls --threshold 5.2
```

如设备序列号变化，先运行 `adb devices`，然后传入实际序列号。默认 ADB 路径与本项目工具链一致，也可以用 `--adb /absolute/path/to/adb` 指定。

## 评分和过滤

- 内容过滤使用文件名/目录、OCR 文本覆盖、多个界面词、顶部时钟与长屏比例。这里只是规则验证，尚未训练截图分类模型。不会在报告中保存识别出来的文本。
- 画质检查使用低分辨率灰度图的亮度、欠曝比例、过曝比例和 Laplacian 方差。清晰度会受纹理影响，数值不是通用质量标准。
- NIMA 使用 idealo 发布的 MobileNet AVA 美学权重。图片修正 EXIF 朝向，RGB 转换，直接以 nearest resize 到 224 × 224，再归一化到 [-1,1]，与该实现的默认单图测试预处理一致。报告保存完整的 10 档概率和均分。分布标准差不表示模型校准后的置信度。
- 初始门槛 5.2 是探索参数，尚未按用户审美标定。HTML 可交互调整门槛，不需要重新运行模型。
- 对达到门槛的照片按美学分排序，以同一天、接近的宽高比与亮度、64 位 dHash 距离最多 6 识别近似图，保留分数最高者。未知拍摄日按每张独立分组。规则仍可能错误合并相似构图，也可能漏掉大幅裁剪后的同一张图。
- 筛选不限制总张数。App 的每次最多生成 7 张 Q 图属于另一个环节，本工具不会提交生图请求。

## 怎么判断效果

打开报告，先查看「NIMA 高分却被内容过滤」里的图片，判断是否有误杀。再看「入选回忆」，标记「我会保留 / 我会排除」，导出自己的标记 JSON。对照集中的改名截图保留了像素内容，却移除了截图名称和目录，避免只验证文件名过滤。

报告中的人为构造样本包括严重欠曝、模糊、重复图、改名截图和文字文档。对照用例通过只能说明覆盖了这些场景。未完成真实照片人工标注前，不应把拦截率称为整体准确率。Mac 上的 OCR 和计时不能替代 Android ML Kit 与 LiteRT 的实机测试。

自动测试：

```sh
.venv/bin/python -m unittest discover -s tools -p test_selection_lab.py -v
```

## 权重来源

- [idealo/image-quality-assessment](https://github.com/idealo/image-quality-assessment)，第三方 NIMA 实现，项目已归档。使用其发布的 AVA 美学权重，未使用 Google 官方发布的模型文件。
- 固定提交 `dceaf7c2d218bc6e80b21d6e147e3b56a21b7f31`。
- 权重 SHA-256 为 `e563ad91b3d47410e45f7238f07ab8f6abd1bd0c4b18a4b0af9c681a21a91cb2`。
- 上游 Apache-2.0 LICENSE 会随权重下载，保存于生成目录。部署前仍需要核对具体分发材料与训练数据的许可要求。
- [NIMA 论文](https://arxiv.org/abs/1709.05424)。

真实照片、模型权重、报告、编译产物都在已被 Git 忽略的 `tools/output/` 下。代码中不含照片或 API 密钥。
