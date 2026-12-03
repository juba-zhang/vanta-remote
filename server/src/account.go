package main

import (
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"log"
	"net/http"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"
)

const tokenTTL = 7 * 24 * time.Hour

type apiServer struct {
	st *Store
}

// respond 统一信封 {"code":0,"msg":"ok",...}
func respond(w http.ResponseWriter, code int, msg string, extra map[string]any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	out := map[string]any{"code": code, "msg": msg}
	for k, v := range extra {
		out[k] = v
	}
	b, _ := json.Marshal(out)
	w.Write(b)
}

func fail(w http.ResponseWriter, code int, msg string) { respond(w, code, msg, nil) }

func (a *apiServer) auth(r *http.Request) (string, bool) {
	h := r.Header.Get("Authorization")
	if !strings.HasPrefix(h, "Bearer ") {
		return "", false
	}
	return a.st.verifyToken(strings.TrimSpace(h[len("Bearer "):]))
}

func (a *apiServer) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	p := r.URL.Path
	switch {
	case r.Method == "GET" && p == "/api/health":
		a.st.mu.Lock()
		nu, nd := len(a.st.Users), len(a.st.Devices)
		a.st.mu.Unlock()
		respond(w, 0, "ok", map[string]any{"ok": true, "time": time.Now().Unix(), "users": nu, "devices": nd})
	case r.Method == "POST" && p == "/api/register":
		a.register(w, r)
	case r.Method == "POST" && p == "/api/login":
		a.login(w, r)
	case r.Method == "POST" && p == "/api/device/report":
		a.report(w, r)
	case r.Method == "GET" && p == "/api/devices":
		a.devices(w, r)
	case r.Method == "GET" && p == "/api/device/lookup":
		a.lookup(w, r)
	case r.Method == "POST" && p == "/api/device/rename":
		a.rename(w, r)
	case r.Method == "POST" && p == "/api/device/delete":
		a.delete(w, r)
	default:
		respond(w, 404, "未知接口", nil)
	}
}

func decodeBody(r *http.Request) map[string]any {
	out := map[string]any{}
	dec := json.NewDecoder(http.MaxBytesReader(nil, r.Body, 64<<10))
	_ = dec.Decode(&out)
	return out
}

func str(m map[string]any, k string) string {
	if v, ok := m[k]; ok {
		if s, ok := v.(string); ok {
			return strings.TrimSpace(s)
		}
	}
	return ""
}

// validName 账号名：1-32 个字符，允许中英文、数字、_ - @ .
func validName(s string) bool {
	n := utf8.RuneCountInString(s)
	if n < 1 || n > 32 {
		return false
	}
	for _, r := range s {
		if unicode.IsLetter(r) || unicode.IsDigit(r) ||
			r == '_' || r == '-' || r == '@' || r == '.' {
			continue
		}
		return false
	}
	return true
}

func (a *apiServer) register(w http.ResponseWriter, r *http.Request) {
	body := decodeBody(r)
	name := str(body, "username")
	if name == "" {
		name = str(body, "account")
	}
	pass := str(body, "password")
	if !validName(name) {
		fail(w, 400, "账号长度需 1-32 个字符，可用中英文、数字、_ - @ .")
		return
	}
	if len(pass) < 6 {
		fail(w, 400, "密码至少 6 位")
		return
	}
	a.st.mu.Lock()
	if _, exists := a.st.Users[name]; exists {
		a.st.mu.Unlock()
		fail(w, 409, "账号已存在")
		return
	}
	salt := make([]byte, 16)
	rand.Read(salt)
	hash := pbkdf2SHA256([]byte(pass), salt, 120000, 32)
	u := &User{
		UID:     randHex(9),
		Name:    name,
		Salt:    base64.StdEncoding.EncodeToString(salt),
		Hash:    base64.StdEncoding.EncodeToString(hash),
		Created: time.Now().Unix(),
	}
	a.st.Users[name] = u
	a.st.saveLocked()
	a.st.mu.Unlock()
	log.Printf("[account] 注册 %s", name)
	respond(w, 0, "ok", map[string]any{
		"token": a.st.issueToken(u.UID, tokenTTL),
		"user":  map[string]any{"uid": u.UID, "username": u.Name, "name": u.Name},
	})
}

func (a *apiServer) login(w http.ResponseWriter, r *http.Request) {
	body := decodeBody(r)
	name := str(body, "username")
	if name == "" {
		name = str(body, "account")
	}
	pass := str(body, "password")
	if name == "" || pass == "" {
		fail(w, 400, "账号或密码为空")
		return
	}
	a.st.mu.Lock()
	u := a.st.Users[name]
	a.st.mu.Unlock()
	if u == nil {
		fail(w, 401, "账号或密码错误")
		return
	}
	salt, _ := base64.StdEncoding.DecodeString(u.Salt)
	want, _ := base64.StdEncoding.DecodeString(u.Hash)
	got := pbkdf2SHA256([]byte(pass), salt, 120000, 32)
	if len(want) != len(got) {
		fail(w, 401, "账号或密码错误")
		return
	}
	diff := byte(0)
	for i := range want {
		diff |= want[i] ^ got[i]
	}
	if diff != 0 {
		fail(w, 401, "账号或密码错误")
		return
	}
	log.Printf("[account] 登录 %s", name)
	respond(w, 0, "ok", map[string]any{
		"token": a.st.issueToken(u.UID, tokenTTL),
		"user":  map[string]any{"uid": u.UID, "username": u.Name, "name": u.Name},
	})
}

// report 被控端心跳：拿/续 verify_code
func (a *apiServer) report(w http.ResponseWriter, r *http.Request) {
	uid, ok := a.auth(r)
	if !ok {
		fail(w, 401, "令牌无效或已过期")
		return
	}
	body := decodeBody(r)
	id := str(body, "device_id")
	name := str(body, "name")
	osName := str(body, "os")
	if name == "" {
		name = "我的设备"
	}
	if len(name) > 40 {
		name = name[:40]
	}
	a.st.mu.Lock()
	var d *Device
	if id != "" {
		d = a.st.Devices[id]
		if d != nil && d.UID != uid {
			a.st.mu.Unlock()
			fail(w, 403, "设备不属于当前账号")
			return
		}
	}
	if d == nil {
		if id == "" {
			id = randHex(12)
		}
		d = &Device{ID: id, UID: uid, Created: time.Now().Unix()}
		a.st.Devices[id] = d
	}
	d.Name = name
	if osName != "" {
		d.OS = osName
	}
	// 局域网候选地址：只在请求里带了才更新（老客户端不带就保持原值）
	if v, ok := body["lan_ips"]; ok {
		if s, ok2 := v.(string); ok2 {
			d.LanIPs = strings.TrimSpace(s)
		}
	}
	if v, ok := body["lan_port"]; ok {
		n := 0
		switch t := v.(type) {
		case float64:
			n = int(t)
		case string:
			n = int(parseInt64(strings.TrimSpace(t)))
		}
		if n > 0 && n < 65536 {
			d.LanPort = n
		}
	}
	if d.VerifyCode == "" {
		d.VerifyCode = randDigits(6)
	}
	d.LastSeen = time.Now().Unix()
	a.st.saveThrottled()
	a.st.mu.Unlock()
	respond(w, 0, "ok", map[string]any{"device_id": d.ID, "verify_code": d.VerifyCode, "heartbeat": 25})
}

func (a *apiServer) devices(w http.ResponseWriter, r *http.Request) {
	uid, ok := a.auth(r)
	if !ok {
		fail(w, 401, "令牌无效或已过期")
		return
	}
	now := time.Now().Unix()
	a.st.mu.Lock()
	list := make([]map[string]any, 0, 8)
	for _, d := range a.st.Devices {
		if d.UID != uid {
			continue
		}
		list = append(list, map[string]any{
			"device_id":   d.ID,
			"name":        d.Name,
			"os":          d.OS,
			"verify_code": d.VerifyCode,
			"online":      now-d.LastSeen < 90,
			"last_seen":   d.LastSeen,
			"lan_ips":     d.LanIPs,
			"lan_port":    d.LanPort,
		})
	}
	a.st.mu.Unlock()
	respond(w, 0, "ok", map[string]any{"devices": list})
}

// lookup 连接前校验：同账号免 code，跨账号需 verify_code
func (a *apiServer) lookup(w http.ResponseWriter, r *http.Request) {
	uid, ok := a.auth(r)
	if !ok {
		fail(w, 401, "令牌无效或已过期")
		return
	}
	id := strings.TrimSpace(r.URL.Query().Get("device_id"))
	code := strings.TrimSpace(r.URL.Query().Get("code"))
	if id == "" {
		fail(w, 400, "缺少 device_id")
		return
	}
	a.st.mu.Lock()
	d := a.st.Devices[id]
	a.st.mu.Unlock()
	if d == nil {
		fail(w, 404, "设备不存在")
		return
	}
	if d.UID != uid {
		if code == "" || code != d.VerifyCode {
			fail(w, 403, "验证码错误，或该设备不属于当前账号")
			return
		}
	}
	respond(w, 0, "ok", map[string]any{
		"device_id":   d.ID,
		"name":        d.Name,
		"online":      time.Now().Unix()-d.LastSeen < 90,
		"verify_code": d.VerifyCode,
		"lan_ips":     d.LanIPs,
		"lan_port":    d.LanPort,
	})
}

func (a *apiServer) rename(w http.ResponseWriter, r *http.Request) {
	a.mutate(w, r, func(d *Device, body map[string]any) (string, string) {
		name := str(body, "name")
		if name == "" {
			return "名称不能为空", ""
		}
		if len(name) > 40 {
			name = name[:40]
		}
		d.Name = name
		return "", ""
	})
}

func (a *apiServer) delete(w http.ResponseWriter, r *http.Request) {
	uid, ok := a.auth(r)
	if !ok {
		fail(w, 401, "令牌无效或已过期")
		return
	}
	id := str(decodeBody(r), "device_id")
	a.st.mu.Lock()
	d := a.st.Devices[id]
	if d == nil || d.UID != uid {
		a.st.mu.Unlock()
		fail(w, 404, "设备不存在")
		return
	}
	delete(a.st.Devices, id)
	a.st.saveLocked()
	a.st.mu.Unlock()
	log.Printf("[account] 删除设备 %s", id)
	respond(w, 0, "ok", nil)
}

func (a *apiServer) mutate(w http.ResponseWriter, r *http.Request, fn func(*Device, map[string]any) (string, string)) {
	uid, ok := a.auth(r)
	if !ok {
		fail(w, 401, "令牌无效或已过期")
		return
	}
	body := decodeBody(r)
	id := str(body, "device_id")
	a.st.mu.Lock()
	d := a.st.Devices[id]
	if d == nil || d.UID != uid {
		a.st.mu.Unlock()
		fail(w, 404, "设备不存在")
		return
	}
	if msg, _ := fn(d, body); msg != "" {
		a.st.mu.Unlock()
		fail(w, 400, msg)
		return
	}
	a.st.saveLocked()
	a.st.mu.Unlock()
	respond(w, 0, "ok", nil)
}

