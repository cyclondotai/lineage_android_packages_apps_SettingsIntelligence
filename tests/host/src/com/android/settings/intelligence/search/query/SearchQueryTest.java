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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

@RunWith(JUnit4.class)
public class SearchQueryTest {

    private static SearchQuery english(String raw) {
        return SearchQuery.parse(raw, Locale.US);
    }

    private static List<String> aliasPhrases(SearchQuery query) {
        final List<String> phrases = new ArrayList<>();
        for (SearchQuery.Variant alias : query.getAliases()) {
            assertTrue(alias.isAlias);
            phrases.add(alias.phrase());
        }
        return phrases;
    }

    @Test
    public void stopWords_areDroppedFromMatchingButKeptForPhrases() {
        final SearchQuery.Variant variant = english("sounds and vibration").getPrimary();
        assertEquals(Arrays.asList("sounds", "and", "vibration"), variant.allTokens);
        assertEquals(Arrays.asList("sounds", "vibration"), variant.tokens);
        assertEquals("sounds and vibration", variant.phrase());
        assertEquals("sounds vibration", variant.contentPhrase());
        assertEquals("sound vibration", variant.stemPhrase());
    }

    @Test
    public void matchExpressions_usePrefixTermsOfTheStem() {
        final SearchQuery.Variant variant = english("Sounds & vibration").getPrimary();
        assertEquals("sound* vibration*", variant.matchAllExpression());
        assertEquals("sound* OR vibration*", variant.matchAnyExpression());
        // The common prefix of "batteries" and its stem "battery" also finds "battery".
        assertEquals("batter*", english("batteries").getPrimary().matchAllExpression());
        assertEquals("sleep*", english("sleeping").getPrimary().matchAllExpression());
    }

    @Test
    public void matchExpressions_neverCarryFtsSyntax() {
        final String expression = english("\"wi-fi\" (hotspot) NEAR -tethering: OR*")
                .getPrimary().matchAllExpression();
        // "or" is a stop word; FTS operators are upper case, and every term is lower case.
        assertEquals("wifi* hotspot* near* tether*", expression);
        assertEquals("or*", english("OR").getPrimary().matchAllExpression());
    }

    @Test
    public void hyphenatedQueries_haveTwoVariants() {
        final SearchQuery query = english("wi-fi calling");
        assertEquals(2, query.getVariants().size());
        assertEquals("wifi calling", query.getVariants().get(0).phrase());
        assertEquals("wi fi calling", query.getVariants().get(1).phrase());
        assertEquals(1, english("wifi calling").getVariants().size());
    }

    @Test
    public void englishPhraseAliases() {
        assertEquals(Arrays.asList("always on display"), aliasPhrases(english("AOD")));
        assertEquals(Arrays.asList("do not disturb"), aliasPhrases(english("dnd")));
        assertEquals(Arrays.asList("dark theme"), aliasPhrases(english("Dark mode")));
        assertEquals(Arrays.asList("battery saver"), aliasPhrases(english("low power mode")));
        assertEquals(Arrays.asList("airplane mode"), aliasPhrases(english("flight mode")));
        assertEquals(Arrays.asList("fingerprint", "device unlock", "screen lock"),
                aliasPhrases(english("Face ID")));
        assertEquals(Arrays.asList("screen timeout"), aliasPhrases(english("auto-lock")));
    }

    @Test
    public void aliases_matchWholePhrasesOnly() {
        assertTrue(aliasPhrases(english("dark")).isEmpty());
        assertTrue(aliasPhrases(english("mode")).isEmpty());
        assertTrue(aliasPhrases(english("dark mode schedule")).isEmpty());
    }

    @Test
    public void aliases_matchStemmedAndStopWordForms() {
        assertEquals(Arrays.asList("battery saver"), aliasPhrases(english("power saving modes")));
        assertEquals(Arrays.asList("dark theme"), aliasPhrases(english("the dark mode")));
    }

    @Test
    public void aliases_areEnglishOnly() {
        assertTrue(SearchQuery.parse("aod", Locale.GERMANY).getAliases().isEmpty());
        assertTrue(SearchQuery.parse("dark mode", Locale.FRANCE).getAliases().isEmpty());
    }

    @Test
    public void stemming_isEnglishOnly() {
        assertEquals(Arrays.asList("sound"), english("sounds").getPrimary().stems);
        assertEquals(Arrays.asList("sounds"),
                SearchQuery.parse("sounds", Locale.GERMANY).getPrimary().stems);
        assertEquals("sounds*",
                SearchQuery.parse("sounds", Locale.GERMANY).getPrimary().matchAllExpression());
    }

    @Test
    public void emptyQueries() {
        assertTrue(english("").isEmpty());
        assertTrue(english(null).isEmpty());
        assertTrue(english(" &&& ").isEmpty());
        assertTrue(english("\u00a0\u200b").isEmpty());
        assertFalse(english("a").isEmpty());
    }

    @Test
    public void onlyStopWords_areSearchedAsTheyAre() {
        assertEquals(Arrays.asList("on", "the"), english("on the").getPrimary().tokens);
    }

    @Test
    public void longQueries_areCappedAtMaxTokens() {
        final StringBuilder raw = new StringBuilder();
        for (int i = 0; i < 15; i++) {
            raw.append("word").append((char) ('a' + i)).append(' ');
        }
        assertEquals(SearchQuery.MAX_TOKENS, english(raw.toString()).getPrimary().tokens.size());
    }

    @Test
    public void substringMatching_followsTheQueryScript() {
        assertTrue(SearchQuery.parse("\u660e\u308b\u3055", Locale.JAPAN).usesSubstringMatching());
        assertTrue(english("\u660e\u308b\u3055").usesSubstringMatching());
        assertFalse(SearchQuery.parse("brightness", Locale.JAPAN).usesSubstringMatching());
    }

    @Test
    public void mentionsAny_matchesWordsAndTheirPrefixes() {
        assertTrue(english("developer options").mentionsAny(SearchScorer.DEVELOPER_WORDS));
        assertTrue(english("deve").mentionsAny(SearchScorer.DEVELOPER_WORDS));
        assertTrue(english("USB debugging").mentionsAny(SearchScorer.DEVELOPER_WORDS));
        assertFalse(english("sleep").mentionsAny(SearchScorer.DEVELOPER_WORDS));
        assertFalse(english("de").mentionsAny(SearchScorer.DEVELOPER_WORDS));
        assertTrue(english("contributors").mentionsAny(SearchScorer.CREDITS_WORDS));
        assertFalse(english("").mentionsAny(SearchScorer.CREDITS_WORDS));
    }
}
