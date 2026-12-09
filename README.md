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

- 电脑已运行插件内置网关并设置访问密码；Tailscale 内网入口还需要手机连接同一账号。
- 已用插件卡片上的永久入口二维码配对。
- 服务端 DSH 的 `connection.trustedHosts` 已包含 tailnet 域名（插件页面可一键写入），否则 WebView 会收到 403。
- 系统 WebView 至少为 Chrome 94。DSH 0.2.2 的 Web 前端使用 `Object.hasOwn`、`Array.prototype.at` 和 class static block，低于该版本会白屏；App 会检测 WebView 可用性和版本并提示改用手机浏览器。
- DSH 0.2.2 的下拉菜单还需要 CSS 锚点定位，对应 Chrome 125 或更高版本。低于 125 时页面能打开，但菜单不可用；App 会探测并显示诊断提示。视口单位 `100vh`/`100dvh` 异常时，App 会在页面加载后换算成像素变量。

## 结构

```text
androidApp/src/com/dshmobile/app/
  core/model        helper JSON 与本地模型
  core/security     Android Keystore AES-GCM 状态文件
  core/net          helper API、SSE、URL/pairing 校验
  core/events       通知过滤
  core/notify       通知渠道与深链
  core/work         后台通知前台服务与 WorkManager 兜底轮询
  data              AppRepository（状态、刷新、游标、持久化）
  feature/pair      扫码/粘贴配对
  feature/dashboard 仪表盘
  feature/instance  WebView 访问、版本检查、视口与弹层修正、文档缩放、页面诊断
  feature/settings  设置与机器管理
```

## 访问与诊断

打开实例时，App 先调用 helper 的 `/v1/instances/<id>/token` 取得最新 token，再交给 WebView。收到 401 时会重新取 token 并重载，最多两次。

WebView 使用系统组件。App 会读取当前 WebView 版本；低于最低版本时显示原因和“在浏览器中打开”按钮。页面加载完成 5 秒后如果 `#root` 仍为空，App 会收集控制台错误并显示诊断卡片。诊断卡片和顶部的“浏览器”按钮优先用永久入口打开，避免当前 token 过期。调试版可用桌面 Chrome 的 `chrome://inspect` 查看页面。

系统返回键在 WebView 内按 DSH 页面状态处理：左右侧边栏 → 聊天界面；聊天界面 → 退到后台并回到桌面，WebView 和当前对话保留。实例页顶栏为 48dp 紧凑高度，浏览器入口使用图标。WebView 使用系统 HTTP 缓存，DSH 的 HTML 和静态资源仍会按 `no-cache` + ETag 重新校验；加载期间显示深色加载层，并等待 DSH 启动页消失后才显示 WebView。

首次加载会等 WebView 完成布局，避免 0 尺寸视口让 `100vh`/`100dvh` 变成 0。页面加载后 `WebViewViewportFix` 会把样式表里的视口单位换算成像素变量，并探测 CSS 锚点定位是否可用；`DocumentPinchZoom` 只接管右侧栏文档预览里的双指手势，把它换算成 DSH 自己的 Ctrl + 滚轮缩放，不打开整个页面的双指缩放。

加载层和 WebView 底色使用当前 Material 主题，跟随系统深浅色。仪表盘进入页面和 App 回到前台时立即刷新设备状态，并按设置的间隔继续轮询；实例离线不发送通知，避免把正常的上下线当成异常提醒。

App 退到后台时会启动 `NotificationWatchService` 前台服务，保持与每台机器的事件流连接，并在通知栏显示一条低优先级常驻通知；会话完成、异常结束、等待回答问题、计划审阅和等待授权时都会立即发出系统通知；密码尝试、限流/熔断、扫描和永久入口更换等安全事件也会进入高优先级“安全告警”渠道，可在设置页单独关闭。Android 14 起该服务使用 `specialUse` 类型。设置页的“后台通知”卡片会显示电池优化状态并提供“允许后台运行”入口；WorkManager 每 15 分钟轮询仍作为兜底，但它无法用于及时通知。

实例页顶栏的标题由 `InstanceTitle` 生成，同时显示实例名和远程主机名，例如 `web · tdc（desktop）`。主机名优先取 helper 上报的 tailnet 主机名，取不到时从机器地址提取。

点击会话通知会带上机器和实例标识；App 在本地状态加载完成、NavHost 挂上导航图后才处理这个深链，避免冷启动时提前导航导致闪退。

实例页使用 `WebViewCache` 保留后台页面：离开实例页时暂停 WebView 并放入最近最少使用缓存，返回时直接复用，不再重新加载。设置页“访问 → 保留后台页面”可选择 0（不保留）到 4 个，默认 2 个。复用时重新安装页面回调，但保留同一个下载桥，页面里的下载令牌才继续有效；缓存只在当前 Activity 和进程内有效，旋转屏幕或进程被回收后会重新加载。

App 内下载由 `BlobDownloadBridge` 处理：页面捕获 `blob:`/`data:` 下载，按 256 KiB 分块交给 Android；Android 10 及以上写入 `MediaStore.Downloads`，Android 8/9 使用公共下载目录或应用外部目录。文件名由 `DownloadNames` 清洗和编号，单文件上限 1 GB。普通 HTTP/HTTPS 下载仍由 `DownloadListener` 交给系统 `DownloadManager`。

`TerminalTouchScroll` 把终端里的单指上下滑动换算成 xterm 使用的滚轮事件（手指下滑看更早输出）；`OverlayViewportFix` 在检测到整屏对话框容器为 0×0 时用窗口像素尺寸铺满屏幕，避免设置页点击后没有可见变化。两者都只注入到实例 WebView。

## 测试

`androidApp/test/` 为 JVM 单测：配对链接、SSE 解析、通知策略与后台通知启动条件、安全告警过滤、实例标题、LRU 缓存、时间格式、URL 策略、WebView 版本解析、helper API（MockWebServer）。

Android Keystore、CameraX、WebView、WorkManager 和前台服务只在编译层验证；WebView 打开实例已在 Honor Android 16 真机（WebView 158）上验证，相机、通知和后台行为仍需真机验证。
