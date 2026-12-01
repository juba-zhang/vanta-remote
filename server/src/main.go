package main

import (
	"crypto/sha256"
	"crypto/tls"
	"flag"
	"log"
	"net"
	"net/http"
	"os"
	"time"
)

func sha256Sum(b []byte) []byte {
	s := sha256.Sum256(b)
	return s[:]
}

func main() {
	dataDir := flag.String("data", "/etc/vanta", "数据目录（账号库、证书、密钥）")
	apiAddr := flag.String("api", "0.0.0.0:9100", "账号服务监听地址，设为空则不启动")
	relayAddr := flag.String("relay", "0.0.0.0:9000", "中继监听地址，设为空则不启动")
	relayTLS := flag.Bool("relay-tls", true, "中继启用 TLS（自签证书，首次自动生成）")
	allowList := flag.Bool("relay-list", false, "允许 FYR1 list 查询在线设备码")
	oneTime := flag.Bool("relay-otp", true, "一次性设备码：配对成功即作废")
	hostTTL := flag.Int("host-ttl", 1800, "被控端登记后无人接入的超时秒数")
	usedTTL := flag.Int("used-ttl", 3600, "作废设备码的保留秒数")
	maxHosts := flag.Int("max-hosts", 64, "同时托管被控端上限")
	maxFail := flag.Int("max-fail", 10, "同一设备码允许的 PIN 错误次数")
	flag.Parse()

	if err := os.MkdirAll(*dataDir, 0o755); err != nil {
		log.Fatalf("无法创建数据目录 %s: %v", *dataDir, err)
	}

	st, err := openStore(*dataDir)
	if err != nil {
		log.Fatalf("账号库加载失败: %v", err)
	}

	if *apiAddr != "" {
		srv := &http.Server{
			Addr:              *apiAddr,
			Handler:           &apiServer{st: st},
			ReadHeaderTimeout: 10 * time.Second,
		}
		go func() {
			log.Printf("[api] 账号服务监听 %s（HTTP）", *apiAddr)
			if err := srv.ListenAndServe(); err != nil {
				log.Printf("[api] 退出: %v", err)
			}
		}()
	}

	if *relayAddr != "" {
		r := newRelay(*oneTime, *allowList, *maxHosts, *maxFail,
			time.Duration(*hostTTL)*time.Second, time.Duration(*usedTTL)*time.Second, *relayTLS)
		var ln net.Listener
		if *relayTLS {
			cert, fp, err := loadOrCreateCert(*dataDir)
			if err != nil {
				log.Fatalf("证书准备失败: %v", err)
			}
			log.Printf("[tls] 服务端证书 SHA-256: %s", fp)
			cfg := &tls.Config{Certificates: []tls.Certificate{cert}, MinVersion: tls.VersionTLS12, MaxVersion: tls.VersionTLS12}
			ln, err = tls.Listen("tcp", *relayAddr, cfg)
			if err != nil {
				log.Fatalf("中继监听失败: %v", err)
			}
			log.Printf("[relay] 中继监听 %s（TLS1.2）", *relayAddr)
		} else {
			ln, err = net.Listen("tcp", *relayAddr)
			if err != nil {
				log.Fatalf("中继监听失败: %v", err)
			}
			log.Printf("[relay] 中继监听 %s（明文，仅限内网/VPN）", *relayAddr)
		}
		go r.serve(ln)
	}

	log.Printf("VANTA 服务端已启动：账号 %s / 中继 %s", *apiAddr, *relayAddr)
	select {}
}
