# DeepSeek 实时屏幕翻译 (Android) / DeepSeek Screen Translator

> 本地离线 OCR（Google ML Kit，接口解耦）+ DeepSeek API (`deepseek-flash` 非思考模式) + 全屏穿透式原位融合悬浮窗。  
> **BYOK（自带 API Key）｜无后端依赖｜零遥测｜完整适配 Android 8.0 ~ Android 15 (targetSdk 35)**

<!-- 演示动图占位：录制真机运行 GIF 后放置于 docs/demo.gif -->
<!-- ![Demo](docs/demo.gif) -->

---

## 核心特性 / Features

- **极致低延迟流水线**：基于 Kotlin Coroutines/Flow 构建单向异步流水线，默认调用 `deepseek-flash` 并显式关闭思考模式（`"thinking": {"type": "disabled"}`），结合固定 System Prompt 自动命中 DeepSeek 上下文前缀缓存。
- **三道省流拦截网**：
  1. **ROI 选区锁定**：自由框选游戏对话条或字幕区域，避免无意义全屏识别；
  2. **64×64 灰度帧差（MAD）+ 稳定性防抖状态机**：画面静止 0 请求，游戏打字机字幕滚动期间自动抑制无效触发，文字停稳 220ms 后再精准触发；
  3. **Levenshtein 相似度去重 (>90%) + 本地 LruCache (800 条)**：固定菜单项与重复台词 0ms 响应、0 Token 消耗。
- **原位无缝融合 & SSE 字幕双模式**：
  - **原位覆盖模式**：边缘 2px 中位数吸色 + 感知亮度自适应黑/白字 + `StaticLayout` 二分法自适应字号 + `FLAG_NOT_TOUCHABLE` 100% 点击穿透；
  - **独立字幕框模式**：支持 `okhttp-sse` 流式输出，实现打字机级首字上屏。
- **安全与隐私透明**：API Key 经 Android Keystore (`AES-256-GCM`) 加密后存入 Jetpack DataStore；截屏 Bitmap 仅驻留内存并在 OCR 后立即 `recycle()`，严禁写入磁盘或上传图片。
- **BYOK & OpenAI 协议兼容**：开放 Base URL、Model Name、上下文滑动窗口（0~5 轮）与自定义术语表配置，可无缝接入 DeepSeek 官方、中转站或本地 Ollama。

---

## 系统架构 / Architecture

```text
[Android 屏幕画面] (MediaProjection + VirtualDisplay + ImageReader)
       │
       ▼
[ROI 裁剪 & 64×64 灰度帧差防抖 (FrameDiffer)] ──(静止/动画中)──▶ 立即 recycle 丢弃
       │ (变化后连续 220ms 稳定)
       ▼
[本地离线 OCR (MlKitOcrEngine) + 段落聚类 (TextBlockMerger)]
       │
       ▼
[文本相似度去重 (>90%) & LruCache (TranslationCache)] ──(命中缓存)──▶ 0 Token 复用
       │ (未缓存新增文本)
       ▼
[DeepSeek API (DeepSeekTranslator: 批量 JSON / SSE + 旧请求取消)]
       │
       ▼
[穿透式悬浮窗 (TranslationOverlayView / SubtitleBoxView)]
```

---

## 快速上手 / Quick Start

1. 使用 **Android Studio (Ladybug / 2024.2+)** 打开本项目目录，等待 Gradle 同步完成（需 JDK 17、Android SDK 35）。
2. 连接 Android 8.0 ~ 15 真机并运行 `app` 模块（或通过 GitHub Actions 构建 APK）。
3. 打开应用进入 **设置** 页：
   - 填入您的 DeepSeek API Key（默认 Base URL：`https://api.deepseek.com`，默认模型：`deepseek-flash`）；
   - 选择屏幕源语言与目标语言，点击 **保存配置**。
4. 返回 **主页**，依次授予悬浮窗权限、通知权限，点击 **授权录屏并启动悬浮球**。
5. 悬浮球手势说明：
   - **单击**：触发单次全屏 / ROI 翻译；
   - **长按**：开启 / 暂停实时自动翻译；
   - **双击**：呼出 ROI 区域框选遮罩。

---

## 权限用途透明表 / Permissions

| 权限 | 用途说明 |
| --- | --- |
| `INTERNET` | 仅将本地 OCR 提取出的纯文本发送至用户自行配置的 API 端点 |
| `SYSTEM_ALERT_WINDOW` | 显示可拖动控制悬浮球、ROI 框选遮罩与全屏穿透式译文覆盖层 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MEDIA_PROJECTION` | 遵循 Android 14/15 规范维持屏幕采集前台服务，录屏停止即刻销毁 |
| `POST_NOTIFICATIONS` | Android 13+ 展示前台服务常驻通知（含一键停止服务按钮） |

## 隐私声明 / Privacy

- 零后端服务器、零第三方统计埋点 SDK、零遥测数据上报。
- 所有截屏画面仅在设备本地内存中裁剪、吸色与离线 OCR 识别，绝不落盘、绝不上传任何图片像素。

---

## GitHub Actions 自动签名发版配置 (Secrets)

在仓库 `Settings → Secrets and variables → Actions` 中添加以下 4 个 Secrets 后，推送 `v*` 格式 Tag（例如 `git tag v0.1.0 && git push origin v0.1.0`）即可自动构建并发布签名 APK：

- `KEYSTORE_BASE64`：Release `.jks` / `.keystore` 文件的 Base64 编码字符串
- `KEYSTORE_PASSWORD`：Keystore 密码
- `KEY_ALIAS`：签名密钥别名
- `KEY_PASSWORD`：签名密钥密码

## 开源协议 / License

本项目基于 [Apache-2.0](LICENSE) 协议开源。
