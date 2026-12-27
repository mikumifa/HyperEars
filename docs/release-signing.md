# 发布签名与产物验证

## 个人维护版

[mikumifa/HyperEars Releases](https://github.com/mikumifa/HyperEars/releases) 使用个人签名。
同签名且版本号允许时可以覆盖安装。上游公开签名与个人签名不同，切换签名通常需要卸载，
会清除本地设置。自 `4.1.0+pro5.13` 起，个人版的应用内更新检查使用本仓库的 Releases。

`4.1.0+pro5.15` 是更名过渡版本。它同时识别 `+pro5.N` 和 `+personal.N`，先比较基础版本，
再按数字比较同一序列的修订号。下一版计划使用 `4.1.0+personal.16`。Android 的
`versionCode` 继续递增。仍在使用 `pro5.13` 或 `pro5.14` 的用户若错过过渡版，
可从本仓库 Releases 手动下载同签名新版并覆盖安装一次。

下载同一版本的 APK 和 `.sha256` 后，在下载目录执行以下命令，文件名按实际版本替换。

```powershell
Get-FileHash .\HyperEars-v4.1.0-sony.8.apk -Algorithm SHA256
Get-Content .\HyperEars-v4.1.0-sony.8.apk.sha256
apksigner verify --print-certs .\HyperEars-v4.1.0-sony.8.apk
```

前两条输出的文件摘要应一致。最后一条输出的签名证书 SHA-256 应为：

```text
9ae02ceada938c275a85bf0570156ba4e82ed48b2422346aba9d3a0ed2555cc5
```

## 如何自动发包

1. 在 `system-module/build.gradle.kts` 递增 `versionCode`，设置新的 `versionName`，
   例如 `4.1.0+sony.9`。在 `CHANGELOG.md` 写同名的二级标题和本版更新内容。
2. 将这些变更一起推到个人仓库 `main`。首次使用该版本时，
   [Release](https://github.com/mikumifa/HyperEars/actions/workflows/release.yml)
   自动测试、Lint、编译，再单独签名和验证证书。只在发布任务授予仓库内容写权限。
3. 发布任务使用本次提交创建 `v<versionName>` 标签、Release、APK 和校验文件。
   标签保留 `+`，文件名用 `-` 替换。已发布的版本自动跳过，不覆盖旧文件。
   若已有同名标签指向不同提交，先核实冲突，不移动旧标签。

仅需要签名测试包时，在 Actions 选择 `Signed build` 的 `main` 分支，或手动运行
`Release` 并勾选 `artifact_only`。下载 `signed-<运行编号>`，保留 14 天。
构建中间包 `unsigned-<运行编号>` 仅保留 1 天，不能用于升级。发布失败时先看失败步骤，
确认未发布且没有残留草稿，再重试失败任务或从 `main` 手动运行 `Release`。

签名任务使用 GitHub 环境 `personal-release`，只允许 `main` 分支部署。
其中 `RELEASE_KEYSTORE_BASE64` 存放单密钥签名库的 Base64，`RELEASE_KEYSTORE_PASSWORD`
供签名库和密钥共用。两者都作为环境 Secrets 保存，不写进工作区或日志。
签名任务不检出仓库、不执行 Gradle。修改发布工作流前要审查签名步骤和环境权限。

## 上游官方发布证书

从首个公开版本 `v0.10.2` 开始，GitHub Release APK 使用固定的 HyperEars Release 证书：

```text
Subject: CN=HyperEars Release, OU=Open Source, O=silverpoetry, C=CN
SHA-256: 3C:ED:7C:0E:E4:D3:0F:2B:12:5C:06:CE:51:C2:75:B7:96:39:B4:AB:99:5C:4F:0F:E3:B1:68:84:7C:35:0A:AD
```

安装后可以用 Android SDK `apksigner` 检查下载文件：

```powershell
apksigner verify --verbose --print-certs .\HyperEars-vX.Y.Z.apk
```

输出的 `Signer #1 certificate SHA-256 digest` 必须等于：

```text
3ced7c0ee4d30f2b125c06ce51c275b79639b4ab995c4f0fe3b168847c350aad
```

同时使用 Release 附带的 `.sha256` 文件验证 APK 内容完整性。证书摘要确认发布身份，文件
摘要确认下载内容；两者作用不同。

早期本地测试包使用开发证书，与上述公开证书不兼容；迁移方法见
[安装指南](installation.md#5-从开发测试包迁移)。
