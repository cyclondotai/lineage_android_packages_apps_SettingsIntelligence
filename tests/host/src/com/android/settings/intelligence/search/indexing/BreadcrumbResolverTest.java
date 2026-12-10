/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.indexing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@RunWith(JUnit4.class)
public class BreadcrumbResolverTest {

    private static final String TOP = "com.android.settings.homepage.TopLevelSettings";
    private static final String NETWORK = "com.android.settings.network.NetworkDashboardFragment";
    private static final String TETHER = "com.android.settings.TetherSettings";
    private static final String HOTSPOT = "com.android.settings.wifi.tether.WifiTetherSettings";
    private static final String SECURITY = "com.android.settings.safetycenter.MoreSecurity";
    private static final String UNLOCK = "com.android.settings.security.DeviceUnlockFragment";

    private BreadcrumbResolver mResolver;

    @Before
    public void setUp() {
        mResolver = new BreadcrumbResolver();
        // The top level screen has no title in the site map.
        mResolver.addPair(TOP, "", NETWORK, "Network & internet");
        mResolver.addPair(NETWORK, "Network & internet", TETHER, "Hotspot & tethering");
        mResolver.addPair(TETHER, "Hotspot & tethering", HOTSPOT, "Wi\u2011Fi hotspot");
        mResolver.addPair(TOP, "\u00a0", SECURITY, "Security & privacy");
        mResolver.addPair(SECURITY, "Security & privacy", UNLOCK, "Device unlock");
    }

    private static List<String> list(String... crumbs) {
        return Arrays.asList(crumbs);
    }

    @Test
    public void resolve_walksUpToTheRoot() {
        assertEquals(list("Network & internet", "Hotspot & tethering", "Wi\u2011Fi hotspot"),
                mResolver.resolve(HOTSPOT, "Wi\u2011Fi hotspot", null));
    }

    @Test
    public void resolve_skipsBlankParentTitles() {
        assertEquals(list("Network & internet"),
                mResolver.resolve(NETWORK, "Network & internet", null));
        assertEquals(list("Security & privacy", "Device unlock"),
                mResolver.resolve(UNLOCK, "Device unlock", null));
    }

    @Test
    public void resolve_takesTheScreenTitleFromTheClassWhenMissing() {
        assertEquals(list("Network & internet", "Hotspot & tethering"),
                mResolver.resolve(TETHER, null, null));
        assertEquals(list("Network & internet", "Hotspot & tethering"),
                mResolver.resolve(TETHER, "\u00a0", null));
    }

    @Test
    public void resolve_fallsBackToTheIntentTargetClass() {
        assertEquals(list("Security & privacy", "Device unlock"),
                mResolver.resolve(null, null, UNLOCK));
        assertEquals(list("Security & privacy", "Device unlock"),
                mResolver.resolve("com.example.Unknown", null, UNLOCK));
    }

    @Test
    public void resolve_usesTheTitleAloneWithoutAClass() {
        assertEquals(list("Network & internet", "Hotspot & tethering"),
                mResolver.resolve(null, "Hotspot & tethering", null));
    }

    @Test
    public void resolve_fallsBackToTheClassAloneWhenTheTitleDiffers() {
        assertEquals(list("Network & internet", "Hotspot & tethering", "Hotspot"),
                mResolver.resolve(HOTSPOT, "Hotspot", null));
    }

    @Test
    public void resolve_keepsUnknownScreensAsTheyAre() {
        assertEquals(list("Buttons"), mResolver.resolve("com.example.Buttons", "Buttons", null));
        assertEquals(Collections.emptyList(), mResolver.resolve("com.example.X", null, null));
        assertEquals(Collections.emptyList(), mResolver.resolve(null, null, null));
    }

    @Test
    public void resolve_stopsOnCycles() {
        final BreadcrumbResolver resolver = new BreadcrumbResolver();
        resolver.addPair("A", "Alpha", "B", "Beta");
        resolver.addPair("B", "Beta", "A", "Alpha");
        final List<String> crumbs = resolver.resolve("A", "Alpha", null);
        assertEquals(list("Beta", "Alpha"), crumbs);
    }

    @Test
    public void joinAndSplit_roundTrip() {
        final List<String> crumbs = list("Network & internet", "Hotspot & tethering");
        assertEquals("Network & internet > Hotspot & tethering", BreadcrumbResolver.join(crumbs));
        assertEquals(crumbs, BreadcrumbResolver.split(BreadcrumbResolver.join(crumbs)));
        assertNull(BreadcrumbResolver.join(Collections.<String>emptyList()));
        assertNull(BreadcrumbResolver.join(null));
        assertTrue(BreadcrumbResolver.split(null).isEmpty());
        assertTrue(BreadcrumbResolver.split("").isEmpty());
    }

    @Test
    public void searchableText_leavesOutTheRowsOwnTitle() {
        final List<String> crumbs = list("Network & internet", "Hotspot & tethering");
        assertEquals("Network & internet",
                BreadcrumbResolver.searchableText(crumbs, "Hotspot\u00a0& tethering"));
        assertEquals("Network & internet Hotspot & tethering",
                BreadcrumbResolver.searchableText(crumbs, "USB tethering"));
        assertEquals("", BreadcrumbResolver.searchableText(list("Battery"), "Battery"));
        assertEquals("", BreadcrumbResolver.searchableText(null, "Battery"));
    }
}
