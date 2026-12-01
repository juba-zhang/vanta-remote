package main

import (
	"bufio"
	"crypto/tls"
	"fmt"
	"os"
	"time"
)

func dial(addr string) (*tls.Conn, *bufio.Reader) {
	c, err := tls.Dial("tcp", addr, &tls.Config{InsecureSkipVerify: true, MinVersion: tls.VersionTLS12})
	if err != nil {
		panic(err)
	}
	return c, bufio.NewReader(c)
}

func main() {
	addr := os.Args[1]
	device, pin := "TESTDEV1", "123456"

	h, hb := dial(addr)
	fmt.Fprintf(h, "FYR1 host %s %s router\n", device, pin)
	h.SetReadDeadline(time.Now().Add(5 * time.Second))
	okLine, _ := hb.ReadString('\n')
	fmt.Printf("host 收到: %s", okLine)

	c, cb := dial(addr)
	fmt.Fprintf(c, "FYR1 ctrl %s %s pc\n", device, pin)
	c.SetReadDeadline(time.Now().Add(5 * time.Second))
	cLine, _ := cb.ReadString('\n')
	fmt.Printf("ctrl 收到: %s", cLine)

	h.SetReadDeadline(time.Now().Add(5 * time.Second))
	pLine, _ := hb.ReadString('\n')
	fmt.Printf("host 收到: %s", pLine)

	fmt.Fprint(c, "hello-through-relay\n")
	h.SetReadDeadline(time.Now().Add(5 * time.Second))
	got, _ := hb.ReadString('\n')
	fmt.Printf("host 读到: %s", got)

	fmt.Fprint(h, "pong-back\n")
	c.SetReadDeadline(time.Now().Add(5 * time.Second))
	back, _ := cb.ReadString('\n')
	fmt.Printf("ctrl 读到: %s", back)

	c.Close()
	h.Close()
	res := "FAIL"
	if got == "hello-through-relay\n" && back == "pong-back\n" {
		res = "PASS"
	}
	fmt.Println("RESULT:", res)
}
