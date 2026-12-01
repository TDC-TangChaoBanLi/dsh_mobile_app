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
- 系统 WebView 至少为 Chrome 94。DSH 0.2.2 的 Web 前端使用 `Object.hasOwn`、`Array.prototype.at` 和 class static block，低于该版本会白屏；App 会检测 WebView 可用性和版本并提示改用手机浏览器。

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
  feature/instance  WebView 访问、版本检查、视口修正、页面诊断
  feature/settings  设置与机器管理
```

## 访问与诊断

打开实例时，App 先调用 helper 的 `/v1/instances/<id>/token` 取得最新 token，再交给 WebView。收到 401 时会重新取 token 并重载，最多两次。

WebView 使用系统组件。App 会读取当前 WebView 版本；低于最低版本时显示原因和“在浏览器中打开”按钮。页面加载完成 5 秒后如果 `#root` 仍为空，App 会收集控制台错误并显示诊断卡片。诊断卡片和顶部的“浏览器”按钮优先用永久入口打开，避免当前 token 过期。调试版可用桌面 Chrome 的 `chrome://inspect` 查看页面。

系统返回键在 WebView 内按 DSH 页面状态处理：左右侧边栏 → 聊天界面；聊天界面 → 退到后台并回到桌面，WebView 和当前对话保留。实例页顶栏为 48dp 紧凑高度，浏览器入口使用图标。WebView 使用系统 HTTP 缓存，DSH 的 HTML 和静态资源仍会按 `no-cache` + ETag 重新校验；加载期间显示深色加载层，并等待 DSH 启动页消失后才显示 WebView。

## 测试

`androidApp/test/` 为 JVM 单测：配对链接、SSE 解析、通知策略、时间格式、URL 策略、WebView 版本解析、helper API（MockWebServer）。

Android Keystore、CameraX、WebView、WorkManager 只在编译层验证；WebView 打开实例已在 Honor Android 16 真机（WebView 158）上验证，相机、通知和后台行为仍需真机验证。
