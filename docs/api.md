# 本地演示与 API

[返回项目](../README.md) · [实现](implementation.md) · [验收](acceptance.md) · [真实 DataAgent 实验](dataagent-lab.md)

用 `.\start.cmd` 启动，默认根路径 `http://127.0.0.1:8082/api`。POST 和 PUT 使用 UTF-8 JSON。首次操作建议在新建的 `STATE_DIR` 里练习，以下示例最后会产生一条本地模拟待办。默认离线、单人、全渠道。

## 一次可重复的调用

在另一个 PowerShell 窗口定义辅助函数。它会保留登录会话，默认单人演示可直接使用。

```powershell
$base = 'http://127.0.0.1:8082/api'
$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
function Invoke-ChannelApi($method, $path, $payload) {
    $params = @{Method=$method; Uri="$base$path"; WebSession=$session}
    if ($null -ne $payload) {
        $params.ContentType = 'application/json; charset=utf-8'
        $params.Body = [Text.Encoding]::UTF8.GetBytes(($payload | ConvertTo-Json -Depth 8 -Compress))
    }
    Invoke-RestMethod @params
}
```

多账号模式先按下面的“组织和账号”登录。继续执行查询和选择。

```powershell
$a = Invoke-ChannelApi Post '/query' @{question='两季均有交易，按减少金额排前五'}
$b = Invoke-ChannelApi Post '/query' @{previousId=$a.queryId; question='只看专业自行车店'}
$b.ranking | Format-Table rank,resellerKey,name,previous,current,score
$c = Invoke-ChannelApi Post '/query' @{previousId=$b.queryId; rank=2}
$d = Invoke-ChannelApi Post '/query' @{previousId=$c.queryId; question='就给这家安排回访'}
$d.focus
$e = Invoke-ChannelApi Get "/queries/$($d.queryId)/evidence/$($d.focusKey)"
$e.lines | Format-Table date,orderId,line,productKey,units,amount
Invoke-ChannelApi Post "/queries/$($d.queryId)/replay" @{}
```

全渠道前五是 167、594、343、166、558，专业自行车店重排为 531、438、380、571、77。选择第二名后，`$d.focusKey` 为 438，`$d.focus.listId` 指向 `$b.queryId`。四个回放布尔值应为 true。此时尚无新草稿或待办。

```powershell
$draft = Invoke-ChannelApi Post '/drafts' @{queryId=$d.queryId; resellerKey=$d.focusKey}
$draft.binding
$path = "/drafts/$($draft.id)"
$saved = Invoke-ChannelApi Put $path @{
    version=$draft.version
    owner='演示销售组'
    dueDate=(Get-Date).AddDays(3).ToString('yyyy-MM-dd')
    note='近期补货节奏和产品组合是否变化？'
}
# 人工核对上面的绑定和修改内容后再执行以下命令
$task = Invoke-ChannelApi Post "$path/confirm" @{version=$saved.version; confirmed=$true}
$task | Select-Object id,resellerKey,queryId,version
```

从同一初始榜生成另一条分支。把 `basis` 改成 QOQ 可比较上一季度。

```powershell
$rate = Invoke-ChannelApi Post '/query' @{
    previousId=$a.queryId
    metric='DECLINE_RATE'
    basis='YOY'
    minBase=10000
    limit=5
}
$rate.plan
$rate.ranking | Format-Table rank,resellerKey,score
$rate.attribution
$rate.trace
```

## 查询契约

`POST /query` 接受空对象。省略参数时继承授权父快照，首轮使用以下默认值。未知字段、冲突的显式条件或无效枚举报 400。用户无法传入 SQL、榜单、金额和权限。

| 字段 | 用途与取值 |
| --- | --- |
| question / previousId | 最多 500 字的本轮问题与父快照 ID。可从不同快照分支 |
| year / quarter / basis | 2012 Q1 至 2013 Q3，默认 2013 Q3。YOY 同比或 QOQ 环比，默认 YOY |
| currency / channel | USD、EUR、CAD、GBP、AUD，默认 USD。ALL、BIKE、VAR、WAREHOUSE，ALL 表示账号全部授权 |
| cohort / limit | BOTH 代表两期均有订单，1 至 100 行，默认 5 |
| metric / sort | 默认 DECLINE。GROWTH、DECLINE_RATE、GROWTH_RATE、ORDER_DECLINE、ORDER_GROWTH 分别按增额、降幅、增幅、少下单笔数、多下单笔数排序。兼容旧名称 sort，同时给出必须一致 |
| minBase | 上期销售额门槛，默认 0，含下限，最多四位小数。只筛选榜单 |
| rank / resellerKey | 显式指定名次或经销商，二者同时出现须指同一行。已选客户由服务端绑定 |

`QUERY` 返回榜单和经营汇总，符合指定方向的客户可以为零。双期均无订单则为 `EMPTY`。`EXPLAIN` 带交易焦点，`DRAFT` 只表示回访意图。`CLARIFY` 不返回可操作的客户名单，要求用户补充信息。歧义时会保留先前的计划，不能据此认定新指标已被接受。

- `queryId` 和 `previousId` 构成历史路径。`filters` 保留原接口，`plan` 包含口径、单位、基期、两个日期区间和门槛。`focus` 给出原榜、原问题、名次、客户 ID 和选中来源。
- `summary` 和 `monthly` 表示授权范围内的全体与共同客户，`eligibleCount` 是达到指标和门槛的客户数。`excludedZeroBase` 是计算比率时零基数的共同客户数。`ranking[].score` 是正向排名值，`decline` 仍为上期金额减本期。`yoy`、`commonYoy` 为历史字段名，实际基期看 `plan.basis`。
- `attribution.previous/current` 包括订单笔数、件数、销售额、单均与件均金额。`quantityEffect` 与 `unitValueEffect` 合计等于 `amountChange`，上期没有件数时不算影响项。
- `intent` 给出模型名、原始动作、耗时、词元、估算费用和回退提示。`trace` 记录输入、结构化提议、取舍、阶段及数据指纹。

| 相对路径 | 行为 |
| --- | --- |
| GET /health | 公开存活检查 |
| GET /workspace | 当前主体和渠道、40 条历史、草稿、任务、外部复核及日期 |
| GET /queries/{id} | 读取当前账号的不可变快照 |
| GET /queries/{id}/evidence/{key} | 核对榜内客户的两期金额、订单数、件数和明细。已有焦点时必须与焦点相同 |
| POST /queries/{id}/replay | 请求体 `{}`。返回 planMatched、focusMatched、resultMatched、datasetMatched 与耗时，无再次推理或 CRM 写入 |
| POST /drafts | 传 queryId 与 resellerKey。绑定榜单、名次、金额、订单和数据版本 |
| PUT /drafts/{id} | 传 version、owner、dueDate 和 note，保存后版本增加 |
| POST /drafts/{id}/cancel | 传 version 撤回未提交草稿 |
| POST /drafts/{id}/confirm | 传 version 与 confirmed=true，重复确认同版返回已有任务 |

身份缺失返回 401，越权角色或渠道返回 403，其他工作区的对象 ID 返回 404。版本冲突、焦点冲突或对账失败返回 409。收到 409 后先重读当前记录并人工复核。

## 组织和账号

在服务启动窗口创建账号，口令交互输入 12 到 128 字符，不使用固定密码。组织名和用户名允许 1 到 40 个 ASCII 字母、数字、下划线和短横线。相同组织和用户名会替换原配置，重启服务后生效。

```powershell
python eval/accounts.py east manager MANAGER ALL
python eval/accounts.py east sales SALES BIKE
python eval/accounts.py west analyst ANALYST VAR
$env:CHANNEL_SCOPE='ALL'
$env:CHANNEL_ACCOUNTS_FILE='.state/accounts.json'
$env:STATE_DIR='.state/team'
.\start.cmd
```

浏览器操作或在已定义函数的 PowerShell 窗口登录。用自己的账号，勿把口令写进脚本或仓库。

```powershell
$credentials = Get-Credential -UserName manager -Message '输入本地账号密码'
Invoke-ChannelApi Post '/login' @{
    org='east'
    username=$credentials.UserName
    password=$credentials.GetNetworkCredential().Password
}
Invoke-ChannelApi Get '/workspace'
Invoke-ChannelApi Get '/audit'
# 完成查询和编辑后执行
Invoke-ChannelApi Post '/logout' @{}
```

经理可查看组织操作元数据并发起外部复核。销售和经理可以修改自己的草稿和确认任务。分析员仅能查询、下钻和回放。账号所属组织、用户名及范围划分历史与草稿。所有组织共用公开源表，真实客户环境还需独立数据源隔离。清除 `CHANNEL_ACCOUNTS_FILE` 并重启才会回到单人演示，不要在共享环境这样做。

## 可选意图抽取

默认 `INTENT_MODE=offline`。兼容端点接收 `POST /v1/chat/completions`，仅在本轮有文本时调用。`MODEL_JSON_SCHEMA=true` 适合经实测支持 JSON Schema 的本机 llama.cpp，其他端点默认使用 JSON 对象模式。详见[本地模型复现](local-model.md)。

```powershell
$env:INTENT_MODE='openai'
$env:OPENAI_BASE_URL='http://127.0.0.1:18183/v1'
$env:OPENAI_MODEL='local-qwen'
$env:OPENAI_API_KEY=''
$env:MODEL_JSON_SCHEMA='true'
$env:MODEL_TIMEOUT_SECONDS='120'
.\start.cmd
```

切换外部服务需有效 HTTPS 端点、模型名和服务端密钥，可能产生费用。环境变量 `MODEL_INPUT_CNY_PER_MILLION`、`MODEL_OUTPUT_CNY_PER_MILLION` 分别指定每百万输入和输出词元的人民币价格，未配置时实际模型费用为 null。`intent.provider=fallback` 表示使用了规则兜底。

## 可选 DataAgent

`POST /queries/{id}/verify` 需经理明确发送 `{"confirmed":true,"mode":"RESULT"}`。真实实验用 `DATAAGENT_RESULT_SET=true` 读取已完成 SQL 节点的结构化结果。`SEMANTIC` 另发送原文和上轮条件，独立比较 9 个口径字段及名单，当前仅有协议测试。多账号还要设置与经理对应的 `DATAAGENT_ORG`、`DATAAGENT_SCOPE`。服务端只接受非空、未聚焦、无门槛的同比销售降额榜。错误或无法验证将暂停该查询的回访。详见[联调复现](dataagent-lab.md)和[复核边界](implementation.md#dataagent-独立复核)。
