package com.decisiondesk.identity.domain;

import java.text.Normalizer;
import java.util.Locale;

/** URL-safe identifiers derived from organization names, e.g. "Riverside University" -> "riverside-university". */
public final class Slugs {

    private static final int MAX_LENGTH = 60;

    private Slugs() {
    }

    public static String fromName(String name) {
        String ascii = Normalizer.normalize(name, Normalizer.Form.NFKD).replaceAll("\\p{M}+", "");
        String slug = ascii.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-+)|(-+$)", "");
        if (slug.length() > MAX_LENGTH) {
            slug = slug.substring(0, MAX_LENGTH).replaceAll("-+$", "");
        }
        return slug.isEmpty() ? "org" : slug;
    }

    /** Base slug plus a suffix, kept within the maximum length. */
    public static String withSuffix(String base, String suffix) {
        int room = MAX_LENGTH - suffix.length() - 1;
        String trimmed = base.length() > room ? base.substring(0, room).replaceAll("-+$", "") : base;
        return trimmed + "-" + suffix;
    }
}
