import json
import unittest
from unittest.mock import patch

from jmcomic import JmSearchPage

import jm_bridge
from tpc_recommend import DAY_MS, Recommendations


def ids(books):
    return [book["id"] for book in books]


class RecommendationTests(unittest.TestCase):
    def test_recent_opens_and_reads_suppress_repeats_but_expire(self):
        now = 20000 * DAY_MS
        recent = [
            {"id": "1", "title": "星·云", "author": "Moon", "opened": now - DAY_MS + 1},
            {"id": "2", "engaged": now - 29 * DAY_MS},
            {"id": "3", "opened": now - DAY_MS},
            {"id": "4", "engaged": now - 30 * DAY_MS},
        ]
        books = recent + [{"id": "5", "title": "星云", "author": "ＭＯＯＮ"},
                          {"id": "6", "title": "星云", "author": "Sun"}]
        with patch("tpc_recommend.time.time", return_value=now / 1000):
            personal = Recommendations([], recent, True)
            related = Recommendations([], recent, False)
        self.assertEqual(ids(personal.unique(books)), ["3", "4", "6"])
        self.assertEqual(ids(related.unique(books)), ["1", "2", "3", "4", "6"])

    def test_verified_match_beats_higher_position_with_missing_metadata(self):
        profile = Recommendations([{"id": "1", "tags": ["night"]}])
        profile.add({"id": "2"}, ("tag", "night"), 0, True)
        profile.add({"id": "3", "tags": ["ＮＩＧＨＴ"]}, ("tag", "night"), 90, True)
        self.assertEqual(ids(profile.ranked(False)), ["3", "2"])
        pool = json.loads(json.dumps(profile.pool()))
        profile.restore(pool)
        self.assertEqual(ids(profile.ranked(False)), ["3", "2"])

    def test_new_metadata_overrides_conflicting_inferred_search_hit_in_old_cache(self):
        profile = Recommendations([{"id": "1", "tags": ["night"]}])
        profile.restore([[{"id": "2", "tags": ["sun"]}, [["tag", "night"], ["tag", "sun"]], 0]])
        self.assertFalse(profile.ranked(True))

    def test_long_tag_list_does_not_outrank_independent_matches(self):
        tags = ["night", "stars", "ocean", "moon", "adventure"]
        profile = Recommendations([{"id": "1", "tags": tags, "author": "Sky"}])
        profile.add({"id": "2", "tags": tags}, ("tag", "night"), 0, True)
        profile.add({"id": "3", "tags": ["night"], "author": "Sky"}, ("tag", "night"), 10, True)
        self.assertEqual(ids(profile.ranked(False)), ["3", "2"])

    def test_varies_topics_even_without_authors_and_preserves_remaining_candidates(self):
        profile = Recommendations([{"id": "1", "tags": ["night"]}, {"id": "2", "tags": ["ocean"]}])
        for index in range(20):
            profile.add({"id": str(100 + index), "tags": ["night"]}, ("tag", "night"), index, True)
        profile.add({"id": "200", "tags": ["ocean"]}, ("tag", "ocean"), 10, True)
        ranked = ids(profile.ranked(True))
        self.assertEqual(ranked[:3], ["100", "200", "101"])
        self.assertEqual(len(set(ranked)), 21)
        self.assertEqual(ranked, ids(profile.ranked(True)))
        self.assertEqual(ids(profile.ranked(False)), ["100", "101", "102", "103", "104"])

    def test_legacy_single_string_fields_and_null_tags_do_not_create_spurious_terms(self):
        seeds = [{"id": "1", "tags": ["中文", None, " Ｍｏｏｎ "], "works": "星空"}]
        self.assertEqual(Recommendations(seeds).queries(), [("work", "星空"), ("tag", "moon")])

    @patch.object(jm_bridge, "_client")
    def test_rerank_requests_refresh_if_reading_empties_the_last_page(self, client):
        seeds = json.dumps([{"id": "1", "tags": ["night"]}])
        client.return_value.search.return_value = JmSearchPage([("2", {"name": "月", "tags": ["night"]})], 1)
        cached = jm_bridge.recommend(seeds, 1, True)
        activity = json.dumps([{"id": "2", "tags": ["night"], "opened": 20000 * DAY_MS}])
        with patch("tpc_recommend.time.time", return_value=20000 * DAY_MS / 1000):
            ranked = json.loads(jm_bridge.rerank_recommendations(seeds, activity, True, cached))
        self.assertFalse(ranked["current"])
        self.assertEqual(ranked["items"], [])
        client.return_value.search.assert_called_once()
        client.return_value.categories_filter.assert_not_called()

    @patch.object(jm_bridge, "_client")
    def test_matches_in_popular_results_rank_consistently_live_and_from_cache(self, client):
        seeds = json.dumps([{"id": "1", "tags": ["night"]}])
        client.return_value.search.return_value = JmSearchPage([], 0)
        client.return_value.categories_filter.return_value = JmSearchPage([
            ("1", {"name": "收藏", "tags": ["night"]}),
            ("2", {"name": "其他", "tags": ["ocean"]}),
            ("3", {"name": "新作品", "tags": ["night"]})], 3)
        payload = jm_bridge.recommend(seeds, 1, True)
        fresh = json.loads(payload)
        cached = json.loads(jm_bridge.rerank_recommendations(seeds, "[]", True, payload))
        self.assertEqual(ids(fresh["items"]), ["3"])
        self.assertFalse(fresh["fallback"])
        self.assertEqual(fresh["items"], cached["items"])
        self.assertFalse(cached["fallback"])
        self.assertTrue(cached["current"])
        self.assertEqual(client.return_value.search.call_count, 2)
        client.return_value.categories_filter.assert_called_once()

    @patch.object(jm_bridge, "_client")
    def test_filtered_editions_allow_one_broader_search_for_remaining_topic(self, client):
        seeds = json.dumps([{"id": "1", "title": "星空", "tags": ["night", "stars"]}])
        client.return_value.search.side_effect = [
            JmSearchPage([("2", {"name": "星·空", "tags": ["night"]})], 1),
            JmSearchPage([], 0),
            JmSearchPage([("3", {"name": "银河", "tags": ["stars"]})], 1),
        ]
        ranked = json.loads(jm_bridge.recommend(seeds, 1, False))
        self.assertEqual(ids(ranked["items"]), ["3"])
        self.assertEqual(client.return_value.search.call_count, 3)
        self.assertEqual(client.return_value.search.call_args.args[2], jm_bridge.SCOPES["all"])
