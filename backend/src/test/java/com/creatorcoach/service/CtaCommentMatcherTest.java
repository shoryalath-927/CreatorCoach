package com.creatorcoach.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Section 3 — CtaCommentMatcher: word-boundary, case-insensitive CTA keyword matching.
 */
class CtaCommentMatcherTest {

    @Test
    void matches_exact_caseInsensitive() {
        assertThat(CtaCommentMatcher.matches("LB", "LB")).isTrue();
        assertThat(CtaCommentMatcher.matches("lb", "LB")).isTrue();
        assertThat(CtaCommentMatcher.matches("Lb", "LB")).isTrue();
    }

    @Test
    void matches_keywordInSentence() {
        assertThat(CtaCommentMatcher.matches("send me the LB guide", "LB")).isTrue();
        assertThat(CtaCommentMatcher.matches("I want LB notes please", "LB")).isTrue();
    }

    @Test
    void matches_partialWord_doesNotMatch() {
        assertThat(CtaCommentMatcher.matches("LBs are great", "LB")).isFalse();
        assertThat(CtaCommentMatcher.matches("ALBE", "LB")).isFalse();
    }

    @Test
    void matches_null_text_returnsFalse() {
        assertThat(CtaCommentMatcher.matches(null, "LB")).isFalse();
    }

    @Test
    void matches_null_keyword_returnsFalse() {
        assertThat(CtaCommentMatcher.matches("LB here", null)).isFalse();
    }

    @Test
    void matches_blank_keyword_returnsFalse() {
        assertThat(CtaCommentMatcher.matches("LB here", "  ")).isFalse();
    }

    @Test
    void countMatching_countsCorrectly() {
        List<String> comments = List.of(
                "want LB",
                "send lb please",
                "great video",
                "LBs are cool",   // partial — should NOT match
                "type LB below"
        );
        assertThat(CtaCommentMatcher.countMatching(comments, "LB")).isEqualTo(3);
    }

    @Test
    void countMatching_emptyList_returnsZero() {
        assertThat(CtaCommentMatcher.countMatching(List.of(), "LB")).isZero();
    }

    @Test
    void countMatching_nullList_returnsZero() {
        assertThat(CtaCommentMatcher.countMatching(null, "LB")).isZero();
    }

    @Test
    void matches_multiWordKeyword() {
        assertThat(CtaCommentMatcher.matches("system design notes", "system design")).isTrue();
        assertThat(CtaCommentMatcher.matches("system-design is different", "system design")).isFalse();
    }
}
