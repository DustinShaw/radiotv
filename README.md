# 电台随身听 · TV 版

给 `zhaotab.com/radio`（电台随身听）做的**纯原生 Android TV 套壳**。无 WebView，遥控器操作，安卓 6.0（API 23）起可用，安装即用、无需任何设置。

## 特性

- **无 WebView**：原生 ExoPlayer 播放 HLS/MP3/AAC，电视盒子不依赖系统 WebView，避免白屏/卡死
- **遥控器**：左右切分类、上下选台、确定播放、返回退出；焦点大色块高亮，远距离可看清
- **本地目录**：内置 384 个电台（音乐/新闻/交通等 9 类、33 个地区），断网也能显示
- **不会变成一次性 App**（关键）：
  - 启动静默联网，从原网站解析最新电台目录（网站数据变了，App 自动跟随），写本地缓存
  - 播放失败时按台名从 Radio Browser 多镜像**重新解析最新流地址**并自动重播
  - 任何一步失败都无损降级到缓存 / 内置目录
- **后台播放**：前台服务 + 音频焦点，息屏/切应用不断，别的 App 出声自动让出
- 借鉴 GitHub 成熟项目：`Assen998/myfm-radio`（三级降级 + 多镜像 + 音频焦点）、`Michatec/Radio`（按 ID 刷新流地址）、`islem19/TV-Live-Stream`（TV 焦点导航）

## 构建（本机无需 Android SDK）

推到自己的 GitHub 仓库即可自动构建：

```bash
cd radio-tv-apk
git init && git add . && git commit -m "RadioTV"
git remote add origin https://github.com/<你的账号>/radiotv.git
git push -u origin main
```

仓库 `Actions` 页 → `Build RadioTV APK` → 完成后在 Artifacts 下载 `RadioTV-debug`，解压得到 `app-debug.apk`。

也可手动触发：Actions 页点 `Run workflow`。

## 安装到电视

把 APK 拷到 U 盘插电视安装，或 `adb install -r app-debug.apk`。
首次打开会显示内置 384 个台；联网时自动更新为最新目录。

## 自定义

- 应用名：`app/src/main/res/values/strings.xml`
- 包名：`app/build.gradle` 的 `namespace` 与 `applicationId`（上架前改成自己域名倒写）
- 图标：替换 `app/src/main/res/mipmap-*/ic_launcher.png` 与 `ic_banner.png`（TV banner 建议 320×180）
- 内置电台：`app/src/main/assets/stations.json`（会被在线目录覆盖，仅作离线兜底）

## 说明

- debug 包已用系统 debug 签名，可直接侧载；不能上架应用商店
- 播放依赖电台源站可用性，个别台失效时会自动换源，仍失败请上下键选其他台
- targetSdk 34；Google Play 上架需按当年政策上调 targetSdk 并做 edge-to-edge 适配
