package app.yaiplayer.navi.backend.epg;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** Reads an XMLTV document as a stream: one channel or programme in memory at a time. */
final class XmltvParser {
    static final class Channel {
        String id;
        final List<String> names = new ArrayList<String>(2);
        String icon;
    }

    static final class Programme {
        String channel;
        long start;
        /** Epoch seconds; 0 when the document does not say. */
        long stop;
        String title;
        String description;
        String category;
        String icon;
        String rating;
        String episode;
    }

    interface Sink {
        void channel(Channel channel);
        /** Thrown exceptions stop the import. */
        void programme(Programme programme) throws SAXException;
        /** False: the texts of this programme are not needed. */
        boolean wanted(long start, long stop);
    }

    private static final int MAX_TEXT = 1200;

    static void parse(InputStream in, Sink sink) throws IOException, SAXException {
        SAXParser parser;
        try {
            parser = SAXParserFactory.newInstance().newSAXParser();
        } catch (ParserConfigurationException e) {
            throw new SAXException(e);
        }
        parser.parse(new InputSource(in), new Handler(sink));
    }

    private static final class Handler extends DefaultHandler {
        private final Sink sink;
        private Channel channel;
        private Programme programme;
        private boolean inRating;
        private String field;
        private final StringBuilder text = new StringBuilder();

        Handler(Sink sink) {
            this.sink = sink;
        }

        /** The document type points at a remote file; nothing outside the guide is ever read. */
        @Override
        public InputSource resolveEntity(String publicId, String systemId) {
            return new InputSource(new StringReader(""));
        }

        @Override
        public void startElement(String uri, String local, String qName, Attributes a) {
            String name = qName == null || qName.isEmpty() ? local : qName;
            if (name.equals("channel")) {
                channel = new Channel();
                channel.id = trim(a.getValue("id"));
                programme = null;
            } else if (name.equals("programme")) {
                channel = null;
                programme = null;
                String id = trim(a.getValue("channel"));
                long start = XmltvTime.parse(a.getValue("start"));
                long stop = XmltvTime.parse(a.getValue("stop"));
                if (id == null || start == Long.MIN_VALUE) return;
                if (stop == Long.MIN_VALUE || stop <= start) stop = 0;
                if (!sink.wanted(start, stop)) return;
                programme = new Programme();
                programme.channel = id;
                programme.start = start;
                programme.stop = stop;
            } else if (channel != null) {
                if (name.equals("display-name")) begin(name);
                else if (name.equals("icon") && channel.icon == null) channel.icon = trim(a.getValue("src"));
            } else if (programme != null) {
                if (name.equals("icon")) {
                    if (programme.icon == null) programme.icon = trim(a.getValue("src"));
                } else if (name.equals("rating")) {
                    inRating = true;
                } else if (name.equals("title") && programme.title == null
                    || name.equals("desc") && programme.description == null
                    || name.equals("category") && programme.category == null
                    || name.equals("episode-num") && programme.episode == null
                    || name.equals("value") && inRating && programme.rating == null) {
                    begin(name);
                }
            }
        }

        private void begin(String name) {
            field = name;
            text.setLength(0);
        }

        @Override
        public void characters(char[] chars, int from, int length) {
            if (field == null || text.length() >= MAX_TEXT) return;
            text.append(chars, from, Math.min(length, MAX_TEXT - text.length()));
        }

        @Override
        public void endElement(String uri, String local, String qName) throws SAXException {
            String name = qName == null || qName.isEmpty() ? local : qName;
            if (name.equals(field)) {
                String value = trim(text.toString());
                field = null;
                if (value != null) {
                    if (channel != null) channel.names.add(value);
                    else if (programme != null) {
                        if (name.equals("title")) programme.title = value;
                        else if (name.equals("desc")) programme.description = value;
                        else if (name.equals("category")) programme.category = value;
                        else if (name.equals("episode-num")) programme.episode = value;
                        else programme.rating = value;
                    }
                }
            }
            if (name.equals("rating")) inRating = false;
            else if (name.equals("channel")) {
                if (channel != null && channel.id != null) sink.channel(channel);
                channel = null;
            } else if (name.equals("programme")) {
                if (programme != null && programme.title != null) sink.programme(programme);
                programme = null;
            }
        }
    }

    private static String trim(String value) {
        if (value == null) return null;
        String result = value.trim();
        return result.isEmpty() ? null : result;
    }

    private XmltvParser() {}
}
