package main

import (
	"bytes"
	"compress/gzip"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
)

// Video does not go through this server: lists, guides and pictures only.
func TestNoVideo(t *testing.T) {
	*allowLo, *video = true, false
	ts := make([]byte, 188*40)
	for i := 0; i < len(ts); i += 188 {
		ts[i], ts[i+2] = 0x47, 17
	}
	var packed bytes.Buffer
	z := gzip.NewWriter(&packed)
	z.Write([]byte("<?xml version=\"1.0\"?><tv></tv>"))
	z.Close()
	files := map[string][]byte{
		"/list":  []byte("#EXTM3U\n#EXTINF:-1,A\nhttp://a.example/1\n"),
		"/logo":  append([]byte("\x89PNG\r\n\x1a\n"), 0, 0, 0, 13),
		"/guide": packed.Bytes(),
		"/ts":    ts,
		"/mixed": append([]byte(strings.Repeat("#EXTM3U\n", 20000)), ts...),
		"/film":  []byte("\x00\x00\x00\x18ftypmp42\x00\x00"),
	}
	up := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Range") != "" {
			t.Error("a range was asked for")
		}
		w.Write(files[r.URL.Path])
	}))
	defer up.Close()
	ask := func(p string) (int, string) {
		u, _ := url.Parse(up.URL + p)
		w := httptest.NewRecorder()
		r := httptest.NewRequest("GET", "/get", nil)
		r.Header.Set("Range", "bytes=1000-")
		relay(w, r, u, nil)
		return w.Code, w.Body.String()
	}
	for p, want := range map[string]string{"/list": "#EXTINF", "/logo": "PNG", "/guide": "<tv>"} {
		if code, body := ask(p); code != 200 || !strings.Contains(body, want) {
			t.Errorf("%s: %d %q", p, code, body)
		}
	}
	for _, p := range []string{"/ts", "/film"} {
		if code, _ := ask(p); code != 415 {
			t.Errorf("%s passed: %d", p, code)
		}
	}
	if _, body := ask("/mixed"); strings.ContainsRune(body, 0x47+0) && strings.ContainsRune(body, 0) {
		t.Error("video after text passed")
	}
	// the picture and conversion addresses are shut
	for _, h := range []func(http.ResponseWriter, *http.Request, string){onlyVideo(hTS), onlyVideo(hStart), onlyVideo(hProbe), hGet} {
		w := httptest.NewRecorder()
		h(w, httptest.NewRequest("GET", "/x?m=stream&u="+"aHR0cDovL2EuZXhhbXBsZS8x", nil), "s")
		if w.Code != 403 {
			t.Errorf("open: %d", w.Code)
		}
	}
}
