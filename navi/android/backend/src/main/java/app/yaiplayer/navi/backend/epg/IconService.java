package app.yaiplayer.navi.backend.epg;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.xml.sax.SAXException;

import app.yaiplayer.navi.backend.HttpFetcher;

/**
 * Channel pictures for playlists that have none, or a dead one. They come from the reserve guides of the
 * main app. A guide names its channels first, so only that small part is downloaded, never the programmes.
 */
public final class IconService {
    /** The same reserve guides, in the same order, as in the main app. */
    static final String[] SOURCES = {
        "https://epgx.net/epg.xml.gz",
        "http://ru.epg.one/epg.xml.gz",
        "http://miptv.in.ua/xmlt/mlist_epg.xml.gz",
    };
    private static final long WEEK = 7L * 24 * 3600 * 1000;
    private static final long RETRY = 30L * 60 * 1000;
    private static final int MAX_ICONS = 60_000;

    private final HttpFetcher fetcher;
    private final File file;
    private final String[] sources;
    private final long startDelayMs;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(work -> {
        Thread thread = new Thread(work, "navi-icons");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private volatile Map<String, String> icons = new HashMap<String, String>();
    private boolean busy;
    private boolean read;
    private long triedAt;

    public IconService(HttpFetcher fetcher, File file, long startDelayMs) {
        this(fetcher, file, startDelayMs, SOURCES);
    }

    IconService(HttpFetcher fetcher, File file, long startDelayMs, String[] sources) {
        this.fetcher = fetcher;
        this.file = file;
        this.startDelayMs = startDelayMs;
        this.sources = sources;
    }

    /** What is known now. "ready" false: ask again later, the list is on its way. */
    public Map<String, Object> find(Collection<?> names) {
        boolean waiting = prepare();
        Map<String, String> known = icons;
        Map<String, Object> found = new LinkedHashMap<String, Object>();
        for (Object name : names) {
            if (!(name instanceof String) || found.size() >= 500) continue;
            String icon = known.get(key((String) name));
            if (icon == null) icon = known.get(plainKey((String) name));
            if (icon != null) found.put((String) name, icon);
        }
        Map<String, Object> answer = new LinkedHashMap<String, Object>();
        answer.put("ready", !waiting);
        answer.put("icons", found);
        return answer;
    }

    private synchronized boolean prepare() {
        if (busy) return true;
        long now = System.currentTimeMillis();
        boolean stale = icons.isEmpty() || now - file.lastModified() > WEEK;
        if (read && (!stale || now - triedAt < RETRY)) return false;
        busy = true;
        boolean first = !read;
        worker.execute(() -> {
            try {
                if (first) load();
                if (icons.isEmpty() || System.currentTimeMillis() - file.lastModified() > WEEK) {
                    synchronized (this) {
                        // What is on disk is good enough to answer with while a fresh list loads.
                        if (!icons.isEmpty()) busy = false;
                        read = true;
                        triedAt = System.currentTimeMillis();
                    }
                    if (startDelayMs > 0) Thread.sleep(startDelayMs);
                    download();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                // The list stays as it was.
            } finally {
                synchronized (this) {
                    busy = false;
                    read = true;
                }
            }
        });
        return true;
    }

    private static final class Enough extends RuntimeException {
        private static final long serialVersionUID = 1L;
        Enough() {
            super("enough", null, false, false);
        }
    }

    private void download() {
        Map<String, String> next = new HashMap<String, String>();
        for (String source : sources) {
            try {
                fetcher.stream(source, null, 20_000, null, (body, declared) -> {
                    try {
                        XmltvParser.parse(EpgService.document(body), new XmltvParser.Sink() {
                            @Override public void channel(XmltvParser.Channel channel) {
                                if (channel.icon == null || !channel.icon.startsWith("http") || channel.icon.length() > 400) return;
                                for (String name : channel.names) {
                                    if (next.size() >= MAX_ICONS) throw new Enough();
                                    put(next, key(name), channel.icon);
                                    put(next, plainKey(name), channel.icon);
                                }
                                if (channel.id != null) put(next, key(channel.id), channel.icon);
                            }

                            @Override public boolean wanted(long start, long stop) {
                                throw new Enough(); // the first programme: all channels are read
                            }

                            @Override public void programme(XmltvParser.Programme programme) {}
                        });
                    } catch (SAXException e) {
                        // What was read before the damage is used.
                    }
                });
            } catch (Enough e) {
                // As planned.
            } catch (Exception e) {
                // This guide is not reachable: the next one.
            }
        }
        if (next.isEmpty()) return;
        icons = next;
        save(next);
    }

    private static void put(Map<String, String> map, String key, String icon) {
        if (key.length() > 0 && !map.containsKey(key)) map.put(key, icon);
    }

    /** Letters and digits only: "Первый канал HD" and "первый_канал hd" are one channel. */
    static String key(String name) {
        StringBuilder out = new StringBuilder(name.length());
        String lower = name.toLowerCase(Locale.ROOT).replace('ё', 'е');
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '+') out.append(c);
        }
        return out.toString();
    }

    /** Without the marks of quality: the picture of the plain channel fits its HD version too. */
    static String plainKey(String name) {
        String plain = name.replaceAll("(?iu)(?<![\\p{L}\\p{N}])(uhd|fhd|qhd|hd|sd|4k|8k|hevc|h265|orig|original|50|\\d+p)(?![\\p{L}\\p{N}])", " ")
            .replaceAll("[\\[(][^\\])]*[\\])]", " ");
        String key = key(plain);
        return key.isEmpty() ? key(name) : key;
    }

    private void load() {
        if (!file.isFile()) return;
        Map<String, String> next = new HashMap<String, String>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                int tab = line.indexOf('\t');
                if (tab > 0) next.put(line.substring(0, tab), line.substring(tab + 1));
            }
            icons = next;
        } catch (IOException e) {
            // Loaded again from the guides.
        }
    }

    private void save(Map<String, String> all) {
        File part = new File(file.getPath() + ".part");
        try (BufferedWriter out = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(part), "UTF-8"))) {
            for (Map.Entry<String, String> one : all.entrySet()) {
                if (one.getValue().indexOf('\n') >= 0) continue;
                out.write(one.getKey() + "\t" + one.getValue() + "\n");
            }
        } catch (IOException e) {
            part.delete();
            return;
        }
        if (!part.renameTo(file)) {
            file.delete();
            part.renameTo(file);
        }
    }
}
