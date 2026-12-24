package app.yaiplayer.navi.backend;

import java.net.URLEncoder;
import java.util.LinkedHashMap;
import java.util.Map;

/** The radio's lists for the page: stations from Radio Browser and the collections of the radio site. */
final class RadioCatalog {
    private static final String[] MIRRORS = {
        "https://de1.api.radio-browser.info", "https://de2.api.radio-browser.info",
        "https://fi1.api.radio-browser.info", "https://nl1.api.radio-browser.info", "https://at1.api.radio-browser.info",
    };
    private static final String CATALOG = "https://yaiplay-radio.pages.dev/catalog.json";
    private static final int KEPT = 24;

    private final HttpFetcher fetcher;
    private final Map<String, String> cache = new LinkedHashMap<String, String>(32, 0.75f, true) {
        private static final long serialVersionUID = 1L;
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > KEPT;
        }
    };

    RadioCatalog(HttpFetcher fetcher) {
        this.fetcher = fetcher;
    }

    String catalog() throws ProviderException {
        return once(CATALOG, new String[] { "" });
    }

    String search(Map<String, String> query) throws ProviderException {
        StringBuilder path = new StringBuilder("/json/stations/search?hidebroken=true&order=clickcount&reverse=true&limit=192");
        for (String name : new String[] { "tag", "name", "countrycode" }) {
            String value = query.get(name);
            if (value == null || value.trim().isEmpty() || value.length() > 100) continue;
            try {
                path.append('&').append(name).append('=').append(URLEncoder.encode(value.trim(), "UTF-8"));
            } catch (java.io.UnsupportedEncodingException e) {
                throw new IllegalStateException(e);
            }
        }
        return once(path.toString(), MIRRORS);
    }

    private String once(String path, String[] hosts) throws ProviderException {
        synchronized (cache) {
            String known = cache.get(path);
            if (known != null) return known;
        }
        ProviderException last = null;
        for (String host : hosts) {
            try {
                HttpFetcher.Result result = fetcher.get(host + path, HttpFetcher.headers("User-Agent", "YAiPlayer-Radio"), 9_000);
                if (result.status < 200 || result.status > 299 || result.body == null) continue;
                synchronized (cache) {
                    cache.put(path, result.body);
                }
                return result.body;
            } catch (ProviderException e) {
                last = e;
            }
        }
        if (last != null) throw last;
        throw new ProviderException("The radio list is not available", "ERR_RADIO");
    }
}
