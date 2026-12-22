"""Run the current JAR against the saved first proposal for each local Qwen question. No real inference."""
import argparse
from collections import Counter
from http.server import BaseHTTPRequestHandler, HTTPServer
import json
import tempfile
import threading
from unicodedata import normalize
from acceptance_http import ROOT, start
from dialogue import evaluate


def replay(port, fixture_port):
    recorded = json.loads((ROOT/"docs/local-runs.json").read_text(encoding="utf-8"))["qwen3-1.7b-q8_0"]
    proposals = {r["text"]:r["firstProposal"] for group in recorded.values() for r in group["cases"]}
    # Planner normalizes full-width punctuation before sending the original text.
    prompts = {normalize("NFKC",q).strip():p for q,p in proposals.items()}
    assert len(prompts)==len(proposals)
    calls = Counter()

    class Fixture(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            payload = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            question = payload["messages"][-1]["content"]
            if (self.path != "/v1/chat/completions" or payload["model"] != "recorded-proposals"
                    or self.headers.get("Authorization") or question not in prompts):
                self.send_error(400)
                return
            calls[question] += 1
            proposal = json.dumps(prompts[question])
            body = json.dumps({"choices":[{"message":{"content":proposal}}]}).encode()
            self.send_response(200)
            self.send_header("Content-Type","application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    (ROOT/".state").mkdir(exist_ok=True)
    print("Replay only: provider is an HTTP fixture. No model, billing or inference latency measurement.")
    with HTTPServer(("127.0.0.1",fixture_port),Fixture) as server:
        thread=threading.Thread(target=server.serve_forever,daemon=True)
        thread.start()
        try:
            with tempfile.TemporaryDirectory(dir=ROOT/".state") as tmp:
                with start(tmp,test_port=port,fixture_port=server.server_port):
                    groups=evaluate(port,1,True)
            for group in groups.values():
                for case in group["runs"][0]:
                    assert case["intent"]["model"]=="recorded-proposals" and case["intent"]["provider"]=="openai"
                    assert case["proposal"]==proposals[case["text"]] and case["error"] is None,case["text"]
            assert calls==Counter(prompts.keys()), "Missing or repeated requests, e.g. during query replay"
            print(f"PASS {len(calls)} frozen proposals against current code, no repeat model calls on replay")
        finally:
            server.shutdown()
            thread.join()


if __name__=="__main__":
    if not __debug__: raise RuntimeError("Assertions required")
    parser=argparse.ArgumentParser()
    parser.add_argument("--port",type=int,default=18212)
    parser.add_argument("--fixture-port",type=int,default=18215)
    args=parser.parse_args()
    replay(args.port,args.fixture_port)
