import json
import os
import tempfile
import threading
import time
import unicodedata
from collections import Counter
from functools import lru_cache

from PIL import Image, UnidentifiedImageError
from jmcomic import JmApiClient, JmMagicConstants as JM, JmImageTool, JmModuleConfig, JmcomicText
from requests import exceptions as http_errors
from tpc_network import MobilePostman, deadline, operation, remaining_seconds, require_https


_state = threading.local()
SCOPES = {"all": 0, "title": 0, "work": 1, "author": 2, "tag": 3, "character": 4}
ORDERS = {"mr", "mv", "mp", "tf"}
PERIODS = {"t", "w", "m", "a"}


class _ApiClient(JmApiClient):
    def fetch_latest_api_domain_for_module(self):
        with deadline(3):
            return super().fetch_latest_api_domain_for_module()


def _client(alternate=False):
    slot = "alternate" if alternate else "client"
    if not hasattr(_state, slot):
        JmModuleConfig.disable_jm_log()
        domains = list(JmModuleConfig.DOMAIN_API_UPDATED_LIST or JmModuleConfig.DOMAIN_API_LIST)
        if alternate and len(domains) > 1:
            domains = domains[1:] + domains[:1]
        postman = MobilePostman()
        try:
            client = _ApiClient(postman, domains, retry_times=2)
        except Exception:
            postman.session.close()
            raise
        setattr(_state, slot, client)
    return getattr(_state, slot)


def _json(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def _normalized(value):
    return unicodedata.normalize("NFKC", value).casefold()


def _tags(values):
    if isinstance(values, str):
        return [values] if values else []
    return [str(value) for value in (values or [])]


def _result(album_id, name, tags, author=None):
    return {"id": str(album_id), "title": str(name), "tags": _tags(tags), "author": "、".join(_tags(author))}


@operation(16)
def search(keyword, mode, order, period, page):
    keyword = keyword.strip()
    page = max(1, int(page))
    homepage = not keyword
    order = order if order in ORDERS else JM.ORDER_BY_LIKE
    period = period if period in PERIODS else JM.TIME_ALL
    client = _client()
    if not homepage and mode == "id":
        album_id = keyword.removeprefix("JM").removeprefix("jm").strip()
        if not album_id.isascii() or not album_id.isdecimal():
            raise ValueError("JM ID must contain digits only")
        album = client.get_album_detail(album_id)
        return _json({"items": [_result(album.album_id, album.name, album.tags, album.author)], "next": 0})
    if homepage:
        if order != JM.ORDER_BY_VIEW:
            period = JM.TIME_ALL
        result = client.categories_filter(page, period, JM.CATEGORY_ALL, order)
    else:
        result = client.search(keyword, page, SCOPES[mode], order, period, JM.CATEGORY_ALL, None)
    items = [_result(album_id, info["name"], info.get("tags"), info.get("author"))
             for album_id, info in result.content
             if homepage or mode != "title" or _normalized(keyword) in _normalized(str(info["name"]))]
    return _json({"items": items, "next": page + 1 if len(result) and page < result.page_count else 0})


@operation(18)
def recommend(seeds_json, page, personal):
    seeds = json.loads(seeds_json)
    excluded = {str(seed["id"]) for seed in seeds}
    labels = {}
    weights = Counter()
    for index, seed in enumerate(seeds[:12]):
        for tag in set(_tags(seed.get("tags"))):
            label = tag.strip()
            normalized = _normalized(label)
            if len(normalized) < 2 or normalized in {"其他", "同人", "短篇", "單本", "單行本", "漢化", "中文"}:
                continue
            labels.setdefault(normalized, label)
            weights[normalized] += max(1, 4 - index // 3)
    client = _client() if weights else None
    candidates = {}
    scores = Counter()
    next_page = False
    successful = False
    last_error = None
    for term, weight in weights.most_common(3):
        try:
            ranked = client.search(labels[term], page, SCOPES["tag"], JM.ORDER_BY_LIKE, JM.TIME_ALL, JM.CATEGORY_ALL, None)
            exact_tag = bool(len(ranked))
            if not exact_tag:
                ranked = client.search(labels[term], page, SCOPES["all"], JM.ORDER_BY_LIKE, JM.TIME_ALL, JM.CATEGORY_ALL, None)
            successful = True
            next_page |= page < ranked.page_count
            for position, (album_id, info) in enumerate(ranked.content):
                row = _result(album_id, info["name"], info.get("tags"), info.get("author"))
                row_tags = {_normalized(tag) for tag in row["tags"]}
                if row["id"] in excluded or (not exact_tag and term not in row_tags):
                    continue
                candidates[row["id"]] = row
                scores[row["id"]] += weight * (1 + len(row_tags.intersection(weights))) / (1 + position / 20)
        except Exception as error:
            last_error = error
    if candidates:
        return _json({"items": [candidates[key] for key, _ in scores.most_common(None if personal else 5)],
                      "next": page + 1 if personal and next_page else 0})
    if personal:
        fallback = json.loads(search("", "all", "tf", "a", page))
        fallback["items"] = [row for row in fallback["items"] if row["id"] not in excluded]
        fallback["fallback"] = True
        return _json(fallback)
    if last_error is not None and not successful:
        raise last_error
    return _json({"items": [], "next": 0})


class EmptyChapter(ValueError):
    pass


def _time_window():
    return int(time.monotonic() // 300)


@lru_cache(maxsize=64)
def _album_metadata(album_id, window):
    return _client().get_album_detail(album_id, allow_redirect=False)


@lru_cache(maxsize=128)
def _chapter_metadata(chapter_id, window):
    primary = _client().get_photo_detail(chapter_id, fetch_album=False, fetch_scramble_id=True)
    if len(primary):
        return primary
    alternate = _client(alternate=True).get_photo_detail(chapter_id, fetch_album=False, fetch_scramble_id=True)
    if len(alternate):
        return alternate
    raise EmptyChapter(str(primary.name))


def _page(image):
    return {"key": f"p-{image.aid}-{image.index}", "url": image.download_url,
            "scramble": int(image.scramble_id)}


def _preview_page(album_id):
    window = _time_window()
    album = _album_metadata(album_id, window)
    for summary in album:
        try:
            chapter = _chapter_metadata(summary.photo_id, window)
        except EmptyChapter:
            continue
        return _page(chapter[0])
    raise ValueError("No pages in this album")


@operation(26)
def fetch_preview(album_id, target):
    image = _preview_page(album_id)
    fetch_image(image["url"], target)
    return _json(image)


def preview(album_id, target):
    image = _preview_page(album_id)
    download(image["url"], image["scramble"], target)


@operation(16)
def album_index(album_id, refresh=False):
    if refresh:
        _album_metadata.cache_clear()
        _chapter_metadata.cache_clear()
    detail = _album_metadata(album_id, _time_window())
    return _json({"book": _result(detail.album_id, detail.name, detail.tags, detail.author),
                  "author": str(detail.author or ""), "parts": [str(summary.photo_id) for summary in detail]})


@operation(18)
def pages_for_chapter(chapter_id):
    try:
        chapter = _chapter_metadata(chapter_id, _time_window())
    except EmptyChapter as empty:
        return _json({"title": str(empty), "pages": []})
    return _json({"title": str(chapter.name), "pages": [_page(image) for image in chapter]})


def album(album_id):
    detail = json.loads(album_index(album_id))
    chapters = []
    for chapter_id in detail.pop("parts"):
        chapter = json.loads(pages_for_chapter(chapter_id))
        if chapter["pages"]:
            chapters.append(chapter)
    return _json({**detail, "chapters": chapters})


MAX_IMAGE_BYTES = 48 * 1024 * 1024
MAX_IMAGE_PIXELS = 16_000_000
MAX_IMAGE_EDGE = 32_768


@operation(35)
def fetch_image(url, target):
    require_https(url)
    media = JmcomicText.parse_jm_media_url(url)
    if media is None:
        candidates = [url, url]
    else:
        path, domains = media
        candidates = [JmcomicText.format_url(path, domain) for domain in domains[:3]]
    for attempt, candidate in enumerate(candidates):
        try:
            _stream_image(candidate, target)
            return
        except http_errors.RequestException as error:
            if attempt == len(candidates) - 1 or isinstance(error, (http_errors.SSLError, http_errors.ProxyError)):
                raise
            if isinstance(error, http_errors.HTTPError):
                status = error.response.status_code
                if media is None or (status != 404 and not 500 <= status < 600):
                    raise
            elif not isinstance(error, (http_errors.ConnectionError, http_errors.Timeout, http_errors.ChunkedEncodingError)):
                raise
            remaining_seconds()


def _stream_image(url, target):
    headers = {**JmModuleConfig.APP_HEADERS_TEMPLATE, **JmModuleConfig.APP_HEADERS_IMAGE}
    if not hasattr(_state, "pictures"):
        _state.pictures = MobilePostman()
    with _state.pictures.get(url, headers=headers, stream=True, timeout=(4, 8)) as response:
        response.raise_for_status()
        require_https(response.url)
        mime = response.headers.get("Content-Type", "").split(";", 1)[0].lower()
        if mime in ("text/html", "text/plain", "application/json"):
            raise http_errors.ChunkedEncodingError("Image node returned a document")
        length = response.headers.get("Content-Length", "")
        if length.isdecimal() and int(length) > MAX_IMAGE_BYTES:
            raise ValueError("Image transfer limit exceeded")
        size = 0
        with open(target, "wb") as output:
            for chunk in response.iter_content(chunk_size=64 * 1024):
                remaining_seconds()
                size += len(chunk)
                if size > MAX_IMAGE_BYTES:
                    raise ValueError("Image transfer limit exceeded")
                output.write(chunk)
        if size == 0:
            raise http_errors.ChunkedEncodingError("Empty image")


def _check_image_dimensions(width, height):
    if min(width, height) <= 0 or max(width, height) > MAX_IMAGE_EDGE or width * height > MAX_IMAGE_PIXELS:
        raise ValueError("Image dimensions exceed decoding limits")


def decode_image(source, url, scramble, target):
    image_url = url.split("?", 1)[0]
    try:
        with JmImageTool.open_image(source) as image:
            _check_image_dimensions(*image.size)
            slices = JmImageTool.get_num_by_url(scramble, image_url)
            JmImageTool.decode_and_save(slices, image, target)
    except UnidentifiedImageError:
        with open(source, "rb") as input_file:
            header = input_file.read(12)
        if header[:4] != b"RIFF" or header[8:12] != b"WEBP":
            raise
        _decode_android_webp(source, image_url, scramble, target)


def download(url, scramble, target):
    with tempfile.TemporaryDirectory(dir=os.path.dirname(target) or None) as directory:
        source = os.path.join(directory, "source")
        fetch_image(url, source)
        decode_image(source, url, scramble, target)


def _android_webp(data, url, scramble, target):
    with tempfile.TemporaryDirectory(dir=os.path.dirname(target) or None) as directory:
        webp = os.path.join(directory, "source.webp")
        with open(webp, "wb") as output:
            output.write(data)
        _decode_android_webp(webp, url, scramble, target)


def _decode_android_webp(webp, url, scramble, target):
    from java import jclass

    bitmap_factory = jclass("android.graphics.BitmapFactory")
    compression = jclass("android.graphics.Bitmap$CompressFormat")
    output_stream = jclass("java.io.FileOutputStream")
    with tempfile.TemporaryDirectory(dir=os.path.dirname(target) or None) as directory:
        png = os.path.join(directory, "source.png")
        bounds = jclass("android.graphics.BitmapFactory$Options")()
        bounds.inJustDecodeBounds = True
        bitmap_factory.decodeFile(webp, bounds)
        _check_image_dimensions(bounds.outWidth, bounds.outHeight)
        decoded = bitmap_factory.decodeFile(webp)
        if decoded is None:
            raise UnidentifiedImageError("Android could not decode the WebP image")
        try:
            output = output_stream(png)
            try:
                if not decoded.compress(compression.PNG, 100, output):
                    raise OSError("PNG conversion failed")
            finally:
                output.close()
        finally:
            decoded.recycle()
        with Image.open(png) as image:
            slices = JmImageTool.get_num_by_url(scramble, url.split("?", 1)[0])
            JmImageTool.decode_and_save(slices, image, target)
