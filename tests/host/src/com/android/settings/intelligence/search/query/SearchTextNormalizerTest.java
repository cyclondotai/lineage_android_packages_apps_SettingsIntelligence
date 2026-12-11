/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.query;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

@RunWith(JUnit4.class)
public class SearchTextNormalizerTest {

    private static List<String> list(String... words) {
        return Arrays.asList(words);
    }

    private static List<String> indexTokens(String text) {
        return SearchTextNormalizer.splitTokens(SearchTextNormalizer.normalizeForIndex(text));
    }

    @Test
    public void clean_foldsSpacesInvisiblesDashesAndCase() {
        assertEquals("health connect", SearchTextNormalizer.clean("Health\u00a0Connect"));
        assertEquals("eid", SearchTextNormalizer.clean("E\u200bID"));
        assertEquals("eid", SearchTextNormalizer.clean("E\u200c\u200d\u2060\ufeffI\u00adD"));
        assertEquals("wi-fi", SearchTextNormalizer.clean("Wi\u2011Fi"));
        assertEquals("a-b-c", SearchTextNormalizer.clean("a\u2013b\u2014c"));
        assertEquals("don't", SearchTextNormalizer.clean("Don\u2019t"));
        assertEquals("", SearchTextNormalizer.clean(null));
    }

    @Test
    public void clean_removesLatinDiacritics() {
        assertEquals("cafe", SearchTextNormalizer.clean("Caf\u00e9"));
        assertEquals("cafe", SearchTextNormalizer.clean("Cafe\u0301"));
        assertEquals("ubersicht", SearchTextNormalizer.clean("\u00dcbersicht"));
        assertEquals("ecran", SearchTextNormalizer.clean("\u00c9cran"));
    }

    @Test
    public void clean_keepsKanaVoicingAndFoldsHiraganaToKatakana() {
        // "de" in hiragana and katakana are the same after cleaning; the voicing mark stays.
        assertEquals(SearchTextNormalizer.clean("\u30c7"), SearchTextNormalizer.clean("\u3067"));
        assertFalse(SearchTextNormalizer.clean("\u30c7").equals(
                SearchTextNormalizer.clean("\u30c6")));
    }

    @Test
    public void normalizeForIndex_emitsSplitAndJoinedHyphenWords() {
        assertEquals(list("wi", "fi", "wifi"), indexTokens("Wi-Fi"));
        assertEquals(list("wi", "fi", "wifi", "scanning"), indexTokens("Wi\u2011Fi scanning"));
        assertEquals(list("one", "handed", "onehanded", "mode"), indexTokens("One-handed mode"));
        assertEquals(list("always", "on", "alwayson", "display"),
                indexTokens("Always-on display"));
    }

    @Test
    public void normalizeForIndex_splitsCamelCaseProductNames() {
        assertEquals(list("live", "display", "livedisplay"), indexTokens("LiveDisplay"));
    }

    @Test
    public void normalizeForIndex_dropsPunctuationAndDuplicates() {
        assertEquals(list("sound", "vibration"), indexTokens("Sound & vibration"));
        assertEquals(list("sound"), indexTokens("Sound, sound (SOUND)"));
    }

    @Test
    public void normalizeForIndex_isEmptyForBlankText() {
        assertEquals("", SearchTextNormalizer.normalizeForIndex("\u00a0"));
        assertEquals("", SearchTextNormalizer.normalizeForIndex(" \u200b "));
        assertEquals("", SearchTextNormalizer.normalizeForIndex(null));
        assertFalse(SearchTextNormalizer.hasSearchableText("\u00a0"));
        assertFalse(SearchTextNormalizer.hasSearchableText(" - "));
        assertTrue(SearchTextNormalizer.hasSearchableText("NFC"));
    }

    @Test
    public void sameText_ignoresCaseSpacingAndPunctuation() {
        assertTrue(SearchTextNormalizer.sameText("Wi-Fi scanning", "Wi\u2011Fi\u00a0scanning"));
        assertTrue(SearchTextNormalizer.sameText("Sound & vibration", "sound vibration"));
        assertFalse(SearchTextNormalizer.sameText("Sound", "Sounds"));
        assertFalse(SearchTextNormalizer.sameText("\u00a0", "\u00a0"));
        assertFalse(SearchTextNormalizer.sameText(null, null));
    }

    @Test
    public void queryTokens_joinShortHyphenPartsAndSplitLongOnes() {
        assertEquals(list("wifi"), SearchTextNormalizer.queryTokens("wi-fi").primary);
        assertEquals(list("wi", "fi"), SearchTextNormalizer.queryTokens("wi-fi").alternate);
        assertEquals(list("esim"), SearchTextNormalizer.queryTokens("e-SIM").primary);
        assertEquals(list("alwayson", "display"),
                SearchTextNormalizer.queryTokens("Always-on display").primary);
        assertEquals(list("one", "handed"), SearchTextNormalizer.queryTokens("one-handed").primary);
        assertEquals(list("onehanded"), SearchTextNormalizer.queryTokens("one-handed").alternate);
    }

    @Test
    public void queryTokens_withoutHyphensHaveNoAlternate() {
        final SearchTextNormalizer.Tokens tokens =
                SearchTextNormalizer.queryTokens("Sound & (vibration)");
        assertEquals(list("sound", "vibration"), tokens.primary);
        assertFalse(tokens.hasAlternate());
    }

    @Test
    public void queryTokens_joinApostrophes() {
        assertEquals(list("dont", "disturb"),
                SearchTextNormalizer.queryTokens("Don\u2019t disturb").primary);
    }

    @Test
    public void withoutStopWords_keepsStopWordsWhenNothingElseIsLeft() {
        assertEquals(list("sounds", "vibration"),
                SearchTextNormalizer.withoutStopWords(list("sounds", "and", "vibration")));
        assertEquals(list("battery"),
                SearchTextNormalizer.withoutStopWords(list("the", "battery", "of", "my")));
        assertEquals(list("on", "the"), SearchTextNormalizer.withoutStopWords(list("on", "the")));
        assertEquals(Collections.emptyList(),
                SearchTextNormalizer.withoutStopWords(Collections.<String>emptyList()));
    }

    @Test
    public void stem_handlesCommonEnglishEndings() {
        assertEquals("sound", SearchTextNormalizer.stem("sounds"));
        assertEquals("battery", SearchTextNormalizer.stem("batteries"));
        assertEquals("sleep", SearchTextNormalizer.stem("sleeping"));
        assertEquals("run", SearchTextNormalizer.stem("running"));
        assertEquals("call", SearchTextNormalizer.stem("calling"));
        assertEquals("switch", SearchTextNormalizer.stem("switches"));
        assertEquals("setting", SearchTextNormalizer.stem("settings"));
    }

    @Test
    public void stem_leavesShortAndExceptionalWordsAlone() {
        assertEquals("gps", SearchTextNormalizer.stem("gps"));
        assertEquals("bus", SearchTextNormalizer.stem("bus"));
        assertEquals("glass", SearchTextNormalizer.stem("glass"));
        assertEquals("status", SearchTextNormalizer.stem("status"));
        assertEquals("analysis", SearchTextNormalizer.stem("analysis"));
        assertEquals("ring", SearchTextNormalizer.stem("ring"));
        assertEquals("thing", SearchTextNormalizer.stem("thing"));
        assertEquals("\u00e9t\u00e9s", SearchTextNormalizer.stem("\u00e9t\u00e9s"));
    }

    @Test
    public void isEnglish_checksTheLanguageOnly() {
        assertTrue(SearchTextNormalizer.isEnglish(Locale.US));
        assertTrue(SearchTextNormalizer.isEnglish(Locale.UK));
        assertTrue(SearchTextNormalizer.isEnglish(Locale.forLanguageTag("en-IN")));
        assertFalse(SearchTextNormalizer.isEnglish(Locale.GERMANY));
        assertFalse(SearchTextNormalizer.isEnglish(Locale.JAPAN));
        assertFalse(SearchTextNormalizer.isEnglish(null));
    }

    @Test
    public void usesSubstringMatching_forScriptsWithoutSpaces() {
        assertTrue(SearchTextNormalizer.usesSubstringMatching("\u660e\u308b\u3055"));
        assertTrue(SearchTextNormalizer.usesSubstringMatching(
                "\u30c7\u30a3\u30b9\u30d7\u30ec\u30a4"));
        assertTrue(SearchTextNormalizer.usesSubstringMatching("\ud654\uba74"));
        assertTrue(SearchTextNormalizer.usesSubstringMatching("\u0e40\u0e2a\u0e35\u0e22\u0e07"));
        assertTrue(SearchTextNormalizer.usesSubstringMatching("wifi \u8bbe\u7f6e"));
        assertFalse(SearchTextNormalizer.usesSubstringMatching("Bildschirm"));
        assertFalse(SearchTextNormalizer.usesSubstringMatching("\u042d\u043a\u0440\u0430\u043d"));
        assertFalse(SearchTextNormalizer.usesSubstringMatching(""));
    }
}
