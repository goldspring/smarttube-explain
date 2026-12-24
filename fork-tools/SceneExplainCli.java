package fork.sceneexplain;

import org.json.JSONObject;

/** アプリと同じ問い合わせコードを手元で動かす。scene_explain.sh から使う。 */
public class SceneExplainCli {
    public static void main(String[] args) throws Exception {
        String key = System.getenv("GEMINI_API_KEY");
        long startedAt = System.nanoTime();
        JSONObject body = ScenePrompt.build(GeminiModel.DEFAULT, args[1], null, Integer.parseInt(args[2]), Integer.parseInt(args[3]));
        new GeminiRequest(args[0], GeminiModel.DEFAULT, key, body, new GeminiRequest.Listener() {
            private String mText = "";

            @Override
            public void onText(String text) {
                if (mText.isEmpty()) {
                    System.out.println("[最初の文字まで " + seconds() + "秒]");
                }
                mText = text;
            }

            @Override
            public void onRetry() {
                System.out.println("[やり直し " + seconds() + "秒]");
            }

            @Override
            public void onDone(boolean isComplete) {
                System.out.println(mText + "\n[" + (isComplete ? "完了 " : "途中で終了 ") + seconds() + "秒]");
            }

            @Override
            public void onError(GeminiRequest.Problem problem, String detail) {
                System.out.println("[エラー " + problem + " " + detail + "]");
            }

            private String seconds() {
                return String.format("%.1f", (System.nanoTime() - startedAt) / 1e9);
            }
        }).run();
    }
}
