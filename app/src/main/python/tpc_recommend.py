import re
import time
import unicodedata
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from itertools import chain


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
        labels = book.get(field_name) or []
        for label in [labels] if isinstance(labels, str) else labels:
            if not isinstance(label, str):
                continue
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
    verified: set = field(default_factory=set)
    position: int = 0
    inferred: set = field(default_factory=set)

    def evidence(self):
        # Results for another query can fill in a missing field. Once known,
        # trust its contents over guesses made from the original search scope.
        if not self.inferred:
            return self.verified
        present = {scope for scope, _ in self.verified}
        return self.verified | {signal for signal in self.inferred if signal[0] not in present}


class Recommendations:
    def __init__(self, seeds, activity=(), personal=False):
        self.seeds = list(seeds)
        self.labels = {}
        self.support = defaultdict(dict)
        self.weights = Counter()
        self.interests = Counter()
        self.candidates = {}
        self.excluded = {str(seed["id"]) for seed in seeds}
        # Favorites are stored newest first. Recency nudges the profile without
        # losing a theme that recurs across several older favorites.
        for index, seed in enumerate(seeds[:12]):
            self._add_interest(seed, _signals(seed), 1 - index / 24)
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
            signals = _signals(book)
            if personal:
                # An accidental open suppresses a repeat only for a day, while
                # a sustained read stays out for the lifetime of the signal.
                if reading or (opening and now - book["opened"] < DAY_MS):
                    self.seeds.append(book)
                    self.excluded.add(str(book["id"]))
                self._add_interest(book, signals, strength)
            else:
                for signal in signals:
                    self.interests[signal] += strength * WEIGHTS[signal[0]]

    def _add_interest(self, book, signals, strength):
        for signal, label in signals.items():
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
        candidate.verified.update(signals)
        if signal not in signals:
            candidate.inferred.add(signal)

    def pool(self):
        return [[entry.book, sorted(entry.evidence()), entry.position] for entry in self.candidates.values()]

    def restore(self, pool):
        self.candidates = {}
        for book, matches, position in pool:
            verified = set(_signals(book))
            inferred = {tuple(signal) for signal in matches} - verified
            self.candidates[book["id"]] = Candidate(book, verified, position, inferred)

    def rank_popular_matches(self, books):
        self.candidates = {book["id"]: Candidate(book, set(_signals(book)), position)
                           for position, book in enumerate(books)}
        return self.ranked(True)

    def unique(self, books):
        titles = defaultdict(list)
        seen = set()
        for book in chain(self.seeds, books):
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
        scores = {}
        authors = {}
        topics = {}
        for key, candidate in self.candidates.items():
            if key in self.excluded:
                continue
            evidence = candidate.evidence()
            matches = sorted(self.weights.keys() & evidence)
            if not matches:
                continue
            # Give explicit matches priority over sparse search rows. Within
            # each field use diminishing returns so long tag lists cannot
            # overwhelm evidence from multiple independent fields.
            fields = defaultdict(list)
            strongest = 0
            for signal in matches:
                confidence = 1 if signal in candidate.verified else 0.7
                value = self.weights[signal] ** 0.5 * confidence
                fields[signal[0]].append(value)
                if signal[0] != "author" and value > strongest:
                    topics[key] = signal
                    strongest = value
            similarity = sum(value * discount for values in fields.values()
                             for value, discount in zip(sorted(values, reverse=True), (1, 0.5, 0.25)))
            score = similarity * (1 + 0.12 / (1 + candidate.position / 5))
            if personal:
                authors[key] = [name for scope, name in candidate.verified if scope == "author"]
            else:
                affinity = sum(self.interests[signal] ** 0.5 for signal in sorted(evidence))
                score += 0.35 * affinity / (1 + affinity)
            scores[key] = score
        ordered = sorted(scores, key=lambda key: (-scores[key], key))
        books = list(self.unique(self.candidates[key].book for key in ordered))
        if not personal:
            return books[:5]

        # Vary the first screenfuls even when author data is missing. Use
        # relative discounts so one weak click cannot displace a strong match.
        authors_seen = Counter()
        topics_seen = Counter()

        def diversified_score(book):
            key = book["id"]
            repeated = max((authors_seen[name] for name in authors[key]), default=0)
            similar = topics_seen[topics.get(key)]
            return scores[key] / (1 + 0.20 * min(2, repeated) + 0.16 * min(2, similar))

        first = []
        for _ in range(min(12, len(books))):
            book = max(books, key=diversified_score)
            books.remove(book)
            first.append(book)
            key = book["id"]
            authors_seen.update(authors[key])
            if key in topics:
                topics_seen[topics[key]] += 1
        return first + books
