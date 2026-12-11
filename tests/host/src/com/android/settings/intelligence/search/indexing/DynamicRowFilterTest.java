/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.indexing;

import static org.junit.Assert.assertEquals;

import com.android.settings.intelligence.search.query.SearchTextNormalizer;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@RunWith(JUnit4.class)
public class DynamicRowFilterTest {

    /** A dynamic row: key, title, className, intentAction. */
    private static String[] row(String key, String title) {
        return new String[] {key, title, "com.android.settings.Fragment", null};
    }

    private static String[] row(String key, String title, String className, String intentAction) {
        return new String[] {key, title, className, intentAction};
    }

    private static List<String> keep(List<String[]> rows, Set<String> staticKeys,
            Set<String> staticTitles) {
        final List<String> keys = new ArrayList<>();
        for (String[] row : DynamicRowFilter.filter(rows, r -> r[0], r -> r[1], r -> r[2],
                r -> r[3], staticKeys, staticTitles)) {
            keys.add(row[0]);
        }
        return keys;
    }

    private static Set<String> titles(String... titles) {
        final Set<String> set = new HashSet<>();
        for (String title : titles) {
            set.add(SearchTextNormalizer.normalizeForCompare(title));
        }
        return set;
    }

    @Test
    public void dropsRowsWithoutKeyOrSearchableTitle() {
        final List<String[]> rows = Arrays.asList(
                row("a", "Fingerprint"),
                row(null, "No key"),
                row("", "Empty key"),
                row("b", null),
                row("c", "\u00a0"),
                row("d", " \u200b "));
        assertEquals(Arrays.asList("a"),
                keep(rows, Collections.<String>emptySet(), Collections.<String>emptySet()));
    }

    @Test
    public void keepsTheFirstRowOfEachKey() {
        final List<String[]> rows = Arrays.asList(
                row("account_1", "Cyclon Services"),
                row("account_1", "Cyclon Services"),
                row("account_2", "Google sync"));
        assertEquals(Arrays.asList("account_1", "account_2"),
                keep(rows, Collections.<String>emptySet(), Collections.<String>emptySet()));
    }

    @Test
    public void dropsKeysTheStaticIndexAlreadyHas() {
        final List<String[]> rows = Arrays.asList(row("CS:dark_ui_mode", "Dark theme"),
                row("zen_mode_manual", "Do Not Disturb"));
        assertEquals(Arrays.asList("zen_mode_manual"),
                keep(rows, new HashSet<>(Arrays.asList("CS:dark_ui_mode")),
                        Collections.<String>emptySet()));
    }

    @Test
    public void dropsDashboardTilesDuplicatingAnEnabledStaticTitle() {
        final List<String[]> rows = Arrays.asList(
                row("dashboard_tile_pref_com.android.settings.Battery", "Battery"),
                row("dashboard_tile_pref_com.example.Wellbeing", "Digital Wellbeing"),
                row("battery_extra", "Battery"));
        assertEquals(Arrays.asList("dashboard_tile_pref_com.example.Wellbeing", "battery_extra"),
                keep(rows, Collections.<String>emptySet(), titles("BATTERY", "Storage")));
    }

    @Test
    public void tileTitlesCompareNormalized() {
        final List<String[]> rows = Collections.singletonList(
                row("dashboard_tile_pref_x", "Health\u00a0Connect"));
        assertEquals(Collections.emptyList(), keep(rows, Collections.<String>emptySet(),
                titles("Health Connect")));
    }

    @Test
    public void dropsRowsWithoutClassNameOrIntentAction() {
        final List<String[]> rows = Arrays.asList(
                row("ok_fragment", "Sleeping", "com.android.settings.ModesFragment", null),
                row("ok_intent", "Dark theme", null, "android.intent.action.MAIN"),
                row("dead_null", "Orphan tile", null, null),
                row("dead_blank", "Blank tile", "   ", ""));
        assertEquals(Arrays.asList("ok_fragment", "ok_intent"),
                keep(rows, Collections.<String>emptySet(), Collections.<String>emptySet()));
    }
}
