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
 *
 */

package com.android.settings.intelligence.search.indexing;

import android.provider.SearchIndexableData;
import android.util.Pair;

import com.android.settings.intelligence.search.SearchIndexableRaw;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;


/**
 * Holds Data sources for indexable data.
 */
public class PreIndexData {

    private final Map<String, List<SearchIndexableData>> mDataToUpdate;
    private final Map<String, Set<String>> mNonIndexableKeys;
    private final List<Pair<String, String>> mSiteMapPairs;
    private final Map<String, List<SearchIndexableRaw>> mDynamicDataToUpdate;
    private final Set<String> mDynamicDataFailedAuthorities;

    public PreIndexData() {
        mDataToUpdate = new HashMap<>();
        mNonIndexableKeys = new HashMap<>();
        mSiteMapPairs = new ArrayList<>();
        mDynamicDataToUpdate = new LinkedHashMap<>();
        mDynamicDataFailedAuthorities = new HashSet<>();
    }

    public Map<String, Set<String>> getNonIndexableKeys() {
        return mNonIndexableKeys;
    }

    public Map<String, List<SearchIndexableData>> getDataToUpdate() {
        return mDataToUpdate;
    }

    public List<Pair<String, String>> getSiteMapPairs() {
        return mSiteMapPairs;
    }

    public void addNonIndexableKeysForAuthority(String authority, Set<String> keys) {
        mNonIndexableKeys.put(authority, keys);
    }

    public void addDataToUpdate(String authority, List<? extends SearchIndexableData> data) {
        if (data.isEmpty()) {
            return;
        }

        List<SearchIndexableData> indexableData = mDataToUpdate.get(authority);
        if (indexableData == null) {
            mDataToUpdate.put(authority, new ArrayList<>(data));
        } else {
            indexableData.addAll(data);
        }
    }

    /**
     * Rows of each provider's dynamic_indexables_raw, by authority. An authority is present,
     * possibly with no rows, once its provider answered; its rows replace the ones indexed in
     * the previous session.
     */
    public Map<String, List<SearchIndexableRaw>> getDynamicDataToUpdate() {
        return mDynamicDataToUpdate;
    }

    /**
     * Authorities whose dynamic_indexables_raw query failed this session: their rows from the
     * previous session are kept rather than dropped.
     */
    public Set<String> getDynamicDataFailedAuthorities() {
        return mDynamicDataFailedAuthorities;
    }

    public void addDynamicDataToUpdate(String authority, List<SearchIndexableRaw> data) {
        List<SearchIndexableRaw> rows = mDynamicDataToUpdate.get(authority);
        if (rows == null) {
            rows = new ArrayList<>();
            mDynamicDataToUpdate.put(authority, rows);
        }
        rows.addAll(data);
    }

    public void addDynamicDataFailure(String authority) {
        mDynamicDataFailedAuthorities.add(authority);
    }

    public void addSiteMapPairs(List<Pair<String, String>> siteMapPairs) {
        if (siteMapPairs == null) {
            return;
        }
        mSiteMapPairs.addAll(siteMapPairs);
    }

}
