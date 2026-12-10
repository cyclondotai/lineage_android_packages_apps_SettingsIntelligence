/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.provider;

import com.android.settings.intelligence.search.query.SearchIndexRow;

import java.util.List;

/**
 * The contract of {@link SettingsSearchProvider}, a read-only search of the Settings index for
 * privileged callers:
 *
 * <pre>
 * content://com.android.settings.intelligence.search/search?q=&lt;query&gt;&amp;limit=&lt;limit&gt;
 * </pre>
 *
 * <p>The query is the {@code q} parameter, else the {@code query} parameter, else the first
 * selection argument; without one the cursor is empty. {@code limit} defaults to
 * {@value #DEFAULT_LIMIT} and is clamped to 1..{@value #MAX_LIMIT}. The cursor always has
 * {@link #COLUMNS}, in that order, best result first; the projection is ignored.
 *
 * <p>Pure Java with no Android dependencies, so it runs in host unit tests.
 */
public final class SearchProviderContract {

    public static final String AUTHORITY = "com.android.settings.intelligence.search";
    public static final String PATH_SEARCH = "search";

    public static final String PARAM_Q = "q";
    public static final String PARAM_QUERY = "query";
    public static final String PARAM_LIMIT = "limit";

    public static final int DEFAULT_LIMIT = 25;
    public static final int MAX_LIMIT = 50;

    public static final String COLUMN_DATA_KEY = "data_key";
    public static final String COLUMN_TITLE = "title";
    public static final String COLUMN_SUMMARY = "summary";
    public static final String COLUMN_SCREEN_TITLE = "screen_title";
    /** The screens leading to the setting, joined with " > ", its own screen last. */
    public static final String COLUMN_BREADCRUMBS = "breadcrumbs";
    public static final String COLUMN_AUTHORITY = "authority";
    public static final String COLUMN_PACKAGE_NAME = "package_name";
    public static final String COLUMN_CLASS_NAME = "class_name";
    public static final String COLUMN_INTENT_ACTION = "intent_action";
    public static final String COLUMN_INTENT_TARGET_PACKAGE = "intent_target_package";
    public static final String COLUMN_INTENT_TARGET_CLASS = "intent_target_class";
    /** Float; higher is better. Comparable within one query only. */
    public static final String COLUMN_SCORE = "score";
    /** Integer: 1 for a row from a provider's dynamic_indexables_raw, else 0. */
    public static final String COLUMN_IS_DYNAMIC = "is_dynamic";

    /** The cursor's columns, in order. */
    public static final String[] COLUMNS = {
            COLUMN_DATA_KEY,
            COLUMN_TITLE,
            COLUMN_SUMMARY,
            COLUMN_SCREEN_TITLE,
            COLUMN_BREADCRUMBS,
            COLUMN_AUTHORITY,
            COLUMN_PACKAGE_NAME,
            COLUMN_CLASS_NAME,
            COLUMN_INTENT_ACTION,
            COLUMN_INTENT_TARGET_PACKAGE,
            COLUMN_INTENT_TARGET_CLASS,
            COLUMN_SCORE,
            COLUMN_IS_DYNAMIC,
    };

    /** android.os.Process.SYSTEM_UID. */
    static final int SYSTEM_UID = 1000;

    private SearchProviderContract() {
    }

    /** True for the search URI: this authority and the single path segment "search". */
    public static boolean isSearchUri(String authority, List<String> pathSegments) {
        return AUTHORITY.equals(authority) && pathSegments != null && pathSegments.size() == 1
                && PATH_SEARCH.equals(pathSegments.get(0));
    }

    /** The query to search for, or null when there is none. */
    public static String resolveQuery(String q, String query, String[] selectionArgs) {
        if (!isBlank(q)) {
            return q;
        }
        if (!isBlank(query)) {
            return query;
        }
        if (selectionArgs != null && selectionArgs.length > 0 && !isBlank(selectionArgs[0])) {
            return selectionArgs[0];
        }
        return null;
    }

    /** The {@code limit} parameter: {@link #DEFAULT_LIMIT} when absent or not a number. */
    public static int parseLimit(String limit) {
        if (isBlank(limit)) {
            return DEFAULT_LIMIT;
        }
        final long value;
        try {
            value = Long.parseLong(limit.trim());
        } catch (NumberFormatException e) {
            return DEFAULT_LIMIT;
        }
        return (int) Math.max(1, Math.min(MAX_LIMIT, value));
    }

    /**
     * True for callers allowed without a package check: the system (uid 1000) and this app.
     * Other callers must be privileged apps.
     */
    public static boolean isAlwaysAllowedUid(int callingUid, int myUid) {
        return callingUid == SYSTEM_UID || callingUid == myUid;
    }

    /** One cursor row for an index row and its score, in {@link #COLUMNS} order. */
    public static Object[] toRow(SearchIndexRow row, float score) {
        return new Object[] {
                emptyToNull(row.dataKey),
                emptyToNull(row.title),
                emptyToNull(row.summary),
                emptyToNull(row.screenTitle),
                emptyToNull(row.breadcrumbs),
                emptyToNull(row.authority),
                emptyToNull(row.packageName),
                emptyToNull(row.className),
                emptyToNull(row.intentAction),
                emptyToNull(row.intentTargetPackage),
                emptyToNull(row.intentTargetClass),
                score,
                row.isDynamic ? 1 : 0,
        };
    }

    private static boolean isBlank(String text) {
        return text == null || text.trim().isEmpty();
    }

    private static String emptyToNull(String text) {
        return text == null || text.isEmpty() ? null : text;
    }
}
