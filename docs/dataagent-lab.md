# 用独立的 DataAgent 复核销售降额

面试演示可以先问一个能改变回访对象的问题。某家店去年买了 10,335.4680 美元，今年没有订单，能把它列为“连续两季都下单的降额客户”吗？如果把空缺补成零，就会把 135 号客户排到 531 前面。这是本次本机联调实际遇到的故障。

## 这次验证了什么

使用 [Spring AI Alibaba DataAgent 源码](https://github.com/spring-ai-alibaba/DataAgent/tree/27e7baa85db868a7364a977031f8f705d5988f1c)、独立 MySQL 8.0.45、Qwen3-4B-Instruct-2507 Q4_K_M 和 Qwen3-Embedding-0.6B Q8_0。主应用使用自己的 H2 数据库。两个计算路径来自同一份公开样本，能检查查询逻辑与排序差异，无法发现上游样本本身的共同错误。

1. [本地启动脚本](../eval/local_dataagent.py) 在临时目录新建 MySQL 实例，导入专业自行车店的 7,987 行明细。元数据与业务库分开。业务读账号仅能 SELECT 这张表，拿不到其他渠道的数据。
2. 主应用将经校验的日期、币种、渠道、共同客户条件和数量组成问题，不发送预期客户编号、金额、H2 SQL 或排名。上游用自己的向量检索、模型、SQL 生成和执行节点查 MySQL。
3. `DATAAGENT_RESULT_SET=true` 时，RESULT 模式使用 `nl2sqlOnly=true`。固定版本仍会执行查询，跳过长报告。 [DataAgentRows.java](../src/main/java/io/channel/DataAgentRows.java) 只提取同一线程、同一智能体、唯一的 `SqlExecuteNode.RESULT_SET`，并要求流完整结束。中途失败、重复结果、字段不全或错误金额格式均不放行。
4. [DataAgent.java](../src/main/java/io/channel/DataAgent.java) 对齐客户顺序和两期金额，按十进制数值比较。完全一致为 MATCH，行数、顺序或金额不同为 MISMATCH，无法验证为 UNVERIFIED。后两者暂停该查询后续回访，先核查原因，再发起新查询。本地不执行上游返回的 SQL。

**边界**　这次通过的是已知口径的 RESULT 对照，范围是 2013 年第三季度美元、同比、无基期门槛、BIKE 前五。应用的提问解析在这条测试中使用离线模式，独立 DataAgent 调用真实本地模型。SEMANTIC 另发原问题与上一轮条件，要求返回九个计划字段和完整排名，这条路径有协议测试，未在此模型上证明端到端正确。组织账号还必须校验经理身份、组织和可用渠道。其他指标不会自动套用降额对照。

## 从一个错榜找到根因

|实验|结果|如何定位|
|---|---|---|
|清点明细|7,987 行|确认向量检索、模型、只读连接和执行节点可用|
|直接描述两个季度|曾要求澄清，另一次生成两个不相交日期区间的交集，返回空表|检查事件停在哪个节点，再区分空结果和执行失败|
|条件汇总使用 `ELSE 0`|错误首位 135，上期 10,335.4680，本期 0|非本期行也会贡献零，`IS NOT NULL` 无法排除缺席客户|
|条件汇总让区间外数值为空|上游返回 531、438、380、571、77|逐个核对金额与次序，再运行 [DataAgentIT](../src/test/java/io/channel/DataAgentIT.java)|

|客户编号|2012 Q3 美元|2013 Q3 美元|
|---:|---:|---:|
|531|12684.4380|3869.1491|
|438|10335.4680|4836.4910|
|380|5373.1714|251.9640|
|571|8629.0063|4256.9640|
|77|4228.1460|1159.1340|

对照[两次实测记录](dataagent-sample.json)，可以看到请求、上游实际执行的只读 SQL 和结果集。记录仅保留公开样本字段，省略了服务日志和凭据。

关键区别在于是否有行。一家店本期确实下过金额为零的订单，依然可以属于共同客户。金额列非空，区间外返回 NULL 的条件汇总可以区分这两种情况。若原始金额允许为空，应另行统计每期的交易行数。[回归测试](../src/test/java/io/channel/DataAgentRowsTest.java) 保留实际错榜首行、断流、重复结果、错误节点和跨线程混入的反例。首次从空库完整运行的集成测试用时 25.21 秒，包含主应用测试上下文启动，不含下载、打包和上游预热。这是单次测量。

## 在 Windows 上复现

需要 Java 17、Maven 3.9、Python 3.11 以上、独立的 MySQL 8 二进制目录和 [llama.cpp b13604](https://github.com/ggml-org/llama.cpp/releases/tag/b13604)。模型可从 [4B 仓库](https://modelscope.cn/models/unsloth/Qwen3-4B-Instruct-2507-GGUF) 与 [嵌入模型仓库](https://modelscope.cn/models/Qwen/Qwen3-Embedding-0.6B-GGUF) 获取。准备好公开权重和构建依赖后推理只用回环接口。这里假定 Java 17 和 Maven 在 PATH 内，PowerShell 从本仓库根目录运行。

```powershell
$rev = '27e7baa85db868a7364a977031f8f705d5988f1c'
$up = Join-Path $env:TEMP "DataAgent-$rev"
git clone https://github.com/spring-ai-alibaba/DataAgent.git $up
git -C $up checkout --detach $rev
Push-Location $up
mvn -B -ntp '-Dmaven.test.skip=true' '-Dspotless.skip=true' '-Dspotless.apply.skip=true' '-Dcheckstyle.skip=true' package
Pop-Location
$lab = Resolve-Path ../Agent-Lab
python eval/local_dataagent.py --mysql 'D:/mysql-8.0.45-winx64' `
  --upstream $up --llama "$lab/llama/llama-server.exe" `
  --chat "$lab/Qwen3-4B-Instruct-2507-Q4_K_M.gguf" `
  --embed "$lab/Qwen3-Embedding-0.6B-Q8_0.gguf" `
  --mvn (Get-Command mvn.cmd).Source --java (Get-Command java.exe).Source
```

脚本需要空闲端口 18407、18483、18484 和 18405。只在单人开发机运行，避免与其他模型争用显存。显存不足可加 `--gpu-layers 0`，CPU 推理可能超过超时上限。使用随机临时数据库口令和上游自行生成的测试密钥，运行结束自动关闭本次启动的服务并清理临时目录。成功信号为 `DataAgentIT` 一项通过、零跳过、`BUILD SUCCESS`。只运行普通 `mvn verify` 会跑本地协议回归，不能证明真实上游已接通。

已有独立上游的操作者可另配 `DATAAGENT_URL`、`DATAAGENT_ID`、`DATAAGENT_API_KEY` 和 `DATAAGENT_RESULT_SET=true`。本地临时实例的启动参数不应用于公网。每次交换上游版本都要确认流的字段、结束事件和执行节点名称，再跑上述失败用例。
