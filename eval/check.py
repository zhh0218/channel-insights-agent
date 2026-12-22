# /// script
# requires-python = ">=3.12,<3.13"
# dependencies = ["duckdb==1.4.4"]
# ///
"""Recompute the sales totals and ranking on the pinned sample, without an LLM."""
import csv
from decimal import Decimal
from pathlib import Path
import gzip
import sys
from sample import BASE, source_path, project, SNAPSHOT

import duckdb

# Physical column positions in the upstream pipe-delimited export, with no header row.
COLUMNS = {
    "DimCurrency": "column0::INT CurrencyKey, column1 CurrencyAlternateKey",
    "DimReseller": "column00::INT ResellerKey, column04 BusinessType",
    "FactResellerSales": (
        "column01::INT OrderDateKey, column04::INT ResellerKey, "
        "column07::INT CurrencyKey, column19::DECIMAL(20,4) SalesAmount"
    ),
}


def load_views(db):
    db.execute("CREATE SCHEMA dbo")
    for table, columns in COLUMNS.items():
        file = source_path(table)
        data = db.read_csv(str(file), delimiter="|", header=False, all_varchar=True, quotechar="")
        data.project(columns).create_view(f"raw_{table}")
        db.execute(f"CREATE VIEW dbo.{table} AS SELECT * FROM raw_{table}")


def check(condition, message):
    if not condition:
        raise ValueError(message)


def main():
    check(gzip.decompress(SNAPSHOT.read_bytes()) == project(), "Runtime TSV differs from upstream")
    with duckdb.connect(":memory:") as db:
        load_views(db)
        def query(file):
            return db.execute((BASE / "sql" / file).read_text(encoding="utf-8")).fetchall()

        results = query("sales_yoy.sql")
        declines = query("declines.sql")

    with (BASE / "eval/expected.csv").open(encoding="utf-8-sig", newline="") as source:
        reader = csv.reader(source)
        next(reader)
        reference = [(row[0], *map(Decimal, row[1:])) for row in reader]
    check(results == reference, "Totals differ from the checked CSV")
    for row in results:
        check(row[12] - row[11] + row[13] == row[14], f"Unbalanced sales change for {row[0]}")
    overall = results[0]
    print(f"OK  USD, Q3 2013 vs Q3 2012 | {overall[1]} rows | total {overall[7]:+.2f}% | "
          f"same {overall[4]} resellers {overall[10]:+.2f}%")
    top = [r[1] for r in declines[:5]]
    check(len(declines) == 96 and top == [167, 594, 343, 166, 558], "Unexpected ranking")
    print(f"OK  {len(declines)} declining | top 5 {top} | largest decline USD {declines[0][2]:,.2f}")
    channel = "Specialty Bike Shop"
    subtotal, = [r for r in results if r[0] == channel]
    shops = [r for r in declines if r[0] == channel]
    check(len(shops) == 26 and shops[0][1] == 531 and round(shops[0][2], 2) == Decimal("8815.29"),
          "Follow-up ranking mismatch")
    print(f"OK  {channel} | same {subtotal[4]} resellers {subtotal[10]:+.2f}% | "
          f"{len(shops)} declining | #{shops[0][1]} down USD {shops[0][2]:,.2f}")
    path = BASE / "eval/declines.csv"
    if "--refresh-ranking" in sys.argv:
        with path.open("w", encoding="utf-8", newline="") as f:
            writer = csv.writer(f, lineterminator="\n")
            writer.writerow(["channel", "reseller_key", "decline", "previous", "current"])
            writer.writerows(declines)
    with path.open(encoding="utf-8") as f:
        ranking = [(r[0], int(r[1]), *map(Decimal, r[2:])) for r in list(csv.reader(f))[1:]]
    check(declines == ranking, "Full decline list or amounts differ from DuckDB")
    print("OK  runtime TSV + complete ranked list and amounts. No model call or CRM action.")


if __name__ == "__main__":
    main()
