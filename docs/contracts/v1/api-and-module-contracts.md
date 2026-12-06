# HTTP 与模块契约 v1

本文描述 v1 HTTP 接口与模块约定。

## 1. 请求

路径保持 /recommend。首版支持 GET query 和 POST application/x-www-form-urlencoded；不新增 JSON body 支持，发送 JSON body 返回 415，而不是静默当成空请求。GET/POST 的有效输入语义一致。

| 字段 | 类型/默认 | 规则 |
| --- | --- | --- |
| uid | String，可缺失或为空 | 非空不自动 trim、不改变大小写；缺失/空串视为匿名。拒绝 user_id 别名，root 示例改用 uid |
| scene | String，缺失用 default_scene | 显式空串或未知场景为 400；场景选择不使用 UID 分桶 |
| limit | 十进制整数，默认 20 | 1..场景 max_limit，非法或越界 400；候选不足允许少返回，不补重复条目 |
| debug | true/false，默认 false | 请求 true 时需服务端 debug-enabled；未启用返回 403 |
| exp | 逗号分隔实验名 | 仅服务端 debug-enabled 且 debug=true 时允许；缺失表示正常分流，显式空值/空元素/重复名称为 400 |
| chain / renderer | 注册名 | 仅同上教学调试模式允许；不存在为 400；正常入口不得通过客户端决定执行计划 |
| country | String，可选 | 需通过 rsengine.input-fields 显式声明的条件属性；用于正则示例，不是授权凭据 |
| user_age_days | String，可选 | 需通过 rsengine.input-fields 显式声明的条件属性；无法解析为数值或缺失时，该数值条件不匹配 |

请求键区分大小写。同名字段重复、query/form 提供同名键均拒绝 400，避免多值取第一个造成歧义。字段名必须属于固定协议键或 `rsengine.input-fields` 白名单。额外业务字段默认为空。教学条件可来自请求；正式业务由可信画像/网关提供时，应用适配层替换来源。

Trace：读取 X-Trace-Id（1..64 字符，字母、数字、下划线、连字符）；非法值为 400，缺失生成 ID。服务始终生成 request_id，不接受客户端提供。重复 Trace header 拒绝。响应正文与 X-Trace-Id 返回有效 trace_id；出错时无法使用输入 trace 就生成新的，保证错误可关联。

示例：

```text
GET /recommend?uid=u_1&scene=demo&limit=20
GET /recommend?uid=u_1&debug=true&exp=ranking_test,ui_control&country=US&user_age_days=1
```

第二个示例需要启用服务端调试并显式配置 `rsengine.input-fields=country,user_age_days`。强制目标绕过对应普通层的准入和分桶，Launch 仍按条件匹配。

## 2. 参数读取与优先级

请求身份/scene/limit/调试字段不属于实验参数，配置中不得覆盖它们。条件输入在分流前固定，后续实验参数不能反过来改变当前请求准入。

有效业务参数：default.parameters → 按声明顺序的匹配 Launch → 选中 Domain 内按声明顺序的命中实验。后写值和 Source 同步覆盖；缺失业务键才可读 Processor 声明的代码兜底，不为代码兜底伪造 DEFAULT 来源。

正常 chain 取最终 Parameters.chain，必须存在并引用已发布计划；renderer 取最终 Parameters.renderer，未配置才取 Chain.renderer。缺失/无效的服务端引用是配置错误，不能悄悄采用请求中的 chain。调试覆盖在此之后应用，并在诊断 execution_overrides 单独记录，不篡改参数 Source。

节点 config 用于 timeout_ms 等节点固定配置，与业务 Parameters 分开；不做一份混合 Map 或隐式深合并。业务参数访问保持 typed；String 转换仅保留现有 Request 兼容写回，配置值覆盖该 Request 中同名业务键。不写入 uid/scene/limit 等保留键。

允许的参数值为 String、Boolean、有限 JSON Number（Java Integer/Long/Double 等），禁止 null/List/Map/任意 POJO。业务类型绑定有明确错误，不以 String.valueOf 结果作为 typed 输入。值的 getter、配置解析和字符串兼容 getter 分别定义，不改变既有 Processor 的默认值行为来冒充严格绑定。

## 3. 响应

成功 Content-Type: application/json，UTF-8；HTTP 200。Renderer 输出协议 DTO，不改变已通过统一出口的条目集合和顺序。

```json
{
  "code": "OK",
  "message": "success",
  "data": {
    "items": [{"id": "m_1", "score": 0.8, "title": "Demo Movie"}],
    "total": 1
  },
  "meta": {
    "request_id": "req_generated",
    "trace_id": "trace_generated",
    "scene": "demo",
    "chain": "default",
    "status": "SUCCESS",
    "forced": false,
    "experiment_ids": ["ranking_control", "ui_test"],
    "config_versions": {"traffic": "traffic_release_1", "chain": "chain_release_1"}
  }
}
```

这是协议示意，不是本目录数据的实际推理结果。total 表示当前响应条目数，不表示全库候选数。id 是不透明 String，score 为有限数值；业务 Renderer 可输出明确白名单字段。预留字段不能被 Document.fields 覆盖。正常成功空列表仍是 200/OK，不能据空列表判断失败。

显式降级结果仍为 HTTP 200，meta.status=DEGRADED 且带 degradation_reason；必须通过统一出口。预算耗尽且无有效降级为 504，不能把错误码映射成空列表成功。

debug=true 且服务端允许时，增加独立 debug 字段：parameters、parameter_sources、domain、assignments、execution_overrides、execution_events、original_parameters、process_ms。layer_outcomes 是尚未实现的可选诊断。默认响应不输出完整请求、query、内部地址或 Source。此处诊断允许教学细节，真实部署字段需白名单。

错误统一：code、message、request_id、trace_id，data 不返回部分结果，message 不含堆栈。错误元数据在外层，不冒充成功 meta。

| HTTP | code | 场景 |
| --- | --- | --- |
| 400 | INVALID_REQUEST | 请求类型、重复键、字段、范围非法 |
| 400 | UNKNOWN_SCENE / UNKNOWN_EXPERIMENT / INVALID_FORCED_EXPERIMENTS | 场景/调试实验无效或组合冲突 |
| 400 | UNKNOWN_OVERRIDE | 调试指定不存在的 chain/renderer |
| 403 | DEBUG_DISABLED | 调试请求未授权，或 exp/override 未显式 debug=true |
| 405 | METHOD_NOT_ALLOWED | 请求方法不支持 |
| 406 | NOT_ACCEPTABLE | 响应媒体类型不支持 |
| 415 | UNSUPPORTED_MEDIA_TYPE | POST 不支持的正文协议 |
| 503 | NOT_READY | 配置尚不可用；初始错误配置正常应导致启动失败 |
| 500 | CONFIGURATION_ERROR | 已发布配置存在无效服务端引用等不变量破坏 |
| 500 | EXECUTION_FAILED / RENDER_FAILED | 执行或渲染失败且没有有效降级 |
| 504 | DEADLINE_EXCEEDED | 预算耗尽且无有效结果 |

输入先验证，再场景选择，再配置/分流，再执行，避免错误分类依赖偶然的空配置。/version 与健康入口独立，不要求走推荐分流。

## 4. 模块契约

以下字段用于描述模块间传递的信息。

| 边界对象 | 最小字段/规则 |
| --- | --- |
| NormalizedRequest | uid、scene、limit、requestId、traceId、固定条件属性；原始请求只供显式诊断 |
| ScenePolicy | scene、实验配置引用、maxLimit；名称确定路由，禁止当成 Domain |
| Parameters | 只读 Map<String,Object> 与 Map<String,ParamSource>；所有配置值都带最终 Source |
| ParamSource | type=DEFAULT/LAUNCH_LAYER/EXPERIMENT；DEFAULT 无 layer/exp；LAUNCH_LAYER 仅 layerName；EXPERIMENT 两者都有 |
| SplitResult | Parameters、实际 assignment 列表、Domain 选择、trafficVersion、forced；失败不能作为可执行有效结果 |
| Assignment | domainName、layerName、expName、bucket(Integer，可空)、forced；仅真正的普通层实验命中 |
| LayerOutcome | 可选诊断：MATCHED/INELIGIBLE/UNALLOCATED/ANONYMOUS；不作为实验 ID |
| EngineInput | NormalizedRequest、Parameters、assignment、选定 ChainPlan 与版本；一个请求固定引用 |
| NodeInvocation | 节点身份/索引、只读节点 config、单请求 Context；不修改单例 Processor 字段 |
| ExecutionOutcome | SUCCESS/DEGRADED/FAILED，候选、原因、阶段事件；正常短路不等于降级 |
| FinalizedResult | 已校验的实际下发集合和顺序、元数据；Renderer 只做协议映射 |

forced assignment 的 bucket=null，因为并非自然哈希命中，不伪造桶号。强制目标决定所属 Domain，非强制的其他层继续正常准入与分流。参数 Source 和实际归属独立：空参数对照与被后层覆盖的实验仍保留 assignment；Launch 只提供基线参数，不加入 assignment，也不能通过 exp 强制选择。

强制集合中未知名、重复名、同层多实验、跨 Domain 目标均拒绝整次请求；不允许先应用部分目标再报错。多场景可以重用实验名，但名称在一个场景的普通实验与 Launch 配置载体中唯一；查找限定当前场景。

匿名正常分流保留默认/匹配 Launch，不进入 UID Domain；有合法强制目标时可走指定 Domain 并标记 forced，其他普通 UID 层不分桶。配置与结果中分别保留匿名事实和 forced 标志，不靠单个枚举推断全部状态。

## 5. 候选、画像和下游边界

候选的稳定最小语义是 id:String、score:有限数值、fields:受控业务字段；电影 movie_id 在业务适配层映射 id。模型 prediction、多目标 objective、重排调整分在业务模型中有明确名称，不能反复覆盖一个 score 后丢失解释信息。

候选的 fields 可包含受控 JSON 对象/数组，与实验 Parameters 只支持标量是两回事。出口拒绝重复 ID/非法结构，具体电影数据与过滤策略由 Processor 提供。候选是单请求拥有的可变业务结果，不得直接修改共享缓存或配置对象。

UserProfile 是业务模型，不将新闻字段或电影特征硬编码成 Engine 必需字段。预留召回来源/各源分数、模型/特征版本、generationId、原请求及特征引用；暂不定义完整推理 Tensor 协议，不提前实现特征服务器。

跨服务客户端传递 trace、模型/特征版本与剩余预算，失败产生明确状态。特征顺序由后续统一元数据定义，不能依赖 Map 迭代顺序。实际下发不是曝光；Delivery Log 与 Feature Log 的具体实现留后续服务接入。

execution_events 按节点完成顺序记录 nodeId/name/status/inclusiveMs/selfMs；inclusive 包含下游，self 排除下游，不能把 inclusive 累加当总耗时。
候选字段使用 Map/List 表示 JSON 对象/数组，拒绝任意 POJO、循环结构及超过 64 层的结构，出口深度复制冻结。
协作式预算及扩展钩子的现行行为见 [运行说明](../../p4-runtime.md)。
