/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.query;

/**
 * One enabled row of the static or dynamic search index, as read for ranking: its display
 * fields, where it leads, and the normalized text of its FTS4 row.
 *
 * <p>Pure Java with no Android dependencies, so it runs in host unit tests.
 */
public final class SearchIndexRow {
    /** The row's docid in its table; unique together with {@link #isDynamic}. */
    public long docId;
    /** True for a row of the dynamic tables, refreshed every search session. */
    public boolean isDynamic;

    public String dataKey;
    public String title;
    public String summary;
    public String screenTitle;
    /** The path to the setting's screen, " > " joined; the screen's own title is last. */
    public String breadcrumbs;
    public String authority;
    public String packageName;
    public String className;
    public String intentAction;
    public String intentTargetPackage;
    public String intentTargetClass;
    public int iconResId;
    public int payloadType;
    public byte[] payload;
    /** True when the row is its screen's own entry (its title is the screen title). */
    public boolean isTopLevel;

    /** The FTS4 columns: space-separated tokens from {@link SearchTextNormalizer}. */
    public String titleNorm = "";
    public String breadcrumbsNorm = "";
    public String keywordsNorm = "";
    public String entriesNorm = "";
    public String summaryNorm = "";

    /** Identity of the row across the static and dynamic tables. */
    public String rowId() {
        return (isDynamic ? "d" : "s") + docId;
    }

    @Override
    public String toString() {
        return "SearchIndexRow{" + rowId() + " " + dataKey + " '" + title + "' [" + breadcrumbs
                + "]}";
    }
}
