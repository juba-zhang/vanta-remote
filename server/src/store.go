package main

import (
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"log"
	"os"
	"path/filepath"
	"sync"
	"time"
)

// User 账号
type User struct {
	UID     string `json:"uid"`
	Name    string `json:"name"`
	Salt    string `json:"salt"` // base64
	Hash    string `json:"hash"` // base64(pbkdf2)
	Created int64  `json:"created"`
}

// Device 账号下绑定的设备
type Device struct {
	ID         string `json:"device_id"`
	UID        string `json:"uid"`
	Name       string `json:"name"`
	OS         string `json:"os"`
	VerifyCode string `json:"verify_code"`
	Created    int64  `json:"created"`
	LastSeen   int64  `json:"last_seen"`
	// 被控端上报的局域网候选地址（逗号分隔）与监听端口，控制端据此做 TCP 探活
	LanIPs  string `json:"lan_ips"`
	LanPort int    `json:"lan_port"`
}

// Store 极简 JSON 落盘存储：单文件、原子写、全局互斥
type Store struct {
	mu      sync.Mutex
	path    string
	Users   map[string]*User   `json:"users"`   // username -> user
	Devices map[string]*Device `json:"devices"`  // device_id -> device
	key     []byte             // token 签名密钥
	lastSave time.Time
}

type storeFile struct {
	Users   map[string]*User   `json:"users"`
	Devices map[string]*Device `json:"devices"`
}

func openStore(dir string) (*Store, error) {
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return nil, err
	}
	s := &Store{
		path:    filepath.Join(dir, "account.json"),
		Users:   map[string]*User{},
		Devices: map[string]*Device{},
	}
	if b, err := os.ReadFile(s.path); err == nil {
		var f storeFile
		if err := json.Unmarshal(b, &f); err == nil {
			if f.Users != nil {
				s.Users = f.Users
			}
			if f.Devices != nil {
				s.Devices = f.Devices
			}
		}
	}
	s.loadKey(filepath.Join(dir, "token.key"))
	log.Printf("[store] 已加载 %s：用户 %d，设备 %d", s.path, len(s.Users), len(s.Devices))
	return s, nil
}

func (s *Store) loadKey(p string) {
	if b, err := os.ReadFile(p); err == nil {
		b = []byte(trimSpace(string(b)))
		if k, err := base64.StdEncoding.DecodeString(string(b)); err == nil && len(k) >= 16 {
			s.key = k
			return
		}
	}
	k := make([]byte, 32)
	rand.Read(k)
	s.key = k
	os.WriteFile(p, []byte(base64.StdEncoding.EncodeToString(k)), 0o600)
	log.Printf("[store] 已生成新的令牌密钥 %s", p)
}

// save 需在持锁状态下调用
func (s *Store) saveLocked() {
	f := storeFile{Users: s.Users, Devices: s.Devices}
	b, err := json.MarshalIndent(f, "", " ")
	if err != nil {
		log.Printf("[store] 序列化失败: %v", err)
		return
	}
	tmp := s.path + ".tmp"
	if err := os.WriteFile(tmp, b, 0o600); err != nil {
		log.Printf("[store] 写临时文件失败: %v", err)
		return
	}
	if err := os.Rename(tmp, s.path); err != nil {
		log.Printf("[store] 替换失败: %v", err)
	}
	s.lastSave = time.Now()
}

func (s *Store) save() {
	s.saveLocked()
}

// saveThrottled 心跳很频繁，最多 5 秒落盘一次
func (s *Store) saveThrottled() {
	if time.Since(s.lastSave) < 5*time.Second {
		return
	}
	s.saveLocked()
}

/* ---------------- 令牌 ---------------- */

func (s *Store) issueToken(uid string, ttl time.Duration) string {
	exp := time.Now().Add(ttl).Unix()
	payload := uid + "|" + itoa(exp)
	sig := hmacSHA256(s.key, []byte(payload))
	return b64url([]byte(uid)) + "." + itoa(exp) + "." + b64url(sig)
}

func (s *Store) verifyToken(tok string) (string, bool) {
	parts := splitN(tok, '.', 3)
	if len(parts) != 3 {
		return "", false
	}
	uidB, err := b64urlDecode(parts[0])
	if err != nil {
		return "", false
	}
	uid := string(uidB)
	exp := parseInt64(parts[1])
	if exp == 0 || time.Now().Unix() > exp {
		return "", false
	}
	sig, err := b64urlDecode(parts[2])
	if err != nil {
		return "", false
	}
	want := hmacSHA256(s.key, []byte(uid+"|"+itoa(exp)))
	if !hmac.Equal(sig, want) {
		return "", false
	}
	return uid, true
}

/* ---------------- 小工具 ---------------- */

func hmacSHA256(key, data []byte) []byte {
	m := hmac.New(sha256.New, key)
	m.Write(data)
	return m.Sum(nil)
}

func b64url(b []byte) string { return base64.RawURLEncoding.EncodeToString(b) }

func b64urlDecode(s string) ([]byte, error) { return base64.RawURLEncoding.DecodeString(s) }

func randHex(n int) string {
	b := make([]byte, n)
	rand.Read(b)
	return hex.EncodeToString(b)
}

func randDigits(n int) string {
	b := make([]byte, n)
	rand.Read(b)
	out := make([]byte, n)
	for i, v := range b {
		out[i] = byte('0' + v%10)
	}
	return string(out)
}

func itoa(n int64) string {
	if n == 0 {
		return "0"
	}
	neg := n < 0
	if neg {
		n = -n
	}
	var buf [20]byte
	i := len(buf)
	for n > 0 {
		i--
		buf[i] = byte('0' + n%10)
		n /= 10
	}
	if neg {
		i--
		buf[i] = '-'
	}
	return string(buf[i:])
}

func parseInt64(s string) int64 {
	var n int64
	if s == "" {
		return 0
	}
	for i := 0; i < len(s); i++ {
		if s[i] < '0' || s[i] > '9' {
			return 0
		}
		n = n*10 + int64(s[i]-'0')
	}
	return n
}

func splitN(s string, sep byte, n int) []string {
	out := make([]string, 0, n)
	start := 0
	for i := 0; i < len(s) && len(out) < n-1; i++ {
		if s[i] == sep {
			out = append(out, s[start:i])
			start = i + 1
		}
	}
	out = append(out, s[start:])
	return out
}

func trimSpace(s string) string {
	for len(s) > 0 && (s[0] == ' ' || s[0] == '\n' || s[0] == '\r' || s[0] == '\t') {
		s = s[1:]
	}
	for len(s) > 0 {
		c := s[len(s)-1]
		if c != ' ' && c != '\n' && c != '\r' && c != '\t' {
			break
		}
		s = s[:len(s)-1]
	}
	return s
}

// pbkdf2SHA256 自己实现，避免引入 x/crypto 依赖
func pbkdf2SHA256(password, salt []byte, iter, keyLen int) []byte {
	prf := hmac.New(sha256.New, password)
	hashLen := prf.Size()
	numBlocks := (keyLen + hashLen - 1) / hashLen
	var buf [4]byte
	dk := make([]byte, 0, numBlocks*hashLen)
	U := make([]byte, hashLen)
	for block := 1; block <= numBlocks; block++ {
		prf.Reset()
		prf.Write(salt)
		buf[0] = byte(block >> 24)
		buf[1] = byte(block >> 16)
		buf[2] = byte(block >> 8)
		buf[3] = byte(block)
		prf.Write(buf[:4])
		dk = prf.Sum(dk)
		T := dk[len(dk)-hashLen:]
		copy(U, T)
		for n := 2; n <= iter; n++ {
			prf.Reset()
			prf.Write(U)
			U = prf.Sum(U[:0])
			for x := range U {
				T[x] ^= U[x]
			}
		}
	}
	return dk[:keyLen]
}

var errNotFound = errors.New("not found")

