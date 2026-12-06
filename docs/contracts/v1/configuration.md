# 配置契约 v1

JSON Schema 2020-12 校验字段与类型。配置加载器在发布前验证跨文件引用、区间关系、注册名及业务规则。

## 1. 文件组织和共同规则

```text
scenes.json
exp/
  default.parameters.json
  root.entry.json
  launch.general.json
  launch.newuser.json
  layer.exclusive.json
  layer.ranking.json
  layer.ui.json
chains/
  default.json
  alternative.json
```

示例在本目录 examples。引用保存标识名，不保存任意文件路径：launch.general → launch.general.json，layer.ranking → layer.ranking.json。文件名与声明 name 一致；简式 Launch 的名称由引用决定。default.parameters.json 是直接参数 Map，不放 schema_version，避免将版本当成参数。

root 和 Layer 可省略 schema_version，声明时必须为 1。Chain、scenes 仍须声明 schema_version=1。结构未知字段拒绝。params 的键与节点的业务 config 是扩展点，分别用参数表/Processor 自己的 schema 校验。未支持的 enable、start_time、expire_time、sub_chains 不静默忽略。

标识字符为字母/数字/下划线/点/连字符，首字符不能是点或连字符，长度 1..128；额外语义禁止“..”，禁止路径分隔符。名称区分大小写。文件引用固定在该配置源边界，不允许路径逃逸。

在一个场景中：Domain 名唯一；Layer 名唯一且只允许一个位置引用（Launch 或一个 Domain）；所有普通实验和 Launch 配置载体实验名唯一。不同场景可以独立复用名称。Layer 数组和实验数组的声明顺序具有语义，不改成无序 Map。

## 2. 参数文件与来源

parameters.schema.json：对象，各值只支持非 null 的 String/Boolean/有限 Number，不支持 List/Map。保留键 uid、user_id、scene、limit、exp、debug、trace_id、request_id 不允许出现在参数 Map；chain/renderer 可以作为有效服务端执行参数。

default.parameters.json 为必需文件，可为空对象；有效 chain 至少在默认参数中给出通用值，可被 Launch/实验覆盖。Launch 保存实际业务键，不加 default_ 前缀。代码默认值不作为文件配置 Source。

同名覆盖按 default → Launch 声明顺序 → 普通 Layer 声明顺序。多个 Launch 或独立普通 Layer 重名告警，不阻止发布；同一 Layer 的不同实验使用相同键是正常情况，不报成层间冲突。strict 可作为将来显式选项，v1 默认不启用。

冻结快照和 Parameters，值及 Source 原子地随本次合并更新。未来支持嵌套值必须另定版本和覆盖单位，不能先做隐式深合并。

## 3. root.entry.json

使用 root.schema.json：

| 字段 | 必需/规则 |
| --- | --- |
| schema_version | 可选，若声明则为 1 |
| domain_hash_base | 整数 1..2147483647 |
| domain_hash_seed | 非空字符串或整数，整数按十进制文本参与哈希 |
| launch_layers | 有序唯一引用数组，可以为空 |
| domains | 非空数组；对象只有 name、bucket_start、bucket_end、layers |
| domains[].layers | 有序唯一普通 Layer 引用数组，可以为空 |

Domain 区间均为 [bucket_start,bucket_end)，要求 0 <= start < end <= domain_hash_base，无重叠、无空洞并完整覆盖 [0,base)。按区间排序校验覆盖，但普通 Layer 执行按其声明顺序。Domain 无准入 conditions；业务场景先选，人群准入在 Launch/Layer 上表达。

原有嵌套 Domain 不进入 v1 基础 schema。未来高级扩展可以另加明确版本；不能将旧嵌套配置静默压平。P1 迁移时给出不支持字段错误，不破坏已经明确保留的其他实验参数兼容路径。

## 4. Layer 与 Launch

使用 layer.schema.json：name、hash_base、hash_seed、experiments 必需；conditions 可省略，省略或 {} 为全体准入。

Experiment 必需 name、bucket_start、bucket_end、params；owner、description 可选。禁止 Experiment 条件。hash_base 与 seed 类型和 root 一致。普通层 experiments 可以为空，用于结束实验而保留层配置。

普通层区间为半开且不重叠，允许未分配空间；不要求流量总量 100%。0 长度、负数或越界拒绝；停用实验从显式区间列表移除，其他实验区间不重新累加。没有实验的 Layer 不产生 assignment。

Launch 额外语义：

1. 由 root.launch_layers 的引用位置确定角色。可直接声明 params，conditions 可省略。文件结构见 launch.schema.json。
2. 兼容旧式 Layer 配置，其中 experiments 必须恰好一个，范围覆盖整个 hash_base。
3. 条件匹配后合并基线参数，来源为 LAUNCH_LAYER。
4. Launch 不分桶，无 UID 也能匹配，不产生实验 assignment，也不可作为强制实验目标。

无条件 Launch 与条件 Launch 可以同时匹配，后者覆盖前者。若希望业务基线仅针对某人群，只修改该 Launch 的条件，不能配置两个互斥基线“实验”来代替。

## 5. 条件

conditions 是 Map，所有条件 AND：

- String 是正则完整匹配；"*" 保留为通配符；无效正则在加载时拒绝。
- {"op":"<","value":3} 是数值条件，op 支持 <、<=、>、>=、==、!=，value 是有限 JSON Number，不接受字符串数字。
- 请求属性缺失不匹配，即使规则是 "*"；省略整个规则才表示不限制该属性。
- 非数值/NaN/Infinity 的属性不匹配。

Layer 在分桶之前统一准入。强制调试的普通实验绕过目标层的准入；Launch 仍按正常条件应用。条件读取分流前固定属性，不读取刚合并的业务参数。

## 6. 分桶稳定性与统计

Java 使用 UTF-8 Murmur64A 与非负取模。Domain 哈希输入为 uid+domain_hash_seed，普通 Layer 为 uid+hash_seed。同一 Domain 的普通层使用相同 seed 时，加载会告警。

seed、分桶范围、Domain 路由和准入资格的变更可能影响分组。普通 Layer 使用 UID 分流。

放量使用保留旧区间的两端扩张，例如测试 [0,100)→[0,500)，对照 [9900,10000)→[9500,10000)。分母是所在 Domain 内符合条件的流量，不是所有请求。未命中桶、不符合条件的流量不加入对照。

所有真实命中均保留 assignment，即使 params={} 或其参数被后层覆盖。Launch 不产生 assignment。强制请求记录 forced，并从正式效果统计排除；AA 的在线指标验证不属于 schema 校验。

## 7. Chain

chain.schema.json：schema_version、name、renderer、processors 必需。文件名为 name.json；renderer 必须是注册名称。processors 是非空对象数组，每个节点包含 name 和 config，即使 config 为空也写 {}。

config 是节点独立 JSON 对象，可以嵌套；timeout_ms 是大于 0 的整数，省略表示不声明独立预算，仍受全局 Deadline。其他键由该 Processor 校验，不能把 unknown config 键都宣称有效。JSON树在发布前深度冻结，受支持 null 的规则由业务 schema 说明。

首版同一 Chain 不允许重复 Processor 注册名，节点身份为 Chain 名+索引。按声明顺序正向调用，反向回栈顺序相反，短路不自动等于失败。节点 config 不写共享 Processor 字段，不作为实验参数来源。

示例 default 的 Variety→Default 为框架调用/回栈示例，Default 是终端占位；它不生成候选。alternative 用于展示服务端链选择。timeout_ms 已执行协作式预算检查，不会硬中断同步代码。

processor_params/sub_chains 不进入 v1；需要哪些业务参数就列在最终 Parameters 的参数表中，需要哪些节点静态配置就放到对应 config，不自动复制旧共享 Map 给每个节点。

## 8. 场景与发布

scenes.schema.json：schema_version、default_scene、scenes；每个场景声明 name、experiment_path、max_limit。默认场景必须存在，名称唯一。experiment_path 为相对该配置源根目录的目录，不能绝对路径或逃逸；classpath/file 根由应用配置选择，不由请求指定。

应用先选择场景，再执行该场景的实验分流。一个场景的 root 不是另一个场景的 Domain。HTTP 缺失 scene 使用默认值，显式未知不回退。

每次构建完整引用集，语法和语义都通过再冻结并发布；默认/Launch/所有实验可能引用的 chain/renderer 都要验证，不只验证本次命中路径。任意失败保留旧版本，初次失败不能启动。

配置热更新可分步兼容发布：先新增链再发布引用，先清引用再删除链；实验发布先同步目标人群的 Launch 再清退实验，并记录评估截止点。每个请求固定分流与执行所需快照版本，发布不改变在途请求。内容版本与本机发布实例号区分，多个服务实例不承诺同时切换。

## 9. schema 的边界

6 份 schema 可验证类型、必需字段、未知结构字段、数组唯一引用和参数保留键。它们不能自动验证 start<end、Domain 全覆盖、旧式 Launch 单实验全桶覆盖、跨文件名字一致、同 Domain 重复 seed、Processor 注册及完整链引用。加载器校验这些跨字段和跨文件规则。同一 Domain 的普通层重复使用 seed 时，加载器记录告警。

## 10. 节点配置校验

Chain v1 对象节点、深度冻结、Processor/Renderer 自动注册和业务 validateConfig 已实现。
timeout_ms 为框架键，要求正 JSON 整数；校验后不传入业务 validateConfig，但保留在 getNodeConfig() 中。
当前内置 Variety/Default 没有声明业务节点键，接受空业务 config；其已有实验参数消费路径保持。
嵌套 null 在配置复制层允许，由具体 Processor 决定能否接受。节点预算由执行框架检查。

结构未知字段、旧 processor_params/sub_chains、未知组件引用与重复 Processor 拒绝发布。
发布前校验所有场景的默认参数、Launch 和普通实验中的 chain/renderer 引用。

## 11. 应用边界配置

rsengine.request-budget-ms 默认 1000，为正整数；节点 timeout_ms 也要求正整数，子节点预算受父节点和全局剩余预算限制。
rsengine.input-fields 默认为空，与固定协议键构成输入白名单；新增条件/业务输入需显式声明，不开放 request_id/trace_id/user_id。
rsengine.output-fields 默认 title,genres,year；id/score 是固定输出字段，不能声明为扩展字段或从候选 fields 覆盖。
rsengine.debug-enabled 默认 false。请求 debug=true 但服务端关闭返回 403。
/health 返回服务的配置就绪状态。外部服务状态不在该端点的检查范围内。
