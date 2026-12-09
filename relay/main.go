// warelay: tiny loopback TCP relay so apps in another Android user (e.g. Huawei
// App Twin) can reach WhatsApp through the VPN running in the main user.
// It listens on 127.0.0.1 only and forwards like WhatsApp's official proxy:
//
//	127.0.0.1:5222 -> g.whatsapp.net:5222   (chat)
//	127.0.0.1:7777 -> whatsapp.net:443      (media, TLS passthrough)
//
// Optional environment:
//
//	WARELAY_STATS      file to write live counters to (JSON, only when they change)
//	WARELAY_TZ_OFFSET  local UTC offset in seconds, used for log timestamps
package main

import (
	"context"
	"encoding/json"
	"io"
	"log"
	"net"
	"os"
	"strconv"
	"sync"
	"sync/atomic"
	"time"
)

var resolver = &net.Resolver{PreferGo: true, Dial: func(ctx context.Context, network, _ string) (net.Conn, error) {
	d := net.Dialer{Timeout: 5 * time.Second}
	return d.DialContext(ctx, network, "1.1.1.1:53")
}}

var dialer = &net.Dialer{Timeout: 15 * time.Second, Resolver: resolver, KeepAlive: 30 * time.Second}

var connID atomic.Int64

// Live counters for the app's status screen.
var st struct {
	chat, media    atomic.Int64 // open connections
	conns          atomic.Int64 // connections since start
	up, down, last atomic.Int64 // bytes since start, unix time of last data
	changed        atomic.Bool
}

type counter struct {
	w            io.Writer
	conn, global *atomic.Int64
}

func (c counter) Write(b []byte) (int, error) {
	k, err := c.w.Write(b)
	c.conn.Add(int64(k))
	c.global.Add(int64(k))
	st.last.Store(time.Now().Unix())
	st.changed.Store(true)
	return k, err
}

func pipe(dst, src net.Conn, n, global *atomic.Int64, wg *sync.WaitGroup) {
	defer wg.Done()
	io.Copy(counter{dst, n, global}, src)
	if tc, ok := dst.(*net.TCPConn); ok {
		tc.CloseWrite()
	}
}

func serve(listen, target string, proxyHeader bool, active *atomic.Int64) {
	ln, err := net.Listen("tcp", listen)
	if err != nil {
		log.Fatalf("listen %s: %v", listen, err)
	}
	log.Printf("relay %s -> %s", listen, target)
	for {
		in, err := ln.Accept()
		if err != nil {
			log.Printf("accept %s: %v", listen, err)
			time.Sleep(time.Second)
			continue
		}
		go func(in net.Conn) {
			id := connID.Add(1)
			start := time.Now()
			defer in.Close()
			active.Add(1)
			st.conns.Add(1)
			st.changed.Store(true)
			defer func() { active.Add(-1); st.changed.Store(true) }()
			out, err := dialer.Dial("tcp", target)
			if err != nil {
				log.Printf("#%d %s -> %s dial error: %v", id, listen, target, err)
				return
			}
			defer out.Close()
			if proxyHeader { // Same as HAProxy "send-proxy" (PROXY protocol v1).
				if _, err := out.Write([]byte("PROXY UNKNOWN\r\n")); err != nil {
					log.Printf("#%d proxy header: %v", id, err)
					return
				}
			}
			log.Printf("#%d %s -> %s (%s) open", id, listen, target, out.RemoteAddr())
			var up, down atomic.Int64
			done := make(chan struct{})
			go func() {
				select {
				case <-done:
				case <-time.After(10 * time.Second):
					log.Printf("#%d %s after 10s: up=%dB down=%dB", id, listen, up.Load(), down.Load())
				}
			}()
			var wg sync.WaitGroup
			wg.Add(2)
			go pipe(out, in, &up, &st.up, &wg)
			go pipe(in, out, &down, &st.down, &wg)
			wg.Wait()
			close(done)
			log.Printf("#%d %s closed: up=%dB down=%dB in %s", id, listen, up.Load(), down.Load(), time.Since(start).Round(time.Second))
		}(in)
	}
}

// writeStats saves the counters every 2 s, but only when something changed.
func writeStats(path string, started time.Time) {
	for {
		if st.changed.Swap(false) {
			b, _ := json.Marshal(map[string]int64{
				"started": started.Unix(), "chat": st.chat.Load(), "media": st.media.Load(),
				"conns": st.conns.Load(), "up": st.up.Load(), "down": st.down.Load(), "last": st.last.Load(),
			})
			tmp := path + ".tmp"
			if os.WriteFile(tmp, b, 0o600) == nil {
				os.Rename(tmp, path)
			}
		}
		time.Sleep(2 * time.Second)
	}
}

func main() {
	if off, err := strconv.Atoi(os.Getenv("WARELAY_TZ_OFFSET")); err == nil {
		time.Local = time.FixedZone("local", off)
	}
	log.SetOutput(os.Stdout)
	log.SetFlags(log.Ldate | log.Ltime)
	if p := os.Getenv("WARELAY_STATS"); p != "" {
		st.changed.Store(true)
		go writeStats(p, time.Now())
	}
	go serve("127.0.0.1:5222", "g.whatsapp.net:5222", true, &st.chat)
	serve("127.0.0.1:7777", "whatsapp.net:443", false, &st.media)
}
