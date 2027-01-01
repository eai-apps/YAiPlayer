// The player's pages over plain http, and the way to the account over https.
//
//	-web  (plain http): only the pages (/tv/, /msx/). Taken from the MSX site and kept here, so a new version of the
//	      player arrives by itself and the pages open even when Cloudflare is out of reach for a while.
//	/api/ (https, on the gateway's own address): sign-in, tickets and sync are handed on to the MSX site. No video here.
package main

import (
	"bytes"
	"compress/gzip"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"flag"
	"io"
	"log"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"time"
)

var (
	webListen = flag.String("web", "", "address of the plain http pages (empty: off)")
	webHost   = flag.String("webhost", "", "public host:port of the pages, as written into the MSX menu")
	site      = flag.String("site", "https://yai-msx.pages.dev", "where the pages and the account functions live")
	keep      = flag.String("keep", "", "folder that keeps the pages over a restart (empty: memory only)")
)

// Certificates are checked here, unlike for the providers' streams: pages and passwords pass through.
var siteClient = &http.Client{Timeout: 25 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}

// ---- pages ----

type page struct {
	status int
	ct     string
	raw    []byte
	gz     []byte
	at     time.Time
}

const pagesMax = 24 << 20

var pages = struct {
	sync.Mutex
	m    map[string]*page
	size int
	busy map[string]chan struct{}
}{m: map[string]*page{}, busy: map[string]chan struct{}{}}

var pageRe = regexp.MustCompile(`^/(tv|msx)/[A-Za-z0-9._/-]{0,160}$`)

func (p *page) weight() int { return len(p.raw) + len(p.gz) }

/** Files with a hash in the name never change; everything else is asked for again after a minute. */
func fixed(path string) bool { return strings.HasPrefix(path, "/tv/assets/") }

func keepName(path string) string {
	h := sha256.Sum256([]byte(path))
	return filepath.Join(*keep, hex.EncodeToString(h[:12]))
}

func load(path string) *page {
	if *keep == "" {
		return nil
	}
	b, err := os.ReadFile(keepName(path))
	if err != nil {
		return nil
	}
	head, body, ok := bytes.Cut(b, []byte("\n"))
	if !ok {
		return nil
	}
	return &page{status: 200, ct: string(head), raw: body}
}

func save(path string, p *page) {
	if *keep == "" {
		return
	}
	tmp := keepName(path) + ".new"
	if os.WriteFile(tmp, append([]byte(p.ct+"\n"), p.raw...), 0o600) == nil {
		os.Rename(tmp, keepName(path))
	}
}

func bring(path string) (*page, error) {
	res, err := siteClient.Get(*site + path)
	if err != nil {
		return nil, err
	}
	defer res.Body.Close()
	if res.StatusCode != 200 && res.StatusCode != 404 {
		return nil, errors.New(res.Status)
	}
	b, err := io.ReadAll(io.LimitReader(res.Body, 6<<20+1))
	if err != nil || len(b) > 6<<20 {
		return nil, errors.New("page too big or cut")
	}
	p := &page{status: res.StatusCode, ct: res.Header.Get("Content-Type"), raw: b, at: time.Now()}
	// Cloudflare answers an unknown address with the start page: only the real one may be kept here
	if res.StatusCode == 200 && path != "/tv/" && strings.HasPrefix(p.ct, "text/html") {
		p.status = 404
	}
	return p, nil
}

func getPage(path string) *page {
	for {
		pages.Lock()
		p := pages.m[path]
		if p != nil && (fixed(path) && p.status == 200 || time.Since(p.at) < time.Minute) {
			pages.Unlock()
			return p
		}
		if c := pages.busy[path]; c != nil {
			pages.Unlock()
			if p != nil { // somebody is already asking: the page of a minute ago will do
				return p
			}
			<-c
			pages.Lock()
			p = pages.m[path]
			pages.Unlock()
			return p
		}
		c := make(chan struct{})
		pages.busy[path] = c
		pages.Unlock()

		var q *page
		var err error
		if fixed(path) {
			q = load(path)
		}
		if q == nil {
			if q, err = bring(path); err == nil && q.status == 200 {
				save(path, q)
			} else if err != nil {
				log.Printf("page %s: not refreshed", path)
				if q = p; q == nil {
					q = load(path)
				}
				if q != nil { // the last good one; the site is asked again in a minute
					cp := *q
					q = &cp
				}
			}
		}
		if q != nil {
			q.at = time.Now()
			if q.gz == nil && q.status == 200 && len(q.raw) > 900 && squeezable(q.ct) {
				var z bytes.Buffer
				w := gzip.NewWriter(&z)
				w.Write(q.raw)
				w.Close()
				q.gz = z.Bytes()
			}
		}
		pages.Lock()
		if q != nil {
			if old := pages.m[path]; old != nil {
				pages.size -= old.weight()
			}
			if pages.size+q.weight() > pagesMax || len(pages.m) > 400 { // old versions of the player pile up
				pages.m, pages.size = map[string]*page{}, 0
			}
			pages.m[path] = q
			pages.size += q.weight()
		}
		delete(pages.busy, path)
		close(c)
		pages.Unlock()
		return q
	}
}

func squeezable(ct string) bool {
	return strings.HasPrefix(ct, "text/") || strings.Contains(ct, "javascript") || strings.Contains(ct, "json") || strings.Contains(ct, "svg")
}

func hPage(w http.ResponseWriter, r *http.Request) {
	if r.Method != "GET" && r.Method != "HEAD" {
		w.WriteHeader(405)
		return
	}
	h := w.Header()
	path := r.URL.Path
	if path == "/" || path == "/tv" {
		http.Redirect(w, r, "/tv/", http.StatusFound)
		return
	}
	if path == "/health" {
		io.WriteString(w, "ok msx-web")
		return
	}
	if !pageRe.MatchString(path) || strings.Contains(path, "..") || strings.Contains(path, "//") {
		w.WriteHeader(404)
		return
	}
	pages.Lock()
	known := pages.m[path] != nil
	pages.Unlock()
	if !known && !knock(visitor(r), "new", 200) {
		w.WriteHeader(429)
		return
	}
	p := getPage(path)
	if p == nil {
		h.Set("Retry-After", "20")
		w.WriteHeader(503)
		return
	}
	if p.status != 200 {
		w.WriteHeader(p.status)
		return
	}
	h.Set("Content-Type", p.ct)
	h.Set("X-Content-Type-Options", "nosniff")
	h.Set("Referrer-Policy", "no-referrer")
	h.Set("Access-Control-Allow-Origin", "*")
	if fixed(path) {
		h.Set("Cache-Control", "public, max-age=31536000, immutable")
	} else {
		h.Set("Cache-Control", "no-cache")
	}
	body := p.raw
	if strings.HasPrefix(path, "/msx/") && strings.HasSuffix(path, ".json") && *webHost != "" {
		// the menu opened from here stays here
		if u, err := url.Parse(*site); err == nil {
			body = bytes.ReplaceAll(body, []byte("https://"+u.Host+"/msx/"), []byte("http://"+*webHost+"/msx/"))
		}
	} else if p.gz != nil && strings.Contains(r.Header.Get("Accept-Encoding"), "gzip") {
		h.Set("Vary", "Accept-Encoding")
		h.Set("Content-Encoding", "gzip")
		body = p.gz
	}
	http.ServeContent(w, r, "", time.Time{}, bytes.NewReader(body))
}

// ---- account door ----

// The same list as msx/web/functions/api: nothing else of the account server is reachable from here.
var doors = map[string]string{
	"/api/ticket": "POST", "/api/v1/health": "GET", "/api/v1/auth/login": "POST", "/api/v1/auth/logout": "POST",
	"/api/v1/pair/start": "POST", "/api/v1/pair/poll": "POST", "/api/v1/account": "GET", "/api/v1/keys": "GET",
	"/api/v1/profiles": "GET", "/api/v1/sync": "GET POST",
}

// Seen from the account server every viewer here has one address, so guessing is slowed down at this door.
var knocks = struct {
	sync.Mutex
	slot int64
	m    map[string]int
}{m: map[string]int{}}

func knock(ip, what string, max int) bool {
	slot := time.Now().Unix() / 600
	knocks.Lock()
	defer knocks.Unlock()
	if knocks.slot != slot || len(knocks.m) > 20000 {
		knocks.slot, knocks.m = slot, map[string]int{}
	}
	k := what + "|" + ip
	knocks.m[k]++
	return knocks.m[k] <= max
}

func visitor(r *http.Request) string {
	h, _, _ := net.SplitHostPort(r.RemoteAddr)
	if strings.Contains(h, ":") { // one household has a whole /64
		if p := strings.Split(h, ":"); len(p) > 4 {
			h = strings.Join(p[:4], ":")
		}
	}
	return h
}

func hDoor(w http.ResponseWriter, r *http.Request) {
	cors(w)
	w.Header().Set("Access-Control-Allow-Headers", "Authorization, Content-Type, X-YAi-Client")
	w.Header().Set("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
	if r.Method == "OPTIONS" {
		w.WriteHeader(204)
		return
	}
	if m, ok := doors[r.URL.Path]; !ok || !strings.Contains(m, r.Method) {
		fail(w, 404, "not_found")
		return
	}
	ip, max := visitor(r), 1200
	what := "any"
	switch r.URL.Path {
	case "/api/v1/auth/login":
		what, max = "login", 20
	case "/api/v1/pair/start":
		what, max = "pair", 40
	}
	if !knock(ip, what, max) {
		fail(w, 429, "too_many_attempts")
		return
	}
	body, err := io.ReadAll(io.LimitReader(r.Body, 2<<20+1))
	if err != nil || len(body) > 2<<20 {
		fail(w, 413, "too_big")
		return
	}
	to := *site + r.URL.Path
	if r.URL.RawQuery != "" {
		to += "?" + r.URL.RawQuery
	}
	req, err := http.NewRequestWithContext(r.Context(), r.Method, to, bytes.NewReader(body))
	if err != nil {
		fail(w, 400, "bad_request")
		return
	}
	for _, k := range []string{"Authorization", "Content-Type", "X-YAi-Client", "User-Agent"} {
		if v := r.Header.Get(k); v != "" {
			req.Header.Set(k, v)
		}
	}
	res, err := siteClient.Do(req)
	if err != nil {
		fail(w, 502, "upstream")
		return
	}
	defer res.Body.Close()
	ct := res.Header.Get("Content-Type")
	if !strings.Contains(ct, "json") { // a Cloudflare page instead of an answer
		fail(w, 502, "upstream")
		return
	}
	w.Header().Set("Content-Type", ct)
	w.Header().Set("Cache-Control", "no-store")
	if strings.Contains(r.Header.Get("Accept-Encoding"), "gzip") {
		w.Header().Set("Content-Encoding", "gzip")
		w.WriteHeader(res.StatusCode)
		z, _ := gzip.NewWriterLevel(w, gzip.BestSpeed)
		io.Copy(z, res.Body)
		z.Close()
		return
	}
	w.WriteHeader(res.StatusCode)
	io.Copy(w, res.Body)
}

func serveWeb() {
	if *webListen == "" {
		return
	}
	if *keep != "" {
		os.MkdirAll(*keep, 0o700)
		go func() { // versions nobody opens any more
			for {
				es, _ := os.ReadDir(*keep)
				for _, e := range es {
					if i, err := e.Info(); err == nil && time.Since(i.ModTime()) > 45*24*time.Hour {
						os.Remove(filepath.Join(*keep, e.Name()))
					}
				}
				time.Sleep(24 * time.Hour)
			}
		}()
	}
	l, err := net.Listen("tcp", *webListen)
	if err != nil {
		log.Printf("web: %v", err) // the streams go on without the pages
		return
	}
	log.Printf("msx-web on %s", *webListen)
	s := &http.Server{Handler: http.HandlerFunc(hPage), ReadHeaderTimeout: 10 * time.Second, WriteTimeout: 3 * time.Minute, IdleTimeout: 60 * time.Second, MaxHeaderBytes: 16 << 10, ErrorLog: log.New(io.Discard, "", 0)}
	go s.Serve(l)
}
