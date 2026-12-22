"""Independent black-box check. Starts a private process with a disposable DB."""
import json
import os
import socket
import subprocess
import csv
from datetime import date, timedelta
from decimal import Decimal
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import ProxyHandler, Request, build_opener

ROOT = Path(__file__).resolve().parents[1]


def request(url, data=None, expected=200, method=None):
    body = json.dumps(data, ensure_ascii=False).encode() if data is not None else None
    q = Request(url, data=body, method=method, headers={"Content-Type": "application/json"})
    try:
        response = build_opener(ProxyHandler({})).open(q, timeout=45)
    except HTTPError as error:
        response = error
    with response:
        raw = response.read()
        if response.code != expected:
            raise AssertionError(f"{q.get_method()} {q.selector}: {response.code}, expected {expected}: {raw[:300]}")
        return json.loads(raw, parse_float=Decimal)


@contextmanager
def start(directory, accounts_file="", test_port=0, fixture_port=None):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", test_port or int(os.environ.get("TEST_PORT", "0"))))
        port = str(sock.getsockname()[1])
    env = os.environ.copy()
    env.update(PORT=port, STATE_DIR=str(directory), BIND_ADDRESS="127.0.0.1",
               CHANNEL_SCOPE="ALL", INTENT_MODE="offline", DATAAGENT_URL="",
               CHANNEL_ACCOUNTS_FILE=str(accounts_file), COOKIE_SECURE="false", SPRING_PROFILES_ACTIVE="")
    if fixture_port:
        env.update(INTENT_MODE="openai", OPENAI_BASE_URL=f"http://127.0.0.1:{int(fixture_port)}/v1",
                   OPENAI_MODEL="recorded-proposals", OPENAI_API_KEY="", MODEL_JSON_SCHEMA="true")
    jar = ROOT / "target/channel-insights-agent.jar"
    if not jar.exists():
        raise RuntimeError("Package the application first with mvn clean verify")
    cmd = [os.getenv("JAVA_COMMAND", "java"), "-jar", str(jar)]
    with (Path(directory) / "server.log").open("w") as log:
        proc = subprocess.Popen(cmd, cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT)
    url = "http://127.0.0.1:" + port
    try:
        for _ in range(300):
            if proc.poll() is not None:
                raise RuntimeError((Path(directory) / "server.log").read_text(errors="replace")[-2000:])
            try:
                request(url + "/api/health")
                break
            except URLError:
                time.sleep(0.15)
        else:
            raise TimeoutError("Server did not start")
        yield url
    finally:
        if proc.poll() is None:
            proc.terminate()
            proc.wait(timeout=30)


def check_ranking(query):
    """Cross-check with separately compiled order totals from the raw CSVs."""
    js = (ROOT / "showcase/sales.js").read_text(encoding="utf-8")
    rows = json.loads(js.split("=", 1)[1].strip().rstrip(";"))
    dimensions = {"ALL": "ALL", "BIKE": "Specialty Bike Shop",
                  "VAR": "Value Added Reseller", "WAREHOUSE": "Warehouse"}
    with (ROOT / "eval/expected.csv").open(encoding="utf-8-sig", newline="") as f:
        reader = csv.reader(f)
        next(reader)
        reference = {r[0]: list(map(Decimal, r[1:])) for r in reader}
    for key, label in dimensions.items():
        data = query(dict(channel=key, limit=100))
        report = data["summary"]
        fields = ("lines previousCount currentCount commonCount previous current yoy "
                  "commonPrevious commonCurrent commonYoy priorOnly currentOnly commonChange change")
        assert [report[k] for k in fields.split()] == reference[label], label
        expected = []
        for r in rows:
            if key != "ALL" and r["channel"] != label:
                continue
            if all(r["periods"]):
                a, b = (sum(order[0] for order in p.values()) for p in r["periods"])
                if a > b:
                    expected.append((r["id"], Decimal(a - b) / 10000))
        actual = [(r["resellerKey"], r["decline"]) for r in data["ranking"]]
        assert actual == sorted(expected, key=lambda entry: (-entry[1], entry[0]))
        assert len(actual) == report["declining"]
        print(f"PASS  {key} 14 summary fields and all {len(actual)} declining dealers")


def run():
    (ROOT / ".state").mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=ROOT / ".state") as tmp:
        with start(tmp) as base:
            api = base + "/api"
            def query(data):
                return request(api + "/query", data)

            def tasks():
                return request(api + "/workspace")["tasks"]

            assert query(dict(question="老客户怎么样"))["status"] == "CLARIFY"
            a = query(dict(question="全渠道按减少金额排前五"))
            b = query(dict(question="只看专业自行车店", previousId=a["queryId"]))
            assert [r["resellerKey"] for r in a["ranking"]] == [167, 594, 343, 166, 558]
            assert b["ranking"][0]["resellerKey"] == 531
            assert b["filters"] == dict(a["filters"], channel="BIKE")
            evidence = request(api + "/queries/" + b["queryId"] + "/evidence/531")
            assert evidence["verified"] and len(evidence["lines"]) == 13
            assert {r["orderId"] for r in evidence["lines"]} == {"SO49122", "SO63130"}
            c = query(dict(question="第一名为什么不买了？", previousId=b["queryId"]))
            assert c["focusKey"] == 531 and "不能证明" in c["answer"]
            print("PASS  clarify, top 5, 167 -> 531, 2 orders / 13 lines, evidence")
            check_ranking(query)
            d = request(api + "/drafts", dict(queryId=b["queryId"], resellerKey=531))
            path = api + "/drafts/" + d["id"]
            edit = dict(version=d["version"], owner="销售一组",
                        dueDate=str(date.today() + timedelta(days=3)), note="核对库存和下一次补货时间")
            changed = request(path, edit, method="PUT")
            request(path + "/confirm", dict(version=d["version"], confirmed=True), 409)
            assert not tasks()
            approval = dict(version=changed["version"], confirmed=True)
            with ThreadPoolExecutor(12) as pool:
                replies = list(pool.map(lambda _: request(path + "/confirm", approval), range(12)))
            assert all(r == replies[0] for r in replies)
            assert len(tasks()) == 1 and tasks()[0]["resellerKey"] == 531
            saved = tasks()[0]
            time.sleep(1)  # allow the embedded database to flush committed changes
        with start(tmp) as base:
            assert request(base + "/api/workspace")["tasks"] == [saved]
        print("PASS  stale blocked, 12 concurrent confirmations, 1 CRM task, restart preserved")


if __name__ == "__main__":
    if not __debug__:
        raise SystemExit("Run without -O to enable assertions")
    run()
