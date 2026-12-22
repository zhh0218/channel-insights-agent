"""Export only the fields needed for the optional DataAgent comparison. No database access."""
import argparse
import csv
import gzip
from pathlib import Path

BASE = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--scope", choices=["BIKE", "VAR", "WAREHOUSE", "ALL"], required=True)
    args = parser.parse_args()
    target = BASE / ".data" / f"channel_sales_{args.scope}.csv"
    target.parent.mkdir(exist_ok=True)
    count = 0
    with gzip.open(BASE / "src/main/resources/sample/sales.tsv.gz", "rt", encoding="utf-8") as source, \
            target.open("w", encoding="utf-8", newline="") as out:
        writer = csv.writer(out, lineterminator="\n")
        writer.writerow(["dealer", "channel", "order_day", "currency", "amount"])
        for row in csv.reader(source, delimiter="\t", quoting=csv.QUOTE_NONE):
            if args.scope == "ALL" or args.scope == row[1]:
                writer.writerow([row[i] for i in (0, 1, 3, 4, 9)])
                count += 1
    print(f"{target.name}: {count} sales lines")


if __name__ == "__main__":
    main()
