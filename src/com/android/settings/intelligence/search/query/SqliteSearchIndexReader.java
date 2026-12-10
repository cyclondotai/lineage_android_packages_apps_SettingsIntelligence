/*
 * Copyright 2026 TextGavel. Licensed under the Apache License, Version 2.0.
 */

package com.android.settings.intelligence.search.query;

import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.FtsColumns;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.IndexColumns;
import static com.android.settings.intelligence.search.indexing.IndexDatabaseHelper.Tables;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.util.Log;

import androidx.annotation.VisibleForTesting;

import com.android.settings.intelligence.search.indexing.IndexDatabaseHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reads candidate rows for {@link SettingsSearchEngine} from the static
 * ({@code prefs_index}/{@code prefs_fts}) and dynamic
 * ({@code dynamic_prefs_index}/{@code dynamic_prefs_fts}) tables. Only enabled rows are read.
 */
public class SqliteSearchIndexReader implements SettingsSearchEngine.IndexReader {

    private static final String TAG = "SqliteSearchIndexReader";

    /** Selected columns, in the order {@link #readRow} reads them. */
    private static final String[] INDEX_COLUMNS = {
            IndexColumns.DOCID,
            IndexColumns.DATA_KEY_REF,
            IndexColumns.DATA_TITLE,
            IndexColumns.DATA_SUMMARY_ON,
            IndexColumns.SCREEN_TITLE,
            IndexColumns.BREADCRUMBS,
            IndexColumns.DATA_AUTHORITY,
            IndexColumns.DATA_PACKAGE,
            IndexColumns.CLASS_NAME,
            IndexColumns.INTENT_ACTION,
            IndexColumns.INTENT_TARGET_PACKAGE,
            IndexColumns.INTENT_TARGET_CLASS,
            IndexColumns.ICON,
            IndexColumns.PAYLOAD_TYPE,
            IndexColumns.PAYLOAD,
            IndexColumns.IS_TOP_LEVEL,
    };
    private static final String[] FTS_COLUMNS = {
            FtsColumns.TITLE_NORM,
            FtsColumns.BREADCRUMBS_NORM,
            FtsColumns.KEYWORDS_NORM,
            FtsColumns.ENTRIES_NORM,
            FtsColumns.SUMMARY_NORM,
    };

    private final SQLiteDatabase mDatabase;

    public SqliteSearchIndexReader(SQLiteDatabase database) {
        mDatabase = database;
    }

    /** A search engine over the app's index database, for the default locale. */
    public static SettingsSearchEngine newEngine(Context context) {
        return new SettingsSearchEngine(new SqliteSearchIndexReader(
                IndexDatabaseHelper.getInstance(context).getReadableDatabase()),
                Locale.getDefault());
    }

    @Override
    public List<SearchIndexRow> match(String ftsExpression) {
        final List<SearchIndexRow> rows = new ArrayList<>();
        final String[] args = {ftsExpression};
        query(rows, buildMatchSql(Tables.TABLE_PREFS_INDEX, Tables.TABLE_PREFS_FTS), args, false);
        query(rows, buildMatchSql(Tables.TABLE_DYNAMIC_PREFS_INDEX,
                Tables.TABLE_DYNAMIC_PREFS_FTS), args, true);
        return rows;
    }

    @Override
    public List<SearchIndexRow> containsAll(List<String> substrings) {
        final List<SearchIndexRow> rows = new ArrayList<>();
        if (substrings.isEmpty()) {
            return rows;
        }
        final String[] args = new String[substrings.size()];
        for (int i = 0; i < args.length; i++) {
            args[i] = "%" + escapeLike(substrings.get(i)) + "%";
        }
        query(rows, buildContainsSql(Tables.TABLE_PREFS_INDEX, Tables.TABLE_PREFS_FTS,
                args.length), args, false);
        query(rows, buildContainsSql(Tables.TABLE_DYNAMIC_PREFS_INDEX,
                Tables.TABLE_DYNAMIC_PREFS_FTS, args.length), args, true);
        return rows;
    }

    private void query(List<SearchIndexRow> rows, String sql, String[] args, boolean dynamic) {
        try (Cursor cursor = mDatabase.rawQuery(sql, args)) {
            while (cursor.moveToNext()) {
                rows.add(readRow(cursor, dynamic));
            }
        } catch (SQLiteException e) {
            // A table being rebuilt by a full index, or a malformed expression: no rows.
            Log.w(TAG, "Search query failed: " + e);
        }
    }

    private static SearchIndexRow readRow(Cursor cursor, boolean dynamic) {
        final SearchIndexRow row = new SearchIndexRow();
        int i = 0;
        row.docId = cursor.getLong(i++);
        row.dataKey = cursor.getString(i++);
        row.title = cursor.getString(i++);
        row.summary = cursor.getString(i++);
        row.screenTitle = cursor.getString(i++);
        row.breadcrumbs = cursor.getString(i++);
        row.authority = cursor.getString(i++);
        row.packageName = cursor.getString(i++);
        row.className = cursor.getString(i++);
        row.intentAction = cursor.getString(i++);
        row.intentTargetPackage = cursor.getString(i++);
        row.intentTargetClass = cursor.getString(i++);
        row.iconResId = cursor.getInt(i++);
        row.payloadType = cursor.getInt(i++);
        row.payload = cursor.getBlob(i++);
        row.isTopLevel = cursor.getInt(i++) == 1;
        row.titleNorm = nonNull(cursor.getString(i++));
        row.breadcrumbsNorm = nonNull(cursor.getString(i++));
        row.keywordsNorm = nonNull(cursor.getString(i++));
        row.entriesNorm = nonNull(cursor.getString(i++));
        row.summaryNorm = nonNull(cursor.getString(i++));
        row.isDynamic = dynamic;
        return row;
    }

    /** Rows of one table pair whose FTS4 text matches the single argument. */
    @VisibleForTesting
    static String buildMatchSql(String indexTable, String ftsTable) {
        return selectFrom(indexTable, ftsTable)
                + " WHERE " + ftsTable + " MATCH ? AND " + indexTable + "." + IndexColumns.ENABLED
                + " = 1";
    }

    /** Rows of one table pair whose FTS4 text contains each of {@code count} LIKE patterns. */
    @VisibleForTesting
    static String buildContainsSql(String indexTable, String ftsTable, int count) {
        final StringBuilder text = new StringBuilder("(");
        for (int i = 0; i < FTS_COLUMNS.length; i++) {
            if (i > 0) {
                text.append(" || ' ' || ");
            }
            text.append(ftsTable).append('.').append(FTS_COLUMNS[i]);
        }
        text.append(')');
        final StringBuilder sql = new StringBuilder(selectFrom(indexTable, ftsTable))
                .append(" WHERE ").append(indexTable).append('.').append(IndexColumns.ENABLED)
                .append(" = 1");
        for (int i = 0; i < count; i++) {
            sql.append(" AND ").append(text).append(" LIKE ? ESCAPE '\\'");
        }
        return sql.toString();
    }

    private static String selectFrom(String indexTable, String ftsTable) {
        final StringBuilder sql = new StringBuilder("SELECT ");
        for (int i = 0; i < INDEX_COLUMNS.length; i++) {
            if (i > 0) {
                sql.append(", ");
            }
            sql.append(indexTable).append('.').append(INDEX_COLUMNS[i]);
        }
        for (String column : FTS_COLUMNS) {
            sql.append(", ").append(ftsTable).append('.').append(column);
        }
        return sql.append(" FROM ").append(ftsTable).append(" JOIN ").append(indexTable)
                .append(" ON ").append(indexTable).append('.').append(IndexColumns.DOCID)
                .append(" = ").append(ftsTable).append('.').append(FtsColumns.DOCID)
                .toString();
    }

    @VisibleForTesting
    static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String nonNull(String text) {
        return text == null ? "" : text;
    }
}
