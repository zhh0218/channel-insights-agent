"""Build the public browser exercise from the same source as check.py, using integers."""
import json
from collections import defaultdict
from decimal import Decimal

from sample import BASE, rows as table


def aggregate():
    channels = {r[0]: r[4] for r in table("DimReseller")}
    usd, = [r[0] for r in table("DimCurrency") if r[1] == "USD"]
    sales = defaultdict(lambda: [defaultdict(lambda: [0, 0, 0]), defaultdict(lambda: [0, 0, 0])])
    for row in table("FactResellerSales"):
        date = row[1]
        if row[7] != usd or date[:4] not in {"2012", "2013"} or not "07" <= date[4:6] <= "09":
            continue
        order = sales[row[4]][int(date[:4]) - 2012][row[9]]
        order[0] += int(Decimal(row[19]) * 10000)
        order[1] += 1
        order[2] += int(row[12])
    return [
        {"id": int(k), "channel": channels[k], "periods": periods}
        for k, periods in sorted(sales.items(), key=lambda item: int(item[0]))
    ]


if __name__ == "__main__":
    records = aggregate()
    data = json.dumps(records, ensure_ascii=False, separators=(",", ":"))
    (BASE / "showcase" / "sales.js").write_text(f"const sample = {data};\n", encoding="utf-8")
    print(f"Exported {len(records)} reseller summaries. Amounts are USD x 10000.")
