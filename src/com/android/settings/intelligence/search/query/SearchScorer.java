/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.query;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Continuous relevance score of an index row for a query. Higher is better, and the score is
 * not clamped to a range: results are ordered by it directly.
 *
 * <ul>
 *   <li>Title phrase: the title equals the query (+130), equals it after stemming (+120), starts
 *       with it (+70) or contains it from a word start (+45).
 *   <li>Each query word scores its best field: title, then breadcrumbs (screen path), then
 *       keywords and list entries, then summary; within a field an exact word beats a stemmed
 *       one, which beats a prefix.
 *   <li>Every word in the title (+30), or every word somewhere (+18).
 *   <li>A screen's own entry (+14) and the well-known toggles (+14).
 *   <li>Shorter titles first: -0.15 per character, up to 80.
 *   <li>Developer options and Contributors sink (-35) unless the query asks for them.
 *   <li>Alias phrase matches are worth 0.72 of a direct match, so direct matches win.
 * </ul>
 *
 * <p>Pure Java with no Android dependencies, so it runs in host unit tests.
 */
public final class SearchScorer {

    /** How a row was retrieved, which scales its score. */
    public enum MatchKind {
        /** Every query word matched a word prefix. */
        DIRECT,
        /** Every word of an alias phrase matched: worth {@link #ALIAS_FACTOR} of direct. */
        ALIAS,
        /** Words found inside longer runs, for scripts written without spaces. */
        SUBSTRING,
        /** Fallback: some query words did not match; worth {@link #PARTIAL_FACTOR}. */
        PARTIAL
    }

    static final float ALIAS_FACTOR = 0.72f;
    static final float PARTIAL_FACTOR = 0.45f;

    static final float PHRASE_EXACT = 130f;
    static final float PHRASE_STEMMED = 120f;
    static final float PHRASE_PREFIX = 70f;
    static final float PHRASE_CONTAINED = 45f;
    static final float PHRASE_TITLE_IN_QUERY = 40f;
    static final float ALL_IN_TITLE = 45f;
    static final float ALL_ANYWHERE = 18f;
    static final float TOP_LEVEL = 14f;
    static final float PRIORITY = 14f;
    static final float LENGTH_PENALTY_PER_CHAR = 0.15f;
    static final int LENGTH_PENALTY_MAX_CHARS = 80;
    /** Developer options and Contributors rows sink unless the query asks for them. */
    static final float LOW_SIGNAL_FACTOR = 0.6f;
    static final float ALIAS_FLOOR = 20f;

    /** Word match levels, best last. */
    private static final int NONE = 0;
    private static final int CONTAINS = 1;
    private static final int PREFIX = 2;
    private static final int STEM = 3;
    private static final int EXACT = 4;

    /** Per-level word scores, indexed by level: none, contains, prefix, stem, exact. */
    private static final float[] TITLE_FIRST = {0f, 20f, 32f, 37f, 40f};
    private static final float[] TITLE_OTHER = {0f, 20f, 26f, 32f, 34f};
    private static final float[] BREADCRUMBS = {0f, 12f, 18f, 20f, 22f};
    private static final float[] KEYWORDS = {0f, 10f, 13f, 15f, 17f};
    private static final float[] SUMMARY = {0f, 6f, 9f, 11f, 12f};

    /** Settings people mostly mean when their words match: ranked up among title matches. */
    static final Set<String> PRIORITY_KEYS = setOf(
            // Keys of current Settings screens.
            "wifi_category",
            "bluetooth_switchbar_screen",
            "airplane_mode_on",
            "battery_saver_summary",
            "nfc_and_payment_settings",
            "restrict_background_parent_entry",
            "main_toggle_mobile_data",
            // Keys of older Settings releases.
            "main_toggle_wifi",
            "main_toggle_bluetooth",
            "main_toggle_bluetooth_obsolete",
            "toggle_airplane",
            "tether_settings",
            "battery_saver",
            "toggle_nfc",
            "restrict_background",
            "data_usage_enable",
            "button_roaming_key");

    /** Words that ask for Developer options, which otherwise sink. */
    static final Set<String> DEVELOPER_WORDS = setOf("dev", "developer", "debug", "adb", "usb",
            "oem", "codec", "angle", "strict", "demo", "mock", "freeform", "logger");

    /** Words that ask for the Contributors (credits) page, which otherwise sinks. */
    static final Set<String> CREDITS_WORDS = setOf("contributor", "credits");

    private static final String DEVELOPMENT_PACKAGE = "com.android.settings.development.";

    private SearchScorer() {
    }

    /** A row's score for one query variant, with how many of its words matched. */
    public static final class Score {
        public final float value;
        public final int matchedTokens;
        public final int matchedInTitle;
        public final int tokenCount;

        Score(float value, int matchedTokens, int matchedInTitle, int tokenCount) {
            this.value = value;
            this.matchedTokens = matchedTokens;
            this.matchedInTitle = matchedInTitle;
            this.tokenCount = tokenCount;
        }

        @Override
        public String toString() {
            return String.format(Locale.ROOT, "%.2f (%d/%d words, %d in title)", value,
                    matchedTokens, tokenCount, matchedInTitle);
        }
    }

    /** Scores a row retrieved for {@code variant} of {@code query}. */
    public static Score score(SearchQuery query, SearchQuery.Variant variant, SearchIndexRow row,
            MatchKind kind) {
        final boolean english = query.isEnglish();
        final boolean substring = kind == MatchKind.SUBSTRING || query.usesSubstringMatching();
        final Title title = new Title(row.title, english);
        final List<String> titleTokens = SearchTextNormalizer.splitTokens(row.titleNorm);
        final List<String> breadcrumbTokens = SearchTextNormalizer.splitTokens(row.breadcrumbsNorm);
        final List<String> keywordTokens = new ArrayList<>(
                SearchTextNormalizer.splitTokens(row.keywordsNorm));
        keywordTokens.addAll(SearchTextNormalizer.splitTokens(row.entriesNorm));
        final List<String> summaryTokens = SearchTextNormalizer.splitTokens(row.summaryNorm);

        double score = phraseScore(title, variant, english, substring);

        int matchedInTitle = 0;
        int matchedAnywhere = 0;
        final int count = variant.tokens.size();
        for (int i = 0; i < count; i++) {
            final String token = variant.tokens.get(i);
            final String stem = variant.stems.get(i);

            float best = 0f;
            final int titleLevel = matchLevel(titleTokens, token, stem, english, substring);
            if (titleLevel > NONE) {
                matchedInTitle++;
                final boolean first = matchLevel(title.firstTokens, token, stem, english, substring)
                        >= titleLevel;
                best = (first ? TITLE_FIRST : TITLE_OTHER)[titleLevel];
            }
            best = Math.max(best,
                    BREADCRUMBS[matchLevel(breadcrumbTokens, token, stem, english, substring)]);
            best = Math.max(best,
                    KEYWORDS[matchLevel(keywordTokens, token, stem, english, substring)]);
            best = Math.max(best,
                    SUMMARY[matchLevel(summaryTokens, token, stem, english, substring)]);
            if (best > 0f) {
                matchedAnywhere++;
                score += best;
            }
        }

        if (count > 0 && matchedInTitle == count) {
            score += ALL_IN_TITLE;
        } else if (count > 0 && matchedAnywhere == count) {
            score += ALL_ANYWHERE;
        }
        if (row.isTopLevel) {
            score += TOP_LEVEL;
        }
        if (matchedInTitle > 0 && row.dataKey != null && PRIORITY_KEYS.contains(row.dataKey)) {
            score += PRIORITY;
        }
        final int titleLength = row.title == null ? 0 : row.title.length();
        score -= Math.min(titleLength, LENGTH_PENALTY_MAX_CHARS) * LENGTH_PENALTY_PER_CHAR;
        if ((isDeveloperRow(row) && !query.mentionsAny(DEVELOPER_WORDS))
                || (isCreditsRow(row) && !query.mentionsAny(CREDITS_WORDS))) {
            score *= LOW_SIGNAL_FACTOR;
        }

        switch (kind) {
            case ALIAS:
                score = Math.max(score, ALIAS_FLOOR) * ALIAS_FACTOR;
                break;
            case PARTIAL:
                score *= PARTIAL_FACTOR;
                break;
            default:
                break;
        }
        return new Score((float) score, matchedAnywhere, matchedInTitle, count);
    }

    /** True for rows of Developer options. */
    static boolean isDeveloperRow(SearchIndexRow row) {
        return (row.className != null && row.className.startsWith(DEVELOPMENT_PACKAGE))
                || containsWords(row.breadcrumbsNorm, "developer options");
    }

    /** True for rows of the Contributors (credits) page. */
    static boolean isCreditsRow(SearchIndexRow row) {
        return (row.dataKey != null
                && row.dataKey.toLowerCase(Locale.ROOT).contains("contributors"))
                || containsWords(row.breadcrumbsNorm, "contributors");
    }

    private static float phraseScore(Title title, SearchQuery.Variant variant, boolean english,
            boolean substring) {
        final String all = variant.phrase();
        final String content = variant.contentPhrase();
        final String stems = variant.stemPhrase();
        for (Title.Form form : title.forms) {
            if (form.all.equals(all) || form.content.equals(content)) {
                return PHRASE_EXACT;
            }
        }
        if (english) {
            for (Title.Form form : title.forms) {
                if (form.stems.equals(stems)) {
                    return PHRASE_STEMMED;
                }
            }
        }
        for (Title.Form form : title.forms) {
            if (form.all.startsWith(all) || form.content.startsWith(content)
                    || form.stems.startsWith(stems)) {
                return PHRASE_PREFIX;
            }
        }
        for (Title.Form form : title.forms) {
            if (containsFromWordStart(form.content, content)
                    || containsFromWordStart(form.stems, stems)
                    || (substring && form.content.contains(content))) {
                return PHRASE_CONTAINED;
            }
        }
        // A title of several words within a longer query ("developer stay awake" for "Stay
        // awake"): the other words name its screen or describe it. A one-word title is not
        // enough, or "Schedule" would beat "Dark theme schedule" for "dark schedule".
        for (Title.Form form : title.forms) {
            if (form.content.indexOf(' ') > 0 && (containsWords(content, form.content)
                    || (english && containsWords(stems, form.stems)))) {
                return PHRASE_TITLE_IN_QUERY;
            }
        }
        return 0f;
    }

    /** The best level at which a query word (or its stem) matches any of the tokens. */
    private static int matchLevel(List<String> tokens, String token, String stem, boolean english,
            boolean substring) {
        int best = NONE;
        for (String candidate : tokens) {
            if (candidate.equals(token)) {
                return EXACT;
            }
            final int level;
            if (english && (candidate.equals(stem)
                    || SearchTextNormalizer.stem(candidate).equals(stem))) {
                level = STEM;
            } else if (candidate.startsWith(token) || candidate.startsWith(stem)) {
                level = PREFIX;
            } else if (substring && candidate.contains(token)) {
                level = CONTAINS;
            } else {
                level = NONE;
            }
            if (level > best) {
                best = level;
            }
        }
        return best;
    }

    private static boolean containsFromWordStart(String text, String phrase) {
        return !phrase.isEmpty() && (" " + text).contains(" " + phrase);
    }

    private static boolean containsWords(String tokens, String words) {
        return tokens != null && (" " + tokens + " ").contains(" " + words + " ");
    }

    private static Set<String> setOf(String... values) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(values)));
    }

    /** A title's query-style token forms, for phrase comparison. */
    private static final class Title {
        final List<Form> forms = new ArrayList<>(2);
        /** The first word of each form, for the first-word bonus. */
        final List<String> firstTokens = new ArrayList<>(2);

        Title(String title, boolean english) {
            final SearchTextNormalizer.Tokens tokens = SearchTextNormalizer.queryTokens(title);
            add(tokens.primary, english);
            if (tokens.hasAlternate()) {
                add(tokens.alternate, english);
            }
        }

        private void add(List<String> tokens, boolean english) {
            if (tokens.isEmpty()) {
                return;
            }
            forms.add(new Form(tokens, english));
            firstTokens.add(tokens.get(0));
        }

        static final class Form {
            final String all;
            final String content;
            final String stems;

            Form(List<String> tokens, boolean english) {
                final List<String> content = SearchTextNormalizer.withoutStopWords(tokens);
                final List<String> stems = new ArrayList<>(content.size());
                for (String token : content) {
                    stems.add(english ? SearchTextNormalizer.stem(token) : token);
                }
                this.all = SearchTextNormalizer.join(tokens, " ");
                this.content = SearchTextNormalizer.join(content, " ");
                this.stems = SearchTextNormalizer.join(stems, " ");
            }
        }
    }
}
