# 用本机模型重跑，观察哪些判断交给了模型

本实验使用 [Qwen3-1.7B 的官方 GGUF 权重](https://huggingface.co/Qwen/Qwen3-1.7B-GGUF) 和 [llama.cpp 推理服务器](https://github.com/ggml-org/llama.cpp/blob/master/tools/server/README.md)。服务只监听 127.0.0.1。这个环境里使用的模型别名是 `local-qwen`。日志中的 `openai` 表示兼容接口类型，本实验没有向公网模型发送业务请求。

## 第一步　启动模型

已准备好本机学习目录时，双击相邻 `Agent-Lab` 文件夹内的 `00-Start-Qwen.cmd`。等待命令行出现模型加载完成的提示，保持该窗口打开。另开 PowerShell 运行下列检查。

```powershell
Invoke-RestMethod http://127.0.0.1:18183/health
(Invoke-RestMethod http://127.0.0.1:18183/v1/models).data | Select-Object id
```

健康检查应为 ok，名称应为 local-qwen。若端口已被其他服务占用，先确认正在运行的模型。不要把任何云服务的真实密钥填入本地演示。

**换电脑时如何重建。** 从 [llama.cpp b13604](https://github.com/ggml-org/llama.cpp/releases/tag/b13604) 获取对应平台的运行包。本次 Windows 电脑用的是 Vulkan x64 版本，下载后解压到 `llama` 目录。把模型页中的 `Qwen3-1.7B-Q8_0.gguf` 放在同级目录，模型文件约 1.83 GB，不随仓库分发。在该目录运行如下命令。显存不足时将 `-ngl auto` 改成 `-ngl 0`，推理速度会变慢。

```powershell
Get-FileHash .\Qwen3-1.7B-Q8_0.gguf -Algorithm SHA256
.\llama\llama-server.exe -m Qwen3-1.7B-Q8_0.gguf --host 127.0.0.1 --port 18183 --alias local-qwen --reasoning off --jinja -c 8192 -np 1 -ngl auto --seed 42 --no-ui
```

两个项目同时演练时，可为模型另选一个没有占用的端口，启动应用和测试的终端也设置 `$env:PILOT_MODEL_PORT='18283'`。本次独立测量使用 18283 和应用端口 18212。单独演练保持默认 18183 即可。

本次模型的 SHA-256 为 `061b54daade076b5d3362dac252678d17da8c68f07560be70818cace6590cb1a`。关闭思考输出是为了让接口收到干净的结构化回答。温度为 0，单并发。即便参数相同，模型版本、推理引擎、硬件或聊天模板变化也可能改变输出。以自己重跑的记录为准。

## 第二步　用浏览器跑真实查询

在仓库根目录执行 `.\start.cmd -LocalModel`。访问 [浏览器工作台](http://127.0.0.1:8082/)。如需避开另一个进程，可加 `-Port 8083` 并访问相应端口。启动后先检查 `/api/workspace` 的 `intentMode`，再从每轮查询的 `intent.provider` 查看是否实际完成推理。`fallback` 代表请求失败后由规则接手。只看榜单正确，无法证明模型真实参与。

本地配置开启严格 JSON Schema。若手动指定 OpenAI 兼容地址，应同时设 `MODEL_JSON_SCHEMA=true`，并确认服务支持。普通云端兼容地址默认使用 JSON 对象模式。配置来自 [application-localqwen.properties](../src/main/resources/application-localqwen.properties)，不携带云端密钥。只对有自然语言输入的查询调用模型。首页初始化没有输入，可能显示规则查询。每次提交仍由参数校验、权限控制和金额复核保护。

## 第三步　对比实际运行结果

本机针对 [LocalModelIT](../src/test/java/io/channel/LocalModelIT.java) 执行了一次完整测试。使用真实 Spring 应用上下文、独立内存工作区、业务查询与本机模型。下面是一次运行的模型耗时与词元记录，用于理解调用链。它们不能代表服务承诺。

|问题要点|模型分类|最终渠道|模型耗时 ms|输入 / 输出词元|
|---|---|---|---:|---:|
|全渠道降额前五|QUERY|ALL，首位 167|4232|424 / 30|
|只看专业自行车店|QUERY|BIKE，首位 531|271|419 / 27|
|第一名为什么不买了|EXPLAIN|BIKE，证据来自 531|245|418 / 27|
|切到增值经销商前三|QUERY|VAR，返回三家|260|424 / 30|
|为首位客户安排回访|DRAFT|VAR，出现起草意图|206|420 / 27|

最后一轮只验证意图，不允许模型代替经理确认。这一组 JDK 17 测量中的首个请求包含较长的首轮等待。排名金额由本机 SQL 计算。

```powershell
# 已有 JDK 17+ 与 Maven 的环境
mvn -B -ntp "-Dtest=LocalModelIT" test

# 用启动脚本准备过的便携工具时，可在专用窗口运行
$env:JAVA_HOME="$env:TEMP\channel-agent-kit\jdk17.0.21_1"
& "$env:TEMP\channel-agent-kit\apache-maven-3.9.11\bin\mvn.cmd" -B -ntp "-Dtest=LocalModelIT" test
```

上面两条构建路径任选其一。如果脚本复用了已有 JDK，则保留那个 JAVA_HOME。此测试为显式启用，常规 `mvn clean verify` 不会假设你运行了模型。

## 第四步　按场景验证 32 条表达

给模型应用使用新工作区。另开一个终端，在仓库根目录运行。

```powershell
$env:STATE_DIR='./.state/model-evaluation'
$env:CHANNEL_SCOPE='ALL'
$env:CHANNEL_ACCOUNTS_FILE=''
.\start.cmd -LocalModel -Port 18212
```

另开窗口执行下面的命令。仅对自己启动的本机模型运行。`--model` 允许向当前配置的模型发起实际请求，不能误用于收费端点。

```powershell
python eval/dialogue.py --port 18212 --model --repeats 2 --out .state/qwen.json
```

[逐题记录](local-runs.json)区分两种路径。模型组合开发题 40/40，其他表达 24/24。原始动作与最终业务动作一致的分别只有 32/40、14/24，合计 46/64。输入 27,100 词元、输出 1,874 词元，64 次均收到可解析模型提议。没有设置每百万词元价格，推理估算为 null。不能据此断言算力免费。两组采用同一已加载引擎、单并发、各自预设父状态，回放不产生额外推理。

**复盘一轮。** 查找“第二家能给我看看对应的订单明细吗”。模型给出 QUERY，程序根据名次和交易明细改为 EXPLAIN。再看“只看仓储渠道，就给刚才那家安排回访”。模型给出 DRAFT，程序发现新渠道会清空旧客户，要求重新指明。第一种偏差来自模型漏掉了动作，第二种情况还涉及模型无法看到的父状态。动作一致率无法代表原始模型在完整上下文中的准确率。

### 没有模型时复验决策

停止测试用的 18212 服务后运行 `python eval/replay_proposals.py`。脚本临时启动打包的 JAR 和只在本机监听的 HTTP 替身，依次交给应用 32 条已保存的首轮提议，并核对模型字段、最终排名、证据、草稿和回放调用次数。它不需要 llama.cpp，不能用来报告新的推理时间和模型准确率。端口冲突时可传 `--port` 和 `--fixture-port`。

## 第五步　用失败案例检查你的解释

小模型最初将“第一名为什么不买了”分为 CLARIFY。后端有明确关键词规则，即使页面显示正确解释，模型仍可能判断失败。调整 [IntentClient.java](../src/main/java/io/channel/IntentClient.java) 中对已有榜单指代的说明，加入不同措辞的示例。测试直接断言模型动作、词元和查询结果，禁止把回退当成通过。

扩展到六个槽位后，最初的 JSON 对象模式在 40 个开发题请求中出现了 10 次回退。一次实际返回的 basis 包含中文说明和 QOQ，无法映射到 Java 枚举。开启 JSON Schema 并调整字段说明后，格式问题消失，意图错判仍需本地业务校验。规则和模型组合在这批已知题上的业务结果相同，不能宣称模型带来了增益。

本机小模型负责意图提议。独立 Spring AI Alibaba DataAgent 的 [RESULT 实验](dataagent-lab.md)使用另一套 4B 模型和嵌入模型，不能与本页的 1.7B 词元及耗时合并。停止模型前可先退出应用，再执行 `.\start.cmd` 回到规则模式。
