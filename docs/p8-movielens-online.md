# MovieLens 在线接入

online profile 正向加载画像和召回候选，回栈阶段获取特征、预测打分、重排并组装展示字段。

## 当前实现

- UserProfileFetchingProcessor：Feature gRPC 获取画像，固定 feature_version；从完整 ratings.jsonl 建立启动时只读历史集合，源 user_id 只在文件边界转换为 uid。
- FeatureFetchingProcessor：批量查询电影，复用先前用户画像，缺失电影剔除并记录 DEGRADED；32 维 FP32 输入匹配 train_rank.py，严格校验字段类型和溢出。
- RankingProcessor：启动时校验配置的模型契约，默认 movie_gbdt/ml1m-v1，按模型 max_batch_size 分批预测，验证版本/ID/概率；稳定排序截取 Top 200，保留模型预测与召回来源。
- RerankingProcessor：按已选 genre 出现次数施加软惩罚，确定性贪心重排，不改变模型分；rerank_genre_penalty=0 可关闭。
- RedisPopularitySource：有 deadline 的异步 ZSET 查询，最多读取 10000 条，完整历史过滤后取 quota；复用 RecallManager 的源隔离和熔断。
- SnippetProcessor（snippet_assembly）：链路首个节点，因此在下游全部返回后执行（洋葱式执行）。按最终 movie_id 从 Redis HASH 一次 HMGET 取展示字段（title / year / genres / tmdb_id / imdb_id）覆盖候选字段；不改排序、不增删候选，Redis 不可用或 snippet 缺失时只损失展示字段，请求照常返回。展示字段与排序特征分离，新增返回字段需更新 snippet 数据及引擎白名单，不动链路、ES、Milvus 与特征契约。
- Feature/Prediction gRPC：共享 channel，每调用独立 deadline，4MiB 接收上限，关闭时释放。每客户端最多 32 个并发 RPC；连续 5 次瞬时服务失败打开熔断，30 秒后单 probe。此策略与 Recall 的滑动窗口熔断分别管理。
- RecallRequest 携带深度冻结的用户画像，ES 和 Milvus 召回源可安全读取。

online baseline 显式打开 serving_fallback_enabled。仅 UNAVAILABLE、RESOURCE_EXHAUSTED、RPC 阶段超时允许降级；全局超时、非法字段、schema/版本错误仍失败。画像失败/匿名/未知用户使用 popularity；Feature 整体失败仅在候选已携带可信 popularity 时继续；Prediction 失败以已取到的 popularity 排序。失败的模型结果不会部分写入候选。关闭该参数后外部 RPC 失败直接失败。

## 数据与制品

输入文件为 **users_profile.jsonl**、movie_stats.jsonl、ratings.jsonl、model.txt、feature_names.json。MovieLens 1M 当前包含 6040 用户、3883 电影与 1000209 评分。数据从配置目录读取，不复制进本仓库；完整历史加载有内存成本，后续大规模替换为独立 HistoryProvider。

模型接受 32 维输入，列顺序以随模型导出的 `feature_names.json` 为准。Milvus 在线索引和查询使用同一个 27 维编码，详见 [Feeder 向量契约](https://github.com/recsyscraft/feeder/blob/HEAD/milvus/README.md)。

默认仅启用 Redis 热门召回。通过实验参数 `es_tag_enabled`、`milvus_vector_enabled` 开启其他两路，单机 Docker 完整版已开启这两项。地址、索引及鉴权读取 `ES_URL`、`ES_TAG_INDEX`、`ES_API_KEY`、`MILVUS_URL`、`MILVUS_COLLECTION`、`MILVUS_TOKEN`，默认值见 [application-online.yml](../src/main/resources/application-online.yml)。

匹配样例的统一启动及验收步骤见[部署指南](https://github.com/recsyscraft/recommender-systems/blob/HEAD/deploy/README.md)。以下手动命令用于自行准备 MovieLens-1M 的场景。

## 启动（同级仓库布局）

以下在 recsyscraft 根目录执行。先按离线工具指南准备 MovieLens-1M 数据和模型，再自行启动 Redis 并选择独立 database，确认导入目标；导入会覆盖目标版本的 user/movie hash 和 popularity ZSET。

```bash
cd rs-engine
./mvnw verify
cd ..

# 使用 Feature Server 已有导入工具；REDIS_URI 决定写入目标。
REDIS_URI=redis://localhost:6379/0 java -cp feature-server/feature-service/target/feature-service-1.0-SNAPSHOT.jar \
  org.recsyscraft.feature.tools.LoadSampleData recommender-systems/data/movielens-1m v1

# 使用独立 Feeder CLI，原子替换 popularity 榜。
mvn -f feeder/pom.xml package
java -jar feeder/target/feeder-1.0-SNAPSHOT.jar \
  recommender-systems/data/movielens-1m redis://localhost:6379/0 rs:ml1m:v1:popularity

# 同一份 jar，显式指定入口类，原子替换展示 snippet HASH（field=movie_id）。
java -cp feeder/target/feeder-1.0-SNAPSHOT.jar org.recsyscraft.feeder.redis.LoadSnippets \
  recommender-systems/data/movielens-1m redis://localhost:6379/0 rs:ml1m:v1:snippets

REDIS_URI=redis://localhost:6379/0 java -jar feature-server/feature-service/target/feature-service-1.0-SNAPSHOT.jar
# 另一个终端：使用 ML1M 制品，而非 prediction-server 自带 sample 模型。
prediction-server/build/prediction_server rs-engine/config/ml1m-models.json 127.0.0.1:50051
# 另一个终端：data-path 默认相对 rs-engine 工作目录。
cd rs-engine
java -jar target/rs-engine-1.0-SNAPSHOT.jar --spring.profiles.active=online
```

启动前若尚未打包 Feature Server / 构建 Prediction Server，分别按它们 README 操作。Engine 启动需要模型元数据服务和 Redis 可连接；缺依赖直接失败，不静默切到 sample 制品。

```bash
curl 'http://localhost:8080/recommend?uid=u_1&limit=20'
```

变量：MOVIELENS_DATA_PATH、FEATURE_TARGET、PREDICTION_TARGET、REDIS_URI、FEATURE_VERSION、MODEL_NAME、MODEL_VERSION、MODEL_PROBABILITY_OUTPUT、POPULARITY_KEY、SNIPPET_KEY。online 的 `output-fields` 含 `tmdb_id`；snippet 里仍有 `imdb_id`，要外露只需加进白名单，无需改链路。RPC 上限见 application-online.yml；节点 timeout_ms 仍是包含下游的预算。所有地址默认本机明文，部署传输配置后续完善。

## 验证与复现

```bash
cd rs-engine
python3 scripts/check_proto_contracts.py
./mvnw verify
python3 scripts/demo_smoke.py
```

Feature 和 Prediction proto 当前按原版复制、记录 SHA256，Engine 自行生成 stub，独立 clone 可构建，不依赖本机 SNAPSHOT install；未来改用独立 API 制品。更新协议必须同步原文件及 contracts.json，并执行脚本检查。

可选真实数据与 C++ 服务验证（在 rs-engine 目录）：

```bash
python3 scripts/movielens_golden.py --plan-repo ../recommender-systems \
  --data-dir ../recommender-systems/data/movielens-1m --output /tmp/ml1m-golden.json
MOVIELENS_INTEGRATION=1 \
MOVIELENS_DATA_PATH="$PWD/../recommender-systems/data/movielens-1m" \
MOVIELENS_GOLDEN=/tmp/ml1m-golden.json \
PREDICTION_BINARY="$PWD/../prediction-server/build/prediction_server" \
./mvnw -Dtest=MovieLensIntegrationTest test
```

该测试启动临时真实 C++ gRPC 服务，100 行 Java 特征与原训练函数逐列比较，完整历史过滤后预测 1000 候选并得到 200 个。测试中的 Feature / Recall 为读取真实数据的本地适配器，**不代表 Redis/Feature 服务端联调**。进程和临时 manifest 自动清理。

完整部署的依赖和验收范围以部署指南为准。`/health` 检查引擎的配置就绪状态。
