/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.query;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Settings search over the static and dynamic index tables, shared by the search UI
 * ({@link DatabaseResultTask}) and the read-only search provider.
 *
 * <ol>
 *   <li>Every query word must match a word prefix in the title, breadcrumbs, keywords, entries
 *       or summary (FTS4 {@code MATCH 'sound* vibration*'}), for the query as typed and with its
 *       hyphenated words in their other form.
 *   <li>Phrase aliases ("dark mode" for "dark theme") add their matches at a lower score.
 *   <li>Queries in scripts without word spaces (Chinese, Japanese, Korean, Thai) also match
 *       their words anywhere in a field, since a word prefix cannot find a word inside a run.
 *   <li>When nothing matched a query of several words, rows matching all but one of them are
 *       returned at a lower score.
 * </ol>
 *
 * <p>Results are scored by {@link SearchScorer}, deduplicated by data key and then by
 * (title, breadcrumbs), and sorted best first.
 *
 * <p>Pure Java with no Android dependencies, so it runs in host unit tests; the database
 * access is behind {@link IndexReader}.
 */
public final class SettingsSearchEngine {

    /** No limit on the number of results. */
    public static final int NO_LIMIT = Integer.MAX_VALUE;

    /** Reads enabled rows of the static and dynamic index tables. */
    public interface IndexReader {
        /** Enabled rows whose FTS4 text matches the expression, from both tables. */
        List<SearchIndexRow> match(String ftsExpression);

        /** Enabled rows whose normalized text contains every one of the substrings. */
        List<SearchIndexRow> containsAll(List<String> substrings);
    }

    private final IndexReader mReader;
    private final Locale mLocale;

    public SettingsSearchEngine(IndexReader reader, Locale locale) {
        mReader = reader;
        mLocale = locale;
    }

    /** A ranked result: an index row and its score. */
    public static final class SearchHit {
        public final SearchIndexRow row;
        public final float score;

        SearchHit(SearchIndexRow row, float score) {
            this.row = row;
            this.score = score;
        }

        @Override
        public String toString() {
            return String.format(Locale.ROOT, "%.2f %s", score, row);
        }
    }

    /** Searches for a raw query, returning at most {@code limit} hits, best first. */
    public List<SearchHit> search(String rawQuery, int limit) {
        final SearchQuery query = SearchQuery.parse(rawQuery, mLocale);
        if (query.isEmpty() || limit <= 0) {
            return Collections.emptyList();
        }
        final Map<String, SearchHit> best = new HashMap<>();

        for (SearchQuery.Variant variant : query.getVariants()) {
            collect(best, query, variant, mReader.match(variant.matchAllExpression()),
                    SearchScorer.MatchKind.DIRECT, 0);
        }
        for (SearchQuery.Variant alias : query.getAliases()) {
            collect(best, query, alias, mReader.match(alias.matchAllExpression()),
                    SearchScorer.MatchKind.ALIAS, 0);
        }
        if (query.usesSubstringMatching()) {
            final SearchQuery.Variant primary = query.getPrimary();
            collect(best, query, primary, mReader.containsAll(primary.tokens),
                    SearchScorer.MatchKind.SUBSTRING, primary.tokens.size());
        }
        if (best.isEmpty() && query.getPrimary().tokens.size() > 1) {
            final SearchQuery.Variant primary = query.getPrimary();
            collect(best, query, primary, mReader.match(primary.matchAnyExpression()),
                    SearchScorer.MatchKind.PARTIAL, primary.tokens.size() - 1);
        }
        return rank(best.values(), limit);
    }

    /**
     * Scores rows and keeps each row's best score. Rows matching fewer than
     * {@code minMatchedTokens} query words are dropped.
     */
    private static void collect(Map<String, SearchHit> best, SearchQuery query,
            SearchQuery.Variant variant, List<SearchIndexRow> rows, SearchScorer.MatchKind kind,
            int minMatchedTokens) {
        if (rows == null) {
            return;
        }
        for (SearchIndexRow row : rows) {
            if (row == null || isEmpty(row.title) || isEmpty(row.dataKey)) {
                continue;
            }
            final SearchScorer.Score score = SearchScorer.score(query, variant, row, kind);
            if (score.matchedTokens < minMatchedTokens) {
                continue;
            }
            final SearchHit previous = best.get(row.rowId());
            if (previous == null || score.value > previous.score) {
                best.put(row.rowId(), new SearchHit(row, score.value));
            }
        }
    }

    /**
     * Best first; one hit per data key and per (title, breadcrumbs) or Catalyst/legacy key pair,
     * preferring the Catalyst {@code CS:} direct-intent row while keeping the higher score.
     */
    static List<SearchHit> rank(Iterable<SearchHit> hits, int limit) {
        final List<SearchHit> sorted = new ArrayList<>();
        for (SearchHit hit : hits) {
            sorted.add(hit);
        }
        Collections.sort(sorted, HIT_ORDER);

        final Map<String, SearchHit> byKey = new LinkedHashMap<>();
        for (SearchHit hit : sorted) {
            if (!byKey.containsKey(hit.row.dataKey)) {
                byKey.put(hit.row.dataKey, hit);
            }
        }
        final Map<String, SearchHit> byText = new LinkedHashMap<>();
        final Map<String, String> catalystToText = new HashMap<>();
        for (SearchHit hit : byKey.values()) {
            final String normTitle = SearchTextNormalizer.normalizeForCompare(hit.row.title);
            final String text = normTitle + '\u0000'
                    + SearchTextNormalizer.normalizeForCompare(hit.row.breadcrumbs);
            final String baseKey = catalystBaseKey(hit.row.dataKey);
            final String pairKey = baseKey != null ? normTitle + '\u0000' + baseKey : null;

            String existingBucket = byText.containsKey(text) ? text : null;
            if (existingBucket == null && pairKey != null) {
                existingBucket = catalystToText.get(pairKey);
            }

            if (existingBucket == null) {
                byText.put(text, hit);
                if (pairKey != null) {
                    catalystToText.put(pairKey, text);
                }
            } else {
                final SearchHit existing = byText.get(existingBucket);
                if (isCatalystKey(hit.row.dataKey) && !isCatalystKey(existing.row.dataKey)) {
                    byText.put(existingBucket,
                            new SearchHit(hit.row, Math.max(existing.score, hit.score)));
                }
            }
        }
        final List<SearchHit> deduped = new ArrayList<>(byText.values());
        Collections.sort(deduped, HIT_ORDER);
        return deduped.size() > limit ? new ArrayList<>(deduped.subList(0, limit)) : deduped;
    }

    private static boolean isCatalystKey(String key) {
        return key != null && key.startsWith("CS:");
    }

    /**
     * Strips {@code CS:<screen>/} to the preference key, or returns the plain key itself, so a
     * Catalyst row ({@code CS:dark_ui_mode/dark_ui_mode}) and its legacy static counterpart
     * ({@code dark_ui_mode}) collapse into one result even if their breadcrumbs differ.
     */
    private static String catalystBaseKey(String key) {
        if (key == null || key.isEmpty()) {
            return null;
        }
        if (!key.startsWith("CS:")) {
            return key;
        }
        final int slash = key.lastIndexOf('/');
        if (slash <= 3 || slash >= key.length() - 1) {
            return null;
        }
        return key.substring(slash + 1);
    }

    /** Score, then shorter title, then title and key, so equal scores keep a stable order. */
    private static final Comparator<SearchHit> HIT_ORDER = new Comparator<SearchHit>() {
        @Override
        public int compare(SearchHit a, SearchHit b) {
            int result = Float.compare(b.score, a.score);
            if (result != 0) {
                return result;
            }
            result = Integer.compare(a.row.title.length(), b.row.title.length());
            if (result != 0) {
                return result;
            }
            result = a.row.title.compareTo(b.row.title);
            if (result != 0) {
                return result;
            }
            result = Boolean.compare(a.row.isDynamic, b.row.isDynamic);
            return result != 0 ? result : a.row.dataKey.compareTo(b.row.dataKey);
        }
    };

    private static boolean isEmpty(String text) {
        return text == null || text.isEmpty();
    }
}
