"""Build the verified JMComic wheel used by the Android synchronous client."""

import base64
import csv
import hashlib
import io
import os
import sys
from pathlib import Path
from urllib.request import urlopen
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo


UPSTREAM_HASH = "3f0f8c57c0c4a0d86a56f43a856b5b412b2cb3b164da5482bdb9f23596306b1f"
UPSTREAM = (
    "https://files.pythonhosted.org/packages/ed/82/"
    "b6901155c72925a66566a2d5089747abdcda28457a01f2fd46774933fbda/"
    "jmcomic-2.7.15-py3-none-any.whl"
)
DIST = "jmcomic-2.7.15.dist-info/"
LOCAL_DIST = "jmcomic-2.7.15+tpc.1.dist-info/"


def replace_once(content, old, new):
    if content.count(old) != 1:
        raise ValueError(f"Unexpected upstream wheel content near {old!r}")
    return content.replace(old, new, 1)


def source_wheel():
    local = os.getenv("PAGECURRENT_JMCOMIC_WHEEL")
    if local:
        data = Path(local).read_bytes()
    else:
        with urlopen(UPSTREAM, timeout=25) as response:
            data = response.read(256 * 1024 + 1)
    if hashlib.sha256(data).hexdigest() != UPSTREAM_HASH:
        raise ValueError("JMComic wheel does not match the official SHA-256")
    return data


def prepare(output):
    files = {}
    with ZipFile(io.BytesIO(source_wheel())) as upstream:
        for entry in upstream.infolist():
            if entry.is_dir() or entry.filename == DIST + "RECORD":
                continue
            name = entry.filename.replace(DIST, LOCAL_DIST, 1) if entry.filename.startswith(DIST) else entry.filename
            files[name] = upstream.read(entry)

    name = "jmcomic/jm_async_client.py"
    code = replace_once(
        files[name],
        b"from curl_cffi import requests as curl_requests\nfrom curl_cffi.requests import AsyncSession\n",
        b"from typing import TYPE_CHECKING\n\nif TYPE_CHECKING:\n    from curl_cffi.requests import AsyncSession\n",
    )
    code = replace_once(code, b"            self._session = AsyncSession(**kwargs)",
                        b"            from curl_cffi.requests import AsyncSession\n            self._session = AsyncSession(**kwargs)")
    files[name] = replace_once(code, b"        await self._ensure_session()\n        max_retry =",
                               b"        from curl_cffi import requests as curl_requests\n        await self._ensure_session()\n        max_retry =")
    name = LOCAL_DIST + "METADATA"
    metadata = replace_once(files[name], b"\nVersion: 2.7.15\n", b"\nVersion: 2.7.15+tpc.1\n")
    files[name] = replace_once(
        metadata,
        b"Requires-Dist: curl-cffi>=0.11.2\n",
        b"Provides-Extra: async\nRequires-Dist: curl-cffi>=0.11.2; extra == \"async\"\n",
    )

    record = io.StringIO(newline="")
    writer = csv.writer(record, lineterminator="\n")
    for name, data in files.items():
        digest = base64.urlsafe_b64encode(hashlib.sha256(data).digest()).rstrip(b"=").decode("ascii")
        writer.writerow((name, f"sha256={digest}", len(data)))
    writer.writerow((LOCAL_DIST + "RECORD", "", ""))
    files[LOCAL_DIST + "RECORD"] = record.getvalue().encode()

    output.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(output, "w", compression=ZIP_DEFLATED) as local:
        for name, data in files.items():
            entry = ZipInfo(name)
            entry.compress_type = ZIP_DEFLATED
            local.writestr(entry, data)


if __name__ == "__main__":
    prepare(Path(sys.argv[1]))
