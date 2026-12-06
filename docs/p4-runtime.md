# 响应、统一出口与执行观测

当前默认链不生成真实电影候选。正常匿名请求 `/recommend?limit=20` 返回如下结构，ID 和配置版本由运行实例生成：

```json
{
  "code": "OK", "message": "success",
  "data": {"items": [], "total": 0},
  "request_id": "generated", "trace_id": "generated",
  "meta": {
    "scene": "demo", "chain": "default", "status": "SUCCESS",
    "forced": false, "experiment_ids": [],
    "config_versions": {"traffic": "release-id", "chain": "release-id"}
  }
}
```

GET query 和 POST form 均可用；JSON POST 返回 415。输入重复、未知键、非法 limit 返回 400。
默认 limit=20，不超过场景 max_limit。输出保持 Processor 给定的顺序，裁剪到 limit；total 是实际返回数。
普通响应仅输出候选 id/score 和配置白名单 title/genres/year，不输出任意特征。

开启 rsengine.debug-enabled=true 后，请求 `/recommend?uid=u_1&debug=true&exp=algo_deep` 可查看 typed 参数、最终 Source、实际归属、配置版本和节点事件。
强制实验 assignment.bucket 明确为 null；实际实验列表不由输入 exp 字符串直接构造。默认不输出 debug。

## 统一出口与扩展

Engine 的正常结束、短路、非零返回、异常、预算耗尽都汇合到 ResponseFinalizer。
OutputValidator 默认拒绝空/重复 ID、非有限分数、保留字段覆盖、任意 POJO、循环结构及过深 JSON。
FinalizedResult 深度复制并冻结条目，再交 Renderer 返回 ApiResponse；框架验证 Renderer 保持集合、顺序与关键元数据。
Renderer 使用 Spring MVC 的共享 ObjectMapper，不自行序列化字符串。

Processor 可调用 `result.markDegraded("reason")` 声明有效业务降级，成功退出或预算耗尽时仍须通过出口校验。
非零返回或其他异常始终为 FAILED；部分候选丢弃。有效降级为 200，meta.status=DEGRADED；无有效降级的预算错误为 504。
渲染失败为 500/RENDER_FAILED，其余执行/校验失败为 500/EXECUTION_FAILED；错误正文只含 code/message/request_id/trace_id。

业务可用 @Component 与 @Primary 替换 OutputValidator / DeliveryLogger，保持各自接口契约。
校验钩子是最小结构校验扩展点，不表示内容安全服务已实现。
DeliveryLogger 记录已准备的最终响应；当前日志含关联 ID、状态和条目数，失败集合为空。
日志钩子异常只记服务端日志，不改变响应。它不证明客户端收到结果，也不能直接当作曝光或点击记录。

## Trace、时间和预算

X-Trace-Id 支持单个 1..64 位字母/数字/下划线/连字符；非法或重复为 400，错误生成有效 Trace。
服务端始终生成 request_id，响应头返回 X-Trace-Id。MDC 将 ID 关联到分流、节点、执行和完整 HTTP 日志。

execution_events 按节点完成顺序记录 nodeId/name/status/inclusiveMs/selfMs；父 inclusive 包含下游，self 排除下游。
process_ms 只计 Engine 执行，HTTP_REQUEST.total_ms 包含请求编排与响应序列化，不能用节点 inclusive 累加代替总耗时。

全局 rsengine.request-budget-ms 默认 1000，从请求进入 Filter 开始计时；使用单调时钟。
节点 config.timeout_ms 从节点进入起算，与父节点/全局剩余预算取最小值。
执行前后、调用下游和成功响应渲染前后检查预算；剩余毫秒向下取整，0 表示不足 1ms 或已耗尽。
未来客户端应将 context.remainingBudgetMillis() 传给自身超时设置，并传播 Trace。
同步 Processor 必须主动合作；框架不会用额外线程池强制中断阻塞调用。预算到期后可返回明确有效降级，不能把任意错误变成成功。

/version 返回独立服务版本信息；/health 返回 READY 或 503/NOT_READY。READY 表示完整服务配置已通过引用校验。
配置版本包含内容摘要、发布标识与发布时间，见[配置生命周期](p5-configuration.md)。
