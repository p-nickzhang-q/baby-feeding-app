# 小芽手记

Kotlin + Jetpack Compose（Material 3）实现的 Android 育儿记录 App。记录先保存在设备本地，记录和提醒不需要账号或网络。

- 按天查看喂奶、睡眠、换尿布和吸奶记录，可补记、编辑、删除，四类记录用不同颜色区分。
- 首页「日常规律」以 24 小时作息图查看近 7 天或 14 天；睡眠跨日拆分显示，点日期查看当天明细。
- 睡眠可从现在开始计时，也可指定实际入睡时间继续计时，或醒来后手动补记。
- 一顿可同时记录亲喂、母乳瓶喂和奶粉。亲喂支持左右侧计时，吸出奶量不计入宝宝摄入量。
- 为四类事项设置固定时刻或按记录间隔提醒。系统通知需要授权；普通提醒可能受系统省电影响而延迟。
- 首页「语音记一笔」用内置的离线中文小模型（Vosk，模型随安装包分发，仅 64 位 ARM）在手机上识别，说一句「喂了 60 毫升奶粉」等，先看预览再保存；不依赖系统语音服务、不联网、不常驻监听、没有唤醒词。
- 「设置 → 成长记录」按日期记录体重和身高，显示相对上次的变化；不进入时间线、当日统计和提醒。
- 外观支持跟随系统、日间和夜间。
- 可选的[家庭共享](docs/feishu-sharing.md)：两台手机可用同一套飞书凭证同步记录。默认关闭，已有日记须确认后才补传，提醒设置不上传。
- 在「设置 → 版本更新」手动检查 GitHub Releases；发现新版本后可在浏览器选择国内加速或原站下载。

## 下载

从 [GitHub Releases](https://github.com/p-nickzhang-q/baby-feeding-app/releases/latest) 下载 `xiaoya-journal.apk`。如果手机上装的是调试版且已有记录，请勿直接卸载；正式版使用不同的签名，需要先备份并迁移记录。

## 飞书家庭共享配置教程

想和家人共享日记，请按[飞书家庭共享配置教程](docs/feishu-setup.md)完成：创建专用多维表格和自建应用、发布四项权限、给文件添加文档应用，再在两台手机填写同一套配置。

教程包含完整子表链接的复制方式、原有日记补传选择、同步时机、换文件及常见问题。家庭共享默认关闭；App Secret 请仅在设备上填写，不要公开。

## 功能截图

以下截图来自 Android 真机上的 `v0.1.2` 正式版，记录和提醒时间均为演示示例，不是护理建议。

| 首页时间线 | 记喂奶 | 提醒设置 |
| :---: | :---: | :---: |
| ![首页：当日汇总、记录时间线和四个快捷入口](docs/screenshots/timeline.png) | ![喂奶表单：同一顿记录母乳瓶喂 60 mL 和奶粉 30 mL](docs/screenshots/feeding.png) | ![吸奶提醒：按上一次吸奶时间预览下次提醒](docs/screenshots/reminders.png) |
| 按天查看记录和汇总，点时间线里的记录可编辑或删除。 | 亲喂、母乳瓶喂和奶粉可记在同一顿，示例合计 90 mL。 | 四类事项可分别设为固定时刻或按记录间隔提醒，保存前可预览下次提醒。 |

| 记睡眠 | 换尿布 | 记吸奶 |
| :---: | :---: | :---: |
| ![睡眠表单：补记入睡和醒来时间](docs/screenshots/sleep.png) | ![尿布表单：选择尿、便或都有](docs/screenshots/diaper.png) | ![吸奶表单：单独记录吸出 75 mL](docs/screenshots/pumping.png) |
| 可实时计时，也可补记实际入睡和醒来的时间。 | 选「尿」「便」或「都有」，也可补记时间和备注。 | 吸出的奶量单独记录，不计入宝宝喝下的奶量。 |

## 构建

需要 JDK 17、Android SDK 35 和 Build Tools 35.0.0。支持 Android 8.0（API 26）及以上。用 Android Studio 打开仓库根目录，或设置 `ANDROID_HOME` 后执行：

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Windows 命令行使用 `gradlew.bat`。调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 设计与需求

- [六屏设计说明](design/界面设计说明.md)
- [首版需求](育儿喂养记录-需求说明.md)
- [GitHub 版本发布与下载](docs/updates.md)
- GitHub Issue #1 跟踪首版实现与验收。

## 许可证

[MIT](LICENSE)

## 第三方组件

- 离线语音识别：[Vosk](https://alphacephei.com/vosk/)（Apache License 2.0）与模型 `vosk-model-small-cn-0.22`（[Vosk 模型页](https://alphacephei.com/vosk/models)）。
