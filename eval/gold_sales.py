"""Independent business oracle: original order lines -> integer amounts -> exact rational sort keys."""
from collections import defaultdict
from datetime import date
from decimal import Decimal, ROUND_HALF_UP
from fractions import Fraction
from functools import lru_cache

from sample import CHANNELS, rows

METRICS = ("DECLINE", "GROWTH", "DECLINE_RATE", "GROWTH_RATE", "ORDER_DECLINE", "ORDER_GROWTH")
CURRENCIES = ("USD", "EUR", "CAD", "GBP", "AUD")


def decimal(n, d=1, places=4):
    return (Decimal(n) / Decimal(d)).quantize(Decimal(1).scaleb(-places), ROUND_HALF_UP) if d else None


@lru_cache(maxsize=1)
def index():
    channels = {r[0]: CHANNELS[r[4]] for r in rows("DimReseller")}
    currency = {r[0]: r[1] for r in rows("DimCurrency")}
    data = defaultdict(dict)
    for r in rows("FactResellerSales"):
        day = date(int(r[1][:4]), int(r[1][4:6]), int(r[1][6:]))
        period = day.year * 4 + (day.month - 1) // 3
        rec = data[period, currency[r[7]]].setdefault(int(r[4]), [0, 0, set(), channels[r[4]]])
        rec[0] += int(Decimal(r[19]) * 10000)
        rec[1] += int(r[12])
        rec[2].add(r[9])
    return data


def volume(records):
    amount = sum(r[0] for r in records)
    units = sum(r[1] for r in records)
    orders = sum(len(r[2]) for r in records)
    return dict(orders=orders, units=units, amount=decimal(amount, 10000),
                perOrder=decimal(amount, 10000 * orders), perUnit=decimal(amount, 10000 * units))


def oracle(year=2013, quarter=3, currency="USD", channel="ALL", metric="DECLINE", basis="YOY", limit=5, minBase=0):
    serial = year * 4 + quarter - 1
    prior = index()[serial - (4 if basis == "YOY" else 1), currency]
    now = index()[serial, currency]
    candidates = []
    common = [k for k in prior.keys() & now.keys() if channel == "ALL" or prior[k][3] == channel]
    old = volume([prior[k] for k in common])
    new = volume([now[k] for k in common])
    for k in common:
        a, b = prior[k][0], now[k][0]
        delta = len(prior[k][2]) - len(now[k][2]) if metric.startswith("ORDER_") else a - b
        if "GROWTH" in metric:
            delta = -delta
        if delta <= 0 or a < Decimal(minBase)*10000 or (metric.endswith("RATE") and not a):
            continue
        if metric.endswith("RATE"):
            score = Fraction(100*delta, a)
            expected = decimal(100*delta, a, 8)
        else:
            score = delta
            expected = delta if metric.startswith("ORDER_") else decimal(delta, 10000)
        candidates.append((score,k,decimal(a,10000),decimal(b,10000),expected))
    candidates.sort(key=lambda r: (-r[0], r[1]))
    return old,new,len(candidates),[r[1:] for r in candidates[:limit]]


def verify(result, **params):
    old,new,count,ranking = oracle(**params)
    got = result["attribution"]
    assert (old,new)==(got["previous"],got["current"]), (params,old,new,got)
    change = new["amount"] - old["amount"]
    assert got["amountChange"]==change, params
    if old["units"]:
        effect = decimal((new["units"]-old["units"])*old["amount"],old["units"])
        assert (effect,change-effect)==(got["quantityEffect"],got["unitValueEffect"]), params
    else:
        assert got["quantityEffect"] is None, params
    actual = [(r["resellerKey"],r["previous"],r["current"],r["score"]) for r in result["ranking"]]
    assert actual==ranking and result["eligibleCount"]==count, (params,ranking[:5],actual[:5])
    return len(actual)
