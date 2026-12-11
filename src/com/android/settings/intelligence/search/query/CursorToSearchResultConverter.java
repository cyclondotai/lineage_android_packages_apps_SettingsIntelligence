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

package com.android.settings.intelligence.search.query;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.os.BadParcelableException;
import android.text.TextUtils;
import android.util.Log;
import android.view.ContextThemeWrapper;

import com.android.settings.intelligence.R;
import com.android.settings.intelligence.search.ResultPayload;
import com.android.settings.intelligence.search.ResultPayloadUtils;
import com.android.settings.intelligence.search.SearchResult;
import com.android.settings.intelligence.search.indexing.BreadcrumbResolver;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Controller to Build search results from Settings index search hits.
 *
 * Each converted hit has the following fields:
 * - String Title
 * - String Summary
 * - List of breadcrumbs, stored with the row at index time
 * - float score, which orders the results
 * - {@link Drawable} icon
 * - {@link ResultPayload} payload
 */
public class CursorToSearchResultConverter {

    private static final String TAG = "CursorConverter";

    /** Rank of every Settings result; they are ordered by {@link SearchResult#score}. */
    static final int DATABASE_RESULT_RANK = 1;

    private final Context mContext;

    public CursorToSearchResultConverter(Context context) {
        mContext = context;
    }

    /** Search results for the hits, in the same order. */
    public List<SearchResult> convertHits(List<SettingsSearchEngine.SearchHit> hits) {
        final Map<String, Context> contextMap = new HashMap<>();
        final List<SearchResult> results = new ArrayList<>(hits.size());
        for (SettingsSearchEngine.SearchHit hit : hits) {
            final SearchResult result = buildSearchResult(contextMap, hit);
            if (result != null) {
                results.add(result);
            }
        }
        return results;
    }

    public static ResultPayload getUnmarshalledPayload(byte[] marshalledPayload,
            int payloadType) {
        try {
            switch (payloadType) {
                case ResultPayload.PayloadType.INTENT:
                    return ResultPayloadUtils.unmarshall(marshalledPayload,
                            ResultPayload.CREATOR);
                // TODO REFACTOR (b/62807132) Re-add inline
//                case ResultPayload.PayloadType.INLINE_SWITCH:
//                    return ResultPayloadUtils.unmarshall(marshalledPayload,
//                            InlineSwitchPayload.CREATOR);
//                case ResultPayload.PayloadType.INLINE_LIST:
//                    return ResultPayloadUtils.unmarshall(marshalledPayload,
//                            InlineListPayload.CREATOR);
            }
        } catch (BadParcelableException e) {
            Log.w(TAG, "Error creating parcelable: " + e);
        }
        return null;
    }

    private SearchResult buildSearchResult(Map<String, Context> contextMap,
            SettingsSearchEngine.SearchHit hit) {
        final SearchIndexRow row = hit.row;
        final ResultPayload payload = row.payload == null ? null
                : getUnmarshalledPayload(row.payload, row.payloadType);
        if (payload == null) {
            Log.w(TAG, "Skipping result without a payload: " + row.dataKey);
            return null;
        }
        final Drawable icon = getIconForPackage(contextMap, row.packageName, row.iconResId);

        final SearchResult.Builder builder = new SearchResult.Builder()
                .setDataKey(row.dataKey)
                .setTitle(row.title)
                .setSummary(row.summary)
                .addBreadcrumbs(BreadcrumbResolver.split(row.breadcrumbs))
                .setRank(DATABASE_RESULT_RANK)
                .setScore(hit.score)
                .setIcon(icon)
                .setPayload(payload);
        return builder.build();
    }

    private Drawable getIconForPackage(Map<String, Context> contextMap, String pkgName,
            int iconId) {
        if (TextUtils.isEmpty(pkgName) || iconId == 0) {
            return null;
        }
        Context packageContext = contextMap.get(pkgName);
        if (packageContext == null) {
            try {
                final Context themedAppContext = new ContextThemeWrapper(
                        mContext, R.style.Theme_Settings);
                packageContext = new ContextThemeWrapper(
                        themedAppContext.createPackageContext(pkgName, 0),
                        themedAppContext.getTheme());
                contextMap.put(pkgName, packageContext);
            } catch (PackageManager.NameNotFoundException e) {
                Log.e(TAG, "Cannot create Context for package: " + pkgName);
                return null;
            }
        }
        try {
            final Drawable drawable = packageContext.getDrawable(iconId);
            Log.d(TAG, "Returning icon, id :" + iconId);
            return drawable;
        } catch (Resources.NotFoundException nfe) {
            Log.w(TAG, "Cannot get icon, pkg/id :" + pkgName + "/" + iconId);
            return null;
        }
    }
}
