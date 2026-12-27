# Memory Card 图标

以叠放的拍立得照片表达「收藏回忆」，夕阳、爱心和星光带来温暖感。
暖杏色背景配合 App 内已有的奶油白、橄榄绿；不使用文字，保证桌面小尺寸的识别度。

- `memory-card.svg`：可编辑的完整自适应画布，108 × 108；启动器通常显示中央 72 × 72 区域。
- `preview.html`、`icon-preview.png`：圆角、圆形和小尺寸效果预览。
- Android 资源在 `app/src/main/res/drawable/ic_launcher_*.xml` 与 `mipmap-anydpi-v*/ic_launcher.xml`。
- Android 13 及以上提供独立的单色图层，支持系统主题图标。

修改 `tools/generate_launcher_icon.py` 中的几何形状与颜色，再运行：

```sh
python3 tools/generate_launcher_icon.py
```

主图与 Android 图层均由同一份几何数据生成，不依赖位图或外部设计服务。
