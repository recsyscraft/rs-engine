# 框架语义与配置参考

## Java 版执行流程

```text
HTTP :8080/recommend?uid=u_1&scene=demo
  → RsEngineController：HTTP 参数适配
  → RecommendationService：保留原始输入，验证教学调试覆盖
  → TrafficSplitter：先选择 ScenePolicy
      → 场景独立的 MultiLayerExpFramework
      → 默认参数 → 条件匹配的 Launch → Domain → 普通 Layer
      → TrafficResult：typed 参数、Source、assignment、版本
      → String.valueOf 写回 Request（兼容旧 Processor）
  → RecommendationService：按有效参数选择 ChainPlan / Renderer
  → ChainHandler.handle(EngineInput)
      → ExecutionContext：固定 typed 输入，单请求可变业务数据
      → Processor → ExecutionOutcome → ResponseFinalizer
      → Renderer（协议 DTO）→ DeliveryLogger
  → ResponseEntity：UTF-8 JSON 与明确 HTTP 状态
```

处理链、工厂、处理器、渲染器、场景注册器和应用服务由 Spring 管理，通过构造函数注入。
请求数据和场景配置实例按需创建。默认链仅包含 VarietyProcessor；related / experimental
链使用 DefaultProcessor，展示路由与链切换，不生成业务候选。

## 配置与运行

`rsengine.chain.config-path` 默认 `classpath:chains`；
`rsengine.scenes.config-path` 默认 `classpath:`，该根目录下必须有 `scenes.json`。
两者支持外部文件目录，初始化失败终止启动。旧的 `rsengine.exp.config-path` 不再作为应用配置入口；
外部配置迁移时，在场景根目录新增 scenes.json，再通过 experiment_path 相对引用实验目录。

```json
{
  "schema_version": 1,
  "default_scene": "demo",
  "scenes": [
    {"name": "demo", "experiment_path": "exp", "max_limit": 100},
    {"name": "related", "experiment_path": "exp-related", "max_limit": 50}
  ]
}
```

scene 缺失使用默认场景；显式空串或未知名称报错，不回退。场景先于 UID 分桶选定，
不同场景可复用实验名。所有场景完整构建成功才发布，失败保留原场景集合。
limit 若提供，必须在 1..max_limit 范围内；默认 20，统一出口按 limit 裁剪，候选不足如实少返回。

```text
mvn test
mvn spring-boot:run
GET http://localhost:8080/recommend?uid=u_1
GET http://localhost:8080/recommend?uid=u_1&scene=related
```

普通请求使用有效参数中的 chain / renderer；renderer 仅在配置缺失时采用链默认值。
未知服务端引用返回错误。参数 algo_deep 覆盖 chain=experimental，可以从诊断中看到链切换。
客户端手动传 chain、renderer、exp 必须同时满足服务端 `rsengine.debug-enabled=true`
和请求 `debug=true`；默认开关关闭。开启后可请求：

```text
GET /recommend?uid=u_1&debug=true&exp=algo_deep
GET /recommend?uid=u_1&debug=true&exp=algo_deep&chain=default
```

响应采用 code/message/data/meta，正常请求不包含 debug；错误仅返回 code/message/request_id/trace_id。
输入错误为 400，调试禁用为 403，不支持的方法/响应媒体/正文媒体分别为 405/406/415，
配置或执行/渲染错误为 500，未就绪为 503，预算耗尽且无有效降级为 504。
完整响应示例与扩展方式见 [运行说明](p4-runtime.md)。

日志使用 SLF4J + Logback，由 Spring Boot 管理依赖版本；级别配置在 application.yml。

## 包划分

| 包（org.recsyscraft.recommender 下） | 职责 |
| --- | --- |
| application | Spring 装配、HTTP 适配、RecommendationService |
| contracts | 只读参数、来源、归属和中立 TrafficResult |
| traffic | 场景选择、TrafficSplitter、请求条件适配 |
| engine | ChainPlan/ChainNode、EngineInput、执行上下文和扩展接口 |
| experiments.framework | 多层实验、条件、分桶、配置加载 |
| configuration | 固定配置字节、完整引用校验、统一快照发布与版本 |
| demo | 仅 demo profile 的内存电影数据、召回、打分和教学诊断 |
| model / processors / renderers | 业务数据与扩展实现 |

Engine 和 Renderer 不依赖实验配置实体，也不通过 Request 的 experiment_result 隐式属性取分流结果。
TrafficSplitter 不做语言归一化。单实验框架的 init/reload/split(Request) 仅保留给直接调用方，
HTTP 在请求入口捕获 ServingSnapshot，从同一版本分流并选择计划；开发重载与版本语义见 [配置生命周期](p5-configuration.md)。

## 实验配置 v1

默认文件是 `default.parameters.json`，入口是 `root.entry.json`。root 声明
`domain_hash_base`、`domain_hash_seed`、`launch_layers` 和 `domains`。seed 可用非空字符串或整数。
实验配置可省略 `schema_version`，声明时须为 1。引用 `launcher` 对应 `launcher.json`。
当前启动示例见 `src/main/resources/exp`。旧 `bucket_flow`、`launcher_layers`、
`diversion_type`、Domain 条件/嵌套和未知结构字段会被拒绝，请按 [迁移表](contracts/v1/migration.md) 更新外部配置。

Launch 文件直接声明 `params`，可选 `conditions`。旧式配置仍可使用一个覆盖 `[0, hash_base)` 的实验承载参数。
条件匹配后，无 UID 也可应用基线。Source 为 LAUNCH_LAYER，不产生 A/B 实验归属。多个匹配 Launch 按声明顺序覆盖。

普通 Layer 先统一检查条件，再按 UID 分桶。同一层符合条件的用户至多命中一个实验；
层内桶允许空洞，未命中保留基线。空参数的显式对照组仍有实验 ID，其他基线流量不自动计入对照。
顶层 Domain 区间必须无重叠、无空洞、完整覆盖 100%。

```json
{
  "schema_version": 1,
  "name": "algo_layer",
  "hash_base": 100,
  "hash_seed": "algo_seed",
  "conditions": {"country": "US|CA", "user_age_days": {"op": "<", "value": 3}},
  "experiments": [
    {"name": "algo_deep", "bucket_start": 0, "bucket_end": 5, "params": {"recall_count": 300}},
    {"name": "algo_control", "bucket_start": 95, "bucket_end": 100, "params": {}}
  ]
}
```

这是普通层配置示意，替换启动示例时还需保证引用及名称一致。所有范围是半开区间 `[start,end)`，
零长度和越界拒绝。扩量可向两端保留旧范围地扩张，删除实验不重新累计其他区间。
稳定性前提包括 UID、Domain 路由、seed/base 与准入资格不变。

条件为 AND，字符串用正则完整匹配，`*` 匹配存在的任意属性；缺失属性不匹配。
数值条件支持 `< <= > >= == !=`。非法操作符、非有限阈值和非法正则在加载时拒绝。请求属性无法解析为有限数值时，该条件不匹配。
HTTP 请求要使用示例里的属性，需显式配置 `rsengine.input-fields=country,user_age_days`。默认没有额外业务字段。
Experiment 独立条件、随机分流、生命周期字段等不属于 v1。层间同名参数告警，后层按顺序覆盖值及 Source。

`exp=algo_deep,ui_new` 支持同 Domain 不同 Layer 的强制调试，绕过目标层准入和哈希；
Launch 仍按正常条件应用。未知名、Launch 配置载体名、重复/空元素、同层多个目标或跨互斥 Domain 目标拒绝整次分流。
未知名返回 UNKNOWN_EXPERIMENT，冲突列表返回 INVALID_FORCED_EXPERIMENTS；失败不写回 Request。
强制请求标记 forced，不参与正式效果统计。服务端调试开关与 HTTP 错误状态见上文。

`SplitResult` 保存 typed Parameters、最终 Source、完整普通实验列表、不可变 assignment、Domain 与桶、版本及 forced 标志。
强制 assignment 桶号为 null，不伪造自然命中；Source 不替代完整归属。受控 debug 包含 assignments、domain、domain_bucket 和 forced；
meta.experiment_ids 始终记录实际普通实验归属。

重载先严格解析（含重复 JSON 键/尾随内容）、校验并冻结，再通过 volatile 发布；失败保留旧版本，在途请求继续旧快照。
子配置版本标识本机加载；完整快照另记录内容摘要、发布 UUID 和发布时间，见 [配置生命周期](p5-configuration.md)。公开参数 API 只允许不可变、非 null、有限标量，禁止保留身份键与可变容器。

Java 哈希保留 UTF-8、固定种子 97 的 MurmurHash64A 和非负 `floorMod`；root 输入为 UID+root seed，
普通层为 UID+seed，不要求与 C++ 一致。固定样本分布和跨层联合检查属于工程回归，不代表已完成线上 AA。

## 核心代码测试

运行 `mvn test` 执行全部测试。除实验框架和 HTTP 集成测试外，还覆盖：

- `WorkflowTest`：正向/回栈、短路、错误传播、异常计时、节点上下文恢复和 Renderer 错误。
- `ChainFactoryTest`：v1 解析、节点参数类型、旧格式拒绝、整目录失败回退及旧计划继续执行。
- `ChainPlanTest`：嵌套 Map/List 深度只读、输入副本、同一单例跨链并发配置隔离。
- `ComponentRegistryTest`：Spring 自动收集、只读注册器、非法名称及冲突启动失败。
- `ContractExamplesIntegrationTest`：整套文档配置通过真实应用装配运行。
- `RequestTest`：请求、POST、实验配置的参数优先级，分层参数和数值回退，元数据隔离。
- `VarietyProcessorTest`：分类惩罚、滑动窗口、重排数量限制、跳过规则、图文视频分离、媒体保底、维度隔离和并发个性化参数隔离。
- `RendererTest`：JSON 数据类型、转义、命中数、调试信息、空结果及版本信息。

处理链各阶段的非零返回码向上游传播，失败统一渲染为错误 DTO，丢弃部分候选。
链配置完整构建并深度冻结后才发布，失败保留旧计划；同一链禁止重复 Processor 注册名或实例。执行按索引推进，不再按实例查找后继节点。
多样性重排中的用户画像参数属于单次请求，各惩罚维度分别记录累积值。

## 实验参数类型

Experiment 的配置参数使用 `Map<String, Object>`，不保存来源；默认参数同样只保存配置值。
分流结果中的 `Parameters` 保存 `Map<String, Object>` 和每个参数的 `ParamSource`，覆盖时同时更新值和来源。
JSON 配置中的参数保留字符串、整数、浮点数和布尔值类型，仍要求参数值为非 null 标量。
`Parameters.getValue(key)` 返回 Object，缺失参数返回 null。

`TrafficSplitter.split` 继续使用 `String.valueOf(value)` 将结果参数写入 Request，
`SplitResult` 保留原始类型和来源的只读快照，写回请求不会修改快照。

## Typed Engine 输入

`Parameters` 是实验内部合并容器；跨模块使用不可变 `ParameterSnapshot` 和只读 `ParameterView`。
`getString/getInt/getDouble/getBoolean(key, fallback)` 仅在键缺失时使用 fallback；类型错误和有损整数转换报错。
新 Processor 从 `context.getParameters()` 读取 typed 值，旧代码仍可从 Request 读取 String。

`EngineInput` 固定本次 TrafficResult、不可变 ChainPlan、Renderer 和输入副本。Context 的
`getOriginalParameters()` 是分流前客户端输入，`getParameters()` 是配置合并结果，
`getExecutionOverrides()` 是教学调试覆盖；后续 Processor 改写 Request 不会改变这些数据或选定的链和 Renderer。
`getAssignments()` 返回完整普通层归属，和最终 Source 分开。
JsonRenderer 通过中立 DTO 输出这些诊断，链名位于 meta.chain，计划版本位于 meta.config_versions.chain。

## Chain 节点配置与扩展

每个 name.json 必须使用 v1 对象节点格式，文件名与 name 一致；未知结构字段和旧格式明确拒绝。

```json
{
  "schema_version": 1,
  "name": "default",
  "renderer": "json_renderer",
  "processors": [
    {"name": "variety_processor", "config": {}},
    {"name": "default_processor", "config": {}}
  ]
}
```

config 是节点独立配置，和实验业务 Parameters 分开，不再支持 processor_params / sub_chains。
配置支持 JSON 标量、嵌套 Map/List，发布时防御性复制并深度冻结；嵌套 null 是否有效由 Processor 校验。
ChainPlan / ChainNode 没有运行时 setter。重新加载不会修改在途请求已持有的旧计划。
计划版本标识本机一次整目录加载；HTTP 使用统一 ServingSnapshot，另提供完整内容摘要、发布 UUID 和时间。

新增 Processor/Renderer：继承扩展类、加 @Component，并提供唯一的 getName() 注册名。
注册器自动收集 Bean，空名称、非法名称和冲突使启动失败；移除了运行时手工注册。
名称同时用于配置及 NodeInvocation，Variety 统一为 variety_processor，算法保持原样。

新 Processor 的 validateConfig(Map) 校验业务节点键与类型；默认实现拒绝任何业务配置键。
框架先校验 timeout_ms 为正 JSON 整数，再将它从业务校验输入中移除。
现有 Variety/Default 支持空业务节点配置；Variety 原有参数仍由 Request/实验业务参数提供。
业务校验仅校验数据，不应把节点参数存到单例字段。

process 中从 context.getNodeConfig() 读取当前节点配置，从 getNodeInvocation() 读取名称、索引和节点 ID。
通过 callNextProcessor(context, result) 调下游，返回后恢复本节点上下文；不调用下游即短路。
节点 ID 为 链名:索引，计时以该 ID 记录，包含下游耗时。无活动节点时读取节点配置报错。
timeout_ms 已作为节点协作式预算，与父节点和全局剩余预算取最小值；不会硬中断同步代码。

旧 Chain、RequestRewriter 和隐式选链的 ChainHandler.handle(Request, Response) 已删除。
执行入口仅接收 EngineInput；预处理放应用层或明确 Processor。

