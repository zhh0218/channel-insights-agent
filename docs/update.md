# 在本地改源码，再同步到 GitHub

[本仓库](https://github.com/zhh0218/channel-insights-agent) · [在线沙盘](https://zhh0218.github.io/channel-insights-agent/) · [自动测试与发布记录](https://github.com/zhh0218/channel-insights-agent/actions) · [回到教程](learn.md)

## 1. 先确认你在哪一份代码里

本机交付目录名是 `channel-insights-agent`。请用 VS Code 或 IntelliJ 的“打开文件夹”选中这个仓库，单独打开终端。上一级目录里可能有其他项目。执行下列命令，检查路径、远端和当前分支。项目自己的主分支是 `main`。

```powershell
git rev-parse --show-toplevel
git remote -v
git status -sb
git log -1 --oneline
```

`origin` 应为 `https://github.com/zhh0218/channel-insights-agent.git`。若在另一台电脑从零开始，请先选择一个新位置，运行 `git clone https://github.com/zhh0218/channel-insights-agent.git`，再进入克隆出的文件夹。已经有本地仓库时直接在原地修改，避免把一个仓库套进另一个仓库。

## 2. 找到要改的本地、模型或展示入口

|想改变什么|从哪里动手|如何看效果|
|---|---|---|
|本地业务与查询|`src/main/java/io/channel/` 与 `src/main/resources/sql/`|重新构建，访问 8082|
|指标表达式与多轮决策|`Metric.java`、`Planner.java`、`Queries.java`|先改独立期望，再跑指标矩阵、焦点和回放测试|
|登录与授权|`Accounts.java`、`SessionGuard.java`、`Access.java`、`Store.java`|`python eval/accounts_http.py --browser`|
|本地工作台|`src/main/resources/static/`|使用 `.\start.cmd -Rebuild` 重打包|
|本地模型|`IntentClient.java` 与 `application-localqwen.properties`|模型已运行时执行 `.\start.cmd -LocalModel`|
|公开静态练习|`showcase/index.html`、`app.js`、`style.css`|双击 HTML 或本地预览后推送|
|演示录屏|`showcase/demo.mp4`|录制本地应用后替换，检查首页按钮|
|DataAgent 结果对照|`DataAgent.java`、`DataAgentRows.java`|先跑协议测试，真实联调见[实验说明](dataagent-lab.md)|
|试点与回滚|`deploy/`|[仅本机检查](pilot.md#在开发机只检查配置)|
|教程和面试资料|`docs/` 和 `README.md`|用编辑器预览或推送后在仓库查阅|

GitHub Pages 发布的是 `showcase/` 目录。其业务数据由 `eval/export_showcase.py` 生成，来自公开样例。若你修改了业务口径，必须同步检查在线练习的计算和说明。只更新后端不会自动把 Python 或 Java 进程部署到互联网上。想把真实服务放到公网，需要另做运行资源、身份验证、数据隔离、审计与费用控制。

## 3. 动手完成第一次改动

先在干净的主分支同步。如果 `git status` 提示有未提交修改，先查看并保存自己的改动，避免覆盖。创建自己的功能分支。

```powershell
git switch main
git pull --ff-only
git switch -c codex/first-practice
```

第一次可以只改在线练习里的一句提示。例如把首页中的“增长来自哪些客户？”换成自己的说法。用浏览器打开 `showcase/index.html`，检查桌面和窄屏，依次测试渠道切换、证据、草稿、确认、去重。然后跑本地服务测试。

```powershell
.\start.cmd -BuildOnly
# 使用已经配置的 Java 17+。若系统默认是旧 JDK 可指向启动脚本下载的版本
$jdk="$env:TEMP\channel-agent-kit\jdk17.0.21_1\bin\java.exe"
if (Test-Path $jdk) { $env:JAVA_COMMAND=$jdk }
python eval\acceptance_http.py
python eval\accounts_http.py
python eval\pilot_test.py
git diff --check
git status --short
git diff -- showcase/index.html
```

改动指标或多轮解析时，另开全渠道离线实例，使用新的 `STATE_DIR`，防止测试记录混入日常工作区。对正确端口执行下面的命令。首次核验需要下载微软公开样例和 DuckDB 依赖。

```powershell
uv run eval/check.py
uv run eval/matrix.py --port 8082
python eval/semantic_matrix.py --port 8082
python eval/dialogue.py --port 8082 --repeats 2 --out .state/new-rules.json
python eval/export_showcase.py
git diff --stat -- showcase/sales.js
```

更改静态界面时补跑[浏览器验收](implementation.md#浏览器验收)，更改模型方案时在本地服务上运行[无回退的专项测试](local-model.md)。`docs/local-runs.json` 是一次历史测量的摘要，保留当时的模型和测试条件。重跑后应核对失败和修复记录，勿直接改写旧结果。

有红色异常就先定位原因。第一次操作只暂存实际修改过的文件。旧分支已有同名时改用新名字。这里以改首页为例。

```powershell
git add -- showcase/index.html
git diff --cached --stat
git diff --cached
git commit -m "Clarify the interactive demo introduction"
git switch main
git pull --ff-only
git merge --ff-only codex/first-practice
git push origin main
```

如果团队设置了主分支保护，可以将功能分支推上去再提 PR。若快进合并失败，先看 `git log --all --graph --oneline -12`，保留两边的修改再解决冲突。不要直接强推。遇到误提交，在确认范围后用 `git revert <提交编号>` 新建一笔反向提交，再复测并推送。

## 4. 看懂发布结果

1. 打开 [Actions](https://github.com/zhh0218/channel-insights-agent/actions)。`test` 在干净的 Linux 环境构建镜像并运行 Java 测试。它检查容器健康状态，再取出同一个 JAR 做独立 HTTP 和账号验收，并运行浏览器、原始样例、指标矩阵、对话回归与试点配置检查。`publish` 在主分支自动测试通过后更新 Pages。
2. `git rev-parse HEAD` 与 `git ls-remote origin refs/heads/main` 的提交号应该一致。它说明源码已同步。Pages 还要等部署任务完成，再打开在线地址强制刷新。
3. 程序运行数据、原始缓存、模型权重、虚拟环境和个人凭据不属于提交内容。遇到登录提示，通过 Git 自带的凭据管理器登录自己的 GitHub，不要把密钥写进远端 URL、README 或截图。
4. 如果修改了公共样例数据，先重跑 `eval/check.py` 与导出工具，再看差异。外部来源和许可也要随之更新。仓库中保存的测试结果和视频代表录制时的版本，实际改过流程后需要重新验证。
