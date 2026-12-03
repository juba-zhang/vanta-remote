# VANTA 自建服务端

对 `juba-zhang/vanta-remote` 原有服务端的重写：把 **账号后台**（原 `tools/account/VantaAccount.java`）和 **FYR1 中继**（原 `tools/relay/VantaRelay.java`）合并成一个 Go 二进制，纯标准库、无第三方依赖、可静态交叉编译，已在 Cudy TR3000（OpenWrt 24.10 / aarch64）上运行。

## 目录

```
vanta-server/
├── src/                 服务端源码（Go，5 个文件）
│   ├── main.go          启动、flag、双监听
│   ├── account.go       账号 API 处理器（8 个接口）
│   ├── relay.go         FYR1 中继 + 自签 TLS + 指纹
│   ├── store.go         JSON 持久化 / PBKDF2 / HMAC token
│   └── go.mod
├── deploy/              路由器部署
│   ├── install.sh       一键安装（传二进制 + 写 init/config + 启动）
│   ├── vanta.init       procd 启动脚本 → /etc/init.d/vanta
│   ├── vanta.config     UCI 配置 → /etc/config/vanta
│   └── finalize.sh      重启验证 + 清空测试账号
├── test/relaytest/      中继测试客户端（host+ctrl 握手 + 双向回显）
├── bin/                 预编译产物（Windows 调试 / arm64 路由器）
├── build.ps1            一键编译两个平台
└── test-api.ps1         账号接口回归脚本
```

## 编译

```powershell
.\build.ps1              # 输出 bin\vanta-server.exe 和 bin\vanta-server-arm64
```

脚本内部固定使用 `D:\1ruanjian\go\bin`、缓存与 GOPATH 在 D 盘；换机器改这几行即可。手工编译：

```powershell
$env:PATH="D:\1ruanjian\go\bin;"+$env:PATH
$env:GOCACHE="D:\1ruanjian\go-cache"; $env:GOPATH="D:\1ruanjian\gopath"
cd src
go build -trimpath -ldflags "-s -w" -o ../bin/vanta-server.exe .
$env:CGO_ENABLED="0"; $env:GOOS="linux"; $env:GOARCH="arm64"
go build -trimpath -ldflags "-s -w" -o ../bin/vanta-server-arm64 .
```

## 部署到 OpenWrt

路由器闪存要 ≥6MB 可用空间（arm64 二进制 5.9MB）。

```sh
# 1. 传二进制（路由器无 base64/sftp，走 HTTP 最省事）
#    PC 上：python -m http.server 8899 --directory bin
cd /tmp && wget -O vanta-server http://<PC局域网IP>:8899/vanta-server-arm64
mv /tmp/vanta-server /usr/bin/vanta-server && chmod 755 /usr/bin/vanta-server

# 2. 写启动脚本与配置（内容见 deploy/）
#    /etc/init.d/vanta  ← deploy/vanta.init     chmod 755
#    /etc/config/vanta  ← deploy/vanta.config

# 3. 启动
mkdir -p /etc/vanta
/etc/init.d/vanta enable
/etc/init.d/vanta start
```

首次启动会在 `/etc/vanta/` 生成 `token.key`、`relay.crt`、`relay.key`，并在日志打印证书指纹（`logread | grep SHA-256`）。

## 配置项（/etc/config/vanta）

| 选项 | 默认 | 说明 |
|---|---|---|
| enabled | 1 | 总开关 |
| api_port | 9100 | 账号服务端口 |
| relay_port | 9000 | 中继端口 |
| relay_tls | 1 | 中继是否 TLS（客户端 relayTls=true 时必须为 1） |
| relay_otp | 0 | 一次性设备码：配对成功即作废。设为 0 时可重复配对，客户端设备列表才能随时一键直连 |
| relay_list | 0 | 允许 `FYR1 list` 查询在线设备码（一般不用开） |

改完 `uci commit vanta && /etc/init.d/vanta restart`。

## 命令行参数

`-data`（默认 `/etc/vanta`）、`-api`、`-relay`、`-relay-tls`、`-relay-list`、`-relay-otp`、`-host-ttl`、`-used-ttl`、`-max-hosts`、`-max-fail`。

## 账号 API

统一信封 `{"code":0,"msg":"ok",...}`，`code` 非 0 即失败；需鉴权的接口带 `Authorization: Bearer <token>`，token 有效期 7 天。

| 方法 | 路径 | 鉴权 | 请求 | 返回 |
|---|---|---|---|---|
| GET | /api/health | 否 | - | `ok/users/devices/time` |
| POST | /api/register | 否 | `username`(或 `account`), `password` | `token`, `user{uid,username,name}` |
| POST | /api/login | 否 | 同上 | 同上 |
| POST | /api/device/report | 是 | `device_id`(空=新建), `name`, `os` | `device_id`, `verify_code`, `heartbeat:25` |
| GET | /api/devices | 是 | - | `devices[]{device_id,name,os,verify_code,online,last_seen}` |
| GET | /api/device/lookup | 是 | `device_id`, `code`(跨账号必填) | `device_id,name,online,verify_code` |
| POST | /api/device/rename | 是 | `device_id`, `name` | - |
| POST | /api/device/delete | 是 | `device_id` | - |

规则：账号 3–32 位 `[A-Za-z0-9_-@.]`；密码 ≥6 位；`online` = 90 秒内有心跳；`verify_code` 首次生成后保持稳定（避免每次心跳跳码）。

跨账号连接：控制端先 `lookup`，带对方 `verify_code` 通过后即可连接。

## FYR1 中继协议

一行一条命令，之后裸字节双向转发。

```
客户端 → 中继   FYR1 host <设备码> <PIN> <客户端名>     # 被控端登记
客户端 → 中继   FYR1 ctrl <设备码> <PIN> <客户端名>     # 控制端接入
客户端 → 中继   FYR1 list - - <客户端名>                # 查询在线设备码（需 relay_list=1）
中继 → 被控端   OK
中继 → 双方     PAIRED <对端地址>
中继 → 客户端   ERR <code> <说明>
```

规则：设备码 4–32 位；PIN 必填；一次性设备码配对即作废（保留 3600s 不可复用）；同设备码新连接踢掉旧连接；同一被控端同时只允许一个控制端；PIN 连错 10 次下线；登记 1800s 无人接入超时。TLS 固定 TLSv1.2（TLS1.3 的 post-handshake 票证会干扰静默读写），自签证书 + SHA-256 指纹 TOFU。

## 测试

```powershell
# 账号接口全回归（默认打 192.168.1.1:9100）
.\test-api.ps1
.\test-api.ps1 -Base http://10.133.122.188:9100

# 中继握手与双向转发
cd test\relaytest
go run . 192.168.1.1:9000     # 期望 RESULT: PASS
```

## 运维

```sh
/etc/init.d/vanta restart
logread -f | grep vanta
netstat -lntp | grep -E ':9100|:9000'
```

数据都在 `/etc/vanta/`：`account.json`（账号+设备，原子写）、`token.key`、`relay.crt`/`relay.key`。删掉 `account.json` 重启即清空所有账号（证书和密钥保留）。

### 备份（只在 PC 上，路由器不留备份）

路由器上**不保留任何 `.bak`**，全部备份放 `D:\deepseek\服务器-备份\<日期>\`，每个日期文件夹里有 `说明.md` 逐个文件解释用途。

```powershell
# 动服务端之前先抓一份（密码走环境变量或交互输入）
$env:VANTA_ROUTER_PASS = '***'
.\tools\backup-server.ps1 -Note 清空前
.\tools\backup-server.ps1 -Note 部署后 -Config -Keys
```

## 当前部署

- 账号 API：`http://192.168.1.1:9100`（局域网）/ `http://10.133.122.188:9100`（ZeroTier）
- 中继：`192.168.1.1:9000` / `10.133.122.188:9000`，TLS1.2
- 证书指纹：`EB:C4:62:EF:EA:91:CD:68:7D:0F:3D:7C:5F:C8:38:82:17:89:47:5A:63:D0:EB:99:50:84:CA:EF:1A:9A:85:77`

## 已知限制

- 账号 API 是明文 HTTP（原客户端常量写死的是 https），要么在路由器前面加 TLS 反代，要么改客户端接受 http。
- 客户端换服务器需要改源码常量 `API_BASE`（`pc-tauri/src-tauri/src/api.rs`、`pc/src/com/vanta/pc/AccountApi.java`、`src/com/vanta/remote/net/AccountClient.java` 三处）后重编译，界面不提供入口。
- 公网接入依赖 ZeroTier/同网段；4G CGNAT 下没有可用的裸 TCP 入站。
