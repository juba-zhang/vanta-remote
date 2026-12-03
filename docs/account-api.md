# 账号体系（对接统一账号服务）

桌面端（Tauri）已经接上你们的账号服务，服务端地址是常量 `API_BASE`，界面不再提供「自定义服务器地址」。

## 接口对应

| 客户端调用 | 接口 | 说明 |
|---|---|---|
| `api_register` | `POST /api/register {username,password}` | 注册并直接登录，token 落盘 |
| `api_login` | `POST /api/login {username,password}` | 登录，token 落盘 |
| `api_status` | — | 读本地 token（含过期检查）+ 本机上报状态 |
| `api_devices` | `GET /api/devices` | 账号下的设备列表 |
| `api_lookup` | `GET /api/device/lookup?device_id=&code=` | 连接前校验，同账号免 code |
| `api_rename` | `POST /api/device/rename {device_id,name}` | 重命名 |
| `api_delete` | `POST /api/device/delete {device_id}` | 删除设备 |
| 心跳线程 | `POST /api/device/report {device_id,name,os}` | 被控端 25 秒一次，拿 6 位 verify_code |

约定：响应统一 `{"code":0,"msg":"ok",...}`，`code != 0` 直接抛错给界面；鉴权头 `Authorization: Bearer <token>`，token 有效期 7 天（`issued_at + 7 天` 判断，过期自动清空）。

## 本地文件

| 路径 | 内容 |
|---|---|
| `%APPDATA%\VANTA\token.json` | `{token, uid, username, issued_at}` |
| `%APPDATA%\VANTA\device-id.txt` | 机器唯一标识（首次运行生成 24 位十六进制，之后复用） |
| `%APPDATA%\VANTA\settings.json` | 其他设置（端口、中继、快捷键等） |

## 连接流程

1. 主控端在「全部设备」里看到账号设备（名字 / 在线状态 / 设备 ID / 验证码）
2. 点「连接」→ 先调 `lookup`（同账号免 code）；需要验证码时弹窗让用户填 6 位
3. 校验通过 → 用 `device_id` 当**中继设备码**、验证码当 **PIN**，走原有连接流程
   （中继地址取自 设置 → 网络 → 默认中继服务器；没配的话会跳到「开始协助」并填好设备码）

## 被控端

- 点「设为被控」→ 先 `report` 拿 `verify_code` → 用它当被控服务的 PIN 开监听 → 起 25 秒心跳
- 心跳拿到的新 `verify_code` 会同步写进被控服务 PIN，控制端始终用最新的 6 位数字
- 心跳线程在应用启动（若开了「启动时自动开启被控服务」）、手动开启被控、以及退出登录/关闭被控时正确启停

## 服务端地址（自建）

客户端内置两个地址，**局域网优先、ZeroTier 兜底**，首个成功即用并记住（`apiBase` 会显示当前生效地址）：

| 顺序 | 地址 | 场景 |
|---|---|---|
| 1 | `http://192.168.1.1:9100` | 手机/电脑在路由器局域网内 |
| 2 | `http://10.133.122.188:9100` | 不在局域网时走 ZeroTier（网络 `cf719fd5405d23a3`） |

```rust
// pc-tauri/src-tauri/src/api.rs
pub const API_BASES: [&str; 2] = [
    "http://192.168.1.1:9100",
    "http://10.133.122.188:9100",
];
```
```java
// src/com/vanta/remote/net/AccountClient.java（1.10 / Flutter 2.0.1 共用）
public static final String[] API_BASES = {
        "http://192.168.1.1:9100",
        "http://10.133.122.188:9100"
};
```

只有「连不上/超时」才切下一个；业务错误（`code != 0`）直接返回，不会把"密码错误"当成网络问题重试。

## 测试账号（统一用这个）

2026-12-03 清空服务端全部历史账号后重建，**库里只有这一个账号**，之后所有端联调都用它：

| 项 | 值 |
|---|---|
| 用户名 | `测试账号` |
| 密码 | `123456` |
| uid | `e65558e4968b59fa4b` |
| 服务端 | `http://192.168.1.1:9100` |

账号名支持中文，长度 1–32 个字符（`server/src/account.go` 的 `validName` 用 `unicode.IsLetter/IsDigit` 判断，允许中英文、数字、`_ - @ .`）。

重建方式（路由器上执行）：

```sh
/etc/init.d/vanta stop
printf '{"users":{},"devices":{}}' > /etc/vanta/account.json && chmod 600 /etc/vanta/account.json
/etc/init.d/vanta start
```

然后注册：

```sh
curl -X POST http://192.168.1.1:9100/api/register \
  -H "Content-Type: application/json" \
  -d '{"username":"测试账号","password":"123456"}'
```

### 服务端

自建服务端源码在 `server/`（Go，账号后台 + FYR1 中继合并为一个二进制），部署到 OpenWrt 路由器的说明见 `server/README.md`。
中继端口 9000（TLS 1.2，自签证书，客户端 TOFU 记指纹），证书指纹：

```
EB:C4:62:EF:EA:91:CD:68:7D:0F:3D:7C:5F:C8:38:82:17:89:47:5A:63:D0:EB:99:50:84:CA:EF:1A:9A:85:77
```

### 其他约定（自建服务端）

- `uid` 在 `user.uid`，是 18 位十六进制字符串（不是数字），客户端按字符串解析并展示
- `verify_code` 6 位、不随心跳变化；`online` = 90 秒内有心跳
- 设备上报 `heartbeat` 返回 25（客户端按 ≤25 秒截断）
