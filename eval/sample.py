"""Build the minimal runtime dataset from Microsoft's pinned AdventureWorksDW files.
Pure Python standard library. Never copies phone, address, bank or employee fields.
"""
import csv
import gzip
import hashlib
from pathlib import Path
from urllib.request import urlopen

BASE = Path(__file__).resolve().parents[1]
SOURCE = ("https://raw.githubusercontent.com/microsoft/sql-server-samples/"
          "b47eadc85277f72843647223cde53aa1b85ffcb8/"
          "samples/databases/adventure-works/data-warehouse-install-script")
SHA256 = {
    "DimCurrency": "9ff911e2d0447204806722e736d74e9686faad7c68b9fe896446ed83264239f6",
    "DimReseller": "676cb16ab4c6855da557f776ff82b0dbac19fe634b7914663c1146b53a58145a",
    "FactResellerSales": "d682b163017d95a7c3a7e026ecfd909a09f21b4c43750a844a5ce3dea4d1e274",
}
CHANNELS = {"Specialty Bike Shop": "BIKE", "Warehouse": "WAREHOUSE", "Value Added Reseller": "VAR"}
SNAPSHOT = BASE / "src/main/resources/sample/sales.tsv.gz"


def source_path(table):
    path = BASE / ".data" / f"{table}.csv"
    if path.exists():
        raw = path.read_bytes()
    else:
        with urlopen(f"{SOURCE}/{path.name}", timeout=90) as source:
            raw = source.read()
    if hashlib.sha256(raw).hexdigest() != SHA256[table]:
        raise ValueError(f"Upstream hash mismatch: {table}")
    if not path.exists():
        path.parent.mkdir(exist_ok=True)
        path.write_bytes(raw)
    return path


def rows(table):
    with source_path(table).open(encoding="utf-8-sig", newline="") as file:
        yield from csv.reader(file, delimiter="|", quoting=csv.QUOTE_NONE)


def project():
    currencies = {v[0]: v[1] for v in rows("DimCurrency")}
    dealers = {v[0]: (CHANNELS[v[4]], v[5]) for v in rows("DimReseller")}
    lines = []
    for row in rows("FactResellerSales"):
        # key, channel, name, order date, currency, order number, line, product key, units, sales
        fields = [row[4], *dealers[row[4]], row[1], currencies[row[7]], row[9], row[10],
                  row[0], row[12], row[19]]
        if any(set("\t\r\n") & set(field) for field in fields):
            raise ValueError("Unsupported TSV field")
        lines.append("\t".join(fields) + "\n")
    return "".join(lines).encode("utf-8")


if __name__ == "__main__":
    raw = project()
    SNAPSHOT.parent.mkdir(parents=True, exist_ok=True)
    SNAPSHOT.write_bytes(gzip.compress(raw, mtime=0))
    print(SNAPSHOT.name, len(raw.splitlines()), "rows. TSV SHA256:", hashlib.sha256(raw).hexdigest())
