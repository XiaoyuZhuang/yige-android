# 一格 · Yige

一格是一款原生 Android 时间记录应用。按钟表刻度把一天分成小格，时间到了点一下，记下刚过去的这段时间。

[下载最新版 APK](https://github.com/XiaoyuZhuang/yige-android/releases/latest) · [查看界面稿](docs/yige-preview.html)

![一格的首页、记录统计和设置界面稿](docs/yige-preview.png)

## 功能

- **一格一段时间**。默认每 15 分钟一格。初始标签是「好」「坏」「未记录」，格子内会显示已选标签的名称。相邻的同标签绿格以圆角轮廓连成一片，仍可逐格标记。首页时间轴标出当前小时，顶部显示下次提醒的倒计时。
- **自定义标签**。点首页色块或打开「设置 → 记录标签」可编辑名称、颜色和顺序。点首页「＋」即可添加。已结束的格子按列表顺序切换，最后回到「未记录」。
- **按钟表刻度提醒**。例如 10:35 开启 15 分钟提醒，下一次是 10:45。记录间隔可选 5、10、15、20、30 或 60 分钟。
- **漏标后追提醒**。默认每 1 分钟再提醒，间隔可按秒调整。标记待记录的格子后，当轮追提醒停止。通知栏显示距下一次提醒的实时倒计时。
- **提醒时段**。总开关开启后默认全天提醒。打开定时提醒可设置每天的开始和结束时间，预设为 08:00 至次日 00:00。
- **震动反馈**。翻日、切换标签、确认设置和标记格子都有反馈。绿色、红色和清空采用不同的触感，追提醒也有独立的震动节奏。可以在设置里统一关闭。
- **按日统计与显示**。首页和统计页都可前后翻日、按日期跳转或回到今天。统计页按标签显示所选日期已结束的时间格，各标签占比以已记录格数为分母。支持中文、英文、日间、夜间和跟随系统。

## 安装和更新

1. 在 [Release](https://github.com/XiaoyuZhuang/yige-android/releases/latest) 下载 APK。最低支持 Android 8.0。
2. 打开 APK 安装。如果系统提示，允许当前浏览器或文件管理器安装应用。
3. 需要提醒时，在一格的设置页打开总开关，按提示允许通知和准点提醒。
4. 在「设置 → 更新」可以手动检查。该行会显示进度和结果，失败时会提示原因。发现新版本后，点「确定」打开 GitHub，点「否」返回应用。自动检查可设为每天或每两天首次打开时运行，超时或失败会静默结束，当轮不重试。

同一签名的较新版本可以覆盖安装，保留已有记录和设置。

## 数据

记录与设置保存在手机本地。应用联网用于读取这个仓库的公开 Release 版本信息。应用无需账号，也没有广告或统计 SDK。

## 从源码构建

使用原生 Java 和 Android SDK。构建需要 Windows PowerShell、JDK 17、Android SDK Platform 35 和 Build Tools 35.0.0。设置 `JAVA_HOME` 和 `ANDROID_HOME` 后，在仓库目录执行下面的命令。

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

APK 输出到 `build/`。脚本会在项目目录生成本地 `.local-signing.p12` 并用于后续构建。请在本机妥善保管该文件，覆盖安装已有版本时需要与原 APK 使用同一签名。

## 自动发布

发布前在 [仓库的 Actions Secrets](https://github.com/XiaoyuZhuang/yige-android/settings/secrets/actions) 添加两个 Repository secrets。

| Secret | 内容 |
| --- | --- |
| `YIGE_KEYSTORE_BASE64` | 原发布签名 `.local-signing.p12` 的 Base64 文本 |
| `YIGE_KEYSTORE_PASSWORD` | 该签名文件的密码 |

在签名文件所在目录中，可以用 PowerShell 把 Base64 复制到剪贴板，再粘贴到对应的 Secret。

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path -LiteralPath '.local-signing.p12').Path)) | Set-Clipboard
```

发布新版时更新 `version.properties` 中的 `versionName`，并递增 `versionCode`。把版本文件提交到 `main` 时，[Release APK 工作流](https://github.com/XiaoyuZhuang/yige-android/actions/workflows/release.yml) 会用原签名编译 APK、创建版本标签并发布 Release。也可以在工作流页面选 `main` 手动运行，或推送与版本文件一致的 `vX.Y.Z` 标签触发发布。

工作流会校验 APK 的签名证书与上一版一致。签名文件和密码存放在 Secrets，发布使用该次运行自带的 `GITHUB_TOKEN`。
