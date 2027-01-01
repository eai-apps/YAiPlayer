// yai-msx-gateway: streams for the MSX client that a TV browser cannot open by itself.
//   - passes playlists, films and streams through (http inside an https page, bare IP addresses, odd ports);
//   - turns endless MPEG-TS (Astra and alike) and MKV into HLS or a clean TS. Video is copied, never re-encoded.
//
// Never an open proxy: every request carries a ticket of a signed-in account, checked with the MSX site.
package main

import (
	"bufio"
	"bytes"
	"compress/gzip"
	"context"
	"crypto/rand"
	"crypto/tls"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/http/cookiejar"
	"net/netip"
	"net/url"
	"os"
	"os/exec"
	"path"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
)

var (
	listen   = flag.String("listen", ":8445", "public address")
	inner    = flag.String("inner", "127.0.0.1:18890", "loopback address ffmpeg reads from")
	certFile = flag.String("cert", "", "certificate (empty: plain http, tests only)")
	keyFile  = flag.String("key", "", "key")
	checkURL = flag.String("check", "https://yai-msx.pages.dev/api/check", "ticket check")
	bin      = flag.String("bin", "/opt/yai-msx/bin", "folder with ffmpeg and ffprobe")
	tmp      = flag.String("tmp", "/run/yai-msx", "folder for short-lived segments")
	maxJobs  = flag.Int("jobs", 5, "ffmpeg processes at once")
	maxMB    = flag.Int64("maxmb", 160, "segments on disk at once, MB")
	allowLo  = flag.Bool("test-allow-loopback", false, "tests only")
	video    = flag.Bool("video", false, "let video pass through this server (the owner does not: tests only)")
)

const uaMain = "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36 YAiPlayer"
const uaVLC = "VLC/3.0.20 LibVLC/3.0.20"
const uaMAG = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 4 rev: 2721 Safari/533.3"

// ---- outgoing connections: public addresses only, checked after DNS ----

var ownIPs = map[netip.Addr]bool{}
var cgnat = netip.MustParsePrefix("100.64.0.0/10")

func badIP(a netip.Addr) bool {
	a = a.Unmap()
	if *allowLo && a.IsLoopback() {
		return false
	}
	return !a.IsGlobalUnicast() || a.IsPrivate() || a.IsLoopback() || a.IsLinkLocalUnicast() || cgnat.Contains(a) || ownIPs[a]
}

var dialer = &net.Dialer{Timeout: 10 * time.Second, KeepAlive: 30 * time.Second, Control: func(_, addr string, _ syscall.RawConn) error {
	ap, err := netip.ParseAddrPort(addr)
	if err != nil || badIP(ap.Addr()) {
		return errors.New("address not allowed")
	}
	return nil
}}

func dial(ctx context.Context, network, addr string) (net.Conn, error) {
	if h, _, _ := net.SplitHostPort(addr); *allowLo && strings.HasSuffix(h, ".test") {
		addr = "127.0.0.1:4180"
	}
	return dialer.DialContext(ctx, network, addr)
}

var client = &http.Client{
	Transport: &http.Transport{DialContext: dial, ForceAttemptHTTP2: false, MaxIdleConnsPerHost: 4, IdleConnTimeout: 40 * time.Second,
		ResponseHeaderTimeout: 20 * time.Second, TLSHandshakeTimeout: 10 * time.Second, DisableCompression: true,
		// Providers often run on expired or self-made certificates; every IPTV player accepts them.
		TLSClientConfig: &tls.Config{InsecureSkipVerify: true}},
	CheckRedirect: func(r *http.Request, via []*http.Request) error {
		if len(via) > 6 || (r.URL.Scheme != "http" && r.URL.Scheme != "https") {
			return errors.New("bad redirect")
		}
		if h := via[0].Header.Get("Range"); h != "" {
			r.Header.Set("Range", h)
		}
		return nil
	},
}

func target(raw string) (*url.URL, error) {
	u, err := url.Parse(strings.TrimSpace(raw))
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Hostname() == "" {
		return nil, errors.New("bad_url")
	}
	if a, e := netip.ParseAddr(u.Hostname()); e == nil && badIP(a) {
		return nil, errors.New("bad_url")
	}
	return u, nil
}

func fetch(ctx context.Context, u *url.URL, rng string) (*http.Response, error) {
	var res *http.Response
	for _, ua := range []string{uaMain, uaVLC} {
		req, err := http.NewRequestWithContext(ctx, "GET", u.String(), nil)
		if err != nil {
			return nil, err
		}
		req.Header.Set("User-Agent", ua)
		req.Header.Set("Accept", "*/*")
		if rng != "" {
			req.Header.Set("Range", rng)
		}
		if res, err = client.Do(req); err != nil {
			return nil, err
		}
		if res.StatusCode != 401 && res.StatusCode != 403 && res.StatusCode != 406 {
			break
		}
		if ua == uaMain {
			res.Body.Close()
		}
	}
	return res, nil
}

// ---- tickets ----

type seen struct {
	ok    bool
	until time.Time
}

var tickets = struct {
	sync.Mutex
	m map[string]seen
}{m: map[string]seen{}}

/** Returns the account's anonymous mark, or "". */
func account(r *http.Request) string {
	t := r.URL.Query().Get("t")
	if t == "" {
		t = r.Header.Get("X-Ticket")
	}
	p := strings.Split(t, ".")
	if len(p) != 3 || len(t) > 200 {
		return ""
	}
	exp, _ := strconv.ParseInt(p[0], 10, 64)
	if exp < time.Now().Unix() {
		return ""
	}
	tickets.Lock()
	s, hit := tickets.m[t]
	tickets.Unlock()
	if !hit || time.Now().After(s.until) {
		req, _ := http.NewRequestWithContext(r.Context(), "GET", *checkURL, nil)
		req.Header.Set("X-Ticket", t)
		res, err := (&http.Client{Timeout: 10 * time.Second}).Do(req)
		if err != nil {
			if hit && s.ok { // the check is briefly away: a ticket that was good a moment ago stays good
				return p[1]
			}
			return ""
		}
		res.Body.Close()
		s = seen{ok: res.StatusCode == 200, until: time.Now().Add(10 * time.Minute)}
		if !s.ok {
			s.until = time.Now().Add(20 * time.Second)
		}
		tickets.Lock()
		if len(tickets.m) > 5000 {
			tickets.m = map[string]seen{}
		}
		tickets.m[t] = s
		tickets.Unlock()
	}
	if !s.ok {
		return ""
	}
	return p[1]
}

func cors(w http.ResponseWriter) {
	h := w.Header()
	h.Set("Access-Control-Allow-Origin", "*")
	h.Set("Access-Control-Allow-Headers", "Range, X-Ticket, Content-Type")
	h.Set("Access-Control-Expose-Headers", "Content-Length, Content-Range, Accept-Ranges")
	h.Set("Access-Control-Max-Age", "86400")
	h.Set("X-Content-Type-Options", "nosniff")
	h.Set("Content-Security-Policy", "sandbox")
	h.Set("Referrer-Policy", "no-referrer")
}
func fail(w http.ResponseWriter, code int, s string) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	fmt.Fprintf(w, `{"error":{"code":%q}}`, s)
}
func send(w http.ResponseWriter, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	json.NewEncoder(w).Encode(v)
}
func need(fn func(http.ResponseWriter, *http.Request, string)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		cors(w)
		if r.Method == "OPTIONS" {
			w.WriteHeader(204)
			return
		}
		sub := account(r)
		if sub == "" {
			fail(w, 401, "ticket")
			return
		}
		fn(w, r, sub)
	}
}

func source(r *http.Request) (*url.URL, error) {
	b, err := base64.RawURLEncoding.DecodeString(r.URL.Query().Get("u"))
	if err != nil {
		return nil, errors.New("bad_url")
	}
	return target(string(b))
}

// ---- pass-through ----

var open = struct {
	sync.Mutex
	m map[string]int
}{m: map[string]int{}}

func enter(sub string, max int) bool {
	open.Lock()
	defer open.Unlock()
	if open.m[sub] >= max {
		return false
	}
	open.m[sub]++
	return true
}
func leave(sub string) {
	open.Lock()
	if open.m[sub]--; open.m[sub] <= 0 {
		delete(open.m, sub)
	}
	open.Unlock()
}

// screens holds the one stream that passes to each screen: a new one, or /stop, drops it. A television that
// forgets to close the old one would otherwise choke its own connection to us.
type passing struct {
	n    int
	drop func()
}

var screens = struct {
	sync.Mutex
	m map[string]*passing
}{m: map[string]*passing{}}

// drop ends the stream of a screen that is not newer than n.
func drop(key string, n int) {
	screens.Lock()
	defer screens.Unlock()
	if p := screens.m[key]; p != nil && p.n <= n {
		p.drop()
		delete(screens.m, key)
	}
}

// only registers a stream as the screen's one and returns the request to use for it.
func only(w http.ResponseWriter, r *http.Request, key string, n int) (*http.Request, func()) {
	ctx, cancel := context.WithCancel(r.Context())
	rc := http.NewResponseController(w)
	me := &passing{n: n, drop: func() {
		cancel()
		rc.SetWriteDeadline(time.Now()) // also frees a write that waits for a TV which reads no more
	}}
	drop(key, n)
	screens.Lock()
	screens.m[key] = me
	screens.Unlock()
	return r.WithContext(ctx), func() {
		screens.Lock()
		if screens.m[key] == me {
			delete(screens.m, key)
		}
		screens.Unlock()
		cancel()
	}
}

var uriAttr = regexp.MustCompile(`URI="([^"]+)"`)

func rewrite(text string, base *url.URL, link func(string) string) string {
	wrap := func(s string) string {
		u, err := base.Parse(s)
		if err != nil || (u.Scheme != "http" && u.Scheme != "https") {
			return s
		}
		return link(u.String())
	}
	lines := strings.Split(strings.ReplaceAll(text, "\r", ""), "\n")
	for i, l := range lines {
		if t := strings.TrimSpace(l); t == "" {
			continue
		} else if t[0] == '#' {
			lines[i] = uriAttr.ReplaceAllStringFunc(l, func(m string) string { return `URI="` + wrap(m[5:len(m)-1]) + `"` })
		} else {
			lines[i] = wrap(t)
		}
	}
	return strings.Join(lines, "\n")
}

func webPage(b []byte) bool {
	s := strings.ToLower(strings.TrimSpace(string(b[:min(len(b), 300)])))
	return strings.HasPrefix(s, "<!doctype html") || strings.HasPrefix(s, "<html") || strings.HasPrefix(s, "<head") || strings.HasPrefix(s, "<script")
}

var types = map[string]string{".mp4": "video/mp4", ".m4v": "video/mp4", ".mkv": "video/x-matroska", ".avi": "video/x-msvideo", ".ts": "video/mp2t", ".webm": "video/webm", ".mov": "video/quicktime"}

// ---- no video: only lists, guides, answers of a portal and pictures ----

const maxText, maxPicture = int64(300 << 20), int64(8 << 20)

func pictureHead(b []byte) bool {
	for _, m := range []string{"\x89PNG", "\xff\xd8\xff", "GIF8", "\x00\x00\x01\x00", "BM"} {
		if bytes.HasPrefix(b, []byte(m)) {
			return true
		}
	}
	return len(b) > 12 && string(b[:4]) == "RIFF" && string(b[8:12]) == "WEBP"
}

// textBytes: no video or sound container gets through a few hundred bytes without a control byte.
func textBytes(b []byte) bool {
	for _, c := range b {
		if c < 0x20 && c != '\t' && c != '\r' && c != '\n' && c != '\f' {
			return false
		}
	}
	return true
}

var errNotText = errors.New("not text")

type textOnly struct {
	r    io.Reader
	left int64
}

func (t *textOnly) Read(p []byte) (int, error) {
	n, err := t.r.Read(p)
	if t.left -= int64(n); t.left < 0 || !textBytes(p[:n]) {
		return 0, errNotText
	}
	return n, err
}

// lists sends on what is not video: a picture as it is, anything else only while it stays plain text.
func lists(w http.ResponseWriter, r *http.Request, res *http.Response) (int, int64) {
	if res.Header.Get("Content-Encoding") != "" {
		fail(w, 415, "video_off")
		return 415, 0
	}
	var br = bufio.NewReaderSize(res.Body, 64<<10)
	head, _ := br.Peek(512)
	h := w.Header()
	h.Set("Cache-Control", "no-store")
	var body io.Reader
	if pictureHead(head) {
		h.Set("Content-Type", http.DetectContentType(head))
		h.Set("Cache-Control", "private, max-age=86400")
		body = io.LimitReader(br, maxPicture)
	} else {
		if bytes.HasPrefix(head, []byte{0x1f, 0x8b}) { // a packed guide is opened here, so that it can be looked into
			z, err := gzip.NewReader(br)
			if err != nil {
				fail(w, 415, "video_off")
				return 415, 0
			}
			br = bufio.NewReaderSize(z, 64<<10)
			head, _ = br.Peek(512)
		}
		if webPage(head) {
			fail(w, 415, "web_page")
			return 415, 0
		}
		if !textBytes(head) {
			fail(w, 415, "video_off")
			return 415, 0
		}
		ct := "text/plain; charset=utf-8"
		if s := bytes.TrimSpace(head); len(s) > 0 && (s[0] == '{' || s[0] == '[') {
			ct = "application/json"
		}
		h.Set("Content-Type", ct)
		body = &textOnly{br, maxText}
	}
	h.Set("X-Content-Type-Options", "nosniff")
	w.WriteHeader(200)
	if r.Method == "HEAD" {
		return 200, 0
	}
	f, _ := r.Context().Value(flowKey{}).(*flow)
	return 200, pumpFlow(w, body, f)
}

func relay(w http.ResponseWriter, r *http.Request, u *url.URL, link func(string) string) (int, int64) {
	rng := r.Header.Get("Range")
	if !*video {
		rng = "" // a piece from the middle of a file cannot be told from anything
	}
	res, err := fetch(r.Context(), u, rng)
	if err != nil {
		fail(w, 502, "upstream")
		return 502, 0
	}
	defer res.Body.Close()
	if res.StatusCode >= 300 {
		fail(w, res.StatusCode, "http_"+strconv.Itoa(res.StatusCode))
		return res.StatusCode, 0
	}
	if !*video {
		return lists(w, r, res)
	}
	br := bufio.NewReaderSize(res.Body, 64<<10)
	head, _ := br.Peek(512)
	if webPage(head) {
		fail(w, 415, "web_page")
		return 415, 0
	}
	ct := strings.ToLower(res.Header.Get("Content-Type"))
	h := w.Header()
	h.Set("Cache-Control", "no-store")
	if link != nil && bytes.HasPrefix(bytes.TrimPrefix(bytes.TrimSpace(head), []byte("\xef\xbb\xbf")), []byte("#EXTM3U")) {
		body, _ := io.ReadAll(io.LimitReader(br, 4<<20))
		h.Set("Content-Type", "application/vnd.apple.mpegurl")
		n, _ := io.WriteString(w, rewrite(string(body), res.Request.URL, link))
		return 200, int64(n)
	}
	if t := types[strings.ToLower(path.Ext(u.Path))]; t != "" && !strings.HasPrefix(ct, "video/") {
		ct = t
	}
	if ct == "" || strings.Contains(ct, "html") || strings.Contains(ct, "javascript") || strings.Contains(ct, "svg") {
		ct = "application/octet-stream"
		if json.Valid(head) || len(head) > 0 && (head[0] == '{' || head[0] == '[') {
			ct = "application/json"
		}
	}
	h.Set("Content-Type", ct)
	if strings.HasPrefix(ct, "image/") { // logos and posters: once a day is enough
		h.Set("Cache-Control", "private, max-age=86400")
	}
	for _, k := range []string{"Content-Length", "Content-Range", "Accept-Ranges", "Content-Encoding"} {
		if v := res.Header.Get(k); v != "" {
			h.Set(k, v)
		}
	}
	w.WriteHeader(res.StatusCode)
	if r.Method == "HEAD" {
		return res.StatusCode, 0
	}
	f, _ := r.Context().Value(flowKey{}).(*flow)
	n := pumpFlow(w, br, f)
	return res.StatusCode, n
}

type flowKey struct{}
type flow struct{ in, out time.Duration }

func pump(w http.ResponseWriter, r io.Reader) int64 { return pumpFlow(w, r, nil) }

func pumpFlow(w http.ResponseWriter, r io.Reader, fl *flow) int64 {
	if fl == nil {
		fl = &flow{}
	}
	f, _ := w.(http.Flusher)
	buf := make([]byte, 64<<10)
	var total int64
	for {
		t := time.Now()
		n, err := r.Read(buf)
		fl.in += time.Since(t)
		if n > 0 {
			t = time.Now()
			m, e := w.Write(buf[:n])
			total += int64(m)
			if e == nil && f != nil {
				f.Flush()
			}
			fl.out += time.Since(t)
			if e != nil {
				return total
			}
		}
		if err != nil {
			return total
		}
	}
}

func hGet(w http.ResponseWriter, r *http.Request, sub string) {
	u, err := source(r)
	if err != nil {
		fail(w, 400, "bad_url")
		return
	}
	// logos from a slow site must never take the places of the picture
	stream := r.URL.Query().Get("m") == "stream"
	if stream && !*video {
		fail(w, 403, "video_off")
		return
	}
	lane, places := "i"+sub, 16
	if stream {
		lane, places = "s"+sub, 24
	}
	if !enter(lane, places) {
		log.Printf("get %s no free place, stream=%v", sub, stream)
		fail(w, 429, "too_fast")
		return
	}
	defer leave(lane)
	var link func(string) string
	if stream {
		t := url.QueryEscape(r.URL.Query().Get("t"))
		link = func(a string) string {
			return "/get?m=stream&t=" + t + "&u=" + base64.RawURLEncoding.EncodeToString([]byte(a))
		}
	}
	q := r.URL.Query()
	if d := q.Get("d"); d != "" && stream {
		n, _ := strconv.Atoi(q.Get("n"))
		var done func()
		r, done = only(w, r, sub+"/"+d, n)
		defer done()
	}
	f := &flow{}
	began := time.Now()
	st, n := relay(w, r.WithContext(context.WithValue(r.Context(), flowKey{}, f)), u, link)
	// who was slow: in = waiting for the provider, out = waiting for the TV
	if took := time.Since(began); stream && (st >= 400 || took > 4*time.Second) || n > 20<<20 {
		log.Printf("get %s status=%d kb=%d sec=%.1f in=%.1f out=%.1f %s", sub, st, n>>10, took.Seconds(), f.in.Seconds(), f.out.Seconds(), path.Ext(u.Path))
	}
}

// ---- portal ----

var actions = map[string]string{
	"stb": " handshake do_auth get_profile ", "account_info": " get_main_info ", "itv": " get_genres get_all_channels get_ordered_list create_link get_short_epg ",
	"vod": " get_categories get_ordered_list create_link ", "series": " get_categories get_ordered_list ", "epg": " get_simple_data_table ", "tv_archive": " create_link ",
}
var macRe = regexp.MustCompile(`(?i)^([0-9A-F]{2}:){5}[0-9A-F]{2}$`)
var tzRe = regexp.MustCompile(`[^\w/+-]`)

func hPortal(w http.ResponseWriter, r *http.Request, sub string) {
	var b struct {
		Api, Mac, Token, Tz string
		Params              map[string]any
	}
	if json.NewDecoder(io.LimitReader(r.Body, 64<<10)).Decode(&b) != nil || b.Params == nil {
		fail(w, 400, "bad_request")
		return
	}
	typ, act := fmt.Sprint(b.Params["type"]), fmt.Sprint(b.Params["action"])
	if !strings.Contains(actions[typ], " "+act+" ") || !macRe.MatchString(b.Mac) {
		fail(w, 400, "bad_action")
		return
	}
	js, at, code := ask(r.Context(), b.Api, b.Mac, b.Token, b.Tz, b.Params)
	if code != "" {
		st := 502
		if code == "bad_url" {
			st = 400
		}
		fail(w, st, code)
		return
	}
	send(w, map[string]any{"js": js, "api": at})
}

/** One portal request, the way a set-top box makes it. Returns "js", the address that answered, or an error code. */
func ask(ctx context.Context, api, mac, token, tz string, params map[string]any) (json.RawMessage, string, string) {
	u, err := target(api)
	if err != nil || !strings.HasSuffix(strings.ToLower(u.Path), ".php") {
		return nil, "", "bad_url"
	}
	q := url.Values{}
	for k, v := range params {
		if f, ok := v.(float64); ok {
			q.Set(k, strconv.FormatFloat(f, 'f', -1, 64))
		} else {
			q.Set(k, fmt.Sprint(v))
		}
	}
	q.Set("JsHttpRequest", "1-xml")
	u.RawQuery = q.Encode()
	if tz == "" {
		tz = "Europe/Berlin"
	}
	jar, _ := cookiejar.New(nil)
	c := *client
	c.Jar = jar
	c.Timeout = 60 * time.Second
	req, _ := http.NewRequestWithContext(ctx, "GET", u.String(), nil)
	req.Header.Set("User-Agent", uaMAG)
	req.Header.Set("X-User-Agent", "Model: MAG250; Link: WiFi")
	req.Header.Set("Cookie", "mac="+url.QueryEscape(strings.ToUpper(mac))+"; stb_lang=ru; timezone="+tzRe.ReplaceAllString(tz, ""))
	req.Header.Set("Referer", u.Scheme+"://"+u.Host+"/c/")
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+strings.NewReplacer("\r", "", "\n", "").Replace(token))
	}
	res, err := c.Do(req)
	if err != nil {
		return nil, "", "upstream"
	}
	defer res.Body.Close()
	if res.StatusCode != 200 {
		return nil, "", "portal_" + strconv.Itoa(res.StatusCode)
	}
	body, _ := io.ReadAll(io.LimitReader(res.Body, 60<<20))
	var a struct{ Js json.RawMessage }
	if json.Unmarshal(body, &a) != nil {
		if strings.Contains(strings.ToLower(string(body[:min(len(body), 400)])), "authorization failed") {
			return nil, "", "portal_refused"
		}
		return nil, "", "portal_answer"
	}
	if a.Js == nil {
		a.Js = json.RawMessage("null")
	}
	f := res.Request.URL
	return a.Js, f.Scheme + "://" + f.Host + f.Path, ""
}

// ---- guide of one portal channel: day tables, many pages each, gathered here instead of a hundred requests from the TV ----

/** Portals write numbers as numbers or as text. */
type text string

func (t *text) UnmarshalJSON(b []byte) error {
	var s string
	if json.Unmarshal(b, &s) == nil {
		*t = text(s)
	} else if len(b) > 0 && b[0] != '{' && b[0] != '[' && string(b) != "null" {
		*t = text(b)
	}
	return nil
}
func (t text) n() int { v, _ := strconv.Atoi(strings.TrimSpace(string(t))); return v }

type dayRow struct {
	Id, Name, Descr, Start_timestamp, Stop_timestamp, Time, Time_to, Mark_archive text
}
type dayPage struct {
	Total_items, Max_page_items text
	Data                        []dayRow
}
type guide struct {
	at   time.Time
	data []byte
}

var guides = struct {
	sync.Mutex
	m map[string]guide
}{m: map[string]guide{}}

func hGuide(w http.ResponseWriter, r *http.Request, sub string) {
	var b struct {
		Api, Mac, Token, Tz, Ch string
		Days                    []string
	}
	if json.NewDecoder(io.LimitReader(r.Body, 64<<10)).Decode(&b) != nil || !macRe.MatchString(b.Mac) || len(b.Ch) > 64 || len(b.Days) == 0 || len(b.Days) > 24 {
		fail(w, 400, "bad_request")
		return
	}
	key := strings.Join([]string{b.Api, b.Mac, b.Ch, strings.Join(b.Days, ",")}, "|")
	guides.Lock()
	g, hit := guides.m[key]
	guides.Unlock()
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	if hit && time.Since(g.at) < 20*time.Minute {
		w.Write(g.data)
		return
	}
	if !enter("g"+sub, 3) {
		fail(w, 429, "too_fast")
		return
	}
	defer leave("g" + sub)
	ctx, stop := context.WithTimeout(r.Context(), 45*time.Second)
	defer stop()
	var mu sync.Mutex
	var wg sync.WaitGroup
	rows, code, good := map[string]dayRow{}, "", 0
	gate := make(chan struct{}, 4)
	page := func(day string, n int) *dayPage {
		gate <- struct{}{}
		defer func() { <-gate }()
		js, _, c := ask(ctx, b.Api, b.Mac, b.Token, b.Tz, map[string]any{"type": "epg", "action": "get_simple_data_table", "ch_id": b.Ch, "date": day, "p": n})
		mu.Lock()
		defer mu.Unlock()
		if c != "" {
			code = c
			return nil
		}
		good++
		var p dayPage
		if json.Unmarshal(js, &p) != nil {
			return nil
		}
		for _, x := range p.Data {
			rows[string(x.Start_timestamp)+"|"+string(x.Time)] = x
		}
		return &p
	}
	for _, d := range b.Days {
		if len(d) != 10 {
			continue
		}
		wg.Add(1)
		go func() {
			defer wg.Done()
			p := page(d, 1)
			if p == nil || len(p.Data) == 0 {
				return
			}
			per := p.Max_page_items.n()
			if per <= 0 {
				per = len(p.Data)
			}
			for n := 2; n <= min((p.Total_items.n()+per-1)/per, 14); n++ {
				wg.Add(1)
				go func() { defer wg.Done(); page(d, n) }()
			}
		}()
	}
	wg.Wait()
	if good == 0 {
		fail(w, 502, code)
		return
	}
	out := make([][]any, 0, len(rows))
	for _, x := range rows {
		d := []rune(string(x.Descr))
		out = append(out, []any{x.Start_timestamp, x.Stop_timestamp, x.Name, string(d[:min(len(d), 400)]), x.Id, x.Mark_archive.n(), x.Time, x.Time_to})
	}
	data, _ := json.Marshal(map[string]any{"rows": out})
	if len(data) < 256<<10 && code == "" {
		guides.Lock()
		if len(guides.m) > 60 {
			guides.m = map[string]guide{}
		}
		guides.m[key] = guide{time.Now(), data}
		guides.Unlock()
	}
	w.Write(data)
}

// ---- what ffmpeg reads: a loopback address, so that all outgoing rules above hold for it too ----

type input struct {
	u    *url.URL
	live bool
}

var inputs = struct {
	sync.Mutex
	m map[string]*input
}{m: map[string]*input{}}

func randID() string { b := make([]byte, 16); rand.Read(b); return hex.EncodeToString(b) }

func addInput(u *url.URL, live bool) string {
	id := randID()
	inputs.Lock()
	inputs.m[id] = &input{u, live}
	inputs.Unlock()
	return id
}
func dropInput(id string) { inputs.Lock(); delete(inputs.m, id); inputs.Unlock() }

func hInner(w http.ResponseWriter, r *http.Request) {
	id := strings.Split(strings.TrimPrefix(r.URL.Path, "/in/"), "/")[0]
	inputs.Lock()
	in := inputs.m[id]
	inputs.Unlock()
	if in == nil {
		http.NotFound(w, r)
		return
	}
	u := in.u
	if s := r.URL.Query().Get("u"); s != "" {
		b, _ := base64.RawURLEncoding.DecodeString(s)
		v, err := target(string(b))
		if err != nil {
			http.NotFound(w, r)
			return
		}
		u = v
	}
	link := func(a string) string {
		ext := ".ts"
		if p, e := url.Parse(a); e == nil && strings.Contains(strings.ToLower(p.Path), ".m3u8") {
			ext = ".m3u8"
		}
		return "http://" + *inner + "/in/" + id + "/s" + ext + "?u=" + base64.RawURLEncoding.EncodeToString([]byte(a))
	}
	st, n := relay(w, r, u, link)
	// a live source that drops the line is picked up again without the viewer noticing
	for i := 0; in.live && st == 200 && w.Header().Get("Content-Type") != "application/vnd.apple.mpegurl" && w.Header().Get("Content-Length") == "" && n > 0 && i < 7 && r.Context().Err() == nil; i++ {
		select { // 0.4, 0.8, 1.6 ... 6 s: a source that keeps cutting is not hammered
		case <-r.Context().Done():
			return
		case <-time.After(min(400*time.Millisecond<<i, 6*time.Second)):
		}
		res, err := fetch(r.Context(), u, "")
		if err != nil {
			continue
		}
		if res.StatusCode == 200 {
			if n = pump(w, res.Body); n > 5<<20 {
				i = 0
			}
		}
		res.Body.Close()
		if n == 0 {
			n = 1
		}
	}
}

func inURL(id string, u *url.URL) string {
	ext := strings.ToLower(path.Ext(u.Path))
	if len(ext) < 2 || len(ext) > 5 {
		ext = ".ts"
	}
	return "http://" + *inner + "/in/" + id + "/x" + ext
}

// ---- probe ----

type stream struct {
	Kind  string `json:"kind"`
	Codec string `json:"codec"`
	W     int    `json:"w,omitempty"`
	H     int    `json:"h,omitempty"`
	Inter bool   `json:"inter,omitempty"`
	Ch    int    `json:"ch,omitempty"`
	Label string `json:"label,omitempty"`
}
type info struct {
	Format  string   `json:"format"`
	Dur     float64  `json:"dur"`
	Streams []stream `json:"streams"`
}

var probes = struct {
	sync.Mutex
	m map[string]*info
}{m: map[string]*info{}}

func hlsArgs(u *url.URL) []string {
	if strings.Contains(strings.ToLower(u.Path), ".m3u8") {
		return []string{"-allowed_extensions", "ALL", "-extension_picky", "0"}
	}
	return nil
}

/** A recording is read from its start in one go: one opening is enough, and its link may allow only one. */
func once(u *url.URL) []string {
	switch strings.ToLower(path.Ext(u.Path)) {
	case ".ts", ".mpg", ".mpeg", ".php":
		return []string{"-seekable", "0"}
	}
	return nil
}

func probe(ctx context.Context, u *url.URL, live bool) (*info, error) {
	k := u.String()
	probes.Lock()
	p := probes.m[k]
	probes.Unlock()
	if p != nil {
		return p, nil
	}
	id := addInput(u, false)
	defer dropInput(id)
	ctx, stop := context.WithTimeout(ctx, 25*time.Second)
	defer stop()
	size := "5000000"
	if live { // sound and picture show up in the first second or two; do not keep the viewer waiting
		size = "1500000"
	}
	args := append([]string{"-v", "error", "-analyzeduration", size, "-probesize", size}, append(hlsArgs(u), once(u)...)...)
	args = append(args, "-show_entries", "format=format_name,duration:stream=codec_type,codec_name,width,height,field_order,channels:stream_tags=language,title", "-of", "json", inURL(id, u))
	out, err := exec.CommandContext(ctx, filepath.Join(*bin, "ffprobe"), args...).Output()
	var j struct {
		Format  struct{ Format_name, Duration string }
		Streams []struct {
			Codec_type, Codec_name, Field_order string
			Width, Height, Channels             int
			Tags                                struct{ Language, Title string }
		}
	}
	if json.Unmarshal(out, &j) != nil || len(j.Streams) == 0 {
		if err == nil {
			err = errors.New("no streams")
		}
		return nil, err
	}
	p = &info{Format: j.Format.Format_name}
	if !live {
		p.Dur, _ = strconv.ParseFloat(j.Format.Duration, 64)
	}
	for _, s := range j.Streams {
		if s.Codec_type != "video" && s.Codec_type != "audio" && s.Codec_type != "subtitle" || s.Codec_name == "mjpeg" || s.Codec_name == "png" {
			continue
		}
		l := strings.TrimSpace(s.Tags.Title)
		if l == "" {
			l = s.Tags.Language
		}
		p.Streams = append(p.Streams, stream{Kind: s.Codec_type, Codec: s.Codec_name, W: s.Width, H: s.Height, Ch: s.Channels, Label: l,
			Inter: s.Field_order != "" && s.Field_order != "progressive" && s.Field_order != "unknown"})
	}
	probes.Lock()
	if len(probes.m) > 400 {
		probes.m = map[string]*info{}
	}
	probes.m[k] = p
	probes.Unlock()
	return p, nil
}

func (p *info) brief() string {
	s := p.Format
	for _, x := range p.Streams {
		if x.Kind != "subtitle" {
			s += " " + x.Codec
			if x.H > 0 {
				s += strconv.Itoa(x.H)
			}
		}
	}
	return s
}

func hProbe(w http.ResponseWriter, r *http.Request, sub string) {
	u, err := source(r)
	if err != nil {
		fail(w, 400, "bad_url")
		return
	}
	if !enter("p"+sub, 3) {
		fail(w, 429, "too_fast")
		return
	}
	defer leave("p" + sub)
	p, err := probe(r.Context(), u, r.URL.Query().Get("live") == "1")
	if err != nil {
		log.Printf("probe %s failed", sub)
		fail(w, 502, "probe")
		return
	}
	log.Printf("probe %s %s", sub, p.brief())
	send(w, p)
}

// ---- conversion ----

type job struct {
	served                atomic.Int64 // last piece the viewer took
	id, sub, dev, dir, in string
	cancel                context.CancelFunc
	last                  time.Time
	done                  chan struct{}
	film                  bool
}

var jobs = struct {
	sync.Mutex
	m map[string]*job
}{m: map[string]*job{}}

/** One screen, one conversion: a new channel ends the old one at once. */
func newJob(sub, dev string) (*job, context.Context, bool) {
	jobs.Lock()
	var old []*job
	n := 0
	for _, j := range jobs.m {
		if j.sub == sub && j.dev == dev {
			old = append(old, j)
		} else {
			n++
		}
	}
	jobs.Unlock()
	for _, j := range old {
		j.cancel()
		select {
		case <-j.done:
		case <-time.After(3 * time.Second):
		}
	}
	if n >= *maxJobs {
		return nil, nil, false
	}
	ctx, stop := context.WithCancel(context.Background())
	j := &job{id: randID(), sub: sub, dev: dev, cancel: stop, last: time.Now(), done: make(chan struct{})}
	jobs.Lock()
	jobs.m[j.id] = j
	jobs.Unlock()
	return j, ctx, true
}

/** A film is packed only a little ahead of the viewer: the disk is small, and a pause may last. */
func (j *job) pace(p *os.Process, exited chan struct{}) {
	held := false
	for {
		select {
		case <-exited:
			return
		case <-j.done:
			return
		case <-time.After(700 * time.Millisecond):
		}
		var n int64
		es, _ := os.ReadDir(j.dir)
		for _, e := range es {
			if k, err := strconv.ParseInt(strings.TrimSuffix(e.Name(), ".ts"), 10, 64); err == nil && k > j.served.Load() {
				if i, err := e.Info(); err == nil {
					n += i.Size()
				}
			}
		}
		if !held && n > 30<<20 {
			held = p.Signal(syscall.SIGSTOP) == nil
		} else if held && n < 14<<20 {
			held = p.Signal(syscall.SIGCONT) != nil
		}
	}
}
func (j *job) end() {
	j.cancel()
	jobs.Lock()
	delete(jobs.m, j.id)
	jobs.Unlock()
	dropInput(j.in)
	if j.dir != "" {
		os.RemoveAll(j.dir)
	}
	close(j.done)
}

func convArgs(r *http.Request, u *url.URL, in string, p *info, live bool) []string {
	q := r.URL.Query()
	a := []string{"-hide_banner", "-nostdin", "-loglevel", "error", "-threads", "1", "-fflags", "+genpts+discardcorrupt", "-analyzeduration", "1500000", "-probesize", "1500000"}
	if !live {
		if ss, _ := strconv.ParseFloat(q.Get("ss"), 64); ss > 0 {
			a = append(a, "-noaccurate_seek", "-ss", strconv.FormatFloat(ss, 'f', 2, 64))
		} else {
			a = append(a, once(u)...)
		}
		a = append(a, "-readrate", "1.15", "-readrate_initial_burst", "30")
	}
	a = append(a, hlsArgs(u)...)
	a = append(a, "-i", in, "-map", "0:v:0?")
	n, _ := strconv.Atoi(q.Get("a"))
	codec, i := "", 0
	for _, s := range p.Streams {
		if s.Kind == "audio" {
			if i == n || codec == "" {
				codec = s.Codec
			}
			i++
		}
	}
	if n < 0 || n >= i {
		n = 0
	}
	a = append(a, "-map", "0:a:"+strconv.Itoa(n)+"?", "-sn", "-dn", "-c:v", "copy")
	if codec != "" && strings.Contains(","+q.Get("ac")+",", ","+codec+",") {
		a = append(a, "-c:a", "copy")
	} else {
		a = append(a, "-c:a", "aac", "-b:a", "160k", "-ac", "2", "-ar", "48000", "-af", "aresample=async=1000")
	}
	return append(a, "-muxdelay", "0", "-muxpreload", "0", "-max_muxing_queue_size", "2048")
}

func command(ctx context.Context, args []string) *exec.Cmd {
	c := exec.CommandContext(ctx, filepath.Join(*bin, "ffmpeg"), args...)
	c.SysProcAttr = &syscall.SysProcAttr{Pdeathsig: syscall.SIGKILL}
	return c
}

var knownRe = regexp.MustCompile(`^[a-z0-9_]{1,16}(,[a-z0-9_]{1,16}){0,31}$`)

func known(r *http.Request) *info {
	q := r.URL.Query()
	if q.Get("live") == "1" || !knownRe.MatchString(q.Get("k")) {
		return nil
	}
	p := &info{Format: "known"}
	p.Dur, _ = strconv.ParseFloat(q.Get("kd"), 64)
	for _, c := range strings.Split(q.Get("k"), ",") {
		p.Streams = append(p.Streams, stream{Kind: "audio", Codec: c})
	}
	return p
}

func prepare(w http.ResponseWriter, r *http.Request, sub string) (*job, context.Context, *url.URL, *info, bool) {
	u, err := source(r)
	if err != nil {
		fail(w, 400, "bad_url")
		return nil, nil, nil, nil, false
	}
	live := r.URL.Query().Get("live") == "1"
	// the page already knows what the film is made of: its link may open only once, so it is not spent on asking again
	p := known(r)
	if p == nil {
		p, err = probe(r.Context(), u, live)
	}
	if err != nil {
		log.Printf("convert %s: source not readable", sub)
		fail(w, 502, "probe")
		return nil, nil, nil, nil, false
	}
	dev := r.URL.Query().Get("d")
	if len(dev) > 40 {
		dev = dev[:40]
	}
	j, ctx, ok := newJob(sub, dev)
	if !ok {
		fail(w, 503, "busy")
		return nil, nil, nil, nil, false
	}
	j.in = addInput(u, live)
	return j, ctx, u, p, true
}

/** Endless clean MPEG-TS for mpegts.js. */
func hTS(w http.ResponseWriter, r *http.Request, sub string) {
	j, ctx, u, p, ok := prepare(w, r, sub)
	if !ok {
		return
	}
	defer j.end()
	live := r.URL.Query().Get("live") == "1"
	c := command(ctx, append(convArgs(r, u, inURL(j.in, u), p, live), "-f", "mpegts", "-flush_packets", "1", "pipe:1"))
	var errb bytes.Buffer
	c.Stderr = &errb
	out, _ := c.StdoutPipe()
	if c.Start() != nil {
		fail(w, 500, "convert")
		return
	}
	go func() { // whoever goes first, the browser or the job, ends the other
		select {
		case <-r.Context().Done():
			j.cancel()
		case <-ctx.Done():
		}
	}()
	w.Header().Set("Content-Type", "video/mp2t")
	w.Header().Set("Cache-Control", "no-store")
	f, began := &flow{}, time.Now()
	n := pumpFlow(w, out, f)
	j.cancel()
	c.Wait()
	log.Printf("ts %s %s live=%v kb=%d sec=%.1f in=%.1f out=%.1f %s", sub, p.brief(), live, n>>10, time.Since(began).Seconds(), f.in.Seconds(), f.out.Seconds(), last(errb.String()))
}

func last(s string) string {
	l := strings.Split(strings.TrimSpace(s), "\n")
	t := l[len(l)-1]
	if strings.Contains(t, "http") { // never an address in the journal
		return "err"
	}
	return t[:min(len(t), 140)]
}

/** Starts an HLS conversion and answers with its address once it can be played. */
func hStart(w http.ResponseWriter, r *http.Request, sub string) {
	j, ctx, u, p, ok := prepare(w, r, sub)
	if !ok {
		return
	}
	live := r.URL.Query().Get("live") == "1"
	j.dir = filepath.Join(*tmp, j.id)
	j.film = !live
	os.MkdirAll(j.dir, 0o700)
	list := filepath.Join(j.dir, "i.m3u8")
	a := append(convArgs(r, u, inURL(j.in, u), p, live), "-f", "hls", "-hls_segment_type", "mpegts", "-hls_segment_filename", filepath.Join(j.dir, "%d.ts"))
	if live {
		a = append(a, "-hls_time", "2", "-hls_list_size", "8", "-hls_delete_threshold", "3", "-hls_flags", "delete_segments+omit_endlist+temp_file")
	} else {
		a = append(a, "-hls_time", "4", "-hls_list_size", "0", "-hls_playlist_type", "event", "-hls_flags", "temp_file")
	}
	c := command(ctx, append(a, list))
	var errb bytes.Buffer
	c.Stderr = &errb
	if c.Start() != nil {
		j.end()
		fail(w, 500, "convert")
		return
	}
	exited, began := make(chan struct{}), time.Now()
	if !live {
		go j.pace(c.Process, exited)
	}
	go func() {
		c.Wait()
		close(exited)
		if !live && ctx.Err() == nil { // a finished film stays until the viewer leaves
			<-ctx.Done()
		}
		log.Printf("hls %s %s live=%v sec=%.1f served=%d %s", sub, p.brief(), live, time.Since(began).Seconds(), j.served.Load(), last(errb.String()))
		j.end()
	}()
	for i := 0; i < 150; i++ {
		b, _ := os.ReadFile(list)
		if bytes.Count(b, []byte("#EXTINF")) >= 2 || bytes.Contains(b, []byte("#EXT-X-ENDLIST")) {
			send(w, map[string]any{"url": "/hls/" + j.id + "/i.m3u8", "dur": p.Dur, "streams": p.Streams})
			return
		}
		select {
		case <-exited:
			if _, e := os.Stat(list); e != nil {
				j.cancel()
				fail(w, 502, "convert")
				return
			}
		case <-r.Context().Done():
			j.cancel()
			return
		case <-time.After(200 * time.Millisecond):
		}
	}
	j.cancel()
	fail(w, 504, "timeout")
}

var fileRe = regexp.MustCompile(`^(i\.m3u8|\d+\.ts)$`)

/** The random name in the address is the key here: TV players cannot add anything to segment requests. */
func hFile(w http.ResponseWriter, r *http.Request) {
	cors(w)
	if r.Method == "OPTIONS" {
		w.WriteHeader(204)
		return
	}
	p := strings.Split(strings.TrimPrefix(r.URL.Path, "/hls/"), "/")
	if len(p) != 2 || !fileRe.MatchString(p[1]) {
		fail(w, 404, "not_found")
		return
	}
	jobs.Lock()
	j := jobs.m[p[0]]
	if j != nil {
		j.last = time.Now()
	}
	jobs.Unlock()
	if j == nil {
		fail(w, 404, "gone")
		return
	}
	f, err := os.Open(filepath.Join(j.dir, p[1]))
	if err != nil {
		fail(w, 404, "not_found")
		return
	}
	defer f.Close()
	w.Header().Set("Cache-Control", "no-store")
	if p[1] == "i.m3u8" {
		w.Header().Set("Content-Type", "application/vnd.apple.mpegurl")
		b, _ := io.ReadAll(f)
		w.Write(b)
		return
	}
	w.Header().Set("Content-Type", "video/mp2t")
	st, _ := f.Stat()
	http.ServeContent(w, r, "", st.ModTime(), f)
	if j.film { // what has been watched is not kept
		n, _ := strconv.Atoi(strings.TrimSuffix(p[1], ".ts"))
		j.served.Store(int64(n))
		for i := n - 6; i >= 0 && os.Remove(filepath.Join(j.dir, strconv.Itoa(i)+".ts")) == nil; i-- {
		}
	}
}

func hStop(w http.ResponseWriter, r *http.Request, sub string) {
	if d := r.URL.Query().Get("d"); d != "" {
		n, _ := strconv.Atoi(r.URL.Query().Get("n"))
		drop(sub+"/"+d, n)
	}
	jobs.Lock()
	if j := jobs.m[r.URL.Query().Get("j")]; j != nil && j.sub == sub {
		j.cancel()
	}
	jobs.Unlock()
	w.WriteHeader(204)
}

/** What the TV could not play, in words without addresses. */
func hLog(w http.ResponseWriter, r *http.Request, sub string) {
	var b struct{ Msg, Ua string }
	json.NewDecoder(io.LimitReader(r.Body, 4<<10)).Decode(&b)
	b.Msg = regexp.MustCompile(`https?://\S+`).ReplaceAllString(b.Msg, "<url>")
	log.Printf("client %s %.400q %.160q", sub, b.Msg, b.Ua)
	w.WriteHeader(204)
}

func janitor() {
	for range time.Tick(5 * time.Second) {
		var size int64
		var big *job
		var bigSize int64
		jobs.Lock()
		for _, j := range jobs.m {
			if j.dir == "" {
				continue
			}
			if time.Since(j.last) > 40*time.Second {
				j.cancel()
				continue
			}
			var n int64
			es, _ := os.ReadDir(j.dir)
			for _, e := range es {
				if i, err := e.Info(); err == nil {
					n += i.Size()
				}
			}
			size += n
			if n > bigSize {
				big, bigSize = j, n
			}
		}
		if size > *maxMB<<20 && big != nil {
			log.Printf("segments over the limit, ending one job")
			big.cancel()
		}
		jobs.Unlock()
	}
}

type certs struct {
	sync.Mutex
	at    time.Time
	mtime time.Time
	c     *tls.Certificate
}

/** The certificate belongs to yai-relay, which renews it; here it is only read. */
func (c *certs) get(*tls.ClientHelloInfo) (*tls.Certificate, error) {
	c.Lock()
	defer c.Unlock()
	if c.c == nil || time.Since(c.at) > time.Minute {
		c.at = time.Now()
		if st, err := os.Stat(*certFile); err == nil && !st.ModTime().Equal(c.mtime) {
			if k, err := tls.LoadX509KeyPair(*certFile, *keyFile); err == nil {
				c.c, c.mtime = &k, st.ModTime()
			} else {
				log.Printf("certificate: %v", err)
			}
		}
	}
	if c.c == nil {
		return nil, errors.New("no certificate")
	}
	return c.c, nil
}

func onlyVideo(fn func(http.ResponseWriter, *http.Request, string)) func(http.ResponseWriter, *http.Request, string) {
	return func(w http.ResponseWriter, r *http.Request, sub string) {
		if !*video {
			fail(w, 403, "video_off")
			return
		}
		fn(w, r, sub)
	}
}

func main() {
	flag.Parse()
	log.SetFlags(0)
	if as, err := net.InterfaceAddrs(); err == nil {
		for _, a := range as {
			if p, e := netip.ParsePrefix(a.String()); e == nil {
				ownIPs[p.Addr().Unmap()] = true
			}
		}
	}
	old, _ := filepath.Glob(filepath.Join(*tmp, "*"))
	for _, d := range old {
		if len(filepath.Base(d)) == 32 {
			os.RemoveAll(d)
		}
	}
	os.MkdirAll(*tmp, 0o700)
	go janitor()
	im := http.NewServeMux()
	im.HandleFunc("/in/", hInner)
	il, err := net.Listen("tcp", *inner)
	if err != nil {
		log.Fatal(err)
	}
	go http.Serve(il, im)

	m := http.NewServeMux()
	m.HandleFunc("/health", func(w http.ResponseWriter, r *http.Request) { cors(w); io.WriteString(w, "ok msx-gateway") })
	m.HandleFunc("/get", need(hGet))
	m.HandleFunc("/portal", need(hPortal))
	m.HandleFunc("/guide", need(hGuide))
	m.HandleFunc("/probe", need(onlyVideo(hProbe)))
	m.HandleFunc("/ts", need(onlyVideo(hTS)))
	m.HandleFunc("/start", need(onlyVideo(hStart)))
	m.HandleFunc("/stop", need(hStop))
	m.HandleFunc("/log", need(hLog))
	m.HandleFunc("/hls/", hFile)
	m.HandleFunc("/api/", hDoor)
	serveWeb()
	s := &http.Server{Addr: *listen, Handler: m, ReadHeaderTimeout: 15 * time.Second, IdleTimeout: 90 * time.Second, ErrorLog: log.New(io.Discard, "", 0)}
	log.Printf("msx-gateway on %s", *listen)
	if *certFile == "" {
		log.Fatal(s.ListenAndServe())
	}
	cs := &certs{}
	s.TLSConfig = &tls.Config{MinVersion: tls.VersionTLS12, GetCertificate: cs.get}
	log.Fatal(s.ListenAndServeTLS("", ""))
}
