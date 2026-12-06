#!/usr/bin/env python3
"""Extract the pure training mapper and emit temporary MovieLens parity rows."""

import argparse
import ast
import json
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("--plan-repo", type=Path, required=True)
parser.add_argument("--data-dir", type=Path, required=True)
parser.add_argument("--output", type=Path, required=True)
args = parser.parse_args()
source = ast.parse((args.plan_repo / "tools/train_rank.py").read_text())
selected = [
    n
    for n in source.body
    if (isinstance(n, ast.FunctionDef) and n.name in {"decade_of", "build_feature_row"})
    or (
        isinstance(n, ast.Assign)
        and any(isinstance(t, ast.Name) and t.id == "GENRES" for t in n.targets)
    )
]
namespace = {}
exec(
    compile(ast.Module(body=selected, type_ignores=[]), "<offline mapper>", "exec"),
    namespace,
)


def rows(name, limit):
    with (args.data_dir / name).open() as stream:
        return [json.loads(next(stream)) for _ in range(limit)]


users = rows("users_profile.jsonl", 10)
movies = rows("movie_stats.jsonl", 10)
result = [
    {
        "uid": u["user_id"],
        "id": m["movie_id"],
        "features": namespace["build_feature_row"](u, m),
    }
    for u in users
    for m in movies
]
args.output.write_text(json.dumps(result))
print(f"Generated {len(result)} offline reference rows")
