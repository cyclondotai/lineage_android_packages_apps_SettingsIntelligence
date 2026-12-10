/*
 * Copyright (C) 2017 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.settings.intelligence.search.indexing;

import static com.android.settings.intelligence.search.SearchFeatureProvider.DEBUG;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.BREADCRUMBS;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.CLASS_NAME;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.DATA_AUTHORITY;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.DATA_ENTRIES;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.DATA_KEYWORDS;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.DATA_KEY_REF;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.DATA_PACKAGE;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.DATA_SUMMARY_ON;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.DATA_SUMMARY_ON_NORMALIZED;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.DATA_TITLE;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.DATA_TITLE_NORMALIZED;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.DOCID;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.ENABLED;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.ICON;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.INTENT_ACTION;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.INTENT_TARGET_CLASS;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.INTENT_TARGET_PACKAGE;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.IS_TOP_LEVEL;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.PAYLOAD;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.PAYLOAD_TYPE;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.SCREEN_TITLE;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns.TOP_LEVEL_MENU_KEY;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.Tables.TABLE_DYNAMIC_PREFS_FTS;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.Tables.TABLE_DYNAMIC_PREFS_INDEX;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.Tables.TABLE_PREFS_FTS;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.Tables.TABLE_PREFS_INDEX;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.Tables.TABLE_SITE_MAP;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.os.AsyncTask;
import android.os.SystemClock;
import android.provider.SearchIndexablesContract;
import android.text.TextUtils;
import android.util.Log;
import android.util.Pair;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.android.settings.intelligence.nano.SettingsIntelligenceLogProto;
import com.android.settings.intelligence.overlay.FeatureFactory;
import com.android.settings.intelligence.search.query.SearchTextNormalizer;
import com.android.settings.intelligence.search.sitemap.HighlightableMenu;
import com.android.settings.intelligence.search.sitemap.SiteMapPair;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Consumes the SearchIndexableProvider content providers.
 * Updates the Resource, Raw Data, dynamic Raw Data and non-indexable data for Search.
 *
 * TODO(b/33577327) this class needs to be refactored by moving most of its methods into controllers
 */
public class DatabaseIndexingManager {

    private static final String TAG = "DatabaseIndexingManager";

    /**
     * Serializes indexing between the search UI's task and the search provider's binder threads.
     * Static because both reach the database through the process-wide IndexDatabaseHelper.
     */
    private static final Object INDEX_LOCK = new Object();

    /** When an indexing pass last finished in this process (elapsed realtime), or 0. */
    private static volatile long sLastIndexedElapsedMs;

    @VisibleForTesting
    final AtomicBoolean mIsIndexingComplete = new AtomicBoolean(false);

    /** True while the database holds a complete index that queries can use. */
    private final AtomicBoolean mIsIndexReady = new AtomicBoolean(false);

    private PreIndexDataCollector mCollector;
    private IndexDataConverter mConverter;

    private Context mContext;

    public DatabaseIndexingManager(Context context) {
        mContext = context;
    }

    public boolean isIndexingComplete() {
        return mIsIndexingComplete.get();
    }

    /**
     * True when queries can run: an index built in an earlier session is on disk (this
     * session's refresh of dynamic rows and non-indexable keys may still be running), or this
     * session's indexing has finished. False while a first or full index is being built.
     */
    public boolean isIndexReady() {
        return mIsIndexReady.get();
    }

    public void indexDatabase(IndexingCallback callback) {
        IndexingTask task = new IndexingTask(callback);
        task.execute();
    }

    /** True while a stale-while-revalidate background refresh is queued or running. */
    private static final AtomicBoolean sBackgroundRefreshInFlight = new AtomicBoolean(false);

    /**
     * Ensures a usable index exists on disk. If an index is already ready, returns immediately
     * without acquiring {@link #INDEX_LOCK} so concurrent queries never wait behind an in-flight
     * background refresh; if stale beyond {@code maxAgeMs}, triggers one asynchronous refresh
     * (stale-while-revalidate). Only a cold build with no index on disk blocks synchronously.
     */
    public void ensureIndexFresh(long maxAgeMs) {
        if (mIsIndexReady.get()) {
            final long lastIndexed = sLastIndexedElapsedMs;
            if (lastIndexed == 0 || SystemClock.elapsedRealtime() - lastIndexed >= maxAgeMs) {
                if (sBackgroundRefreshInFlight.compareAndSet(false, true)) {
                    startBackgroundRefresh();
                }
            }
            return;
        }
        final boolean triggerAsyncRefresh;
        synchronized (INDEX_LOCK) {
            if (mIsIndexReady.get()) {
                final long lastIndexed = sLastIndexedElapsedMs;
                triggerAsyncRefresh = (lastIndexed == 0
                        || SystemClock.elapsedRealtime() - lastIndexed >= maxAgeMs)
                        && sBackgroundRefreshInFlight.compareAndSet(false, true);
            } else {
                // Open the database before checking isFullIndex so onUpgrade/onOpen reconstruct runs first.
                getWritableDatabase();
                final Intent intent = new Intent(SearchIndexablesContract.PROVIDER_INTERFACE);
                final List<ResolveInfo> providers =
                        mContext.getPackageManager().queryIntentContentProviders(intent, 0);
                final boolean isFullIndex = IndexDatabaseHelper.isFullIndex(mContext, providers);
                if (!isFullIndex) {
                    mIsIndexReady.set(true);
                    triggerAsyncRefresh = sBackgroundRefreshInFlight.compareAndSet(false, true);
                } else {
                    triggerAsyncRefresh = false;
                    try {
                        performIndexing();
                    } catch (RuntimeException e) {
                        Log.w(TAG, "Indexing failed; searching the existing index", e);
                    }
                }
            }
        }
        if (triggerAsyncRefresh) {
            startBackgroundRefresh();
        }
    }

    private void startBackgroundRefresh() {
        FeatureFactory.get(mContext).searchFeatureProvider().getExecutorService().execute(() -> {
            try {
                performIndexing();
            } catch (RuntimeException e) {
                Log.w(TAG, "Background indexing failed; keeping existing index", e);
            } finally {
                sBackgroundRefreshInFlight.set(false);
            }
        });
    }

    /**
     * Accumulate all data and non-indexable keys from each of the content-providers.
     * Only the first indexing for the default language gets static search results - subsequent
     * calls only gather non-indexable keys and dynamic raw data.
     */
    public void performIndexing() {
        performIndexing(null /* onExistingIndexReady */);
    }

    /**
     * @param onExistingIndexReady run once it is known that an index from an earlier session can
     *     answer queries while this pass refreshes it; not run for a first or full index
     */
    private void performIndexing(@Nullable Runnable onExistingIndexReady) {
        synchronized (INDEX_LOCK) {
            // Open the database before checking isFullIndex so onUpgrade/onOpen reconstruct()
            // clears SharedPreferences before we decide whether a full index is required.
            getWritableDatabase();
            final Intent intent = new Intent(SearchIndexablesContract.PROVIDER_INTERFACE);
            final List<ResolveInfo> providers =
                    mContext.getPackageManager().queryIntentContentProviders(intent, 0);

            final boolean isFullIndex = IndexDatabaseHelper.isFullIndex(mContext, providers);

            if (isFullIndex) {
                mIsIndexReady.set(false);
                rebuildDatabase();
            } else {
                mIsIndexReady.set(true);
                if (onExistingIndexReady != null) {
                    onExistingIndexReady.run();
                }
            }

            PreIndexData indexData = getIndexDataFromProviders(providers, isFullIndex);

            final long updateDatabaseStartTime = System.currentTimeMillis();
            updateDatabase(indexData, isFullIndex);
            IndexDatabaseHelper.setIndexed(mContext, providers);
            sLastIndexedElapsedMs = SystemClock.elapsedRealtime();
            mIsIndexReady.set(true);
            if (DEBUG) {
                final long updateDatabaseTime =
                        System.currentTimeMillis() - updateDatabaseStartTime;
                Log.d(TAG, "performIndexing updateDatabase took time: " + updateDatabaseTime);
            }
        }
    }

    @VisibleForTesting
    PreIndexData getIndexDataFromProviders(List<ResolveInfo> providers, boolean isFullIndex) {
        if (mCollector == null) {
            mCollector = new PreIndexDataCollector(mContext);
        }
        return mCollector.collectIndexableData(providers, isFullIndex);
    }

    /**
     * Drop the currently stored database, and clear the flags which mark the database as indexed.
     */
    private void rebuildDatabase() {
        // Drop the database when the locale or build has changed. This eliminates rows which are
        // dynamically inserted in the old language, or deprecated settings.
        final SQLiteDatabase db = getWritableDatabase();
        IndexDatabaseHelper.getInstance(mContext).reconstruct(db);
    }

    /**
     * Adds new data to the database and verifies the correctness of the ENABLED column.
     * First, the data to be updated and all non-indexable keys are copied locally.
     * Then all new data to be added is inserted, with breadcrumbs from the site map.
     * Then search results are verified to have the correct value of enabled.
     * Finally, the dynamic rows are replaced with this session's.
     * All of it is one transaction, so searches see either the old index or the new one.
     *
     * @param isFullIndex true the database needs to be rebuilt.
     */
    @VisibleForTesting
    void updateDatabase(PreIndexData preIndexData, boolean isFullIndex) {
        final Map<String, Set<String>> nonIndexableKeys = preIndexData.getNonIndexableKeys();

        final SQLiteDatabase database = getWritableDatabase();
        if (database == null) {
            Log.w(TAG, "Cannot indexDatabase Index as I cannot get a writable database");
            return;
        }

        try {
            database.beginTransaction();

            // Convert all Pre-index data to Index data and and insert to db.
            List<IndexData> indexData = getIndexData(preIndexData);

            // Load SiteMap before writing index data into DB for updating payload
            insertSiteMapData(database, getSiteMapPairs(indexData, preIndexData.getSiteMapPairs()));
            // Flag to re-init site map data in SiteMapManager.
            FeatureFactory.get(mContext).searchFeatureProvider()
                    .getSiteMapManager()
                    .setInitialized(false);

            // Update payload based on the site map to find the top menu entry
            final boolean highlightableMenu = HighlightableMenu.isFeatureEnabled(mContext);
            if (highlightableMenu) {
                indexData = updateIndexDataPayload(mContext, indexData);
            }

            // Breadcrumbs come from the site map, so they are resolved once it is written.
            final BreadcrumbResolver breadcrumbs = loadBreadcrumbResolver(database);
            insertIndexData(database, TABLE_PREFS_INDEX, TABLE_PREFS_FTS, indexData, breadcrumbs);

            // Only check for non-indexable key updates after initial index.
            // Enabled state with non-indexable keys is checked when items are first inserted.
            if (!isFullIndex) {
                updateDataInDatabase(database, nonIndexableKeys);
            }

            updateDynamicDataInDatabase(database, preIndexData, breadcrumbs, highlightableMenu);

            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
    }

    private List<IndexData> getIndexData(PreIndexData data) {
        if (mConverter == null) {
            mConverter = getIndexDataConverter();
        }
        return mConverter.convertPreIndexDataToIndexData(data);
    }

    private List<SiteMapPair> getSiteMapPairs(List<IndexData> indexData,
            List<Pair<String, String>> siteMapClassNames) {
        if (mConverter == null) {
            mConverter = getIndexDataConverter();
        }
        return mConverter.convertSiteMapPairs(indexData, siteMapClassNames);
    }

    private void insertSiteMapData(SQLiteDatabase database, List<SiteMapPair> siteMapPairs) {
        if (siteMapPairs == null) {
            return;
        }
        for (SiteMapPair pair : siteMapPairs) {
            database.replaceOrThrow(TABLE_SITE_MAP, null /* nullColumnHack */,
                    pair.toContentValue());
        }
    }

    /** The site map as written so far, for resolving breadcrumbs. */
    private BreadcrumbResolver loadBreadcrumbResolver(SQLiteDatabase database) {
        final BreadcrumbResolver resolver = new BreadcrumbResolver();
        final String[] columns = {
                IndexDatabaseHelper.SiteMapColumns.PARENT_CLASS,
                IndexDatabaseHelper.SiteMapColumns.PARENT_TITLE,
                IndexDatabaseHelper.SiteMapColumns.CHILD_CLASS,
                IndexDatabaseHelper.SiteMapColumns.CHILD_TITLE,
        };
        try (Cursor cursor = database.query(TABLE_SITE_MAP, columns, null, null, null, null,
                null)) {
            while (cursor.moveToNext()) {
                resolver.addPair(cursor.getString(0), cursor.getString(1), cursor.getString(2),
                        cursor.getString(3));
            }
        }
        return resolver;
    }

    private List<IndexData> updateIndexDataPayload(Context context, List<IndexData> indexData) {
        if (mConverter == null) {
            mConverter = getIndexDataConverter();
        }
        return mConverter.updateIndexDataPayload(context, indexData);
    }

    /**
     * Inserts all of the entries in {@param indexData} into {@param indexTable}, and their
     * searchable text into {@param ftsTable} under the same docid. Rows without a searchable
     * title, such as a lone non-breaking space, are skipped.
     */
    private void insertIndexData(SQLiteDatabase database, String indexTable, String ftsTable,
            List<IndexData> indexData, BreadcrumbResolver breadcrumbResolver) {
        for (IndexData dataRow : indexData) {
            final String titleNorm = SearchTextNormalizer.normalizeForIndex(dataRow.updatedTitle);
            if (titleNorm.isEmpty()) {
                continue;
            }
            final List<String> breadcrumbs = breadcrumbResolver.resolve(dataRow.className,
                    dataRow.screenTitle, dataRow.intentTargetClass);
            // A row without a screen title (a dashboard tile) is on its class's screen.
            final String screenTitle = SearchTextNormalizer.hasSearchableText(dataRow.screenTitle)
                    || breadcrumbs.isEmpty()
                    ? dataRow.screenTitle : breadcrumbs.get(breadcrumbs.size() - 1);

            final ContentValues values = new ContentValues();
            values.put(DATA_TITLE, dataRow.updatedTitle);
            values.put(DATA_TITLE_NORMALIZED, dataRow.normalizedTitle);
            values.put(DATA_SUMMARY_ON, dataRow.updatedSummaryOn);
            values.put(DATA_SUMMARY_ON_NORMALIZED, dataRow.normalizedSummaryOn);
            values.put(DATA_ENTRIES, dataRow.entries);
            values.put(DATA_KEYWORDS, dataRow.spaceDelimitedKeywords);
            values.put(DATA_PACKAGE, dataRow.packageName);
            values.put(DATA_AUTHORITY, dataRow.authority);
            values.put(CLASS_NAME, dataRow.className);
            values.put(SCREEN_TITLE, screenTitle);
            values.put(INTENT_ACTION, dataRow.intentAction);
            values.put(INTENT_TARGET_PACKAGE, dataRow.intentTargetPackage);
            values.put(INTENT_TARGET_CLASS, dataRow.intentTargetClass);
            values.put(ICON, dataRow.iconResId);
            values.put(ENABLED, dataRow.enabled);
            values.put(DATA_KEY_REF, dataRow.key);
            values.put(PAYLOAD_TYPE, dataRow.payloadType);
            values.put(PAYLOAD, dataRow.payload);
            values.put(TOP_LEVEL_MENU_KEY, dataRow.topLevelMenuKey);
            values.put(BREADCRUMBS, BreadcrumbResolver.join(breadcrumbs));
            values.put(IS_TOP_LEVEL, SearchTextNormalizer.sameText(dataRow.updatedTitle,
                    screenTitle) ? 1 : 0);
            final long docId = database.insertOrThrow(indexTable, null, values);

            final ContentValues text = new ContentValues();
            text.put(IndexDatabaseHelper.FtsColumns.DOCID, docId);
            text.put(IndexDatabaseHelper.FtsColumns.TITLE_NORM, titleNorm);
            text.put(IndexDatabaseHelper.FtsColumns.BREADCRUMBS_NORM,
                    SearchTextNormalizer.normalizeForIndex(BreadcrumbResolver.searchableText(
                            breadcrumbs, dataRow.updatedTitle)));
            text.put(IndexDatabaseHelper.FtsColumns.KEYWORDS_NORM,
                    SearchTextNormalizer.normalizeForIndex(dataRow.spaceDelimitedKeywords));
            text.put(IndexDatabaseHelper.FtsColumns.ENTRIES_NORM,
                    SearchTextNormalizer.normalizeForIndex(dataRow.entries));
            text.put(IndexDatabaseHelper.FtsColumns.SUMMARY_NORM,
                    SearchTextNormalizer.normalizeForIndex(dataRow.updatedSummaryOn));
            database.insertOrThrow(ftsTable, null, text);
        }
    }

    /**
     * Upholds the validity of enabled data for the user.
     * All rows which are enabled but are now flagged with non-indexable keys will become disabled.
     * All rows which are disabled but no longer a non-indexable key will become enabled.
     * Rows of an authority without non-indexable keys are left as they are, because the keys
     * may have come from an unrecognized authority and should not be surfaced as results.
     *
     * @param database         The database to validate.
     * @param nonIndexableKeys A map between authority and the set of non-indexable keys for it.
     */
    @VisibleForTesting
    void updateDataInDatabase(SQLiteDatabase database,
            Map<String, Set<String>> nonIndexableKeys) {
        updateEnabledForTable(database, TABLE_PREFS_INDEX, nonIndexableKeys);
    }

    private static void updateEnabledForTable(SQLiteDatabase database, String table,
            Map<String, Set<String>> nonIndexableKeys) {
        final String[] columns = {DOCID, DATA_AUTHORITY, DATA_KEY_REF, ENABLED};
        final List<Long> toEnable = new ArrayList<>();
        final List<Long> toDisable = new ArrayList<>();
        try (Cursor cursor = database.query(table, columns, null, null, null, null, null)) {
            while (cursor.moveToNext()) {
                final Set<String> authorityKeys = nonIndexableKeys.get(cursor.getString(1));
                if (authorityKeys == null) {
                    continue;
                }
                final boolean enabled = cursor.getInt(3) == 1;
                final boolean indexable = !authorityKeys.contains(cursor.getString(2));
                if (enabled && !indexable) {
                    toDisable.add(cursor.getLong(0));
                } else if (!enabled && indexable) {
                    toEnable.add(cursor.getLong(0));
                }
            }
        }
        setEnabled(database, table, toDisable, false);
        setEnabled(database, table, toEnable, true);
    }

    private static void setEnabled(SQLiteDatabase database, String table, List<Long> docIds,
            boolean enabled) {
        final ContentValues values = new ContentValues();
        values.put(ENABLED, enabled ? 1 : 0);
        final String where = DOCID + " = ?";
        for (Long docId : docIds) {
            database.update(table, values, where, new String[] {docId.toString()});
        }
    }

    /**
     * Replaces the dynamic rows with this session's dynamic_indexables_raw rows, filtered by
     * {@link DynamicRowFilter} against the static index. Rows of providers whose query failed
     * this session are kept, with fresh non-indexable keys applied so unavailable settings are
     * disabled without discarding cached text.
     */
    private void updateDynamicDataInDatabase(SQLiteDatabase database, PreIndexData preIndexData,
            BreadcrumbResolver breadcrumbs, boolean highlightableMenu) {
        if (mConverter == null) {
            mConverter = getIndexDataConverter();
        }
        List<IndexData> rows = DynamicRowFilter.filter(
                mConverter.convertDynamicRawData(preIndexData),
                row -> row.key, row -> row.updatedTitle,
                row -> row.className, row -> row.intentAction,
                loadStaticKeys(database), loadEnabledStaticTitles(database));
        if (highlightableMenu) {
            rows = updateIndexDataPayload(mContext, rows);
        }

        final Set<String> keptAuthorities = preIndexData.getDynamicDataFailedAuthorities();
        if (keptAuthorities.isEmpty()) {
            database.delete(TABLE_DYNAMIC_PREFS_FTS, null, null);
            database.delete(TABLE_DYNAMIC_PREFS_INDEX, null, null);
        } else {
            final String[] args = keptAuthorities.toArray(new String[0]);
            final String replaced = DATA_AUTHORITY + " IS NULL OR " + DATA_AUTHORITY + " NOT IN ("
                    + TextUtils.join(",", Collections.nCopies(args.length, "?")) + ")";
            database.delete(TABLE_DYNAMIC_PREFS_FTS, IndexDatabaseHelper.FtsColumns.DOCID
                    + " IN (SELECT " + DOCID + " FROM " + TABLE_DYNAMIC_PREFS_INDEX + " WHERE "
                    + replaced + ")", args);
            database.delete(TABLE_DYNAMIC_PREFS_INDEX, replaced, args);
            updateEnabledForTable(database, TABLE_DYNAMIC_PREFS_INDEX,
                    preIndexData.getNonIndexableKeys());
        }
        insertIndexData(database, TABLE_DYNAMIC_PREFS_INDEX, TABLE_DYNAMIC_PREFS_FTS, rows,
                breadcrumbs);
        if (DEBUG) {
            Log.d(TAG, "Indexed " + rows.size() + " dynamic rows");
        }
    }

    private static Set<String> loadStaticKeys(SQLiteDatabase database) {
        final Set<String> keys = new HashSet<>();
        try (Cursor cursor = database.query(TABLE_PREFS_INDEX, new String[] {DATA_KEY_REF},
                null, null, null, null, null)) {
            while (cursor.moveToNext()) {
                keys.add(cursor.getString(0));
            }
        }
        return keys;
    }

    private static Set<String> loadEnabledStaticTitles(SQLiteDatabase database) {
        final Set<String> titles = new HashSet<>();
        try (Cursor cursor = database.query(TABLE_PREFS_INDEX, new String[] {DATA_TITLE},
                ENABLED + " = 1", null, null, null, null)) {
            while (cursor.moveToNext()) {
                titles.add(SearchTextNormalizer.normalizeForCompare(cursor.getString(0)));
            }
        }
        return titles;
    }

    private SQLiteDatabase getWritableDatabase() {
        try {
            return IndexDatabaseHelper.getInstance(mContext).getWritableDatabase();
        } catch (SQLiteException e) {
            Log.e(TAG, "Cannot open writable database", e);
            return null;
        }
    }

    /**
     * Protected method to get a new IndexDataConverter instance. This method can be overridden
     * in subclasses to substitute in a custom IndexDataConverter.
     */
    protected IndexDataConverter getIndexDataConverter() {
        return new IndexDataConverter();
    }

    @Deprecated
    protected IndexDataConverter getIndexDataConverter(Context context) {
        return getIndexDataConverter();
    }

    public class IndexingTask extends AsyncTask<Void, Void, Void> {

        @VisibleForTesting
        IndexingCallback mCallback;
        private long mIndexStartTime;

        public IndexingTask(IndexingCallback callback) {
            mCallback = callback;
        }

        @Override
        protected void onPreExecute() {
            mIndexStartTime = System.currentTimeMillis();
            mIsIndexingComplete.set(false);
            mIsIndexReady.set(false);
        }

        @Override
        protected Void doInBackground(Void... voids) {
            performIndexing(() -> publishProgress());
            return null;
        }

        @Override
        protected void onProgressUpdate(Void... values) {
            if (mCallback != null) {
                mCallback.onIndexReady();
            }
        }

        @Override
        protected void onPostExecute(Void aVoid) {
            int indexingTime = (int) (System.currentTimeMillis() - mIndexStartTime);
            FeatureFactory.get(mContext).metricsFeatureProvider(mContext).logEvent(
                    SettingsIntelligenceLogProto.SettingsIntelligenceEvent.INDEX_SEARCH,
                    indexingTime);

            mIsIndexingComplete.set(true);
            if (mCallback != null) {
                mCallback.onIndexingFinished();
            }
        }
    }
}
