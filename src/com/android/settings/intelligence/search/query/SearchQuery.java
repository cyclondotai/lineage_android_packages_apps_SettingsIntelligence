/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.query;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A parsed Settings search query: its token variants, the FTS4 expressions that retrieve
 * candidates for them, and the phrase aliases that apply to it.
 *
 * <p>Pure Java with no Android dependencies, so it runs in host unit tests.
 */
public final class SearchQuery {

    /** At most this many words of a query take part in matching. */
    static final int MAX_TOKENS = 10;

    /**
     * High-value English phrase aliases: what people call a setting on other phones, mapped to
     * the words Settings uses. Alias matches score below direct matches. Deliberately small and
     * phrase-level: there is no single-word synonym map.
     */
    private static final Map<String, String[]> ALIASES = new HashMap<>();

    static {
        addAlias(new String[] {"dark mode"}, "dark theme");
        addAlias(new String[] {"night mode"}, "dark theme", "night light", "extra dim");
        addAlias(new String[] {"auto lock", "screen off"}, "screen timeout");
        addAlias(new String[] {"dnd"}, "do not disturb");
        addAlias(new String[] {"aod"}, "always on display");
        addAlias(new String[] {"low power", "low power mode", "power saving", "power saving mode"},
                "battery saver");
        addAlias(new String[] {"face id", "touch id"}, "fingerprint", "device unlock",
                "screen lock");
        addAlias(new String[] {"flight mode"}, "airplane mode");
        addAlias(new String[] {"passcode"}, "screen lock", "passwords");
        addAlias(new String[] {"silent mode"}, "sound vibration", "do not disturb");
        addAlias(new String[] {"bedtime"}, "sleeping", "night light");
        addAlias(new String[] {"text size"}, "font size", "display size");
    }

    private final String mRaw;
    private final boolean mEnglish;
    private final boolean mSubstring;
    private final List<Variant> mVariants;
    private final List<Variant> mAliases;

    private SearchQuery(String raw, boolean english, boolean substring, List<Variant> variants,
            List<Variant> aliases) {
        mRaw = raw;
        mEnglish = english;
        mSubstring = substring;
        mVariants = Collections.unmodifiableList(variants);
        mAliases = Collections.unmodifiableList(aliases);
    }

    /** Parses a raw query typed by the user, for the given UI locale. */
    public static SearchQuery parse(String raw, Locale locale) {
        final boolean english = SearchTextNormalizer.isEnglish(locale);
        final SearchTextNormalizer.Tokens tokens = SearchTextNormalizer.queryTokens(raw);
        final List<Variant> variants = new ArrayList<>(2);
        final List<Variant> aliases = new ArrayList<>();
        if (!tokens.primary.isEmpty()) {
            final Variant primary = new Variant(tokens.primary, english, false);
            variants.add(primary);
            if (tokens.hasAlternate()) {
                variants.add(new Variant(tokens.alternate, english, false));
            }
            if (english) {
                String[] targets = ALIASES.get(primary.contentPhrase());
                if (targets == null) {
                    targets = ALIASES.get(primary.stemPhrase());
                }
                if (targets != null) {
                    for (String target : targets) {
                        aliases.add(new Variant(
                                SearchTextNormalizer.queryTokens(target).primary, english, true));
                    }
                }
            }
        }
        return new SearchQuery(raw, english, SearchTextNormalizer.usesSubstringMatching(raw),
                variants, aliases);
    }

    public String getRaw() {
        return mRaw;
    }

    /** True when the query has no letters or digits to search for. */
    public boolean isEmpty() {
        return mVariants.isEmpty();
    }

    public boolean isEnglish() {
        return mEnglish;
    }

    /** True for queries in scripts without word spaces, which also match by substring. */
    public boolean usesSubstringMatching() {
        return mSubstring;
    }

    /** The query as typed, then with its hyphenated words in their other form, if any. */
    public List<Variant> getVariants() {
        return mVariants;
    }

    /** The primary variant; the query must not be empty. */
    public Variant getPrimary() {
        return mVariants.get(0);
    }

    /** Alias phrases for the query, matched with a lower score. */
    public List<Variant> getAliases() {
        return mAliases;
    }

    /**
     * True when a word of the query is, starts or completes one of the given words: "debugging"
     * and "deve" both mention "debug" / "developer".
     */
    public boolean mentionsAny(Set<String> words) {
        if (isEmpty()) {
            return false;
        }
        for (Variant variant : mVariants) {
            for (String token : variant.tokens) {
                for (String word : words) {
                    if (token.startsWith(word) || (token.length() >= 3 && word.startsWith(token))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Adds alias phrases, keyed as written and stemmed ("power saving modes" also matches). */
    private static void addAlias(String[] phrases, String... targets) {
        for (String phrase : phrases) {
            ALIASES.put(phrase, targets);
            ALIASES.put(new Variant(SearchTextNormalizer.queryTokens(phrase).primary, true, false)
                    .stemPhrase(), targets);
        }
    }

    /** One tokenization of a query. */
    public static final class Variant {
        /** All words, stop words included, for phrase comparison. */
        public final List<String> allTokens;
        /** Words that must match: stop words removed unless nothing else is left. */
        public final List<String> tokens;
        /** {@link #tokens} stemmed (English) or unchanged. */
        public final List<String> stems;
        /** True for an alias phrase rather than what the user typed. */
        public final boolean isAlias;

        Variant(List<String> allTokens, boolean english, boolean isAlias) {
            final List<String> all = allTokens.size() > MAX_TOKENS
                    ? allTokens.subList(0, MAX_TOKENS) : allTokens;
            this.allTokens = Collections.unmodifiableList(new ArrayList<>(all));
            this.tokens = Collections.unmodifiableList(SearchTextNormalizer.withoutStopWords(all));
            final List<String> stems = new ArrayList<>(tokens.size());
            for (String token : tokens) {
                stems.add(english ? SearchTextNormalizer.stem(token) : token);
            }
            this.stems = Collections.unmodifiableList(stems);
            this.isAlias = isAlias;
        }

        public String phrase() {
            return SearchTextNormalizer.join(allTokens, " ");
        }

        public String contentPhrase() {
            return SearchTextNormalizer.join(tokens, " ");
        }

        public String stemPhrase() {
            return SearchTextNormalizer.join(stems, " ");
        }

        /**
         * FTS4 prefix terms, one per word: the longest common prefix of the word and its stem,
         * so "sounds" and "batteries" also find "sound" and "battery".
         */
        public List<String> ftsTerms() {
            final List<String> terms = new ArrayList<>(tokens.size());
            for (int i = 0; i < tokens.size(); i++) {
                terms.add(commonPrefix(tokens.get(i), stems.get(i)) + "*");
            }
            return terms;
        }

        /** FTS4 MATCH expression requiring every word: "sound* vibration*". */
        public String matchAllExpression() {
            return SearchTextNormalizer.join(ftsTerms(), " ");
        }

        /** FTS4 MATCH expression accepting any word: "sound* OR vibration*". */
        public String matchAnyExpression() {
            return SearchTextNormalizer.join(ftsTerms(), " OR ");
        }

        @Override
        public String toString() {
            return (isAlias ? "alias:" : "") + allTokens;
        }

        private static String commonPrefix(String a, String b) {
            final int max = Math.min(a.length(), b.length());
            int i = 0;
            while (i < max && a.charAt(i) == b.charAt(i)) {
                i++;
            }
            return i == 0 ? a : a.substring(0, i);
        }
    }
}
