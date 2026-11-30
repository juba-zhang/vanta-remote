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

## 常量

```rust
// pc-tauri/src-tauri/src/api.rs
pub const API_BASE: &str = "https://gaming-emotions-albany-fix.trycloudflare.com";
```

换域名只改这一行，重新 `cargo build` 即可（前端通过 `api_status` 的 `apiBase` 字段显示当前地址）。
