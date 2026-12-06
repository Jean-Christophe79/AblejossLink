package com.drumseq.app;

import java.util.Locale;

/** Version Mac de L : AblejossLink est en français, les textes restent tels quels. */
public final class L {
    private L() { }

    public static String t(String s) { return s; }

    public static String f(String fmt, Object... args) { return String.format(Locale.FRENCH, fmt, args); }
}
