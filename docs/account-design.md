# VANTA 账号系统（旧实现，已被统一账号服务取代）

> 现在客户端对接的是服务端统一接口，见 docs/account-api.md。本文档保留旧版自研账号服务（vanta-account.jar）的说明，供参考/自行部署使用。

# VANTA 账号系统

单文件、零依赖的账号服务，供桌面端与手机端共用一套账号：登录后「全部设备」显示账号下绑定的设备（含在线状态与中继设备码），而不是只看本机历史。

源码：`tools/account/VantaAccount.java`（JDK 17+，只用 `com.sun.net.httpserver`）
产物：`out/vanta-account.jar`

## 启动

```powershell
java -jar vanta-account.jar --port 9100
java -jar vanta-account.jar --port 9100 --data D:\vanta\account.tsv --secret D:\vanta\account.key --hb-ttl 60
```

| 参数 | 说明 | 默认 |
|---|---|---|
| `--port` | 监听端口 | `9100` |
| `--data` | 账号/设备数据文件（TSV） | `./account.tsv` |
| `--secret` | 令牌签名密钥（32 字节，base64）；不存在会自动生成 | `./account.key` |
| `--hb-ttl` | 心跳超时秒数，超时视为离线 | `60` |

数据文件每行一条记录（TAB 分隔）：

```
U  账号  salt(base64)  pbkdf2摘要(base64)  昵称  创建时间
D  设备ID  设备密钥  所属账号  设备名  创建时间  最后心跳  中继设备码  中继服务器  中继端口  局域网地址  局域网端口
```

口令使用 **PBKDF2WithHmacSHA256（12 万次迭代 + 16 字节随机盐）**，文件里没有明文口令。

## 接口

所有请求与响应都是 JSON；需要登录的接口带 `Authorization: Bearer <token>`。
令牌格式 `<account>.<过期毫秒>.<HMAC-SHA256 签名>`，有效期 30 天。

| 方法 | 路径 | 请求体 | 响应 |
|---|---|---|---|
| POST | `/api/register` | `{account,password,nickname}` | `{token,user:{account,nickname}}` |
| POST | `/api/login` | `{account,password}` | `{token,user:{account,nickname}}` |
| GET | `/api/me` | — | `{account,nickname,devices}` |
| POST | `/api/device/bind` | `{name}` | `{deviceId,deviceSecret}` |
| GET | `/api/device/list` | — | `{devices:[{id,name,online,lastSeen,relayCode,relayHost,relayPort,lanIp,lanPort}]}` |
| POST | `/api/device/unbind` | `{deviceId}` | `{ok}` |
| POST | `/api/device/hb` | `{deviceId,deviceSecret,relayCode,relayHost,relayPort,lanIp,lanPort}` | `{ok}`（被控端心跳） |
| GET | `/api/device/find?deviceId=xxx` | — | `{id,name,online,lastSeen,relayCode,relayHost,relayPort,lanIp,lanPort,createdAt}` |
| GET | `/api/health` | — | `{ok,time,users,devices}` |

约定：

- 账号 3–32 字符，允许字母数字与 `_ - @ .`；密码至少 6 位
- 注册重名 → `409`；登录失败 → `401`（不区分账号不存在与密码错误）
- 设备密钥只用于设备侧心跳校验；控制端查设备时用账号令牌 + 归属校验
- `relayCode` / `relayHost` / `relayPort` / `lanIp` / `lanPort` 都由被控端心跳上报；
  控制端的设备行给了「直连」「中继」两个按钮，点一下就把地址、端口、设备码全部填好，
  **只剩识别码（PIN）要问被控端** —— PIN 是鉴权边界，故意不进账号
- 服务重启后按上次心跳续上在线状态（心跳时间还在 TTL 内就仍算在线）

## 已验证

服务端（PowerShell + Rust 客户端 `examples/acctest.rs`，`out/acct-run` 为运行数据）：

| 用例 | 结果 |
|---|---|
| 注册 / 重复注册 | `200` / `409` |
| 登录 / 错误密码 / 无令牌 | `200` / `401` / `401` |
| 绑定设备 | 9 位设备 ID + 24 位设备密钥 |
| 心跳 + 列表 | `online:true`，中继设备码/中继地址/局域网地址全部带上 |
| 伪造设备密钥心跳 | `401` |
| 重启服务后登录 | 账号仍在（TSV 持久化），TTL 内的设备仍算在线 |
| 心跳 TTL=3 秒 | 4 秒后 `online:false` |
| 数据文件 | 只有 PBKDF2 摘要与盐，无明文口令 |

桌面端（Tauri，用 WebView2 CDP 驱动真实界面跑完整流程）：

| 用例 | 结果 |
|---|---|
| 未登录 → 侧栏「未登录 / 登录」 | 通过 |
| 注册 → 切到已登录卡片，侧栏显示昵称 | 通过 |
| 被控服务启动后绑定本机 | 设备 ID 回显，按钮变「本机已绑定」 |
| 「立即上报在线」 | 中继码显示为 `PIN（在线）` |
| 「全部设备」列出账号设备 | 在线徽标 + 设备码 + 中继码 + 局域网地址 |
| 界面上的「解绑」按钮 | 列表清空，本机设备复位 |
| 退出登录 | 回到登录表单 |
| **端到端：账号 → 局域网直连 → 真画面** | 点「直连」自动填 `10.124.138.143:9200`，补 PIN 后连上：3.5 秒 41 帧、2400×1080、11 fps · 11.6 Mbps |
| **端到端：账号 → 公网中继 → 连上** | 点「中继」自动填 `127.0.0.1:9000 · TESTDEV`，补 PIN 后配对成功：`Fake-Device` 已连接，12 fps · 800 kbps |

安卓端（MuMu 模拟器 + `adb reverse tcp:9100`，实测）：

| 用例 | 结果 |
|---|---|
| 首页账号行 | 未登录 → 显示「登录后设备列表跟着账号走」 |
| 注册并登录 | 账号页切到已登录卡片，昵称/账号/服务正确 |
| 绑定本机 | 设备 ID 回显，列表出现「型号（本机）· 离线」 |
| 启动被控服务后刷新 | 变「在线 · 设备码 · 局域网 10.0.2.15」，HostService 心跳线程在跑 |
| 点设备 | 优先把局域网 IP/端口、其次中继参数填进控制端（PIN 需手填） |

## 打包装进桌面端

桌面端（Tauri 0.3.0 起）把账号服务打进了安装包，用户不用另装 Java：

- 安装目录下 `resources\account\vanta-account.jar` 是服务本体，
  `resources\account\jre\` 是 `jlink` 出来的精简运行时（`java.base,jdk.httpserver`，约 32 MB）
- 应用「设置 → 账号服务（内置）」里点「启动 / 停止」，端口默认 9100
- 数据与日志在 `%APPDATA%\VANTA\account\`（`account.tsv` / `account.key` / `server.log`）
- 关闭应用时会一并停掉账号服务进程
- 打包用 `tools/bundle-account.ps1`（生成 JRE 并复制 jar 到 `pc-tauri/src-tauri/resources/account`），
  之后正常 `tauri build` 即可随资源一起进 NSIS 安装包

独立部署（给一群人共用、或跑在 Linux 服务器上）仍然用裸 jar，见下一节。

## 部署

本机 / 局域网试用直接跑 jar 即可（客户端默认连 `http://127.0.0.1:9100`）。

公网建议：

1. 跑在一台有固定地址的机器上（1 核 256 MB 足够，Java 17+）
2. 前面挂一层 HTTPS 反向代理（Nginx / Caddy），只暴露 443，jar 只监听内网
3. 客户端里把「账号服务地址」填 `https://acct.example.com`（桌面端与安卓端都支持）
4. 定期备份 `--data` 与 `--secret` 两个文件；丢了 secret 只影响已签发令牌（全员重新登录）

```bash
# Linux 上用 systemd 常驻
sudo tee /etc/systemd/system/vanta-account.service >/dev/null <<'EOF'
[Unit]
Description=VANTA account service
After=network.target

[Service]
ExecStart=/usr/bin/java -jar /opt/vanta/vanta-account.jar --port 9100 \
  --data /var/lib/vanta/account.tsv --secret /var/lib/vanta/account.key --hb-ttl 60
Restart=always
DynamicUser=yes
StateDirectory=vanta

[Install]
WantedBy=multi-user.target
EOF
sudo systemctl enable --now vanta-account
```

Windows 上可以用 `nssm` 或任务计划程序把 `java -jar vanta-account.jar ...` 注册成服务。

安卓端连接本机试验的账号服务时，`127.0.0.1` 指向手机自己，需要先做端口映射：

```powershell
adb reverse tcp:9100 tcp:9100
```

## 客户端接入

- 桌面端（Tauri 0.2.0）：侧栏账号块 + 账号页 + 「全部设备」账号设备列表（直连/中继两个按钮）；
  `acct_*` 一组 Tauri 命令，令牌存 `%APPDATA%\VANTA\account.json`
- 桌面端作为被控端：绑定后每 20 秒 `POST /api/device/hb`，上报本机 PIN、局域网地址与监听端口；
  中继服务器来自环境变量 `VANTA_RELAY_HOST` / `VANTA_RELAY_PORT`（也可 `VANTA_RELAY_DEVICE` 指定设备码）
- 安卓端（1.8）：首页账号入口 + 账号页（注册/登录/绑定/设备列表），
  `HostService` 后台线程每 20 秒上报心跳、中继信息与局域网地址
- 连接时的鉴权仍然走原来的 PIN 握手：账号只负责「找到设备 + 填好地址」，不放行任何鉴权
