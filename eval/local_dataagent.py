"""Disposable Spring AI Alibaba DataAgent lab using public BIKE rows and two local llama.cpp models."""
import argparse
import csv
import gzip
import json
import os
import re
import secrets
import socket
import subprocess as sp
import tempfile
import time
import urllib.request
from contextlib import ExitStack
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
HOST = "127.0.0.1"
DB, CHAT, EMB, WEB = 18407, 18483, 18484, 18405
URL = f"http://{HOST}:{WEB}"
http = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def option():
    p = argparse.ArgumentParser(description=__doc__)
    for arg in ("mysql", "upstream", "llama", "chat", "embed"):
        p.add_argument("--" + arg, type=Path, required=True)
    p.add_argument("--gpu-layers", default="auto")
    p.add_argument("--mvn", default="mvn")
    p.add_argument("--java", default="java")
    return p.parse_args()


def request(url, *, method="GET"):
    with http.open(urllib.request.Request(url, method=method), timeout=120) as r:
        return json.load(r)


def wait(child, fn, description, seconds=150):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if child.poll() is not None:
            raise RuntimeError(f"{description} stopped, exit code {child.returncode}")
        try:
            if fn():
                print(description, "ready", flush=True)
                return
        except (OSError, ValueError):
            pass
        time.sleep(1)
    raise TimeoutError(description)


def spawn(stack, name, cmd, work, **kw):
    log = stack.enter_context((work / (name + ".log")).open("wb"))
    child = sp.Popen(cmd, stdout=log, stderr=sp.STDOUT, cwd=work,
                     creationflags=getattr(sp, "CREATE_NO_WINDOW", 0), **kw)

    def close():
        if child.poll() is None:
            child.terminate()
            try:
                child.wait(10)
            except sp.TimeoutExpired:
                child.kill()
                child.wait()
    stack.callback(close)
    return child


def local_model(stack, args, work, embed=False):
    alias, port = ("local-embed", EMB) if embed else ("local-qwen", CHAT)
    params = (["--embedding", "--pooling", "last", "-c", "4096", "-b", "4096",
               "-ub", "4096", "-ngl", "0"] if embed else
              ["--jinja", "--reasoning", "off", "--seed", "42", "-c", "12288",
               "-ngl", args.gpu_layers])
    child = spawn(stack, alias, [args.llama.resolve(), "-m",
                  (args.embed if embed else args.chat).resolve(), "--host", HOST, "--port",
                  str(port), "--alias", alias, "-np", "1", "--no-ui", "-t", "5", *params], work)
    wait(child, lambda: request(f"http://{HOST}:{port}/health").get("status") == "ok", alias)


def load_sample(sql):
    sql("USE sales;\n" + (REPO / "sql/channel_sales.sql").read_text(encoding="utf-8"))
    values = []
    with gzip.open(REPO / "src/main/resources/sample/sales.tsv.gz", "rt", encoding="utf-8") as f:
        for row in csv.reader(f, delimiter="\t", quoting=csv.QUOTE_NONE):
            if row[1] == "BIKE":
                dealer, day, currency, amount = (row[i] for i in (0, 3, 4, 9))
                if not (re.fullmatch(r"[0-9]+", dealer) and re.fullmatch(r"[0-9]{8}", day)
                        and re.fullmatch(r"[A-Z]{3}", currency) and re.fullmatch(r"-?[0-9]+\.[0-9]{1,4}", amount)):
                    raise ValueError("Unexpected dataset format")
                values.append(f"({dealer},'BIKE',{day},'{currency}',{amount})")
    if len(values) != 7987:
        raise ValueError("Expected the BIKE sample from this repository")
    for i in range(0, len(values), 500):
        sql("INSERT INTO sales.channel_sales VALUES " + ",".join(values[i:i + 500]) + ";")
    sql("""ALTER TABLE sales.channel_sales COMMENT = '经销商销售明细，每行是订单中的一种商品，同一经销商可能有多行，销售额按 amount 求和',
           MODIFY dealer INT NOT NULL COMMENT '经销商唯一编号，又称客户编号',
           MODIFY channel VARCHAR(12) NOT NULL COMMENT '渠道，BIKE 即专业自行车店',
           MODIFY order_day INT NOT NULL COMMENT '销售日期，yyyyMMdd 整数，用于按季度汇总和同比',
           MODIFY currency CHAR(3) NOT NULL COMMENT '币种，USD 美元',
           MODIFY amount DECIMAL(20,4) NOT NULL COMMENT '该行销售额，季度销售额为同一经销商当季所有行的金额之和';""")
    print("BIKE rows", len(values), flush=True)


def database(stack, args, work, source):
    def mysql_bin(s):
        return args.mysql.resolve() / "bin" / (s + (".exe" if os.name == "nt" else ""))

    root, meta, analyst = (secrets.token_hex(24) for _ in range(3))
    base = [mysql_bin("mysqld"), "--no-defaults", "--basedir=" + str(args.mysql.resolve()),
            "--datadir=" + str(work / "mysql"), "--innodb-buffer-pool-size=64M"]
    sp.run([*base, "--initialize-insecure"], check=True, cwd=work)
    init = work / "init.sql"
    init.write_text(f"ALTER USER 'root'@'localhost' IDENTIFIED BY '{root}';\n", encoding="ascii")
    child = spawn(stack, "mysql", [*base, "--bind-address=" + HOST, "--port=" + str(DB),
                  "--mysqlx=OFF", "--performance-schema=OFF", "--init-file=" + str(init)], work)
    flags = ["--no-defaults", "--protocol=tcp", "--host=" + HOST, "--port=" + str(DB),
             "--user=root", "--connect-timeout=3"]
    env = dict(os.environ, MYSQL_PWD=root)

    def client(s):
        return sp.run([mysql_bin("mysql"), *flags, "--default-character-set=utf8mb4"],
                      input=s.encode(), env=env, capture_output=True, timeout=60)

    def sql(s):
        result = client(s)
        if result.returncode:
            error = result.stderr.decode("utf-8", "replace")
            for secret in (root, meta, analyst):
                error = error.replace(secret, "***")
            raise RuntimeError(error[:300])

    def shutdown():
        if child.poll() is None:
            sp.run([mysql_bin("mysqladmin"), *flags, "shutdown"], env=env,
                   timeout=60, capture_output=True)
            child.wait(timeout=20)

    wait(child, lambda: client("select 1;").returncode == 0, "MySQL")
    stack.callback(shutdown)
    init.unlink()
    sql("CREATE DATABASE sales CHARACTER SET utf8mb4; CREATE DATABASE saa_data_agent CHARACTER SET utf8mb4;")
    load_sample(sql)
    sql("USE saa_data_agent;\n" + (source / "src/main/resources/sql/schema.sql").read_text(encoding="utf-8"))
    jdbc = f"jdbc:mysql://{HOST}:{DB}/"
    flags_url = "?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=Asia/Shanghai&characterEncoding=utf8"
    sql(f"""USE saa_data_agent;
        CREATE USER 'metadata'@'localhost' IDENTIFIED BY '{meta}';
        GRANT ALL ON saa_data_agent.* TO 'metadata'@'localhost';
        CREATE USER 'reader'@'localhost' IDENTIFIED BY '{analyst}';
        GRANT SELECT ON sales.channel_sales TO 'reader'@'localhost';
        INSERT INTO agent(id,name,status,prompt,description,admin_id)
        VALUES(1,'渠道分析','published','用一条只读 MySQL 查询完成销售统计，严格按问题给出的字段命名、排序和输出格式返回。','专业自行车店销售分析',1);
        INSERT INTO datasource(id,name,type,host,port,database_name,username,password,connection_url,status,test_status)
        VALUES(1,'BIKE','mysql','{HOST}',{DB},'sales','reader','{analyst}','{jdbc}sales{flags_url}','active','success');
        INSERT INTO agent_datasource(id,agent_id,datasource_id,is_active) VALUES(1,1,1,1);
        INSERT INTO agent_datasource_tables(agent_datasource_id,table_name) VALUES(1,'channel_sales');
        INSERT INTO model_config(provider,base_url,api_key,model_name,temperature,is_active,max_tokens,model_type,completions_path,embeddings_path)
        VALUES ('custom','http://{HOST}:{CHAT}','local-only','local-qwen',0,1,2048,'CHAT','/v1/chat/completions',NULL),
               ('custom','http://{HOST}:{EMB}','local-only','local-embed',0,1,2048,'EMBEDDING',NULL,'/v1/embeddings');
    """)
    return dict(DATA_AGENT_DATASOURCE_URL=jdbc + "saa_data_agent" + flags_url,
                DATA_AGENT_DATASOURCE_USERNAME="metadata", DATA_AGENT_DATASOURCE_PASSWORD=meta,
                DATA_AGENT_DATASOURCE_SQL_INIT="never", LANGFUSE_ENABLED="false")


def start(stack, args, work):
    for port in (CHAT, EMB, DB, WEB):
        with socket.socket() as check:
            check.bind((HOST, port))
    source = args.upstream.resolve() / "data-agent-management"
    jar, = (source / "target").glob("*-management-*.jar")
    env = database(stack, args, work, source)
    local_model(stack, args, work, True)
    local_model(stack, args, work)
    child = spawn(stack, "upstream", [args.java, "-Xmx640m", "-XX:ActiveProcessorCount=4",
                  "-Dfile.encoding=UTF-8", "-jar", jar, "--server.port=" + str(WEB),
                  "--server.address=" + HOST, "--spring.ai.alibaba.data-agent.enable-sql-result-chart=false",
                  "--spring.ai.alibaba.data-agent.max-sql-retry-count=2"], work, env=dict(os.environ, **env))
    agent = URL + "/api/agent/1"
    wait(child, lambda: request(agent).get("id")==1, "DataAgent")
    key = request(agent + "/api-key/generate", method="POST")["data"]["apiKey"]
    request(agent + "/api-key/enable?enabled=true", method="POST")
    result = request(agent + "/datasources/init", method="POST")
    if not result.get("success"):
        raise RuntimeError("Schema registration failed")
    print("Schema registered", flush=True)
    return dict(DATAAGENT_URL=URL, DATAAGENT_API_KEY=key, DATAAGENT_ID="1", CHANNEL_SCOPE="BIKE",
                DATAAGENT_TIMEOUT_SECONDS="420", DATAAGENT_RESULT_SET="true", DATAAGENT_CHECK_MODE="RESULT")


def run_test(args, env):
    sp.run([args.mvn, "-B", "-ntp", "-Dtest=DataAgentIT", "test"], cwd=REPO,
           env=dict(os.environ, **env), check=True)


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="channel-lab-") as tmp, ExitStack() as cleanup:
        options = option()
        run_test(options, start(cleanup, options, Path(tmp)))
