# Third-party Notices and Data Provenance

[中文](THIRD_PARTY.md) | English

The mvnw/mvnw.cmd scripts from Maven Wrapper 3.3.4 originate from Apache Maven Wrapper and retain their Apache-2.0 license headers.
The Wrapper downloads Maven 3.9.9 from Maven Central; its binary distribution is not committed to this repository.
Java dependencies and versions are recorded in pom.xml and the Spring Boot parent configuration.
Their respective licenses are not replaced by the project's license.

The movies/users/ratings files in movie-demo/data are copies from the companion recommender-systems/sample-data directory.
The source repository uses the MIT License. The local copies rename user_id to uid in users and ratings.
The source license and notice are preserved in [LICENSE.source](src/main/resources/movie-demo/data/LICENSE.source).
Ratings are synthetic, not a download of actual MovieLens user ratings. No trained model binaries are included.
Movie titles, years, and genres are metadata in the teaching dataset; posters, videos, and the movies themselves are not included.
If MovieLens data or model assets are added later, their original terms must be reviewed separately;
the current sample does not establish permission for those assets.

The project itself uses the MIT License (see [LICENSE](LICENSE)). The third-party license headers and data notices above must be retained.

Online serving adds gRPC Java / shaded Netty (Apache-2.0), protobuf Java / protoc (BSD-3-Clause), Lettuce (Apache-2.0), and Maven code-generation plugins. Versions are pinned in pom.xml. Proto contracts are copied from companion MIT projects and tracked in src/main/proto/contracts.json. MovieLens data and its trained model are read from the configured external directory and are not distributed in this repository. The MIT project license does not replace the dataset's original terms.
