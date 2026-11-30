package open.dolphin.ai;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.codehaus.jackson.JsonNode;
import org.codehaus.jackson.map.ObjectMapper;

/**
 * ローカルの Ollama（/api/chat）を呼び出す最小限のクライアント。
 * データは指定した URL 以外には送らない。
 */
public class OllamaClient {

    private final String baseUrl;
    private final String model;
    private final String think;
    private final int numCtx;
    private final int timeoutMillis;

    /**
     * @param baseUrl 例: http://host.docker.internal:11434
     * @param model 例: qwen3:14b
     * @param think "true" / "false" / "low" / "medium" / "high"。null なら送らない
     * @param numCtx コンテキスト長（トークン）
     * @param timeoutMillis 応答待ちの上限
     */
    public OllamaClient(String baseUrl, String model, String think, int numCtx, int timeoutMillis) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.model = model;
        this.think = think;
        this.numCtx = numCtx;
        this.timeoutMillis = timeoutMillis;
    }

    public String getModel() {
        return model;
    }

    public String chat(String system, String user) throws IOException {

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", false);
        if (think != null && !think.isEmpty()) {
            if ("true".equalsIgnoreCase(think) || "false".equalsIgnoreCase(think)) {
                body.put("think", Boolean.valueOf(think));
            } else {
                body.put("think", think);
            }
        }
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(message("system", system));
        messages.add(message("user", user));
        body.put("messages", messages);
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("num_ctx", numCtx);
        options.put("temperature", 0.2);
        body.put("options", options);

        ObjectMapper mapper = new ObjectMapper();
        byte[] payload = mapper.writeValueAsBytes(body);

        HttpURLConnection con = (HttpURLConnection) new URL(baseUrl + "/api/chat").openConnection();
        con.setRequestMethod("POST");
        con.setDoOutput(true);
        con.setConnectTimeout(10000);
        con.setReadTimeout(timeoutMillis);
        con.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        try (OutputStream out = con.getOutputStream()) {
            out.write(payload);
        }

        int status = con.getResponseCode();
        InputStream in = status < 400 ? con.getInputStream() : con.getErrorStream();
        String response = in != null ? readAll(in) : "";
        if (status >= 400) {
            throw new IOException("Ollama がエラーを返しました (HTTP " + status + "): " + response);
        }

        JsonNode content = mapper.readTree(response).path("message").path("content");
        if (content.isMissingNode()) {
            throw new IOException("Ollama の応答に本文がありません: " + response);
        }
        // 推論過程が本文に混ざるモデルへの対策
        return content.getTextValue()
                .replaceAll("(?s)<think>.*?</think>", "")
                .replaceAll("(?m)[ \\t\u3000]+$", "")
                .trim();
    }

    private static String readAll(InputStream in) throws IOException {
        try (InputStream is = in) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = is.read(b)) != -1) {
                buf.write(b, 0, n);
            }
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static Map<String, String> message(String role, String content) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("role", role);
        m.put("content", content);
        return m;
    }
}
