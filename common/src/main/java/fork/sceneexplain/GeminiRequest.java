package fork.sceneexplain;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;

/** Geminiへの1回分の問い合わせ。届いた文章を順に知らせる。混雑や途切れのときは1回だけやり直す。 */
class GeminiRequest implements Runnable {
    enum Problem { KEY, QUOTA, BUSY, BLOCKED, NETWORK, OTHER }

    /** 問い合わせ用のスレッドから呼ばれる。 */
    interface Listener {
        /** これまでに届いた全文。やり直したときは最初からの文章に置き換わる。 */
        void onText(String text);
        void onRetry();
        void onDone(boolean isComplete);
        void onError(Problem problem, String detail);
    }

    private static final Charset UTF_8 = Charset.forName("UTF-8");
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 60_000;
    private static final int MAX_ATTEMPTS = 2;
    private static final long RETRY_DELAY_MS = 1_500;

    private final String mUrl;
    private final String mKey;
    private final byte[] mBody;
    private final Listener mListener;
    private volatile boolean mIsCancelled;
    private volatile HttpURLConnection mConnection;

    GeminiRequest(String baseUrl, GeminiModel model, String key, JSONObject body, Listener listener) {
        mUrl = baseUrl + "/v1beta/models/" + model.id + ":streamGenerateContent?alt=sse";
        mKey = key;
        mBody = body.toString().getBytes(UTF_8);
        mListener = listener;
    }

    void start() {
        new Thread(this, "SceneExplain").start();
    }

    /** これ以降は何も知らせない。切断は通信なので、画面のスレッドでは行わない。 */
    void cancel() {
        mIsCancelled = true;
        HttpURLConnection connection = mConnection;
        if (connection != null) {
            new Thread(connection::disconnect, "SceneExplainCancel").start();
        }
    }

    @Override
    public void run() {
        for (int attempt = 1; !mIsCancelled; attempt++) {
            boolean isLast = attempt == MAX_ATTEMPTS;
            try {
                boolean isComplete = load();
                if (mIsCancelled) {
                    return;
                }
                if (isComplete || isLast) {
                    mListener.onDone(isComplete);
                    return;
                }
            } catch (Failure e) {
                if (mIsCancelled) {
                    return;
                }
                if (isLast || (e.problem != Problem.BUSY && e.problem != Problem.NETWORK)) {
                    mListener.onError(e.problem, e.getMessage());
                    return;
                }
            }
            mListener.onRetry();
            try {
                Thread.sleep(RETRY_DELAY_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** @return 最後まで届いたか。通信が途中で終わったり、文章が長すぎて切れたりしたら false */
    private boolean load() throws Failure {
        try {
            HttpURLConnection connection = (HttpURLConnection) new URL(mUrl).openConnection();
            mConnection = connection;
            try {
                connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(READ_TIMEOUT_MS);
                connection.setInstanceFollowRedirects(false); // キーを別の場所へ送らない
                connection.setRequestMethod("POST");
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setRequestProperty("x-goog-api-key", mKey);
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(mBody.length);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(mBody);
                }

                int code = connection.getResponseCode();
                if (code != 200) {
                    throw toFailure(code, readAll(connection.getErrorStream()));
                }
                return readEvents(connection.getInputStream());
            } finally {
                connection.disconnect();
            }
        } catch (IOException e) {
            throw new Failure(Problem.NETWORK, e.getClass().getSimpleName());
        } catch (JSONException e) {
            throw new Failure(Problem.OTHER, "JSONException");
        }
    }

    private boolean readEvents(InputStream stream) throws IOException, JSONException, Failure {
        StringBuilder text = new StringBuilder();
        String finish = null;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, UTF_8))) {
            String line;
            while (!mIsCancelled && (line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) {
                    continue;
                }
                JSONObject event = new JSONObject(line.substring(5));
                if (event.has("error")) {
                    throw toFailure(event.getJSONObject("error").optInt("code"), event.toString());
                }
                JSONObject feedback = event.optJSONObject("promptFeedback");
                if (feedback != null && feedback.has("blockReason")) {
                    throw new Failure(Problem.BLOCKED, feedback.optString("blockReason"));
                }
                JSONArray candidates = event.optJSONArray("candidates");
                JSONObject candidate = candidates != null ? candidates.optJSONObject(0) : null;
                if (candidate == null) {
                    continue;
                }
                if (candidate.has("finishReason")) {
                    finish = candidate.optString("finishReason");
                }
                if (appendText(candidate, text) && !mIsCancelled) {
                    mListener.onText(text.toString());
                }
            }
        }

        if (finish != null && text.length() == 0) {
            throw new Failure(Problem.BLOCKED, finish);
        }
        return "STOP".equals(finish);
    }

    private static boolean appendText(JSONObject candidate, StringBuilder text) {
        JSONObject content = candidate.optJSONObject("content");
        JSONArray parts = content != null ? content.optJSONArray("parts") : null;
        int before = text.length();

        for (int i = 0; parts != null && i < parts.length(); i++) {
            JSONObject part = parts.optJSONObject(i);
            if (part != null && !part.optBoolean("thought")) {
                text.append(part.optString("text"));
            }
        }
        return text.length() > before;
    }

    private static Failure toFailure(int code, String body) {
        String message = "";
        try {
            Object json = new JSONTokener(body).nextValue();
            Object first = json instanceof JSONArray ? ((JSONArray) json).opt(0) : json;
            JSONObject error = first instanceof JSONObject ? ((JSONObject) first).optJSONObject("error") : null;
            message = error != null ? error.optString("message") : "";
        } catch (JSONException e) {
            // JSONでない応答は、番号だけを伝える
        }

        String detail = "HTTP " + code + (message.isEmpty() ? "" : ": " + message);
        // 403は非公開動画でも返るので、番号ではなく文面でキーの問題かを見分ける
        if (code == 401 || message.toLowerCase().contains("api key")) {
            return new Failure(Problem.KEY, detail);
        }
        return new Failure(code == 429 ? Problem.QUOTA : code >= 500 ? Problem.BUSY : Problem.OTHER, detail);
    }

    private static String readAll(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        StringBuilder result = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                result.append(line).append('\n');
            }
        }
        return result.toString();
    }

    private static class Failure extends Exception {
        final Problem problem;

        Failure(Problem problem, String detail) {
            super(detail);
            this.problem = problem;
        }
    }
}
