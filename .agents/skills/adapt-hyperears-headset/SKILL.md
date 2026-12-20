---
name: adapt-hyperears-headset
description: "在 HyperEars 仓库新增或补齐耳机型号。适用于协议与电量、降噪、型号图和连接动画、MiLink 双卡片、断开连接、媒体切换及真机验收。用户要求按 H9 II 或 WH-1000XM6 的体验适配其他耳机时使用。"
---

# HyperEars 耳机完整适配

以本分支 INZONE H9 II 和 WH-1000XM6 的交互为最低交付标准。先读根目录
[AGENTS.md](../../../AGENTS.md)、[贡献指南](../../../CONTRIBUTING.md)、
[项目边界](../../../docs/project-scope.md) 和 [实机验收表](references/acceptance.md)。
从第一步就记录待验项目。硬件没有的能力要有证据，没测到的能力标「待验证」。
缺少型号图、关键控制、断开或媒体切换时，只能报告部分完成。

## 识别和协议

1. 查看当前 Git 分支、远端、工作区及同厂商实现。定位代码可用
   `rg -n 'EarbudAdapterRegistry|SonyAdapterConfig|SonyHeadphonesProtocolSession|MiLinkCardAdapterRegistry'`。
   优先扩展家族配置。记录零售名、型号代码、规范化别名、形态、A2DP/HFP、传输端点、
   厂商控制 App 和证据来源。先从已授权的只读信息、文档和测试向量找答案。
2. 在 `integration` 的 `EarbudAdapterRegistry` 按具体型号 → 厂商家族 → 标准耳机注册。
   加入同名、相近代际、不同产品线、LE 广播影子和系统原生设备的反例。
   单个名称或共享 UUID 只能选候选。设备地址仅用于区分运行中会话，不能作为型号规则。
3. 在 `protocol` 的 WireCodec 解析校验过的帧，在 `integration` 的 ProtocolSession
   处理握手、时序和单设备状态。逐项确认电量、充电标志、模式及回读，按合法报告开放控制。
   有 ANC 的型号覆盖通透、降噪、关闭及真实可用档位。整机与左右耳、盒分别建模，未知电量不要填零。
   超时、坏帧、断开、重连和 App 退避不得复用旧控制能力。
4. 耳机命令经过 `ControlRequest`、`controlRequestContract` 和
   `environment.controlSender`。新动态能力遵守 `DeviceFeatureState` 与
   `featureStateContract`。协议 ACK 不能代替状态回读。不要照搬 Sony 指令到新型号。
   控制 App 变更按贡献指南同步目录、作用域、包可见性、优先级和退避测试。
   详细配置交给「更多设置」，不新增系统设置进程 Hook。

## 补齐每个展示入口

- 按[资源规范](../../../docs/headset-artwork.md)准备有发布权的透明型号图，声明
  `HeadsetArtwork` 和 `HeadsetArtworkId`，检查 `drawable-nodpi`、可选 `_framed.xml`
  和 `headset_artwork_keep.xml`。TWS 按需提供盒图。没有可发布素材时制作原创型号图，
  不把厂商缓存或个人授权自动沿用到别的型号。
- 折叠控制中心走 `MiLinkIconCursor`，展开融合中心走
  `MiLinkServiceHook.hookNearbyHeadsetIcons` 的 `ivItem`，详情卡由
  `MiLinkHeadsetDetailExtension` 处理 `device_item`。按地址绑定，缺地址才用唯一名称显示图片。
  刷新电量、滚动复用和双机同连时检查串图、闪回白耳机、裁切和留白。
- 检查 `NativePresentationModel`、`NativeConnectionHint`、`LegacyNativeConnectionHint`
  的连接弹窗、超级岛和电量通知。动态路径要有该型号动画，参考
  `tools/render-sony-hints.mjs` 与 `res/raw/<耳机资源名>_connect.mp4`。
  保留系统动画时序，核验首帧与末帧。静态详情图通过不代表动态入口通过。

## 实现双卡片和媒体切换

1. 参考 `system-module` 下的 `SonyHeadphonesCardAdapter.kt`，检查协议确认后的
   `miLinkCardPresentationId` 和 `MiLinkCardAdapterRegistry`。完整卡
   `HeadSetsDetail` 与仅媒体基础卡 `BluetoothCardView` 分别验证。
   基础卡复用宿主控件并测量高度，空间不足时保住核心控制和「更多设置」。
   HFP 关闭仍需工作，不能强制启用通话。解绑时移除按钮、观察者和回调，恢复宿主布局。
2. 两种卡都要有电量、音量、硬件支持的模式、更多设置、右上角断开键和其左侧的媒体输出键。
   优先保留原生断开，补充断开时核对卡片地址和系统控制器目标。只断开目标耳机，不取消配对。
3. 复用 `MiLinkMediaButton`、`MiLinkMediaShortcut`、`MiLinkMediaVolume`。
   检查所有准入条件。目前快捷切换由 `SonyAdapterRegistry.supportsMediaShortcut` 限定，
   基础卡绑定还会检查 `modelArtwork()`，Sony 卡片的展示声明依赖降噪确认。
   非 Sony 机型应把共享准入改为 Adapter 显式声明，并保留原有 Sony 回归测试。
   无 ANC 的耳机应有独立的有效接入证据，禁止伪造 ANC、套用 Sony ID 或放宽到整家族。
4. 展开列表点非当前耳机的产品图可切媒体，点名称或当前图片进详情。详情卡点耳机箭头切到本卡，
   确认是唯一 A2DP 输出后才显示对勾。只用 `ACTIVE_DEVICE_AUDIO`，不改通话、配对、音量。
   多活动输出、会话失效、原生设备和模块暂停时保留系统行为。切换后刷新音量和空间音频。
5. 系统音效优先使用原生行。参考 `MiLinkSpatialAudio` 在系统支持且行缺失时补沉浸声和关闭。
   只有当前唯一媒体设备可改音效。参考 `MiLinkHeadTracker` 区分追踪器、期望模式和实际模式。
   按设备证据接入头部追踪，避免把手机支持或可见选项当成耳机能力。

## 收尾

执行[实机验收表](references/acceptance.md)中的构建、测试和场景，记录最终安装包对应提交、
系统及 MiLink 版本、复现步骤、回读、未验证项和恢复结果。更新 `docs/compatibility.md`、
对应协议文档、`CHANGELOG.md` 和必要的资源来源说明。不要公开完整 MAC、账号、密钥或原始抓包。

这份 Skill 不自动授权设备操作、推送、PR 或发版。遵守用户指定的目标仓库。
此分支的 `main` 收到新版本可能自动公开签名包，发版前读[签名说明](../../../docs/release-signing.md)。
