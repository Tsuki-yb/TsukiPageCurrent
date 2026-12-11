import re
import time
import unicodedata
from collections import Counter, defaultdict
from dataclasses import dataclass, field


GENERIC_TAGS = {"其他", "同人", "短篇", "单本", "單本", "单行本", "單行本",
                "汉化", "漢化", "中文", "全彩"}
UNKNOWN_AUTHORS = {"未知", "佚名", "不详", "不詳", "unknown", "default_author", "n/a", "-", "?"}
FIELDS = {"tag": "tags", "work": "works", "character": "characters"}
WEIGHTS = {"tag": 1, "character": 1.15, "work": 1.3, "author": 1.45}
DAY_MS = 86_400_000


def normalized(value):
    return " ".join(unicodedata.normalize("NFKC", value).casefold().split())


def _authors(book):
    return [name.strip() for name in re.split(r"[、,，]", book.get("author") or "")
            if normalized(name) not in UNKNOWN_AUTHORS and name.strip()]


def _signals(book):
    result = {}
    for scope, field_name in FIELDS.items():
        for label in book.get(field_name) or []:
            key = normalized(label)
            if key and not key.isdecimal() and (scope != "tag" or (len(key) >= 2 and key not in GENERIC_TAGS)):
                result.setdefault((scope, key), label.strip())
    for label in _authors(book):
        key = normalized(label)
        if not key.isdecimal():
            result.setdefault(("author", key), label)
    return result


def _merge_labels(first, second):
    labels = {}
    for label in first + second:
        labels.setdefault(normalized(label), label)
    return list(labels.values())


@dataclass
class Candidate:
    book: dict
    matches: set = field(default_factory=set)
    position: int = 0


class Recommendations:
    def __init__(self, seeds, activity=(), personal=False):
        self.seeds = seeds
        self.labels = {}
        self.support = defaultdict(dict)
        self.weights = Counter()
        self.interests = Counter()
        self.engaged = set()
        self.candidates = {}
        self.excluded = {str(seed["id"]) for seed in seeds}
        # Favorites are stored newest first. Recency nudges the profile without
        # losing a theme that recurs across several older favorites.
        for index, seed in enumerate(seeds[:12]):
            self._add_interest(seed, 1 - index / 24)
        now = time.time() * 1000

        def recency(timestamp):
            age = max(0, now - timestamp) / DAY_MS
            return 2 ** (-age / 7) if timestamp and age < 30 else 0

        for book in activity[:32]:
            reading = recency(book.get("engaged", 0))
            opening = recency(book.get("opened", 0))
            strength = 0.24 * opening + 0.85 * reading
            if not strength:
                continue
            if reading:
                self.engaged.add(str(book["id"]))
            for signal in _signals(book):
                self.interests[signal] += strength * WEIGHTS[signal[0]]
            if personal:
                self._add_interest(book, strength)

    def _add_interest(self, book, strength):
        for signal, label in _signals(book).items():
            self.labels.setdefault(signal, label)
            weight = strength * WEIGHTS[signal[0]]
            book_id = str(book["id"])
            self.support[signal][book_id] = self.support[signal].get(book_id, 0) + weight
            self.weights[signal] += weight

    def queries(self):
        remaining = sorted(self.labels)
        covered = Counter()
        scopes = Counter()
        queries = []

        def priority(signal):
            coverage = sum(weight / (1 + covered[index]) for index, weight in self.support[signal].items())
            return coverage / (1 + 0.25 * scopes[signal[0]])

        while remaining and len(queries) < 3:
            signal = max(remaining, key=priority)
            remaining.remove(signal)
            queries.append(signal)
            covered.update(self.support[signal].keys())
            scopes[signal[0]] += 1
        return queries

    def add(self, book, signal, position, exact):
        signals = _signals(book)
        if signal not in signals and (not exact or any(scope == signal[0] for scope, _ in signals)):
            return
        candidate = self.candidates.get(book["id"])
        if candidate is None:
            candidate = self.candidates[book["id"]] = Candidate(book, position=position)
        else:
            previous = candidate.book
            for field_name in FIELDS.values():
                previous[field_name] = _merge_labels(previous[field_name], book[field_name])
            previous["author"] = "、".join(_merge_labels(_authors(previous), _authors(book)))
            candidate.position = min(candidate.position, position)
        candidate.matches.update(signals)
        # Precise search can supply evidence when the result omits metadata.
        candidate.matches.add(signal)

    def pool(self):
        return [[entry.book, sorted(entry.matches), entry.position] for entry in self.candidates.values()]

    def restore(self, pool):
        self.candidates = {book["id"]: Candidate(book, {tuple(signal) for signal in matches}, position)
                           for book, matches, position in pool}

    def rank_popular_matches(self, books):
        self.candidates = {book["id"]: Candidate(book, set(_signals(book)), position)
                           for position, book in enumerate(books)}
        return self.ranked(True)

    def unique(self, books):
        titles = defaultdict(list)
        seen = set()
        for book in (*self.seeds, *books):
            if str(book["id"]) in seen:
                continue
            seen.add(str(book["id"]))
            title = "".join(char for char in normalized(book.get("title", "")) if char.isalnum())
            authors = {normalized(author) for author in _authors(book)}
            matches = titles[title]
            duplicate = title and any(not authors or not previous or authors & previous for previous in matches)
            if str(book["id"]) not in self.excluded and not duplicate:
                yield book
            if title and not duplicate:
                matches.append(authors)

    def ranked(self, personal):
        authors_seen = Counter()
        scores = {}
        for key, candidate in self.candidates.items():
            if key in self.excluded:
                continue
            matches = sorted(self.weights.keys() & candidate.matches)
            if not matches:
                continue
            similarity = sum(self.weights[signal] ** 0.5 for signal in matches)
            score = similarity + 0.18 / (1 + candidate.position / 5)
            if personal:
                score -= 0.25 if key in self.engaged else 0
            else:
                affinity = sum(self.interests[signal] ** 0.5 for signal in sorted(candidate.matches))
                score += 0.35 * affinity / (1 + affinity)
            scores[key] = score
        ordered = sorted(scores, key=lambda key: (-scores[key], key))
        books = list(self.unique([self.candidates[key].book for key in ordered]))
        if not personal:
            return books[:5]

        def diversified_score(book):
            repeated = max((authors_seen[normalized(author)] for author in _authors(book)), default=0)
            return scores[book["id"]] - 0.22 * min(2, repeated)

        first = []
        for _ in range(min(12, len(books))):
            book = max(books, key=diversified_score)
            books.remove(book)
            first.append(book)
            authors_seen.update(normalized(author) for author in _authors(book))
        return first + books
