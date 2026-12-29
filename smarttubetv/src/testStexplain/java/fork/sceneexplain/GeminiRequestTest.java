package fork.sceneexplain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class GeminiRequestTest {
    private static final String KEY = "dummy-key";
    private static final GeminiModel MODEL = new GeminiModel("test-model", "LOW");
    private final List<String> mRequests = Collections.synchronizedList(new ArrayList<>());
    private final List<String> mLog = new ArrayList<>();
    private ServerSocket mServer;

    @After
    public void tearDown() throws IOException {
        if (mServer != null) {
            mServer.close();
        }
    }

    @Test
    public void streamsTextAndIgnoresThoughts() throws Exception {
        run(ok(event("考え中", true, null), event("【文字", false, null), event("起こし】", false, "STOP")));
        assertEquals("[text:【文字, text:【文字起こし】, done:true]", mLog.toString());
        assertTrue(mRequests.get(0).startsWith("POST /v1beta/models/test-model:streamGenerateContent?alt=sse"));
        assertTrue(mRequests.get(0).toLowerCase().contains("x-goog-api-key: " + KEY));
        assertFalse(mRequests.get(0).split("\r\n")[0].contains(KEY));
        assertTrue(mRequests.get(0).contains("\"thinkingLevel\":\"LOW\""));
    }

    @Test
    public void retriesOnceWhenCutOff() throws Exception {
        run(ok(event("途中", false, null)), ok(event("全部", false, "STOP")));
        assertEquals("[text:途中, retry, text:全部, done:true]", mLog.toString());
    }

    @Test
    public void reportsIncompleteAfterSecondCutOff() throws Exception {
        run(ok(event("途中", false, null)), ok(event("途中", false, "MAX_TOKENS")));
        assertEquals("[text:途中, retry, text:途中, done:false]", mLog.toString());
    }

    @Test
    public void retriesWhenBusy() throws Exception {
        run(error(503, "high demand"), error(503, "high demand"));
        assertEquals("[retry, error:BUSY:HTTP 503: high demand]", mLog.toString());
    }

    @Test
    public void doesNotRetryKeyOrQuotaErrors() throws Exception {
        run(error(400, "API key not valid. Please pass a valid API key."));
        assertEquals("[error:KEY:HTTP 400: API key not valid. Please pass a valid API key.]", mLog.toString());
        mLog.clear();
        mServer.close();
        run(error(429, "quota"));
        assertEquals("[error:QUOTA:HTTP 429: quota]", mLog.toString());
    }

    @Test
    public void privateVideoIsNotKeyError() throws Exception {
        run(error(403, "The caller does not have permission"));
        assertEquals("[error:OTHER:HTTP 403: The caller does not have permission]", mLog.toString());
    }

    @Test
    public void reportsBlockedAnswer() throws Exception {
        run(ok("data: {\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}\r\n\r\n"));
        assertEquals("[error:BLOCKED:SAFETY]", mLog.toString());
    }

    @Test
    public void staysSilentAfterCancel() throws Exception {
        serve(ok(event("届かない", false, "STOP")));
        GeminiRequest request = request();
        request.cancel();
        request.run();
        assertEquals("[]", mLog.toString());
    }

    @Test
    public void promptSeparatesContextFromScene() throws Exception {
        JSONArray parts = parts(ScenePrompt.build(MODEL, "9hE5-98ZeCg", "題名", 60, 80));
        assertEquals("20s", offset(parts, 2, "startOffset"));
        assertEquals("60s", offset(parts, 2, "endOffset"));
        assertEquals("60s", offset(parts, 4, "startOffset"));
        assertEquals("80s", offset(parts, 4, "endOffset"));

        parts = parts(ScenePrompt.build(MODEL, "9hE5-98ZeCg", null, 0, 5)); // 冒頭には直前の場面がない
        assertEquals(3, parts.length());
        assertEquals("0s", offset(parts, 1, "startOffset"));
    }

    @Test
    public void fallsBackWhenSavedModelIsGone() {
        assertEquals("gemini-helium", GeminiModel.find("gemini-helium").id);
        assertEquals(GeminiModel.DEFAULT, GeminiModel.find("removed-model"));
        assertEquals(GeminiModel.DEFAULT, GeminiModel.find(null));
    }

    private static JSONArray parts(JSONObject body) throws JSONException {
        return body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts");
    }

    private static String offset(JSONArray parts, int index, String name) throws JSONException {
        return parts.getJSONObject(index).getJSONObject("videoMetadata").getString(name);
    }

    private void run(byte[]... responses) throws Exception {
        serve(responses);
        request().run();
    }

    private GeminiRequest request() throws JSONException {
        return new GeminiRequest("http://127.0.0.1:" + mServer.getLocalPort(), MODEL, KEY,
                ScenePrompt.build(MODEL, "9hE5-98ZeCg", "題名", 60, 80), new GeminiRequest.Listener() {
            @Override
            public void onText(String text) {
                mLog.add("text:" + text);
            }

            @Override
            public void onRetry() {
                mLog.add("retry");
            }

            @Override
            public void onDone(boolean isComplete) {
                mLog.add("done:" + isComplete);
            }

            @Override
            public void onError(GeminiRequest.Problem problem, String detail) {
                mLog.add("error:" + problem + ":" + detail);
            }
        });
    }

    /** 渡した応答を1接続に1つずつ返す。 */
    private void serve(byte[]... responses) throws IOException {
        ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
        mServer = server;
        Thread thread = new Thread(() -> {
            for (byte[] response : responses) {
                try (Socket socket = server.accept()) {
                    mRequests.add(readRequest(socket.getInputStream()));
                    socket.getOutputStream().write(response);
                } catch (IOException e) {
                    return;
                }
            }
        });
        thread.setDaemon(true);
        thread.start();
    }

    private static String readRequest(InputStream in) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        int headerEnd = -1;
        int length = 0;
        while (headerEnd < 0 || data.size() < headerEnd + length) {
            int b = in.read();
            if (b < 0) {
                break;
            }
            data.write(b);
            if (headerEnd < 0 && b == '\n' && data.toString("UTF-8").endsWith("\r\n\r\n")) {
                headerEnd = data.size();
                String header = data.toString("UTF-8").toLowerCase();
                length = Integer.parseInt(header.split("content-length: ")[1].split("\r\n")[0]);
            }
        }
        return data.toString("UTF-8");
    }

    private static String event(String text, boolean thought, String finish) throws JSONException {
        JSONObject part = new JSONObject().put("text", text).put("thought", thought);
        JSONObject candidate = new JSONObject().put("content", new JSONObject().put("parts", new JSONArray().put(part)));
        if (finish != null) {
            candidate.put("finishReason", finish);
        }
        return "data: " + new JSONObject().put("candidates", new JSONArray().put(candidate)) + "\r\n\r\n";
    }

    private static byte[] ok(String... events) throws IOException {
        return response("200 OK", "text/event-stream", String.join("", events));
    }

    private static byte[] error(int code, String message) throws IOException, JSONException {
        return response(code + " Error", "application/json",
                new JSONObject().put("error", new JSONObject().put("code", code).put("message", message)).toString());
    }

    private static byte[] response(String status, String type, String body) throws IOException {
        return ("HTTP/1.1 " + status + "\r\nContent-Type: " + type + "\r\nConnection: close\r\n\r\n" + body).getBytes("UTF-8");
    }
}
