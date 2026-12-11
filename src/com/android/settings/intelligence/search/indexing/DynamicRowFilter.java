/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.indexing;

import com.android.settings.intelligence.search.query.SearchTextNormalizer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Picks the rows of a provider's {@code dynamic_indexables_raw} to index, which repeat
 * themselves and the static index:
 *
 * <ul>
 *   <li>rows without a searchable title (null, blank or a lone non-breaking space) are dropped;
 *   <li>a key is kept once (Settings lists some dashboard tiles twice);
 *   <li>a key already in the static index is left to the static row;
 *   <li>a dashboard tile ({@code dashboard_tile_pref_*}) whose title is already an enabled
 *       static row is dropped, since the static row leads to the same page.
 * </ul>
 *
 * <p>Pure Java with no Android dependencies, so it runs in host unit tests.
 */
public final class DynamicRowFilter {

    /** Key prefix of the rows Settings adds for its dashboard tiles. */
    public static final String DASHBOARD_TILE_KEY_PREFIX = "dashboard_tile_pref_";

    private DynamicRowFilter() {
    }

    /**
     * @param rows dynamic rows in provider order
     * @param keyOf a row's key
     * @param titleOf a row's title
     * @param classNameOf a row's fragment class name (nullable)
     * @param intentActionOf a row's direct intent action (nullable)
     * @param staticKeys keys of every static row
     * @param enabledStaticTitles {@link SearchTextNormalizer#normalizeForCompare normalized}
     *     titles of the enabled static rows
     */
    public static <T> List<T> filter(List<T> rows, Function<T, String> keyOf,
            Function<T, String> titleOf, Function<T, String> classNameOf,
            Function<T, String> intentActionOf, Set<String> staticKeys,
            Set<String> enabledStaticTitles) {
        final List<T> kept = new ArrayList<>(rows.size());
        final Set<String> seenKeys = new HashSet<>();
        for (T row : rows) {
            final String key = keyOf.apply(row);
            final String title = titleOf.apply(row);
            if (key == null || key.isEmpty() || !SearchTextNormalizer.hasSearchableText(title)) {
                continue;
            }
            if (isBlank(classNameOf.apply(row)) && isBlank(intentActionOf.apply(row))) {
                // Tapping a row with neither fragment class nor intent action silently finishes
                // in SearchResultTrampoline and cannot be opened by Core either.
                continue;
            }
            if (staticKeys.contains(key) || !seenKeys.add(key)) {
                continue;
            }
            if (key.startsWith(DASHBOARD_TILE_KEY_PREFIX) && enabledStaticTitles.contains(
                    SearchTextNormalizer.normalizeForCompare(title))) {
                continue;
            }
            kept.add(row);
        }
        return kept;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
