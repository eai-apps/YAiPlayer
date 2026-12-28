package app.yaiplayer.navi.backend.epg;

import app.yaiplayer.navi.backend.HttpFetcher;
import app.yaiplayer.navi.backend.Json;
import app.yaiplayer.navi.backend.ProviderException;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipInputStream;

import org.xml.sax.SAXException;

/**
 * The programme guide of the shell: XMLTV addresses are loaded one after another
 * in the background and answered to the page under the method names of the
 * desktop application, so the interface needs no code of its own for it.
 */
public final class EpgService {
    public static final class UnknownMethod extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private static final class Cancelled extends SAXException {
        private static final long serialVersionUID = 1L;
    }

    private static final class Job {
        final String url;
        final long id;
        final long from;
        final long to;
        final HttpFetcher.Cancellation cancellation = new HttpFetcher.Cancellation();
        volatile boolean cancelled;
        boolean running;
        boolean finished;
        String error;

        Job(String url, long id, long from, long to) {
            this.url = url;
            this.id = id;
            this.from = from;
            this.to = to;
        }
    }

    private static final int TIMEOUT_MS = 60_000;
    private static final long DAY = 86400L;
    /** Twice what a very large provider sends for two weeks; protects the storage of a small box. */
    private static final long MAX_PROGRAMMES = 1_500_000;
    private static final long MIN_FREE_BYTES = 200L * 1024 * 1024;
    private static final int KEPT_EVENTS = 200;

    private final EpgStore store;
    private final EpgSql sql;
    private final HttpFetcher fetcher;
    private final long readyAt;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(work -> {
        Thread thread = new Thread(work, "navi-guide");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private final Deque<Job> jobs = new ArrayDeque<Job>();
    private final Deque<Map<String, Object>> events = new ArrayDeque<Map<String, Object>>();
    private long sequence;
    private long nextId = 1;
    private boolean enabled = true;

    /** @param startDelayMs imports wait this long after the start, so the first screens are not slowed down. */
    public EpgService(EpgSql sql, HttpFetcher fetcher, long startDelayMs) {
        this.sql = sql;
        this.store = new EpgStore(sql);
        this.fetcher = fetcher;
        this.readyAt = System.nanoTime() / 1_000_000 + startDelayMs;
        worker.execute(() -> {
            pause();
            store.removeLeftovers();
        });
    }

    private void pause() {
        long left = readyAt - System.nanoTime() / 1_000_000;
        if (left <= 0) return;
        try {
            Thread.sleep(left);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------------------------------------------------------------- calls
    public Object call(String name, List<?> args) {
        switch (name) {
            case "fetchEpg": return fetch(EpgStore.clean(at(args, 0)), false, at(args, 1));
            case "forceFetchEpg": return fetch(EpgStore.clean(Collections.singletonList(at(args, 0))), true, at(args, 1));
            // The page does not hold a connection open for minutes: it starts the import and follows "progress".
            case "startEpgFetch": return begin(EpgStore.clean(at(args, 0)), Boolean.TRUE.equals(at(args, 1)), at(args, 2));
            case "cancelEpgFetch": return cancel(text(args, 0), at(args, 1));
            case "progress": return progress(number(at(args, 0), 0));
            case "checkEpgFreshness": return freshness(EpgStore.clean(at(args, 0)), number(at(args, 1), 12));
            case "updatedAt": {
                long latest = 0;
                for (String url : EpgStore.clean(at(args, 0))) latest = Math.max(latest, store.updatedAt(url));
                return latest * 1000;
            }
            case "getChannelPrograms": return programs(text(args, 0), map(at(args, 1)));
            case "getCurrentProgramsBatch": return current(EpgStore.clean(at(args, 0)), map(at(args, 1)));
            case "getEpgChannelMetadata": return metadata(EpgStore.clean(at(args, 0)), map(at(args, 1)));
            case "getEpgChannels": return allChannels();
            case "getEpgProgramsForChannels": return guide(map(at(args, 0)));
            case "getEpgProgramCoverage": return coverage(map(at(args, 0)));
            case "searchEpgPrograms": return search(text(args, 0), (int) number(at(args, 1), 50));
            case "searchEpgChannels": return searchChannels(text(args, 0), (int) number(at(args, 1), 50));
            case "getEpgMapping": return mapping(text(args, 0));
            case "getEpgMappingsBatch": return mappings(EpgStore.clean(at(args, 0)));
            case "setEpgMapping":
                if (text(args, 0).isEmpty() || text(args, 1).isEmpty()) return success(false);
                store.map(text(args, 0), text(args, 1), at(args, 2) instanceof String ? (String) at(args, 2) : null);
                return success(true);
            case "deleteEpgMapping":
                store.map(text(args, 0), null, null);
                return success(true);
            case "clearEpgData":
                cancelAll();
                inWorker(() -> store.remove(store.urls()));
                return success(true);
            case "clearEpgDataForSource": {
                String url = text(args, 0);
                cancel(url, null);
                inWorker(() -> store.remove(Collections.singletonList(url)));
                return success(true);
            }
            case "reconcileEpgSources": {
                List<String> keep = EpgStore.clean(at(args, 0));
                if (at(args, 1) instanceof Boolean) setEnabled((Boolean) at(args, 1));
                List<String> old = new ArrayList<String>();
                for (String url : store.urls()) if (!keep.contains(url)) old.add(url);
                synchronized (this) {
                    for (Job job : jobs) if (!keep.contains(job.url)) stop(job);
                }
                // Not waited for: a running import would hold the settings screen.
                if (!old.isEmpty()) worker.execute(() -> store.remove(old));
                return success(true);
            }
            case "setEpgEnabled":
                setEnabled(!Boolean.FALSE.equals(at(args, 0)));
                return null;
            default: throw new UnknownMethod();
        }
    }

    private void setEnabled(boolean value) {
        synchronized (this) {
            enabled = value;
        }
        if (!value) cancelAll();
    }

    private void inWorker(Runnable work) {
        try {
            worker.submit(work).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    // --------------------------------------------------------------- import
    private Object begin(List<String> urls, boolean force, Object window) {
        List<Object> fresh = Json.array();
        List<Object> ids = Json.array();
        for (Job job : enqueue(urls, force, window, fresh)) ids.add(Long.valueOf(job.id));
        Map<String, Object> out = Json.object();
        out.put("jobs", ids);
        out.put("skipped", fresh);
        return out;
    }

    private List<Job> enqueue(List<String> urls, boolean force, Object window, List<Object> fresh) {
        long now = System.currentTimeMillis() / 1000;
        Map<?, ?> days = map(window);
        long from = now - DAY * Math.max(1, Math.min(14, number(days.get("daysBack"), 3)));
        long to = now + DAY * Math.max(1, Math.min(21, number(days.get("daysAhead"), 7)));
        List<Job> own = new ArrayList<Job>();
        for (String url : urls) {
            if (!force && now - store.updatedAt(url) < 12 * 3600) {
                fresh.add(url);
                continue;
            }
            synchronized (this) {
                if (!enabled) break;
                Job job = null;
                for (Job other : jobs) if (other.url.equals(url) && !other.cancelled) job = other;
                if (job == null) {
                    job = new Job(url, nextId++, from, to);
                    jobs.add(job);
                    Map<String, Object> event = event(job, "queued");
                    event.put("queuePosition", Integer.valueOf(jobs.size()));
                    publish(event);
                    final Job next = job;
                    worker.execute(() -> run(next));
                }
                own.add(job);
            }
        }
        return own;
    }

    private Object fetch(List<String> urls, boolean force, Object window) {
        Map<String, Object> out = Json.object();
        if (urls.isEmpty()) {
            out.put("success", Boolean.FALSE);
            out.put("message", "No valid URLs provided");
            return out;
        }
        List<Object> fresh = Json.array();
        List<Job> own = enqueue(urls, force, window, fresh);
        List<String> errors = new ArrayList<String>();
        int cancelled = 0;
        for (Job job : own) {
            synchronized (this) {
                while (!job.finished) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                if (job.cancelled) cancelled++;
                else if (job.error != null) errors.add(job.error);
            }
        }
        int done = own.size() - cancelled - errors.size() + fresh.size();
        out.put("success", Boolean.valueOf(done > 0));
        out.put("skipped", fresh);
        if (!errors.isEmpty()) out.put("message", String.join("; ", errors));
        else if (done == 0) out.put("cancelled", Boolean.TRUE);
        return out;
    }

    private void run(Job job) {
        EpgStore.Import[] target = new EpgStore.Import[1];
        String error = null;
        try {
            pause();
            synchronized (this) {
                if (job.cancelled) return;
                job.running = true;
                publish(loading(job, 0, 0));
            }
            String scheme = job.url.toLowerCase(Locale.ROOT);
            if (!scheme.startsWith("http://") && !scheme.startsWith("https://")) throw new IOException("Only http and https guide addresses are supported");
            if (sql.freeBytes() < MIN_FREE_BYTES) throw new IOException("Not enough free storage for the programme guide");
            target[0] = store.new Import(job.url, job.from, job.to, MAX_PROGRAMMES, () -> report(job, target[0]));
            Throwable[] broken = new Throwable[1];
            try {
                fetcher.stream(job.url, null, TIMEOUT_MS, job.cancellation, (body, declared) -> {
                    try {
                        XmltvParser.parse(document(body), new CancellableSink(job, target[0]));
                    } catch (Cancelled e) {
                        throw new IOException("cancelled");
                    } catch (SAXException e) {
                        broken[0] = e;
                    }
                });
            } catch (ProviderException e) {
                // The connection broke after a usable part of the document arrived.
                if (job.cancelled || target[0].programmes == 0) throw e;
                broken[0] = e;
            }
            if (job.cancelled) return;
            // A damaged document must not take the place of a whole guide.
            if (broken[0] != null && (target[0].programmes < 100 || store.has(job.url))) {
                throw new IOException("The guide file is damaged: " + broken[0].getMessage());
            }
            if (broken[0] == null && target[0].programmes == 0 && target[0].channelCount() == 0 && !target[0].isGuide()) {
                throw new IOException("This address does not contain a programme guide");
            }
            synchronized (this) {
                Map<String, Object> event = loading(job, target[0].channelCount(), target[0].programmes);
                event.put("phase", "saving");
                publish(event);
            }
            target[0].finish(System.currentTimeMillis() / 1000);
        } catch (ProviderException e) {
            error = e.hasHttpStatus() ? "HTTP " + e.status : e.getMessage() + (e.code == null ? "" : " (" + e.code + ")");
        } catch (IOException | RuntimeException e) {
            error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        } catch (OutOfMemoryError e) {
            error = "Not enough memory for this programme guide";
        } finally {
            EpgStore.Import open = target[0];
            if (open != null && (error != null || job.cancelled)) {
                try {
                    open.abandon();
                } catch (RuntimeException ignored) {
                    // The leftovers go at the next start.
                }
            }
            synchronized (this) {
                job.error = error;
                job.finished = true;
                jobs.remove(job);
                Map<String, Object> event = event(job, job.cancelled ? "cancelled" : error != null ? "error" : "complete");
                if (!job.cancelled && error != null) event.put("error", error);
                if (open != null && error == null) event.put("stats", stats(open.channelCount(), open.programmes));
                publish(event);
                notifyAll();
            }
        }
    }

    private static final class CancellableSink implements XmltvParser.Sink {
        private final Job job;
        private final EpgStore.Import target;

        CancellableSink(Job job, EpgStore.Import target) {
            this.job = job;
            this.target = target;
        }

        @Override public void channel(XmltvParser.Channel channel) { target.channel(channel); }

        @Override public boolean wanted(long start, long stop) { return target.wanted(start, stop); }

        @Override public void programme(XmltvParser.Programme programme) throws SAXException {
            if (job.cancelled) throw new Cancelled();
            target.programme(programme);
        }
    }

    /** Guides come plain, as .gz or as .zip, whatever the address says. */
    static InputStream document(InputStream raw) throws IOException {
        InputStream in = new BufferedInputStream(raw, 64 * 1024);
        in.mark(4);
        int first = in.read();
        int second = in.read();
        in.reset();
        if (first == 0x1f && second == 0x8b) return new BufferedInputStream(new GZIPInputStream(in, 32 * 1024), 64 * 1024);
        if (first == 'P' && second == 'K') {
            ZipInputStream zip = new ZipInputStream(in);
            if (zip.getNextEntry() == null) throw new IOException("The archive is empty");
            return new BufferedInputStream(zip, 64 * 1024);
        }
        return in;
    }

    private long reportedAt;

    private void report(Job job, EpgStore.Import target) {
        long now = System.nanoTime() / 1_000_000;
        if (now - reportedAt < 500) return;
        reportedAt = now;
        synchronized (this) {
            publish(loading(job, target.channelCount(), target.programmes));
        }
    }

    private Object cancel(String url, Object id) {
        synchronized (this) {
            for (Job job : new ArrayList<Job>(jobs)) {
                if (job.url.equals(url) && (!(id instanceof Number) || ((Number) id).longValue() == job.id)) stop(job);
            }
        }
        return success(true);
    }

    private synchronized void cancelAll() {
        for (Job job : new ArrayList<Job>(jobs)) stop(job);
    }

    private void stop(Job job) {
        job.cancelled = true;
        job.cancellation.cancel();
    }

    // --------------------------------------------------------------- events
    private static Map<String, Object> event(Job job, String status) {
        Map<String, Object> event = Json.object();
        event.put("url", job.url);
        event.put("importId", Long.valueOf(job.id));
        event.put("status", status);
        return event;
    }

    private static Map<String, Object> loading(Job job, int channels, long programmes) {
        Map<String, Object> event = event(job, "loading");
        event.put("phase", "parsing");
        event.put("stats", stats(channels, programmes));
        return event;
    }

    private static Map<String, Object> stats(int channels, long programmes) {
        Map<String, Object> stats = Json.object();
        stats.put("totalChannels", Integer.valueOf(channels));
        stats.put("totalPrograms", Long.valueOf(programmes));
        return stats;
    }

    private void publish(Map<String, Object> event) {
        event.put("seq", Long.valueOf(++sequence));
        events.add(event);
        while (events.size() > KEPT_EVENTS) events.removeFirst();
    }

    private synchronized Object progress(long after) {
        List<Object> news = Json.array();
        for (Map<String, Object> event : events) if (((Long) event.get("seq")).longValue() > after) news.add(event);
        Map<String, Object> out = Json.object();
        out.put("events", news);
        out.put("last", Long.valueOf(sequence));
        out.put("active", Boolean.valueOf(!jobs.isEmpty()));
        return out;
    }

    private Object freshness(List<String> urls, long hours) {
        long now = System.currentTimeMillis() / 1000;
        List<Object> stale = Json.array();
        List<Object> fresh = Json.array();
        for (String url : urls) (now - store.updatedAt(url) < hours * 3600 ? fresh : stale).add(url);
        Map<String, Object> out = Json.object();
        out.put("staleUrls", stale);
        out.put("freshUrls", fresh);
        return out;
    }

    // -------------------------------------------------------------- lookups
    private static List<String> scope(Map<?, ?> options) {
        return EpgStore.clean(options.get("sourceUrls"));
    }

    private static long now(Map<?, ?> options) {
        Object value = options.get("nowMs");
        return (value instanceof Number ? ((Number) value).longValue() : System.currentTimeMillis()) / 1000;
    }

    private Object programs(String channel, Map<?, ?> options) {
        List<Object> out = Json.array();
        if (channel.isEmpty()) return out;
        long now = now(options);
        for (EpgStore.Program p : store.schedule(channel, scope(options), now - 15 * DAY, now + 22 * DAY)) out.add(program(p));
        return out;
    }

    private Object current(List<String> channels, Map<?, ?> options) {
        List<String> scope = scope(options);
        long now = now(options);
        Map<String, Object> out = Json.object();
        for (String channel : channels) {
            EpgStore.Program p = store.airing(channel, scope, now);
            out.put(channel, p == null ? null : program(p));
        }
        return out;
    }

    private Object metadata(List<String> channels, Map<?, ?> options) {
        List<String> scope = scope(options);
        Map<String, Object> out = Json.object();
        for (String channel : channels) {
            EpgStore.ChannelInfo info = store.info(channel, scope);
            out.put(channel, info == null ? null : channel(info));
        }
        return out;
    }

    private Object guide(Map<?, ?> window) {
        long from = number(window.get("fromMs"), 0) / 1000;
        long to = number(window.get("toMs"), 0) / 1000;
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        if (to <= from) return out;
        List<String> scope = scope(window);
        int left = 100;
        for (String channel : EpgStore.clean(window.get("channelIds"))) {
            if (left-- == 0) break;
            List<Object> list = Json.array();
            for (EpgStore.Program p : store.schedule(channel, scope, from, to)) list.add(program(p));
            out.put(channel, list);
        }
        return out;
    }

    private Object coverage(Map<?, ?> window) {
        long from = number(window.get("fromMs"), 0) / 1000;
        long to = number(window.get("toMs"), 0) / 1000;
        List<Object> out = Json.array();
        if (to <= from) return out;
        List<String> scope = scope(window);
        int left = 2000;
        for (String channel : EpgStore.clean(window.get("channelIds"))) {
            if (left-- == 0) break;
            if (store.covered(channel, scope, from, to)) out.add(channel);
        }
        return out;
    }

    private Object allChannels() {
        List<Object> channels = Json.array();
        for (EpgStore.ChannelInfo info : store.channels("", 50_000)) {
            Map<String, Object> row = Json.object();
            row.put("id", info.id);
            row.put("displayName", info.name);
            channels.add(row);
        }
        Map<String, Object> out = Json.object();
        out.put("channels", channels);
        out.put("programs", Json.array());
        return out;
    }

    private Object search(String term, int limit) {
        Map<String, String> names = new HashMap<String, String>();
        List<Object> out = Json.array();
        for (EpgStore.Program p : store.search(term, System.currentTimeMillis() / 1000, Math.max(1, Math.min(limit, 500)), names)) {
            Map<String, Object> row = program(p);
            row.put("channelName", names.get(p.channel));
            out.add(row);
        }
        return out;
    }

    private Object searchChannels(String term, int limit) {
        List<Object> out = Json.array();
        for (EpgStore.ChannelInfo info : store.channels(term, Math.max(1, Math.min(limit, 500)))) out.add(channel(info));
        return out;
    }

    private Object mapping(String key) {
        String target = store.mapping(key);
        if (target == null) return null;
        Map<String, Object> out = Json.object();
        out.put("id", Integer.valueOf(0));
        out.put("channelKey", key);
        out.put("epgChannelId", target);
        out.put("playlistId", null);
        return out;
    }

    private Object mappings(List<String> keys) {
        Map<String, Object> out = Json.object();
        for (String key : keys) {
            String target = store.mapping(key);
            if (target != null) out.put(key, target);
        }
        return out;
    }

    // --------------------------------------------------------------- shapes
    private static Map<String, Object> channel(EpgStore.ChannelInfo info) {
        Map<String, Object> out = Json.object();
        out.put("id", info.id);
        out.put("displayName", info.name);
        out.put("iconUrl", info.icon);
        return out;
    }

    private static Map<String, Object> program(EpgStore.Program p) {
        Map<String, Object> out = Json.object();
        out.put("start", XmltvTime.iso(p.start));
        out.put("stop", XmltvTime.iso(p.stop));
        out.put("channel", p.channel);
        out.put("title", p.title);
        out.put("desc", p.description);
        out.put("category", p.category);
        out.put("iconUrl", p.icon);
        out.put("rating", p.rating);
        out.put("episodeNum", p.episode);
        return out;
    }

    private static Map<String, Object> success(boolean value) {
        Map<String, Object> out = Json.object();
        out.put("success", Boolean.valueOf(value));
        return out;
    }

    private static Object at(List<?> args, int index) {
        return index < args.size() ? args.get(index) : null;
    }

    private static String text(List<?> args, int index) {
        Object value = at(args, index);
        return value instanceof String ? ((String) value).trim() : "";
    }

    private static Map<?, ?> map(Object value) {
        return value instanceof Map ? (Map<?, ?>) value : Collections.emptyMap();
    }

    private static long number(Object value, long fallback) {
        return value instanceof Number ? ((Number) value).longValue() : fallback;
    }
}
