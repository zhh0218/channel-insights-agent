# 本地演示与 API

从仓库根目录执行 `powershell -NoProfile -ExecutionPolicy Bypass -File .\start.ps1` 或用 JDK 17+ 和 Maven 3.9 执行 `mvn clean verify`、`java -jar target/channel-insights-agent.jar`。默认监听 http://127.0.0.1:8082 。并行验收请用不同的 PORT 与 STATE_DIR。POST、PUT 使用 UTF-8 JSON。

```powershell
$base = 'http://127.0.0.1:8082/api'
function Invoke-ChannelApi($method, $path, $payload) {
    $body = [Text.Encoding]::UTF8.GetBytes(($payload | ConvertTo-Json -Compress))
    Invoke-RestMethod -Method $method -Uri "$base$path" -ContentType 'application/json; charset=utf-8' -Body $body
}
$a = Invoke-ChannelApi Post '/query' @{question='全渠道按减少金额排前五'}
$b = Invoke-ChannelApi Post '/query' @{question='只看专业自行车店'; previousId=$a.queryId}
$b.ranking | Format-Table
$e = Invoke-RestMethod "$base/queries/$($b.queryId)/evidence/531"
$d = Invoke-ChannelApi Post '/drafts' @{queryId=$b.queryId; resellerKey=531}
$d = Invoke-ChannelApi Put "/drafts/$($d.id)" @{version=$d.version; owner='陈晨'; dueDate=(Get-Date).AddDays(3).ToString('yyyy-MM-dd'); note='近期补货节奏是否变化？'}
$t = Invoke-ChannelApi Post "/drafts/$($d.id)/confirm" @{version=$d.version; confirmed=$true}
Invoke-RestMethod "$base/workspace"
```

- `GET /api/health` 健康检查。 `GET /api/workspace` 返回授权渠道、历史、草稿和模拟待办。
- `POST /api/query` 可选 question、previousId、year、quarter、currency、channel、limit、cohort、sort。默认 2013 年第三季度、USD、ALL、5、BOTH、DECLINE。渠道为 ALL / BIKE / VAR / WAREHOUSE。返回 status、queryId、previousId、question、answer、filters、summary、ranking、monthly、elapsedMs。歧义返回 CLARIFY，请按提示重提。
- `GET /api/queries/{queryId}` 读取快照。 `GET /api/queries/{queryId}/evidence/{resellerKey}` 按客户核验明细，必须在这次榜单内。
- `POST /api/drafts` 仅创建草稿。 `PUT /api/drafts/{id}` 全量保存可编辑字段。 `POST /api/drafts/{id}/cancel` 传 version。 `POST /api/drafts/{id}/confirm` 传 version 和 confirmed=true，重复确认同一版返回原单。

## 可选意图抽取

启动前设置以下进程变量。默认 INTENT_MODE=offline。只要选择 openai 且带非空 question，POST /api/query 就调用一次兼容接口。响应中的 intent 提供 provider、model、elapsedMs、inputTokens、outputTokens、estimatedCny 和 warning。模型端失败后 warning 非空并回退到规则。金额始终由本机 SQL 给出。

```powershell
$env:INTENT_MODE = 'openai'
$env:OPENAI_BASE_URL = 'http://127.0.0.1:8080/v1'
$env:OPENAI_MODEL = 'local-model'
# 无鉴权本机服务无需设置密钥。可选变量为 OPENAI_API_KEY、MODEL_TIMEOUT_SECONDS。
$env:PORT = '8083'
$env:STATE_DIR = './.state/llama'
.\start.ps1
```

发出非流式 POST /v1/chat/completions。可用“全渠道按减少金额排前五”“只看专业自行车店”“第一名为什么不买了？”验证。未配置模型时全部可离线复现。

## 打包应用的实际输出

在 JDK 17 下用本页脚本跑通。全渠道 ranking 的 resellerKey 为 167、594、343、166、558，专业自行车店为 531、438、380、571、77。经销商 531 的 decline 为 8815.2889，previousOrders 与 currentOrders 都为 1。重复确认同一版返回同一 task.id。榜单返回示例如下，省略其他行和部分字段。

```json
{
  "status": "QUERY",
  "filters": {"year":2013,"quarter":3,"currency":"USD","channel":"ALL","limit":5,"cohort":"BOTH","sort":"DECLINE","scope":"ALL"},
  "summary": {"lines":7048,"previousCount":233,"currentCount":279,"commonCount":171,"previous":4319448.0961,"current":5049660.6205,"yoy":16.91,"commonPrevious":3528187.4116,"commonCurrent":3292570.8960,"commonYoy":-6.68,"priorOnly":791260.6845,"currentOnly":1757089.7245,"commonChange":-235616.5156,"change":730212.5244,"declining":96},
  "ranking": [{"rank":1,"resellerKey":167,"name":"Farthermost Bike Shop","channel":"VAR","previous":79070.5683,"current":21534.1680,"decline":57536.4003,"yoy":-72.77,"previousOrders":1,"currentOrders":1}],
  "monthly": [{"month":7,"previous":1899020.8259,"current":1957392.7401,"commonPrevious":1568125.9393,"commonCurrent":1395033.1394}]
}
```

status 有 QUERY、EXPLAIN、DRAFT、CLARIFY、EMPTY。EXPLAIN 和 DRAFT 会返回 focusKey，后者仅表达回访意图，需要再调用草稿接口。CLARIFY 返回可继续追问的 queryId，此时 summary 为 null。GET /api/workspace 提供 scope、channels、history、drafts、tasks、intentMode、dataAgentEnabled、checks、today。GET /api/queries/{id}/evidence/531 返回 customer、filters、verified、source、checksum 与 lines，明细包含 date、orderId、line、productKey、units、amount。
