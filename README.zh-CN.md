# AtlasMock

基于 Material Design 3、OpenStreetMap、Root 与 LSPosed 的 Android 虚拟定位调试工具，采用独立实现。

[English](README.md) · [更新日志 / Changelog](CHANGELOG.md) · [GitHub Releases](https://github.com/ACLaniakea/AtlasMock/releases)

本项目采用 [GPL-3.0-only](LICENSE) 许可。

> **仅限测试使用。** 本项目仅可用于对你拥有或已获明确授权的设备、应用和服务进行合法调试、开发与测试。不得用于规避访问控制、伪造真实活动、逃避平台规则或影响第三方服务。使用者须自行遵守适用法律、服务条款与授权要求。

## 功能特性

### 核心与分应用模拟
- **全局固定位置与路线模拟**：支持通用模式（`0–1000 km/h`，含骑行/驾车/火车/飞机预设）与步行/跑步模式（`2–20 分/公里`，自动推导步频并合成运动传感器数据），可选自然波动避免跳点。
- **分应用独立规则**：为每个应用单独设置 `FIXED`（固定位置）、`ROUTE`（独立路线）或 `BYPASS`（强制放行真实定位），互不影响；固定与放行规则写入重启即失的 `debug.atlasmock.app.*` 属性，无需常驻后台。

### 统一多路线悬浮窗与生命周期
- **Material 3 胶囊悬浮窗**：收起态紧凑显示当前状态与目标数量角标（多目标时点击角标直接轮换）；展开态提供横向可滚动的目标切换标签（带实时运行状态圆点）、方向摇杆、倍速切换（`0.5×–2×`）、预备/开始/暂停/结束与快捷收藏点。
- **多路线整合**：全局路线与多个活跃的分应用路线/当前打开的目标应用统一整合在同一个悬浮窗内；点击“结束”仅停止当前选中的标签，其他模拟继续保持。
- **目标应用生命周期联动**：
  - 打开配置了“打开时弹窗”的目标应用时自动弹出（无论此前是否手动开关过弹窗，再次进入均会自动弹出）。
  - 目标应用切到后台时悬浮窗与模拟均继续保持，由用户手动关闭。
  - 监听目标应用主进程被杀（忽略 `:push` 等子进程与热重启）时自动停止该应用模拟并从悬浮窗移除对应标签。
- **绕过 OEM 冻结**：通过非导出的同步 Binder 通道（`AtlasControlProvider`）接收 `system_server` 事件，避免 ColorOS Hans 等后台冻结机制延迟或丢弃广播。

### 系统层隔离与兼容性
- **Wi-Fi 与基站深拷贝隔离**：在系统服务层对 Wi-Fi（含 Android 11–16 Mainline APEX `WifiServiceImpl`）与基站（`com.android.phone`）按调用方隔离，并使用深拷贝 `Parcelable` 返回，同时支持 `Location.CREATOR` 与 `WorkSource` 融合定位解析。
- **Android 12–16 适配**：补全 `setLastResumedActivityUncheckLocked` 与 `onTopResumedActivityChanged` 前台监听，并过滤抽象/原生/桥接方法防止 hook 异常。

### 地图、坐标与 GPX 工具
- OpenStreetMap 地图、Nominatim 搜索、卫星图层与真实地形高程查询（失败时回退默认海拔）。
- `WGS-84 / GCJ-02 / BD-09` 坐标系转换与可选输出偏移。
- GPX 路线导入导出，自动估算总距离与预计用时。
- AtlasMock 内部并发真实定位（`FUSED` / `NETWORK` / `GPS` 独立 `CancellationSignal`）与室内 IP 回退定位，自身始终放行真实位置。

### 功耗与发热优化
- 单次 `setprop` 写入紧凑 `debug.atlasmock.pos` 状态、重定向子进程输出并自动回收空闲 `su` 会话。
- 按需自适应调度（跳过 `PASSIVE`、非活跃与熄屏静止推送），UID 与状态 TTL 缓存，地图重绘记忆化，以及在共享 `system` 进程中跳过重复客户端 hook。

### 云同步与本机安全
- **WebDAV 云同步（含可选端到端加密）**：支持同步收藏点、路线、分应用规则与常规/Hook/外观设置（不含 WebDAV 凭据）；兼容坚果云、Nextcloud、AList、NAS 等标准 WebDAV，提供自动建目录、连接测试、**智能合并 / 覆盖本地**恢复预览及可选 5 秒防抖自动上传。默认强制 HTTPS，可选仅对局域网内网地址放行 HTTP。填写同步密钥后使用 `PBKDF2WithHmacSHA256`（120,000 次迭代）+ `AES-256-GCM` 端到端加密上传。
- **本机加密存储与生物识别锁**：默认启用 Android Keystore `AES-256-GCM` 加密保存本机数据与 WebDAV 凭据（兼容旧版明文自动迁移，关闭系统 `allowBackup`）；支持指纹/面部/锁屏密码应用锁（可设自动锁定延时）与可选 `FLAG_SECURE` 防截屏/后台预览。

### 界面、保活与更新
- 统一的 Material 3 浅色/深色/跟随系统色板，支持 Monet 动态配色与中文/英文/跟随系统语言。
- 设置内集成环境状态卡片（含 LSPosed 作用域快捷入口）、按厂商区分的后台保活与锁定向导、关于与开源许可说明、一键复制诊断信息，以及 GitHub Releases 检查更新卡片。

## 构建

需要 JDK 17+、Android SDK 35，以及首次构建时下载 Gradle 依赖的网络连接。

```shell
./gradlew testDebugUnitTest assembleDebug
```

调试 APK 输出路径：`app/build/outputs/apk/debug/app-debug.apk`

## 设备配置

1. 在已 Root 且安装 LSPosed 的设备上安装 APK。
2. 在 LSPosed 中启用 AtlasMock。推荐至少勾选**系统框架**（`android`）与**电话服务**（`com.android.phone`）；若目标应用使用客户端混淆的融合定位（如依赖 GMS 的应用）或需要运动传感器模拟，也需要将该应用加入作用域。
3. **重启设备**（每次升级涉及 `system_server` Hook 的版本后都需重启一次，确保 LSPosed 加载最新代码）。
4. 打开 AtlasMock，授予 Root、通知与悬浮窗权限，按需在后台保活向导中放开耗电限制并锁定后台任务，然后选择位置/路线或配置分应用规则即可使用。

控制状态存储在重启后自动清除的 `debug.atlasmock.*` 系统属性中。模拟位置保留 `atlasmock.active` extra；本项目不提供隐藏模拟状态或反检测功能。

## 模拟模式

- **通用模拟**：按选定速度（`0–1000 km/h`）推进路线，不合成步数或运动传感器事件。
- **步行/跑步模拟**：按配速（`2–20 分/公里`）推进路线，并合成步数计数器、步数检测器、加速度计、线性加速度与陀螺仪状态。
- **自然波动**：默认开启，在设定误差半径内产生平滑连续的微小位置与步频变化；可在设置中关闭或调整。

运动传感器模拟需要将目标应用本身加入 LSPosed 作用域。

## 版本与发布规范

- **正式版（`vX.Y.Z`）**：通过实机验证后发布为普通 GitHub Release；已发布标签不再强推覆盖，App 内检查更新仅提醒正式版。
- **测试版（`vX.Y.Z-beta.N`）**：凡带 `-` 的标签都会由 CI 自动发布为 GitHub **Pre-release**，便于测试验证而不打扰正式版用户。
- 完整变更与修复记录见 [CHANGELOG.md](CHANGELOG.md)。

## 相关文档与免责声明

- 免责声明：[DISCLAIMER.md](DISCLAIMER.md)
- 独立实现审计：[INDEPENDENT_IMPLEMENTATION.md](INDEPENDENT_IMPLEMENTATION.md)
- 第三方组件与在线服务：[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)

AtlasMock 按“现状”提供，不对适用性、可靠性、兼容性或第三方服务是否接受模拟数据作任何保证。维护者和贡献者不对滥用、账户处罚、数据损失或其他后果承担责任。
