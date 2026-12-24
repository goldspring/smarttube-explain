#!/usr/bin/env python3
"""ビルド済みの未署名APKに署名し、アプリ内更新用のJSONを作る。公式のコードは実行しない。

使い方: release.py 未署名フォルダ 出力フォルダ
環境変数: BUILD_TOOLS、GITHUB_REPOSITORY、KEYSTORE_FILE、KEYSTORE_PASSWORD(鍵のパスワードも同じ)、CERT_SHA256
"""
import json
import os
import re
import subprocess
import sys

PACKAGE = "fork.smarttube.explain"
ABIS = ["armeabi-v7a", "arm64-v8a", "x86", "universal"]


def run(*args):
    return subprocess.run(args, check=True, stdout=subprocess.PIPE).stdout.decode()


def git_changes():
    """前回の公開から自分で加えた変更。公式の分はマージの中にあるので出てこない。"""
    previous = subprocess.run(["git", "describe", "--tags", "--abbrev=0", "--match", "v*-explain.*"],
                              stdout=subprocess.PIPE, stderr=subprocess.DEVNULL).stdout.decode().strip()
    if not previous:
        return ["最初の公開版"]
    subjects = run("git", "log", "--first-parent", "--no-merges", "--format=%s", f"{previous}..HEAD").splitlines()
    record = "fork-tools/ci/upstream.txt"
    if subprocess.run(["git", "diff", "--quiet", previous, "HEAD", "--", record]).returncode:
        subjects.insert(0, f"公式ベータ版 {open(record).read().split()[0]} を取り込み")
    return subjects or ["細かな修正"]


def main():
    source, output = sys.argv[1:3]
    tools, repo = os.environ["BUILD_TOOLS"], os.environ["GITHUB_REPOSITORY"]
    os.makedirs(output, exist_ok=True)

    with open(os.path.join(source, "output-metadata.json")) as f:
        elements = json.load(f)["elements"]
    code, name = elements[0]["versionCode"], elements[0]["versionName"]
    if not re.fullmatch(r"\d+\.\d+-explain\.\d", name):
        sys.exit(f"想定外の版名です: {name}")
    tag = f"v{name}"

    urls = {}
    for abi in ABIS:
        file_name = f"SmartTube_explain_{name}_{abi}.apk"
        unsigned, signed = os.path.join(source, file_name), os.path.join(output, file_name)
        badging = run(f"{tools}/aapt2", "dump", "badging", unsigned).splitlines()[0]
        if f"name='{PACKAGE}' versionCode='{code}' versionName='{name}'" not in badging:
            sys.exit(f"APKの中身が版情報と一致しません: {badging}")
        run(f"{tools}/zipalign", "-c", "-p", "4", unsigned)
        run(f"{tools}/apksigner", "sign", "--ks", os.environ["KEYSTORE_FILE"], "--ks-pass", "env:KEYSTORE_PASSWORD",
            "--v4-signing-enabled", "false", "--out", signed, unsigned)
        certs = run(f"{tools}/apksigner", "verify", "--print-certs", signed)
        if os.environ["CERT_SHA256"].lower() not in certs:
            sys.exit("署名の証明書が、登録した自分の鍵と一致しません。")
        urls[abi] = [f"https://github.com/{repo}/releases/download/{tag}/{file_name}"]

    changes = git_changes()
    feed = {
        "package": {"downloadUrlList": urls["armeabi-v7a"], "downloadUrlList_arm64-v8a": urls["arm64-v8a"],
                    "downloadUrlList_x86": urls["x86"]},
        name: {"versionCode": code, "changelog": changes},
    }
    with open(os.path.join(output, "smarttube_explain.json"), "w", encoding="utf-8") as f:
        json.dump(feed, f, ensure_ascii=False, indent=2)
    with open(os.path.join(output, "notes.md"), "w", encoding="utf-8") as f:
        f.write("\n".join(f"- {c}" for c in changes) + "\n")
    print(tag)


if __name__ == "__main__":
    main()
