# 市面相册 App 显示与交互调研

调研时间：2026-12-23（Asia/Singapore）

调研对象：Apple Photos（iOS 26/27 周期）、Google Photos、Samsung Gallery（One UI）、小米相册（HyperOS/云相册说明）、OPPO ColorOS Photos、vivo OriginOS 相册、华为 HarmonyOS 图库 / 荣耀 MagicOS 图库、Immich（自建相册）。

目标：拆解“首页怎么进、时间轴怎么看、回忆/故事怎么展现、单张怎么操作、怎么筛选与搜索”，并对照「记忆日签」当前形态给出可执行建议。

---

## 一、结论先行

1. **主流 App 基本都是“三层结构”**：
   - 时间轴/全量照片：负责找东西、快速浏览。
   - 合集/智能分类：负责发现（人物、地点、旅行、主题、相册、文档、截图、收藏）。
   - 回忆/故事/时刻：负责情绪价值，通常是自动生成，入口按产品定位决定强弱。
2. **回忆的入口没有统一答案**：
   - Google Photos 曾经把 Memories 放底部栏，后来移入 Collections（改叫 Moments），同时保留主 Photos 顶部回忆轮播。
   - Apple 把 Memories 放在 Collections 里，而不是单独底部 Tab。
   - Samsung 保留独立 Stories 入口；OPPO/vivo/华为/荣耀等中国厂商普遍把“回忆/时刻/时光相册”做得更显眼，很多在相册首页顶部出现，也有独立入口。
   - 因为「记忆日签」的产品核心就是故事回忆，保留独立「回忆」Tab 是合理的，不需要盲目照搬 Google 的三 Tab。
3. **时间轴的两项关键交互是“多级缩放”和“日期快速定位”**：
   - 双指捏合改变密度/切换年、月、日视图。
   - 右侧滚动条/时间轴拖拽，快速跳到某一年/月。
   - 主流的中国厂商尤其强调“年/月/日三级视图 + 顶部时间线”。
4. **单张查看的共同范式已经非常稳定**：
   - 全屏查看、左右滑动、捏合/双击缩放、拖动照片退出/返回、点一下隐藏或显示控件。
   - 控件尽量少，工具通过底部操作栏或“更多”收起来。
5. **搜索越来越像一个独立能力，而且在向 AI 迁移**：
   - Apple Photos 把 Search 从顶部挪到底部独立 Tab。
   - Google Photos 底部有 Ask/Search，Ask Photos 支持自然语言问题，并在结果页提供 Classic / AI 切换 [13]。
   - 中国厂商更多把 AI 用在“识别 + 配文 + 自动成片/回忆”上。
6. **目前「记忆日签」已经具备一些成熟相册的关键交互**：三 Tab、日期分组网格、捏合调列数、拖拽多选、单张双指缩放、故事封面 Q 图、故事轮播/网格。
   - 与市面差距最大的不是“图片查看器”，而是：
     - 时间轴的年/月/日层级与右侧快速定位；
     - 顶部搜索/自然语言检索；
     - 更丰富的合集类型（人物、地点、旅行、相册、收藏、隐藏）；
     - 回忆故事的浏览效率（111 个故事逐张划动偏慢）；
     - “往年今日”这类高情绪价值入口。

---

## 二、横向对比

### 2.1 导航与首页结构

| 产品 | 导航结构 | 首页/首屏重点 | 备注 |
|---|---|---|---|
| **Apple Photos（iOS 26/27）** | 底部 Tab：Library / Collections，另设 Search；Library 顶部有 Select 和筛选/视图设置 | Library 是全量时间网格；Collections 里分组展示 Recent Days、People & Pets、Pinned、Memories、Trips、Albums、Featured Photos 等 | 2025 年曾把 Tab 合并成一个统一界面，iOS 26（2025 年发布，当前周期）又把 Library / Collections 拆回来，并恢复底部 Tab，是对“找照片”和“发现合集”两种任务的再分离 [1] |
| **Google Photos** | 底部：Photos / Collections / Ask（或 Search） | Photos 顶部是 Memories 轮播，下方按时间展示全部照片；Collections 里有 Moments、People & pets、On this device、Albums、Documents、Places 等 | 2025 年 3 月 Android 把 Memories Tab 从底部移走，Memories 内容进入 Collections 并改名 Moments；主 Photos 顶部仍保留回忆轮播 [2][3] |
| **Samsung Gallery** | 底部：Pictures / Albums / Stories（部分版本） | 按日期、地点标签自动聚合；Stories 由时间/地点自动生成，也可手动创建 | 适合“照片库 + 自动故事”双层结构 [4] |
| **小米相册** | 照片 / 相册 / 推荐（官方相机与相册指南的三分类） | 照片页看相机照片与视频；相册页按来源/类别聚合；推荐页承担发现/AI；云相册说明中“时光相册”会在相册首页上方生成智能卡片 | 小米强调“时光相册”自动聚成卡片，并能做拼图、照片电影 [5][6] |
| **OPPO ColorOS Photos** | Photos 内有 Memories、Albums 等入口 | 回忆卡片/自动成片；AI Studio 提供 AI 人像/风格化；ColorOS 15 强调 AI Mind Space 等 | 回忆被当作“照片 App 内的功能”，强调自动成片和 AI 加工 [7][8] |
| **vivo OriginOS 相册** | 相册/相册分类；Memories 自动生成 | 同地点/不同地点累计足够多照片且超过一天后自动生成 Memory；不提供手动新建 Memory | 规则偏“保守”，强调自动出现；OriginOS 5 又把“时光剪影”作为相册里的二次内容加工能力 [9][10] |
| **华为 HarmonyOS / 荣耀 MagicOS 图库** | 图库内有照片、时刻/回忆等入口 | 根据时间、主题、场景自动聚合照片视频成“时刻/回忆”；可生成短视频；荣耀有“往年今日”及 AI 配文 | 中国厂商把“回忆/时刻”做得更像可播放、可成片的内容产品，而不只是静态分类 [11][12][13] |
| **Immich（自建相册）** | 时间轴为主，Memories 以 lane/独立页出现 | 新时间轴中增加 Memories lane、独立 Memories 页面；记忆可收藏、长期保留；时间轴带 scrubber | 自建/隐私优先产品也采用“时间轴 + 自动回忆”组合，说明这套结构不只是大厂做法 [14] |

### 2.2 时间轴与网格

| 产品 | 缩放/密度 | 日期定位与分组 | 额外 |
|---|---|---|---|
| **Apple Photos** | Library 内双指捏合放大/缩小；“显示所有照片”时可以捏合改变排版；向下滚动可切到 Years / Months 视图 | 年份、月份、日期分组；顶部/滚动中会淡化显示年月 | iOS 26 又把 Years/Months 视图入口做得更明显；底部 Tab 使用半透明材质，让照片成为视觉主体 [1] |
| **Google Photos** | 双指捏合改变网格密度；会切换到 Month / Compact 等密度，部分缩放级别有 featured photo 效应 | 时间轴年份/月份；右侧边缘可拖动的 scrubber，拖动时显示月份/年份，能快速跳转 | 对“7500+ 张照片”这种库，scrubber 是效率关键 [15][16] |
| **Samsung Gallery** | 在照片网格和相册内，双指捏合可改变缩略图大小；最大档可显示接近原始比例的图片 | 按日期、地点标签排序 | 适合海量照片的快速浏览 [4][17] |
| **小米相册** | 双指捏合可切换年/月/日视图；另有“多级缩放”“顶部时间线” | 顶部时间线提示当前位置 | 强调沉浸浏览，不让大量日期标题打断 [18][19] |
| **荣耀图库** | 双指捏合在年/月/日视图间切换；上下滑动快速定位 | 顶部时间线 | 与小米相似，中国厂商普遍把多级缩放当基础能力 [18] |
| **Immich** | 时间轴；新版本引入 scrubber、Memories lane | 时间分组与 scrubber | 开源产品也在补“快速跳转”和“memories lane” [14] |

### 2.3 回忆/故事/时刻

| 产品 | 呈现形式 | 生成规则 | 交互 |
|---|---|---|---|
| **Google Photos** | 主 Photos 顶部 Memories 轮播；Collections 内 Moments 集合 | 自动识别重要时刻、人物、地点、主题 | 顶部横向滑动回忆卡片；点进后可逐张看、左右切换；支持自定义回忆集锦和分享 [2][20] |
| **Apple Photos** | Collections 里的 Memories / Trips / Recent Days 等 | 自动 + 可创建/编辑 Memory Movie；可“Hide from Memory” | 横向滑动合集行；点标题看全部；Memory Movie 可播放、循环、隐藏某些照片 [1][21][22] |
| **Samsung Gallery** | Stories 独立入口 | 按日期/地点自动组合，也可手动创建 | 点 Stories 进入；自动故事支持手动补建 [4] |
| **小米相册** | 相册首页顶部“时光相册”智能卡片 | 自动聚类 | 可生成拼图、照片电影；有“时光相册”开关 [5] |
| **OPPO** | Photos > Memories | 自动生成 Memory movie | 播放 Memory movie；ColorOS 14+ [7] |
| **vivo** | 自动生成 Memory | 同地点/不同地点 + 足够数量 + 至少一天前；当前不支持手动新建 | 定期自动出现 [9] |
| **华为/荣耀** | “时刻/回忆”入口 | 华为基于日期、地点、主题、场景；荣耀基于时间/主题/场景，节假日、生日、聚会；荣耀支持“往年今日”及 AI 配文 | 播放时刻/视频；荣耀可查看往年今日；华为播放时上滑查看艺术化布局 [11][12] |
| **Immich** | 时间轴 Memories lane + 独立 Memories 页面 | 自动生成，可收藏记忆并使其永久保留 | 回忆可 favorite；独立页用于回看旧记忆 [14] |

**观察：**

- “回忆”不一定非要做成一个独立底部 Tab，但一定要在首屏能被看见。Google 把 Memories 作为首屏顶部轮播，Apple 放进 Collections 的 Memories 行，Samsung/中国厂商更常给独立入口。
- 中国厂商更强调“故事感/可播放/自动成片”；Apple/Google 更强调“按人物、地点、行程聚合后去回看”。
- **「记忆日签」的差异化可以保留“独立回忆 Tab + Q 版封面”**，但建议借鉴“顶部 featured + 下方可按月份浏览的回忆网格”，缓解 111 个故事逐个划动的问题。

### 2.4 单张查看（Viewer）

共同范式：

- 全屏 photo viewer，左右滑切换相邻照片。
- 双指缩放、双击放大/复位、放大后拖动查看局部。
- 向下拖动或返回手势退出；点一下屏幕隐藏/显示顶部与底部控件。
- 底部操作栏：收藏、分享、编辑、删除/更多；顶部返回、日期/时间、信息。
- 视频：播放/暂停、进度条；Live Photo/动态照片有长按播放。
- 从网格到查看器常用共享元素缩放；查看器内图片优先于控件。

具体参考：

- Apple Photos 官方说明：点按全屏；双击或张开双指放大，拖动看其他部分；双击或捏合缩小；拖动照片向下返回 [23]。
- Apple Photos 的 Library 支持捏合改变缩略图；iOS 26 使用半透明 Tab 栏，让图片在背景里继续可见 [1]。
- Google Photos 的时间轴也支持捏合改变网格密度；右侧有日期 scrubber [15][16]。
- 「记忆日签」目前已有：全屏 Viewer、左右滑、双指缩放、双击、隐藏控件、共享元素/缩略图过渡、Q 图/原图切换。这部分与市场主流基本对齐，不需要大改。

### 2.5 多选与批量操作

主流交互：

- 顶部右侧“选择/Select”进入多选模式；长按照片也可进入。
- 网格点击勾选，部分 App 支持手指拖过连续选择（Android/厂商相册很常见）。
- 顶部显示“已选 N 张”，底部或顶部操作：分享、删除、收藏、移动到相册、设为封面等。
- 选择状态尽量保留滚动位置；取消选择回到普通浏览。
- Apple/Google 多选时顶部控制栏会简化，避免与缩略图抢夺注意力。

「记忆日签」当前已有：顶部选择、拖拽多选、删除确认、故事内选照片移出。这部分已比较完整。建议补：

- 顶部明确显示“已选 N 张 / 全选 / 取消”；
- 选择模式下用底部固定操作栏，而不是只靠顶部按钮；
- 批量操作完成后给明确的 Snackbar 和撤销机会（删除/移出故事尤其需要）。

### 2.6 搜索与 AI

| 产品 | 搜索入口 | 能力 |
|---|---|---|
| Apple Photos | 底部独立 Search Tab | 按人物、地点、时间、物品、文本等搜索；iOS 26 把 Search 放底部，说明搜索是核心任务 [1] |
| Google Photos | 底部 Ask/Search；Ask Photos | 自然语言问题，如“我在巴塞罗那吃了什么”“哪些照片适合做手机壁纸”；结果页可切换 Classic 搜索和 Ask [24][13] |
| 小米/华为/OPPO/vivo 等 | 顶部搜索/推荐页/AI 入口 | AI 识别、主题分类、自动配文、自动成片、AI 风格化/重绘；更强调在“相册”内部完成二次创作 |
| Immich | 搜索页 | 本地/自建服务搜索；智能搜索和元数据搜索并存 |

**趋势：**

- 搜索从“按日期/地点/人物”升级到“自然语言问答”。
- AI 的分工在变化：
  - 识别：人物、宠物、地点、场景、文字。
  - 整理：自动合集、时刻、回忆、旅行。
  - 生成：配文、拼图、视频、风格化、去物/扩展。
- 「记忆日签」现在有本地分类/Qwen 相关验证、Gemini Q 生成，但**没有面向用户的搜索入口**；这是与市场差距最大的一块之一。
  - 近期可行：按日期、分类、场景、收藏、Q 图状态、是否有故事搜索。
  - 中期：自然语言搜索（先在本地检索/标签，必要时才走 VLM/Gemini）。
  - 注意：不要默认把全部照片/文本送给云端；沿用“先确认、明确费用”的原则。

### 2.7 视觉、动效与信息层级

- **照片优先、控件退后**：Apple iOS 26 使用半透明玻璃 Tab/按钮，Google 与系统相册普遍让缩略图尽量大、间距小（2dp 级），底部栏悬浮/半透明。
- **日期只在需要时提示**：顶部或滚动过程中淡显年月，不把每个日期做成高重大标题；中国厂商进一步用顶部时间线 + 年/月/日视图。
- **回忆卡片弱化文字**：封面/日期/数量为主，标题和地点为辅；更多文字放在进入之后。这与「记忆日签」当前“文案不是核心”的方向一致。
- **动效服务空间关系**：从网格到全屏用共享元素缩放；回忆页面用卡片位移/缩放产生纵深感；避免滚动中每个 item 都做复杂弹簧动画。
- **触感/可访问性**：捏合、长按、拖动都有触觉反馈；文字要大字号；动画需尊重“减少动态效果”设置。

### 2.8 隐私与特殊集合

- iOS/Google/中国厂商都提供“隐藏/锁定相册/私密保险箱”等入口。
- Apple/Google 的 Collections 都有 People & Pets、Places、Shared/Trips、Albums 等结构化入口。
- 华为/荣耀对“证件/敏感”等会有独立区域；中国厂商更重视“本地/隐私/防偷看”。
- 「记忆日签」已有“移出回忆”“隐藏故事”“不把 AI 生成图放进故事”；下一步可考虑：
  - 收藏/置顶故事；
  - 隐藏/锁定某些故事；
  - 给「AI 生成」单独标记/集合，避免和真实照片混淆（当前已有 AI 过滤，只是不可见）。

---

## 三、对「记忆日签」的现状对照

### 3.1 已经做对的地方

- 底部三 Tab「相册 / 合集 / 回忆」符合市场主流，且“回忆”独立成 Tab 符合产品定位。
- 相册按日期分组、支持捏合改列数；已有 5 列默认，接近 Samsung/Google 的密度。
- 拥有拖拽多选、选择模式、照片删除；单张查看有缩放、滑动、控件显示切换；故事有封面/详情/Q 图切换。
- 故事自动整理、5 张门槛、AI 过滤、去重、Q 封面已经形成了和普通相册不同的产品性格。
- 文案克制，符合“照片/海报是核心”的方向。

### 3.2 与市场相比的差距 / 机会

| 能力 | 市面 | 记忆日签当前 | 建议优先级 |
|---|---|---|---|
| 时间轴年/月/日缩放 | Apple/小米/荣耀有年/月/日；Google/Samsung 有密度/年/月 | 目前只有列数缩放，没有年/月/日视图 | **P0** |
| 右侧时间 scrubber / 快速跳转 | Google/荣耀/小米/Immich | 暂无 | **P0** |
| 顶部搜索/自然语言搜索 | Apple/Google 把 Search 放底部；Ask Photos | 暂无 | **P0/P1** |
| 合集类型 | 人物、宠物、地点、旅行、相册、文档、截图、收藏、共享 | 「合集」主要是场景/主题分类 | **P1** |
| 回忆浏览效率 | Apple/Google 首屏轮播 + 合集页；Samsung/OPPO 回忆入口 | 111 个故事逐张划动；可选网格开关藏在设置 | **P0/P1** |
| 往年今日 | Apple Memories（部分地区/功能）、荣耀“往年今日” | Widget 有当天/往年同日选片，故事页没有专门入口 | **P1** |
| 收藏/置顶/隐藏故事 | Apple Pinned、Google 收藏、系统相册收藏/隐藏 | 有移出/隐藏，缺少显式 pin/favorite | **P1** |
| 故事浏览动作 | Apple 可播放/隐藏照片、Google 可分享回忆 | 有查看/保存 Q 图，缺“收藏、置顶、隐藏某张” | **P1** |
| 批量操作状态 | 顶部已选 N、底部动作栏、撤销 | 有选择，但操作反馈可以更显性 | **P1** |
| 记忆视频/自动成片 | Apple Memory Movie、OPPO Memory movie、华为时刻、小米照片电影 | 以静态 Q 海报为主（差异化） | **P2，不必跟** |
| AI 搜索/Ask | Google Ask Photos | 暂无 | **P2** |
| 隐藏/锁定相册 | Apple/Google/中国厂商 | 暂无 | **P2** |

> **设备侧数据前提（2026-12 补充）**：如果照片来自尼康 Z30，需要注意 Z30 机身没有内置 GPS（官方规格 GPS 为 None），照片位置依赖 SnapBridge 将手机定位同步/写入。若导入的是 SD 卡原片且拍摄时没有成功接收手机位置，EXIF 不会凭空有 GPS；此时「记忆日签」不能默认做自动地点/地图，只能让用户手动标地点，或从带 GPS 的手机副本/GPX 日志补全。详见 [Nikon SnapBridge 位置数据说明](https://nikonimglib.com/snbr/onlinehelp/en/embedding_location_data_in_pictures_27.html) 与 [Z30 规格](https://www.dpreview.com/products/nikon/compacts/nikon_z30/specifications)。

### 3.3 哪些不要盲目跟

- 不要把「回忆」强行移到合集里；你的产品核心是回忆，独立 Tab 是优势。Google 移除 Memories Tab 是因为它的主 Photos 顶部已经承担回忆入口，而且 Google 的搜索/合集已经成为主任务。
- 不要为了“像系统相册”加大量顶层 Tab、AI 入口和复杂设置；当前三 Tab 已经清晰。
- 不要加长文案/自动长文章；市场相册的回忆卡片也只放日期、标题、少量地点信息，文字放在进入之后。
- 不建议把默认体验改成“先看海量原图再发现故事”；故事/海报是你的差异点。
- 不建议一开始就做 Memory Movie/音乐视频；你的 Q 版海报是更独特、更轻量的资产。视频可以作为后续增值。

---

## 四、建议的页面与交互结构

### 4.1 回忆页（核心）

建议从“单个大卡片轮播”升级为“顶部 featured + 下方可按月份浏览的网格”，同时保留轮播模式：

```text
回忆
┌─────────────────────────────┐
│ 往年今日  ·  1 张/1 个故事   │  ← P1，高情绪价值
├─────────────────────────────┤
│ 精选回忆（横向卡片轮播）       │  ← 2–3 个高光故事，横向滑动
├─────────────────────────────┤
│ 2026年11月  ▾               │
│ [故事卡] [故事卡]             │  ← 2 列卡片，封面用 Q 图优先
│ [故事卡] [故事卡]             │
│ 2026年10月  ▾               │
│ ...                          │
└─────────────────────────────┘
```

- 顶部 featured carousel：类似 Google Photos 顶部 Memories 轮播；只放 2–3 个强故事或“往年今日”。
- 下方 month 分组：故事卡片 2 列，封面 Q 图优先；日期 + 标题 + 精选数量。
- 保留现有的单故事大卡轮播作为“沉浸浏览”模式；模式切换放显眼位置（顶部/故事页右上角），不要只藏在设置里。
- 故事卡加小标记：Q 版已生成 / Batch 生成中 / 可重试。
- 故事内动作：收藏、置顶、隐藏、查看原图、重新生成 Q 版。收藏/置顶比“删除”更常用。
- “往年今日”可直接复用 `cardForDay` 的日期匹配能力（当前 widget 已有“当天/往年同日”优先逻辑），先做故事级/照片级入口，再做 AI 配文。

### 4.2 相册页

- 保留日期分组网格和捏合列数。
- 增加右侧 scrubber：拖动显示年份/月份，松手跳到对应日期。
- 增加真正的年/月/日三级视图（或者至少“年/月”切换）：
  - 年视图：每年一个封面/数量；
  - 月视图：每月封面/数量；
  - 日视图：当前网格。
- 顶部增加搜索入口（放在标题右侧，和当前头像并列），不要因此增加第四个底部 Tab。
- 日期 header 采用 sticky header（当前疑似有日期分组，但建议固定/半透明）。
- 多选：长按进入，顶部“已选 N / 全选 / 取消”，底部固定“分享 / 收藏 / 移出 / 删除”；删除提供撤销。
- 筛选：截图、视频、Q 图、有故事、无故事、AI 生成（若保留在相册）、收藏；类似 Apple 的 filter/view options。
- 图片查看器：
  - 单击隐藏/显示工具栏；
  - 双击缩放、捏合、拖动；
  - 底部“收藏 / 分享 / 编辑 / 更多”；
  - “更多”里放“设为故事封面”“重新生成 Q 版”“查看故事”“导出到相册”。这些是「记忆日签」自己的差异化动作，不要只照搬系统相册的“编辑”。

### 4.3 合集页

- 保持现有的场景/主题分类，但逐步扩展成“智能合集 + 手动合集”：
  - 人物/宠物（如果未来做 face/pet clustering）；
  - 地点/旅行（来自 EXIF/位置）；
  - 年份/月份；
  - 收藏/置顶；
  - 文档/截图（隐私敏感，默认不混入回忆）；
  - 手动相册。
- 合集的显示：2 列大卡片，封面 + 名称 + 数量；支持置顶、重排、折叠（参考 Apple Collections 的 reorder/collapse）。
- 合集内页面：顶部封面/标题，下面是日期分组或普通网格；不要用弹窗把合集内容再包一层。
- “合集”和“回忆”的边界：
  - 合集 = 分类/归档/找照片；
  - 回忆 = 有时间线、有情绪、有封面的故事；
  - 不要把每个分类都包装成“故事”，否则概念稀释。

### 4.4 故事详情

当前故事详情的全屏 Dialog 和照片网格方向正确，可优化：

- 顶部封面：Q 版壁纸作为 Hero（9:16 或 4:5 裁切）+ 日期/标题；避免太多文字。
- 信息分层：
  1. 封面/Q 图 + 日期 + 标题；
  2. 少量事实摘要（已有）；
  3. 精选 5 张网格；
  4. 关联照片/全部当天照片（渐进显示，不要一上来占满）。
- 动作：
  - 收藏/置顶；
  - 隐藏/移出；
  - 重新生成 Q 版（Batch，显示状态）；
  - 查看/保存 Q 图；
  - 编辑标题/文字；
  - 分享（未来）。
- 观察：
  - 故事内的 Q 图生成应当允许与单张 Q 图同时存在；封面优先规则已经明确。
  - 对重复/近似照片，用户可以通过“查看关联照片”理解为什么被过滤；建议在关联区域显示“已去重 N 张近似照片”的轻量说明，减少用户疑惑。

### 4.5 全局任务状态

- 目前 Batch 队列状态在设置页、故事详情显示；市场 App 通常会在可见位置显示后台任务。
- 可在回忆页顶部/故事卡上加一个轻量状态条：
  - “Q 版壁纸：3 个进行中 · 2 个排队”；
  - 点击进入任务列表（或设置页对应行）。
- 状态用文字 + 细进度条；避免阻塞主浏览。
- Batch 完成后给故事卡封面更新和 Snackbar「10 月 30 日 Q 版壁纸已生成」。

---

## 五、优先级建议

### P0：先补“找”和“浏览”的效率

1. 时间轴右侧 scrubber（年/月跳转）。
2. 年/月/日三级视图（或至少年/月切换）。
3. 顶部搜索入口：日期、分类、场景、是否有 Q 图、是否有故事。
4. 回忆页从“单个大卡逐张划”改为“顶部 featured + 月份网格”，同时保留轮播模式。
5. 把“回忆浏览方式（轮播/相册）”从设置移到回忆页显眼位置。

### P1：强化“回忆”的产品性格

1. “往年今日”入口（复用现有当天/往年同日选择）。
2. 收藏/置顶故事，隐藏故事。
3. 合集扩展：人物/地点/旅行/相册/截图/文档/收藏。
4. 单张查看“更多”动作接入 Q 图/故事封面/导出。
5. 批量选择的底部操作栏 + 已选数量 + 撤销 Snackbar。
6. 故事内显示“已去重 N 张近似照片”的解释性提示。

### P2：AI 与增强

1. 自然语言搜索/Ask（先本地检索，必要时云端；需确认与费用提示）。
2. 隐藏/锁定相册/保险箱。
3. 故事自动成片/Memory Movie（可选，不抢 Q 图主线）。
4. AI 配文/自动标题（保持简短、事实性，不猜地点/关系）。
5. 人物/宠物聚类（隐私与准确性优先，先让用户确认/合并）。

---

## 六、资料与来源

1. [MacRumors：iOS 26 Photos App: Everything That's Changed](https://www.macrumors.com/guide/ios-26-photos-app/)
2. [9to5Google：Google Photos removes Memories tab for simpler bottom bar](https://9to5google.com/2025/03/20/google-photos-bottom-bar-android/)
3. [Android Authority：Google Photos loses Memories tab for a simplified bottom bar](https://mobile.androidauthority.com/google-photos-bottom-bar-redesign-3537107/)
4. [Samsung：Use the Gallery app on your Galaxy phone or tablet](https://www.samsung.com/us/support/answer/ANS10002535/)
5. [小米云服务指南：相册/时光相册](https://i.mi.com/guide/zh-CN/gallery/view)
6. [小米 ICS：相机与相册指南（照片/相册/推荐）](https://ics-resources.xiaomi.com/ics-resources/articles/605029f85078534fd76220f9.html)
7. [OPPO 支持：How to Create Moments With OPPO Memories](https://support.oppo.com/uk/answer/?aid=neu1403)
8. [FoneArena：ColorOS 15 July 2025 update adds AI Studio...](https://www.fonearena.com/blog/460933/coloros-15-july-2025-update-features.html)
9. [vivo：Album features（Memory 生成规则）](https://vivoglobal.ph/questionlist/album-features)
10. [极客公园：OriginOS 5 相册“时光剪影”](https://w.geekpark.net/news/341833)
11. [华为支持：图库的时刻内容变少/无法生成](https://consumer.huawei.com/cn/support/content/zh-cn16021620/)
12. [荣耀支持：回忆](https://www.honor.com/cn/support/content/zh-cn15854345/)
13. [Yahoo Tech：Google Photos Adds Classic Search Toggle to Ask Photos](https://tech.yahoo.com/ai/gemini/articles/google-photos-adds-classic-search-202000353.html)
14. [Immich PR #19720：memories in new timeline](https://github.com/immich-app/immich/pull/19720)
15. [Google Photos 支持社区：Pinch to Change Grid Density](https://support.google.com/photos/thread/452905933)
16. [Google Photos 支持社区：滚动条/日期定位](https://support.google.com/photos/thread/312453686)
17. [Samsung Gallery：捏合改变缩略图/显示方式（二手介绍）](https://www.gsm.ir/mag/articles/72944/)
18. [荣耀支持社区：图库双指捏合年/月/日视图](https://club.honor.com/cn/thread-29224481-1-1.html)
19. [小红书用户内容：小米相册捏合年/月/日视图](https://www.xiaohongshu.com/discovery/item/6896a948000000002500e40c)
20. [Google Photos 支持：查看及管理精选回忆](https://support.google.com/photos/answer/9454489)
21. [Apple 支持：Browse your photo collections on iPhone](https://support.apple.com/en-sg/guide/iphone/iph4f36c4148/27/ios/27)
22. [PCMag：Make a Slideshow with Apple Photos App](https://www.pcmag.com/how-to/create-slideshow-with-apple-photos-app-iphone-ipad)
23. [Apple 支持：View photos in the Photos app on iPhone](https://support.apple.com/en-az/guide/iphone/iph3d267610/16.0)
24. [Google 支持：Find your memories faster with new Ask Photos](https://support.google.com/photos/thread/453170578)
25. [Apple 支持：在 iPhone 上的“照片”中查看照片和视频（中文）](https://support.apple.com/zh-sg/guide/iphone/iph3d267610/17.0/ios/17.0)

> 说明：部分中文厂商支持页会随系统/地区变化；本报告将“官方支持说明”和“社区/二手资料”分开标注，尤其像“双指切换年/月/日视图”这类交互，以具体机型/系统版本实际表现为准。
