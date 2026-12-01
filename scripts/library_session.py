"""Authenticated HTTP client for the disposable Compose checks."""
from http.cookiejar import CookieJar
import json
import secrets
from urllib import parse, request


class LibrarySession:
    def __init__(self, base_url):
        self.base_url = base_url.rstrip("/")
        self.browser = request.build_opener(request.HTTPCookieProcessor(CookieJar()))
        credentials = {"username": "check-" + secrets.token_hex(8), "password": "Aa1" + secrets.token_urlsafe(24)}
        self.csrf = self._csrf()
        registration = request.Request(self.base_url + "/auth/register", json.dumps(credentials).encode(),
                                       {"Content-Type": "application/json"})
        with self.open(registration) as response:
            assert response.status == 201
        with self.open(request.Request(self.base_url + "/auth/login", parse.urlencode(credentials).encode())) as response:
            assert response.status == 204
        self.csrf = self._csrf()

    def _csrf(self):
        with self.browser.open(self.base_url + "/auth/csrf", timeout=10) as response:
            return json.load(response)["token"]

    def open(self, req, timeout=35):
        if not req.full_url.startswith(self.base_url + "/"):
            raise ValueError("Request is outside the library API")
        if req.get_method() not in ("GET", "HEAD"):
            req.add_header("X-CSRF-TOKEN", self.csrf)
        return self.browser.open(req, timeout=timeout)
