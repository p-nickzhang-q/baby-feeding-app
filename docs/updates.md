# Android 版本发布

小芽手记沿用 `photo-ledger` 的发布方式，无需 OSS、COS 或自建镜像。App 在「设置 → 版本更新」手动查询公开仓库的 GitHub Releases API；直连失败时，再通过 `gh-proxy.com` 查询。不发送育儿记录、GitHub 令牌或账号信息。

发现新版本后，用户可用浏览器从 `gh-proxy.com`、`ghfast.top` 或 GitHub 原站下载。加速节点是第三方服务，可能限流或不可用，不能保证所有国内网络都能访问。更新不是静默安装：下载后由用户在 Android 安装器中确认。Android 会拒绝以不同签名覆盖已安装的同包名 App；如果出现签名不匹配或不是覆盖更新的提示，请勿安装，也不要卸载旧版。

## 首次发布

1. 公开前先检查 Git 历史、仓库内容和 Issues 是否包含个人信息或密钥，确定许可证。仓库必须公开，匿名客户端才能读取发布信息和 APK；不要用代理访问需要凭据的私有资源。
2. 确定长期发布签名。发布构建读取环境变量 `XIAOYA_KEYSTORE`、`XIAOYA_STORE_PASSWORD`、`XIAOYA_KEY_ALIAS`、`XIAOYA_KEY_PASSWORD`。密钥和密码只留在发布机或 CI 机密中，不能加入 Git；后续版本沿用同一签名。
3. 已安装的调试版不能用不同签名的正式版直接覆盖。先验证记录备份和迁移，再切换；不要先卸载旧版，也不要公开分发调试密钥。没有 GitHub 更新入口的旧版需要手动切换一次。

## 每次发布

1. 增加 `app/build.gradle` 的 `versionCode` 和 `versionName`。App 按三段数字比较 `versionName`（例如 `0.10.0` 大于 `0.9.9`），Android 安装器仍用 `versionCode` 防止降级，因此两者都要递增。
2. 配置发布签名，运行 `./gradlew :app:assembleRelease`。用 SDK Build Tools 的 `apksigner verify --print-certs` 检查签名指纹与历史发布包一致，可在发布说明中附上 APK 的 SHA-256，方便手动核对。
3. 在 GitHub 创建正式 Release，标签为 `v<versionName>`，例如 `v0.1.2`。将签好的 APK 作为附件上传，文件名必须为 `xiaoya-journal.apk`。确认不是草稿或预发布，并设为 Latest。
4. 在较旧的同签名设备上用国内网络验证检查更新、浏览器下载、系统确认覆盖安装，以及升级后原有记录仍在。至少验证一条加速线路，不可用时尝试备用线路或 GitHub 原站。

单元测试覆盖版本比较、直连失败回退和固定仓库的下载链接。真实下载验收需要公开 Release 和正式签名，不要把测试 APK 发到正式渠道。
