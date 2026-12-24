#!/bin/bash
# アプリと同じコードで複数のモデルに同じ場面を解説させ、速さと文章を比べる。キーは保存しない。
# 使い方: fork-tools/compare_models.sh [動画ID 最初(秒) 最後(秒)]
# 結果: fork-tools/model_compare_動画ID_最初-最後.md
if [ $# -eq 0 ]; then
    set -- 7QhqIWHbyD4 8 28
fi
SCENE_EXPLAIN_MAIN=ModelCompareCli exec "$(dirname "$0")/scene_explain.sh" "$@"
