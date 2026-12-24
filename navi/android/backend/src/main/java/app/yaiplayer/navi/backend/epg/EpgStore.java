package app.yaiplayer.navi.backend.epg;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import org.xml.sax.SAXException;

/**
 * The stored guide. Every import writes its own set of tables and takes the
 * place of the previous one in a single step, so a guide being loaded never
 * locks or empties the one on screen, and an interrupted import leaves nothing.
 */
final class EpgStore {
    static final class Program {
        String channel;
        long start;
        long stop;
        String title;
        String description;
        String category;
        String icon;
        String rating;
        String episode;
    }

    static final class ChannelInfo {
        String id;
        String name;
        String icon;
    }

    private static final class Source {
        final String url;
        final int set;

        Source(String url, int set) {
            this.url = url;
            this.set = set;
        }
    }

    private static final class Match {
        final int set;
        final long channel;

        Match(int set, long channel) {
            this.set = set;
            this.channel = channel;
        }
    }

    private static final String COLUMNS = "start,stop,title,descr,category,icon,rating,episode";
    private static final int CACHE_LIMIT = 20_000;
    private static final long DAY = 86400L;

    private final EpgSql sql;
    /** Lookup key + scope → matching channels, until the stored guide changes. */
    private final Map<String, List<Match>> matches = new HashMap<String, List<Match>>();
    private volatile List<Source> sources = Collections.emptyList();
    private final Map<String, String> mappings = new HashMap<String, String>();

    EpgStore(EpgSql sql) {
        this.sql = sql;
        sql.execute("CREATE TABLE IF NOT EXISTS sources(url TEXT PRIMARY KEY, live INTEGER NOT NULL DEFAULT 0, updated INTEGER NOT NULL DEFAULT 0, channels INTEGER NOT NULL DEFAULT 0, programmes INTEGER NOT NULL DEFAULT 0)");
        sql.execute("CREATE TABLE IF NOT EXISTS sets(id INTEGER PRIMARY KEY AUTOINCREMENT)");
        sql.execute("CREATE TABLE IF NOT EXISTS mapping(channel TEXT PRIMARY KEY, target TEXT NOT NULL, playlist TEXT)");
        sql.read("SELECT channel,target FROM mapping", new EpgSql.Reader() {
            @Override public boolean row(EpgSql.Row row) {
                mappings.put(row.text(0), row.text(1));
                return true;
            }
        });
        reload();
    }

    /** Sets no source points at: an import the device was switched off during. Called off the start-up path. */
    void removeLeftovers() {
        final List<Integer> all = new ArrayList<Integer>();
        sql.read("SELECT id FROM sets WHERE id NOT IN (SELECT live FROM sources)", new EpgSql.Reader() {
            @Override public boolean row(EpgSql.Row row) {
                all.add((int) row.number(0));
                return true;
            }
        });
        for (int id : all) drop(id);
    }

    private synchronized void reload() {
        final List<Source> next = new ArrayList<Source>();
        sql.read("SELECT url,live FROM sources WHERE live>0 ORDER BY rowid", new EpgSql.Reader() {
            @Override public boolean row(EpgSql.Row row) {
                next.add(new Source(row.text(0), (int) row.number(1)));
                return true;
            }
        });
        sources = next;
        matches.clear();
    }

    // ------------------------------------------------------------ importing
    final class Import implements XmltvParser.Sink {
        private static final int BATCH = 400;
        private final String url;
        private final long from;
        private final long to;
        private final long limit;
        private final Runnable progress;
        private final int set;
        private final Map<String, Long> numbers = new HashMap<String, Long>();
        private final Map<String, XmltvParser.Channel> channels = new LinkedHashMap<String, XmltvParser.Channel>();
        private EpgSql.Insert insert;
        private int open;
        private boolean unknownEnds;
        long programmes;

        Import(String url, long from, long to, long limit, Runnable progress) {
            this.url = url;
            this.from = from;
            this.to = to;
            this.limit = limit;
            this.progress = progress;
            final int[] id = new int[1];
            sql.execute("INSERT INTO sets DEFAULT VALUES");
            sql.read("SELECT MAX(id) FROM sets", new EpgSql.Reader() {
                @Override public boolean row(EpgSql.Row row) {
                    id[0] = (int) row.number(0);
                    return false;
                }
            });
            set = id[0];
            sql.execute("CREATE TABLE prog_" + set + "(channel INTEGER NOT NULL,start INTEGER NOT NULL,stop INTEGER NOT NULL,title TEXT NOT NULL,descr TEXT,category TEXT,icon TEXT,rating TEXT,episode TEXT,PRIMARY KEY(channel,start)) WITHOUT ROWID");
            sql.execute("CREATE TABLE chan_" + set + "(num INTEGER PRIMARY KEY,id TEXT NOT NULL,name TEXT NOT NULL,icon TEXT)");
            sql.execute("CREATE TABLE keys_" + set + "(name TEXT NOT NULL,kind INTEGER NOT NULL,num INTEGER NOT NULL,PRIMARY KEY(name,kind)) WITHOUT ROWID");
            insert = sql.insert("INSERT OR REPLACE INTO prog_" + set + "(channel," + COLUMNS + ") VALUES(?,?,?,?,?,?,?,?,?)");
        }

        @Override
        public boolean wanted(long start, long stop) {
            return start < to && (stop == 0 ? start + DAY : stop) > from;
        }

        @Override
        public void channel(XmltvParser.Channel channel) {
            XmltvParser.Channel known = channels.get(channel.id);
            if (known == null) {
                channels.put(channel.id, channel);
            } else {
                known.names.addAll(channel.names);
                if (known.icon == null) known.icon = channel.icon;
            }
        }

        @Override
        public void programme(XmltvParser.Programme p) throws SAXException {
            if (programmes >= limit) return;
            Long number = numbers.get(p.channel);
            if (number == null) {
                number = Long.valueOf(numbers.size() + 1);
                numbers.put(p.channel, number);
            }
            if (open == 0) sql.begin();
            insert.run(number, p.start, p.stop, p.title, p.description, p.category, p.icon, p.rating, p.episode);
            if (p.stop == 0) unknownEnds = true;
            programmes++;
            if (++open >= BATCH) flush();
        }

        private void flush() {
            if (open == 0) return;
            sql.commit();
            open = 0;
            progress.run();
        }

        /** The document described channels, even if none has a programme in the window. */
        boolean isGuide() {
            return !channels.isEmpty();
        }

        int channelCount() {
            return numbers.size();
        }

        /** The new guide takes the place of the old one. */
        void finish(long now) {
            flush();
            insert.close();
            insert = null;
            if (unknownEnds) {
                String p = "prog_" + set;
                sql.execute("UPDATE " + p + " SET stop=COALESCE((SELECT MIN(n.start) FROM " + p + " n WHERE n.channel=" + p + ".channel AND n.start>" + p + ".start),start+3600) WHERE stop=0");
            }
            sql.begin();
            boolean done = false;
            EpgSql.Insert chan = sql.insert("INSERT INTO chan_" + set + "(num,id,name,icon) VALUES(?,?,?,?)");
            EpgSql.Insert key = sql.insert("INSERT OR IGNORE INTO keys_" + set + "(name,kind,num) VALUES(?,?,?)");
            try {
                long next = numbers.size();
                // Channels with programmes first: they win a shared name over the empty ones.
                for (int pass = 0; pass < 2; pass++) {
                    Collection<String> ids = pass == 0 ? numbers.keySet() : channels.keySet();
                    for (String id : ids) {
                        if (pass == 1 && numbers.containsKey(id)) continue;
                        long num = pass == 0 ? numbers.get(id) : ++next;
                        XmltvParser.Channel c = channels.get(id);
                        List<String> names = c == null || c.names.isEmpty() ? Collections.singletonList(id) : c.names;
                        chan.run(num, id, names.get(0), c == null ? null : c.icon);
                        key.run(lower(id), 0, num);
                        for (String name : names) {
                            key.run(lower(name), 1, num);
                            String plain = plain(name);
                            if (plain != null) key.run(plain, 2, num);
                        }
                        String plain = plain(id);
                        if (plain != null) key.run(plain, 3, num);
                    }
                }
                done = true;
            } finally {
                chan.close();
                key.close();
                if (done) sql.commit();
                else sql.rollback();
            }
            int previous = setOf(url);
            // Nothing in the window: the provider's document is out of date, the stored guide stays.
            boolean replace = programmes > 0 || previous == 0;
            sql.begin();
            sql.execute("INSERT OR IGNORE INTO sources(url) VALUES(?)", url);
            if (replace) sql.execute("UPDATE sources SET live=?,updated=?,channels=?,programmes=? WHERE url=?", set, now, numbers.size(), programmes, url);
            else sql.execute("UPDATE sources SET updated=? WHERE url=?", now, url);
            sql.commit();
            reload();
            drop(replace ? previous : set);
        }

        void abandon() {
            if (open > 0) sql.rollback();
            open = 0;
            if (insert != null) insert.close();
            insert = null;
            drop(set);
        }
    }

    boolean has(String url) {
        return setOf(url) != 0;
    }

    private int setOf(String url) {
        for (Source source : sources) if (source.url.equals(url)) return source.set;
        return 0;
    }

    private void drop(int set) {
        if (set <= 0) return;
        // Readers may still hold a match of this set for a moment: they answer "nothing", see read().
        sql.execute("DROP TABLE IF EXISTS prog_" + set);
        sql.execute("DROP TABLE IF EXISTS chan_" + set);
        sql.execute("DROP TABLE IF EXISTS keys_" + set);
        sql.execute("DELETE FROM sets WHERE id=?", set);
    }

    void remove(Collection<String> urls) {
        List<Integer> old = new ArrayList<Integer>();
        for (String url : urls) {
            int set = setOf(url);
            if (set > 0) old.add(set);
            sql.execute("DELETE FROM sources WHERE url=?", url);
        }
        reload();
        for (int set : old) drop(set);
    }

    /** Every url the store knows, imported or not. */
    List<String> urls() {
        final List<String> urls = new ArrayList<String>();
        sql.read("SELECT url FROM sources", new EpgSql.Reader() {
            @Override public boolean row(EpgSql.Row row) {
                urls.add(row.text(0));
                return true;
            }
        });
        return urls;
    }

    long updatedAt(String url) {
        final long[] at = new long[1];
        sql.read("SELECT updated FROM sources WHERE url=? AND live>0", new EpgSql.Reader() {
            @Override public boolean row(EpgSql.Row row) {
                at[0] = row.number(0);
                return false;
            }
        }, url);
        return at[0];
    }

    // -------------------------------------------------------------- reading
    /** A set can be replaced between resolving a channel and reading it. */
    private void read(String query, EpgSql.Reader reader, Object... values) {
        try {
            sql.read(query, reader, values);
        } catch (RuntimeException e) {
            if (e.getMessage() == null || !e.getMessage().contains("no such table")) throw e;
        }
    }

    private List<Match> resolve(String key, List<String> scope) {
        String wanted;
        synchronized (this) {
            wanted = mappings.get(key);
        }
        if (wanted == null) wanted = key;
        String cacheKey = scope.toString() + '\n' + wanted;
        List<Source> current = sources;
        synchronized (this) {
            List<Match> known = matches.get(cacheKey);
            if (known != null) return known;
        }
        List<Match> found = new ArrayList<Match>(2);
        String low = lower(wanted);
        String plain = plain(wanted);
        for (Source source : ordered(current, scope)) {
            final long[] best = {Long.MAX_VALUE, 0};
            EpgSql.Reader reader = new EpgSql.Reader() {
                @Override public boolean row(EpgSql.Row row) {
                    if (row.number(0) < best[0]) {
                        best[0] = row.number(0);
                        best[1] = row.number(1);
                    }
                    return true;
                }
            };
            read("SELECT kind,num FROM keys_" + source.set + " WHERE name=? AND kind<2", reader, low);
            if (best[1] == 0 && plain != null) read("SELECT kind,num FROM keys_" + source.set + " WHERE name=? AND kind>=2", reader, plain);
            if (best[1] != 0) found.add(new Match(source.set, best[1]));
        }
        synchronized (this) {
            if (current == sources) {
                if (matches.size() >= CACHE_LIMIT) matches.clear();
                matches.put(cacheKey, found);
            }
        }
        return found;
    }

    private static List<Source> ordered(List<Source> all, List<String> scope) {
        if (scope.isEmpty()) return all;
        List<Source> result = new ArrayList<Source>();
        for (String url : scope) for (Source source : all) if (source.url.equals(url)) result.add(source);
        return result;
    }

    private static Program program(String channel, EpgSql.Row row) {
        Program p = new Program();
        p.channel = channel;
        p.start = row.number(0);
        p.stop = row.number(1);
        p.title = row.text(2);
        p.description = row.text(3);
        p.category = row.text(4);
        p.icon = row.text(5);
        p.rating = row.text(6);
        p.episode = row.text(7);
        return p;
    }

    List<Program> schedule(final String key, List<String> scope, long from, long to) {
        for (Match match : resolve(key, scope)) {
            final List<Program> result = new ArrayList<Program>();
            // A programme running at the window's start began before it.
            read("SELECT " + COLUMNS + " FROM prog_" + match.set + " WHERE channel=? AND start<? AND start>? AND stop>? ORDER BY start LIMIT 3000", new EpgSql.Reader() {
                @Override public boolean row(EpgSql.Row row) {
                    result.add(program(key, row));
                    return true;
                }
            }, match.channel, to, from - DAY, from);
            if (!result.isEmpty()) return withoutOverlaps(result);
        }
        return Collections.emptyList();
    }

    /** Providers leave rows of an older schedule under a newer one: a programme ends where the next begins. */
    private static List<Program> withoutOverlaps(List<Program> list) {
        for (int i = 0; i + 1 < list.size(); i++) {
            Program p = list.get(i);
            long next = list.get(i + 1).start;
            if (p.stop > next) p.stop = next;
        }
        return list;
    }

    Program airing(final String key, List<String> scope, final long at) {
        for (Match match : resolve(key, scope)) {
            final Program[] found = new Program[1];
            read("SELECT " + COLUMNS + " FROM prog_" + match.set + " WHERE channel=? AND start<=? ORDER BY start DESC LIMIT 1", new EpgSql.Reader() {
                @Override public boolean row(EpgSql.Row row) {
                    if (row.number(1) > at) found[0] = program(key, row);
                    return false;
                }
            }, match.channel, at);
            if (found[0] != null) return found[0];
        }
        return null;
    }

    boolean covered(String key, List<String> scope, long from, long to) {
        for (Match match : resolve(key, scope)) {
            final boolean[] found = new boolean[1];
            read("SELECT 1 FROM prog_" + match.set + " WHERE channel=? AND start<? AND start>? AND stop>? LIMIT 1", new EpgSql.Reader() {
                @Override public boolean row(EpgSql.Row row) {
                    found[0] = true;
                    return false;
                }
            }, match.channel, to, from - DAY, from);
            if (found[0]) return true;
        }
        return false;
    }

    ChannelInfo info(String key, List<String> scope) {
        for (Match match : resolve(key, scope)) {
            final ChannelInfo[] found = new ChannelInfo[1];
            read("SELECT id,name,icon FROM chan_" + match.set + " WHERE num=?", new EpgSql.Reader() {
                @Override public boolean row(EpgSql.Row row) {
                    found[0] = channelInfo(row);
                    return false;
                }
            }, match.channel);
            if (found[0] != null) return found[0];
        }
        return null;
    }

    private static ChannelInfo channelInfo(EpgSql.Row row) {
        ChannelInfo info = new ChannelInfo();
        info.id = row.text(0);
        info.name = row.text(1);
        info.icon = row.text(2);
        return info;
    }

    /** SQLite folds only Latin letters, so names are compared here. */
    List<ChannelInfo> channels(String term, final int limit) {
        final String wanted = lower(term);
        final Map<String, ChannelInfo> result = new LinkedHashMap<String, ChannelInfo>();
        for (Source source : sources) {
            read("SELECT id,name,icon FROM chan_" + source.set + " ORDER BY name", new EpgSql.Reader() {
                @Override public boolean row(EpgSql.Row row) {
                    if (wanted.isEmpty() || lower(row.text(1)).contains(wanted) || lower(row.text(0)).contains(wanted)) {
                        if (!result.containsKey(row.text(0))) result.put(row.text(0), channelInfo(row));
                    }
                    return result.size() < limit;
                }
            });
        }
        return new ArrayList<ChannelInfo>(result.values());
    }

    /** Programmes on air or coming whose title has the text, soonest first, with the channel's name. */
    List<Program> search(String term, long now, int limit, Map<String, String> names) {
        final String wanted = lower(term);
        if (wanted.length() < 2) return Collections.emptyList();
        final List<Program> found = new ArrayList<Program>();
        final Map<Program, Object> origin = new HashMap<Program, Object>();
        for (final Source source : sources) {
            read("SELECT " + COLUMNS + ",channel FROM prog_" + source.set + " WHERE stop>?", new EpgSql.Reader() {
                @Override public boolean row(EpgSql.Row row) {
                    if (!lower(row.text(2)).contains(wanted)) return true;
                    Program p = program("", row);
                    found.add(p);
                    origin.put(p, new Match(source.set, row.number(8)));
                    return found.size() < 5000;
                }
            }, now);
        }
        Collections.sort(found, new Comparator<Program>() {
            @Override public int compare(Program a, Program b) {
                return Long.compare(a.start, b.start);
            }
        });
        List<Program> result = new ArrayList<Program>(found.subList(0, Math.min(limit, found.size())));
        for (final Program p : result) {
            Match match = (Match) origin.get(p);
            final ChannelInfo[] info = new ChannelInfo[1];
            read("SELECT id,name,icon FROM chan_" + match.set + " WHERE num=?", new EpgSql.Reader() {
                @Override public boolean row(EpgSql.Row row) {
                    info[0] = channelInfo(row);
                    return false;
                }
            }, match.channel);
            if (info[0] == null) continue;
            p.channel = info[0].id;
            names.put(info[0].id, info[0].name);
        }
        return result;
    }

    // ------------------------------------------------------------- mappings
    synchronized String mapping(String key) {
        return mappings.get(key);
    }

    synchronized void map(String key, String target, String playlist) {
        if (target == null) {
            sql.execute("DELETE FROM mapping WHERE channel=?", key);
            mappings.remove(key);
        } else {
            sql.execute("INSERT OR REPLACE INTO mapping(channel,target,playlist) VALUES(?,?,?)", key, target, playlist);
            mappings.put(key, target);
        }
    }

    // ---------------------------------------------------------------- names
    static String lower(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static final Pattern QUALITY = Pattern.compile("(?<![\\p{L}\\p{N}])(?:uhd|fhd|qhd|hd|sd|4k|8k|hevc|h ?265|h ?264|50 ?fps|60 ?fps|1080p?|720p?|orig|original|backup|резерв|dub)(?![\\p{L}\\p{N}])");
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}+]+");

    /** A name without quality marks and punctuation: "Первый канал HD" and "Первый канал" are one channel, "+2" is another. */
    static String plain(String name) {
        String text = lower(name).replace('ё', 'е');
        text = SEPARATORS.matcher(QUALITY.matcher(SEPARATORS.matcher(text).replaceAll(" ")).replaceAll(" ")).replaceAll("");
        return text.length() < 2 ? null : text;
    }

    static List<String> clean(Object raw) {
        if (!(raw instanceof List)) return Collections.emptyList();
        LinkedHashSet<String> result = new LinkedHashSet<String>();
        for (Object item : (List<?>) raw) {
            if (item instanceof String && !((String) item).trim().isEmpty()) result.add(((String) item).trim());
        }
        return new ArrayList<String>(result);
    }

}
