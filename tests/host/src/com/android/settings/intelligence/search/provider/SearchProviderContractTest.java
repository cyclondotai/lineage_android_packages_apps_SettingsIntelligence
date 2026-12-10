/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.provider;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.android.settings.intelligence.search.query.SearchIndexRow;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.util.Arrays;
import java.util.Collections;

/** The frozen URI and cursor contract that Cyclon Core reads. */
@RunWith(JUnit4.class)
public class SearchProviderContractTest {

    @Test
    public void authorityAndColumns_areFrozen() {
        assertEquals("com.android.settings.intelligence.search", SearchProviderContract.AUTHORITY);
        assertArrayEquals(new String[] {
                "data_key",
                "title",
                "summary",
                "screen_title",
                "breadcrumbs",
                "authority",
                "package_name",
                "class_name",
                "intent_action",
                "intent_target_package",
                "intent_target_class",
                "score",
                "is_dynamic",
        }, SearchProviderContract.COLUMNS);
    }

    @Test
    public void isSearchUri_acceptsOnlyTheSearchPath() {
        final String authority = SearchProviderContract.AUTHORITY;
        assertTrue(SearchProviderContract.isSearchUri(authority, Arrays.asList("search")));
        assertFalse(SearchProviderContract.isSearchUri(authority, Arrays.asList("search", "x")));
        assertFalse(SearchProviderContract.isSearchUri(authority, Arrays.asList("query")));
        assertFalse(SearchProviderContract.isSearchUri(authority,
                Collections.<String>emptyList()));
        assertFalse(SearchProviderContract.isSearchUri(authority, null));
        assertFalse(SearchProviderContract.isSearchUri("com.android.settings",
                Arrays.asList("search")));
    }

    @Test
    public void resolveQuery_prefersQThenQueryThenSelectionArgs() {
        final String[] args = {"from args"};
        assertEquals("q", SearchProviderContract.resolveQuery("q", "query", args));
        assertEquals("query", SearchProviderContract.resolveQuery(null, "query", args));
        assertEquals("query", SearchProviderContract.resolveQuery(" ", "query", args));
        assertEquals("from args", SearchProviderContract.resolveQuery(null, null, args));
        assertNull(SearchProviderContract.resolveQuery(null, null, null));
        assertNull(SearchProviderContract.resolveQuery("", "  ", new String[0]));
        assertNull(SearchProviderContract.resolveQuery(null, null, new String[] {null}));
    }

    @Test
    public void parseLimit_defaultsAndClamps() {
        assertEquals(25, SearchProviderContract.parseLimit(null));
        assertEquals(25, SearchProviderContract.parseLimit(""));
        assertEquals(25, SearchProviderContract.parseLimit("ten"));
        assertEquals(25, SearchProviderContract.parseLimit("2.5"));
        assertEquals(10, SearchProviderContract.parseLimit("10"));
        assertEquals(10, SearchProviderContract.parseLimit(" 10 "));
        assertEquals(1, SearchProviderContract.parseLimit("0"));
        assertEquals(1, SearchProviderContract.parseLimit("-5"));
        assertEquals(50, SearchProviderContract.parseLimit("51"));
        assertEquals(50, SearchProviderContract.parseLimit("99999999999"));
        assertEquals(50, SearchProviderContract.parseLimit("50"));
    }

    @Test
    public void isAlwaysAllowedUid_isTheSystemOrThisApp() {
        final int myUid = 10_123;
        assertTrue(SearchProviderContract.isAlwaysAllowedUid(1000, myUid));
        assertTrue(SearchProviderContract.isAlwaysAllowedUid(myUid, myUid));
        assertFalse(SearchProviderContract.isAlwaysAllowedUid(10_124, myUid));
        assertFalse(SearchProviderContract.isAlwaysAllowedUid(0, myUid));
        assertFalse(SearchProviderContract.isAlwaysAllowedUid(2000, myUid));
        assertFalse(SearchProviderContract.isAlwaysAllowedUid(1_001_000, myUid));
    }

    @Test
    public void toRow_followsTheColumnOrder() {
        final SearchIndexRow row = new SearchIndexRow();
        row.dataKey = "zen_mode_manual";
        row.title = "Do Not Disturb";
        row.summary = "";
        row.screenTitle = "Modes";
        row.breadcrumbs = "Modes";
        row.authority = "com.android.settings";
        row.packageName = "com.android.settings";
        row.className = "com.android.settings.notification.modes.ZenModesListFragment";
        row.intentAction = null;
        row.intentTargetPackage = "com.android.settings";
        row.intentTargetClass = "";
        row.isDynamic = true;

        final Object[] values = SearchProviderContract.toRow(row, 265.9f);
        assertEquals(SearchProviderContract.COLUMNS.length, values.length);
        assertArrayEquals(new Object[] {
                "zen_mode_manual",
                "Do Not Disturb",
                null,
                "Modes",
                "Modes",
                "com.android.settings",
                "com.android.settings",
                "com.android.settings.notification.modes.ZenModesListFragment",
                null,
                "com.android.settings",
                null,
                265.9f,
                1,
        }, values);
        assertTrue(values[11] instanceof Float);
        assertTrue(values[12] instanceof Integer);

        row.isDynamic = false;
        assertEquals(0, SearchProviderContract.toRow(row, 1f)[12]);
    }
}
