/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.query;

import com.android.settings.intelligence.search.indexing.BreadcrumbResolver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * An in-memory index for host tests. Rows are stored the way the indexer stores them (text
 * normalized with {@link SearchTextNormalizer#normalizeForIndex}) and matched the way SQLite
 * FTS4's simple tokenizer matches prefix queries: a term {@code word*} matches a row when any
 * token of any column starts with {@code word}; terms are ANDed, or ORed around {@code OR}.
 */
final class FakeSearchIndex implements SettingsSearchEngine.IndexReader {

    private final List<SearchIndexRow> mRows = new ArrayList<>();
    private long mNextDocId = 1;
    /** Every FTS expression the engine asked for, in order. */
    final List<String> matchExpressions = new ArrayList<>();
    /** Every substring query the engine asked for, in order. */
    final List<List<String>> substringQueries = new ArrayList<>();

    /** Adds an enabled static row; {@code breadcrumbs} are joined with " > ". */
    SearchIndexRow add(String key, String title, String breadcrumbs) {
        return add(row(key, title, breadcrumbs));
    }

    SearchIndexRow add(SearchIndexRow row) {
        row.docId = mNextDocId++;
        mRows.add(row);
        return row;
    }

    /** A row ready for {@link #add(SearchIndexRow)}, with text fields normalized at add time. */
    static Builder builder(String key, String title) {
        return new Builder(key, title);
    }

    static SearchIndexRow row(String key, String title, String breadcrumbs) {
        return builder(key, title).breadcrumbs(breadcrumbs).build();
    }

    @Override
    public List<SearchIndexRow> match(String ftsExpression) {
        matchExpressions.add(ftsExpression);
        final List<String> parts = Arrays.asList(ftsExpression.trim().split("\\s+"));
        final boolean any = parts.contains("OR");
        final List<String> prefixes = new ArrayList<>();
        for (String part : parts) {
            if (part.equals("OR")) {
                continue;
            }
            if (!part.endsWith("*")) {
                throw new AssertionError("Not a prefix term: " + part + " in " + ftsExpression);
            }
            prefixes.add(part.substring(0, part.length() - 1));
        }
        final List<SearchIndexRow> result = new ArrayList<>();
        for (SearchIndexRow row : mRows) {
            final List<String> tokens = tokensOf(row);
            int matched = 0;
            for (String prefix : prefixes) {
                for (String token : tokens) {
                    if (token.startsWith(prefix)) {
                        matched++;
                        break;
                    }
                }
            }
            if (any ? matched > 0 : matched == prefixes.size()) {
                result.add(row);
            }
        }
        return result;
    }

    @Override
    public List<SearchIndexRow> containsAll(List<String> substrings) {
        substringQueries.add(new ArrayList<>(substrings));
        final List<SearchIndexRow> result = new ArrayList<>();
        for (SearchIndexRow row : mRows) {
            final String text = row.titleNorm + " " + row.breadcrumbsNorm + " " + row.keywordsNorm
                    + " " + row.entriesNorm + " " + row.summaryNorm;
            boolean all = true;
            for (String substring : substrings) {
                all &= text.contains(substring);
            }
            if (all) {
                result.add(row);
            }
        }
        return result;
    }

    private static List<String> tokensOf(SearchIndexRow row) {
        final List<String> tokens = new ArrayList<>();
        tokens.addAll(SearchTextNormalizer.splitTokens(row.titleNorm));
        tokens.addAll(SearchTextNormalizer.splitTokens(row.breadcrumbsNorm));
        tokens.addAll(SearchTextNormalizer.splitTokens(row.keywordsNorm));
        tokens.addAll(SearchTextNormalizer.splitTokens(row.entriesNorm));
        tokens.addAll(SearchTextNormalizer.splitTokens(row.summaryNorm));
        return tokens;
    }

    static final class Builder {
        private final SearchIndexRow mRow = new SearchIndexRow();
        private String mKeywords;
        private String mEntries;

        Builder(String key, String title) {
            mRow.dataKey = key;
            mRow.title = title;
            mRow.packageName = "com.android.settings";
            mRow.authority = "com.android.settings";
        }

        Builder breadcrumbs(String joined) {
            mRow.breadcrumbs = joined;
            final List<String> crumbs = BreadcrumbResolver.split(joined);
            mRow.screenTitle = crumbs.isEmpty() ? null : crumbs.get(crumbs.size() - 1);
            return this;
        }

        Builder summary(String summary) {
            mRow.summary = summary;
            return this;
        }

        Builder keywords(String keywords) {
            mKeywords = keywords;
            return this;
        }

        Builder entries(String entries) {
            mEntries = entries;
            return this;
        }

        Builder className(String className) {
            mRow.className = className;
            return this;
        }

        Builder dynamic() {
            mRow.isDynamic = true;
            return this;
        }

        SearchIndexRow build() {
            final List<String> crumbs = BreadcrumbResolver.split(mRow.breadcrumbs);
            mRow.isTopLevel = SearchTextNormalizer.sameText(mRow.title, mRow.screenTitle);
            mRow.titleNorm = SearchTextNormalizer.normalizeForIndex(mRow.title);
            mRow.breadcrumbsNorm = SearchTextNormalizer.normalizeForIndex(
                    BreadcrumbResolver.searchableText(crumbs, mRow.title));
            mRow.keywordsNorm = SearchTextNormalizer.normalizeForIndex(mKeywords);
            mRow.entriesNorm = SearchTextNormalizer.normalizeForIndex(mEntries);
            mRow.summaryNorm = SearchTextNormalizer.normalizeForIndex(mRow.summary);
            mRow.payload = new byte[0];
            return mRow;
        }
    }

    /** Titles of hits, best first. */
    static List<String> titles(List<SettingsSearchEngine.SearchHit> hits) {
        final List<String> titles = new ArrayList<>();
        for (SettingsSearchEngine.SearchHit hit : hits) {
            titles.add(hit.row.title);
        }
        return titles;
    }

    static String describe(List<SettingsSearchEngine.SearchHit> hits) {
        final StringBuilder sb = new StringBuilder();
        for (SettingsSearchEngine.SearchHit hit : hits) {
            sb.append(String.format(Locale.ROOT, "%n  %.2f %s [%s]", hit.score, hit.row.title,
                    hit.row.breadcrumbs));
        }
        return sb.toString();
    }
}
