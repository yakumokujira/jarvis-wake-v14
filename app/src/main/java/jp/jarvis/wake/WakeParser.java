package jp.jarvis.wake;

import java.util.Locale;

/** Minimal keyword gate: no network, no arbitrary commands. */
public final class WakeParser {
    private WakeParser() {}
    private static final String[] WORDS = {"ジャービス", "ジャーヴィス", "じゃーびす", "jarvis"};

    public static boolean hasWakeWord(String spoken) {
        if (spoken == null) return false;
        String s = spoken.replaceAll("[\\s、。！？!?]+", "").toLowerCase(Locale.ROOT);
        for (String key : WORDS) if (s.contains(key)) return true;
        return false;
    }

    public static String afterWakeWord(String spoken) {
        if (spoken == null) return "";
        String s = spoken.trim();
        String low = s.toLowerCase(Locale.ROOT);
        int best = -1, size = 0;
        for (String key : WORDS) {
            int at = low.indexOf(key);
            if (at >= 0 && (best < 0 || at < best)) { best = at; size = key.length(); }
        }
        if (best < 0) return s;
        return s.substring(best + size).replaceFirst("^[\\s、，,:：。!！?？]+", "").trim();
    }
}
