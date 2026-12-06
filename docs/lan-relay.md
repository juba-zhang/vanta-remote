# 局域网 / 中继自动选路（桌面 0.10.0 · 安卓 2.3.0）

被控端不再二选一：**局域网监听与中继登记同时常开**，控制端每次连接自己挑一条路。

## 数据流

```
手机（被控）                            账号服务 192.168.1.1:9100            路由器中继 9000
  局域网监听 0.0.0.0:8899  ────────────────────────────────────────────────┐
  中继登记 FYR1 host … ───────────────────────────────────────────────┤
  每 25 秒心跳：POST /api/device/report                                  │
    {device_id, name, os, lan_ips:"192.168.1.133", lan_port:8899} ──────►│
                                                                        │
PC（控制）GET /api/devices ────────────────────────────────────────────►│
  拿到 lan_ips/lan_port ──► TCP 探测 ip:8899（1.5 秒超时）                │
        命中 ──► connect(host=ip, port=8899, relay=false)  ──► 直连 ──────┘
        全部失败 ──► connect(host=<中继>, relay=true)     ──► 中继
```

## 客户端行为

| 环节 | 实现 |
|---|---|
| 上报地址 | 安卓 `src/com/vanta/remote/util/Util.kt` 的 `privateIpsCsv()`：只留 up、非回环、非链路本地、IPv4 私网（`10.` / `172.16–31.` / `192.168.`），跳过 `dummy`/`rmnet`/`p2p`；多网卡时逗号分隔 |
| 上报时机 | 被控服务启动时一次 + 之后每 25 秒心跳一次（`Ticket` 里的 `lan_ips`/`lan_port` 只在有值时才带，老客户端不带则服务端保留旧值） |
| 选路 | 桌面端 `pc-tauri/ui-src/src/lib/store.ts` 的 `connectToDevice()`（0.12.0 前是 `pc-tauri/ui/app.js`）：先 `api_lookup` 拿服务端**实时**上报的 `lan_ips`/`lan_port`（列表可能是 20 秒前的快照，只作兜底）→ `invoke('probe_lan', {candidates, port})` 逐个 TCP 探测（800ms 超时）→ 命中就 `connect({host: lanIp, port: lanPort, relay:false, tls:false})`；否则 `connect({host: relayHost, relay:true})` |
| 通道标签 | 工作区顶栏 `#wsLinkBadge`：蓝色「直连 192.168.x.x」/ 橙色「中继 192.168.1.1」/ 灰色「未连接」，断开或切页回空态时自动复位 |
| 重试 | 一次连接只选一次路，会话期间不再重探；断开后下次连接重新判断 |
| 老版本迁移 | `host_mode` 默认值 `lan` → `auto`，用 `host_mode_ver` 做一次性迁移（只改默认值，不覆盖手改）；`relay_host` 为空时由账号服务地址推导（`AccountClient.relayHostOf(API_BASE)`）；中继端口缺省 9000 |

服务端只多两个字段（`server/src/store.go`）：`lan_ips string`、`lan_port int`，出现在 `/api/devices` 与 `/api/device/lookup` 的返回里，不影响老客户端。

桌面端 `api_lookup` 命令（`pc-tauri/src-tauri/src/api.rs` 的 `lookup()`）直接把 `/api/device/lookup` 返回的设备对象解析成 `Device` 交给前端，所以连接流程用的是「点下去那一刻」的真实地址，而不是列表轮询留下的旧快照。

## 端口与地址

| 用途 | 端口 | 说明 |
|---|---|---|
| 局域网直连 | 8899/TCP | 被控端监听，PIN 鉴权；手机热点/同一路由器下可用 |
| 中继控制 | 9000/TCP + TLS | 设备码 + PIN，可跨网段、跨运营商 |
| 账号 + 设备列表 | 9100/TCP | `API_BASES` 里第一条可达的地址 |

## 中继「连上 10 秒就断」的根因（已修）

现象：中继能配对、有画面，但约 10 秒后桌面端报 `连接中断: failed to fill whole buffer`，手机侧同一时刻 `输入通道结束: null` + `会话结束`。

根因在服务端 `server/src/relay.go` 的 `writeLine()`：

```go
c.SetWriteDeadline(time.Now().Add(10 * time.Second))
c.Write([]byte(s + "\n"))
// 少了一行: c.SetWriteDeadline(time.Time{})  ← 清掉
```

配对时写 `PAIRED` 设了「绝对时间点 +10s」的写截止时间却没清除，等这 10 秒到期，转发线程第一次 `dst.Write` 直接 `i/o timeout`，转发线程退出 → 两端都收到 EOF。**跟画质、码率、网络无关，永远 10 秒。**

客户端侧还有一层放大：桌面端 `pc-tauri/src-tauri/src/relay.rs` 的帧泵用 30ms 读超时轮询，原来只把 `WouldBlock`/`TimedOut` 当「暂时没数据」，而 Windows 上 native-tls 走 schannel，读超时给的是 `ErrorKind::Other` + `raw_os_error=10060`，于是泵第一次超时就 `break`。现在 `is_timeout_err()` 覆盖 `WouldBlock/TimedOut/Interrupted` 与 10060/10035/995/11/110，并把 30ms 放宽到 120ms；错误写 `%TEMP%\vanta-relay-pump.log`。

修完后实测：Node 探针 20 秒连续收流不中断；桌面端中继会话 35 秒仍 `connected=true`、画布 58–60 种颜色、`send_touch` 正常、泵日志无错误。

## 自测方法

```powershell
# 1. 手机起被控服务（必须先拉起 App，否则服务处于 stopped 状态起不来）
adb -s 76d20fd8 shell am start -n com.vanta.remote/.ui.FlutterMainActivity
adb -s 76d20fd8 shell su -c "am start-foreground-service -n com.vanta.remote/.host.HostService"

# 2. 看中继有没有登记上
adb -s 76d20fd8 logcat -d -s vanta-host:V | Select-String "中继"
# 路由器侧：logread | grep '\[host\]'

# 3. 强制走中继（把设备上报地址改成不可达）
curl.exe -X POST -H "Authorization: Bearer <token>" -H "Content-Type: application/json" `
  --data-binary "@$env:TEMP\rep-bogus.json" http://192.168.1.1:9100/api/device/report
# body: {"device_id":"<id>","name":"x","os":"android-11","lan_ips":"10.255.255.1","lan_port":8899}
# 手机 25 秒后的心跳会自动把地址改回真实值

# 4. 桌面端带调试端口启动，脚本驱动连接并看画面
$env:WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS='--remote-debugging-port=9260'
pc-tauri\src-tauri\target\release\vanta-desktop.exe
node tools\account\ui-connect-test.js 9260 <device_id> <pin>
node tools\account\ui-state.js 9260
node tools\account\ui-canvas.js 9260     # distinctColors 只有 1 就是没画面
```

## 排障

| 现象 | 先看什么 |
|---|---|
| 一直走中继，明明同网段 | `GET /api/devices` 里 `lan_ips` 是否为空/旧值；手机是不是在 AP 隔离的 Wi-Fi 上；8899 是否被路由器防火墙拦 |
| 直连能连、中继连不上 | 路由器 9000/TCP 是否放行；`relay_otp` 是否为 `0`（一次性码会导致第二次连不上）；中继证书是否过期 |
| 中继连上但有声音没画面 | 桌面端 `%TEMP%\vanta-relay-pump.log`；`ui-canvas.js` 的 `distinctColors` |
| 会话莫名结束 | 手机 `logcat -s vanta-host`：`输入通道结束`/`中继断开`；路由器 `logread | grep relay` |
