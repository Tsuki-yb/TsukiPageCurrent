import unittest
from unittest.mock import Mock, patch

import requests
from requests.adapters import HTTPAdapter

import tpc_network


def response(status, redirect=None):
    value = requests.Response()
    value.status_code = status
    value.url = "https://example.test/"
    value.request = requests.Request("GET", value.url).prepare()
    value._content = b""
    value._content_consumed = True
    if redirect:
        value.headers["Location"] = redirect
    return value


class TransportTests(unittest.TestCase):
    def test_android_proxy_is_used_and_tls_verification_stays_enabled(self):
        android = Mock()
        android.forHttps.return_value = "http://127.0.0.1:8080"
        with (
            patch.object(tpc_network, "_platform", android),
            patch.object(HTTPAdapter, "send", return_value=response(200)) as send,
        ):
            tpc_network.MobilePostman().get("https://example.test/")
        android.forHttps.assert_called_once_with("https://example.test/")
        self.assertEqual(send.call_args.kwargs["proxies"], {"https": "http://127.0.0.1:8080"})
        self.assertTrue(send.call_args.kwargs["verify"])

    def test_an_http_redirect_is_rejected_before_transmission(self):
        with (
            patch.object(tpc_network, "_platform", None),
            patch.object(HTTPAdapter, "send", return_value=response(302, "http://example.test/plain")) as send,
        ):
            with self.assertRaises(requests.exceptions.InvalidURL):
                tpc_network.MobilePostman().get("https://example.test/")
        send.assert_called_once()

    def test_inner_operation_cannot_extend_the_request_budget(self):
        with patch.object(tpc_network.time, "monotonic", side_effect=[10, 11, 12, 15]):
            with tpc_network.deadline(4), tpc_network.deadline(30):
                self.assertEqual(tpc_network.remaining_seconds(), 2)
                with self.assertRaises(requests.exceptions.Timeout):
                    tpc_network.remaining_seconds()
