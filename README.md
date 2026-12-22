# 企业经营分析与销售决策 Agent

[打开在线交互演示](https://zhh0218.github.io/channel-insights-agent/) · [观看本地实机录屏](https://zhh0218.github.io/channel-insights-agent/demo.mp4) · [构建与部署](https://github.com/zhh0218/channel-insights-agent/actions)

> 在线沙盘使用公开样例，可直接练习。完整后端、持久化与 Qwen 推理请运行本地源码。

**个人项目 02 · 渠道销售工作台**　Java 17 · Spring Boot · 参数化 SQL · 可选本地模型、百炼和 Spring AI Alibaba DataAgent

> 三季度销售额明明在涨，为什么老客户的单子在缩水？下周先回访哪五家？等一下，只看专业自行车店。

经理需要一份能核对、能调整的回访名单。工作台把问题拆成经营分析、交易核对和回访确认三步。每次追问都保留查询依据。只有经理确认过的草稿才会写入本地模拟 CRM。

[学习路线](docs/learn.md) · [深入实现](docs/implementation.md) · [API 示例](docs/api.md) · [本地模型](docs/local-model.md) · [验收记录](docs/acceptance.md) · [面试练习](docs/interview.md) · [修改与更新](docs/update.md)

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
| 对隔离的本机演示实例测量两轮查询 | `python eval/benchmark.py --port 8082 --runs 30` |
| 实际点击界面并断言回访、下钻、移动布局 | 参照[浏览器回归步骤](docs/implementation.md#浏览器验收) |

JDK 17 下已通过 14 项默认测试、SQL 对照、HTTP 黑盒和 Edge 浏览器验收。模型兼容协议和 DataAgent 流式接口在默认测试中使用本机 HTTP 替身。真实本地模型另有专项记录。未调用真实百炼或完整 DataAgent 服务。更多部署结果见[独立验收记录](docs/acceptance.md)。

## 实现和使用边界

- **数据与口径**　[微软 AdventureWorksDW 固定版本](https://github.com/microsoft/sql-server-samples/tree/b47eadc85277f72843647223cde53aa1b85ffcb8/samples/databases/adventure-works/data-warehouse-install-script)经过[字段裁剪](eval/sample.py)后保留 60,855 行。随附[微软样例许可](docs/Microsoft-sample-LICENSE.txt)。销售只读视图使用 H2，DuckDB 仅用于独立验算。提供 2012 Q1 至 2013 Q3 的七个完整同比季度，以及 USD、CAD、EUR、GBP、AUD 五个独立币种。
- **规则与模型**　默认离线。可配置 [OpenAI 兼容意图抽取](docs/api.md#可选意图抽取)，包括本机 llama.cpp 和百炼。可单独启动 [Spring AI Alibaba DataAgent 对照验证](docs/implementation.md#dataagent-独立复核)。模型无权决定授权范围、金额或直接写入 CRM。
- **权限与落盘**　一个运行实例对应一个授权工作区。例 `$env:CHANNEL_SCOPE='BIKE'` 只允许专业自行车店。查询、草稿、确认和复核记录在 `.state/`。未实现多人登录、真实 CRM 写入或客户生产部署。请保留回环地址，勿将演示端口直接暴露给公网。
- **扩展与成本**　[实现文档](docs/implementation.md)给出数据流、对照 SQL、事务边界、故障处理、模型计价、容器和云端试验方案。该项目使用公开样例，不代表客户上线经历或实际销售业绩。
