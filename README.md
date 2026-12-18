# 一路聊 · YiluLiao

在 Android Auto 车屏上打开 **一路聊**，点 **开始 GPT-Live 1.1**，听到回答后可以直接追问。手机端只需完成一次配置。支持锁屏启动的手机无需提前打开应用。

**[下载签名 APK](https://github.com/LeiShi1313/YiluLiao/releases/latest)** · [查看源码](app/src/main/java/dev/roadvoice/yiluliao) · [构建与测试](#构建与测试)

适用设备为支持 Android Auto 投屏的 Android 10 及以上 ARM64 手机。使用自己的 OpenAI API 项目，按用量计费。一路聊是独立开发的第三方应用，与 ChatGPT 客户端的对话记录分开。

<p>
  <img src="docs/setup.png" width="270" alt="首次打开，配置 API 密钥">
  <img src="docs/ready.png" width="270" alt="配置完成，在车屏上发起对话">
</p>

## 首次设置

请在停车时操作。

1. 从 [Releases](https://github.com/LeiShi1313/YiluLiao/releases) 下载 APK。可用同一版本下的 `SHA256SUMS.txt` 核对文件。
2. 在 [OpenAI 开发者平台](https://platform.openai.com/api-keys) 选择能使用 GPT-Live 1.1 的项目，为这台手机单独创建密钥。在一路聊点「配置 API 密钥」并保存。安装包不含密钥，保存时不会联网验证。
3. 允许麦克风和通知。通知会显示对话状态，并提供结束按钮。
4. 在 Android Auto 的「自定义启动器」中勾选一路聊，重新连接车机。若列表里没有应用，请参考 Google 的[手动安装应用说明](https://developer.android.com/training/cars/testing#allow-unknown-sources)。Android Auto 开发者选项中的「未知来源」也会影响其他应用，仅在信任所装应用时开启。

## 在车上使用

| 操作 | 会发生什么 |
| --- | --- |
| 连接车机或打开一路聊 | 显示菜单。不会开始收音或创建 API 会话。 |
| 点「开始 GPT-Live 1.1」 | 手机申请使用麦克风。看到「正在聆听」后即可开口。 |
| 连续追问 | 无需再点开始。回答过程中也能说话。 |
| 点「结束 GPT-Live 1.1」或方形停止键 | 结束收音与会话。手机页面和通知也能停止。 |

单次对话最长 10 分钟，约 90 秒无语音活动会自动结束。聊完请主动结束，避免继续计费。普通播放键、车机自动恢复和过期的旧版指令不会开启新对话。

当前使用手机录音通道，实际音频路由由系统和设备决定。**尚未验证实车麦克风和无线投屏。** 锁屏直启取决于手机系统的后台麦克风限制。若系统拒绝，请停车后解锁手机、检查应用权限，再从车屏重试。

## 费用和隐私

- [GPT-Live 1.1](https://developers.openai.com/api/docs/models/gpt-live-1.1) 活跃时每分钟 0.05 美元。[创建会话时先计 15 秒](https://developers.openai.com/api/docs/guides/voice-webrtc)，这段时间计入总时长。停顿也可能计费。以 [OpenAI 账单](https://platform.openai.com/settings/organization/billing/overview) 为准。
- 点开始后，应用通过 WebRTC 与 OpenAI 建立语音连接。应用不保存录音和转写，请求设置为 `store: false`。没有自建中转服务器，也没有接入车控、导航或其他外部工具。
- 项目密钥通过 Android Keystore 管理的 AES-GCM 密钥加密，保存在应用私有目录。手机端长期凭据仍有泄露风险。请在自己的设备上使用专用密钥，避免共享。设备丢失或密钥泄露时，请在平台撤销密钥。「移除」只清除本机副本。面向多人部署时，请参考 [OpenAI 的密钥安全建议](https://help.openai.com/en/articles/5112595-best-practices-for-api-key-safety)，通过可信后端管理凭据。
- 手机锁屏时，能操作已连接车屏的人也可能使用你的 API 额度。借车或转交设备前请留意。

## 构建与测试

使用 JDK 17、Android SDK Platform 36、Build Tools 36.0.0、Bash、curl、shasum、zip、unzip 和 OpenSSL。将 `ANDROID_HOME` 设为 SDK 目录，或分别指定 `ANDROID_JAR` 和 `TOOLS` 的绝对路径。

```sh
bash build.sh
bash test.sh
```

构建脚本从 Maven Central 下载并校验固定版本的 WebRTC AAR，生成 `build/YiluLiao.apk`。首次构建在 `build/signing/` 下生成本地签名，请妥善备份并避免提交。自行构建的 APK 不能用不同签名覆盖发布版。仓库和 APK 中均包含[第三方软件声明](THIRD_PARTY_NOTICES.md)。

要运行 Android 16 的界面、协议和服务测试，先完成上述构建。切换到 JDK 25 并使用 Python 3.9 或更高版本下载测试依赖，之后测试可离线运行，无需连接手机或填写密钥。

```sh
(cd tests/runtime && python3 fetch.py get)
bash tests/runtime/run.sh
bash tests/service/run.sh
```

包名为 `dev.roadvoice.yiluliao`。发布版签名证书的 SHA-256 指纹为 `9525bf7f52fd4ed84ef6cfd9c945ffb098add60591a9d4a0da2b9304d70ac328`。
