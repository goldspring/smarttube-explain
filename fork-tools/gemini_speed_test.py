#!/usr/bin/env python3
"""場面解説プロンプトの応答速度をモデル別に測る。

使い方: python3 gemini_speed_test.py [YouTubeのURL 開始位置(秒 または 分:秒)]
省略時はGoogle公式の公開動画の60秒地点を使う。区間は開始位置から20秒。
キーは環境変数 GEMINI_API_KEY か非表示の入力欄から読み、どこにも書き出さない。
"""
import getpass, json, os, re, statistics, sys, time, urllib.error, urllib.request
from concurrent.futures import ThreadPoolExecutor

BASE = "https://generativelanguage.googleapis.com/v1beta/models/"
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "gemini_speed_result.json")
WINDOW = 20
ROUNDS = 3
TIMEOUT = 180
VARIANTS = [  # 表示名, モデル, 思考レベル
    ("3.8 Flash / 思考medium(既定)", "gemini-3.8-flash", "medium"),
    ("3.8 Flash / 思考low", "gemini-3.8-flash", "low"),
    ("3.5 Flash-Lite / 思考minimal(既定)", "gemini-3.5-flash-lite", "minimal"),
]
PROMPT = """あなたは、動画の場面を日本人の視聴者に解説するアシスタントです。
渡された区間だけを対象に、次の順で日本語で答えてください。

1. 書き起こし: 区間内のセリフを原語のまま書き起こす。聞き取れない箇所は[不明]とする。
2. 意味: 自然な日本語訳。
3. 解説: スラング、慣用表現、文化的背景、現地での日常的な使われ方のうち、日本人に伝わりにくいものを最大3つ。
   それぞれに確信度(高・中・低)を付ける。該当がなければ「特になし」と書き、無理に作らない。

全体で400字程度に収め、前置きは書かないでください。"""


def parse_args(argv):
    if not argv:
        return "9hE5-98ZeCg", 60
    if len(argv) != 2:
        sys.exit("使い方: python3 gemini_speed_test.py [URL 開始位置]")
    m = re.search(r"(?:v=|youtu\.be/|shorts/|^)([\w-]{11})(?![\w-])", argv[0])
    if not m:
        sys.exit("YouTubeの動画IDを読み取れませんでした。")
    try:
        sec = 0
        for p in argv[1].split(":"):
            sec = sec * 60 + int(p)
    except ValueError:
        sys.exit("開始位置は 75 や 1:15 の形で指定してください。")
    return m.group(1), sec


def build(video, start, level):
    return {"contents": [{"role": "user", "parts": [
        {"fileData": {"fileUri": f"https://www.youtube.com/watch?v={video}", "mimeType": "video/mp4"},
         "mediaProcessing": "STATIC",
         "videoMetadata": {"startOffset": f"{start}s", "endOffset": f"{start + WINDOW}s"}},
        {"text": PROMPT}]}],
        "generationConfig": {"maxOutputTokens": 4096, "thinkingConfig": {"thinkingLevel": level.upper()}}}


def call(key, model, body):
    req = urllib.request.Request(
        BASE + model + ":streamGenerateContent?alt=sse", data=json.dumps(body).encode(),
        headers={"Content-Type": "application/json", "x-goog-api-key": key})
    t = time.monotonic()
    first, text, usage, finish = None, "", {}, None
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT) as r:
            for line in r:
                if not line.startswith(b"data:"):
                    continue
                d = json.loads(line[5:])
                usage = d.get("usageMetadata", usage)
                for c in d.get("candidates", []):
                    finish = c.get("finishReason", finish)
                    for p in c.get("content", {}).get("parts", []):
                        if p.get("text") and not p.get("thought"):
                            first = first or time.monotonic() - t
                            text += p["text"]
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            msg = json.loads(raw)
            msg = (msg[0] if isinstance(msg, list) else msg)["error"]["message"]
        except Exception:
            msg = raw[:300]
        return {"error": f"HTTP {e.code}: {msg}", "total": round(time.monotonic() - t, 1)}
    except Exception as e:
        return {"error": f"{type(e).__name__}: {e}", "total": round(time.monotonic() - t, 1)}
    if not text:
        return {"error": f"本文なし (finish={finish})", "total": round(time.monotonic() - t, 1), "usage": usage}
    return {"first": round(first, 1), "total": round(time.monotonic() - t, 1),
            "usage": usage, "finish": finish, "text": text.strip()}


def main():
    video, start = parse_args(sys.argv[1:])
    key = (os.environ.get("GEMINI_API_KEY") or getpass.getpass("Gemini APIキー(表示されません): ")).strip()
    if not key:
        sys.exit("キーが空です。")
    print(f"動画 {video} の {start}〜{start + WINDOW}秒 / {len(VARIANTS)}設定 × {ROUNDS}回\n")
    rows = []
    for n in range(1, ROUNDS + 1):
        with ThreadPoolExecutor(len(VARIANTS)) as ex:  # 3設定を同時に送り、混雑の条件をそろえる
            futs = [(v, ex.submit(call, key, v[1], build(video, start, v[2]))) for v in VARIANTS]
            for v, f in futs:
                r = f.result()
                rows.append({"round": n, "variant": v[0], "model": v[1], "level": v[2], **r})
                print(f"{n}回目 {v[0]}: " + (f"エラー {r['error']} ({r['total']}秒)" if "error" in r
                      else f"最初の文字 {r['first']}秒 / 完了 {r['total']}秒"), flush=True)
        with open(OUT, "w", encoding="utf-8") as f:
            json.dump({"video": video, "start": start, "window": WINDOW, "rows": rows}, f, ensure_ascii=False, indent=1)
        if all("API key not valid" in r.get("error", "") or r.get("error", "").startswith(("HTTP 401", "HTTP 403"))
               for r in rows):
            sys.exit("キーが拒否されたので中止しました。")
    print("\n中央値")
    for name, _, _ in VARIANTS:
        ok = [r for r in rows if r["variant"] == name and "error" not in r]
        if ok:
            print(f"  {name}: 最初の文字 {statistics.median(r['first'] for r in ok)}秒 / "
                  f"完了 {statistics.median(r['total'] for r in ok)}秒 (成功 {len(ok)}/{ROUNDS})")
        else:
            print(f"  {name}: 成功なし")
    print("結果を保存しました:", OUT)


if __name__ == "__main__":
    main()
