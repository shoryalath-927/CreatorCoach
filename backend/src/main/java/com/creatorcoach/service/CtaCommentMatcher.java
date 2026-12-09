package com.creatorcoach.service;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Section 3 — matches comment text against a CTA keyword using word-boundary,
 * case-insensitive search.  Pure static utility; no Spring wiring needed.
 */
public final class CtaCommentMatcher {

    private CtaCommentMatcher() {}

    /**
     * Returns true if {@code text} contains {@code keyword} as a whole word
     * (case-insensitive).  E.g. keyword "LB" matches "lb" and "LB guide" but not "LBs".
     */
    public static boolean matches(String text, String keyword) {
        if (text == null || keyword == null || keyword.isBlank()) return false;
        try {
            Pattern p = Pattern.compile(
                    "(?i)\\b" + Pattern.quote(keyword.trim()) + "\\b");
            return p.matcher(text).find();
        } catch (PatternSyntaxException e) {
            // Fall back to plain contains
            return text.toLowerCase(Locale.ROOT).contains(keyword.toLowerCase(Locale.ROOT));
        }
    }

    /** Counts how many comment strings match the keyword. */
    public static long countMatching(List<String> comments, String keyword) {
        if (comments == null || keyword == null || keyword.isBlank()) return 0;
        return comments.stream().filter(c -> matches(c, keyword)).count();
    }
}
