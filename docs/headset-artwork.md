# 耳机展示资源

从 3.0.0 起，原生提示为所有注册 Adapter 提供通用资源。资源声明属于 Adapter 的静态展示信息，
不参与品牌识别、协议确认、系统归属或私有能力开放。

## 默认资源与继承

| Adapter 形态 | 耳机资源 | 盒资源 |
| --- | --- | --- |
| `TWS` | `headset_generic_earbuds` | `headset_generic_case` |
| `HEADPHONES` | `headset_generic_headphones` | 无 |

`EarbudAdapter.artwork` 按 `formFactor` 返回默认值，具体型号可以继承家族声明，也可以单独覆盖。
本分支的 INZONE H9 II 和 WH-1000XM6 使用[专用产品图](../THIRD_PARTY_NOTICES.md#sony-product-images)，
华为 FreeClip 2 使用本项目原创的蓝色耳夹及充电盒插画，按项目许可证分发。
[华为产品页](https://consumer.huawei.com/cn/headphones/freeclip2/)仅供外形参考。
在项目根目录安装 `@resvg/resvg-js` 并将 FFmpeg 放入 PATH 后，可运行
`node tools/render-freeclip-hints.cjs` 生成透明 PNG 和三段 132 × 132、60 fps 的无声视频。
其他型号仍使用上述默认映射。`HeadsetArtworkTest` 遍历完整
`EarbudAdapterRegistry.adapters` 验证覆盖。型号目录仍以[兼容性表](compatibility.md)为准；
不在 UI 后端复制品牌／型号列表。

声明进入 `AdapterSnapshot`，随现有设备状态跨进程传输。厂商 App 退避后的标准投影保留
展示资源。图片变化不能使未确认的降噪、电量或佩戴能力变为可用。

## FreeClip 2 本地配色

公开 APK 保留原有插画。设备所有者可以使用自己有权使用的智慧音频配色包在本地构建
[Android 资源叠加包](https://source.android.com/docs/core/runtime/rros)。
仅开放 FreeClip 2 的耳机、盒和三段连接视频。叠加包不包含代码、组件或权限，启用后对该用户的
全部 FreeClip 2 使用同一套配色。模块不读取智慧音频私有目录，不按蓝牙地址猜测颜色。

构建环境需要 JDK 17、Android SDK 37.2、Build Tools、FFmpeg、unzip 和本地 Android 调试证书。
将 Build Tools 加入 PATH，设置 ANDROID_HOME。在 Mac 或 Linux 上执行以下命令，
其中输入是本人的 000167 系列资源包。请勿上传输入、输出或其中的素材。

```bash
tools/build-freeclip-overlay.sh /path/to/000167_02.zip /tmp/local.apk
adb install --no-incremental -r /tmp/local.apk
adb shell cmd overlay enable --user 0 dev.hyperears.freeclip2.art
```

脚本将 640 像素的左右耳查找图并排放入透明画布，用开盒整机图表示充电盒，并使用独立耳机图
生成 132 × 132 的双耳、左耳和右耳视频。其他配色需要相同文件名与构图。切换时用同一调试证书
重新生成并覆盖安装。用 `adb shell cmd overlay disable --user 0 dev.hyperears.freeclip2.art`
恢复默认图。每次切换后先打开 HyperEars，再重载使用该模块的蓝牙及 MiLink 进程以清除图片缓存。

## 新型号专用图片

1. 将有权使用的透明 PNG 放入 `system-module/src/main/res/drawable-nodpi/`，
   文件名使用 `headset_<品牌>_<型号>_<部件>.png`。
2. 在对应 Adapter 覆盖声明，保持协议层不依赖 Android `Drawable`、Context 或 `R`：

   ```kotlin
   override val artwork = HeadsetArtwork(
       headset = HeadsetArtworkId("headset_example_model_earbuds"),
       chargingCase = HeadsetArtworkId("headset_example_model_case"),
   )
   ```

3. 家族默认资源可由具体型号继承。若只修改一个部件，用父级 `artwork.copy(...)`。
4. 同步记录图片来源、授权、作者及必要署名；第三方协议代码的许可不会自动覆盖产品图片。
5. 验证浅色／深色背景、TWS／整机布局、缺少盒电量，以及混淆和资源压缩后的包。

资源 ID 只允许 `headset_` 前缀和小写字母、数字、下划线。禁止文件路径、URL 和外部包资源。
加载失败时逐项回退到当前设备形态的默认图，不影响协议会话。

## Android 加载边界

MiLink 的 UI 进程在控制中心读取设备列表时为当前会话提供专用图片。优先按蓝牙地址匹配，
缺少可用地址时才尝试唯一的设备名称。仅对精确匹配且声明专用图片的型号返回模块资源，
不改写 MiLink 数据库，不需要给 SystemUI 增加作用域。详情卡在 `device_item` 图像控件上叠加
产品图，保留宿主更新的原始图像，解绑时撤下图层。展开的融合设备中心单独绑定卡片，在绑定完成后
按 `nearby_` 标签中的设备地址替换 `ivItem`，保留电量和音频路由图标。

`NativeArtworkLoader` 只从 HyperEars 已安装包加载资源，按需采样到最长边不超过 640 px，
使用有内存上限的缓存，并为每个 View 创建独立 Drawable，避免共享 bounds 或状态。
接受的源图尺寸为 1–4096 px。可选的 `_framed.xml` 用四周边距调整产品主体大小和位置，
两款 Sony 的原图均保留透明边界，实际显示时将主体居中放大 50%。
`headset_artwork_keep.xml` 保留通过名字解析的资源，
因此贡献者不需要另外添加 R8 名称映射或资源注册表。

AirPods 原生 Controller 的资源初始化入口使用这些图片。该窗口跳过 Apple 云图片下载，
继续使用原生布局、电量图标、文字、动画和关闭逻辑；不扫描 View 树，不替换系统资源文件，
不把资源名写成设备型号 ID。通知小图标继续使用宿主原有资源。

两款 Sony 头戴耳机在原生单电量连接提示中使用 `res/raw/<耳机资源名>_connect.mp4`。
模块只在本次连接提示调用期间提供模块资源 URI，找不到视频时沿用宿主动画。
在项目根目录运行 `node tools/render-sony-hints.mjs` 可用 FFmpeg 和两张 PNG 重新生成
132 × 132、60 fps 的无声 H.264 动画，常规构建无需安装 FFmpeg。

本模块窗口在原生电量绘制完成后，可按已知盒电量显示既有的充电盒区域。
这项扩展只改变经过资源与类型校验的区域可见性，不修改充电状态、原生文字或图标，
也不影响真实 Apple 窗口。整机与组件电量切换时复用同一个窗口及原生单电量、双耳区域，
未知盒电量隐藏。完整布局契约不可用时不开放此弹窗；已显示窗口遇到失配时关闭该窗口。

## 通用资源来源

三个通用 PNG 于 2026-10-26 使用内置 imagegen 生成，作为本项目通用展示素材，
没有使用厂商图片作为输入，随本项目许可证分发。

共同提示词：透明背景、无品牌无文字、居中完整展示、哑光珍珠灰材质、柔和银色高光、
适用于深浅背景的小尺寸原生耳机电量窗口；简洁的三维工业产品插图，不复制具体商业产品。
三个主体分别为：一对短柄入耳式耳机、一副椭圆耳罩头戴耳机、一个闭合的横向圆角充电盒。

原图保留完整透明通道，项目内资源没有使用厂商商标或产品标识。
逐图原始提示词与生成方式保存在[资源生成记录](headset-artwork-prompts.json)。
