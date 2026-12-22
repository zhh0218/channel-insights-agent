"""Measure sequential, completed two-turn analyses against an isolated local workspace."""
import argparse
from decimal import Decimal
import json
import math
from time import perf_counter
from urllib.request import Request, build_opener, ProxyHandler

client = build_opener(ProxyHandler({}))


def request(url, payload=None):
    data = None if payload is None else json.dumps(payload, ensure_ascii=False).encode()
    req = Request(url, data=data, headers={"Content-Type": "application/json"})
    with client.open(req, timeout=180) as response:
        return json.load(response, parse_float=Decimal)


def analyze(api):
    start = perf_counter()
    a = request(api + "/query", {"question": "全渠道按减少金额排前五"})
    b = request(api + "/query", {"question": "只看专业自行车店", "previousId": a["queryId"]})
    if ([r["resellerKey"] for r in a["ranking"]] != [167, 594, 343, 166, 558]
            or [r["resellerKey"] for r in b["ranking"]] != [531, 438, 380, 571, 77]
            or b["filters"] != dict(a["filters"], channel="BIKE")
            or b["ranking"][0]["decline"] != Decimal("8815.2889")):
        raise ValueError("Incorrect analysis, benchmark aborted")
    ms = (perf_counter() - start) * 1000
    return ms, [a["intent"], b["intent"]]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=8082)
    parser.add_argument("--runs", type=int, default=20)
    parser.add_argument("--include-configured-model", action="store_true",
                        help="Allow calls to the configured model. These can incur charges.")
    args = parser.parse_args()
    if args.runs < 1:
        parser.error("runs must be positive")
    api = f"http://127.0.0.1:{args.port}/api"
    ws = request(api + "/workspace")
    if ws["scope"] != "ALL":
        parser.error("Use an isolated ALL workspace")
    if ws["intentMode"] != "offline" and not args.include_configured_model:
        parser.error("Configured remote model disabled by default")
    durations, calls = [], []
    for _ in range(args.runs):
        ms, traces = analyze(api)
        durations.append(ms)
        calls.extend(traces)
    durations.sort()
    p50, p95 = [durations[math.ceil(p * len(durations)) - 1] for p in (.5, .95)]
    print(f"verified_pairs={args.runs} http_calls={len(calls)} p50_ms={p50:.1f} p95_ms={p95:.1f}")
    print("fallback_calls=", sum(item["provider"] == "fallback" for item in calls))
    for key in ["inputTokens", "outputTokens", "estimatedCny"]:
        values = [t[key] for t in calls]
        result = sum(values) / Decimal(args.runs) if None not in values else "unknown"
        print(f"{key}_per_pair={result}")


if __name__ == "__main__":
    main()
