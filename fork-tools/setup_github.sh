#!/bin/bash
# 自分用リポジトリの初期設定。途中で止まっても、もう一度実行すれば続きから進む。鍵やパスワードは表示しない。
# 前提: gh auth login --scopes workflow が済んでいて、公開する内容がコミット済みであること
# 使い方: fork-tools/setup_github.sh 所有者/リポジトリ名
set -euo pipefail
repo=${1:?使い方: $0 所有者/リポジトリ名}
cd "$(dirname "$0")/.."
keys=~/.smarttube-explain # 署名の鍵の控え。失うと、アプリを入れ直さない限り更新できなくなる

grep -q "github.com/$repo/" smarttubetv/src/stexplain/res/values/update_urls.xml || { echo "update_urls.xml の更新先が $repo ではありません"; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "コミットしていない変更があります"; exit 1; }

umask 077
mkdir -p "$keys"
if [ ! -f "$keys/release.p12" ]; then
    openssl rand -hex 24 > "$keys/password.txt"
    keytool -genkeypair -keystore "$keys/new.p12" -storetype PKCS12 -storepass:file "$keys/password.txt" \
        -alias release -keyalg RSA -keysize 4096 -validity 18250 -dname "CN=SmartTube explain"
    mv "$keys/new.p12" "$keys/release.p12"
fi
cert=$(keytool -exportcert -keystore "$keys/release.p12" -storepass:file "$keys/password.txt" -alias release | shasum -a 256 | cut -d' ' -f1)
[ "${2:-}" != --key-only ] || { echo "$cert"; exit 0; }

gh repo view "$repo" > /dev/null 2>&1 || gh repo create "$repo" --public --description "SmartTubeに場面解説を足した個人用の派生版(非公式)"
# 取り込みの履歴を保つため、マージコミットだけを許す
gh api -X PATCH "repos/$repo" -F allow_squash_merge=false -F allow_rebase_merge=false -F delete_branch_on_merge=false --silent
gh api -X PUT "repos/$repo/actions/permissions/workflow" -f default_workflow_permissions=read -F can_approve_pull_request_reviews=true --silent

# 取り込みブランチをプッシュするための、このリポジトリ専用の鍵
if ! gh secret list --repo "$repo" | grep -q '^UPDATE_DEPLOY_KEY'; then
    tmp=$(mktemp -d)
    trap 'rm -rf "$tmp"' EXIT
    ssh-keygen -q -t ed25519 -N '' -C fork-update -f "$tmp/key"
    gh repo deploy-key add "$tmp/key.pub" --repo "$repo" --title fork-update --allow-write
    gh secret set UPDATE_DEPLOY_KEY --repo "$repo" < "$tmp/key"
fi

# 公開は自分の承認が必要。mainからだけ使えて、署名の鍵もここにだけ置く
gh api -X PUT "repos/$repo/environments/release" --silent --input - <<JSON
{"reviewers": [{"type": "User", "id": $(gh api user --jq .id)}], "prevent_self_review": false,
 "deployment_branch_policy": {"protected_branches": false, "custom_branch_policies": true}}
JSON
gh api "repos/$repo/environments/release/deployment-branch-policies" --jq '.branch_policies[].name' | grep -qx main ||
    gh api -X POST "repos/$repo/environments/release/deployment-branch-policies" -f name=main --silent
base64 < "$keys/release.p12" | gh secret set KEYSTORE_BASE64 --repo "$repo" --env release
gh secret set KEYSTORE_PASSWORD --repo "$repo" --env release < "$keys/password.txt"
gh variable set CERT_SHA256 --repo "$repo" --env release --body "$cert"

# 最後に送る。ここで最初のビルドが始まる。履歴が300MBほどあるので、送信バッファを広げる
git -c http.postBuffer=1048576000 -c credential.helper= -c credential.helper='!gh auth git-credential' push "https://github.com/$repo.git" HEAD:refs/heads/main
echo "完了。鍵の控え: $keys（パスワード管理アプリなど、別の場所にも保存してください）"
