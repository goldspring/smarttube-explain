#!/usr/bin/env python3
"""Gemini APIのYouTube区間指定が、音声にも効いているかをトークン数で確かめる。

APIキーは環境変数 GEMINI_API_KEY、なければ非表示の入力欄から読む。
キーは画面にも結果ファイルにも書き出さない。自動再試行はしない(無料枠の節約)。
"""
import getpass, json, os, sys, time, urllib.error, urllib.request

BASE = "https://generativelanguage.googleapis.com/v1beta/models/"
MODEL = os.environ.get("GEMINI_MODEL", "gemini-3.8-flash")
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "gemini_clip_result.json")
WINDOW = 20            # 秒
AUDIO_TOK_PER_SEC = 32  # 公式文書の目安

SHORT = {"id": "9hE5-98ZeCg", "sec": 149, "start": 60}
LONG = {"id": "XEzRZ35urlk", "sec": 6763, "start": 1250}

CLIP_PROMPT = ("Transcribe verbatim, in the original language, only the speech you can hear or read "
               "in the supplied video clip. Output the transcript only.")
AGENTIC_PROMPT = ("Transcribe verbatim, in the original language, only the speech between "
                  "{a} and {b} of this video. Output the transcript only.")


def mmss(s):
    return f"{s // 60:02d}:{s % 60:02d}"


def build(video, mode):
    part = {"fileData": {"fileUri": f"https://www.youtube.com/watch?v={video['id']}",
                         "mimeType": "video/mp4"}}
    a, b = video["start"], video["start"] + WINDOW
    if mode == "agentic":
        part["mediaProcessing"] = "AGENTIC"
        prompt = AGENTIC_PROMPT.format(a=mmss(a), b=mmss(b))
    else:
        part["mediaProcessing"] = "STATIC"
        part["videoMetadata"] = {"startOffset": f"{a}s", "endOffset": f"{b}s"}
        if mode == "transcript":
            part["videoMetadata"]["contentLayers"] = ["FRAMES", "TRANSCRIPT"]
        prompt = CLIP_PROMPT
    return {"contents": [{"role": "user", "parts": [part, {"text": prompt}]}],
            "generationConfig": {"maxOutputTokens": 4096}}


def call(key, body):
    req = urllib.request.Request(
        BASE + MODEL + ":generateContent", data=json.dumps(body).encode(),
        headers={"Content-Type": "application/json", "x-goog-api-key": key})
    t = time.time()
    try:
        with urllib.request.urlopen(req, timeout=300) as r:
            data = json.load(r)
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            msg = json.loads(raw)["error"]["message"]
        except Exception:
            msg = raw[:300]
        return {"error": f"HTTP {e.code}: {msg}", "seconds": round(time.time() - t, 1)}
    except Exception as e:
        return {"error": f"{type(e).__name__}: {e}", "seconds": round(time.time() - t, 1)}
    usage = data.get("usageMetadata", {})
    cand = (data.get("candidates") or [{}])[0]
    text = "".join(p.get("text", "") for p in cand.get("content", {}).get("parts", [])
                   if not p.get("thought"))
    return {"seconds": round(time.time() - t, 1), "usage": usage, "text": text.strip(),
            "finish": cand.get("finishReason")}


def by_modality(usage):
    out = {}
    for field in ("promptTokensDetails", "toolUsePromptTokensDetails"):
        for d in usage.get(field, []):
            out[d.get("modality", "?")] = out.get(d.get("modality", "?"), 0) + d.get("tokenCount", 0)
    return out


def verdict(video, res):
    """区間分と全編分のどちらに近いか。"""
    if "error" in res:
        return "失敗"
    audio = by_modality(res["usage"]).get("AUDIO")
    if not audio:
        return "判定不能(音声トークンの内訳なし)"
    clip = WINDOW * AUDIO_TOK_PER_SEC
    if audio <= clip * 2:
        return "正常: 音声も区間だけ"
    if audio >= video["sec"] * AUDIO_TOK_PER_SEC * 0.5:
        return "不具合あり: 音声が全編分"
    return "判定不能(中間の値)"


CASES = [
    ("短い動画・区間指定", SHORT, "clip"),
    ("長い動画・区間指定", LONG, "clip"),
    ("長い動画・区間指定+文字起こし層", LONG, "transcript"),
    ("長い動画・AGENTIC+時刻を文章で指定", LONG, "agentic"),
]


def main():
    key = (os.environ.get("GEMINI_API_KEY") or getpass.getpass("Gemini APIキー(表示されません): ")).strip()
    if not key:
        sys.exit("キーが空です。")
    print(f"モデル: {MODEL} / 区間: {WINDOW}秒 / 4回呼び出します\n")
    results = []
    for name, video, mode in CASES:
        print(f"● {name} ...", flush=True)
        res = call(key, build(video, mode))
        row = {"case": name, "mode": mode, "video": video, **res}
        if "error" in res:
            print("  エラー:", res["error"])
        else:
            u = res["usage"]
            print(f"  {res['seconds']}秒 入力計={u.get('promptTokenCount', 0) + u.get('toolUsePromptTokenCount', 0)}"
                  f" 内訳={by_modality(u)}")
            if mode == "clip":
                row["verdict"] = verdict(video, res)
                print("  判定:", row["verdict"])
            print(f"  書き起こし: {res['text'][:300]!r}")
            print(f"  照合用: https://www.youtube.com/watch?v={video['id']}&t={video['start']}s")
        results.append(row)
        with open(OUT, "w", encoding="utf-8") as f:
            json.dump({"model": MODEL, "window": WINDOW, "results": results}, f, ensure_ascii=False, indent=1)
        if res.get("error", "").startswith(("HTTP 401", "HTTP 403")) or "API key not valid" in res.get("error", ""):
            sys.exit("キーが拒否されたので中止しました。")
    print("\n結果を保存しました:", OUT)


if __name__ == "__main__":
    main()
