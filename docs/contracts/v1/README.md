# rs-engine v1 契约

本目录记录当前 Java 加载器和 HTTP 接口使用的配置契约。JSON Schema 用于验证单文件结构，运行时另行校验跨文件引用、桶区间及发布一致性。

- Launch 文件直接声明 `params` 和可选 `conditions`。条件匹配即合并基线，无需 UID，来源为 LAUNCH_LAYER。旧式单个全桶实验配置仍可读取。
- 普通 Layer 先准入再按 `uid + hash_seed` 分桶。层内桶区间允许空洞，只有显式对照实验命中才产生对照归属。
- 实验参数按默认值、匹配的 Launch、命中的普通实验依次覆盖，同时更新来源。参数来源与实验归属分别记录。
- 调试请求需显式启用服务端调试。HTTP 业务条件属性需通过 `rsengine.input-fields` 显式声明。
- 开发重载校验并发布完整配置快照。重载失败时继续使用上一份配置，操作见 [配置生命周期](../../p5-configuration.md)。

## 交付文件

| 文件 | 用途 |
| --- | --- |
| [api-and-module-contracts.md](api-and-module-contracts.md) | HTTP、错误、参数优先级、模块输入输出与候选模型 |
| [configuration.md](configuration.md) | 字段、语义校验、Launch/分桶/Chain/场景规则 |
| [migration.md](migration.md) | 旧配置和接口的迁移说明 |
| schemas/*.schema.json | JSON Schema 2020-12；根入口、普通实验层、Launch、参数、链和场景 |
| examples/ | 完整的实验、场景和链配置示例 |

实验示例中的 ranking_multiplier、recall_count 和 ui_style 用于展示参数覆盖与来源。电影推荐的可运行示例见 [电影推荐演示](../../p6-movie-demo.md)。
