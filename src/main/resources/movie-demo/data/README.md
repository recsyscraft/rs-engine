# Bundled movie demo data

10 users, 50 movies, 418 synthetic ratings. Copied from this workspace's
recommender-systems/sample-data/{users,movies,ratings}.jsonl on 2026-10-02.
Movie metadata is a teaching sample; ratings were generated from synthetic user preferences,
not collected from real users. No trained model or MovieLens ratings download is included.

users.jsonl and ratings.jsonl use uid; the source user_id field was renamed on import.
All exclusion history and genre statistics are derived from ratings.jsonl.
The persona field is descriptive metadata and does not drive recommendation code.
Do not substitute users_profile.recent_rated_movie_ids for complete rating history.

Each uid/movie_id pair occurs once. See docs/p6-movie-demo.md for schema, scoring,
validation, unknown-user behavior and the standalone startup command.
