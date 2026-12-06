# 贡献与测试

先阅读 [README](README.md) 和[开发指南](docs/development.md)。保留可独立运行的内存 demo。

## 环境与构建

JDK 11/17；Wrapper 固定 Maven 3.9.9，不要求预装 Maven。
Unix 用 `./mvnw`，Windows 用 `mvnw.cmd`。首次下载需要网络；Maven/依赖缓存位于用户 Maven 目录。
官方 Wrapper 使用 only-script 模式，生成方式见 [Apache Maven Wrapper](https://maven.apache.org/tools/wrapper/index.html)。

```bash
./mvnw test
./mvnw -Dtest=RecallManagerTest test
./mvnw verify
python3 scripts/demo_smoke.py
```

Python 3.11 只用于可执行 JAR 的跨平台启动检查，不参与推荐运行，不需要额外依赖。
报告在 target/surefire-reports，启动检查日志在 target/demo-smoke.log。脚本结束时停止其创建的服务。
若修改/删除 classpath 配置，运行 `./mvnw clean verify`，避免旧 target 资源影响验收。

## 关键验收

| 领域 | 测试 |
| --- | --- |
| 分桶/条件/实际归属 | ExperimentFrameworkTest、RequestContextHashTest |
| typed 数据和执行边界 | ParameterSnapshotTest、EngineInputTest、RecommendationServiceTest |
| 回栈/短路/共享节点隔离 | WorkflowTest、ChainPlanTest |
| 出口/HTTP/预算 | FinalizationPipelineTest、ExecutionHttpIntegrationTest、DeadlineTest |
| 配置加载与重载 | ConfigLifecycleTest、ConfigReloadIntegrationTest、ConfigSourceJarTest |
| 电影示例 | MovieDatasetTest、MovieDemoIntegrationTest、MovieDemoDisabledTest |
| 多路召回 | RecallManagerTest |

预算尽量用可控单调时钟；并行性用 barrier/latch，不靠精确 sleep 或严格耗时门槛。
错误重载、坏引用、源失败/超时、完整已评分过滤、输出唯一性、在途快照和并发隔离是实际语义验收重点。

## 变更说明

解释触发问题、改变后的行为、验证和实际限制。更新配置样例与相应文档。
保持 Processor/RecallSource 共享实例没有请求状态；不在同步通用节点上新增线程池来承诺硬中断。
外部服务接入一次一个可验证模块，客户端必须遵守 UID、Trace、预算与输出契约。
项目采用 MIT License，贡献按项目 LICENSE 授权；第三方和样例数据说明见 THIRD_PARTY.md。
