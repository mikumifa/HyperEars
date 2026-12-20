# 实机验收与交付记录

每次适配把表格复制到对应型号的协议文档或交付记录，按最终构建填写。
每行用「通过／失败／待验证／硬件不支持」加一句证据。没有设备时先完成可独立验证的工作，
明确保留未测项，不用编译、CI、截图或旧版实测替代改动后的设备复核。

## 构建前后

记录设备型号、耳机固件、Android / HyperOS、MiLink、LSPosed、版本号、提交及 APK SHA-256。
使用合成地址区分 A、B。只观察所需的状态，禁止把未过滤的蓝牙、音频或 UI 转储写入仓库或日志。

1. 新增或更新识别、协议、能力状态、卡片与资源测试。参考 `SonyEarbudAdapterTest`、
   `SonyHeadphonesWireCodecTest`、`HeadsetArtworkTest`、`MiLinkArtworkTest`、
   `MiLinkMediaShortcutTest`、`MiLinkSpatialAudioTest` 和 `NativePresentationModelTest`。
   至少覆盖精确匹配与回退、坏帧、仅 ACK、断开清理、重连、旧地址、双设备与能力降级。
2. 在仓库根目录使用 JDK 17 和项目指定的 Android SDK 执行下列检查。

   ```powershell
   .\gradlew.bat --no-daemon testDebugUnitTest :protocol-test:assembleDebug :system-module:lintRelease :system-module:assembleRelease
   node tools/validate-docs.mjs
   npx --yes markdownlint-cli2@0.18.1 "*.md" "docs/**/*.md" ".github/**/*.md"
   git diff --check
   ```

3. 实机使用同签名 Release 包。用 `apksigner verify --print-certs` 对比证书，
   用 `adb -s <目标序列号> install --no-incremental -r <APK>` 覆盖升级。
   签名不同不得默认卸载。多台设备先确认目标。按改动核对蓝牙、MiLink 和系统耳机作用域，
   重新加载后核对模块回执及实际版本。重启会中断蓝牙，先确认操作授权。
4. 操作前记录原媒体输出、通话设备、ANC、系统音效及用户要求保留的开关。
   先只读，切模式、切输出、断开、重启服务等影响用户的动作按实际授权执行。
   测试结束恢复原状态并核对，清理临时包及文件，保留用户要求安装的正式版本。

## 必验场景

| 场景 | 通过条件 | 证据或缺口 |
| --- | --- | --- |
| 型号与回退 | 正确型号使用专用适配；相近型号、未知设备、系统原生设备均不误接管 | 待填 |
| 电量与控制 | 整机或左右耳和盒按实际报告更新，充电及缺失项正确。逐档写入并回读，物理按键后同步 | 待填 |
| 型号图 | 折叠圆图、展开列表、详情图都正确。刷新、重开、滚动复用和同时连接不串图 | 待填 |
| 连接画面 | 桌面弹窗、应用内超级岛、通知分别查验。看动态全过程，首尾无白色占位闪回 | 待填 |
| 完整卡 | 标题、电量、音量、模式、设置和两个右上角按钮都能看清。按钮不重叠、不卡边 | 待填 |
| 仅媒体卡 | 关闭该耳机通话或让另一台承担通话，仍能显示专用图、状态与适用控制。保持用户的通话选择 | 待填 |
| 断开 | 从两类卡分别断开目标，确认另一设备仍连接、原配对保留。重连后图与状态恢复 | 待填 |
| 媒体切换 | 双机同连，分别从列表图片、详情箭头验证 A → B → A。系统 A2DP 和实际播放一致，HFP 不变，无断连 | 待填 |
| 当前与非当前 | 当前卡显示对勾，非当前卡可切入。当前图片和名称打开详情。音量和音效只控制当前唯一媒体输出 | 待填 |
| 空间音频 | 核对系统能否提供沉浸声及关闭。支持追踪时分别记录传感器、播放音轨、请求模式和实际模式 | 待填 |
| 厂商 App | 更多设置目标正确，控制 App 打开时退避，退出后恢复，重连无残留状态 | 待填 |
| 失败恢复 | 路由拒绝、权限不足、设备断开、卡片复用、模块暂停后无错误写入或假成功 | 待填 |

## 判定要点

- 两副耳机的名称、活动 A2DP、HFP 和控制命令目标要分别核对。双机测试中可用
  `dumpsys bluetooth_manager` 与 `dumpsys audio` 的过滤结果，区分媒体和通话。
  只看到 Toast、按钮选中或音量条可拖动均不足以判定切换成功。
- 追踪测试选择可空间化的内容。查看 `dumpsys media.audio_policy` 的
  `Num Active Tracks`、`Desired`、`Actual`，对照 `dumpsys audio` 的
  `headtracker available` 与 `mActualHeadTrackingMode`。记录短暂回落。
  未播放、只收到请求、传感器可见都不能证明实际追踪。无声音轨只能验证系统状态。
- 交付时分开列出「已实现」「真机通过」「尚未确认／不支持」，为失败项留下最短复现步骤。
  对照[贡献指南](../../../../CONTRIBUTING.md)写出查询、响应、写入、回读及失败行为，
  并说明哪些结果仅来自同系列参考。
