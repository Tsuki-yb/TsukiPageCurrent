import json
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import MagicMock, Mock, patch

from jmcomic import JmImageDetail, JmSearchPage
from PIL import Image
from requests import exceptions as http_errors
import jm_bridge
from tpc_network import NetworkFailure


class Album(list):
    album_id = "123"
    name = "示例"
    tags = ["样例"]
    author = "示例作者"


class Chapter(list):
    def __init__(self, name, photo_id, count):
        super().__init__(JmImageDetail(photo_id, "1", f"https://example.com/media/photos/{photo_id}/{index:05}.jpg",
                                      f"{index:05}", ".jpg", index=index)
                         for index in range(1, count + 1))
        self.name = name


class BridgeTests(unittest.TestCase):
    def setUp(self):
        jm_bridge._album_metadata.cache_clear()
        jm_bridge._chapter_metadata.cache_clear()
        self.client = Mock()
        self.client.postman.get.return_value = MagicMock()
        self.response = self.client.postman.get.return_value.__enter__.return_value
        self.response.url = "https://example.com/image"
        self.response.headers = {}
        self.response.iter_content.return_value = [b"raw image"]
        self.mock_client = patch.object(jm_bridge, "_client", return_value=self.client)
        self.mock_client.start()
        self.addCleanup(self.mock_client.stop)
        pictures = patch.object(jm_bridge._state, "pictures", self.client.postman, create=True)
        pictures.start()
        self.addCleanup(pictures.stop)

    def test_blank_search_uses_selected_order_and_normalizes_unsupported_time(self):
        self.client.categories_filter.return_value = JmSearchPage([("123", {"name": "示例"})], 10_000)
        result = json.loads(jm_bridge.search("  ", "author", "mr", "w", 2))
        self.client.search.assert_not_called()
        self.client.categories_filter.assert_called_once_with(2, "a", jm_bridge.JM.CATEGORY_ALL, "mr")
        self.assertEqual(result["next"], 3)
        self.assertEqual(result["items"][0]["id"], "123")

    def test_exact_scope_and_title_filter(self):
        self.client.search.return_value = JmSearchPage([("1", {"name": "ＡＢＣ example"}), ("2", {"name": "other"})], 2)
        self.assertEqual(len(json.loads(jm_bridge.search("abc", "title", "tf", "a", 1))["items"]), 1)
        jm_bridge.search("abc", "tag", "mv", "m", 1)
        self.client.search.assert_called_with("abc", 1, 3, "mv", "m", jm_bridge.JM.CATEGORY_ALL, None)

    def test_blank_search_reuses_rank_order_across_pages(self):
        self.client.categories_filter.return_value = JmSearchPage([("1", {"name": "示例"})], 500)
        result = json.loads(jm_bridge.search("", "all", "mp", "a", 1))
        jm_bridge.search("", "all", "mp", "a", result["next"])
        self.client.search.assert_not_called()
        self.client.categories_filter.assert_called_with(2, "a", jm_bridge.JM.CATEGORY_ALL, "mp")

    def test_period_recommendations_use_only_native_views_ranking(self):
        self.client.categories_filter.return_value = JmSearchPage([("1", {"name": "示例"})], 500)
        result = json.loads(jm_bridge.search("", "all", "mv", "w", 1))
        self.assertTrue(result["items"])
        self.client.search.assert_not_called()
        self.client.categories_filter.assert_called_once_with(1, "w", jm_bridge.JM.CATEGORY_ALL, "mv")

    def test_recommendations_rank_matching_tags_and_exclude_seed_books(self):
        def catalogue(term, *_):
            if term == "night":
                rows = [("11", {"name": "已有", "tags": ["night"]}),
                        ("13", {"name": "单项", "tags": ["night"]}),
                        ("12", {"name": "多项", "tags": ["night", "stars"]})]
            else:
                rows = [("12", {"name": "多项", "tags": ["night", "stars"]})]
            return JmSearchPage(rows, len(rows))
        self.client.search.side_effect = catalogue
        results = json.loads(jm_bridge.recommend('[{"id":"11","tags":["night","stars"]}]', 1, False))
        self.assertEqual([row["id"] for row in results["items"]], ["12", "13"])

    def test_empty_favorites_falls_back_and_marks_the_source(self):
        self.client.categories_filter.return_value = JmSearchPage([("2", {"name": "点赞推荐"})], 1)
        results = json.loads(jm_bridge.recommend("[]", 1, True))
        self.assertTrue(results["fallback"])
        self.assertEqual(results["items"][0]["id"], "2")

    def test_preview_fetches_first_image_of_first_nonempty_chapter_only(self):
        self.client.get_album_detail.return_value = Album([SimpleNamespace(photo_id=photo_id) for photo_id in ("123", "124", "125")])
        self.client.get_photo_detail.side_effect = [Chapter("空", "123", 0), Chapter("空", "123", 0),
                                                    Chapter("第一章", "124", 3)]
        with tempfile.TemporaryDirectory() as folder:
            source = Path(folder) / "raw.download"
            preview = json.loads(jm_bridge.fetch_preview("123", source))
            self.assertEqual(preview["key"], "p-124-1")
            self.assertEqual(source.read_bytes(), b"raw image")
        self.client.postman.get.assert_called_once()
        self.assertEqual(self.client.postman.get.call_args.args[0], "https://example.com/media/photos/124/00001.jpg")
        self.assertTrue(self.client.postman.get.call_args.kwargs["stream"])
        self.assertEqual(self.client.get_photo_detail.call_count, 3)

    def test_empty_mirror_recovers_and_preview_shares_good_chapter_with_reader(self):
        self.client.get_album_detail.return_value = Album([SimpleNamespace(photo_id="123")])
        backup = Mock()
        backup.get_photo_detail.return_value = Chapter("恢复", "123", 3)
        self.client.get_photo_detail.return_value = Chapter("空", "123", 0)
        with patch.object(jm_bridge, "_client", side_effect=lambda alternate=False: backup if alternate else self.client):
            with tempfile.TemporaryDirectory() as folder:
                jm_bridge.fetch_preview("123", Path(folder) / "raw.download")
            plan = json.loads(jm_bridge.album_index("123"))
            chapter = json.loads(jm_bridge.pages_for_chapter(plan["parts"][0]))
            self.assertEqual(len(chapter["pages"]), 3)
        self.client.get_album_detail.assert_called_once()
        self.client.get_photo_detail.assert_called_once()
        backup.get_photo_detail.assert_called_once()
        self.client.postman.get.assert_called_once()

    def test_decode_existing_download_restores_pixels_without_using_network(self):
        with tempfile.TemporaryDirectory() as folder:
            source = Path(folder) / "raw.download"
            target = Path(folder) / "decoded.png"
            with Image.new("RGB", (40, 20), "red") as image:
                image.paste("blue", (0, 10, 40, 20))
                image.save(source, format="PNG")
            jm_bridge.decode_image(str(source), "https://example.com/media/photos/123/00001.png?version=7", 1, str(target))
            with Image.open(target) as output:
                self.assertEqual(output.size, (40, 20))
                self.assertEqual(output.getpixel((0, 0)), (0, 0, 255))
                self.assertEqual(output.getpixel((0, 19)), (255, 0, 0))
        self.client.postman.get.assert_not_called()

    def test_transfer_caps_chunked_responses_without_content_length(self):
        self.response.iter_content.return_value = [b"abcd", b"efgh"]
        with tempfile.TemporaryDirectory() as folder, patch.object(jm_bridge, "MAX_IMAGE_BYTES", 6):
            with self.assertRaisesRegex(ValueError, "transfer limit"):
                jm_bridge.fetch_image(self.response.url, Path(folder) / "raw")

    def test_cdn_fallback_preserves_image_path_and_query(self):
        original = "https://first.example/media/photos/1/00001.webp?v=12"
        alternate = "https://second.example/media/photos/1/00001.webp?v=12"
        parsed = ("/media/photos/1/00001.webp?v=12", ["first.example", "second.example"])
        with (
            patch.object(jm_bridge.JmcomicText, "parse_jm_media_url", return_value=parsed),
            patch.object(jm_bridge, "_stream_image", side_effect=[http_errors.ConnectTimeout(), None]) as stream,
        ):
            jm_bridge.fetch_image(original, "file")
        self.assertEqual([call.args for call in stream.call_args_list], [(original, "file"), (alternate, "file")])

    def test_proxy_error_does_not_retry_through_another_image_node(self):
        url = "https://example.com/media/photos/1/00001.webp"
        with patch.object(jm_bridge, "_stream_image", side_effect=http_errors.ProxyError()) as stream:
            with self.assertRaisesRegex(NetworkFailure, "PROXY"):
                jm_bridge.fetch_image(url, "file")
        stream.assert_called_once()

    def test_decode_rejects_oversize_before_restoration(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(jm_bridge, "MAX_IMAGE_PIXELS", 100):
            source = Path(folder) / "raw.png"
            target = Path(folder) / "decoded.png"
            with Image.new("RGB", (20, 20)) as image:
                image.save(source)
            with self.assertRaisesRegex(ValueError, "dimensions"):
                jm_bridge.decode_image(str(source), self.response.url, 1, str(target))
            self.assertFalse(target.exists())

    def test_album_preserves_chapter_and_page_order_without_fetching_images(self):
        self.client.get_album_detail.return_value = Album([SimpleNamespace(photo_id=photo_id) for photo_id in ("123", "124")])
        self.client.get_photo_detail.side_effect = [Chapter("上", "123", 2), Chapter("下", "124", 1)]
        manifest = json.loads(jm_bridge.album("123"))
        self.assertEqual([[page["key"] for page in group["pages"]] for group in manifest["chapters"]],
                         [["p-123-1", "p-123-2"], ["p-124-1"]])
        self.client.postman.get.assert_not_called()

    def test_id_search_bypasses_keyword_endpoint(self):
        self.client.get_album_detail.return_value = Album()
        result = json.loads(jm_bridge.search("JM 123", "id", "tf", "a", 1))
        self.assertEqual(result["next"], 0)
        self.client.get_album_detail.assert_called_once_with("123")
        self.client.search.assert_not_called()


if __name__ == "__main__":
    unittest.main()
