"""Operate one loopback-bound pilot on an existing Linux VM. No cloud or registry credentials."""
import argparse
from contextlib import contextmanager
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import time
from urllib.parse import urlsplit
from urllib.error import HTTPError, URLError
from urllib.request import ProxyHandler, build_opener

COMPOSE = Path(__file__).with_name("pilot.compose.yaml").resolve()


def settings(root, release, image):
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,47}", release):
        raise ValueError("Choose a short alphanumeric release label")
    if not re.fullmatch(r"[a-zA-Z0-9.:/_-]+@sha256:[a-f0-9]{64}", image):
        raise ValueError("PILOT_IMAGE requires registry/repository@sha256:<64 hex digits>")
    port = int(os.getenv("PILOT_PORT", "18082"))
    if not 1024 <= port <= 65535:
        raise ValueError("PILOT_PORT out of range")
    mode=os.getenv("PILOT_INTENT_MODE","offline")
    endpoint=os.getenv("PILOT_MODEL_URL","http://host.docker.internal:18183/v1")
    url=urlsplit(endpoint)
    if mode not in {"offline","openai"} or url.username is not None or url.query or url.fragment or not url.hostname:
        raise ValueError("Check PILOT_INTENT_MODE and provide a URL without credentials")
    if not (url.scheme=="https" or (url.scheme=="http" and url.hostname=="host.docker.internal")):
        raise ValueError("Use HTTPS or a Docker host-gateway model")
    secrets=mode=="openai" and url.scheme=="https"
    return dict(PILOT_INTENT_MODE=mode, PILOT_MODEL_URL=endpoint,
                PILOT_MODEL=os.getenv("PILOT_MODEL","local-qwen"),
                PILOT_MODEL_CONFIG=str(root/("model" if secrets else "empty")), PILOT_TLS=os.getenv("PILOT_TLS","false"),
                PILOT_JSON_SCHEMA=os.getenv("PILOT_JSON_SCHEMA","false"),
                PILOT_TIMEOUT=os.getenv("PILOT_TIMEOUT","90"),
                PILOT_INPUT_PRICE=os.getenv("PILOT_INPUT_PRICE",""),
                PILOT_OUTPUT_PRICE=os.getenv("PILOT_OUTPUT_PRICE",""),
                PILOT_IMAGE=image, PILOT_PORT=str(port),
                PILOT_STATE=str(root/release/"state"), PILOT_ACCOUNTS=str(root/"accounts.json"))


def compose(cfg, *args):
    subprocess.run(["docker","compose","--project-name","channel-pilot","--file",str(COMPOSE),*args],
                   check=True,env={**os.environ, **cfg})


@contextmanager
def exclusive(root):
    import fcntl
    with (root/"release.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        yield


def ready(cfg):
    origin="http://127.0.0.1:"+cfg["PILOT_PORT"]+"/api"
    client=build_opener(ProxyHandler({}))
    for _ in range(45):
        try:
            with client.open(origin+"/health",timeout=3) as res:
                if json.load(res).get("status")!="UP": continue
            try:
                with client.open(origin+"/workspace",timeout=3):
                    raise RuntimeError("Workspace accessible without login")
            except HTTPError as e:
                if e.code==401: return
                raise
        except (TimeoutError, URLError, ConnectionError):
            pass
        time.sleep(2)
    raise RuntimeError("Readiness or login gate failed")


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("action",choices=("check","activate","rollback"))
    parser.add_argument("release",help="New release for activate, known pre-upgrade release for rollback")
    parser.add_argument("--root",type=Path,default=Path("/srv/channel-pilot"))
    parser.add_argument("--accept-snapshot",action="store_true",
        help="Acknowledge that writes made since the old release stopped will remain in its successor's DB")
    args=parser.parse_args()
    root=args.root.resolve()
    cfg=settings(root,args.release,os.environ["PILOT_IMAGE"])
    compose(cfg,"config","--quiet")
    if args.action=="check":
        print("PASS Compose syntax, required variables, image digest and port. No daemon requested.")
        return
    if os.name!="posix" or os.geteuid()!=0:
        raise RuntimeError("Use the Linux pilot host with permission to set UID 10001")
    if not Path(cfg["PILOT_ACCOUNTS"]).is_file():
        raise FileNotFoundError(cfg["PILOT_ACCOUNTS"])
    model_cfg=Path(cfg["PILOT_MODEL_CONFIG"])
    if model_cfg==root/"empty":
        model_cfg.mkdir(mode=0o755,exist_ok=True)
        if any(model_cfg.iterdir()): raise RuntimeError("The empty config directory must be empty")
    if not model_cfg.is_dir(): raise FileNotFoundError(model_cfg)
    if cfg["PILOT_INTENT_MODE"]=="openai" and cfg["PILOT_MODEL_URL"].startswith("https://"):
        if not (model_cfg/"channel.openai.key").is_file():
            raise RuntimeError("Provision the external model key in the private config directory")
    with exclusive(root):
        switch(root,cfg,args.action,args.accept_snapshot)


def switch(root,cfg,action,accept_snapshot=False):
    active=root/"active.json"
    previous=json.loads(active.read_text()) if active.is_file() else None
    folder=Path(cfg["PILOT_STATE"]).parent
    state=folder/"state"
    if action=="activate" and folder.exists():
        raise FileExistsError("Choose a new release, existing state is never overwritten")
    if action=="rollback":
        if not accept_snapshot or not previous or not state.is_dir():
            raise RuntimeError("Review state and supply --accept-snapshot for rollback")
        if (folder/"image").read_text().strip()!=cfg["PILOT_IMAGE"]:
            raise ValueError("Image does not match the selected release")
    compose(cfg,"pull")
    if previous: compose(previous,"stop")
    try:
        if action=="activate":
            folder.mkdir(mode=0o700)
            (folder/"image").write_text(cfg["PILOT_IMAGE"])
            if previous: shutil.copytree(previous["PILOT_STATE"],state)
            else: state.mkdir(mode=0o700)
            for path in [state,*state.rglob("*")]:
                os.chown(path,10001,10001)
        compose(cfg,"up","-d","--no-build","--force-recreate")
        ready(cfg)
        pending=root/"active.new"
        pending.write_text(json.dumps(cfg,indent=2))
        pending.replace(active)
        print("Active:",folder.name)
    except BaseException:
        compose(cfg,"stop")
        if previous:
            compose(previous,"up","-d","--no-build","--force-recreate")
            ready(previous)
            print("Previous image and data restored.")
        raise


if __name__=="__main__":
    main()
