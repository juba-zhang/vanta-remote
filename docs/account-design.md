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
D  设备ID  设备密钥  所属账号  设备名  创建时间  最后心跳  中继设备码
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
| GET | `/api/device/list` | — | `{devices:[{id,name,online,lastSeen,relayCode}]}` |
| POST | `/api/device/unbind` | `{deviceId}` | `{ok}` |
| POST | `/api/device/hb` | `{deviceId,deviceSecret,relayCode}` | `{ok}`（被控端心跳，同时上报中继设备码） |
| GET | `/api/device/find?deviceId=xxx` | — | `{id,name,online,lastSeen,relayCode,createdAt}` |
| GET | `/api/health` | — | `{ok,time,users,devices}` |

约定：

- 账号 3–32 字符，允许字母数字与 `_ - @ .`；密码至少 6 位
- 注册重名 → `409`；登录失败 → `401`（不区分账号不存在与密码错误）
- 设备密钥只用于设备侧心跳校验；控制端查设备时用账号令牌 + 归属校验
- `relayCode` 由被控端心跳上报，控制端据此走公网中继，无需手抄设备码

## 已验证

用 PowerShell 跑了一遍完整流程（`out/account-run` 下为运行数据）：

| 用例 | 结果 |
|---|---|
| 注册「zhang / vanta123 / 张天淼」 | 返回 token，昵称中文正常 |
| 重复注册 | `409` |
| 登录 / 错误密码 / 无令牌 | `200` / `401` / `401` |
| `/api/me` | `{account,nickname,devices}` |
| 绑定设备「R7000P」 | 返回 9 位设备 ID + 24 位设备密钥 |
| 心跳 + 设备列表 | `online:true`，`relayCode:"TEST123"` |
| 伪造设备密钥心跳 | `401` |
| 重启服务后登录 | 账号仍在（TSV 持久化） |
| 心跳 TTL=3 秒 | 4 秒后 `online:false` |
| 数据文件 | 只有 PBKDF2 摘要与盐，无明文口令 |

## 客户端接入（进行中）

- 桌面端（Tauri）：登录/注册页 → 保存 token → 「全部设备」改为账号设备列表（在线状态、设备码）
- 桌面端作为被控端时：绑定设备后按 `hb-ttl` 周期上报心跳与中继设备码
- 安卓端：同一套接口，登录后同样显示账号设备
