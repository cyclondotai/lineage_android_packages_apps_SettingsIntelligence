/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.query;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Text normalization shared by indexing and querying, so both sides of a match see the same
 * tokens. All normalization happens here, in Java: the FTS4 tables use SQLite's default
 * "simple" tokenizer over the space-separated tokens this class emits, with no reliance on the
 * porter tokenizer or the enhanced (parenthesis) query syntax.
 *
 * <p>Pure Java with no Android dependencies, so it runs in host unit tests.
 */
public final class SearchTextNormalizer {

    /** Words dropped from a query when other words remain. */
    static final Set<String> STOP_WORDS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "and", "or", "the", "for", "of", "to", "in", "on", "a", "an", "my", "with", "at")));

    private SearchTextNormalizer() {
    }

    /**
     * Lower-cased text with Latin accents removed, non-breaking and other spaces turned into
     * plain spaces, invisible characters (zero-width, soft hyphen, BOM) removed, every dash
     * turned into '-' and every apostrophe into '\''. Compatibility forms are folded (full-width
     * Latin, ligatures) and Hiragana is folded to Katakana, so Japanese queries match either.
     */
    public static String clean(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        final StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            switch (c) {
                case '\u200b': // zero width space
                case '\u200c': // zero width non-joiner
                case '\u200d': // zero width joiner
                case '\u2060': // word joiner
                case '\ufeff': // zero width no-break space (BOM)
                case '\u00ad': // soft hyphen
                    break;
                case '\u2010': // hyphen
                case '\u2011': // non-breaking hyphen
                case '\u2012': // figure dash
                case '\u2013': // en dash
                case '\u2014': // em dash
                case '\u2212': // minus sign
                    sb.append('-');
                    break;
                case '\u2018':
                case '\u2019':
                case '\u02bc':
                    sb.append('\'');
                    break;
                default:
                    sb.append(Character.isSpaceChar(c) || Character.isWhitespace(c) ? ' ' : c);
            }
        }
        // Lower-case first so that e.g. a dotted capital I decomposes to "i" + a removable dot.
        final String decomposed = Normalizer.normalize(
                sb.toString().toLowerCase(Locale.ROOT), Normalizer.Form.NFKD);
        final StringBuilder stripped = new StringBuilder(decomposed.length());
        for (int i = 0; i < decomposed.length(); i++) {
            final char c = decomposed.charAt(i);
            // Latin combining diacritics only: marks of other scripts (Thai vowels, Indic
            // matras, kana voicing) are part of their letters and stay.
            if (c < '\u0300' || c > '\u036f') {
                stripped.append(c);
            }
        }
        // Recompose what is left (Hangul syllables, voiced kana).
        final String composed = Normalizer.normalize(stripped, Normalizer.Form.NFC);
        final StringBuilder out = new StringBuilder(composed.length());
        for (int i = 0; i < composed.length(); i++) {
            final char c = composed.charAt(i);
            out.append(c >= '\u3041' && c <= '\u3096' ? (char) (c + 0x60) : c);
        }
        return out.toString();
    }

    /**
     * The searchable tokens of an indexed field, space separated, for an FTS4 column. Hyphenated
     * and apostrophe words emit both their parts and the joined word ("Wi-Fi" emits
     * "wi fi wifi", "Always-on" emits "always on alwayson"), and camel-case words emit their
     * parts too ("LiveDisplay" emits "live display livedisplay"). Returns "" when the text has
     * no letters or digits, such as a title that is only a non-breaking space.
     */
    public static String normalizeForIndex(String text) {
        final List<Word> words = words(clean(splitCamelCase(text)));
        if (words.isEmpty()) {
            return "";
        }
        final Set<String> tokens = new LinkedHashSet<>();
        for (Word word : words) {
            tokens.addAll(word.parts);
            if (word.parts.size() > 1) {
                tokens.add(join(word.parts, ""));
            }
        }
        return join(tokens, " ");
    }

    /** True when the text has at least one letter or digit. */
    public static boolean hasSearchableText(String text) {
        return !words(clean(text)).isEmpty();
    }

    /**
     * Text reduced to its query-style tokens, for comparing titles: "Sound & vibration" and
     * "sound  vibration" both give "sound vibration".
     */
    public static String normalizeForCompare(String text) {
        return join(queryTokens(text).primary, " ");
    }

    /** True when both texts have searchable text and compare equal. */
    public static boolean sameText(String a, String b) {
        final String left = normalizeForCompare(a);
        return !left.isEmpty() && left.equals(normalizeForCompare(b));
    }

    /**
     * Query-style tokens: punctuation removed, apostrophe words joined ("don't" is "dont"), and
     * hyphenated words joined when any part has at most two characters ("wi-fi" is "wifi",
     * "e-sim" is "esim", "always-on" is "alwayson") and split otherwise ("one-handed" is
     * "one handed"). {@link Tokens#alternate} holds the other form of every hyphenated word, or
     * equals {@link Tokens#primary} when there is none.
     */
    public static Tokens queryTokens(String text) {
        final List<String> primary = new ArrayList<>();
        final List<String> alternate = new ArrayList<>();
        for (Word word : words(clean(text))) {
            final List<String> parts = word.joinApostrophes();
            if (parts.size() == 1) {
                primary.add(parts.get(0));
                alternate.add(parts.get(0));
                continue;
            }
            final String joined = join(parts, "");
            if (hasShortPart(parts)) {
                primary.add(joined);
                alternate.addAll(parts);
            } else {
                primary.addAll(parts);
                alternate.add(joined);
            }
        }
        return new Tokens(primary, alternate);
    }

    /** The tokens without stop words, or all of them when every token is a stop word. */
    public static List<String> withoutStopWords(List<String> tokens) {
        final List<String> content = new ArrayList<>(tokens.size());
        for (String token : tokens) {
            if (!STOP_WORDS.contains(token)) {
                content.add(token);
            }
        }
        return content.isEmpty() ? new ArrayList<>(tokens) : content;
    }

    /** True for English locales, where the stemmer and phrase aliases apply. */
    public static boolean isEnglish(Locale locale) {
        return locale != null && "en".equals(locale.getLanguage());
    }

    /**
     * A light English suffix stripper for query matching: plurals and "-ing" forms map to their
     * base ("sounds" is "sound", "ringtones" is "ringtone", "batteries" is "battery",
     * "sleeping" is "sleep"). It is not a full stemmer and only runs for English.
     */
    public static String stem(String token) {
        final int length = token.length();
        if (length <= 3 || !isAsciiLetters(token)) {
            return token;
        }
        if (token.endsWith("ies") && length > 4) {
            return token.substring(0, length - 3) + "y";
        }
        if (token.endsWith("ing") && length > 5) {
            String base = token.substring(0, length - 3);
            if (hasVowel(base)) {
                final int b = base.length();
                if (b >= 3 && base.charAt(b - 1) == base.charAt(b - 2)
                        && "lsz".indexOf(base.charAt(b - 1)) < 0) {
                    base = base.substring(0, b - 1); // "running" -> "run"
                }
                return base;
            }
            return token;
        }
        if (token.endsWith("es") && length > 4 && "sxzh".indexOf(token.charAt(length - 3)) >= 0) {
            return token.substring(0, length - 2); // "switches" -> "switch"
        }
        if (token.endsWith("s") && !token.endsWith("ss") && !token.endsWith("us")
                && !token.endsWith("is")) {
            return token.substring(0, length - 1);
        }
        return token;
    }

    /**
     * True when the text is in a script written without spaces between words (Han, Kana,
     * Hangul, Thai and neighbours), where word-prefix matching cannot find a word inside a run
     * and substring matching is used as well.
     */
    public static boolean usesSubstringMatching(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); ) {
            final int cp = text.codePointAt(i);
            switch (Character.UnicodeScript.of(cp)) {
                case HAN:
                case HIRAGANA:
                case KATAKANA:
                case HANGUL:
                case THAI:
                case LAO:
                case KHMER:
                case MYANMAR:
                case TIBETAN:
                    return true;
                default:
                    break;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    /** Splits a token list string written by {@link #normalizeForIndex}. */
    public static List<String> splitTokens(String normalized) {
        if (normalized == null || normalized.isEmpty()) {
            return Collections.emptyList();
        }
        final List<String> tokens = new ArrayList<>();
        for (String token : normalized.split(" ")) {
            if (!token.isEmpty()) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    static String join(Iterable<String> parts, String separator) {
        final StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (sb.length() > 0) {
                sb.append(separator);
            }
            sb.append(part);
        }
        return sb.toString();
    }

    /** Query-style tokens of a text: see {@link #queryTokens}. */
    public static final class Tokens {
        public final List<String> primary;
        public final List<String> alternate;

        Tokens(List<String> primary, List<String> alternate) {
            this.primary = Collections.unmodifiableList(primary);
            this.alternate = Collections.unmodifiableList(alternate);
        }

        public boolean hasAlternate() {
            return !primary.equals(alternate);
        }
    }

    /** Inserts a hyphen at lower-to-upper case changes: "LiveDisplay" -> "Live-Display". */
    private static String splitCamelCase(String text) {
        if (text == null || text.length() < 2) {
            return text;
        }
        StringBuilder sb = null;
        for (int i = 1; i < text.length(); i++) {
            if (Character.isLowerCase(text.charAt(i - 1))
                    && Character.isUpperCase(text.charAt(i))) {
                if (sb == null) {
                    sb = new StringBuilder(text.length() + 4).append(text, 0, i);
                }
                sb.append('-');
            }
            if (sb != null) {
                sb.append(text.charAt(i));
            }
        }
        return sb == null ? text : sb.toString();
    }

    /** Words of cleaned text: runs of letters, digits and marks joined by '-' or '\''. */
    private static List<Word> words(String cleaned) {
        final List<Word> words = new ArrayList<>();
        final int length = cleaned.length();
        int i = 0;
        while (i < length) {
            if (!isTokenChar(cleaned.codePointAt(i))) {
                i += Character.charCount(cleaned.codePointAt(i));
                continue;
            }
            final Word word = new Word();
            while (true) {
                final int start = i;
                while (i < length && isTokenChar(cleaned.codePointAt(i))) {
                    i += Character.charCount(cleaned.codePointAt(i));
                }
                word.parts.add(cleaned.substring(start, i));
                if (i + 1 < length && (cleaned.charAt(i) == '-' || cleaned.charAt(i) == '\'')
                        && isTokenChar(cleaned.codePointAt(i + 1))) {
                    word.separators.add(cleaned.charAt(i));
                    i++;
                    continue;
                }
                break;
            }
            words.add(word);
        }
        return words;
    }

    private static boolean isTokenChar(int codePoint) {
        if (Character.isLetterOrDigit(codePoint)) {
            return true;
        }
        final int type = Character.getType(codePoint);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    private static boolean hasShortPart(List<String> parts) {
        for (String part : parts) {
            if (part.codePointCount(0, part.length()) <= 2) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAsciiLetters(String token) {
        for (int i = 0; i < token.length(); i++) {
            final char c = token.charAt(i);
            if (c < 'a' || c > 'z') {
                return false;
            }
        }
        return true;
    }

    private static boolean hasVowel(String text) {
        for (int i = 0; i < text.length(); i++) {
            if ("aeiouy".indexOf(text.charAt(i)) >= 0) {
                return true;
            }
        }
        return false;
    }

    private static final class Word {
        final List<String> parts = new ArrayList<>(2);
        final List<Character> separators = new ArrayList<>(1);

        /** Parts with apostrophe gaps closed, leaving only hyphen gaps. */
        List<String> joinApostrophes() {
            if (!separators.contains('\'')) {
                return parts;
            }
            final List<String> joined = new ArrayList<>(parts.size());
            StringBuilder current = new StringBuilder(parts.get(0));
            for (int i = 0; i < separators.size(); i++) {
                if (separators.get(i) == '\'') {
                    current.append(parts.get(i + 1));
                } else {
                    joined.add(current.toString());
                    current = new StringBuilder(parts.get(i + 1));
                }
            }
            joined.add(current.toString());
            return joined;
        }
    }
}
