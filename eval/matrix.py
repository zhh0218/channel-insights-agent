# /// script
# requires-python = ">=3.12,<3.13"
# dependencies = ["duckdb==1.4.4"]
# ///
"""Compare every selectable filter combination to DuckDB on the original three tables."""
import argparse
from decimal import Decimal, ROUND_HALF_UP
from itertools import product
import json
from urllib.request import ProxyHandler, Request, build_opener

import duckdb
from check import check, load_views
from sample import CHANNELS

# Aggregate both years by calendar quarter. The source is independent of Java's TSV and H2 view.
QUERY = """
WITH selected AS (
    SELECT f.ResellerKey AS dealer, r.BusinessType AS business,
           f.OrderDateKey // 10000 AS yr, f.SalesAmount AS amount
    FROM dbo.FactResellerSales f
    JOIN dbo.DimReseller r USING (ResellerKey)
    JOIN dbo.DimCurrency c USING (CurrencyKey)
    WHERE CurrencyAlternateKey = $currency
      AND (OrderDateKey // 100 % 100 - 1) // 3 + 1 = $q
      AND OrderDateKey // 10000 IN ($y - 1, $y)
), dealers AS (
    SELECT dealer, business, count(*) AS n,
           sum(amount) FILTER (yr = $y - 1) AS prior_sales,
           sum(amount) FILTER (yr = $y) AS current_sales
    FROM selected GROUP BY dealer, business
)
SELECT dealer, business, n, prior_sales, current_sales,
       prior_sales - current_sales AS decline
FROM dealers ORDER BY decline DESC NULLS LAST, dealer
"""


def yoy(a, b):
    return ((b - a) * 100 / Decimal(a)).quantize(Decimal("0.01"), ROUND_HALF_UP) if a else None


def compare(label, dealers, result):
    common = [d for d in dealers if d[5] is not None]
    declining = [d for d in common if d[5] > 0]
    prior = sum(d[3] or 0 for d in dealers)
    current = sum(d[4] or 0 for d in dealers)
    old = sum(d[3] for d in common)
    new = sum(d[4] for d in common)
    fields = dict(lines=sum(d[2] for d in dealers), previousCount=sum(d[3] is not None for d in dealers),
                  currentCount=sum(d[4] is not None for d in dealers), commonCount=len(common),
                  previous=prior, current=current, yoy=yoy(prior, current), commonPrevious=old,
                  commonCurrent=new, commonYoy=yoy(old, new), priorOnly=prior-old,
                  currentOnly=current-new, commonChange=new-old, change=current-prior,
                  declining=len(declining))
    check(fields == result["summary"], f"{label}: expected {fields}, got {result['summary']}")
    check(result["status"] == ("QUERY" if dealers else "EMPTY"), f"{label}: unexpected status")
    expected = [(d[0], CHANNELS[d[1]], d[3], d[4], d[5]) for d in declining[:100]]
    actual = [(d["resellerKey"], d["channel"], d["previous"], d["current"], d["decline"])
              for d in result["ranking"]]
    check(expected == actual, f"{label}: incorrect top 100, channel or amounts")
    return len(expected)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", required=True, type=int, help="Disposable all-channel offline instance")
    args = parser.parse_args()
    api = f"http://127.0.0.1:{args.port}/api"
    client = build_opener(ProxyHandler({}))
    with client.open(api + "/workspace", timeout=10) as response:
        state = json.load(response)
    check(state["scope"] == "ALL" and state["intentMode"] == "offline", "Use an offline ALL workspace")
    combos = ranked = empty = 0
    with duckdb.connect(":memory:") as db:
        load_views(db)
        for year, q, currency in product([2012, 2013], range(1, 5), ["USD", "CAD", "AUD", "GBP", "EUR"]):
            if (year, q) == (2013, 4):
                continue
            rows = db.execute(QUERY, {"currency": currency, "q": q, "y": year}).fetchall()
            for channel in ["ALL", *CHANNELS.values()]:
                payload = dict(year=year, quarter=q, currency=currency, channel=channel, limit=100)
                request = Request(api+"/query", data=json.dumps(payload).encode(),
                                  headers={"Content-Type": "application/json"})
                with client.open(request, timeout=20) as response:
                    result = json.load(response, parse_float=Decimal)
                visible = [r for r in rows if channel == "ALL" or CHANNELS[r[1]] == channel]
                ranked += compare(payload, visible, result)
                empty += int(not visible)
                combos += 1
    print(f"OK  {combos} combinations | 15 fields each | {ranked} ranked rows | {empty} empty")


if __name__ == "__main__":
    main()
