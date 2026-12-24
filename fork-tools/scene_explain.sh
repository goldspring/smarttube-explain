#!/bin/bash
# アプリと同じコードでGeminiに解説させ、結果を表示する。キーは非表示で入力し、どこにも保存しない。
# 使い方: fork-tools/scene_explain.sh 動画ID 最初(秒) 最後(秒)
set -euo pipefail
[ $# -eq 3 ] || { echo "使い方: $0 動画ID 最初(秒) 最後(秒)"; exit 1; }
cd "$(dirname "$0")/.."
json=$(find ~/.gradle/caches/modules-2 -name 'json-20180813.jar' | head -1)
[ -n "$json" ] || { echo "先に ./gradlew でアプリを一度ビルドしてください"; exit 1; }
main=${SCENE_EXPLAIN_MAIN:-SceneExplainCli}
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
src=common/src/main/java/fork/sceneexplain
javac -encoding UTF-8 -cp "$json" -d "$out" "$src/GeminiModel.java" "$src/ScenePrompt.java" "$src/GeminiRequest.java" "fork-tools/$main.java"
if [ -z "${GEMINI_API_KEY:-}" ]; then
    read -rsp "Gemini APIキー(表示されません): " GEMINI_API_KEY
    echo
fi
export GEMINI_API_KEY
java -Dfile.encoding=UTF-8 -cp "$out:$json" "fork.sceneexplain.$main" "${SCENE_EXPLAIN_URL:-https://generativelanguage.googleapis.com}" "$@"
