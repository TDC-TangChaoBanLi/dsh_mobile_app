# AGENTS.md

面向后续维护者的约束。未获用户明确指令不要修改本文件。

## 项目定位

DSH Mobile 是 DSH 插件 + Android 消费端：App 只读取 helper 状态并访问实例，不启动、不控制 DSH。

## 硬性约束

1. **不修改 DSH 核心**。插件通过 Cordis 扩展点、`ctx.webServer` 路由与 Node 进程实现；不改 `~/.npm-global` 下 DSH 安装内容。
2. **不触碰容器 DSH**。容器内 DSH 的 HOME 与宿主不同（容器 HOME），端口 3890；测试使用临时 `DSH_HOME` 与 3901，不运行 `pkill dsh`、`docker/podman` 变更命令、`tailscale serve reset`。
3. **App 纯消费**。App 不新增远程启动、命令执行、写配置接口；通知只读事件流。
4. **helper 只读**。不要给 helper 增加远程写端点；事件由插件写文件、helper 读取。内部写操作只能走 DSH 页面经 cookie 鉴权的 `/dsh-mobile/api/action`。
5. **秘密不落库**。keystore、密码文件、配对 secret、token 不得提交；日志必须脱敏。App 凭证只存 Android Keystore 加密的 `noBackupFilesDir`。
6. **签名**。使用本项目专用 `keystore/` keystore（别名 `dshmobile`）；keystore 与密码已被 gitignore，不要写入文档或提交。
7. **版本**。App 版本唯一来源是 `androidApp/module.yaml` 的 `versionName`/`versionCode`；改版本必须同步构建、测试与签名。
8. **文件头注释**。`androidApp/src/**/*.kt` 与 `AndroidManifest.xml` 保留中文文件作用注释；新增/重命名文件时同步。
9. **依赖克制**。不引入 Room、DataStore、Coil、Play Services、ML Kit；QR 扫描用 CameraX + ZXing，后台及时通知用前台服务保持 SSE、WorkManager 只做兜底轮询，SSE 自写。
10. **网络边界**。Tailscale HTTPS，或用户明确启用的公网 HTTPS；所有公网流量必须经过 Caddy 网关的 Basic Auth。开发期允许 localhost/局域网 HTTP；不实现证书固定绕过或 VPN SDK。

## 构建与测试

```bash
cd android && ./kotlin test && ./kotlin build
cd .. && tools/verify-plugin.sh
```

提交前至少运行上述命令。新增纯逻辑（链接解析、SSE、事件过滤、时间格式、URL 策略）必须补 JVM 单测。
