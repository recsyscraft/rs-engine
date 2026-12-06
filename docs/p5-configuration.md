# 配置生命周期与开发重载

应用使用 ConfigSource → ConfigLoader → ConfigValidator → ServingSnapshot。
ConfigSource 支持 classpath 和本地目录，将本次加载所需 JSON 字节固定后解析；Loader 使用临时目录复用严格解析器，结束后清理。
所有场景、实验、Launch、链、Processor 和 Renderer 引用校验成功，才通过一个 volatile 引用发布完整快照。
初次加载失败终止启动；后续失败保留旧快照并记录 CONFIG_REJECTED，健康状态继续 READY。
/health 的 READY 表示完整配置引用已校验，不表示外部服务健康。

RecommendationService 在请求入口固定快照，之后分流和计划选择都用它。发布不会改变在途请求；
已选定的 EngineInput、ChainPlan、Renderer 和节点配置继续执行旧版本，旧快照由 GC 回收。
单独调用 ChainFactory.loadConfig 或 TrafficSplitter.reload 不会更新 HTTP 服务；这些是解析器/直接调用适配能力。
Spring 的 Processor 与 Renderer 注册表启动时固定，新增代码需要重启。

## 开发入口

默认 rsengine.reload-enabled=false，开发接口不注册。仅在本机开发时显式启用：

```bash
java -jar target/rs-engine-1.0-SNAPSHOT.jar \
  --server.address=127.0.0.1 \
  --rsengine.reload-enabled=true \
  --rsengine.scenes.config-path=/absolute/path/config \
  --rsengine.chain.config-path=/absolute/path/config/chains

curl -X POST http://127.0.0.1:8080/development/config/reload
curl http://127.0.0.1:8080/development/config
```

配置根目录包含 scenes.json 与其引用的实验子目录，chains 路径可独立设置；可从 src/main/resources 复制 JSON 开始。
classpath 也可重复加载，但打包资源不会随着源文件修改而变化，本地目录适合演示。
开发入口没有鉴权，不应在公共网络或生产启用；
POST 不接受自定义路径，只重读启动时指定的位置。成功返回 200/PUBLISHED，失败返回 400/REJECTED 和仍在使用的版本。
同时调用会串行加载。重载不会重新读取 application.yml 中的预算、字段白名单或开关。

修改配置时先完成文件更新再调用重载。读取多文件不构成文件系统事务；不要在加载过程中继续编辑。
生产若需原子切换配置目录，应由外部发布工具提供一致的配置包。

## 版本语义

正常响应 meta.config_versions 和开发版本接口提供：

| 字段 | 含义 |
| --- | --- |
| content_version | 按逻辑路径排序，对本次完整配置 JSON 原始字节计算 SHA-256；相同字节在不同实例一致 |
| release_version | 每次成功加载的本机 UUID；重复加载相同内容也生成新值，不是跨实例版本 |
| published_at | 本机发布 UTC 时间；用于观测，不用于跨实例排序或判断内容一致 |
| traffic / chain | 原有子配置本机加载标识，正常响应保留；跨实例比较请使用 content_version |

内容摘要不包含绝对路径、实例 ID、临时目录或发布时间。JSON 空白、未使用的配置文件也计入完整目录内容，
因此等价 JSON 不保证同摘要。它不是签名，也不覆盖代码或 application.yml。
失败不更新上述版本。响应中的版本属于该请求捕获的快照，即使请求结束前已发布新配置。
Renderer 不得更改这些关键元数据，框架会检查。

## 兼容发布演示

每次 POST 都完整加载并校验；以下步骤每步均是可独立使用的配置。

1. 新增 next.json，name=next；保留旧链。重载成功后，再将默认参数或实验的 chain 改为 next 并重载。
2. 删除旧链前，先清除所有场景默认参数、Launch 和实验中的旧链引用，重载成功；然后删除旧链文件并再次重载。
3. 清退实验前，先把要保留的算法参数更新到无条件 Launch，重载；观察空参数对照继承新基线，最后移除已退出实验并重载。

例如 algo_base 配置 params={}，Launch 的 recall_count 从 200 改为 250，
对照仍归属 algo_base，但最终值变成 250，Source 来自 Launch。空对照继承基线，不会冻结历史配置。
algo_deep 若显式设置 recall_count=300，则继续覆盖 Launch；先确认清退后应使用 250，再移除实验。
清退实验后强制 exp=algo_base 会返回 UNKNOWN_EXPERIMENT，不伪造归属。

不存在的链、Renderer、无效节点、坏区间、错误 JSON、未知/重复结构字段和场景引用均不能发布；
即使该实验当前条件不匹配或桶没有流量，其声明的执行引用也必须有效。

验收覆盖 ConfigLifecycleTest、ConfigReloadIntegrationTest，并保留原 HTTP/执行回归：
错误重载回退、首次失败、引用拒绝、旧请求跨重载、跨实例内容摘要、重复发布、兼容增删链、空对照继承新 Launch 和默认关闭入口。
