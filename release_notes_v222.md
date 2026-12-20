# 电台随身听 TV 版 v2.2.2

> 播放态视觉识别重构：新增模拟 EQ，修复缓冲态导致的播放行失焦，移除列表呼吸态。

## 本次改动

### 1. 播放态模拟 EQ
- 当前播放电台右侧（电台名与五角星之间）显示 4 根跳动柱，作为播放态视觉识别。
- 颜色同电台名（白色），高度对齐星标后信息文字（16sp）。
- 仅 `PLAYING` 显示；缓冲、普通行不显示。

### 2. 修复播放行失焦
- 根因：缓冲态切换时 `setPlayState/setPlaying` 用 `notifyDataSetChanged()` 全量重绑，detach 持焦播放行；缓冲 ProgressBar 未禁焦抢焦。
- 修复：启用 stable id + 改 `notifyItemChanged()` 局部刷新 + `itemBuffering` 禁焦。

### 3. 修复 EQ 动画静止
- 根因：View 动画 `ScaleAnimation` 被 RecyclerView 复用/息屏 `clearAnimation()` 清掉，但布尔标志仍为 `true` 不再重启，四柱变等高静止。
- 修复：改用 Adapter 级 `ValueAnimator`（1400ms 无限循环）持续供相位，直接写播放行 4 柱 `scaleY`（错峰正弦），与 View 动画生命周期解耦；`onDestroy` 停引擎。

### 4. 移除列表呼吸态
- 播放行已有 EQ 识别，移除电台列表项 alpha 呼吸动画（1.0↔0.65）。
- 快捷栏、分类区呼吸态保持不变。

## 验证
- 电视 192.168.2.110 实测：EQ 持续跳动（帧差分 EQ 区 190–395 像素变化，对照区 0）；播放行缓冲→播放切换后焦点稳定；列表焦点行呼吸已移除、分类焦点项呼吸保留。
- 无 FATAL，测后已停止 app、释放音频、清理截图。

## 版本
- versionCode 16 / versionName 2.2.2
