#!/usr/bin/env python3
"""Run the packaged demo and verify HTTP semantics using only Python's standard library."""

import argparse
import json
import socket
import subprocess
import time
import urllib.error
import urllib.request
from pathlib import Path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--jar", type=Path)
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    jars = sorted((root / "target").glob("rs-engine-*.jar"))
    jar = args.jar or (jars[0] if len(jars) == 1 else None)
    if jar is None or not jar.is_file():
        raise SystemExit("Build one runnable JAR first with the Maven Wrapper.")
    with socket.socket() as reservation:
        reservation.bind(("127.0.0.1", 0))
        port = reservation.getsockname()[1]
    log_path = root / "target/demo-smoke.log"
    with log_path.open("w", encoding="utf-8") as log:
        process = subprocess.Popen(
            [
                "java",
                "-jar",
                str(jar),
                "--spring.profiles.active=demo",
                "--server.address=127.0.0.1",
                f"--server.port={port}",
            ],
            stdout=log,
            stderr=subprocess.STDOUT,
            cwd=root,
        )
        base = f"http://127.0.0.1:{port}"

        def get(path):
            try:
                with urllib.request.urlopen(base + path, timeout=3) as response:
                    return response.status, json.load(response)
            except urllib.error.HTTPError as error:
                return error.code, json.load(error)

        try:
            expires = time.monotonic() + 45
            while True:
                if process.poll() is not None:
                    raise RuntimeError(f"Demo stopped during startup. See {log_path}")
                try:
                    status, health = get("/health")
                    if status == 200 and health["status"] == "READY":
                        break
                except (urllib.error.URLError, TimeoutError, ConnectionError):
                    pass
                if time.monotonic() > expires:
                    raise RuntimeError(f"Demo startup timed out. See {log_path}")
                time.sleep(0.2)
            status, version = get("/version")
            assert (
                status == 200
                and version["service"] == "rs-engine"
                and version["version"] != "development"
            )
            rated = {
                row["movie_id"]
                for row in map(
                    json.loads,
                    (root / "src/main/resources/movie-demo/data/ratings.jsonl")
                    .read_text()
                    .splitlines(),
                )
                if row["uid"] == "u_1"
            }
            for path, expected_first in [
                (
                    "/recommend?uid=u_1&limit=3&debug=true&exp=movie_personalized",
                    "m_012",
                ),
                ("/recommend?uid=u_1&limit=3&debug=true&exp=movie_popular", "m_016"),
                (
                    "/recommend?uid=u_1&scene=movies_multi&limit=3&debug=true&exp=multi_control",
                    "m_012",
                ),
            ]:
                status, body = get(path)
                assert status == 200 and body["code"] == "OK", body
                ids = [item["id"] for item in body["data"]["items"]]
                assert (
                    len(ids) == 3
                    and ids[0] == expected_first
                    and len(set(ids)) == len(ids)
                )
                assert not rated.intersection(ids)
                assert "content_version" in body["meta"]["config_versions"]
            status, body = get("/recommend?uid=u_1&limit=20")
            assert status == 200 and body["data"]["total"] == 7 and "debug" not in body
            status, body = get("/recommend?limit=0")
            assert status == 400 and body["code"] == "INVALID_REQUEST"
            print(
                "Packaged movie demo passed: health, build version, strategies, multi-source recall, history, limits and errors."
            )
        finally:
            process.terminate()
            try:
                process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(timeout=5)


if __name__ == "__main__":
    main()
