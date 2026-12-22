"""Only local test workspaces. No model credentials or business results are bundled."""
from decimal import Decimal
from http.cookiejar import CookieJar
import json
from urllib.error import HTTPError
from urllib.request import Request, build_opener, ProxyHandler, HTTPCookieProcessor


class Api:
    def __init__(self, port):
        self.url = f"http://127.0.0.1:{int(port)}/api"
        self.client = build_opener(ProxyHandler({}), HTTPCookieProcessor(CookieJar()))

    def __call__(self, path, payload=None, status=200, method=None):
        data = None if payload is None else json.dumps(payload, ensure_ascii=False).encode()
        req = Request(self.url + path, data=data, method=method, headers={"Content-Type":"application/json"})
        try:
            response = self.client.open(req, timeout=160)
        except HTTPError as error:
            response = error
        with response:
            body = response.read()
            if response.code != status:
                raise AssertionError(f"{req.selector} expected {status}, got {response.code}: {body[:300]}")
            return json.loads(body, parse_float=Decimal) if body else {}


def query(api, text="", parent=None, **fields):
    if parent:
        fields["previousId"] = parent["queryId"]
    return api("/query", dict(question=text, **fields))
