"""Six metrics, two time bases, complete quarters and currencies. Use an isolated DB."""
import argparse
from itertools import product
from time import perf_counter
from gold_sales import METRICS, CURRENCIES, CHANNELS, verify
from pilot_http import Api, query

if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Assertions required")
    parser = argparse.ArgumentParser()
    parser.add_argument("--port",required=True,type=int)
    parser.add_argument("--quick",action="store_true",help="Test the default quarter and currency only")
    args = parser.parse_args()
    api = Api(args.port)
    ws = api("/workspace")
    assert ws["scope"]=="ALL" and ws["intentMode"]=="offline"
    quarters = [(2013,3)] if args.quick else [(2012+i//4,i%4+1) for i in range(7)]
    start = perf_counter()
    for basis in ("YOY","QOQ"):
        count = ranked = empty = 0
        for (year,q),currency,channel,metric in product(quarters,["USD"] if args.quick else CURRENCIES,
                                                       ["ALL",*CHANNELS.values()],METRICS):
            fields = dict(year=year,quarter=q,currency=currency,channel=channel,limit=100,metric=metric,basis=basis)
            result = query(api, **fields)
            assert result["plan"]["metric"]==metric and result["plan"]["basis"]==basis
            ranked += verify(result,**fields)
            count += 1
            empty += int(not result["ranking"])
        print(f"PASS {basis}: {count} combinations, {ranked} ranked rows, {empty} empty lists", flush=True)
    for base in [0,1000,10000,100000]:
        fields = dict(metric="DECLINE_RATE",limit=100,minBase=base)
        verify(query(api,**fields),**fields)
    print(f"PASS base thresholds; elapsed {perf_counter()-start:.2f} s")
