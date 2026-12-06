# RS Engine：推荐系统在线引擎教学项目

中文 | [English](README.en.md)

Java / Spring Boot 实现的 Traffic Splitter 与推荐执行框架。
从稳定实验分流、不可变执行链到电影召回和排序，用一个可运行的例子解释推荐服务如何工作。

## 五分钟运行

需要 JDK 11 或 17。Maven Wrapper 固定 Maven 3.9.9，第一次运行会下载构建工具和依赖。

```bash
./mvnw verify
java -jar target/rs-engine-1.0-SNAPSHOT.jar --spring.profiles.active=demo
```

Windows 使用 `mvnw.cmd verify`。启动后：

```bash
curl 'http://localhost:8080/recommend?uid=u_1&limit=3'
curl 'http://localhost:8080/recommend?uid=u_1&limit=3&debug=true&exp=movie_personalized'
curl 'http://localhost:8080/recommend?uid=u_1&limit=3&debug=true&exp=movie_popular'
curl 'http://localhost:8080/health'
curl 'http://localhost:8080/version'
```

内置 10 用户、50 电影、418 条合成评分。先过滤全部已评分记录，再召回、确定性排序，最后按 limit 裁剪。
u_1 在个性化策略的前两位为《侏罗纪公园》《银翼杀手》；热门策略首位为《低俗小说》。
u_1 只剩 7 部未评分电影，limit=20 如实返回 7 部。分数是教学规则融合分，不是模型预测概率。

普通响应是 `code/message/data/meta`；只有 `debug=true` 才附带参数、来源、实际实验、版本、节点事件与分数解释。
教学 demo 开启服务端 debug 开关；普通启动默认关闭。 online 开发、测试环境需显式配置 `rsengine.debug-enabled=true`，生产默认关闭。手动 exp/chain/renderer 还必须带 debug=true。

```bash
# 输入错误：400 / INVALID_REQUEST
curl 'http://localhost:8080/recommend?limit=0'
# 缺少 debug=true 的强制实验：403 / DEBUG_DISABLED
curl 'http://localhost:8080/recommend?exp=movie_personalized'
# 未知实验：400 / UNKNOWN_EXPERIMENT
curl 'http://localhost:8080/recommend?debug=true&exp=missing'
# 两路内存源并行召回，顶层 debug 中含 recall_events
curl 'http://localhost:8080/recommend?uid=u_1&scene=movies_multi&limit=3&debug=true&exp=multi_control'
```

默认 GET/query 与 POST/form 可用，JSON POST 返回 415。Trace 通过 X-Trace-Id 关联；request_id 由服务端生成。
/health 表示服务配置完整引用已通过校验；/version 从构建元信息读取服务版本。

## 已实现、简化与后续

| 范围 | 当前能力 |
| --- | --- |
| 实验框架 | 条件 Launch、Domain/Layer 半开区间、typed 参数与 Source、空对照、稳定分桶及强制调试 |
| 执行框架 | Spring 单例 Processor、只读节点配置、正向调用/反向回栈、短路、错误传播 |
| 统一出口 | SUCCESS/DEGRADED/FAILED、候选校验、字段白名单、limit、Renderer 元数据检查 |
| 配置生命周期 | classpath/本地目录、完整引用校验、统一快照、失败保留旧配置、默认关闭的开发重载 |
| 电影教学示例 | 完整已评分过滤、内存热门/类型偏好召回、简单确定性打分、分数解释 |
| RecallManager | 多源并行、每源有界线程池、独立超时、静态/实验配额、去重、多来源分数、过滤、滑动窗口熔断 |
| MovieLens online | 画像及特征 gRPC、GBDT 预测 gRPC、Redis / ES / Milvus 召回、Top 200 与 genre 软惩罚重排 |

无需外部服务即可运行电影 demo。普通启动不带 profile 时，仍是 demo/related 两个框架占位场景，不返回电影候选。
同步节点预算采用协作检查，不承诺强制中断；RecallManager 超时取消也是尽力而为，在线 gRPC 客户端已设置独立 deadline。
配置重载不改变启动时的代码、数据或应用开关。这里没有模型训练、真实效果评估、曝光反馈或生产配置管理平台。

## 文档与阅读顺序

- [电影数据、规则、实验与热更新示例](docs/p6-movie-demo.md)
- [HTTP、响应与日志契约](docs/p4-runtime.md)
- [配置版本、发布顺序与重载](docs/p5-configuration.md)
- [新增 Processor、节点配置、包依赖与回栈](docs/development.md)
- [框架语义与完整配置参考](docs/framework.md)
- [多源召回接口与扩展](docs/recall-manager.md)
- [测试与构建指南](CONTRIBUTING.md)
- [v1 Schema、示例及迁移](docs/contracts/v1/README.md)

下表对应 [recommender-articles 的架构系列](https://github.com/recsyscraft/recommender-articles/tree/main/zh/architecture)。

| 文章 | 本项目阅读位置 |
| --- | --- |
| 10 在线系统总览 | 服务边界、单服务 demo 与后续服务接入 |
| 11 流量调度 / 16 实验框架 | RecommendationService、TrafficSplitter、experiments.framework |
| 12 实时推荐引擎 | engine 的 ChainPlan、Execution、Processor、统一出口 |
| 13 多路召回 | recall 的 RecallManagerProcessor、RecallSource 与电影内存适配 |
| 14 排序 | demo MovieRank 为简化规则；online Ranking 使用 GBDT gRPC |
| 15 重排 | Variety 保持原算法，完整专题后续处理 |

## 验证与交付

```bash
./mvnw verify
python3 scripts/demo_smoke.py
```

启动检查需要 Python 3.11，只用标准库，自动启动本机随机端口并清理进程。
CI 配置覆盖 Linux/macOS/Windows JDK 11，以及 Linux JDK 17，运行测试、打包和同一启动检查。

项目采用 [MIT License](LICENSE)。第三方 Wrapper 与样例数据各自保留原授权，见 [第三方说明](THIRD_PARTY.md)。

MovieLens 1M 在线节点、服务启动与验证见 [在线接入指南](docs/p8-movielens-online.md)。online 默认使用 Redis 热门召回，完整 Docker 部署开启 Elasticsearch 标签与 Milvus 向量召回。

### Reader debug 接口

服务端开关开启且请求 `debug=true` 时，额外返回顶层 `user_profile`（本次使用的召回画像，无画像为 `{}`）和现有结构化 `debug`。

最终返回的 `data.items[].debug` 可包含 `recall_sources`（全部命中源）、`recall_scores`（各源原始分数）和 `ranking`。`ranking` 包含 `model`、`prediction`、`fallback`；模型成功预测时还包含 `features`，为特征名到实际 FP32 输入值的映射。热度降级使用 `model=popularity_fallback`、`fallback=true`，省略 `features`，其 prediction 不代表 GBDT 分。未执行对应阶段时省略相应字段；没有任何诊断字段时省略 item debug。demo 继续使用 `debug.movie_demo` 解释分数。

普通请求不返回画像和诊断数据；关闭服务端开关时请求 debug 返回 `403 DEBUG_DISABLED`，reader 可去掉 debug 参数重试一次。
