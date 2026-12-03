package main

import (
	"bufio"
	"crypto/rand"
	"crypto/rsa"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/pem"
	"fmt"
	"io"
	"log"
	"math/big"
	"net"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

type hostEntry struct {
	conn     net.Conn
	device   string
	pin      string
	name     string
	remote   string
	regAt    time.Time
	failures int
	paired   chan struct{}
	once     sync.Once
	taken    bool // 已被控制端接管，被控端协程不得再关闭连接
}

type relayServer struct {
	oneTime   bool
	allowList bool
	maxHosts  int
	maxFail   int
	hostTTL   time.Duration
	usedTTL   time.Duration
	tlsOn     bool

	mu    sync.Mutex
	hosts map[string]*hostEntry
	used  map[string]time.Time
}

func newRelay(oneTime, allowList bool, maxHosts, maxFail int, hostTTL, usedTTL time.Duration, tlsOn bool) *relayServer {
	return &relayServer{
		oneTime: oneTime, allowList: allowList, maxHosts: maxHosts, maxFail: maxFail,
		hostTTL: hostTTL, usedTTL: usedTTL, tlsOn: tlsOn,
		hosts: map[string]*hostEntry{}, used: map[string]time.Time{},
	}
}

func (s *relayServer) serve(ln net.Listener) {
	go s.reaper()
	for {
		c, err := ln.Accept()
		if err != nil {
			log.Printf("[relay] accept 失败: %v", err)
			time.Sleep(200 * time.Millisecond)
			continue
		}
		go s.handle(c)
	}
}

func (s *relayServer) handle(conn net.Conn) {
	remote := conn.RemoteAddr().String()
	handOff := false
	defer func() {
		if r := recover(); r != nil {
			log.Printf("[relay] 连接异常(%s): %v", remote, r)
		}
		if !handOff {
			conn.Close()
		}
	}()
	if tc, ok := conn.(*tls.Conn); ok {
		conn.SetDeadline(time.Now().Add(15 * time.Second))
		if err := tc.Handshake(); err != nil {
			log.Printf("[relay] TLS 握手失败(%s): %v", remote, err)
			return
		}
		conn.SetDeadline(time.Time{})
	}
	if tcp, ok := conn.(*net.TCPConn); ok {
		tcp.SetNoDelay(true)
	}
	br := bufio.NewReader(conn)
	line, err := readLine(br, 600)
	if err != nil || line == "" {
		return
	}
	f := strings.Fields(line)
	if len(f) < 5 || f[0] != "FYR1" {
		writeLine(conn, "ERR proto 不支持的握手")
		return
	}
	role, device, pin, name := f[1], f[2], f[3], strings.Join(f[4:], " ")

	if role == "list" {
		s.handleList(conn, name)
		return
	}
	if role != "host" && role != "ctrl" {
		writeLine(conn, "ERR role 角色必须是 host 或 ctrl")
		return
	}
	if len(device) < 4 || len(device) > 32 {
		writeLine(conn, "ERR device 设备码长度需 4-32")
		return
	}
	if pin == "" {
		writeLine(conn, "ERR pin 必须提供 PIN")
		return
	}
	if role == "host" {
		handOff = s.handleHost(conn, device, pin, name, remote)
	} else {
		s.handleController(conn, br, device, pin, remote)
		handOff = true
	}
}

func (s *relayServer) handleList(conn net.Conn, name string) {
	if !s.allowList {
		writeLine(conn, "ERR nolist 该中继未开启设备列表查询（启动参数 -relay-list）")
		return
	}
	now := time.Now()
	s.mu.Lock()
	rows := make([]string, 0, len(s.hosts))
	for dev, h := range s.hosts {
		if h.taken {
			continue
		}
		rows = append(rows, fmt.Sprintf("%s\t%s\t%d", dev, h.name, int(now.Sub(h.regAt).Seconds())))
	}
	s.mu.Unlock()
	writeLine(conn, fmt.Sprintf("LIST %d", len(rows)))
	for _, r := range rows {
		writeLine(conn, r)
	}
	log.Printf("[list] %s 查询在线设备，返回 %d 条", name, len(rows))
}

// handleHost 返回 true 表示连接已移交控制端协程，本协程不得关闭它
func (s *relayServer) handleHost(conn net.Conn, device, pin, name, remote string) bool {
	if s.oneTime {
		s.mu.Lock()
		usedAt, ok := s.used[device]
		s.mu.Unlock()
		if ok && time.Since(usedAt) < s.usedTTL {
			writeLine(conn, "ERR used 该设备码已被使用过，请换一个新码（一次性设备码模式）")
			return false
		}
	}
	e := &hostEntry{
		conn: conn, device: device, pin: pin, name: name, remote: remote,
		regAt: time.Now(), paired: make(chan struct{}),
	}
	s.mu.Lock()
	active := 0
	for _, h := range s.hosts {
		if !h.taken {
			active++
		}
	}
	if active >= s.maxHosts {
		s.mu.Unlock()
		writeLine(conn, fmt.Sprintf("ERR full 中继同时托管数已达上限 %d", s.maxHosts))
		return false
	}
	if old := s.hosts[device]; old != nil {
		if !old.taken {
			writeLine(old.conn, "ERR replaced 同一设备码有新连接，本连接已断开")
		}
		if !old.taken {
			old.conn.Close()
		}
	}
	s.hosts[device] = e
	s.mu.Unlock()

	writeLine(conn, "OK")
	log.Printf("[host] %s 登记成功，来自 %s（%s），当前在线 %d 台", device, remote, name, s.hostCount())

	timeout := s.hostTTL
	if timeout <= 0 {
		timeout = 100 * 365 * 24 * time.Hour
	}
	timer := time.NewTimer(timeout)
	defer timer.Stop()
	select {
	case <-e.paired:
		log.Printf("[host] %s 已配对，socket 移交给控制端协程", device)
		return true
	case <-timer.C:
		s.mu.Lock()
		if s.hosts[device] == e {
			delete(s.hosts, device)
		}
		s.mu.Unlock()
		if !e.taken {
			writeLine(conn, "ERR timeout 等待控制端超时")
		}
		log.Printf("[host] %s 等待超时，已移除登记", device)
		return false
	}
}

func (s *relayServer) handleController(conn net.Conn, br *bufio.Reader, device, pin, remote string) {
	s.mu.Lock()
	e := s.hosts[device]
	s.mu.Unlock()
	if e == nil {
		hint := ""
		s.mu.Lock()
		if _, ok := s.used[device]; ok {
			hint = "（该设备码已使用过，被控端会显示新码）"
		}
		s.mu.Unlock()
		writeLine(conn, fmt.Sprintf("ERR nohost 设备码 %s 未登记%s", device, hint))
		return
	}
	if e.taken {
		writeLine(conn, "ERR busy 该设备已有控制端在线，同一被控端一次只能被一台设备控制")
		return
	}
	if e.pin != pin {
		s.mu.Lock()
		e.failures++
		fails := e.failures
		if fails >= s.maxFail {
			if s.hosts[device] == e {
				delete(s.hosts, device)
			}
		}
		s.mu.Unlock()
		writeLine(conn, "ERR badpin PIN 错误")
		log.Printf("[ctrl] %s PIN 错误（第 %d 次），来自 %s", device, fails, remote)
		if fails >= s.maxFail {
			if !e.taken {
				writeLine(e.conn, fmt.Sprintf("ERR badpin 控制端 PIN 连续错误 %d 次，登记已失效", fails))
				e.conn.Close()
			}
			log.Printf("[host] %s 因 PIN 连续错误被下线", device)
		}
		return
	}

	if s.oneTime {
		s.mu.Lock()
		s.used[device] = time.Now()
		s.mu.Unlock()
		log.Printf("[relay] 设备码 %s 已作废（一次性模式）", device)
	}
	e.taken = true
	writeLine(e.conn, "PAIRED "+remote)
	writeLine(conn, "PAIRED "+e.remote)
	e.once.Do(func() { close(e.paired) })
	log.Printf("[ctrl] %s 接入设备 %s，开始转发", remote, device)

	done := make(chan struct{}, 2)
	go func() { copyStream(e.conn, br, "ctrl->host"); done <- struct{}{} }()
	go func() { copyStream(conn, bufio.NewReader(e.conn), "host->ctrl"); done <- struct{}{} }()
	<-done
	<-done
	e.conn.Close()
	conn.Close()
	s.mu.Lock()
	if s.hosts[device] == e {
		delete(s.hosts, device)
	}
	s.mu.Unlock()
	log.Printf("[ctrl] %s 会话结束，当前在线 %d 台", device, s.hostCount())
}

// copyStream 把 src 的字节原样写到 dst；任一端关闭即结束
func copyStream(dst net.Conn, src *bufio.Reader, tag string) {
	// 防御：配对阶段可能留下写入截止时间，转发前一律清掉
	_ = dst.SetWriteDeadline(time.Time{})
	buf := make([]byte, 32*1024)
	var total int64
	for {
		n, err := src.Read(buf)
		if n > 0 {
			total += int64(n)
			if _, werr := dst.Write(buf[:n]); werr != nil {
				log.Printf("[relay] %s 写入失败（已转发 %d 字节）: %v", tag, total, werr)
				break
			}
		}
		if err != nil {
			if err == io.EOF {
				log.Printf("[relay] %s 源端已关闭（已转发 %d 字节）", tag, total)
			} else {
				log.Printf("[relay] %s 读取出错（已转发 %d 字节）: %v", tag, total, err)
			}
			break
		}
	}
	dst.Close()
}

func (s *relayServer) hostCount() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	return len(s.hosts)
}

func (s *relayServer) reaper() {
	for {
		time.Sleep(15 * time.Second)
		now := time.Now()
		s.mu.Lock()
		for dev, h := range s.hosts {
			if !h.taken && s.hostTTL > 0 && now.Sub(h.regAt) > s.hostTTL {
				delete(s.hosts, dev)
				if !h.taken {
					h.conn.Close()
				}
				log.Printf("[reaper] %s 登记超时清理", dev)
			}
		}
		for dev, t := range s.used {
			if now.Sub(t) > s.usedTTL {
				delete(s.used, dev)
			}
		}
		s.mu.Unlock()
	}
}

/* ---------------- 行读写 ---------------- */

func readLine(r *bufio.Reader, max int) (string, error) {
	var sb strings.Builder
	for sb.Len() < max {
		c, err := r.ReadByte()
		if err != nil {
			if sb.Len() == 0 {
				return "", err
			}
			return sb.String(), nil
		}
		if c == '\n' {
			return sb.String(), nil
		}
		if c != '\r' {
			sb.WriteByte(c)
		}
	}
	return sb.String(), nil
}

func writeLine(c net.Conn, s string) error {
	c.SetWriteDeadline(time.Now().Add(10 * time.Second))
	_, err := c.Write([]byte(s + "\n"))
	// 必须清掉：否则这 10 秒的绝对截止时间会留在连接上，
	// 配对后转发的第一次 Write 就会 i/o timeout（曾导致中继会话固定 10 秒断流）。
	c.SetWriteDeadline(time.Time{})
	return err
}

/* ---------------- 自签证书（TOFU 指纹固定） ---------------- */

func loadOrCreateCert(dir string) (tls.Certificate, string, error) {
	certPath := filepath.Join(dir, "relay.crt")
	keyPath := filepath.Join(dir, "relay.key")
	if _, err := os.Stat(certPath); err == nil {
		if _, err2 := os.Stat(keyPath); err2 == nil {
			c, err := tls.LoadX509KeyPair(certPath, keyPath)
			if err == nil {
				if fp, err := certFingerprint(certPath); err == nil {
					return c, fp, nil
				}
			}
		}
	}
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		return tls.Certificate{}, "", err
	}
	tmpl := &x509.Certificate{
		SerialNumber: big.NewInt(time.Now().UnixNano()),
		Subject:      pkix.Name{CommonName: "vanta-relay"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().AddDate(10, 0, 0),
		KeyUsage:     x509.KeyUsageKeyEncipherment | x509.KeyUsageDigitalSignature | x509.KeyUsageCertSign,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		BasicConstraintsValid: true,
		IsCA:                  true,
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if err != nil {
		return tls.Certificate{}, "", err
	}
	certPEM := pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der})
	keyPEM := pem.EncodeToMemory(&pem.Block{Type: "RSA PRIVATE KEY", Bytes: x509.MarshalPKCS1PrivateKey(key)})
	os.WriteFile(certPath, certPEM, 0o600)
	os.WriteFile(keyPath, keyPEM, 0o600)
	log.Printf("[tls] 已生成自签证书 %s", certPath)
	c, err := tls.X509KeyPair(certPEM, keyPEM)
	if err != nil {
		return tls.Certificate{}, "", err
	}
	fp, _ := certFingerprint(certPath)
	return c, fp, nil
}

// certFingerprint 返回 SHA-256 指纹（大写冒号分隔），与 Java 中继日志格式一致
func certFingerprint(certPath string) (string, error) {
	b, err := os.ReadFile(certPath)
	if err != nil {
		return "", err
	}
	blk, _ := pem.Decode(b)
	if blk == nil {
		return "", fmt.Errorf("bad pem")
	}
	sum := sha256Sum(blk.Bytes)
	parts := make([]string, len(sum))
	for i, v := range sum {
		parts[i] = fmt.Sprintf("%02X", v)
	}
	return strings.Join(parts, ":"), nil
}
