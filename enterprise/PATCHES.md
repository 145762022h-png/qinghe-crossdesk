# 清禾远控 · A+ 企业源码定制补丁清单

基线版本：CrossDesk `v1.7.13-2-20261219` (`a3e9a43`)

## 核心隔离配置
- `enterprise/qinghe_enterprise.h`：集中定义品牌名（`清禾汇创远控`）、公司名（`清禾汇创科技有限公司`）、自建服务端地址（`remote.4qi.cn:9090`）、自建在线更新源（`kQingHeUpdateHost="remote.4qi.cn"`、`kQingHeDownloadOrigin="https://remote.4qi.cn/files"`、`kQingHeWebsiteUrl="https://remote.4qi.cn/"`）、Ed25519 更新公钥（`kQingHeUpdatePublicKey`）与公网地址阻断函数。后续切域名时只需修改此文件并重新构建。
- `apps/desktop/xmake/options.lua`：新增 `QINGHE_ENTERPRISE=1` 编译宏与 `enterprise/` 头文件目录。

## 行为定制（受 `#if defined(QINGHE_ENTERPRISE)` 保护）
- `apps/desktop/src/version_checker/version_checker.{h,cpp}`、`update_checker.cpp`、`apps/desktop/src/updater/update_core.{h,cpp}`（`v1.7.13-5-20261219`）：移除官方 `crossdesk.cn` 源，切换到 `https://remote.4qi.cn/version.json` 与 `https://remote.4qi.cn/files/qinghe-remote-win64-v<version>.exe`，并内置公司 Ed25519 公钥校验更新包签名。
- `apps/desktop/src/config_center/config_center.h`、`.cpp`：默认连接自建服务器并禁止回退公网 `api.crossdesk.cn`；强制禁用 IP 直连与官方自动更新；新增一次性迁移 `qinghe_self_updater_v1`（默认开启 `auto_download_updates=true`、关闭 `auto_install_updates=false`，并允许用户在设置页自由调整）；强制启用 SRTP；默认开启连接自动隐私屏与断开自动锁屏（保留设置开关以兼容 IT 远程协助模式）。
- `apps/desktop/src/gui/ui/main_window.slint`、`apps/desktop/src/gui/assets/localization/localization_data.h`：关于页底部新增「检查更新」按钮并品牌化更新提示文案。
- `apps/android/`（`v1.7.13-5`，`versionCode=15`）：`RemoteVersionCheck.java` 切换 `RELEASE_URL` 至 `https://remote.4qi.cn/version.json`；`AppUpdatePackage.java` 切换至 `https://remote.4qi.cn/files/qinghe-remote-android-arm64-v<version>.apk`；恢复 `AppUpdateChecker.java` 异步 `checkNow()` 与 `AboutPages.java`「检查更新」按钮；`AppUpdateInstaller.java` 提示文案品牌化为 `清禾汇创远控`。
- `apps/android/`（`v1.7.13-6`，`versionCode=16`，Phase 1 移动办公交互重构）：新增 `SessionStatusBar.java`（顶部常驻直连/中继延迟、仅观看、麦克风共享一步关闭及严格基于远端回执的隐私屏状态胶囊）、`SessionQuickBar.java`（Windows 默认 5 格常用快捷键条 `Esc/切窗口/复制/粘贴/桌面` + 5 键办公底栏 / 仅观看 3 键极简底栏 + 下滑收起沉浸模式）、`SessionControlPanel.java`（分组底部抽屉替换原 20 宫格平铺、关闭隐私屏二次确认、办公画质预设 `流畅/均衡/高清`、文件传输三入口 `传照片/传文件/远端文件`）；`RemoteKeyboard.java` 输入法工具条就近新增传照片/传文件入口并解耦独立快捷键分发；`MainActivity.java` 首页设备卡片升级为 `远程控制` / `仅观看` 双入口、新增 `连接时自动请求开启隐私屏`（`autoPrivacyOnConnect` 默认开启）并升级现场解除隐私屏三按钮弹窗；`NativeSession.java` 新增幂等 `requestPrivacy(boolean)`。
- `apps/desktop/src/gui/runtime/runtime_state.h`：UI 默认信令服务器地址改为 `39.109.62.169:9090`。
- `apps/desktop/src/gui/runtime/{remote_session.h,gui_runtime.h,peer_event_handler.cpp,connection_runtime.cpp}`、`apps/desktop/src/gui/application/gui_application.cpp`（`v1.7.13-6-20261219`）：控端处于桌面墙（`wall_managed_`）或仅观看模式（`view_only_`）时向被控端通告 `supports_privacy_screen=false`（已连接普通会话转入桌面墙时会立即补发以解除遮罩），防止被控端自动黑屏/开启隐私遮罩；普通一对一远控维持默认隐私屏与断开锁屏不变，主控端升级后即对已有 `v1.7.13-5` 被控机生效。

## 桌面墙操控修复（`v1.7.13-7-20261219`）
- DeskHub 单控、群控与实际输入焦点分离：失焦释放已按下的键鼠并暂停，回到前台且视频获焦后恢复；窗口缩放、全屏和指针取消只结束当前手势。群控徽标按可控会话实时计数，停止群控回到单控。
- 接管前校验设备、连接、只读状态与 5 秒内的画面，失败保留原模式并短暂提示。统一原生帧尺寸，鼠标映射可回退到预览尺寸；诊断不记录输入内容。保留 `v1.7.13-6` 隐私屏策略，不启用桌面墙全局键盘钩子。

## Windows 悬浮栏与 DeskHub 切屏（`v1.7.13-8`）
- 悬浮球使用透明清禾标志和圆形白盘，闲置不透明度调至 0.78。系统组合键改用键盘图标，增加 Ctrl+Shift+Esc 和 Win+D，沿用可靠键盘通道并逆序释放按键。
- 多屏远控增加 32px 切屏按钮，全屏也可操作。双屏左键直切，右键或三屏以上打开可滚动列表。支持的会话可从列表打开独立窗口，主窗口收到目标屏画面后提示约 1.2 秒。
- DeskHub 聚焦视图复用会话的显示器列表、MiniRTC 切屏通道和帧确认逻辑，排除已独立打开的屏幕。切屏前释放按键和鼠标，等待预览匹配后按原焦点规则恢复单控。群控期间禁用切屏，保留 `-6` 隐私屏策略及 `-7` 失焦暂停、5 秒画面校验和群控计数。
- 更新 Windows 服务修复、反馈和本地化显示文案。保留旧快捷方式清理、内部服务名、文件名、翻译查找键、配置和日志路径及开源署名。

## 品牌与隐私屏集成
- `apps/desktop/resources/windows/crossdesk.ico`、`apps/desktop/resources/linux/crossdesk_*.png`：替换为清禾汇创科技 Logo 图标。
- `apps/desktop/resources/windows/version_info.rcinc`：更新 `CompanyName`、`ProductName`（保留 `CROSSDESK_FILE_DESCRIPTION` 以兼容 `pkg.ps1` 非便携版校验）。
- `apps/desktop/src/gui/ui/*.slint`、`gui_application.cpp`、`gui_runtime.cpp`：可见窗口标题、托盘提示与弹窗标题改为 `清禾汇创远控`（同步更新 `set_window_active` 判断字符串；保留内部 `CrossDeskService` 与配置路径以兼容平滑升级）。
- `apps/desktop/src/platform/windows/privacy/band_module/{main.cpp,privacy_cover_renderer.h,privacy_cover_renderer.cpp}`、`apps/desktop/xmake/targets.lua`：原生合入自定义壁纸渲染模块（`gdiplus` + `ole32`，`DllMain` 外通过 RAII 初始化与释放），默认回退文案改为 `清禾汇创远控保护中`。
- `apps/desktop/scripts/windows/nsis_script.nsi`：单文件安装包品牌化，内置 `api.crossdesk.cn_root.crt` 并自动静默导入受信任根证书，内置 `privacy_wallpaper.png` 与默认 `privacy_wallpaper.ini`，默认与覆盖升级均在公共桌面（`SetShellVarContext all`）生成 `清禾汇创远控.lnk` 并清理旧 `CrossDesk.lnk`。
- `apps/desktop/src/privacy/privacy_wallpaper_config.h`、`apps/desktop/src/platform/windows/privacy/privacy_wallpaper_config.cpp`、`privacy_band_ipc.h`（v6）、`privacy_band_guard.cpp`、`band_module/{main.cpp,privacy_cover_renderer.h,privacy_cover_renderer.cpp}`、`apps/desktop/src/gui/ui/{settings_controls.slint,main_window.slint,ui_localization.h}`、`apps/desktop/src/gui/application/gui_application.{h,cpp}`、`apps/desktop/src/config_center/config_center.{h,cpp}`、`apps/desktop/src/platform/common/gui/service_status_runtime.cpp`、`apps/desktop/src/platform/windows/gui/folder_dialog.{h,cpp}`、`apps/desktop/src/thumbnail/thumbnail.{h,cpp}`（`v1.7.13-4-20261219`）：设置页新增独立「隐私屏」分组（支持自定义图片选择/恢复默认、实时 16:9 画面预览、填充/适应/拉伸/居中显示方式、品牌标志与解锁快捷键提示开关、纯黑模式严格不叠壁纸、IPC 热更新），以及控端「远控时默认开启隐私屏」（`privacy_on_remote_control`，企业版默认开启并自动迁移）。

## 还原方式
在 `d:\新远程\qinghe_client_src` 执行 `git checkout -- .` 并删除 `enterprise/` 与暂存资源即可还原上游源码。

## v1.7.13-9-20261225

- 全端产品显示名由「清禾汇创远控」正式更名为「清禾远控」（保留公司全称「清禾汇创科技有限公司」、Android 包名 `cn.qinghe.remote`、内部服务名 `CrossDeskService` 与既有 OTA 文件名规范）；Windows 覆盖升级自动清理并替换旧 `清禾汇创远控.lnk` 及服务修复快捷方式。

- Windows 企业版每 15 分钟检查更新。窗口恢复到前台且距上次检查满 5 分钟时补检。主窗口和桌面墙共享提醒，远控、隐藏或有阻塞对话框时等待，空闲可见后展示更新日志和后台下载进度，校验完成后可确认安装。
- Android 获得联网授权后在前台每 15 分钟检查，后台停止。远控结束后可展示待处理提醒，点击「立即更新」进入关于页下载安装。两端同一次运行中同一版本只主动提醒一次，更高版本再次提醒。

## v1.7.14-1-20261230

- 合并上游 CrossDesk `v1.7.14-1-20261228`（`dce3da12`）并 cherry-pick 静默安装 VDD 驱动发布者确认延后修复 `512fca6a`（refs #1343，防止 `/S` 静默升级因错误 `1603` 中断）。
- 核心新增能力：独立文件传输（无需打开远程桌面，在最近连接/桌面墙卡片点击文件夹图标打开双栏文件窗口，不启动音视频与输入控制流）；传输速度、预计剩余时间、排队数显示与局域网复制粘贴提速/卡顿恢复；支持向远端聊天窗口直接 `Ctrl+V` 粘贴图片/文件附件。
- Windows 端升级至 VDD 26.12.3 虚拟显示器驱动（替换 `usbmmidd_v2`），新增缩放比例调节、分辨率跟随窗口（默认关闭，可按设备开启）、多屏标签拖出独立窗口、自定义快捷键、远程开关机/重启与立体声音频；`privacy_band_ipc.h` 协议升至 `kPrivacyBandVersion = 7`（融合上游解锁快捷键高位字段与清禾自定义壁纸字段）；本地化表升级至 14 列（含阿拉伯语）并保留「切换屏幕」「已切换至」企业词条。
- Android 端升至 `versionName=1.7.14-1`、`versionCode=20`（高于线上 `v1.7.13-9` 的 `19`），合并输入框自动弹键盘、刘海屏适配、外接鼠标捕获与侧键映射右键、剪贴板自动同步与静音控制，同时保留 `cn.qinghe.remote` 包名、专网锁定、隐私屏回执控制与前台自动更新提醒。
- 完整保留清禾企业隔离（`remote.4qi.cn:9090`、Ed25519 签名 OTA）、自定义高清壁纸隐私屏、DeskHub `-6/-7/-8`、主动更新弹窗 `-9`、NVENC/AMF 硬编 `-10` 及 2026-12-30 安装目录 ACL 收紧与 `UninstallString` 引号加固。
