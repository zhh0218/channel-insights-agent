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

本次模型的 SHA-256 为 `061b54daade076b5d3362dac252678d17da8c68f07560be70818cace6590cb1a`。关闭思考输出是为了让接口收到干净的结构化回答。温度为 0，单并发。即便参数相同，模型版本、推理引擎、硬件或聊天模板变化也可能改变输出。以自己重跑的记录为准。

## 第二步　用浏览器跑真实查询

在仓库根目录执行 `.\start.cmd -LocalModel`。访问 [浏览器工作台](http://127.0.0.1:8082/)。如需避开另一个进程，可加 `-Port 8083` 并访问相应端口。启动后先检查 `/api/workspace` 的 `intentMode`，再从每轮查询的 `intent.provider` 查看是否实际完成推理。`fallback` 代表请求失败后由规则接手。只看榜单正确，无法证明模型真实参与。

本地配置来自 [application-localqwen.properties](../src/main/resources/application-localqwen.properties)，不携带云端密钥。只对有自然语言输入的查询调用模型。首页初始化没有输入，可能显示规则查询。每次提交仍由参数校验、权限控制和金额复核保护。

## 第三步　对比实际运行结果

本机针对 [LocalModelIT](../src/test/java/io/channel/LocalModelIT.java) 执行了一次完整测试。使用真实 Spring 应用上下文、独立内存工作区、业务查询与本机模型。下面是一次运行的模型耗时与词元记录，用于理解调用链。它们不能代表服务承诺。

|问题要点|模型分类|最终渠道|模型耗时 ms|输入 / 输出词元|
|---|---|---|---:|---:|
|全渠道降额前五|QUERY|ALL，首位 167|250|301 / 14|
|只看专业自行车店|QUERY|BIKE，首位 531|143|296 / 15|
|第一名为什么不买了|EXPLAIN|BIKE，证据来自 531|138|295 / 15|
|切到增值经销商前三|QUERY|VAR，返回三家|114|301 / 14|
|为首位客户安排回访|DRAFT|VAR，出现起草意图|116|297 / 15|

最后一轮只验证意图，不允许模型代替经理确认。浏览器也另行验证了前 3 轮。模型从未输出榜单金额。

```powershell
# 已有 JDK 17+ 与 Maven 的环境
mvn -B -ntp "-Dtest=LocalModelIT" test

# 用启动脚本准备过的便携工具时，可在专用窗口运行
$env:JAVA_HOME="$env:TEMP\channel-agent-kit\jdk17.0.21_1"
& "$env:TEMP\channel-agent-kit\apache-maven-3.9.11\bin\mvn.cmd" -B -ntp "-Dtest=LocalModelIT" test
```

上面两条构建路径任选其一。如果脚本复用了已有 JDK，则保留那个 JAVA_HOME。此测试为显式启用，常规 `mvn clean verify` 不会假设你运行了模型。

## 第四步　用失败案例检查你的解释

小模型最初将“第一名为什么不买了”分为 CLARIFY。后端有明确关键词规则，即使页面显示正确解释，模型仍可能判断失败。调整 [IntentClient.java](../src/main/java/io/channel/IntentClient.java) 中对已有榜单指代的说明，加入不同措辞的示例。测试直接断言模型动作、词元和查询结果，禁止把回退当成通过。

本机模型负责语义提取。可选的 Spring AI Alibaba DataAgent 是独立服务，协议匹配测试与模型实测属于两组实验。复核外部结果时需要独立配置服务地址、Agent 标识和授权。参见 [实施细节](implementation.md)。停止模型前可先退出应用，再执行 `.\start.cmd` 回到规则模式。
