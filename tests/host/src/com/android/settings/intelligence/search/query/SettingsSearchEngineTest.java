/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.query;

import static com.android.settings.intelligence.search.query.FakeSearchIndex.builder;
import static com.android.settings.intelligence.search.query.FakeSearchIndex.describe;
import static com.android.settings.intelligence.search.query.FakeSearchIndex.titles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.util.List;
import java.util.Locale;

/** End-to-end ranking over a small index of public Settings strings. */
@RunWith(JUnit4.class)
public class SettingsSearchEngineTest {

    private static final String DEVELOPMENT =
            "com.android.settings.development.DevelopmentSettingsDashboardFragment";

    private FakeSearchIndex mIndex;
    private SettingsSearchEngine mEngine;

    @Before
    public void setUp() {
        mIndex = new FakeSearchIndex();
        mEngine = new SettingsSearchEngine(mIndex, Locale.US);

        mIndex.add("sound_settings", "Sound & vibration", "Sound & vibration");
        mIndex.add("charging_sounds", "Charging sounds and vibration", "Sound & vibration");
        mIndex.add("system_sounds", "System sounds & vibrations", "Sound & vibration");
        mIndex.add("vibrate_haptics", "Vibration & haptics", "Sound & vibration");
        mIndex.add("ring_volume", "Ring volume", "Sound & vibration");
        mIndex.add(builder("zen_mode_manual", "Do Not Disturb").breadcrumbs("Modes").dynamic()
                .build());
        mIndex.add(builder("zen_mode_sleeping", "Sleeping").breadcrumbs("Modes").dynamic()
                .build());
        mIndex.add("modes", "Modes", "Modes");
        mIndex.add("device_model", "Model", "About phone");
        mIndex.add("modify_system", "Modify system settings", "Apps > Special app access");
        mIndex.add(builder("tap_to_sleep", "Tap to sleep").breadcrumbs("Display")
                .summary("Tap the screen to turn it off").build());
        mIndex.add(builder("stay_awake", "Stay awake").breadcrumbs("Developer options")
                .summary("Screen will never sleep while charging").className(DEVELOPMENT)
                .build());
        mIndex.add(builder("edge_long_swipe", "Edge long swipe action").breadcrumbs("Buttons")
                .build());
        mIndex.add(builder("back_gesture", "Back sensitivity").breadcrumbs("System > Gestures")
                .summary("Swipe from the left or right edge to go back").build());
        mIndex.add(builder("fingerprint", "Fingerprint")
                .breadcrumbs("Security & privacy > Device unlock").dynamic().build());
        mIndex.add(builder("screen_lock", "Screen lock")
                .breadcrumbs("Security & privacy > Device unlock").dynamic().build());
        mIndex.add("device_unlock", "Device unlock", "Security & privacy");
        mIndex.add("tether_settings", "Hotspot & tethering",
                "Network & internet > Hotspot & tethering");
        mIndex.add("usb_tether", "USB tethering", "Network & internet > Hotspot & tethering");
        mIndex.add("bt_tether", "Bluetooth tethering", "Network & internet > Hotspot & tethering");
        mIndex.add(builder("tether_offload", "Tethering hardware acceleration")
                .breadcrumbs("Developer options").className(DEVELOPMENT).build());
        mIndex.add(builder("ambient_display", "Always-on display")
                .breadcrumbs("Display > Always-on display").dynamic().build());
        mIndex.add(builder("lock_screen_notifs", "Notifications on lock screen")
                .breadcrumbs("Display > Lock screen")
                .summary("Show conversations, default, and silent").build());
        mIndex.add("dark_ui_mode", "Dark theme", "Display");
        mIndex.add("dark_ui_schedule", "Schedule", "Display > Dark theme");
        mIndex.add("night_display_schedule", "Schedule", "Display > Night Light");
        mIndex.add("night_display", "Night Light", "Display");
        mIndex.add("wifi_category", "Wi-Fi", "Network & internet > Internet");
        mIndex.add("wifi_scan", "Wi\u2011Fi scanning",
                "Location > Location services > Wi\u2011Fi scanning");
        mIndex.add("wifi_hotspot", "Wi-Fi hotspot", "Network & internet > Hotspot & tethering");
        mIndex.add("widgets_lock", "Widgets on lock screen", "Display > Lock screen");
        mIndex.add("screen_timeout", "Screen timeout", "Display");
        mIndex.add("battery_saver_summary", "Battery Saver", "Battery");
        mIndex.add("airplane_mode_on", "Airplane mode", "Network & internet");
        mIndex.add("health_connect", "Health\u00a0Connect", "Security & privacy > Privacy controls");
        mIndex.add("eid", "E\u200bID", "About phone");
        mIndex.add(builder("contributors", "Contributors").breadcrumbs("About phone")
                .summary("View the people who built this sound system").build());
        mIndex.add(builder("one_handed", "One-handed mode").breadcrumbs("System > Gestures")
                .build());
        mIndex.add(builder("brightness_ja", "\u753b\u9762\u306e\u660e\u308b\u3055")
                .breadcrumbs("\u30c7\u30a3\u30b9\u30d7\u30ec\u30a4").build());
    }

    private List<SettingsSearchEngine.SearchHit> search(String query) {
        return mEngine.search(query, SettingsSearchEngine.NO_LIMIT);
    }

    private void assertTop(String query, String expectedTitle) {
        final List<SettingsSearchEngine.SearchHit> hits = search(query);
        assertFalse("No results for \"" + query + "\"", hits.isEmpty());
        assertEquals("Top result for \"" + query + "\":" + describe(hits), expectedTitle,
                hits.get(0).row.title);
    }

    private void assertTop(String query, String expectedTitle, String expectedBreadcrumbs) {
        assertTop(query, expectedTitle);
        assertEquals(expectedBreadcrumbs, search(query).get(0).row.breadcrumbs);
    }

    @Test
    public void sleepMode_findsTheSleepingMode() {
        assertTop("Sleep mode", "Sleeping");
    }

    @Test
    public void soundsVibration_findsSoundAndVibrationFirst() {
        assertTop("sounds vibration", "Sound & vibration");
        assertTop("sounds and vibration", "Sound & vibration");
        assertTop("Sound & Vibration", "Sound & vibration");
    }

    @Test
    public void stopWords_doNotChangeTheRanking() {
        assertEquals(titles(search("sounds vibration")), titles(search("sounds and vibration")));
    }

    @Test
    public void edgeSwipe_findsTheEdgeSwipeAction() {
        assertTop("edge swipe", "Edge long swipe action");
        assertTrue(titles(search("edge swipe")).contains("Back sensitivity"));
    }

    @Test
    public void doNotDisturb_findsTheDynamicMode() {
        assertTop("Do Not Disturb", "Do Not Disturb", "Modes");
        assertTop("do not disturb", "Do Not Disturb");
        assertTop("dnd", "Do Not Disturb");
    }

    @Test
    public void fingerprint_findsTheDynamicRowWithItsBreadcrumbs() {
        assertTop("Fingerprint", "Fingerprint", "Security & privacy > Device unlock");
        assertTop("fing", "Fingerprint");
    }

    @Test
    public void tethering_putsTheScreenFirstAndDeveloperOptionsBelowOtherTitles() {
        final List<String> titles = titles(search("tethering"));
        assertEquals("Hotspot & tethering", titles.get(0));
        final int developer = titles.indexOf("Tethering hardware acceleration");
        assertTrue(titles.toString(), developer > titles.indexOf("USB tethering"));
        assertTrue(titles.toString(), developer > titles.indexOf("Bluetooth tethering"));
    }

    @Test
    public void developerRows_riseWhenTheQueryAsksForThem() {
        final List<String> plain = titles(search("acceleration"));
        assertEquals("Tethering hardware acceleration", plain.get(0));
        final List<SettingsSearchEngine.SearchHit> sleep = search("sleep");
        final List<SettingsSearchEngine.SearchHit> devSleep = search("developer sleep");
        assertEquals("Stay awake", sleep.get(sleep.size() - 1).row.title);
        assertEquals("Stay awake", devSleep.get(0).row.title);
    }

    @Test
    public void mod_prefixFindsModesAndModel() {
        final List<String> titles = titles(search("mod"));
        assertTrue(titles.toString(), titles.subList(0, 2).contains("Modes"));
        assertTrue(titles.toString(), titles.subList(0, 2).contains("Model"));
        assertEquals("Modify system settings", titles.get(2));
        // Rows on the Modes screen follow the titles that match.
        assertTrue(titles.contains("Do Not Disturb"));
    }

    @Test
    public void alwaysOnDisplay_matchesWithOrWithoutTheHyphen() {
        assertTop("Always on display", "Always-on display");
        assertTop("always-on display", "Always-on display");
        assertTop("alwayson", "Always-on display");
        assertTop("AOD", "Always-on display");
    }

    @Test
    public void aliasResults_rankBelowDirectMatchesOfTheSameStrength() {
        final float direct = search("always on display").get(0).score;
        final float alias = search("aod").get(0).score;
        assertTrue(alias < direct);
    }

    @Test
    public void darkSchedule_findsTheDarkThemeSchedule() {
        assertTop("dark schedule", "Schedule", "Display > Dark theme");
        assertTop("dark theme schedule", "Schedule", "Display > Dark theme");
    }

    @Test
    public void darkMode_findsDarkThemeThroughAnAlias() {
        assertTop("dark mode", "Dark theme");
    }

    @Test
    public void wifiSpellings_allFindWifiFirst() {
        assertTop("wifi", "Wi-Fi");
        assertTop("wi-fi", "Wi-Fi");
        assertTop("Wi\u2011Fi", "Wi-Fi");
        assertTop("wi fi", "Wi-Fi");
        assertTop("WIFI", "Wi-Fi");
    }

    @Test
    public void unicodeTitles_matchPlainQueries() {
        assertTop("health connect", "Health\u00a0Connect");
        assertTop("eid", "E\u200bID");
        assertTop("e\u200bid", "E\u200bID");
    }

    @Test
    public void oneHanded_matchesWithOrWithoutTheHyphen() {
        assertTop("one handed", "One-handed mode");
        assertTop("one-handed", "One-handed mode");
        assertTop("onehanded", "One-handed mode");
    }

    @Test
    public void phraseAliases_findTheirSettings() {
        assertTop("auto lock", "Screen timeout");
        assertTop("low power mode", "Battery Saver");
        assertTop("flight mode", "Airplane mode");
        final List<String> faceId = titles(search("face id"));
        assertTrue(faceId.toString(), faceId.subList(0, 3).containsAll(
                java.util.Arrays.asList("Screen lock", "Device unlock", "Fingerprint")));
    }

    @Test
    public void unmatchedExtraWord_fallsBackToTheOtherWords() {
        final List<SettingsSearchEngine.SearchHit> hits = search("fingerprint zzzz");
        assertEquals("Fingerprint", hits.get(0).row.title);
        assertTrue(hits.get(0).score < search("fingerprint").get(0).score);
    }

    @Test
    public void unmatchedSingleWord_hasNoResults() {
        assertTrue(search("zzzz").isEmpty());
    }

    @Test
    public void emptyQueries_haveNoResults() {
        assertTrue(search("").isEmpty());
        assertTrue(search("   ").isEmpty());
        assertTrue(search("\u00a0\u200b").isEmpty());
        assertTrue(search(null).isEmpty());
        assertTrue(mIndex.matchExpressions.isEmpty());
    }

    @Test
    public void ftsExpressions_arePlainPrefixTerms() {
        search("Sounds & (vibration)");
        assertTrue(mIndex.matchExpressions.toString(),
                mIndex.matchExpressions.contains("sound* vibration*"));
        for (String expression : mIndex.matchExpressions) {
            assertFalse(expression, expression.contains("(") || expression.contains("\"")
                    || expression.contains("&") || expression.contains("-"));
        }
    }

    @Test
    public void cjkQuery_findsWordsInsideARun() {
        assertTop("\u660e\u308b\u3055", "\u753b\u9762\u306e\u660e\u308b\u3055");
        assertEquals(1, mIndex.substringQueries.size());
    }

    @Test
    public void cjkQuery_matchesHiraganaAndKatakanaAlike() {
        // "Display" written in hiragana finds the katakana breadcrumb.
        assertTop("\u3067\u3043\u3059\u3077\u308c\u3044", "\u753b\u9762\u306e\u660e\u308b\u3055");
    }

    @Test
    public void englishQuery_doesNotUseSubstringMatching() {
        search("brightness");
        assertTrue(mIndex.substringQueries.isEmpty());
    }

    @Test
    public void nonEnglishLocale_hasNoAliasesOrStemming() {
        final SettingsSearchEngine german = new SettingsSearchEngine(mIndex, Locale.GERMANY);
        assertTrue(german.search("aod", SettingsSearchEngine.NO_LIMIT).isEmpty());
        // Without stemming "sleeping" is still a prefix of nothing but the word itself.
        assertTrue(titles(german.search("sleeping", SettingsSearchEngine.NO_LIMIT))
                .contains("Sleeping"));
        assertTrue(german.search("sleeps", SettingsSearchEngine.NO_LIMIT).isEmpty());
        assertFalse(search("sleeps").isEmpty());
    }

    @Test
    public void limit_capsTheResults() {
        assertEquals(2, mEngine.search("sound", 2).size());
        assertTrue(mEngine.search("sound", 0).isEmpty());
    }

    @Test
    public void duplicateKeys_appearOnce() {
        mIndex.add(builder("fingerprint", "Fingerprint unlock")
                .breadcrumbs("Security & privacy > Device unlock").build());
        int count = 0;
        for (SettingsSearchEngine.SearchHit hit : search("fingerprint")) {
            if (hit.row.dataKey.equals("fingerprint")) {
                count++;
            }
        }
        assertEquals(1, count);
    }

    @Test
    public void sameTitleAndBreadcrumbs_appearOnce() {
        mIndex.add(builder("dashboard_tile_pref_fingerprint", "Fingerprint")
                .breadcrumbs("Security & privacy > Device unlock").build());
        assertEquals(1, search("fingerprint").size());
    }

    @Test
    public void sameTitleOnDifferentScreens_bothAppear() {
        final List<SettingsSearchEngine.SearchHit> hits = search("schedule");
        assertEquals(2, hits.size());
    }

    @Test
    public void equalScores_keepAStableOrder() {
        assertEquals(titles(search("schedule")), titles(search("schedule")));
        final List<SettingsSearchEngine.SearchHit> hits = search("schedule");
        assertEquals("Display > Dark theme", hits.get(0).row.breadcrumbs);
    }

    @Test
    public void catalystRow_replacesStaticLegacyDuplicateAndKeepsHigherScore() {
        final FakeSearchIndex index = new FakeSearchIndex();
        index.add(builder("dark_ui_mode", "Dark theme")
                .breadcrumbs("Display")
                .keywords("theme dark mode night")
                .build());
        index.add(builder("CS:dark_ui_mode/dark_ui_mode", "Dark theme")
                .breadcrumbs("Display")
                .dynamic()
                .build());
        final SettingsSearchEngine engine = new SettingsSearchEngine(index, Locale.US);
        final List<SettingsSearchEngine.SearchHit> hits = engine.search("dark theme", 10);
        assertEquals(1, hits.size());
        assertEquals("CS:dark_ui_mode/dark_ui_mode", hits.get(0).row.dataKey);
    }

    @Test
    public void catalystRow_collapsesWithLegacyRowEvenWhenBreadcrumbsDiffer() {
        final FakeSearchIndex index = new FakeSearchIndex();
        index.add(builder("dark_ui_mode", "Dark theme")
                .breadcrumbs("Display")
                .build());
        index.add(builder("CS:dark_ui_mode/dark_ui_mode", "Dark theme")
                .breadcrumbs("Dark theme")
                .dynamic()
                .build());
        final SettingsSearchEngine engine = new SettingsSearchEngine(index, Locale.US);
        final List<SettingsSearchEngine.SearchHit> hits = engine.search("dark theme", 10);
        assertEquals(1, hits.size());
        assertEquals("CS:dark_ui_mode/dark_ui_mode", hits.get(0).row.dataKey);
    }
}
