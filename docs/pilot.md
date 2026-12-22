# 单台私网主机试点与回滚

[返回项目](../README.md) · [Compose 配置](../deploy/pilot.compose.yaml) · [版本切换脚本](../deploy/pilot.py) · [本地模拟恢复测试](../eval/pilot_test.py)

这里只交付配置和演练步骤。离线、本机兼容模型和外部 HTTPS 地址已做本地配置检查。未创建云资源，未推镜像，未运行云端容器，未调用收费模型。Linux 主机上的镜像拉取、卷权限和回滚仍需在授权试点中验证。

## 试点范围和停机条件

以已有的阿里云 ECS 私网 Linux 主机为例，Docker Engine 与 Compose v2 预装完成，有权限拉取已审核镜像，状态盘可持久保存。仅用于单实例演示。容器限制为 2 CPU、2 GiB 内存，作为试验起点。业务入口只映射主机 127.0.0.1，访问通过现有 VPN 或堡垒机的本地转发。无需在安全组开放 8082 或 18082。数据源为公开微软样例，生产 CRM 和 DataAgent 默认为关闭。

先选一位经理、一位销售和一位分析员，约定由经理人工复核 10 份名单。金额、顺序、权限和草稿客户必须全对。同一草稿的重复确认应返回一个任务编号。遇到跨组织读取、金额错误或错客草稿，停止写入和试点，保存审计，先核对再决定回滚。记录每次答对、澄清、失败与回退，分开比较离线与模型模式的耗时和成本。实际收益需有人工流程对照和客户签收。

## 在开发机只检查配置

从仓库根目录操作。`check` 使用无效样例摘要校验 Compose 展开和参数，不需要启动 Docker 服务，也不会拉取镜像。不要拿样例摘要上线。

```powershell
$env:PILOT_IMAGE='example.org/channel-insights@sha256:'+('a'*64)
python deploy/pilot.py check localcheck --root .state/check
$env:PILOT_INTENT_MODE='openai'
$env:PILOT_MODEL_URL='http://host.docker.internal:18183/v1'
$env:PILOT_JSON_SCHEMA='true'
python deploy/pilot.py check localmodel --root .state/check
$env:PILOT_MODEL_URL='https://model.example.org/v1'
$env:PILOT_JSON_SCHEMA='false'
python deploy/pilot.py check external --root .state/check
python eval/pilot_test.py
```

恢复测试使用真实临时文件和模拟 Compose 命令。它检查版本目录未覆盖、历史状态复制、显式回滚、启动失败后重启旧版，以及本地模式不挂载外部密钥。它没有验证真实容器的数据迁移。

## 授权后在试点机准备

只在已有隔离主机、审批完成且准备好镜像摘要后执行以下步骤。由运维在主机私有配置目录完成账号和权限准备。目录与状态文件均不可放入源码仓库或 Pages。

```sh
# 在专用 Linux 管理会话中，以可设置 UID 的账号执行
install -d -m 0700 /srv/channel-pilot
python3 eval/accounts.py east lead MANAGER ALL --file /srv/channel-pilot/accounts.json
python3 eval/accounts.py east rep SALES BIKE --file /srv/channel-pilot/accounts.json
python3 eval/accounts.py west observer ANALYST VAR --file /srv/channel-pilot/accounts.json
chown 10001:10001 /srv/channel-pilot/accounts.json
chmod 0400 /srv/channel-pilot/accounts.json
export PILOT_IMAGE='替换为已批准的镜像仓库路径@sha256:实际的64位十六进制摘要'
export PILOT_INTENT_MODE=offline
python3 deploy/pilot.py check r1
python3 deploy/pilot.py activate r1
```

脚本固定 Compose 项目名为 `channel-pilot`。激活前读取镜像摘要，拉取镜像，通过文件锁串行化操作。状态目录属于 UID 10001，配置和账号以只读方式挂载。等待公开健康检查返回 UP，未登录的工作区须返回 401。验证通过后更新 `/srv/channel-pilot/active.json`。登录并检查以下结果，不能只检查进程存活。

1. 经理的全渠道榜首为 167，切换到专业自行车店变为 531。切换降幅，逐笔检查两期金额和分母。
2. 专业店销售请求 ALL 仍限 BIKE，访问 VAR 被拒绝，无法打开经理的旧记录。分析员只能查看授权渠道，没有草稿操作。
3. 点击第二名，再说“就给这家安排回访”。客户和订单应匹配。保存后用旧版号确认会被拒绝。确认当前版本后记录任务 ID。
4. 通过组织经理查看审计。检查状态盘可用容量、容器重启次数、延迟、未授权请求和回退比例。升级后再次核对原任务 ID。

## 切换模型

离线配置不发送问题。切换模型会发送原文，须先确认问题可以发送到该地址。外部模型的服务端密钥由运维独立提供到 `/srv/channel-pilot/model/channel.openai.key`，文件仅允许容器运行用户读取，目录需可遍历。Spring 从只读 configtree 挂载中读取，密钥不写入脚本、镜像或版本文件。只放所需密钥，配置目录内其他文件同样可能被 Spring 解释为配置。切换回离线或本地主机模型时，脚本选用空目录，避免传出原来的外部密钥。

| 变量 | 同机 llama.cpp | 云模型或私网 HTTPS 兼容服务 |
| --- | --- | --- |
| PILOT_INTENT_MODE | openai | openai |
| PILOT_MODEL_URL | http://host.docker.internal:18183/v1 | 使用获准的 HTTPS 兼容根路径，含 /v1 |
| PILOT_MODEL | local-qwen | 服务上实际可用的模型名 |
| PILOT_JSON_SCHEMA | true | 默认 false，确认支持后再开启 |
| PILOT_TIMEOUT | 秒数，默认 90 | 按预算与服务响应设置 |
| PILOT_INPUT_PRICE / PILOT_OUTPUT_PRICE | 未填时实际推理费用未知 | 每百万词元人民币价格，按实际合同填 |

Linux 的 host-gateway 是容器到主机的网关。仅监听主机 127.0.0.1 的 llama.cpp 通常无法直接访问。应使用仅容器网段可达的受控转发或内网代理，避免在公网开放推理服务。若经 HTTPS 反向代理访问工作台，设置 `PILOT_TLS=true` 以使用安全 Cookie。通过本地转发访问 HTTP 回环时保留 false。`PILOT_PORT` 是主机回环端口，默认 18082。

在设置好对应变量后，用新版本名先 `check` 再 `activate`。查询中核对 `intent.provider`、模型名、词元、回退及实际结果。服务存活不能证明模型可用。按所有调用费用、机器、存储、网络、人工复核和运维开销之和除以通过校验的分析数，比较每次有效分析成本。

## 切回前一版

切换版本先冻结编辑。脚本停止旧服务，复制完整状态目录到新版本，旧目录原地保留。新服务就绪检查失败会尝试恢复原配置并核验登录门槛。若回滚容器也无法启动，保持入口关闭，检查镜像、磁盘和日志。不要并行挂载同一个文件 H2。

激活后如出现业务误判，先保存新目录及新增任务清单，确认冻结写入，核对旧版镜像摘要与原模型、端口配置。经负责人确认接受旧状态快照后再执行，例如回到 r1。

```sh
export PILOT_IMAGE="$(cat /srv/channel-pilot/r1/image)"
export PILOT_INTENT_MODE=offline
python3 deploy/pilot.py rollback r1 --accept-snapshot
```

回滚后新版本期间的记录仍在新目录，不会自动合并回旧库。人工核对新增、撤回和已确认的任务，避免重复登记。账号文件和模型密钥由管理员独立维护，不随数据库回滚。旧目录是本机恢复点，还需另行安排异盘备份、恢复演练和保留期。
