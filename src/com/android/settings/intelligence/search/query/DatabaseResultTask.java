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
import android.util.Log;
import android.util.Pair;

import androidx.annotation.VisibleForTesting;

import com.android.settings.intelligence.nano.SettingsIntelligenceLogProto;
import com.android.settings.intelligence.overlay.FeatureFactory;
import com.android.settings.intelligence.search.SearchFeatureProvider;
import com.android.settings.intelligence.search.SearchResult;
import com.android.settings.intelligence.search.sitemap.SiteMapManager;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * AsyncTask to retrieve Settings, first party app and any intent based results, from the static
 * and dynamic index through {@link SettingsSearchEngine}.
 */
public class DatabaseResultTask extends SearchQueryTask.QueryWorker {

    private static final String TAG = "DatabaseResultTask";

    public static final int QUERY_WORKER_ID =
            SettingsIntelligenceLogProto.SettingsIntelligenceEvent.SEARCH_QUERY_DATABASE;

    public static SearchQueryTask newTask(Context context, SiteMapManager siteMapManager,
            String query) {
        return new SearchQueryTask(new DatabaseResultTask(context, siteMapManager, query));
    }

    private final CursorToSearchResultConverter mConverter;
    private final SearchFeatureProvider mFeatureProvider;

    public DatabaseResultTask(Context context, SiteMapManager siteMapManager, String queryText) {
        super(context, siteMapManager, queryText);
        mConverter = new CursorToSearchResultConverter(context);
        mFeatureProvider = FeatureFactory.get(context).searchFeatureProvider();
    }

    @Override
    protected int getQueryWorkerId() {
        return QUERY_WORKER_ID;
    }

    private static final int UI_RESULT_LIMIT = 100;

    @Override
    protected List<? extends SearchResult> query() {
        if (mQuery == null || mQuery.isEmpty()) {
            return new ArrayList<>();
        }
        // Start a Future to get search result scores.
        FutureTask<List<Pair<String, Float>>> rankerTask = mFeatureProvider.getRankerTask(
                mContext, mQuery);

        if (rankerTask != null) {
            ExecutorService executorService = mFeatureProvider.getExecutorService();
            executorService.execute(rankerTask);
        }

        // Ranked best first and deduplicated by the engine; capped to stay well inside
        // SearchResultAggregator's timeout on 1-letter queries.
        final List<SearchResult> results = mConverter.convertHits(
                SqliteSearchIndexReader.newEngine(mContext).search(mQuery, UI_RESULT_LIMIT));

        // Try to retrieve the scores in time. Otherwise use the engine's ranking.
        if (rankerTask != null) {
            try {
                final long timeoutMs = mFeatureProvider.smartSearchRankingTimeoutMs(mContext);
                List<Pair<String, Float>> searchRankScores = rankerTask.get(timeoutMs,
                        TimeUnit.MILLISECONDS);
                return getDynamicRankedResults(results, searchRankScores);
            } catch (TimeoutException | InterruptedException | ExecutionException e) {
                Log.d(TAG, "Error waiting for result scores: " + e);
            }
        }
        return results;
    }

    private List<SearchResult> getDynamicRankedResults(List<SearchResult> unsortedResults,
            final List<Pair<String, Float>> searchRankScores) {
        final TreeSet<SearchResult> dbResultsSortedByScores = new TreeSet<>(
                new Comparator<SearchResult>() {
                    @Override
                    public int compare(SearchResult o1, SearchResult o2) {
                        final float score1 = getRankingScoreByKey(searchRankScores, o1.dataKey);
                        final float score2 = getRankingScoreByKey(searchRankScores, o2.dataKey);
                        if (score1 > score2) {
                            return -1;
                        } else {
                            return 1;
                        }
                    }
                });
        dbResultsSortedByScores.addAll(unsortedResults);

        return new ArrayList<>(dbResultsSortedByScores);
    }

    /**
     * Looks up ranking score by key.
     *
     * @param key key for a single search result.
     * @return the ranking score corresponding to the given stableId. If there is no score
     * available for this stableId, -Float.MAX_VALUE is returned.
     */
    @VisibleForTesting
    Float getRankingScoreByKey(List<Pair<String, Float>> searchRankScores, String key) {
        for (Pair<String, Float> rankingScore : searchRankScores) {
            if (key.compareTo(rankingScore.first) == 0) {
                return rankingScore.second;
            }
        }
        // If key not found in the list, we assign the minimum score so it will appear at
        // the end of the list.
        Log.w(TAG, key + " was not in the ranking scores.");
        return -Float.MAX_VALUE;
    }
}
