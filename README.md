# FCL 一键安装器

给同学用的 **Fold Craft Launcher（FCL，安卓 MC Java 版启动器）一键安装器**。
点一下 → 自动识别手机 ABI → 通过 gh-proxy 从 FCL 官方 GitHub Release 下载安装包 → 校验包名 → 调起系统安装 → 安装完自动打开 FCL。

- 体积只有 ~25 KB，零第三方依赖（纯 Java + 系统 API，没有 AndroidX/Kotlin/OkHttp）
- **支持断点续传**：下载中点「暂停」，之后点主按钮从断点继续（HTTP Range / 206）
- 下载源：`gh-proxy.com` → `github.com/FCL-Team/FoldCraftLauncher`（自动取最新 Release）
- **自检更新**：启动时读本仓库 Release 的 `latest.json`，有新版就在首页显示「发现新版本 vX.Y，点击更新」，下载更新包同样支持断点续传 + sha256 校验
- 最低 Android 8.0（API 26），与 FCL 的要求一致

## 下载

去本仓库的 [Releases](https://github.com/zizong/fclinstaller/releases) 页面下载 `FCL-installer-vX.Y.apk`：

```
直连：      https://github.com/zizong/fclinstaller/releases/download/v1.1/FCL-installer-v1.1.apk
国内加速：  https://gh-proxy.com/https://github.com/zizong/fclinstaller/releases/download/v1.1/FCL-installer-v1.1.apk
```

安装时如果系统提示「未知来源 / Play Protect」，点“更多详情 → 仍然安装”即可（本 App 没上架应用商店，属正常现象）。

## 使用

1. 打开 App，点 **一键下载并安装 FCL**
2. 首次会跳到系统设置让你允许“安装未知应用”，打开开关返回后会自动继续
3. 下载约 160 MB（arm64），下载中可点「暂停」；主按钮会变成「继续下载 FCL（已下载 xx%）」
4. 下载完系统会弹出安装确认，点「安装」
5. 装好后自动拉起 FCL —— 之后 MC 版本、加载器、模组、整合包、Java 运行时都在 FCL 里下

> 长按主按钮 = 清除缓存强制重下；日志区会显示版本、地址、SHA-256、ABI 等信息。

## 工作原理 / 项目结构

```
AndroidManifest.xml                 清单（minSdk 26 / targetSdk 29 / REQUEST_INSTALL_PACKAGES）
res/                                只有一个 316 字节的图标 + 一个字符串
src/com/zongzi/fclinstaller/MainActivity.java   全部逻辑（约 600 行）
build.sh                            构建脚本：aapt → javac → D8 → aapt add → zipalign → apksigner
make_manifest.py                    生成 dist/latest.json（版本 / 大小 / sha256）
.github/workflows/release.yml       打 tag 自动编译 + 发 Release
```

安装不用 `ACTION_VIEW`，而是走 `PackageInstaller` 会话（`STATUS_PENDING_USER_ACTION` → 拉起系统确认页），
因此不需要 FileProvider / storage 权限；未授权时自动跳 `ACTION_MANAGE_UNKNOWN_APP_SOURCES`。

## 本地构建

需要：JDK 17+、`aapt`、`zipalign`、`apksigner`（Ubuntu: `apt install openjdk-17-jdk-headless aapt zipalign apksigner`；Termux 的 proot Ubuntu 同样适用）。`android.jar`(API 26) 和 `r8.jar` 会由脚本自动下载。

```bash
./build.sh
python3 make_manifest.py out/FCL-installer-v1.1.apk "更新说明"
```

## 发版

```bash
# 1. 改 AndroidManifest.xml 里的 versionCode / versionName
# 2. 提交并打 tag 推送（tag 要和 versionName 一致）
git tag v1.2 && git push origin v1.2
```

Actions 会自动编出 APK 并创建 Release，同时在 job summary 里打印直连 + gh-proxy 两条下载链接。

### 签名密钥（重要）

要让同学能直接**覆盖升级**，CI 和本地必须用同一个 keystore：

1. 本地已有 `fcl.keystore`（密码默认 `fcl123456`，别名 `fclinstaller`）
2. 转成 base64：`base64 -w0 fcl.keystore`
3. 在仓库 **Settings → Secrets and variables → Actions** 新建：
   - `KEYSTORE_B64` = 上面那串 base64
   - `KEYSTORE_PASS` = 密钥库密码
4. 不配置也能跑通构建，但会用临时随机签名 → 只能测试用，无法覆盖安装正式版

## 注意事项

- **FCL 版权**：FCL 是 GPL-3.0 开源项目，本仓库只是下载它的官方 Release，不修改、不二次打包、不收费
- **MC 游戏文件**：本 App 不下载任何 Minecraft 本体，版本/模组都由 FCL 从官方渠道下载，账号自己登录
- **下载源**：只信任 `github.com/FCL-Team/FoldCraftLauncher` 的 Release；第三方站点（如 fclstart.cn、fclmc.cn）是被官方点名的仿冒站，别用
- 系统弹安装确认是 Android 的硬性限制，普通应用无法静默安装


## 许可协议

本项目以 **GPL-3.0-or-later** 发布，完整条款见 [LICENSE](LICENSE)。

- 本仓库只是一个「下载并安装 FCL 官方 Release」的安装器，**不包含也不修改 FCL 的任何代码或资源**；FCL 本身同样以 GPL-3.0 发布（[FCL-Team/FoldCraftLauncher](https://github.com/FCL-Team/FoldCraftLauncher)）
- 你可以自由使用、修改、再分发本项目；**再分发（含修改版）时请同样以 GPL 开源并提供源码**
- 通过 Release 分发的 APK 受同一许可证约束，源码即本仓库；GPL 不禁止收费，但收费分发同样必须提供源码与许可证文本
