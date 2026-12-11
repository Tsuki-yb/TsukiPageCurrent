import threading
import time
from contextlib import contextmanager
from functools import wraps
from urllib.parse import urlsplit

import requests
from jmcomic.common import Postman
from jmcomic.jm_exception import MissingAlbumPhotoException, RequestRetryAllFailException, ResponseUnexpectedException
from requests import exceptions as http_errors
from requests.adapters import HTTPAdapter
from urllib3.util import Timeout


_limits = threading.local()
try:
    from java import jclass
except ImportError:
    _platform = None
else:
    _platform = jclass("net.pagecurrent.reader.PlatformProxy")


class NetworkFailure(OSError):
    pass


@contextmanager
def deadline(seconds):
    previous = getattr(_limits, "until", None)
    stop = time.monotonic() + seconds
    _limits.until = stop if previous is None else min(stop, previous)
    try:
        yield
    finally:
        _limits.until = previous


def remaining_seconds():
    stop = getattr(_limits, "until", None)
    if stop is None:
        return None
    remaining = stop - time.monotonic()
    if remaining <= 0:
        raise http_errors.Timeout("Request budget exhausted")
    return remaining


def _failure_kind(error):
    if isinstance(error, RequestRetryAllFailException):
        kinds = [_failure_kind(entry["error"]) for entry in error.errors]
        for kind in ("PROXY", "TLS", "TIMEOUT", "CONNECTION", "UPSTREAM"):
            if kind in kinds:
                return kind
        return "UPSTREAM"
    if isinstance(error, http_errors.ProxyError):
        return "PROXY"
    if isinstance(error, http_errors.SSLError):
        return "TLS"
    if isinstance(error, http_errors.Timeout):
        return "TIMEOUT"
    if isinstance(error, (http_errors.ConnectionError, http_errors.ChunkedEncodingError)):
        return "CONNECTION"
    return "UPSTREAM"


def operation(seconds):
    def decorate(call):
        @wraps(call)
        def run(*args, **kwargs):
            with deadline(seconds):
                try:
                    return call(*args, **kwargs)
                except MissingAlbumPhotoException:
                    raise
                except (http_errors.RequestException, RequestRetryAllFailException, ResponseUnexpectedException) as failure:
                    raise NetworkFailure(_failure_kind(failure)) from None
        return run
    return decorate


def require_https(url):
    address = urlsplit(url)
    if address.scheme != "https" or not address.hostname or address.username is not None:
        raise http_errors.InvalidURL("HTTPS source required")


class _MobileAdapter(HTTPAdapter):
    def send(self, request, **kwargs):
        require_https(request.url)
        remaining = remaining_seconds()
        connect, read = kwargs.get("timeout") or (3, 5)
        kwargs["timeout"] = Timeout(total=remaining, connect=connect, read=read)
        if _platform is not None:
            try:
                proxy = str(_platform.forHttps(request.url))
            except Exception:
                raise http_errors.ProxyError("Android system proxy is unavailable") from None
            if proxy:
                kwargs["proxies"] = {"https": proxy}
        return super().send(request, **kwargs)


class MobilePostman(Postman):
    def __init__(self):
        super().__init__({"timeout": (3, 5)})
        self.session = requests.Session()
        self.session.mount("https://", _MobileAdapter())
        self.session.mount("http://", _MobileAdapter())

    def get(self, url, **kwargs):
        return self._request("GET", url, kwargs)

    def post(self, url, **kwargs):
        return self._request("POST", url, kwargs)

    def _request(self, method, url, kwargs):
        response = self.session.request(method, url, **self.before_request(kwargs))
        response.redirect_count = len(response.history)
        return response
