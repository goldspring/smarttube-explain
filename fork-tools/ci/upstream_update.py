#!/usr/bin/env python3
"""公式の新しいベータ版を取り込んだブランチを作り、変更点の報告を書く。プッシュや公開はしない。

使い方: upstream_update.py 報告ファイル [--upstream URL]
標準出力(GITHUB_OUTPUT形式): status=none|merged|stopped、version、branch
"""
import argparse
import os
import re
import subprocess
import sys
import tempfile

RECORD = "fork-tools/ci/upstream.txt"  # 最後に取り込んだタグと、そのときのコミット
WORKFLOWS = ".github/workflows"
APP_GRADLE = "smarttubetv/build.gradle"
# 公式ファイルに足した行。取り込みで消えていないか確かめる
HOOKS = [
    ("common/src/main/java/com/liskovsoft/smartyoutubetv2/common/app/presenters/PlaybackPresenter.java", "new fork.sceneexplain.SceneExplainController()"),
    ("smarttubetv/src/main/java/com/liskovsoft/smartyoutubetv2/tv/ui/playback/other/VideoPlayerGlue.java", "new fork.sceneexplain.SceneExplainAction("),
    ("smarttubetv/src/main/java/com/liskovsoft/smartyoutubetv2/tv/ui/playback/other/VideoPlayerGlue.java", "R.id.action_scene_explain"),
    (APP_GRADLE, "apply from: 'fork.gradle'"),
]
BUILD_FILES = "ビルド設定・依存ライブラリ"
VERSION_LINE = re.compile(r"^[+-]\s*version(Code \d+|Name \"[\d.]+\")\s*$")  # 毎回変わる版番号
FILE_CHECKS = [
    ("実行できるバイナリ", re.compile(r"\.(so|jar|aar|apk|dex|exe|dll|dylib|bin|keystore|jks)$")),
    (BUILD_FILES, re.compile(r"(\.gradle(\.kts)?|gradle\.properties|gradle-wrapper\.properties|\.gitmodules|(^|/)gradlew(\.bat)?|\.toml)$")),
    ("権限やアプリの構成(Manifest)", re.compile(r"AndroidManifest\.xml$")),
    ("GitHub Actions(取り込まない)", re.compile(r"^\.github/")),
]
RISKY_LINE = re.compile(r"DexClassLoader|PathClassLoader|InMemoryDexClassLoader|getRuntime\(\)|ProcessBuilder|System\.load|installPackage|uses-permission|Base64\.decode")
HOST = re.compile(r"https?://([A-Za-z0-9.-]+)")


class Stop(Exception):
    """自動では進めず、人が見るべき状態。"""


def git(*args, cwd=None, check=True):
    result = subprocess.run(["git", *args], cwd=cwd, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if check and result.returncode:
        raise RuntimeError(f"git {' '.join(args)}: {result.stderr.decode(errors='replace').strip()}")
    return result.stdout.decode(errors="replace").strip()


def git_ok(*args, cwd=None):
    return subprocess.run(["git", *args], cwd=cwd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0


def version_code(commit):
    return int(re.search(r"versionCode (\d+)", git("show", f"{commit}:{APP_GRADLE}")).group(1))


def newest_beta():
    """32.99 のような番号だけのタグがベータ版。末尾に s の付く安定版は、同じ番号のベータ版がある。"""
    tags = git("for-each-ref", "--format=%(refname:lstrip=2)", "refs/upstream-tags").split()
    return max((t for t in tags if re.fullmatch(r"\d+\.\d+", t)), key=lambda t: [int(n) for n in t.split(".")])


def merge(commit, version):
    git("checkout", "-q", "-b", f"update/{version}")
    subprocess.run(["git", "merge", "--no-commit", "--no-ff", commit], stdout=sys.stderr, stderr=sys.stderr)
    # 公式のワークフローはこのリポジトリで動かさない。自分のものだけに戻す
    git("rm", "-rfq", "--cached", "--ignore-unmatch", WORKFLOWS)
    subprocess.run(["rm", "-rf", WORKFLOWS], check=True)
    if git("ls-tree", "HEAD", WORKFLOWS):
        git("checkout", "HEAD", "--", WORKFLOWS)

    conflicts = git("diff", "--name-only", "--diff-filter=U").splitlines()
    if conflicts:
        git("merge", "--abort")
        raise Stop(f"公式 {version} と同じ場所を変更していて、自動では取り込めませんでした:\n" + code_block(conflicts))
    lost = [f"{path}: {line}" for path, line in HOOKS
            if not os.path.exists(path) or line not in open(path, encoding="utf-8").read()]
    if lost:
        git("merge", "--abort")
        raise Stop(f"解説機能を呼び出す行が、公式 {version} の取り込みで失われます:\n" + code_block(lost))

    with open("smarttubetv/fork.gradle", encoding="utf-8") as f:
        fork_gradle = re.sub(r"def forkRevision = \d+", "def forkRevision = 0", f.read())
    with open("smarttubetv/fork.gradle", "w", encoding="utf-8") as f:
        f.write(fork_gradle)
    with open(RECORD, "w") as f:
        f.write(f"{version} {commit}\n")
    git("add", "smarttubetv/fork.gradle", RECORD)
    git("commit", "-q", "-m", f"公式ベータ版 {version} を取り込み")


def code_block(lines, limit=60):
    """公式側の文字列はそのまま載せるだけにし、リンクや宛先(@)として働かせない。"""
    shown = [line.replace("`", "'")[:200] for line in lines[:limit]]
    if len(lines) > limit:
        shown.append(f"…ほか{len(lines) - limit}件")
    return "```\n" + "\n".join(shown) + "\n```"


def changed_lines(repo, old, new, path):
    text = git("diff", "--no-renames", "-U0", old, new, "--", path, cwd=repo)
    return [l for l in text.splitlines() if re.match(r"[+-](?![+-]{2} )", l)]


def describe(name, url, repo, old, new):
    """公式の変更前後を比べ、注意して見る点を並べる。サブモジュールの中も同じように調べる。"""
    web = re.sub(r"\.git$", "", url)
    lines = [f"### {name}", f"[全部の差分を見る]({web}/compare/{old[:12]}...{new[:12]})（{git('diff', '--shortstat', old, new, cwd=repo) or '変更なし'}）", ""]
    paths = git("diff", "--no-renames", "--name-only", old, new, cwd=repo).splitlines()
    warnings = 0

    for title, pattern in FILE_CHECKS:
        hits = [p for p in paths if pattern.search(p)]
        if title == BUILD_FILES:
            hits = [f"{p}: {line}" for p in hits for line in changed_lines(repo, old, new, p) if not VERSION_LINE.search(line)]
        if hits:
            warnings += 1
            lines += [f"**⚠️ {title}**", code_block(hits)]

    path, risky, hosts = "", [], set()
    for line in git("diff", "--no-renames", "--no-ext-diff", "-U0", old, new, cwd=repo).splitlines():
        if line.startswith("+++ "):
            path = line[6:]
        elif line.startswith("+"):
            if RISKY_LINE.search(line):
                risky.append(f"{path}: {line[1:].strip()}")
            hosts.update(HOST.findall(line))
    if risky:
        warnings += 1
        lines += ["**⚠️ 外部コードの読み込み・コマンド実行・権限に関わる行**", code_block(risky)]
    new_hosts = sorted(h for h in hosts if not git_ok("grep", "-qF", h, old, cwd=repo))
    if new_hosts:
        warnings += 1
        lines += ["**⚠️ 初めて出てきた接続先**", code_block(new_hosts)]
    if not warnings:
        lines.append("自動チェックで気になる点はありませんでした。")

    def gitlinks(commit):
        rows = [r.split(None, 3) for r in git("ls-tree", "-r", commit, cwd=repo).splitlines() if r.startswith("160000")]
        return {r[3]: r[2] for r in rows}

    def module_url(commit, path):
        text = git("show", f"{commit}:.gitmodules", cwd=repo)
        for block in text.split("[submodule ")[1:]:
            values = dict(re.findall(r"^\s*(\w+)\s*=\s*(\S+)", block, re.M))
            if values.get("path") == path:
                return values["url"]
        raise Stop(f"サブモジュール {path} の取得元が分かりません。")

    before, after = gitlinks(old), gitlinks(new)
    for path in sorted(after):
        if before.get(path) == after[path]:
            continue
        sub_url = module_url(new, path)
        if path not in before or module_url(old, path) != sub_url:
            raise Stop(f"サブモジュール {path} が増えたか、取得元が変わりました: `{sub_url}`")
        with tempfile.TemporaryDirectory() as tmp:
            git("init", "-q", "--bare", cwd=tmp)
            git("fetch", "-q", "--depth=1", sub_url, before[path], after[path], cwd=tmp)
            lines += ["", describe(f"{name} / {path}", sub_url, tmp, before[path], after[path])]
    return "\n".join(lines)


def run(upstream):
    recorded_version, recorded_commit = open(RECORD).read().split()
    git("fetch", "-q", "--no-tags", "--prune", upstream, "+refs/tags/*:refs/upstream-tags/*")
    if git("rev-parse", "-q", "--verify", f"refs/upstream-tags/{recorded_version}^{{commit}}", check=False) != recorded_commit:
        raise Stop(f"取り込み済みの公式タグ {recorded_version} が、消えたか別の内容に付け替えられています。"
                   "公式の告知を確認してください。")

    version = newest_beta()
    commit = git("rev-parse", f"refs/upstream-tags/{version}^{{commit}}")
    if git_ok("merge-base", "--is-ancestor", commit, "HEAD") or version_code(commit) <= version_code("HEAD"):
        return "none", version, ""
    base = git("merge-base", "HEAD", commit, check=False)
    if not base:
        raise Stop(f"公式 {version} の履歴が、今までの履歴とつながっていません。履歴が作り直された可能性があります。")
    if git_ok("rev-parse", "--verify", f"refs/remotes/origin/update/{version}"):
        return "none", version, ""

    report = [f"公式ベータ版 **{version}** を取り込む変更です。取り込むと、公開前の確認待ちになります。", "",
              "- 公式のコミット: " + f"`{commit}`",
              "- 自動チェックは目印を探すだけです。⚠️がなくても安全とは限りません。", "",
              "**公式の変更メモ**",
              code_block(git("log", "--no-merges", "--format=%h %s", f"{base}..{commit}").splitlines()), "",
              describe("SmartTube", upstream, None, base, commit)]
    merge(commit, version)
    return "merged", version, "\n".join(report)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("report")
    parser.add_argument("--upstream", default="https://github.com/yuliskov/SmartTube.git")
    args = parser.parse_args()
    try:
        status, version, report = run(args.upstream)
    except Stop as e:
        status, version, report = "stopped", "", str(e)
    with open(args.report, "w", encoding="utf-8") as f:
        f.write(report[:60000])  # GitHubの本文は65,536文字まで
    print(f"status={status}\nversion={version}\nbranch=update/{version}")


if __name__ == "__main__":
    main()
