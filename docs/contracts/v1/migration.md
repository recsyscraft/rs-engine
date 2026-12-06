# 当前实现 → v1 迁移表

状态：P0 定稿，P1–P4 实验、场景、节点、统一出口和 HTTP 协议迁移已完成。P5 已完成完整跨配置发布管理，P6 提供电影 demo，P7 提供可复现构建与交付文档。

| 当前项 | 目标项/行为 | 阶段 |
| --- | --- | --- |
| root.hash_base/hash_seed | domain_hash_base/domain_hash_seed；非空 String seed | P1 |
| launcher_layers | launch_layers，有序引用 | P1 |
| name.layer.json | 引用 name → name.json；Launch 可直接声明 params | P1 |
| default.params.json 可缺省 | default.parameters.json 必需；P5 应用加载要求非空有效 chain | P1 |
| default_algo_type 等 | 与覆盖参数使用同一真实键；业务基线放 Launch | P1 |
| Launch 使用普通随机/UID选择 | 条件匹配后直接合并 params，无 UID 可生效。旧式全桶实验配置仍可读取 | P1 |
| Launch Experiment 进入命中列表 | 不进入 A/B 归属，Source 为 LAUNCH_LAYER | P1 |
| bucket_flow 累加、包含结束端点 | bucket_start/bucket_end 显式半开区间 | P1 |
| Domain 总量仅校验不超额 | 完整、无重叠、无空洞覆盖 | P1 |
| 普通 Layer 条件仅正则 | 增加 {op,value}；缺失属性不匹配，"*" 只匹配存在属性 | P1 |
| DIV_RANDOM | v1 基础配置不支持；迁移需选择稳定 UID，不静默替换旧随机实验 | P1 |
| Domain 条件/嵌套 Domain | 基础 v1 拒绝；场景条件迁到路由，人群条件迁 Layer；不能自动压平 | P1/P2 |
| 层间参数重名拒绝 | 按序覆盖并告警，值/Source 同步 | P1 |
| exp 单实验且受准入限制 | 列表、独立调试语义；同层/跨域冲突拒绝，目标绕过准入 | P1，手动覆盖入口控制 P2，输出控制 P4 |
| 任意字段静默忽略 | schema 版本必需，未知结构字段拒绝 | P1/P3 |
| Controller 串联隐式 experiment_result 属性 | RecommendationService + 明确 typed 输入 | P2 |
| 客户端必须 chain | 配置中的 chain 默认值；仅教学调试允许覆盖 | P2/P4 |
| 无多场景入口 | scenes.json，场景先于 Domain 路由 | P2 |
| String 写回 Request | 保留；增加 typed 读取，不立即删旧读取路径 | P2 |
| processors 字符串数组 | [{name,config}]，config 必需对象 | P3 |
| processor_params 全链共享 | 手动按语义拆到节点 config 或业务 Parameters | P3 |
| sub_chains 仅存储 | 基础 v1 拒绝，不宣称已有嵌套调度 | P3 |
| 可变 Chain/手动注册/legacy | 冻结计划、只读 Bean 注册器、删除旧实现 | P3 |
| String 响应/错误 HTTP 200 | UTF-8 JSON DTO、明确 HTTP 错误分类 | P4 |
| 所有响应默认 debug | server debug-enabled + 请求 debug=true，业务输出白名单 | P4 |
| query/form 多值隐式取值 | 重复键拒绝；仍保持 GET/form POST | P4 |
| /version 用版本 Chain | 独立端点 | P4 |
| 分别发布且无统一引用管理 | 兼容发布规则、全引用校验、开发重载 | P5 |
| root 示例 user_id | root 后续改成 uid；核心不增加别名 | P7/root 协调 |

## 连续桶迁移

只对当前按顺序连续分配的配置：起点是前面 bucket_flow 的和，终点=start+bucket_flow；终点不再减 1。验证此转换对原非零桶的 membership 等价，再手动规划两端扩量区间。初次调整区间会改变部分用户分组，应记录配置发布点，不能混为原实验继续。

flow=0 的配置不生成空区间，迁移时删除。若以前依赖零流量强制调试，需明确新方案；v1 不保留“正常无法命中的配置”这一隐含状态。Launch 必须只有一个覆盖全范围的实验，多实验 Launch 需手动合并业务基线，不能自动选择第一个。

## 教学参数迁移

新示例的 ranking_multiplier、recall_count、ui_style 用于覆盖/Source 演示，P6 才增加明确消费者。它们不是 Variety 参数名的替换承诺。电影业务和新闻样例隔离，当前 Variety 算法不在这次配置迁移中重写。

Processor 节点 timeout_ms 是框架预算，不与业务参数 timeout 混用。嵌套节点 config 可以保留结构，实验参数保持标量；不把任意旧 Map/String 自动转换成“更聪明”的深合并。

## 跨仓库协调，暂不修改 root

root/deploy 统一请求 uid 和响应契约；Features 定稿维度/顺序/genre 集合及数据 key；用户与电影向量采用同一可比较空间；过滤已评分集合不只依赖最近 20 条；模型标签与输出区分评分偏好和点击概率。这些是 P7/P8 对接事项，不在 P0 修改外部仓库或引入外部服务。

## 实施中的兼容原则

不同时维护两套默认配置语义；每阶段更新相关 src 配置、代码、测试和 README。中间阶段可按尚未迁移部分保留原格式，但必须明确新旧边界，不能自动猜测 schema。迁移完成后拒绝旧字段，提供清晰错误和本表链接。

分流错误不得交给 Engine 继续执行；未知实验不得回退到正常分流。旧 Request 字符串化业务读取是唯一明确保留的长期过渡路径，不扩展成所有旧协议都要兼容。

## P2 应用配置迁移

`rsengine.exp.config-path` 不再用于应用启动；改用 `rsengine.scenes.config-path` 指向包含 scenes.json 的根目录。
每个 Scene 的 experiment_path 相对该根目录引用实验目录。缺失 scene 走默认场景，未知/空 scene 不回退。
正常请求删除客户端 chain/renderer/exp；教学手动覆盖显式开启 rsengine.debug-enabled 并传 debug=true。

ParamSource、ExperimentAssignment、ParameterValues 移至 contracts 包；TrafficSplitter 和请求适配器移至 traffic 包。
实验内部 SplitResult 保留，应用/Engine/Renderer 使用中立 TrafficResult 与 ParameterView。
P2 当时保留旧响应；P4 已升级协议并默认隐藏诊断，见下方迁移说明。

## P3 Chain 与扩展迁移

所有链必须为 v1，声明 schema_version/name/renderer 和非空 processors:[{name,config}]；
文件名为 name.json。旧字符串数组、processor_params/sub_chains 与未知结构字段直接拒绝。

可变 Chain 被 ChainPlan/ChainNode 替代；当前调用入口为 ChainHandler.handle(EngineInput)，返回 ApiResponse。
执行不再传 Processor current，而是 execute(context,result) 开始，callNextProcessor / executeNext 向下推进。
getNodeConfig() 读取当前节点配置，父节点回栈时恢复，无活动节点时禁止读取。

新增扩展加 @Component，通过 getName() 提供稳定注册名；不再手动 registerProcessor/registerRenderer。
同名注册直接启动失败，Variety 名称统一为 variety_processor。validateConfig(Map) 只验证业务配置，
默认拒绝未知业务键；timeout_ms 由框架单独校验，实际预算控制已在 P4 实现。

旧 RequestRewriter、experiments.legacy、ElementRegistry/Nameable、ExpCommon、实验别名/类型/flow 与未用阶段结果已删除。
源码依赖这些旧 API 时明确迁移，不保留两套执行计划实现。文档完整 examples 现在可启动。

## P4 响应与扩展迁移

- ChainHandler.handle(EngineInput, Response) 改为 handle(EngineInput)，返回 ApiResponse；删除 engine.Response 和 ProgramVersionRenderer、chains/version.json。
- Renderer.render 接收 ExecutionContext / FinalizedResult，返回 ApiResponse，不自行创建 ObjectMapper、排序或改变下发集合。
- documents/debug/trace 改为 data.items/data.total/meta，错误不再使用 HTTP 200，也不返回部分候选。诊断仅在双重开关允许时输出。
- debug.chain / debug.chain_version 改为 meta.chain / meta.config_versions.chain；最终 Source 位于 debug.parameter_sources，实际归属位于 meta.experiment_ids 和 debug.assignments。
- 默认 limit=20，统一出口裁剪；输入只接受固定协议键与 rsengine.input-fields 声明字段，重复键、user_id 和 JSON POST 均拒绝。
- /version 和 /health 独立于链；节点 timeout_ms 现在执行协作式预算，未来客户端应主动使用剩余预算设置自身超时。
- ExecutionEvent 位于 contracts；Processor 非零返回和异常为失败，显式业务降级使用 Result.markDegraded(reason)，有效候选仍须通过统一出口。

回归覆盖正常/短路/降级/异常/预算、渲染与序列化边界、候选不变性、Trace、默认诊断关闭、媒体类型和方法错误。
业务接入方式见 [P4 运行说明](../../p4-runtime.md)。旧 HTTP 协议不保留双路径兼容；Request 的 String 参数写回继续保留。

### 普通层分桶升级

普通 Layer 的哈希输入从 `uid + name + hash_seed` 改为 `uid + hash_seed`。直接沿用原 seed 可能导致重新分桶。若要在升级时保留原有分组，将普通层的 seed 设置为原 Layer 名与原 seed 直接拼接的字符串，同时沿用原桶范围、准入条件和 Domain 路由。
