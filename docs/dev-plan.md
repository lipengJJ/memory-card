# 记忆日签开发文档

Dec 14, 2026 · @lipeng

## 范围与开发环境

第一版是一个自用的安卓 App，不上架、不建服务器，只有生图联网。产品背景和架构图见 [记忆日签 App 方案设计](https://claude.ai/artifact/Ki3xvKWwUZdgkaCyrdkPPu)，界面见 [UI 草图](https://claude.ai/artifact/Ccr5gVbzUMWYeXjLmQo5tn)。

| 里程碑 | 日期 | 包含 |
| --- | --- | --- |
| 能用起来 | 2027-01-17 | 扫描、过滤、选片、生成（插画+故事）、确认轮播、小组件、壁纸 |
| 第一版 | 2027-01-31 | 设置（含同时设为壁纸）、费用上限、定时任务、换风格、自定义规则 |

| 需要什么 | 说明 |
| --- | --- |
| 电脑 | Mac，安装最新稳定版 Android Studio（自带 JDK 和 SDK） |
| 手机 | 安卓，打开开发者选项和 USB 调试；暂定最低支持 Android 11 |
| 语言 | Kotlin；测试脚本用 Python |
| 模型账号 | Google AI Studio 的 API key，需开通付费 |
| 代码管理 | Git；密钥不进仓库 |

需要的权限：`READ_MEDIA_IMAGES`（Android 12 及以下用 `READ_EXTERNAL_STORAGE`）、`ACCESS_MEDIA_LOCATION`、`INTERNET`、`POST_NOTIFICATIONS`、`SET_WALLPAPER`（用于“同时设为壁纸”）。Android 14 起用户可能只授权部分照片，需要引导选“全部允许”。

**待确认**：手机型号和系统版本。

## 工程结构与分层

手机首页的相册布局、相纸样式与滑动交互见[手机首页轮播设计](home-carousel.md)，可运行的网页参考见[首页轮播预览](carousel-preview.html)。

单模块工程，按包分层；`domain` 只写纯 Kotlin，不依赖安卓，方便单元测试。

```text
memory-calendar/
  app/src/main/java/com/example/memorycalendar/
    ui/        欢迎、扫描、生成中、确认、首页、设置、规则
    domain/    过滤、打分、按天选片、费用上限
    data/      db、media（系统相册）、files、settings
    analyze/   模糊、哈希、ML Kit 识别
    ai/        ImageGenerator 接口和 Gemini 实现
    work/      分析、生成、轮播三个后台任务
    widget/    桌面小组件
  app/src/test/      domain 的单元测试
  tools/qtest.py     生图效果测试脚本
```

依赖方向：`ui`、`work`、`widget` 调用 `domain`；`data`、`analyze`、`ai` 实现 `domain` 定义的接口。依赖注入先手写，不引入框架。

| 用途 | 库 |
| --- | --- |
| 界面、图片加载 | Jetpack Compose、Coil |
| 数据库、设置 | Room、DataStore |
| 后台任务、小组件 | WorkManager、Jetpack Glance |
| 网络 | OkHttp + kotlinx.serialization（直接调 REST） |
| 端侧识别 | ML Kit（人脸、中文文字、图像标签）；第二步加 MediaPipe 图像向量和 NIMA |

## 数据存储

数据全部在手机上：结构化数据进 Room，图片进 App 私有目录，原照片不复制。

```sql
-- 照片索引：每张只分析一次
photo(media_id INTEGER PRIMARY KEY, taken_at INTEGER, lat REAL, lon REAL,
      width INTEGER, height INTEGER, size_bytes INTEGER, folder TEXT,
      is_favorite INTEGER, blur REAL, phash INTEGER, face_count INTEGER,
      smile REAL, eyes_open REAL, labels TEXT, embedding BLOB,
      score REAL, reject_reason TEXT, model_ver INTEGER, analyzed_at INTEGER)
-- 索引: photo(taken_at)

-- 月计划
month_plan(month TEXT PRIMARY KEY, source_month TEXT, style TEXT,
           status TEXT)  -- DRAFT, GENERATING, WAIT_CONFIRM, ACTIVE

-- 日历卡片
card(date TEXT PRIMARY KEY, month TEXT, media_id INTEGER, status TEXT,
     art_path TEXT, thumb_path TEXT, story TEXT, updated_at INTEGER)
     -- status: PENDING, GENERATING, READY, FAILED

-- 生成记录，用于统计费用
generation_log(id INTEGER PRIMARY KEY AUTOINCREMENT, card_date TEXT,
     model TEXT, result TEXT, error TEXT, cost_usd REAL, created_at INTEGER)
```

| 内容 | 位置 |
| --- | --- |
| 插画 | `files/art/2026-12/01.png` |
| 缩略图（日历和小组件用） | `files/thumb/2026-12/01.jpg` |
| 扫描目录、周期、风格、费用上限、过滤规则 | DataStore |
| API 密钥 | Android Keystore 的密钥加密后存 DataStore |

- 换手机后照片 ID 会变，用拍摄时间加文件大小重新匹配。
- 卸载 App 会清掉插画和故事，导出备份放在第一版之后。
- 数据库结构从第一天起写 Room Migration，避免升级丢故事。

## 核心模块接口和流程

业务只依赖下面几个接口，换模型或换识别库不影响其他代码。

```kotlin
interface PhotoSource {            // 系统相册
    suspend fun query(month: YearMonth, folders: Set<String>): List<MediaItem>
}
interface PhotoAnalyzer {          // 端侧识别
    suspend fun analyze(item: MediaItem): PhotoFeatures
}
interface ImageGenerator {         // 生图
    suspend fun generate(jpeg: ByteArray, style: Style): Result<ByteArray>
}
interface StoryGenerator {         // 初始故事生成（Gemini 多模态/文本）
    suspend fun generateStory(jpeg: ByteArray, date: LocalDate, location: String?): Result<String>
}

// domain 里的纯函数
fun rejectReason(f: PhotoFeatures, rules: FilterRules): RejectReason?
fun score(f: PhotoFeatures, ctx: ScoreContext): Double
fun pickCalendar(candidates: List<Scored>, month: YearMonth): Map<LocalDate, Scored>
```

月度流程：

1. `AnalyzeWorker` 查去年当月照片，只分析新照片，写入 `photo`。
2. 过滤、打分，`pickCalendar` 按天选片，写入 `card`。
3. 用户确认选片数量和费用后，用 `BatchWorker` 将按天选好的清单作为一个 Google Batch 提交。同一个请求生成插画和初始故事，后台查询任务并下载结果。App 只上传重新压缩后的候选图，压缩时去掉 EXIF。
4. Batch 完成后在首页显示「查看生图结果」，可预览并确认加入轮播；没有生成成功的卡片展示原图。
5. 用户确认后置为 `ACTIVE`，`RotateWorker` 按周期更新小组件；若设置中开启“同时设为壁纸”，则通过 `WallpaperManager` 同步更新桌面/锁屏壁纸。

打分初始权重：0.35×收藏 + 0.25×人物表情 + 0.25×美学分 + 0.15×地点少见度。第一版没有美学分，其余三项按比例归一。缺照片的日期用前后几天补，仍不够则取往年同月。

## Gemini 生图接入

安卓月度生图使用 Nano Banana 3 的 `batchGenerateContent`。输入为带日期键的 JSONL，输出为 1K、3∶4 的插画和初始故事。后台任务保存 Google 的任务编号，下载时按日期键对应结果。若提交时断线，先查已有任务，避免重复创建。Google 的目标处理时间为 24 小时，App 会在后台继续检查。 [Google Batch 文档](https://aistudio.google.com/docs/batch-api#image-generation)

默认扫描去年同月。用户也可以指定实际存在的拍摄月份。对同一天优先选收藏、人物表情较自然、地点较少出现的照片，并去除近似重复。缺图时优先从当月前后三天补，随后从往年同月补。设备无法提供收藏或定位时，对应项不参与加分。截图、证件等通过文件名、端侧文字识别和清晰度规则尽量过滤。日期缺失的照片仍可在原图相册浏览。

Batch 图片输出按每张 US$0.0168 估算，输入及故事另外计费。App 每张预留 US$0.025 做每月 US$3 的本地预算控制，实际扣款以 Google 账单为准。Google 密钥由 Android Keystore 加密后保存在本机。

下方为现有 `qtest.py` 的单张标准调用参考。

默认用 `gemini-nano-banana-3`（每张 1K 图 0.0336 美元），效果不够再试 `gemini-3-pro-image`（0.134 美元）。两者都只有付费版；价格见 [价格页](https://aistudio.google.com/docs/pricing)。

```http
POST https://generativelanguage.googleapis.com/v1beta/interactions
x-goog-api-key: <KEY>
Content-Type: application/json
Api-Revision: 2026-05-20

{
  "model": "gemini-nano-banana-3",
  "input": [
    {"type": "text", "text": "<提示词>"},
    {"type": "image", "mime_type": "image/jpeg", "data": "<base64>"}
  ],
  "response_format": {"type": "image", "aspect_ratio": "3:4", "image_size": "1K"}
}
```

图片在响应的 `steps[]`（`type` 为 `model_output`）→ `content[]`（`type` 为 `image`）→ `data`。这条路径是按[官方文档](https://aistudio.google.com/docs/image-generation)示例推断的，第一次联调时要核对。

提示词初版：

> 把这张照片画成可爱的 Q 版插画：大头小身、线条柔和、色彩温暖。必须让本人认得出来：保留每个人的脸型特征、发型、眼镜、衣服和姿势，人数不变。如果原图里没有人，就只画原图里的风景或物体，不要凭空添加人物。背景保留原来的场景和主要物体。不要丑化，不要添加文字。

| 项 | 做法 |
| --- | --- |
| 上传前 | 摆正方向，长边缩到 1536，重新编码去掉 EXIF |
| 超时和重试 | 网络错误、429、5xx 退避重试 2 次；其他 4xx 不重试 |
| 内容被拒 | 标记 FAILED，该日显示原图 |
| 费用 | 每次调用记 `generation_log`，当月达 3 美元停止 |
| 并发 | 先串行，稳定后再提高 |

## 开发任务与验收

按 1 人、每周约 10 小时排 7 周，第 5 周结束时能在自己手机上用。

| 周 | 任务 | 验收 |
| --- | --- | --- |
| 1（12/14–12/20） | 用 `qtest.py` 测 20 张，定模型和提示词 | 多数图认得出是本人 |
| 2（12/21–12/27） | 建工程、权限、`PhotoSource`、Room | 列出去年当月照片，重启后数据还在 |
| 3（12/28–1/3） | 过滤、打分、选片及单元测试 | 自动排出一个月，无截图和证件 |
| 4（1/4–1/10） | Gemini 接入、`GenerateWorker`、确认页 | 整月生成，断网后能续做 |
| 5（1/11–1/17） | 小组件、轮播、故事（含 Gemini 初始生成）、同步壁纸、欢迎页 | 桌面显示当天卡片，开启壁纸开关可同步更新壁纸 |
| 6（1/18–1/24） | 设置（周期/顺序/同时设为壁纸等）、费用上限、定时任务 | 连续 7 天自动换图 |
| 7（1/25–1/31） | 换风格、自定义规则、修问题 | 第一版完成 |

本周待办：

- [ ] 开通 API key 和付费
- [ ] 选 20 张照片：单人、多人、室内、夜景、宠物、风景
- [ ] 跑测试脚本，记录不满意的图和原因
- [ ] 安装 Android Studio

## 测试与注意事项

单元测试覆盖 `domain`，其余在自己手机上实测。

| 测什么 | 用例 |
| --- | --- |
| 选片 | 空月份、只有几张、2 月、同一天很多张连拍 |
| 过滤 | 证件、聊天截图、模糊、夜景（不应误杀） |
| 生成 | 断网、429、被拒绝、中途杀掉 App、到费用上限 |
| 小组件 | 重启手机、跨天、省电模式 |

- **隐私**：照片上传前不经人工查看，敏感目录和人物要能屏蔽。
- **后台限制**：部分手机会停掉后台任务，打开 App 时要补做。
- **小组件内存**：只给缩略图，不给原尺寸插画。
- **元数据缺失**：微信保存的图常没有拍摄时间和地点。
- **密钥**：不写进代码和安装包，首次使用时在设置里填写。
