# RecallManagerProcessor

以配套文章 zh/architecture/13-recall.md §2.6、§3 为依据，将多路召回抽象、并行调度、超时、熔断、配额、去重和轻量过滤接入现有 Chain。
电影 demo 使用内存召回源。online profile 支持 Redis 热门召回及可选的 Elasticsearch 标签、Milvus 向量召回。

## 运行示例

```bash
./mvnw verify
java -jar target/rs-engine-1.0-SNAPSHOT.jar --spring.profiles.active=demo
curl 'http://localhost:8080/recommend?uid=u_1&scene=movies_multi&limit=3&debug=true&exp=multi_control'
curl 'http://localhost:8080/recommend?uid=u_1&scene=movies_multi&limit=3&debug=true&exp=preference_only'
```

movies_multi 运行 recall_manager → movie_rank，内存 movie_preference_source 和 movie_popular_source 并行。
默认电影 movies 场景继续使用 单路 Processor，两者共享 immutable MovieDataset。
preference_only 实验通过 typed boolean 禁用热门源、integer 配额调整偏好源，不需要把嵌套对象放进实验 params。

## 注册源与节点配置

实现 RecallSource 并注册 Spring Bean。getName 唯一且合法，未知源在 Chain 发布前拒绝。
接口为 `List<RecallItem> recall(RecallRequest request) throws Exception`。

RecallRequest 复制原始输入、typed 参数/Source 与排除集合，并提供本源的 size、Deadline、剩余预算和 Trace/Request ID。
不同于文章示意的可变 ExecutionContext，这里只读输入避免 worker 写入 Request/Result/节点上下文产生竞争。
源应使用 request.getSize() 设置后端 topK，并使用 remainingBudgetMillis() 设置真正的客户端超时。
size=0 或 enabled=false 时不会启动源。MDC 在 worker 中设置并在结束时恢复。

RecallItem 包含非空 ID、有限 source score 和深度冻结的 JSON fields。id/score/recall_sources/recall_scores 保留，不能作为普通扩展字段覆盖。
每个源返回列表由 worker 再复制，成功完成前检查本源 Deadline。源不能在返回后再修改共享结果。

示例节点：

```json
{
  "name": "recall_manager",
  "config": {
    "timeout_ms": 300,
    "max_candidates": 50,
    "blocked_ids": ["blocked-content"],
    "sources": [
      {"name": "movie_preference_source", "size": 50, "timeout_ms": 200, "size_parameter": "preference_size"},
      {"name": "movie_popular_source", "size": 15, "timeout_ms": 200, "size_parameter": "popular_size", "enabled_parameter": "popular_enabled"}
    ]
  }
}
```

max_candidates 为去重后的全局上限，1..10000；每源 size 为 0..10000，timeout_ms 为正整数。
可选 size_parameter / enabled_parameter 是 scalar 参数键，缺失时采用节点默认值，类型错误明确失败。
所有参数先解析再发起 worker，错误输入不会启动部分召回源。
源 name 不可重复；未知节点/源结构字段拒绝。源特有的后端设置由该源自己的依赖注入管理，本轮没有通用客户端配置平台。

## 并行、预算与稳定性

每个注册源有独立的有界线程池，默认 2 worker / 16 queue；全局应用设置：

```yaml
rsengine:
  recall:
    threads-per-source: 2
    queue-per-source: 16
    circuit:
      window: 100
      min-calls: 10
      error-rate: 0.2
      cooldown-ms: 30000
```

先提交所有活跃源，再按配置声明顺序收集。每源超时从本次调用准备时起算，包含排队，实际预算取本源/节点/父/全局预算最小值。
使用本源剩余时间等待，避免把每个源超时串行累加。已完成结果在 worker 完成时校验超时，等待其他源不会把及时完成的结果误判迟到。
超时未完成任务尽力 cancel(true)，队列清理；源忽略中断时可能仍运行，但不再访问可变执行上下文或影响已返回候选。
线程池饱和直接 REJECTED，不在请求线程运行源，不无限排队。独立池使卡住的一路不占用另一路的 worker。

Circuit 为每源滚动窗口：达到 min-calls 后，窗口错误率 >= error-rate 开启。
TIMEOUT/FAILED/REJECTED 是失败；成功空列表是成功。打开期间跳过，不把跳过再次计入错误窗口。
冷却后只放行一个 probe，成功清空窗口恢复，失败重新冷却。旧在途调用完成不能替 probe 关闭熔断。请求线程中断也会释放 probe，避免永久停在恢复探测中。
Circuit 是运行稳定性状态，允许保存在共享注册器；请求参数/配额/结果仍只属于当前调用。
上述应用设置修改需重启；Chain 重载不会重置 circuit 或新建线程池。

部分源失败且至少一路成功，候选保留并 markDegraded，统一出口返回 HTTP 200/meta.status=DEGRADED。
所有活跃源失败返回错误，无部分候选；全局预算耗尽按既有 504 处理。
全部显式禁用或成功空结果是正常空 SUCCESS；不伪装为降级。后续排序/过滤/渲染错误仍返回 FAILED。

## 配额、去重与过滤

按源声明顺序处理，每源保持自己的返回顺序；重复 ID 在单源保留首次。
排除 context.getPullHistory（由前序业务节点填入）及 blocked_ids，再调用可选 RecallFilter Bean。
每源配额取过滤后的前 size 个唯一候选；未够配额不自动补另一源。
电影源另外使用完整 ratings 历史提前过滤；PullHistory 不是电影完整历史的替代。

多源同 ID 只保留一个 Document，字段取第一条通过过滤的来源，记录：

```
recall_sources = [movie_preference_source, movie_popular_source]
recall_scores  = {movie_preference_source: 0.85, movie_popular_source: 0.70}
```

来源分数作为独立字段保留给后续排序；Document 初始 score 取各源最高值，仅是明确的简单默认策略。
不同来源的分数未保证可比，不宣称已校准；MovieRank 会重新计算最终业务分数。
本轮未实现 RRF、动态热度调度、自动补额或训练后的融合策略。

合并后保持首次出现顺序，按 max_candidates 截断；Result.totalHits 是截断前唯一候选数，HTTP data.total 是最终返回数。
输出白名单默认隐藏 recall_sources/recall_scores，后续排序可以从 Document 读取；受控 debug.recall_events 提供每源状态、received、accepted 和 elapsed_ms。
received 是源实际返回条数，accepted 是过滤与源配额之后的条数，多个源 accepted 会重叠，不能相加当唯一候选数。
elapsed_ms 包含排队与源调用，超时/跳过记截至收集时耗时，不是 HTTP 总耗时。
RECALL_SOURCE 日志使用与分流/执行相同的 Trace。

## 扩展过滤

RecallFilter 仅在请求线程调用，可封装内容黑名单、轻量质量标准等业务规则。
接口 accepts(RecallRequest, RecallItem)，不会传可变上下文；多个 filter 按 AND 应用。
不要在过滤里执行无预算的阻塞下游调用，较重特征/质量服务应作为后续有预算 Processor。

## 验证

RecallManagerTest 验证 barrier 并行、声明顺序去重、多来源分数、过滤/配额/截断、超时与部分降级、全部失败、
空源/禁用源、错误配置与 typed 覆盖、并发 UID/Trace 隔离、滚动熔断和单 probe、源池饱和隔离。
MovieDemoIntegrationTest 与 scripts/demo_smoke.py 验证实际场景、实验参数来源和打包 HTTP 路径。

在线召回源及配置见 [MovieLens 在线接入](p8-movielens-online.md)。
