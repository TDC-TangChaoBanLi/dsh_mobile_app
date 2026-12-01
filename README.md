# DSH Mobile Android App

Kotlin Toolchain + Jetpack Compose 单模块应用，包名 `com.dshmobile.app`。

## 构建

```bash
./kotlin test
./kotlin build
./kotlin build -v release
```

环境：JDK 25、Android SDK Platform 37.0 / Build-Tools 37.0.0（`local.properties` 的 `sdk.dir` 或 `ANDROID_HOME`）。

release APK 是未签名的；在仓库根目录执行 `tools/sign-android.sh` 用 `keystore/` 签名，产物写入 `dist/`。

`keystore/` 与 `local.properties` 不随仓库提交：新克隆请从备份恢复 keystore，并创建 `local.properties`（或设置 `ANDROID_HOME`）。

## 运行前提

- 手机已连接与电脑相同的 Tailscale 账号。
- 已用插件卡片上的永久入口二维码配对。
- 服务端 DSH 的 `connection.trustedHosts` 已包含 tailnet 域名（插件页面可一键写入），否则 WebView 会收到 403。

## 结构

```text
androidApp/src/com/dshmobile/app/
  core/model        helper JSON 与本地模型
  core/security     Android Keystore AES-GCM 状态文件
  core/net          helper API、SSE、URL/pairing 校验
  core/events       通知过滤
  core/notify       通知渠道与深链
  core/work         WorkManager 兜底轮询
  data              AppRepository（状态、刷新、游标、持久化）
  feature/pair      扫码/粘贴配对
  feature/dashboard 仪表盘
  feature/instance  WebView 访问
  feature/settings  设置与机器管理
```

## 测试

`androidApp/test/` 为 JVM 单测：配对链接、SSE 解析、通知策略、时间格式、URL 策略、helper API（MockWebServer）。

Android Keystore、CameraX、WebView、WorkManager 只在编译层验证；真机行为需要设备或模拟器。
