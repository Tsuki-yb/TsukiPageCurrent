import re
import unicodedata
from collections import Counter, defaultdict
from dataclasses import dataclass, field


GENERIC_TAGS = {"其他", "同人", "短篇", "单本", "單本", "单行本", "單行本",
                "汉化", "漢化", "中文", "全彩"}
UNKNOWN_AUTHORS = {"未知", "佚名", "不详", "不詳", "unknown", "default_author", "n/a", "-", "?"}
FIELDS = {"tag": "tags", "work": "works", "character": "characters"}
WEIGHTS = {"tag": 1, "character": 1.15, "work": 1.3, "author": 1.45}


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
    def __init__(self, seeds):
        self.seeds = seeds
        self.labels = {}
        self.support = defaultdict(dict)
        self.weights = Counter()
        self.candidates = {}
        self.excluded = {str(seed["id"]) for seed in seeds}
        # Favorites are stored newest first. Recency nudges the profile without
        # losing a theme that recurs across several older favorites.
        for index, seed in enumerate(seeds[:12]):
            for signal, label in _signals(seed).items():
                self.labels.setdefault(signal, label)
                weight = (1 - index / 24) * WEIGHTS[signal[0]]
                self.support[signal][index] = weight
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
        if book["id"] in self.excluded:
            return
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
        candidate.matches.update(self.weights.keys() & signals.keys())
        # Precise search can supply evidence when the result omits metadata.
        candidate.matches.add(signal)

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
        scores = {
            key: sum(self.weights[signal] ** 0.5 for signal in sorted(candidate.matches))
            + 0.18 / (1 + candidate.position / 5)
            for key, candidate in self.candidates.items()
        }
        ordered = sorted(self.candidates.values(), key=lambda item: (-scores[item.book["id"]], item.book["id"]))
        books = list(self.unique([candidate.book for candidate in ordered]))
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
