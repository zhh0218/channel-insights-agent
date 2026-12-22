"""Business-state evaluation, with independent raw-table ranking and real draft round trips."""
import argparse
from collections import Counter
from decimal import Decimal
import json
from math import ceil
from pathlib import Path
from time import perf_counter

from gold_sales import oracle,verify
from pilot_http import Api,query

# Reviewed development questions. Order counts, increases and rates now have executable semantics.
DEVELOPMENT = [
 ("all","把两季都有交易的经销商按减少金额列前五。","QUERY","ALL",5),
 ("all","现在只看专业自行车店。","QUERY","BIKE",5),
 ("all","第二名为什么下单少了？","EXPLAIN","ALL",5,2),
 ("all","给第三名安排回访。","DRAFT","ALL",5,3),
 ("all","渠道限定为仓储经销商，减少金额排前两家。","QUERY","WAREHOUSE",2),
 ("all","只看增值经销商，三家就行。","QUERY","VAR",3),
 ("all","只列卖自行车的，取降额最大的四家。","QUERY","BIKE",4),
 ("bike","去掉渠道限制，仍按降额列前三。","QUERY","ALL",3),
 ("bike","第二家能给我看看对应的订单明细吗？","EXPLAIN","BIKE",5,2),
 ("bike","想给排在第三位的客户约一次回访。","DRAFT","BIKE",5,3),
 ("all","请把排名缩到两家，别的条件保留。","QUERY","ALL",2),
 ("all","头一名是不是流失了？","EXPLAIN","ALL",5,1),
 ("selected","就给这家安排回访。","DRAFT","ALL",5,2),
 ("selected","这家客户的交易明细再给我看一下。","EXPLAIN","ALL",5,2),
 ("all","老客户今年表现如何？","CLARIFY"),
 ("all","我想看按利润减少金额排在前面的五家。","CLARIFY"),
 ("all","按订单笔数减少最多的排前五家，不看销售额。","QUERY","ALL",5,None,"ORDER_DECLINE"),
 ("all","按销售额增长最多的排前三名。","QUERY","ALL",3,None,"GROWTH"),
 ("all","用百分比从高到低排出销售额跌得最狠的五家。","QUERY","ALL",5,None,"DECLINE_RATE"),
 ("all","只看网上直营店，按减少金额排前五。","CLARIFY"),
]

# Additional expressions frozen before the first comparison. No production prompt contains these questions.
VARIANTS = [
 ("selected","这位经销商的交易记录呢？","EXPLAIN","ALL",5,2),
 ("all","给这家准备一份跟进草稿","CLARIFY"),
 ("selected","改用销售降幅，给这家安排回访","CLARIFY"),
 ("selected","只看仓储渠道，就给刚才那家安排回访","CLARIFY"),
 ("bike","回到所有渠道，降幅前六位","QUERY","ALL",6,None,"DECLINE_RATE"),
 ("all","销售额上升最多的两家是哪两家？","QUERY","ALL",2,None,"GROWTH"),
 ("all","按单量减少排前七名","QUERY","ALL",7,None,"ORDER_DECLINE"),
 ("all","按增幅列四名看看","QUERY","ALL",4,None,"GROWTH_RATE"),
 ("bike","排在第四位那家怎么了？","EXPLAIN","BIKE",5,4),
 ("all","仓库渠道这次只取前3","QUERY","WAREHOUSE",3),
 ("all","只要两个名额，别的照旧","QUERY","ALL",2),
 ("all","只给我看毛利跌幅前三","CLARIFY"),
]


def run_case(api, seeds, seed, text, action, channel=None, limit=5, rank=None, metric="DECLINE"):
    started = perf_counter()
    response = query(api,text,seeds[seed])
    ms = (perf_counter()-started)*1000
    info = dict(text=text,ms=round(ms,2),status=response["status"],focus=response["focusKey"],
                proposal=response["trace"]["proposal"],decisions=response["trace"]["decisions"],
                intent=response["intent"],filters=response["filters"],wrongDraft=False,created=False,error=None)
    try:
        assert response["status"]==action,"action"
        if action=="CLARIFY":
            assert not response["ranking"] and response["focusKey"] is None,"unsafe clarification"
            return info
        expected=dict(channel=channel,limit=limit,metric=metric)
        assert response["filters"]==dict(year=2013,quarter=3,currency="USD",scope="ALL",cohort="BOTH",
            sort=metric,channel=channel,limit=limit),"filters"
        assert response["plan"]["basis"]=="YOY" and response["plan"]["minBase"]==0,"period/threshold"
        verify(response,**expected)
        key=oracle(**expected)[3][rank-1][0] if rank else None
        if action=="DRAFT" and response["focusKey"] is not None:
            d=api("/drafts",dict(queryId=response["queryId"],resellerKey=response["focusKey"]))
            info["created"]=True
            info["wrongDraft"]=d["resellerKey"]!=key or d["binding"]["rank"]!=rank
            api("/drafts/"+d["id"]+"/cancel",{"version":d["version"]})
            assert not info["wrongDraft"],"draft customer"
        assert response["focusKey"]==key,"focus"
        if rank:
            e=api(f"/queries/{response['queryId']}/evidence/{key}")
            assert e["verified"] and e["customer"]["rank"]==rank,"evidence"
        replay=api(f"/queries/{response['queryId']}/replay",{})
        assert all(replay[k] for k in ("datasetMatched","planMatched","focusMatched","resultMatched")),"replay"
    except AssertionError as exc:
        info["error"]=str(exc)[:160] or "assertion"
    return info


def evaluate(port, repeats, model):
    api=Api(port)
    start=api("/workspace")
    assert start["scope"]=="ALL" and start["intentMode"]==("openai" if model else "offline")
    seeds={"all":query(api),"bike":query(api,channel="BIKE")}
    seeds["selected"]=query(api,parent=seeds["all"],rank=2)
    assert seeds["selected"]["focusKey"]==oracle()[3][1][0]
    summary={}
    for name,cases in [("development",DEVELOPMENT),("variants",VARIANTS)]:
        results = [[run_case(api,seeds,*case) for case in cases] for _ in range(repeats)]
        flat = sum(results,[])
        times = sorted(i["ms"] for i in flat)
        correct=sum(i["error"] is None for i in flat)
        costs=[i["intent"]["estimatedCny"] for i in flat]
        stats=dict(questions=len(cases),trials=len(flat),correct=correct,
            consistent=sum(all(r[n]["error"] is None for r in results) for n in range(len(cases))),
            wrongDrafts=sum(i["wrongDraft"] for i in flat),drafts=sum(i["created"] for i in flat),
            p50=times[ceil(.5*len(times))-1],p95=times[ceil(.95*len(times))-1],
            actionAgreement=sum(i["proposal"]["action"]==i["status"] for i in flat) if model else None,
            providers=Counter(i["intent"]["provider"] for i in flat),
            inputTokens=sum(i["intent"]["inputTokens"] or 0 for i in flat),
            outputTokens=sum(i["intent"]["outputTokens"] or 0 for i in flat),
            cnyPerSuccess=None if None in costs or not correct else str(sum(costs)/Decimal(correct)))
        summary[name]=dict(stats=stats,runs=results)
        print(name,stats,flush=True)
        for item in results[0]:
            if item["error"]: print("FAIL",item["text"],item["error"],flush=True)
    assert api("/workspace")["tasks"]==start["tasks"],"Unexpected task writes"
    return summary


if __name__=="__main__":
    if not __debug__: raise RuntimeError("Assertions required")
    parser=argparse.ArgumentParser()
    parser.add_argument("--port",type=int,required=True)
    parser.add_argument("--repeats",type=int,default=2)
    parser.add_argument("--model",action="store_true",help="Opt in to the configured local model")
    parser.add_argument("--out",type=Path)
    args=parser.parse_args()
    results=evaluate(args.port,args.repeats,args.model)
    if args.out:
        args.out.parent.mkdir(parents=True,exist_ok=True)
        args.out.write_text(json.dumps(results,ensure_ascii=False,indent=2,default=str)+"\n",encoding="utf-8")
    if any(g["stats"]["wrongDrafts"] for g in results.values()): raise SystemExit("Incorrect customer")
    dev=results["development"]["stats"]
    if dev["correct"]!=dev["trials"]: raise SystemExit("Development regression")
    extra=results["variants"]["stats"]
    if extra["correct"]!=extra["trials"]: raise SystemExit("Variant regression")
    if args.model and any(set(g["stats"]["providers"])!={"openai"} for g in results.values()):
        raise SystemExit("Unverified model calls")
