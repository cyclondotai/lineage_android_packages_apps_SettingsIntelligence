/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.query;

import static com.android.settings.intelligence.search.query.FakeSearchIndex.builder;
import static com.android.settings.intelligence.search.query.FakeSearchIndex.row;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.util.Locale;

@RunWith(JUnit4.class)
public class SearchScorerTest {

    private static float score(String query, SearchIndexRow row) {
        return score(query, row, SearchScorer.MatchKind.DIRECT);
    }

    private static float score(String query, SearchIndexRow row, SearchScorer.MatchKind kind) {
        final SearchQuery parsed = SearchQuery.parse(query, Locale.US);
        return SearchScorer.score(parsed, parsed.getPrimary(), row, kind).value;
    }

    private static void assertBetter(String query, SearchIndexRow better, SearchIndexRow worse) {
        final float a = score(query, better);
        final float b = score(query, worse);
        assertTrue(String.format(Locale.ROOT, "\"%s\": %s (%.2f) should beat %s (%.2f)", query,
                better.title, a, worse.title, b), a > b);
    }

    @Test
    public void fieldWeights_titleThenBreadcrumbsThenKeywordsThenSummary() {
        final SearchIndexRow title = row("a", "Battery usage", "Battery");
        final SearchIndexRow breadcrumbs = row("b", "App usage", "Battery > Usage");
        final SearchIndexRow keywords = builder("c", "Power use").breadcrumbs("System")
                .keywords("battery").build();
        final SearchIndexRow summary = builder("d", "Power use").breadcrumbs("System")
                .summary("battery").build();
        assertBetter("battery", title, breadcrumbs);
        assertBetter("battery", breadcrumbs, keywords);
        assertBetter("battery", keywords, summary);
    }

    @Test
    public void entries_countLikeKeywords() {
        final SearchIndexRow keywords = builder("c", "Power use").keywords("vibrate").build();
        final SearchIndexRow entries = builder("d", "Power use").entries("vibrate").build();
        assertEquals(score("vibrate", keywords), score("vibrate", entries), 0.001f);
    }

    @Test
    public void exactWord_beatsStemmedWord_beatsPrefix() {
        final SearchIndexRow exact = row("a", "Sound", "System");
        final SearchIndexRow stemmed = row("b", "Sounds", "System");
        final SearchIndexRow prefix = row("c", "Soundscape", "System");
        assertBetter("sound", exact, stemmed);
        assertBetter("sound", stemmed, prefix);
    }

    @Test
    public void exactPhrase_beatsLongerTitles() {
        assertBetter("screen lock", row("a", "Screen lock", "Security"),
                row("b", "Screen lock sound", "Sound"));
        assertBetter("screen lock", row("b", "Screen lock sound", "Sound"),
                row("c", "Lock screen", "Display"));
    }

    @Test
    public void allWordsInTitle_beatWordsSpreadOverFields() {
        assertBetter("dark schedule", row("a", "Dark theme schedule", "Display"),
                row("b", "Schedule", "Display > Dark theme"));
    }

    @Test
    public void allWordsInTitle_inAnyOrder_beatAShorterTitleInTheQuery() {
        assertBetter("lock screen notifications",
                row("a", "Notifications on lock screen", "Display > Lock screen"),
                builder("b", "Lock screen").breadcrumbs("Display")
                        .summary("Notifications, shortcuts").build());
    }

    @Test
    public void titleWithinALongerQuery_beatsTheTitleWordsAlone() {
        final SearchIndexRow row = row("a", "Stay awake", "System > Power");
        final SearchIndexRow other = builder("b", "Awake").breadcrumbs("System > Power")
                .summary("Stay").build();
        assertBetter("power stay awake", row, other);
    }

    @Test
    public void allWordsAnywhere_beatSomeWords() {
        final SearchIndexRow all = row("a", "Schedule", "Display > Dark theme");
        final SearchIndexRow some = row("b", "Schedule", "Display > Night Light");
        final SearchQuery parsed = SearchQuery.parse("dark schedule", Locale.US);
        final SearchScorer.Score allScore = SearchScorer.score(parsed, parsed.getPrimary(), all,
                SearchScorer.MatchKind.PARTIAL);
        final SearchScorer.Score someScore = SearchScorer.score(parsed, parsed.getPrimary(), some,
                SearchScorer.MatchKind.PARTIAL);
        assertEquals(2, allScore.matchedTokens);
        assertEquals(1, someScore.matchedTokens);
        assertEquals(1, someScore.matchedInTitle);
        assertTrue(allScore.value > someScore.value);
    }

    @Test
    public void screenEntries_beatTheSameTitleElsewhere() {
        final SearchIndexRow screen = row("a", "Battery", "Battery");
        final SearchIndexRow other = row("b", "Battery", "Developer stuff");
        assertTrue(screen.isTopLevel);
        assertBetter("battery", screen, other);
    }

    @Test
    public void priorityKeys_beatOtherTitleMatches() {
        assertBetter("wifi", row("wifi_category", "Wi-Fi", "Internet"),
                row("wifi_other", "Wi-Fi", "Internet"));
    }

    @Test
    public void shorterTitles_beatLongerOnes() {
        assertBetter("bluetooth", row("a", "Bluetooth tethering", "Tethering"),
                row("b", "Bluetooth tethering hardware offload", "Tethering"));
    }

    @Test
    public void developerOptions_sinkUnlessAsked() {
        final SearchIndexRow developer = builder("a", "Stay awake").breadcrumbs("Developer options")
                .className("com.android.settings.development.StayAwakePreferenceController")
                .build();
        final SearchIndexRow ordinary = row("b", "Stay awake", "Display");
        assertBetter("stay awake", ordinary, developer);
        assertEquals(score("stay awake", ordinary) * SearchScorer.LOW_SIGNAL_FACTOR,
                score("stay awake", builder("a", "Stay awake").breadcrumbs("Display")
                        .className("com.android.settings.development.X").build()), 0.01f);
        assertTrue(score("developer stay awake", developer)
                > score("stay awake", developer));
    }

    @Test
    public void developerRows_areFoundByClassOrBreadcrumbs() {
        assertTrue(SearchScorer.isDeveloperRow(builder("a", "X")
                .className("com.android.settings.development.Foo").build()));
        assertTrue(SearchScorer.isDeveloperRow(row("a", "X", "System > Developer options")));
        assertTrue(!SearchScorer.isDeveloperRow(row("a", "X", "System > Options")));
    }

    @Test
    public void contributors_sinkUnlessAsked() {
        final SearchIndexRow credits = builder("contributors", "Contributors")
                .breadcrumbs("About phone").summary("People who helped with sound").build();
        final SearchIndexRow sound = builder("x", "Notifications").breadcrumbs("Apps")
                .summary("Helped with sound").build();
        assertTrue(SearchScorer.isCreditsRow(credits));
        assertBetter("sound", sound, credits);
        assertTrue(score("contributors", credits) > 100f);
    }

    @Test
    public void aliasAndPartialMatches_scoreLower() {
        final SearchIndexRow row = row("a", "Always-on display", "Lock screen");
        final float direct = score("always on display", row);
        assertEquals(direct * SearchScorer.ALIAS_FACTOR,
                score("always on display", row, SearchScorer.MatchKind.ALIAS), 0.01f);
        assertEquals(direct * SearchScorer.PARTIAL_FACTOR,
                score("always on display", row, SearchScorer.MatchKind.PARTIAL), 0.01f);
    }

    @Test
    public void scores_areContinuous() {
        final float a = score("sound", row("a", "Sound", "System"));
        final float b = score("sound", row("b", "Sound", "System settings"));
        final float c = score("sound", row("c", "Sounds", "System"));
        assertTrue(a != Math.round(a) || b != c);
    }

    @Test
    public void substringMatches_scoreCjkTitles() {
        final SearchIndexRow row = row("a", "\u753b\u9762\u306e\u660e\u308b\u3055",
                "\u30c7\u30a3\u30b9\u30d7\u30ec\u30a4");
        final SearchIndexRow crumbOnly = row("b", "\u81ea\u52d5",
                "\u30c7\u30a3\u30b9\u30d7\u30ec\u30a4 > \u660e\u308b\u3055");
        final SearchQuery parsed = SearchQuery.parse("\u660e\u308b\u3055", Locale.JAPAN);
        final float title = SearchScorer.score(parsed, parsed.getPrimary(), row,
                SearchScorer.MatchKind.SUBSTRING).value;
        final float crumb = SearchScorer.score(parsed, parsed.getPrimary(), crumbOnly,
                SearchScorer.MatchKind.SUBSTRING).value;
        assertTrue(title > 0f);
        assertTrue(title > crumb);
    }
}
