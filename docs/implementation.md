# 从回访名单到订单证据

[返回项目](../README.md) · [运行与 API](api.md) · [独立验收](acceptance.md) · [学习路线](learn.md)

这个项目把销售经理的一个判断拆成可复算的事实和需要确认的动作。事实包括两期都下过单的客户、金额变动和证据。动作是把某个客户、负责人、到期日和问题交给模拟 CRM。事实可以重新查，动作需要明确确认。

## 本机怎样跑起来

```mermaid
flowchart LR
    UI[浏览器工作台] --> API[Spring MVC]
    API --> G[SessionGuard 验证身份与审计]
    G --> Q[Queries 读取父快照]
    Q --> K[Planner 解释本轮变更]
    Q -. 可选 .-> I[本地兼容模型或百炼]
    K --> P[Access 约束渠道与角色]
    P --> A[Metric 选择表达式与 Analytics 参数化查询]
    A --> S[(内存 H2 只读视图)]
    Q --> R[(文件 H2 查询与草稿)]
    API --> F[FollowUps 核验与确认]
    F --> R
    F --> A
    API -. 手动复核 .-> D[独立 DataAgent 服务]
    D -. 结果与本地排名比较 .-> A
    M[微软原始 CSV] --> T[裁剪样例]
    T --> S
    M --> E[DuckDB 独立基准]
    E --> J[Java 回归断言]
```

生产代码从 [Application.java](../src/main/java/io/channel/Application.java) 启动。静态资源、API、示例销售数据共用一个可执行 JAR。默认浏览器和 Java 进程都无需外网。默认启用本机单人工作区，配置账号文件后改用登录会话。读数据和写状态使用两套连接，避免把执行销售查询的权限扩大到待办或查询记录。

| 入口 | 责任 | 修改时优先查看 |
| --- | --- | --- |
| [Api](../src/main/java/io/channel/Api.java)、[Model](../src/main/java/io/channel/Model.java) | 请求、响应、错误与类型边界 | [API 示例](api.md)、[ApiTest](../src/test/java/io/channel/ApiTest.java) |
| [Planner](../src/main/java/io/channel/Planner.java)、[Metric](../src/main/java/io/channel/Metric.java) | 口径、条件变更、名次与可执行指标 | [语义矩阵](../eval/semantic_matrix.py) |
| [Accounts](../src/main/java/io/channel/Accounts.java)、[SessionGuard](../src/main/java/io/channel/SessionGuard.java) | 登录、请求身份、操作审计 | [六账号 HTTP 测试](../eval/accounts_http.py) |
| [Queries](../src/main/java/io/channel/Queries.java)、[Access](../src/main/java/io/channel/Access.java) | 意图、条件继承和授权 | [ScopeTest](../src/test/java/io/channel/ScopeTest.java) |
| [SalesView](../src/main/java/io/channel/SalesView.java)、[Analytics](../src/main/java/io/channel/Analytics.java) | 视图装载、参数绑定、汇总和证据 | [AnalyticsTest](../src/test/java/io/channel/AnalyticsTest.java) |
| [Store](../src/main/java/io/channel/Store.java)、[FollowUps](../src/main/java/io/channel/FollowUps.java) | 查询快照、行锁和模拟待办 | [schema.sql](../src/main/resources/schema.sql) |
| [IntentClient](../src/main/java/io/channel/IntentClient.java)、[DataAgent](../src/main/java/io/channel/DataAgent.java) | 可选的两条 HTTP 出站路径 | [IntegrationTest](../src/test/java/io/channel/IntegrationTest.java) |
| [app.js](../src/main/resources/static/app.js)、[view.js](../src/main/resources/static/view.js)、[panels.js](../src/main/resources/static/panels.js) | 状态、工作台、交易抽屉及草稿核对 | [浏览器脚本](../eval/ui-smoke.cjs) |

### 两套数据各自负责什么

1. [eval/sample.py](../eval/sample.py) 从[固定版本微软仓库](https://github.com/microsoft/sql-server-samples/tree/b47eadc85277f72843647223cde53aa1b85ffcb8/samples/databases/adventure-works/data-warehouse-install-script)下载或复用三个竖线分隔的原始文件，装载前验证每个文件的 SHA-256。原表缓存位于 `.data/`，不进入运行包。数据许可见 [Microsoft-sample-LICENSE.txt](Microsoft-sample-LICENSE.txt)。
2. 使用 `DimReseller.ResellerKey` 和 `DimCurrency.CurrencyKey` 展开两个维度。输出无表头的 UTF-8 TSV，依次为经销商编号、渠道码、样例名称、下单日期键、币种、订单号、行号、产品编号、件数、销售额。不包含地址、电话、银行字段。文件用 gzip 压缩，适合离线运行。程序核验**解压后**的字节和总行数，避免将压缩器版本差异当作数据变化。
3. [SalesView](../src/main/java/io/channel/SalesView.java) 在单独的内存 H2 库中按每批 2,000 行装载 60,855 行，主键为订单号与行号。装载连接在启动阶段关闭，分析账号只获得 `v_sales` 的 SELECT 权限。保留一个只读连接维持内存库生命周期，请求各自获取连接。重启会重装样例。
4. `spring.datasource` 单独指向 `jdbc:h2:file:./.state/workspace`。查询快照和历史摘要分开保存，以免打开历史列表时加载所有客户。草稿与任务存 JSON 快照和用于授权、幂等及排序的关系列。`WRITE_DELAY=0` 让每笔提交及时写盘。重启时 `CREATE TABLE IF NOT EXISTS` 不清空数据。默认显示最近 40 条历史，旧记录仍可通过原始编号读取。

### 对照链怎样防止“把标准答案当成查询结果”

[eval/check.py](../eval/check.py) 使用 uv 管理 Python 3.12 与 DuckDB 1.4.4。在内存中直接读取三份微软原表，运行[同比 SQL](../sql/sales_yoy.sql)和[降额 SQL](../sql/declines.sql)。它先逐字节验证裁剪后的数据，再核对[四组汇总](../eval/expected.csv)和[完整降额名单](../eval/declines.csv)。Java 测试在仓库根目录读这两份对照文件，运行时 classpath 不含 `eval/`。Java 和 DuckDB 使用独立的数据装载路径和不同的聚合实现。

```sh
uv run eval/check.py
mvn -B -ntp test
```

需要复建裁剪文件时运行 `python eval/sample.py`。只有在确认样例或业务口径确实变更、且已审核差异时才使用 `uv run eval/check.py --refresh-ranking` 重建降额对照文件。汇总基准不会自动更新。修改上游版本时一并复核原表哈希、列位置、TSV 哈希和总行数，保留原版验收结果便于解释差异。

## 一次追问如何改变整个排名

### 先确定问题

`POST /api/query` 可以只给结构化字段，不带 `question`。首次默认 2013 Q3、USD、当前授权范围、前五、两期均交易、按减少金额排序。传 `previousId` 时，服务端先按工作区取上一轮快照。它不接受客户端传入的名单、权限、金额或 SQL。浏览器通过上一轮 ID 串起对话，可从历史任意一轮继续。澄清轮也有 ID 和筛选条件，`summary` 为空。

[Planner](../src/main/java/io/channel/Planner.java) 对文字做 Unicode 规范化，再从本轮显式字段、文本、可选模型提议和服务端父快照合并查询。两个显式条件冲突会报 400。无法确定的业务含义返回 `CLARIFY`，保留上次可用条件，清除客户焦点。模型只为缺少明确线索的表达补充受限字段。模型提议的名次没有原文或结构化字段支持时，禁止据此选择客户。声明原文范围时，即使配置了模型，也先做渠道权限检查。

- 两期均有订单是唯一可执行人群 `BOTH`。只说“老客户”会追问定义。利润、非销售率、成本、非经销渠道、同时比较同比和环比等问题需要澄清。规则解析有词汇边界，不能当作任意自然语言转 SQL。
- 支持 2012 Q1 至 2013 Q3，2013 Q4 的样例不完整。同比向前 12 个月，环比向前 3 个月，均为闭合自然季度。上一季度是移动观察期，环比是调整基期。2013 Q1 的环比基期为 2012 Q4。月份按季度内位置对齐。
- 可选 USD、CAD、GBP、EUR、AUD，禁止自动折算。`limit` 是 1 到 100 的名单长度，`rank` 是某一行。`minBase` 是上期销售额下限，按当前币种输入，包含临界值。门槛只改变候选资格。
- `Focus` 保存原榜查询 ID、原问题、经销商编号、名次和来源。页面点行会先调用 `POST /query` 传入当前榜的 ID 和所选编号，再打开此轮交易明细。解释或回访带名次时，重新计算并定位当前榜对应行。编号和名次同时传入时须匹配同一行。仅说“这家”时，只有父快照明确选过一家且整个计划未改变才允许继承。名单为空、越过榜尾、多个目标、换渠道后沿用代词都不能自动选首位。

### 账号与渠道如何组合

不设 `CHANNEL_ACCOUNTS_FILE` 时，`CHANNEL_SCOPE` 是单人演示范围，默认 ALL。配置文件后，启动时校验唯一组织和用户名、角色、范围、盐及摘要。若实例限定单渠道，账号范围必须与实例相符。文件缺失或内容为空则拒绝启动。[建号工具](../eval/accounts.py) 交互读取口令，每个账号独立随机盐，PBKDF2-HMAC-SHA256 迭代 600,000 次。修改后重启生效。会话保存于内存，重启需重登。

`SessionGuard` 在控制器方法前校验 HttpSession，安装请求身份并在结束时清理。Cookie 使用 HttpOnly 与 SameSite Strict，默认 30 分钟不活动后到期。启用 HTTPS 入口再设置 `COOKIE_SECURE=true`。浏览器不会提交授权角色。组织、账号和生效范围共同决定状态表的 workspace。所有通过 ID 访问的快照、锁定草稿和回执均按工作区查询。请求 ALL 只会展开为账号获准的渠道，越权渠道为 403，范围外对象为 404。经理也不能打开同事的草稿。分析员不能创建、修改、撤回或确认草稿。

组织经理能看到本组织最近 100 条操作元数据，包括主体、角色、范围、动作、可用的对象编号、时间和 HTTP 状态。匿名拒绝单独记录，避免信任未登录的组织名。日志、查询与业务状态同在文件 H2，审计在请求完成时写入，不能保证和业务事务原子提交。演示中的组织共用公开交易数据，按账号和渠道限制访问。对接真实客户还需要数据源级租户隔离、身份系统、访问限速、日志保留和独立审计存储。

### 计划怎样变成排名

[Metric](../src/main/java/io/channel/Metric.java) 是唯一表达式目录。[dealers.sql](../src/main/resources/sql/dealers.sql) 仅替换固定的 `/*metric*/` 标记。日期、币种、门槛、授权渠道全用命名参数绑定。每个经销商统计两期金额、件数和去重订单数，只有两期均有订单且达到基期门槛才计算 `rank_score`。下表以 A 表示上期，B 表示本期。

| 指标 | 分值 | 单位 |
| --- | --- | --- |
| DECLINE / GROWTH | A 金额 − B 金额，或反向 | 本币 |
| DECLINE_RATE / GROWTH_RATE | 相应增减额 ÷ A 金额 × 100，上期为零则排除 | % |
| ORDER_DECLINE / ORDER_GROWTH | A 去重订单数 − B 去重订单数，或反向 | 笔 |

按未展示舍入的分值降序、经销商编号升序排列。Java 遍历全体结果构造汇总，正分计入 `eligibleCount`，只保留前 N 行并独立复算其分值。界面用 `score` 展示排名指标。`decline` 始终为上期金额减本期，`yoy` 始终为销售额相对于当前基期的百分比，环比时也复用此字段。`summary.declining` 独立统计下降家数。以下以默认销售降额为例。

| 比较条件 | 上期下单 | 本期下单 | 共同 | 共同中下降 | 第一名 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 全渠道 | 233 | 279 | 171 | 96 | 167 |
| 专业自行车店 | 67 | 84 | 49 | 26 | 531 |
| 增值经销商 | 83 | 97 | 60 | 37 | 167 |
| 仓储经销商 | 83 | 98 | 62 | 33 | 166 |

这些数据对应 2013 Q3 的美元同比。切换 BIKE 时，原榜前五完全没有专业自行车店。若过滤前一轮的五行会得到空表。正确做法是在 SQL 的 WHERE 中加入渠道，再对该渠道所有候选客户排名。

```text
同比百分比 = 100 × (本期合计 − 上期合计) / 上期合计
共同客户变动 = 3,292,570.8960 − 3,528,187.4116 = −235,616.5156
净变动 = 1,757,089.7245 − 791,260.6845 − 235,616.5156 = 730,212.5244
```

数据库销售额使用 `DECIMAL(20,4)`，Java 全程使用 `BigDecimal`。同比在汇总后按 HALF_UP 保留两位，上期为零返回 null。UI 将金额格式化到分，明细保留四位。若逐项显示到分后再相减，可能出现一分差异。例如 531 从 12,684.4380 变为 3,869.1491，真实差额是 8,815.2889。

[months.sql](../src/main/resources/sql/months.sql) 用窗口函数在两期**整季**范围判断每家是否都有交易，再按月统计。若某家去年 7 月、本年 8 月成交，它仍属于共同客户。这样可以避免误用“同月均交易”导致月度图加起来低于共同客户季度总额。没有订单的月份补零。服务端同时核对总体两期、共同客户两期的月度合计和资金变动等式，任一不符就返回 409。

### 拆解共同客户的金额变化

`attribution` 同时用于共同客户与单家明细，订单按经销商和订单号去重，件数合计行上的 `OrderQuantity`，每单和每件金额使用各自总量作分母。用未舍入分子分母计算差额，金额影响保留四位，剩余项相减保证相加守恒。

```text
数量影响 = (9,466 − 8,309) × 3,528,187.4116 ÷ 8,309 = +491,288.1015
件均金额影响 = −235,616.5156 − 491,288.1015 = −726,904.6171
```

这是按上期件均金额固定的一种拆法，交互项归入件均金额影响。换基准会重新分配这两部分。聚合金额除以件数混合了不同产品和可能的折扣，不能据此认定单品发生降价。若基期没有件数，影响项为空。

### 最后下钻

[evidence.sql](../src/main/resources/sql/evidence.sql) 只接受该查询榜单内的客户编号。按下单日、订单号、行号排序，把两期金额、件数与不同订单数重新对齐。若本轮已经聚焦某个客户，其他客户即使在榜内也返回 409，需要重新选择。531 对应 `SO49122` 的 6 行和 `SO63130` 的 7 行，两期各有订单。“为什么不买了”这个前提与数据矛盾，所以工作台先说明交易事实，再给出库存和补货节奏两个回访方向。同期单数相同不意味着采购结构相同，公开样例也无法说明客户的主观原因。

## 回访为什么不会重复写入

```mermaid
stateDiagram-v2
    [*] --> DRAFT: 选择查询中的客户
    DRAFT --> DRAFT: 编辑并保存，版本加一
    DRAFT --> CANCELLED: 撤回，版本加一
    DRAFT --> SUBMITTED: 明确确认当前版，创建一条任务
    SUBMITTED --> SUBMITTED: 重复确认该版，返回原任务
    CANCELLED --> [*]
```

对话中“给第一名安排回访”只解析为 DRAFT 意图并返回 `focusKey`。页面再显式调用创建草稿接口。直接调用查询 API 不会隐式写待办。创建草稿时由服务端从查询中绑定客户、金额、币种和证据，浏览器只提供查询 ID 与经销商编号。`binding` 保存原榜 ID、原始提问、当前问题、指标、名次、分值、两期金额、去重订单号与数据指纹。确认时重算并逐项比较，原榜和当前快照都必须通过授权与外部复核状态检查。负责人和到期日默认留空。

编辑时只能改负责人、日期和问题。允许保存未完整的草稿。确认前必须填写负责人、日期和问题，日期以实例当天为准。`PUT` 与确认接口都必须带用户看过的版本。确认请求还需布尔值 `confirmed=true`，错误类型或未确认不会创建任务。

确认在同一 Spring 事务中执行。先用 `SELECT … FOR UPDATE` 锁住当前工作区的草稿，再检查版本及状态。已提交的相同版本直接读回原任务。待提交版本还要复核查询的授权、外部复核状态、榜单、月度合计和订单明细。成功时插入 `crm_tasks` 并把草稿标为 SUBMITTED。任一步抛出异常，事务回滚。`UNIQUE(draft_id)` 作为数据库层约束。12 个并发请求在同一草稿上只得到一个任务编号。

幂等范围是一份草稿。不同草稿可以代表同一客户的两次独立回访。撤回适用于未提交草稿。当前系统没有向客户发送消息，也没有面向真实 CRM 的跨系统事务。接入外部 CRM 时还需要持久化待发送事件、使用外部幂等键、记录远端回执并处理超时后的查询与补偿。

## 可选意图模型

离线规则始终可以独立运行。`INTENT_MODE=openai` 且 `question` 非空时，Java 向 `OPENAI_BASE_URL` 追加 `/chat/completions`，发送系统分类指令和本轮文本。模型只提议 `action`、`channel`、`limit`、`metric`、`basis`、`rank` 六个字段。数字、名单、权限和回访确认不经过生成式回答。原始问题仍可能含敏感描述，使用外部模型前应确认文本允许出站。

| 配置 | 默认值与说明 |
| --- | --- |
| `INTENT_MODE` | `offline`，可设 `openai` |
| `OPENAI_BASE_URL` | `http://127.0.0.1:8080/v1`，填兼容接口根路径，勿重复附加聊天路径 |
| `OPENAI_MODEL` | `local-model`，需匹配已启动的模型名或别名 |
| `OPENAI_API_KEY` | 默认空，未启用鉴权的本机模型可留空 |
| `MODEL_TIMEOUT_SECONDS` | 默认 45 秒，本地模型冷启动可调大 |
| `MODEL_INPUT_CNY_PER_MILLION`、`MODEL_OUTPUT_CNY_PER_MILLION` | 每百万输入、输出词元的人民币单价。缺少用量或价格时返回 null |
| `CHANNEL_SCOPE`、`STATE_DIR` | 默认 ALL 和 `./.state`。不同进程要使用不同目录和端口 |

模型请求非流式、温度 0，要求输出 JSON 对象。本机 llama.cpp 配置默认打开 `MODEL_JSON_SCHEMA` 对应的严格输出格式，普通兼容端点默认只请求 JSON 对象。JSON 格式合法仍可能提错指标。带额外 SQL 字段、枚举不合法、格式不正确、超时或上游异常时，`intent.provider` 为 `fallback` 且展示提醒。若问题本身无法被离线规则理解，返回 CLARIFY。合法但越权的渠道仍经服务端授权校验。`status` 是本轮实际执行结果，`intent.action` 记录模型的原始分类。两者可能不同。检查本地模型能力时必须验证后者并排除 fallback。

本地兼容服务可参阅[运行命令](api.md#可选意图抽取)和[本机模型专项记录](local-model.md)。真实百炼使用[阿里云 OpenAI 兼容接口](https://help.aliyun.com/zh/model-studio/compatibility-of-openai-with-dashscope)。例如北京地域可将 `OPENAI_BASE_URL` 设为 `https://{WorkspaceId}.cn-beijing.maas.aliyuncs.com/compatible-mode/v1`，将工作空间内可用、支持 JSON 输出的模型名设给 `OPENAI_MODEL`，通过进程环境注入同地域密钥。当前构建与默认测试不会调用百炼。切换外部服务会产生数据出站和潜在费用，禁止把密钥放入浏览器、仓库或截图。

### 如何追查和回放一次误判

`trace.input` 记录用户传入字段，`trace.proposal` 是解析成功后保留的原始候选槽位，`trace.decisions` 说明覆盖渠道、指标、名次或澄清的理由，`trace.steps` 是提取、计划、汇总和明细核对各阶段的时长。异常的原始返回体不持久化，`intent.warning` 标记回退。不要把没有收到用量的失败调用当作免费。提问文本保存在本机状态库，演示只使用公开样例。

`POST /api/queries/{id}/replay` 从当前账号读快照和父快照，重用已保存的候选槽位，按现有规则重新编译及查询，比较计划、客户焦点、结果和数据指纹。重放不会再发起推理、调用外部复核、创建新业务快照或写 CRM。HTTP 访问本身仍会记审计。历史旧版快照若没有执行依据，返回 409 并提示重新查询。回放验证了具体输入通过当前程序的行为，无法替代独立标注和原表金标准。

## DataAgent 独立复核

该接入以部署在另一进程中的 Spring AI Alibaba DataAgent 为边界，版本参考 [27e7baa](https://github.com/spring-ai-alibaba/DataAgent/tree/27e7baa85db868a7364a977031f8f705d5988f1c)。本项目只实现真实 HTTP 客户端及本地比对，不随 JAR 提供上游服务、管理后台、向量索引、模型和数据源。可以在未接 DataAgent 时完成全部本地演示。

**准备只读数据。** 以专业自行车店为例，在仓库根目录运行 `python eval/export_dataagent.py --scope BIKE`。它从内置压缩包导出 `.data/channel_sales_BIKE.csv`，共 7,987 行，只有经销商编号、渠道、日期键、币种和金额。在独立测试库用 [channel_sales.sql](../sql/channel_sales.sql) 建表，跳过表头导入 CSV。使用有且仅有该表读取权限的账号为上游智能体配置数据源，完成表结构识别、语义说明、模型和发布配置。切换部署范围时同步重新准备数据集和账号，不能依靠提示词限制数据库权限。

**配置进程。** 使用 `DATAAGENT_URL` 指定上游服务根路径，例如 `http://127.0.0.1:8065`，实际以服务监听地址为准。设置数字 `DATAAGENT_ID` 和已发布智能体的 `DATAAGENT_API_KEY`，并将 `CHANNEL_SCOPE` 设为 BIKE。`DATAAGENT_TIMEOUT_SECONDS` 默认 90。省略 URL 时禁用。可以通过 `mvn -Dtest=DataAgentIT test` 显式运行[真实联调入口](../src/test/java/io/channel/DataAgentIT.java)。此命令会发起一次真实复核，可能触发上游的多次模型调用。常规 `mvn verify` 只运行替身测试。

**复核条件。** 经理在“统计口径与查询依据”明确确认，或者向 `POST /api/queries/{id}/verify` 发送 `{"confirmed":true,"mode":"RESULT"}`。多账号模式要求 `DATAAGENT_ORG` 和 `DATAAGENT_SCOPE` 与当前主体精确匹配，且上游数据源自身已完成范围裁剪。只接受非空、无基期门槛、销售降额同比的原始榜单。其他指标、环比、已聚焦客户的解释轮都在本地阻止，避免调用不适用的外部口径。

**结果对照。** 通过 `X-API-Key` 访问 `GET /api/stream/search` 的 SSE 流，为每次复核生成独立 conversationId。`RESULT` 传入经过授权的查询条件，比对客户编号、行数、次序和两期金额。设置 `DATAAGENT_RESULT_SET=true` 时，以 [DataAgentRows](../src/main/java/io/channel/DataAgentRows.java) 读取完成的 `SqlExecuteNode.RESULT_SET`，避免依赖模型把金额再次写成自然语言。默认兼容路径读取 `FINAL_ANSWER` 中包含 `ranking` 的 JSON 对象。客户端不会执行上游返回的 SQL。

**语义对照。** `SEMANTIC` 独立发送本轮原问题、用户显式输入与上一轮条件，首轮提供默认条件，不把本地已归并的本轮计划、客户名单或金额交给上游。要求终态同时提供 `ranking` 和 `plan`。除逐行核对，还校验 `year, quarter, channel, currency, cohort, metric, limit, basis, minBase`。若上游只给金额而没有计划，则无法复核语义。向外部发送原文前需取得相应许可，URL 和反向代理日志同样可能记录问题。

**验证边界。** [本机真实实验](dataagent-lab.md)基于独立上游 `27e7baa`、MySQL 8.0.45、Qwen3-4B-Instruct-2507 Q4_K_M 与 Qwen3-Embedding-0.6B Q8_0。对 7,987 行 BIKE 样例，2013 Q3 USD 同比销售降额前五在 RESULT 模式逐行 MATCH。SEMANTIC 仅通过 [IntegrationTest](../src/test/java/io/channel/IntegrationTest.java) 的 HTTP 协议测试，含排名完全一样但口径不同的情况。该联调没有覆盖任意问题，也没有将主流程替换成开放式 NL2SQL。

复核状态有 MATCH、MISMATCH 和 UNVERIFIED，持久化请求口径、可用的返回口径、比较字段、耗时、上游会话标识和状态。本地查询保有完整榜单与金额。冲突、缺失终态或服务异常会阻断该快照的草稿创建和确认。排除原因后重新查询。复核不撤销已提交的任务。运行上游可能触发多次模型调用，默认演示完全关闭。

## 如何复测

### 从构建到 HTTP

Windows 可用 `.\start.cmd -BuildOnly`，macOS 或 Linux 可用 `mvn -B -ntp clean verify`。默认 JUnit 测试无真实外部付费调用。`IntegrationTest` 在本机环回地址分配临时端口，提供可控的 HTTP 替身。`LocalModelIT` 和 `DataAgentIT` 需要手工选择。

| 测试 | 证明的事情 |
| --- | --- |
| AnalyticsTest | 四组 14 项指标、完整 96 家及各渠道排序和金额、SQL 读取权限、分母为零与汇总失衡 |
| ApiTest | 澄清、渠道重排、第三渠道追问、13 行证据、零基数、空数据、未知字段、过期及撤回版本、并发、快照篡改 |
| ScopeTest | 受限工作区请求 ALL 只能得到本渠道，限制其他渠道、历史、证据和草稿 |
| IntegrationTest | 兼容接口能真实影响参数，记录计价，验证模型异常回退与 DataAgent 的名单和金额比对 |

构建后运行 `python eval/acceptance_http.py`。该脚本启动临时 Java 进程，独立核对所有渠道、客户和金额，通过真实 HTTP 并发确认同一版本，再重启检查保存结果。它依赖仓库内的 `showcase/sales.js` 和可执行的 Java 17+，若本机 PATH 仍是旧版 Java，可用 `JAVA_COMMAND` 指向完整的 java 可执行文件。默认 Maven 测试不依赖这个脚本或展示站点。

### 核对所有可选条件

启动一份独立的全渠道离线应用后，运行 `uv run eval/matrix.py --port 18082`，把端口换成实际值。脚本对微软原表用 DuckDB 的条件聚合计算 7 个季度 × 5 个币种 × 4 个渠道范围，逐组调用 HTTP 接口比对 15 项指标、空数据状态、最多前 100 个客户编号、所属渠道、两期金额和降额。该过程向隔离实例写入 140 条查询快照，不创建模拟任务。本机结果为 140 组全部相符，其中 15 组双期无订单，共核对 1,296 行排名。这里的行数跨期间与渠道重复统计，不能当成客户数。

[扩展矩阵](../eval/semantic_matrix.py) 在相同 140 组上各测 2 种基期和 6 种指标。独立的 [gold_sales.py](../eval/gold_sales.py) 在原始 CSV 中按季度、币种、客户分组，整数累计万分之一货币，用集合去重订单，分数比较用 `Fraction`，不从服务结果推导期望值。逐项核对同客两期汇总、订单、件数、金额、每单和每件均值、两项拆解、候选总数、次序及前 100 名两期金额和分值。它还单测四档门槛。空名单可能源自方向条件无人符合，和双期都无订单的 EMPTY 应分开统计。

```sh
python eval/semantic_matrix.py --port 18082
python eval/dialogue.py --port 18082 --repeats 2 --out .state/offline.json
python eval/accounts_http.py
```

[对话回归](../eval/dialogue.py) 先建立全渠道、专业店和已选第二名三种父状态，核对动作、筛选、排名、焦点，再对回访意图实际创建草稿、核对并撤回。查询与草稿不会自行确认。六账号测试独立启动两次 Java 进程，检查组织、用户、岗位和渠道交叉隔离。原题与新增表达的测量边界见[验收记录](acceptance.md)。

### 浏览器验收

在另一个空的状态目录启动服务，以免把测试待办混入日常演示。以下步骤适用于有 Node.js 和 Edge 的 Windows 机器。浏览器自动化依赖只用于测试。

```powershell
$env:CHANNEL_ACCOUNTS_FILE = ''
$env:STATE_DIR = './.state/browser-qa'
$env:INTENT_MODE = 'offline'
$env:CHANNEL_SCOPE = 'ALL'
$env:DATAAGENT_URL = ''
.\start.cmd -Port 18082
```

另开一个 PowerShell 窗口，仍从项目根目录运行。

```powershell
npm.cmd install --prefix .state/ui --no-save --no-package-lock --ignore-scripts --no-audit --no-fund playwright-core@1.55.0
$env:NODE_PATH = (Resolve-Path .state/ui/node_modules).Path
$env:BROWSER = 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
$env:BASE_URL = 'http://127.0.0.1:18082'
node eval/ui-smoke.cjs
python eval/accounts_http.py --browser
```

脚本使用真实页面点击新对话、图表、渠道追问、证据、保存、确认、历史、撤回。还会切换口径、核对第二名和“这家”、回放及打开静态演示。一次运行会产生一条本地模拟待办和两条撤回记录。账号界面测试使用单独临时库。检查 1280、1024、390、360 像素宽的内容溢出，并将运行截图保存到 `.state/ui/`。更换浏览器时将 `BROWSER` 指向本机兼容的 Chromium 可执行文件。

### 耗时与费用

```sh
python eval/benchmark.py --port 18082 --runs 30
```

每组先查全渠道再限定专业自行车店。两轮前五名单、继承条件和第 531 家的四位降额全部正确才计为有效，任一不符直接中止。使用客户端单调时钟记录两轮 HTTP、序列化及校验时间，按最近秩计算 P50、P95。该脚本会新增查询历史。服务端 `elapsedMs` 是解析与分析阶段的计时，不含后续入库、网络及浏览器渲染。

本机一次记录使用 Windows、Corretto 17、构建后的 JAR、内置 H2，先完成一轮浏览器操作再串行测量。30 组、60 次 HTTP 调用全部通过。**每组 P50 100.9 毫秒，P95 113.0 毫秒**。离线模型用量为 0。该数据只用于说明复现方法，没有测量云端并发容量。

脚本默认拒绝配置过外部模型的实例。只有显式传入 `--include-configured-model` 才允许调用已配置服务。模型估算费用为 `(输入词元数 × 每百万输入单价 + 输出词元数 × 每百万输出单价) / 1,000,000`。单价应按当前模型、地域、上下文档位和合同填写。用量或价格缺失时显示 unknown，回退次数单独列出。DataAgent 内部可能调用多次模型，本服务没有上游账单，不能把它计为零。云端每次有效分析成本还应分摊计算、存储、日志、网络、失败调用和人工复核费用。离线不调用付费接口，本机计算和维护仍有成本。

## 部署与回滚

### 单机或容器

[Dockerfile](../Dockerfile) 在 JDK 17 构建阶段执行默认测试，运行阶段仅复制 JAR，使用 UID 10001。镜像内服务监听 8082，容器本身监听全部接口。默认 [Compose](../compose.yaml) 只映射宿主机 `127.0.0.1`，挂载 `/state` 持久卷，临时文件写到 `/tmp`。`.dockerignore` 限制构建上下文。`.env.example` 仅供对照，直接运行脚本读取进程变量。

```sh
docker compose config --quiet
docker compose up --build -d
docker compose logs --tail 40 channel-insights
curl --fail http://127.0.0.1:8082/api/health
docker compose restart channel-insights
docker compose down
```

验证时先在页面保存一条模拟任务，等待服务重启后用 `GET /api/workspace` 比较任务 ID。`down` 默认保留命名卷。不同工作区使用不同 Compose 项目名和端口。容器内的 127.0.0.1 指向容器自身，若对接宿主机模型，需使用容器可达的模型地址。仅在本机确认模型可达后开启 `INTENT_MODE=openai`。当前开发流程只执行 Compose 配置校验，镜像构建及容器运行结果以[部署验收记录](acceptance.md)为准。

### 单机试点

[试点操作手册](pilot.md)与[隔离配置](../deploy/pilot.compose.yaml)用于一台已有私网 Linux VM。默认绑定回环地址，强制登录和镜像摘要，按版本保留状态目录。可选择离线、主机上的兼容模型或 HTTPS 模型。切换前后要核验登录、越权、查询、证据和待办。开发阶段仅验证配置渲染与模拟故障恢复，未开通云资源。

当前 H2 文件只供一个应用实例使用。多副本前应迁移到共享事务数据库，分离分析视图与写账号，重新验证租户隔离、数据迁移、锁、去重、备份与恢复。不应仅替换 JDBC URL 就宣称支持分布式运行。

## 常见故障

| 表现 | 处理 |
| --- | --- |
| 启动脚本未找到工具 | Windows x64 需 PowerShell、curl.exe、tar.exe，首次下载需网络。也可直接使用已有 JDK 与 Maven 手动构建。 |
| 端口冲突或 H2 文件被锁 | 修改 PORT，同时为并行实例指定不同 STATE_DIR。不要删除现有数据库。 |
| 没有名单或同比为横线 | 查看查询依据。2012 Q1、EUR、VAR 是双期无数据示例，2013 Q1、EUR、VAR 是上期基数为零示例。 |
| HTTP 400 / 403 / 404 | 依次核对字段类型与季度、渠道授权、查询或草稿是否属于此工作区。 |
| HTTP 409 | 先刷新草稿核对版本。若交易证据或外部验证未通过，请处理差异后重新查询，避免直接重试提交。 |
| 模型不可用或未命中 | 检查模型端点、模型别名、超时和 JSON 输出支持。查看 intent.provider、intent.action、warning 区分模型输出、执行结果和本地回退。 |
