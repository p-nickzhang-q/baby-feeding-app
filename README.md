# 小芽手记

Kotlin + Jetpack Compose（Material 3）实现的 Android 育儿记录 App。数据保存在设备本地，不需要账号或网络。

- 按天查看喂奶、睡眠、换尿布和吸奶记录，可补记、编辑、删除。
- 一顿可同时记录亲喂、母乳瓶喂和奶粉。亲喂支持左右侧计时，吸出奶量不计入宝宝摄入量。
- 为四类事项设置固定时刻或按记录间隔提醒。系统通知需要授权；普通提醒可能受系统省电影响而延迟。
- 外观支持跟随系统、日间和夜间。

## 构建

需要 JDK 17、Android SDK 35 和 Build Tools 35.0.0。支持 Android 8.0（API 26）及以上。用 Android Studio 打开仓库根目录，或设置 `ANDROID_HOME` 后执行：

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Windows 命令行使用 `gradlew.bat`。调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 设计与需求

- [六屏设计说明](design/界面设计说明.md)
- [首版需求](育儿喂养记录-需求说明.md)
- GitHub Issue #1 跟踪首版实现与验收。
