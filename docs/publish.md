# 一条命令发版

`tools/publish.ps1` 把「构建 → 归档 → 提交 → 打 tag → 推送 → 建 Release → 上传资产」串成一条命令，
每一端各自从自己的版本号文件读版本，互不影响。

> 当前维护的是两端：`tauri`（桌面）与 `flutter`（安卓）。`android`（Java 轻量版）与 `pc`（Java / Win7 版）
> **已停止维护**，默认的 `all` 不再包含它们；确实要补发存档版本时显式 `-Target android` / `-Target pc`。

## 用法

```powershell
# 发两端（桌面 Tauri + 安卓 Flutter）
.\tools\publish.ps1

# 只发某端
.\tools\publish.ps1 -Target tauri
.\tools\publish.ps1 -Target flutter

# 已停止维护的 Java 版本（仅补发存档）
.\tools\publish.ps1 -Target android
.\tools\publish.ps1 -Target pc

# 不重新构建，用现有产物补发（改错了 release 说明、或补传资产时用）
.\tools\publish.ps1 -Target tauri -NoBuild

# 自动把工作区改动提交掉再发
.\tools\publish.ps1 -Commit

# 只打印计划，不构建、不推送、不建 release
.\tools\publish.ps1 -DryRun

# 手写发版说明
.\tools\publish.ps1 -NotesFile .\notes\0.9.0.md

# 不备份源码 / UI 代码（默认每次发版都会分别备份到 VANTA-源码、VANTA-UI）
.\tools\publish.ps1 -NoBackup
.\tools\publish.ps1 -NoUiBackup
```

在 `pc-tauri` 目录里也可以直接 `npm run publish`（等价于 `-Target tauri`）。

## 版本号与 tag

| 端 | 版本号来源 | tag | 产物 → 归档目录 | 状态 |
|---|---|---|---|---|
| `tauri` | `pc-tauri/src-tauri/tauri.conf.json` → `version` | `tauri-v<ver>` | `VANTA-Tauri-<ver>-Setup.exe` → `Windows-Tauri\` | 维护中 |
| `flutter` | `flutter_app/android/app/build.gradle` → `versionName` | `android-v<ver>` | `vanta-flutter-v<ver>.apk` → `安卓-Flutter\` | 维护中 |
| `android` | `AndroidManifest.xml` → `android:versionName` | `android-v<ver>` | `vanta-v<ver>.apk` → `安卓-Java\` | 已停止维护 |
| `pc` | `pc/src/com/vanta/pc/VantaPc.java` → `VERSION` | `pc-v<ver>` | `VANTA-PC-<ver>-win7-{full,lite}.zip` → `Windows 7\` | 已停止维护 |

归档根目录默认 `D:\deepseek\VANTA\VANTA-安装包`，可用 `$env:VANTA_INSTALLERS_DIR` 覆盖；
工具链根目录默认 `D:\1ruanjian\vanta-dev`，可用 `$env:VANTA_DEV_ROOT` 覆盖。

## 每一步做了什么

1. **构建**（`-NoBuild` 可跳过）
   - tauri：先杀掉 `vanta-desktop*` 进程（否则 exe 被占用无法覆盖），设好 `RUSTUP_HOME`/`CARGO_HOME`/`LIBCLANG_PATH`，0.12.0 起先 `npm --prefix ui-src run build` 把 React 前端构建到 `ui/`，再跑 `npx @tauri-apps/cli@^2 build`，日志 `out/tauri-build-publish.log`。
   - flutter：`FLUTTER_ROOT=D:\1ruanjian\vanta-dev\flutter324`、`JAVA_HOME=...\jdk17\jdk-17.0.2`、`GRADLE_USER_HOME=...\gradle-home`、`PUB_CACHE=...\pub-cache`，跑 `flutter build apk --release`，日志 `out/flutter-build-publish.log`。
   - android：`build.ps1`（`JAVA_HOME=D:\1ruanjian\jdk-25`），日志 `out/android-build-publish.log`。
   - pc：`tools/pc-installer/build-installer.ps1`，日志 `out/pc-build-publish.log`。
2. **归档**：复制到安装包目录并做 SHA-256 对比；同名不同内容时自动加 `-<hash前12位>` 后缀，不覆盖历史构建。
3. **提交**（可选）：`-Commit` 时 `git add -A` 并提交 `release: <tag1>, <tag2>`；不加则要求工作区干净，否则直接报错退出。
4. **打 tag**：`git tag -a <tag>`，已存在就复用。
5. **备份源码与 UI**：`backup-source.ps1` 按被发的那几端写入 `D:\deepseek\VANTA\VANTA-源码\<客户端>\<版本>\`（目录内附 `版本信息.txt`）；紧接着 `backup-ui.ps1` 把同一版本只含界面的代码写入 `D:\deepseek\VANTA\VANTA-UI\<客户端>\<版本>\`（目录内附 `README.txt`，根目录 `清单.md` 自动重算）。两者都已存在则跳过，分别可用 `-NoBackup` / `-NoUiBackup` 关掉。
6. **推送**：`main` + 每个 tag，走 `ssh://git@ssh.github.com:443/...`，用一次性 deploy key（见下）。
7. **Release**：按 tag 查，存在就复用，否则创建；说明默认由「上一个同前缀 tag → HEAD」的提交标题生成。
8. **上传资产**：`uploads.github.com`，同名同大小跳过，同名不同大小先删后传。

## 令牌与网络

- 令牌优先 `$env:VANTA_GH_TOKEN`，否则 `git credential fill` 读凭据管理器里存过的 GitHub token（classic PAT）。
- 本机实测：`git push` 走 https 会 `SEC_E_MESSAGE_ALTERED` / `Recv failure: Connection was reset`；
  `Invoke-RestMethod` 走 schannel 会「基础连接已经关闭」。所以：
  - REST 一律 `curl.exe`（OpenSSL），JSON 请求体必须**UTF-8 无 BOM**写文件后 `--data-binary @file`，
    否则 GitHub 返回 `400 Problems parsing JSON`；响应也用 `[System.IO.File]::ReadAllText(..., UTF8)` 读，
    直接用 PowerShell 管道读会按 GBK 解码成乱码。
  - git 传输一律 SSH over 443 + 临时 deploy key：`ssh-keygen` → `POST /repos/{owner}/{repo}/keys` → 推送 → `DELETE .../keys/{id}` → 删本地私钥（`try/finally` 保证清理）。

## 排错

| 现象 | 原因 / 处理 |
|---|---|
| `400 Problems parsing JSON` | 请求体文件带了 BOM。用 `Write-Utf8NoBom`（脚本内已有）写文件 |
| 中文显示成 `妗岄潰绔?` | 只是 PowerShell 控制台按 GBK 解码，文件本身没坏；用 `node -e "JSON.parse(fs.readFileSync(p,'utf8'))"` 核对 |
| `git push` 超时 / reset | 脚本会重试 3 次；仍失败看 `ssh.github.com:443` 是否可达，或稍后重跑（tag/release 都不会重复创建） |
| 脚本报「字符串缺少终止符」 | 新写的 `.ps1` 丢了 UTF-8 BOM，PowerShell 5.1 按 GBK 解析。跑 `tools/check-ps1-bom.ps1` 检查，或手动补 `EF BB BF` |
| `cargo build` 报 `failed to remove ... vanta-desktop.exe` | 有实例在跑，脚本已自动杀，手工时注意 `vanta-desktop-<ver>` 是另一个进程名 |
| 汇编脚本卡死 | Gradle 里不要用 `ProcessBuilder(...).inheritIO()` 调 PowerShell（daemon 没有控制台会永久阻塞），用纯 Groovy |

## 相关文件

- `tools/publish.ps1` — 一键发版主流程
- `tools/backup-source.ps1` — 源码备份（发版第 5 步调用，也可单独跑）
- `tools/backup-ui.ps1` — UI 代码备份（发版第 5 步调用；`-History` 按 tag 补齐历史版本）
- `tools/lib/github.ps1` — 令牌、REST（curl）、release/资产、推送（deploy key）
- `tools/release.ps1` — 只建 release / 补传资产
- `tools/archive-*.ps1` — 各端单独归档（构建脚本里也会调用）
- `tools/check-ps1-bom.ps1` — 检查所有 ps1 的 BOM 与语法

## 发版后自动安装桌面端到本机（0.12.3 后）

`tools/publish.ps1` 在 Release 上传完成、打印「发版完成」之前新增一步「安装桌面端到本机」：从 HKCU 卸载列表找 `DisplayName -eq 'VANTA'` 的 `InstallLocation`（当前是 `D:\1ruanjian\VANTA`），停掉 `vanta-desktop*` 进程，然后静默执行 `Setup.exe /S /D=<目录>`（NSIS 的 `/D=` 必须是最后一个参数、路径不引号）。找不到安装记录或安装包时跳过并打印原因，不报错；加 `-NoLocalInstall` 可跳过。已验证：对已安装的 0.12.3 静默重装 exit 0，注册表版本仍为 0.12.3。

