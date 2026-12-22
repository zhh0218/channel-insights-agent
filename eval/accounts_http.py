"""Exercise real sessions, two organizations and durable per-account objects on a disposable DB."""
import argparse
import json
from pathlib import Path
import secrets
import subprocess
import tempfile
from accounts import entry
from acceptance_http import ROOT, start
from pilot_http import Api, query


def evaluate(tmp, port, browser):
    config = tmp / "pilot.json"
    users = [("east","manager","MANAGER","ALL"), ("east","sales","SALES","BIKE"),
             ("west","sales","SALES","BIKE"), ("east","colleague","SALES","BIKE"),
             ("east","reviewer","ANALYST","VAR"), ("west","owner","MANAGER","ALL")]
    keys = [secrets.token_hex(16) for _ in users]

    def configure():
        config.write_text(json.dumps([entry(*u,p) for u,p in zip(users,keys)]), encoding="utf-8")

    def login(i):
        api = Api(port)
        org, username, role, scope = users[i]
        assert api("/login", dict(org=org,username=username,password=keys[i])) == dict(
            org=org,username=username,role=role,scope=scope,authenticated=True)
        return api

    configure()
    with start(tmp, config, port):
        if browser:
            subprocess.run(["node","eval/account-ui.cjs",str(port)],cwd=ROOT,check=True,
                text=True,input=json.dumps([dict(org=org,username=user,password=key)
                    for (org,user,_,_),key in zip(users,keys) if user in ("owner","reviewer")]))
        public=Api(port)
        public("/workspace",status=401)
        public("/query",{},401)
        public("/login",dict(org="east",username="sales",password=keys[2]),401)
        manager,sales,west,colleague,reader,owner = map(login,range(6))
        assert sales("/workspace")["channels"] == ["BIKE"]
        sales("/query",dict(channel="VAR"),403)
        sales("/query",dict(question="增值经销商减少金额最高的前五"),403)
        ambiguous=query(sales,"老客户表现如何")
        assert ambiguous["status"]=="CLARIFY" and ambiguous["filters"]["channel"]=="BIKE"
        a=query(sales,"全渠道下降金额前五",ambiguous)
        assert a["filters"]["channel"]=="BIKE" and all(r["channel"]=="BIKE" for r in a["ranking"])
        b=query(sales,"第二名为什么不买了",a)
        c=query(sales,"就给这家安排回访",b)
        qid=c["queryId"]
        key=a["ranking"][1]["resellerKey"]
        other=a["ranking"][0]["resellerKey"]
        assert c["focusKey"]==key and c["status"]=="DRAFT" and c["focus"]["listId"]==a["queryId"]
        path="/queries/"+qid
        sales(path+f"/evidence/{other}",status=409)
        sales("/drafts",dict(queryId=qid,resellerKey=other),409)
        evidence=sales(path+f"/evidence/{key}")
        draft=dict(queryId=qid,resellerKey=key)
        d=sales("/drafts",draft)
        assert d["binding"]["rank"]==2 and sorted(d["binding"]["orders"])==sorted(set(
            r["orderId"] for r in evidence["lines"]))
        url="/drafts/"+d["id"]
        body=dict(version=d["version"],owner="销售组",dueDate=sales("/workspace")["today"],note="核对补货")
        d=sales(url,body,method="PUT")
        confirm=dict(version=d["version"],confirmed=True)
        print("PASS account scope, pronoun, exact snapshot/row/transaction binding")

        for outsider in (west, colleague, manager):
            space=outsider("/workspace")
            assert all(not space[k] for k in ("history","drafts","tasks"))
            outsider(path,status=404)
            outsider(path+f"/evidence/{key}",status=404)
            outsider(path+"/replay",{},404)
            outsider("/query",dict(previousId=qid),404)
            outsider("/drafts",draft,404)
            outsider(url,body,status=404,method="PUT")
            outsider(url+"/cancel",dict(version=d["version"]),404)
            outsider(url+"/confirm",confirm,404)
        assert reader("/workspace")["actor"]["role"]=="ANALYST"
        r=query(reader,"全渠道销售额减少最多的两家")
        assert r["filters"]["channel"]=="VAR"
        rid=r["queryId"]
        rk=r["ranking"][0]["resellerKey"]
        assert reader(f"/queries/{rid}/evidence/{rk}")["verified"]
        reader("/drafts",dict(queryId=rid,resellerKey=rk),403)
        reader(url,body,status=403,method="PUT")
        reader(url+"/confirm",confirm,403)
        reader(url+"/cancel",dict(version=d["version"]),403)
        sales(path+"/verify",dict(confirmed=True),403)
        reader("/audit",status=403)
        sales("/audit",status=403)
        task=sales(url+"/confirm",confirm)
        assert task["binding"]==d["binding"] and task["resellerKey"]==key
        assert not any(a("/workspace")["tasks"] for a in (west,colleague,manager,reader))
        sales("/logout",{})
        sales(path,status=401)
        print("PASS same name across orgs, peers, manager, analyst, unauthorized writes and logout")
        eastlog=manager("/audit")
        westlog=owner("/audit")
        assert all(e["USERNAME"] not in ("manager","colleague","reviewer") for e in westlog)
        assert all(e["USERNAME"]!="owner" for e in eastlog)
        assert any(e["OPERATION"]=="confirm" and e["HTTP_STATUS"]==200 for e in eastlog)
        assert not any(e["OPERATION"]=="confirm" and e["HTTP_STATUS"]==200 for e in westlog)
        assert any(e["HTTP_STATUS"]==403 for e in eastlog)
        assert "核对补货" not in str(eastlog) and not any(k in str(eastlog) for k in keys)
        print("PASS manager audit metadata and org isolation")
    users[1]=("east","sales","ANALYST","BIKE")
    users[3]=("east","colleague","SALES","WAREHOUSE")
    configure()
    # Keep the same files and choose a fresh port while Linux is closing the previous listener.
    with start(tmp, config) as restarted:
        port = int(restarted.rsplit(":", 1)[1])
        manager=login(0)
        former=login(1)
        assert former(path)["focusKey"]==key
        assert not former("/workspace")["tasks"] and not former("/workspace")["drafts"]
        former(url+"/confirm",confirm,403)
        assert any(e["OPERATION"]=="confirm" and e["HTTP_STATUS"]==200 for e in manager("/audit"))
        assert login(3)("/workspace")["channels"]==["WAREHOUSE"]
        print("PASS restart, durable history/audit and role change")


if __name__=="__main__":
    if not __debug__: raise RuntimeError("Assertions required")
    parser=argparse.ArgumentParser()
    parser.add_argument("--port",type=int,default=18213)
    parser.add_argument("--browser",action="store_true",help="Also test login, analyst and audit screens in Chromium")
    args=parser.parse_args()
    (ROOT/".state").mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=ROOT/".state") as tmp:
        evaluate(Path(tmp),args.port,args.browser)
