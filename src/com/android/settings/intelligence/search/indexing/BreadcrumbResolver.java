/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.indexing;

import com.android.settings.intelligence.search.query.SearchTextNormalizer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Builds a setting's breadcrumbs (the screens leading to it) from the site map's parent-child
 * screen pairs, at index time, so each row stores its full path.
 *
 * <p>Like {@code SiteMapManager#buildBreadCrumb}, a screen's parent is found by its class and
 * title; when that pair is missing it falls back to the class alone, and for rows without a
 * class (direct-intent rows) to the screen title alone. A row without a screen title (such as a
 * dashboard tile) takes the title of its class's screen.
 *
 * <p>Pure Java with no Android dependencies, so it runs in host unit tests.
 */
public final class BreadcrumbResolver {

    /** Joins breadcrumbs in the database and the search provider's breadcrumbs column. */
    public static final String SEPARATOR = " > ";

    private static final int MAX_DEPTH = 10;

    private final List<Pair> mPairs = new ArrayList<>();

    /** Adds one site map pair: {@code childClass} (titled {@code childTitle}) is opened from
     * {@code parentClass} (titled {@code parentTitle}). */
    public void addPair(String parentClass, String parentTitle, String childClass,
            String childTitle) {
        mPairs.add(new Pair(trim(parentClass), trim(parentTitle), trim(childClass),
                trim(childTitle)));
    }

    /**
     * The breadcrumbs of a row, root first and its own screen last; empty when nothing is
     * known about its screen.
     *
     * @param className the row's fragment class, or null
     * @param screenTitle the row's screen title, or null
     * @param fallbackClassName another class to take the screen title from when the row has
     *     neither a screen title nor a known class, such as its intent target class
     */
    public List<String> resolve(String className, String screenTitle, String fallbackClassName) {
        String currentClass = trim(className);
        String currentTitle = trim(screenTitle);
        if (currentTitle == null) {
            currentTitle = titleOfClass(currentClass);
            if (currentTitle == null) {
                final String fallback = trim(fallbackClassName);
                currentTitle = titleOfClass(fallback);
                if (currentTitle != null) {
                    currentClass = fallback;
                }
            }
        }
        if (currentTitle == null) {
            return Collections.emptyList();
        }
        final List<String> breadcrumbs = new ArrayList<>();
        breadcrumbs.add(currentTitle);
        final Set<Pair> visited = new HashSet<>();
        for (int depth = 0; depth < MAX_DEPTH; depth++) {
            final Pair parent = lookUpParent(currentClass, currentTitle);
            if (parent == null || !visited.add(parent)) {
                break;
            }
            if (parent.parentTitle != null && !breadcrumbs.contains(parent.parentTitle)) {
                breadcrumbs.add(0, parent.parentTitle);
            }
            currentClass = parent.parentClass;
            currentTitle = parent.parentTitle;
        }
        return breadcrumbs;
    }

    /** Breadcrumbs joined with {@link #SEPARATOR}, or null when there are none. */
    public static String join(List<String> breadcrumbs) {
        if (breadcrumbs == null || breadcrumbs.isEmpty()) {
            return null;
        }
        final StringBuilder sb = new StringBuilder();
        for (String crumb : breadcrumbs) {
            if (sb.length() > 0) {
                sb.append(SEPARATOR);
            }
            sb.append(crumb);
        }
        return sb.toString();
    }

    /**
     * The breadcrumbs' text for matching a row titled {@code title}: the last crumb is left out
     * when it is the row's own title (the screen's own entry), so the title is not counted twice.
     */
    public static String searchableText(List<String> breadcrumbs, String title) {
        if (breadcrumbs == null || breadcrumbs.isEmpty()) {
            return "";
        }
        int end = breadcrumbs.size();
        if (SearchTextNormalizer.sameText(breadcrumbs.get(end - 1), title)) {
            end--;
        }
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < end; i++) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(breadcrumbs.get(i));
        }
        return sb.toString();
    }

    /** The breadcrumbs stored by {@link #join}. */
    public static List<String> split(String joined) {
        if (joined == null || joined.isEmpty()) {
            return new ArrayList<>();
        }
        final List<String> breadcrumbs = new ArrayList<>();
        int start = 0;
        while (true) {
            final int end = joined.indexOf(SEPARATOR, start);
            breadcrumbs.add(joined.substring(start, end < 0 ? joined.length() : end));
            if (end < 0) {
                return breadcrumbs;
            }
            start = end + SEPARATOR.length();
        }
    }

    private Pair lookUpParent(String childClass, String childTitle) {
        if (childClass != null) {
            for (Pair pair : mPairs) {
                if (childClass.equals(pair.childClass) && Objects.equals(childTitle,
                        pair.childTitle)) {
                    return pair;
                }
            }
            for (Pair pair : mPairs) {
                if (childClass.equals(pair.childClass)) {
                    return pair;
                }
            }
            return null;
        }
        if (childTitle != null) {
            for (Pair pair : mPairs) {
                if (childTitle.equals(pair.childTitle)) {
                    return pair;
                }
            }
        }
        return null;
    }

    private String titleOfClass(String className) {
        if (className == null) {
            return null;
        }
        for (Pair pair : mPairs) {
            if (className.equals(pair.childClass) && pair.childTitle != null) {
                return pair.childTitle;
            }
        }
        return null;
    }

    private static String trim(String text) {
        if (text == null) {
            return null;
        }
        final String trimmed = text.replace('\u00a0', ' ').trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static final class Pair {
        final String parentClass;
        final String parentTitle;
        final String childClass;
        final String childTitle;

        Pair(String parentClass, String parentTitle, String childClass, String childTitle) {
            this.parentClass = parentClass;
            this.parentTitle = parentTitle;
            this.childClass = childClass;
            this.childTitle = childTitle;
        }
    }
}
