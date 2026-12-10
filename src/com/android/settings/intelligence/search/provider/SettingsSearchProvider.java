/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.provider;

import android.annotation.SuppressLint;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Process;
import android.util.Log;

import com.android.settings.intelligence.overlay.FeatureFactory;
import com.android.settings.intelligence.search.query.SettingsSearchEngine;
import com.android.settings.intelligence.search.query.SqliteSearchIndexReader;

/**
 * Read-only search of the Settings index for the system and privileged apps, ranked like the
 * search UI. See {@link SearchProviderContract} for the URI and columns.
 *
 * <p>The first query of a process builds the index if there is none (or waits for the search
 * UI's indexing), and dynamic rows older than a minute are refreshed first; a provider that
 * fails during the refresh does not fail the query.
 */
public class SettingsSearchProvider extends ContentProvider {

    private static final String TAG = "SettingsSearchProvider";

    /** Index older than this is refreshed (dynamic rows, non-indexable keys) before a query. */
    private static final long MAX_INDEX_AGE_MS = 60_000L;

    private static final String CONTENT_TYPE =
            "vnd.android.cursor.dir/vnd." + SearchProviderContract.AUTHORITY;

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
            String sortOrder) {
        enforceCaller();
        if (!SearchProviderContract.isSearchUri(uri.getAuthority(), uri.getPathSegments())) {
            throw new IllegalArgumentException("Unknown URI " + uri);
        }
        final String query = SearchProviderContract.resolveQuery(
                uri.getQueryParameter(SearchProviderContract.PARAM_Q),
                uri.getQueryParameter(SearchProviderContract.PARAM_QUERY), selectionArgs);
        final int limit = SearchProviderContract.parseLimit(
                uri.getQueryParameter(SearchProviderContract.PARAM_LIMIT));

        final MatrixCursor cursor = new MatrixCursor(SearchProviderContract.COLUMNS);
        if (query == null) {
            return cursor;
        }
        final Context context = getContext();
        // Indexing reads the Settings providers as this app, not as the caller.
        final long identity = Binder.clearCallingIdentity();
        try {
            FeatureFactory.get(context).searchFeatureProvider().getIndexingManager(context)
                    .ensureIndexFresh(MAX_INDEX_AGE_MS);
            for (SettingsSearchEngine.SearchHit hit
                    : SqliteSearchIndexReader.newEngine(context).search(query, limit)) {
                cursor.addRow(SearchProviderContract.toRow(hit.row, hit.score));
            }
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        return SearchProviderContract.isSearchUri(uri.getAuthority(), uri.getPathSegments())
                ? CONTENT_TYPE : null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Settings search is read-only");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Settings search is read-only");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Settings search is read-only");
    }

    /** Allows the system, this app and privileged apps; anyone else gets a SecurityException. */
    private void enforceCaller() {
        final int callingUid = Binder.getCallingUid();
        if (SearchProviderContract.isAlwaysAllowedUid(callingUid, Process.myUid())
                || isPrivilegedUid(callingUid)) {
            return;
        }
        throw new SecurityException("Settings search is limited to privileged apps; uid "
                + callingUid + " is not one");
    }

    // isPrivilegedApp() only reads the flags of an ApplicationInfo this app already holds.
    @SuppressLint("MissingPermission")
    private boolean isPrivilegedUid(int uid) {
        final PackageManager packageManager = getContext().getPackageManager();
        final String[] packages = packageManager.getPackagesForUid(uid);
        if (packages == null) {
            return false;
        }
        for (String packageName : packages) {
            try {
                if (packageManager.getApplicationInfo(packageName, 0).isPrivilegedApp()) {
                    return true;
                }
            } catch (PackageManager.NameNotFoundException e) {
                Log.d(TAG, "Calling package " + packageName + " not found");
            }
        }
        return false;
    }
}
