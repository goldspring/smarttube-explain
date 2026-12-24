package fork.sceneexplain;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/** 同じ場面を複数のモデルに同時に解説させて比べる。compare_models.sh から使う。 */
public class ModelCompareCli {
    private static final int ROUNDS = 2;
    private static final long LIMIT_MS = 45_000;
    private static final GeminiModel[] MODELS = {
            GeminiModel.DEFAULT,
            new GeminiModel("gemini-3.6-flash", "MINIMAL"),
            new GeminiModel("gemini-3.8-flash", "LOW"),
            new GeminiModel("gemini-helium", "MINIMAL"),
            new GeminiModel("gemini-helium", "LOW"),
            new GeminiModel("gemini-4-hydrogen", "LOW"),
            new GeminiModel("gemini-4-neon", "LOW"),
    };

    public static void main(String[] args) throws Exception {
        int start = Integer.parseInt(args[2]);
        int end = Integer.parseInt(args[3]);
        StringBuilder table = new StringBuilder("| モデル / 思考量 | 回 | 最初の文字 | 完了 | 結果 |\n|---|---|---|---|---|\n");
        StringBuilder texts = new StringBuilder();

        for (int round = 1; round <= ROUNDS; round++) {
            System.out.println(round + "/" + ROUNDS + "回目: " + MODELS.length + "通りを同時に実行中(最長" + LIMIT_MS / 1000 + "秒)");
            List<Run> runs = new ArrayList<>();
            for (GeminiModel model : MODELS) {
                Run run = new Run(model);
                run.request = new GeminiRequest(args[0], model, System.getenv("GEMINI_API_KEY"),
                        ScenePrompt.build(model, args[1], null, start, end), run);
                run.thread = new Thread(run.request);
                run.thread.setDaemon(true);
                run.thread.start();
                runs.add(run);
            }
            long deadline = System.nanoTime() + LIMIT_MS * 1_000_000;
            for (Run run : runs) {
                run.thread.join(Math.max(1, (deadline - System.nanoTime()) / 1_000_000));
                run.request.cancel();
                synchronized (run) {
                    String name = run.model.id + " / " + run.model.thinkingLevel;
                    String result = (run.result == null ? "時間切れ" : run.result) + (run.retried ? "(やり直しあり)" : "");
                    String row = "| " + name + " | " + round + " | " + run.first + " | " + run.total + " | "
                            + result.replace("\n", " ").replace("|", "/") + " |\n";
                    System.out.print(row);
                    table.append(row);
                    texts.append("\n## ").append(name).append("（").append(round).append("回目）\n\n").append(run.text).append("\n");
                }
            }
        }

        Path file = Paths.get("fork-tools", "model_compare_" + args[1] + "_" + start + "-" + end + ".md");
        String header = "# https://www.youtube.com/watch?v=" + args[1] + " " + start + "〜" + end + "秒\n\n";
        Files.write(file, (header + table + texts).getBytes("UTF-8"));
        System.out.println("文章も含めた結果: " + file);
    }

    private static class Run implements GeminiRequest.Listener {
        final GeminiModel model;
        final long startedAt = System.nanoTime();
        GeminiRequest request;
        Thread thread;
        String first = "-";
        String total = "-";
        String text = "";
        String result;
        boolean retried;

        Run(GeminiModel model) {
            this.model = model;
        }

        @Override
        public synchronized void onText(String text) {
            if (this.text.isEmpty()) {
                first = seconds();
            }
            this.text = text;
        }

        @Override
        public synchronized void onRetry() {
            retried = true;
            first = "-"; // 途切れた回ではなく、読める文章が始まった時刻を測る
            text = "";
        }

        @Override
        public synchronized void onDone(boolean isComplete) {
            total = seconds();
            result = isComplete ? "完了" : "途中で終了";
        }

        @Override
        public synchronized void onError(GeminiRequest.Problem problem, String detail) {
            total = seconds();
            result = problem + " " + detail;
        }

        private String seconds() {
            return String.format("%.1f秒", (System.nanoTime() - startedAt) / 1e9);
        }
    }
}
