# 企业经营分析与销售决策 Agent

[打开在线交互演示](https://zhh0218.github.io/channel-insights-agent/) · [观看本机 Qwen 录屏](https://zhh0218.github.io/channel-insights-agent/demo.mp4) · [构建与部署](https://github.com/zhh0218/channel-insights-agent/actions)

> 在线入口是静态演示，仅在浏览器重算公开样例的 2013 Q3 美元同比。完整对话、权限、回放、持久化和本机 Qwen 推理请运行本地源码。

**个人项目 02 · 渠道销售工作台**　Java 17 · Spring Boot · 参数化 SQL · 可选本地模型、百炼和 Spring AI Alibaba DataAgent

> 三季度销售额明明在涨，为什么老客户的单子在缩水？下周先回访哪五家？等一下，只看专业自行车店。

经理需要一份能核对、能调整的回访名单。工作台把问题拆成经营分析、交易核对和回访确认三步。每次追问都保留查询依据。销售或经理明确确认草稿版本后，系统才写入本地模拟 CRM。

[学习路线](docs/learn.md) · [深入实现](docs/implementation.md) · [API 示例](docs/api.md) · [本地模型](docs/local-model.md) · [验收记录](docs/acceptance.md) · [面试练习](docs/interview.md) · [修改与更新](docs/update.md) · [试点配置和回滚](docs/pilot.md) · [DataAgent 实验](docs/dataagent-lab.md) · [实操课](docs/workshop.md)

![本地工作台实际运行截图，左侧是共同客户、月度变化和优先名单，右侧是可连续追问的分析助手](docs/screenshots/overview.png)

## 在本机运行

**Windows x64**　在项目根目录双击 `start.cmd`，或在 PowerShell 执行以下命令。

```powershell
.\start.cmd
```

首次运行需要联网下载缺少的 JDK、Maven 和构建依赖。脚本优先使用可用的 JDK 17+ 和 Maven，缺失时将固定版本的工具校验后解压到 `%TEMP%\channel-agent-kit`，只修改当前进程环境。启动后访问 [本地工作台](http://127.0.0.1:8082/) 或 [健康检查](http://127.0.0.1:8082/api/health)。按 Ctrl+C 停止。端口被占用时用 `.\start.cmd -Port 8083`。

**已有 JDK 17+ 和 Maven 3.9**　可用 `sh start.sh`，也可以手动构建。运行 JAR 只需 Java 17+，样例与前端已打包，默认无需 Python、Node.js、Docker、模型密钥或外部数据库。

```sh
mvn -B -ntp clean verify
java -Dfile.encoding=UTF-8 -jar target/channel-insights-agent.jar
```

**本机模型**　按[本地模型指南](docs/local-model.md)启动 llama.cpp 后，可运行 `.\start.cmd -LocalModel`。本机已用 Qwen3-1.7B 完成五轮意图回归。模型文件不随代码分发。

**本机多账号**　默认单人演示。要试用账号隔离，运行以下命令并按提示设置各自的口令。登录后在右上角可切换账号，经理可查看组织审计。其他组织和同事的查询、草稿与待办互相隔离。所有人共用同一份公开样例，按渠道授权。

```powershell
python eval/accounts.py east lead MANAGER ALL
python eval/accounts.py east seller SALES BIKE
python eval/accounts.py west reader ANALYST VAR
$env:CHANNEL_ACCOUNTS_FILE='.state/accounts.json'
$env:STATE_DIR='.state/pilot'
.\start.cmd
```

**容器**　可用 `docker compose up --build` 启动，`docker compose down` 停止并保留命名卷。应用在本机回环地址提供服务。详见[容器与云端演练](docs/implementation.md#部署与回滚)。

## 用这五轮判断做对了没有

工作台初次打开会给出默认全渠道榜单。右侧可以点击快捷追问，也可以按下面的顺序直接输入。重启后会恢复本地记录，点击“新对话”可回到默认条件。

| 经理的问题 | 可观察的结果 |
| --- | --- |
| 整体增长，老客户怎么样？ | 询问是否按两期均有订单定义。明确比较季度与币种。 |
| 按两期均有交易，按减少金额排前五 | 在 96 家降额客户中选出 167、594、343、166、558。首位减少 57,536.40 美元。 |
| 只看专业自行车店 | 从渠道内 26 家降额客户重排，前五变成 **531、438、380、571、77**。原榜没有一家进入新榜。 |
| 第一名为什么不买了？ | 展开 531 的 **2 笔订单、13 行明细**。两季各下过一笔订单，销售额减少 8,815.29 美元。原因需回访核实。 |
| 给第一名安排回访 | 编辑负责人、日期和问题，保存后可撤回。点击“保存并核对”后还需明确确认，重复确认同版只生成一条待办。 |

## 换个指标，还应该回访同一批人吗

在“新对话”中尝试以下路径。每次改变指标、基期、渠道、条数或门槛，服务都会对完整候选集重排，清空旧焦点。点击名单中的客户会留下独立查询快照。

| 操作 | 本地应看到的业务结果 |
| --- | --- |
| 先问“按降幅排前五” | 396、527、39、252、602。首位降幅 99.6795%，按降额时首位是 167 |
| 追问“上期金额至少1万” | 仅榜单应用门槛，符合者从 96 家变为 55 家，39 退出前五 |
| “第二名对应哪些订单” → “就给这家安排回访” | 草稿指向刚才选择的 527，写明原榜、名次、金额和订单号 |
| 改为“按销售额增长最多的排前三名” | 在同一门槛下首位是 546。去掉门槛后是 491、546、542 |
| “按订单笔数减少排前五” | 返回 0 家，保留汇总。此时继续问“这家”会要求明确客户 |
| “按履约率下降排名” | 当前没有该指标，返回澄清。打开“口径”可查看提议、最终计划、执行步骤并在本地回放 |

本地支持销售增减额、增减幅与订单增减笔数六种指标，基期可选同比或环比。默认范围的两期订单数均为 **171 笔**。共同客户从 **8,309 件增至 9,466 件**，件均金额从 **424.62 降至 347.83 美元**。请先核实产品组合或折扣，销量、金额和客户流失是三个不同问题。

![经销商 531 的两期订单与四位小数交易证据](docs/screenshots/evidence.png)

## 为什么总额增长，老客户却在减少下单金额

按订单日期比较 2013 年第三季度与 2012 年第三季度，仅汇总 USD 订单的 `SalesAmount`，共 7,048 行明细。两期都有订单的经销商称为共同客户。

| 客户口径 | 上年同期（美元） | 本期（美元） | 同比 |
| --- | ---: | ---: | ---: |
| 全部经销商 | 4,319,448.10 | 5,049,660.62 | +16.91% |
| 171 家共同客户 | 3,528,187.41 | 3,292,570.90 | −6.68% |
| 其中 49 家专业自行车店 | 228,508.85 | 216,846.41 | −5.10% |

仅本期交易的客户贡献 **1,757,089.72** 美元，抵消仅上期交易的 **791,260.68** 美元和共同客户的 **235,616.52** 美元降额后，净增加 **730,212.52** 美元。这个等式解释了增量构成。要判断客户为何降低采购，仍需核实库存、补货周期或其他业务信息。

## 怎么验收

| 想确认什么 | 在仓库根目录执行 |
| --- | --- |
| Java 应用、权限、协议和并发确认 | `.\start.cmd -BuildOnly` 或 `mvn clean verify` |
| 用微软原表和 DuckDB 独立核对全部排名及金额 | `uv run eval/check.py` |
| 向隔离的全渠道离线实例核对 140 组筛选、1,296 行排名 | `uv run eval/matrix.py --port 8082` |
| 通过独立进程验证打包后的 API、并发和重启 | `python eval/acceptance_http.py`，需 Java 17+ 在 PATH 中，或配置 `JAVA_COMMAND` |
| 从原表独立核验 6 个指标、2 种基期、1,680 组组合与 4 档门槛 | `python eval/semantic_matrix.py --port 8082` |
| 核对原问题、焦点、订单、真实草稿和回放 | `python eval/dialogue.py --port 8082 --repeats 2` |
| 在临时库中验证两个组织的六个账号、审计与重启 | `python eval/accounts_http.py` |
| 对隔离的本机演示实例测量两轮查询 | `python eval/benchmark.py --port 8082 --runs 30` |
| 实际点击界面并断言回访、下钻、移动布局 | 参照[浏览器回归步骤](docs/implementation.md#浏览器验收) |

JDK 17 本机验收通过常规测试、HTTP 黑盒、两套原表对照和 Edge 浏览器测试。32 条开发问法每条执行两次，离线与本机 Qwen 组合各通过 64 次业务检查，均未产生错客草稿。模型的原始动作与最后执行动作一致 46 次。这里包含据失败调整过的样例，不代表未知问题的准确率。参考[验收记录](docs/acceptance.md)与[逐题实测](docs/local-runs.json)。请用独立状态目录运行测试，矩阵和对话脚本会保存历史与已撤回草稿。

## 实现和使用边界

- **数据与口径**　[微软 AdventureWorksDW 固定版本](https://github.com/microsoft/sql-server-samples/tree/b47eadc85277f72843647223cde53aa1b85ffcb8/samples/databases/adventure-works/data-warehouse-install-script)经过[字段裁剪](eval/sample.py)后保留 60,855 行。随附[微软样例许可](docs/Microsoft-sample-LICENSE.txt)。销售只读视图使用 H2，DuckDB 仅用于独立验算。提供 2012 Q1 至 2013 Q3 的七个完整季度，以及 USD、CAD、EUR、GBP、AUD 五个独立币种。
- **规则与模型**　默认离线。可配置 [OpenAI 兼容意图抽取](docs/api.md#可选意图抽取)，包括本机 llama.cpp 和百炼。可单独启动 [Spring AI Alibaba DataAgent 对照验证](docs/implementation.md#dataagent-独立复核)。模型无权决定授权范围、金额或直接写入 CRM。
- **真实 DataAgent 对照**　[本机联调记录](docs/dataagent-lab.md)使用独立 MySQL 8.0.45、Qwen3-4B-Instruct-2507 与 Qwen3-Embedding-0.6B。BIKE 的 7,987 行样例中，2013 Q3 USD 同比降额前五与本地客户、次序及金额逐行 MATCH。实测为 RESULT 模式。独立理解原问题的 SEMANTIC 模式目前仅通过协议测试。
- **权限与落盘**　可用 `CHANNEL_SCOPE=BIKE` 限制单个实例，或通过 `CHANNEL_ACCOUNTS_FILE` 启用组织、账号、角色和渠道授权。[操作步骤](docs/api.md)。未配账号时务必保持回环访问。状态保存在 `.state/`，不提供真实 CRM、企业单点登录或客户生产环境。
- **扩展与成本**　[实现文档](docs/implementation.md)给出数据流、对照 SQL、事务边界、故障处理、模型计价、容器和云端试验方案。该项目使用公开样例，不代表客户上线经历或实际销售业绩。
