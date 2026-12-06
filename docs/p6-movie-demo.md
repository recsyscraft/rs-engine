# 无需外部服务的电影最小闭环

demo profile 在单个 rs-engine 进程中运行，不需要 Redis、ES、Milvus、Feature Server 或 Prediction Server。
普通启动保留双场景框架占位配置；电影组件只在 demo profile 注册，电影字段和业务规则都在 demo 包。

## 启动与请求

```bash
mvn package
java -jar target/rs-engine-1.0-SNAPSHOT.jar --spring.profiles.active=demo

curl 'http://localhost:8080/recommend?uid=u_1&limit=3'
curl 'http://localhost:8080/recommend?uid=u_1&limit=3&debug=true&exp=movie_personalized'
curl 'http://localhost:8080/recommend?uid=u_2&limit=3&debug=true&exp=movie_personalized'
curl 'http://localhost:8080/recommend?uid=u_1&limit=3&debug=true&exp=movie_popular'
```

电影场景名为 movies；最大 limit=50，默认 20。教学 demo 开启服务端 debug-enabled，只有 debug=true 才输出诊断，强制实验也要求它。
需要隐藏诊断时可加 --rsengine.debug-enabled=false；默认开发重载入口仍关闭。

当前固定样例中，movie_personalized 的 u_1 首位为 m_012（Jurassic Park，科幻/动作/冒险），
u_2 首位为 m_027（爱情/喜剧/剧情）。u_1 切换 movie_popular 后首位为 m_016。
这是合成评分与确定性规则的结果，不表示真实推荐效果。
自然请求按 UID 稳定分组；不要把强制实验请求当作自然入桶。

## 数据与完整历史

src/main/resources/movie-demo/data 自带 10 个用户、50 部电影、418 条合成评分。
必要源文件来自 recommender-systems/sample-data，复制到 rs-engine 以便单独打包启动；只在复制的 users/ratings 中将 user_id 归一为 uid。
没有读 users_profile、recent_rated_movie_ids、movie_stats、向量或模型文件，也不根据 persona 标签硬编码用户偏好。
源仓库和其他服务未修改。

原始评分与已评分过滤共用 ratings.jsonl，过滤每个用户的完整记录，而非最近 20 条。
u_1 已评分 43 部，只剩 7 部候选，limit=20 时返回 7 部；u_2 剩 11 部。
候选不足不补已评分电影，不伪造 top 20。data.total 是实际返回数量。
匿名或未知 UID 没有评分历史，按热门度推荐；未知 UID 仍可能有正常实验归属。

文件 schema：

| 文件 | 必需字段 | 规则 |
| --- | --- | --- |
| movies.jsonl | movie_id, title, year, genres | ID 唯一，genres 为非空唯一字符串列表 |
| users.jsonl | uid | UID 唯一；age_bucket/gender/occupation/persona 允许作为未消费的说明数据 |
| ratings.jsonl | uid, movie_id, rating, ts | 引用存在，rating 有限且 0.5..5，ts 非负整数；每个用户/电影最多一条记录 |

JSON 重复键、未知字段、非法引用、重复评分、空文件或缺失文件使 demo 启动失败。
可以使用 --rsengine.demo.data-path=/absolute/path/data 选择同 schema 数据。
数据只在启动时加载并冻结；配置重载只更新策略配置，改数据需重启。
debug.movie_demo.data_version 是数据字节 SHA-256，与 meta.config_versions 的策略版本分开。

## 召回、排序与解释

电影 Chain 包含两个无请求状态的共享 Processor：

1. movie_recall：先过滤完整已评分集合，再按 recall_mode 选择热门度或类型偏好排序，最多召回 recall_count；同分按 ID 升序。
2. movie_rank：计算 preference_weight × preference + (1 - preference_weight) × popularity，降序排列；同分按 ID 升序。

统一出口最后按 limit 裁剪，返回 id/score/title/genres/year。没有额外重排算法；Variety 原算法保持不变。

popular 的定义：0.5 × 该电影评分数 / 目录最大评分数 + 0.5 × 该电影平均评分 / 5。
无评分电影热门度为 0。
类型偏好来自用户全部评分：每个 genre 的平均评分 / 5，再取候选电影各类型偏好的平均。
用户未评分过的 genre 用 0.5；用户完全无评分时用该电影热门度。
排序分数在 0..1 之间，是教学融合分，不是点击概率、预测星级或模型推理结果。

recall_count 取 1..50，preference_weight 取有限数值 0..1，recall_mode 取 preference/popular。
Processor 使用 typed 参数，不从被写回的 Request 字符串反解析；节点没有额外业务配置。
非法业务参数会执行失败并返回 500/EXECUTION_FAILED，不返回部分推荐；通用加载器仅保证框架结构与引用有效。

debug=true 时既有参数、Source、assignment、节点事件与配置版本，也有 movie_demo 诊断：
数据版本、是否已知用户、总电影数、过滤数、可用数、召回数、返回数、召回方式、权重，以及返回条目的 popularity/preference/score。
因此可以手算分数，并区分召回不足与最终 limit 裁剪。正常响应不输出这些诊断。

## 实验与基线

Launch baseline 提供 recall_mode=preference、recall_count=50、preference_weight=0.6。
普通 strategy 层使用如下半开区间：

| 实验 | 桶区间 | 参数 |
| --- | --- | --- |
| movie_control | [0,34) | params={}，继承 Launch |
| movie_personalized | [34,67) | preference，50，权重 0.9 |
| movie_popular | [67,100) | popular，15，权重 0.0 |

空对照仍记录实验归属，参数 Source 是 Launch；treatment 参数 Source 是实验。
Launch 不产生 A/B 归属，匿名请求仅应用 Launch。
uid 缺省、不同偏好用户、稳定入桶、强制参数来源、不同策略、短结果都由 MovieDemoIntegrationTest 验证。

## 演示策略重载

先复制 src/main/resources/movie-demo 到本地目录，例如 /tmp/rsengine-movie-demo，然后启动：

```bash
java -jar target/rs-engine-1.0-SNAPSHOT.jar \
  --spring.profiles.active=demo \
  --server.address=127.0.0.1 \
  --rsengine.reload-enabled=true \
  --rsengine.scenes.config-path=/tmp/rsengine-movie-demo \
  --rsengine.chain.config-path=/tmp/rsengine-movie-demo/chains
```

先请求 u_1/debug=true/exp=movie_control，修改 exp/baseline.json 的 preference_weight 为 0.0，
完成文件更新后 POST /development/config/reload，再重复请求。空对照保持 movie_control 归属，但分数和排序继承新基线；
movie_personalized 仍保持显式权重 0.9。data_version 不变，配置 content_version/release_version 改变。
完整版本与失败回退语义见 [配置生命周期](p5-configuration.md)。

## 验收范围

MovieDatasetTest 检查完整历史、只读数据、版本、数据驱动偏好及非法记录拒绝。
MovieDemoIntegrationTest 覆盖所有 10 个用户和所有策略，无重复/无已评分/有限且有序的分数/数量上限、
两用户类型差异、热门与偏好策略差异、匿名与未知用户、真实 HTTP 输出与受控诊断、自然分组稳定、Source 和 Launch 重载。
MovieDemoDisabledTest 确认默认启动不装配电影组件。

没有训练模型、外部召回服务、完整特征协议或真实曝光反馈；后续接入按重构计划推进。
