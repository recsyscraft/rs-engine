# 第三方与数据来源

中文 | [English](THIRD_PARTY.en.md)

Maven Wrapper 3.3.4 的 mvnw/mvnw.cmd 来自 Apache Maven Wrapper，脚本保留 Apache-2.0 授权头。
Maven 3.9.9 由 Wrapper 从 Maven Central 下载，不作为仓库二进制提交。
Java 依赖及版本由 pom.xml/Spring Boot 父配置记录，依赖自己的授权不由项目许可证替代。

movie-demo/data 的 movies/users/ratings 副本来自配套 recommender-systems/sample-data。
源仓库 LICENSE 为 MIT；本地副本将 users/ratings 的 user_id 改为 uid。
保留源仓库许可与声明于 src/main/resources/movie-demo/data/LICENSE.source。
评分是合成数据，不是 MovieLens 实际用户评分下载；没有训练模型二进制。
电影标题、年份与类型是该教学数据的元数据，不包含海报、视频或电影作品本身。
若以后加入 MovieLens 数据或模型资产，应单独核对其原始使用条件，不能从当前示例推断授权。

项目本身采用 MIT License（见 LICENSE）；以上第三方授权头和数据声明须继续保留。

在线服务新增 gRPC Java / shaded Netty（Apache-2.0）、protobuf Java / protoc（BSD-3-Clause）、Lettuce（Apache-2.0）及 Maven 代码生成插件；版本见 pom.xml。Proto 来自配套 MIT 项目，来源与摘要见 src/main/proto/contracts.json。MovieLens 数据和训练模型从配置的外部目录读取，不随本仓库分发；项目 MIT 不替代原始数据使用条件。
