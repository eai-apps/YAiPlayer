package app.yaiplayer.navi.backend.epg;

/** XMLTV instants: {@code 20261224060000 +0300}, shorter forms, and ISO dates some providers send. No zone means UTC. */
final class XmltvTime {
    private XmltvTime() {}

    /** Epoch seconds, or {@code Long.MIN_VALUE} when the text is not a date. */
    static long parse(String text) {
        if (text == null) return Long.MIN_VALUE;
        String value = text.trim();
        int[] digits = new int[14];
        int count = 0;
        int at = 0;
        boolean iso = value.length() > 4 && value.charAt(4) == '-';
        for (; at < value.length() && count < 14; at++) {
            char c = value.charAt(at);
            if (c >= '0' && c <= '9') digits[count++] = c - '0';
            else if (iso && ((count == 4 || count == 6) && c == '-' || count == 8 && (c == 'T' || c == ' ') || (count == 10 || count == 12) && c == ':')) continue;
            else break;
        }
        if (count < 8 || count % 2 != 0) return Long.MIN_VALUE;
        int year = digits[0] * 1000 + digits[1] * 100 + digits[2] * 10 + digits[3];
        int month = digits[4] * 10 + digits[5];
        int day = digits[6] * 10 + digits[7];
        int hour = digits[8] * 10 + digits[9];
        int minute = digits[10] * 10 + digits[11];
        int second = digits[12] * 10 + digits[13];
        if (year < 1970 || month < 1 || month > 12 || day < 1 || day > 31 || hour > 24 || minute > 59 || second > 60) return Long.MIN_VALUE;
        long seconds = days(year, month, day) * 86400L + hour * 3600L + minute * 60L + second;
        return seconds - offset(value.substring(at));
    }

    private static long offset(String rest) {
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c != '+' && c != '-') continue;
            int number = 0;
            int count = 0;
            for (int j = i + 1; j < rest.length() && count < 4; j++) {
                char d = rest.charAt(j);
                if (d == ':') continue;
                if (d < '0' || d > '9') break;
                number = number * 10 + (d - '0');
                count++;
            }
            if (count == 0) return 0;
            long shift = count <= 2 ? number * 3600L : (number / 100) * 3600L + (number % 100) * 60L;
            return c == '-' ? -shift : shift;
        }
        return 0;
    }

    /** Days since 1970-01-01 of a civil date. */
    private static long days(int year, int month, int day) {
        long y = month <= 2 ? year - 1 : year;
        long era = y / 400;
        long yoe = y - era * 400;
        long doy = (153L * (month + (month > 2 ? -3 : 9)) + 2) / 5 + day - 1;
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146097 + doe - 719468;
    }

    static String iso(long epochSeconds) {
        long day = Math.floorDiv(epochSeconds, 86400L);
        long rest = epochSeconds - day * 86400L;
        long z = day + 719468;
        long era = Math.floorDiv(z, 146097L);
        long doe = z - era * 146097;
        long yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
        long doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        long mp = (5 * doy + 2) / 153;
        long d = doy - (153 * mp + 2) / 5 + 1;
        long m = mp < 10 ? mp + 3 : mp - 9;
        long y = yoe + era * 400 + (m <= 2 ? 1 : 0);
        StringBuilder out = new StringBuilder(24);
        pad(out, y, 4).append('-');
        pad(out, m, 2).append('-');
        pad(out, d, 2).append('T');
        pad(out, rest / 3600, 2).append(':');
        pad(out, rest / 60 % 60, 2).append(':');
        return pad(out, rest % 60, 2).append(".000Z").toString();
    }

    private static StringBuilder pad(StringBuilder out, long value, int width) {
        String text = Long.toString(value);
        for (int i = text.length(); i < width; i++) out.append('0');
        return out.append(text);
    }
}
