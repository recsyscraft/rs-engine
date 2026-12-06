# 扩展 Processor 与执行框架

项目保留单 Maven 模块。核心包以职责划分：application 编排 HTTP；traffic/experiments.framework 分流；
contracts 提供不可变跨模块 DTO；configuration 构建/校验/发布；engine 执行通用 Processor；demo 实现电影业务；recall 调度通用召回源。
Engine 不依赖具体实验实体、电影数据或外部客户端。业务代码可以依赖 contracts/engine，避免反向依赖。

## 新增一个 Processor

在 src/main/java/org/recsyscraft/recommender/processors/TitlePrefixProcessor.java 创建：

```java
package org.recsyscraft.recommender.processors;

import org.recsyscraft.recommender.engine.*;
import org.recsyscraft.recommender.model.Document;
import org.springframework.stereotype.Component;
import java.util.Map;

@Component
public final class TitlePrefixProcessor extends Processor {
    public String getName() { return "title_prefix"; }
    public void validateConfig(Map<String, Object> config) {
        if (!config.keySet().equals(java.util.Set.of("prefix")) || !(config.get("prefix") instanceof String))
            throw new IllegalArgumentException("Expected prefix string");
    }
    public int process(ExecutionContext context, Result result) {
        String prefix = (String) context.getNodeConfig().get("prefix");
        for (Document item : result.getDocumentList()) {
            context.getDeadline().check();
            item.setField("title", prefix + item.getFieldAsString("title"));
        }
        return callNextProcessor(context, result);
    }
}
```

Spring 自动注册 getName()；空名、非法名或重复名使启动失败，不再手动调用注册器。
复制电影 demo 配置到本地，在 movies.json 的 movie_rank 后添加节点：

```json
{"name": "title_prefix", "config": {"prefix": "推荐：", "timeout_ms": 20}}
```

重新打包启动 demo，并将 scenes/chain config-path 指向本地目录。title 在输出白名单内，标题会带前缀。
新增 Java 类需要重启；已注册 Processor 的节点配置可通过开发重载更新。
节点业务 validateConfig 在发布前调用，框架先独立处理 timeout_ms，再把其余配置交给 Processor。
示例 Processor 不读取或保存共享实例上的请求数据；节点配置深度冻结，同一单例可用于不同链。

## 正向调用、反向回栈与短路

```
A.process → callNext → B.process → callNext → C.process
A 后处理 ← B 后处理 ← C 返回
```

是否调用 callNextProcessor 由当前节点决定。不调用即短路；返回非零即失败并向上游传播。
想在下游之后后处理，可以保存 `int code = callNextProcessor(...)`，只在 code==0 时修改结果，再 return code。
不要吞掉错误码或异常。调用过程中 getNodeConfig 属于当前节点，返回或异常时恢复父节点上下文。
每次最多调用一次后继；同一 Chain 禁止重复 Processor 名或实例。

ExecutionContext 是请求线程上的可变状态，不能从并行源修改它。RecallSource 只接收 RecallRequest 的不可变输入。
Context 的临时业务属性可用于节点间协作，最终候选存入 Result。统一出口仍会校验 ID/分数/JSON、裁剪和深度冻结。
Renderer 不得修改候选顺序或关键元数据；业务扩展优先复用统一出口。

## 节点配置与实验参数

节点 config 是算法结构、下游配置或本节点限制。请求业务策略从 `context.getParameters()` 读取 typed 参数：

```java
int count = context.getParameters().getInt("recall_count", 50);
double weight = context.getParameters().getDouble("preference_weight", 0.6);
```

fallback 只在键不存在时使用；类型错误报错，不自动解析字符串。不要在单例字段缓存当前参数。
实验 params 只允许非 null 有限标量，不接受文章示意的嵌套 recall 对象。
多源列表放 Chain 节点 config；实验通过 size_parameter/enabled_parameter 指定的标量键调整源配额和启用状态。

从 default → 匹配的 Launch → 实验层依声明顺序覆盖，最终值和 Source 一起变。
空对照保留实际归属并继承 Launch；修改基线会改变空对照。
配置 chain 决定计划；客户端覆盖只限服务器及请求同时允许的教学 debug。

## 快照与预算

ConfigLoader 先固定配置文件字节，构建独立 SceneRegistry/ChainFactory，完整引用校验后一次发布 ServingSnapshot。
RecommendationService 在入口捕获一次快照；分流、计划和输出版本都来自它。失败保留旧配置，初次失败不能启动。
数据集/注册代码/应用设置不是该快照的热更新内容，见 [配置生命周期](p5-configuration.md)。

预算使用单调时钟。节点 timeout_ms 不会超过全局或父节点剩余时间。
外部客户端必须使用 remainingBudgetMillis 设置客户端超时，并传播 trace_id；协作取消不保证结束阻塞代码。
正常空候选是 SUCCESS；只有明确有效的 fallback 才调用 result.markDegraded，非零/异常不转换成成功。

## 在线业务扩展

在线排序通过 `ItemFeatureMapper` 获取有序特征契约、校验候选字段并构造模型输入。MovieLens 由 `MovieFeatureMapper` 提供原有 32 维特征。预测客户端在启动时校验列名和顺序，同时校验配置指定的概率字段。模型名称、版本和概率字段分别由 `MODEL_NAME`、`MODEL_VERSION` 和 `MODEL_PROBABILITY_OUTPUT` 指定。自定义概率字段时，令 Prediction Server 模型清单中的 `output_name` 与之匹配。

画像节点通过 `CandidateExclusions` 获取本次请求应排除的候选 ID。MovieLens 实现用完整评分历史生成排除集合，RecallManager 将其与请求已下发记录及配置屏蔽项合并。其他业务可据自己的规则提供候选排除集合，例如按商品的复购规则处理购买历史。

当前 `online` profile 装配一套业务实现。要在同一实例并行接入多个业务，还需要按场景选择特征契约、模型客户端、召回源、存储配置和输出字段。现有 Feature gRPC v1 协议和电影重排规则沿用原实现。

## 验证你的扩展

用真实输入验证配置错误、有效输出和串行/并发隔离，避免只复制实现逻辑的测试。
参考 ChainPlanTest、WorkflowTest、MovieDemoIntegrationTest 与 RecallManagerTest。
本地运行 `./mvnw verify` 和 `python3 scripts/demo_smoke.py`，检查文档命令和打包启动都可复现。
