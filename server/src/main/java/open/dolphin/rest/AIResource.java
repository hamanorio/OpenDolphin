package open.dolphin.rest;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.inject.Inject;
import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.Consumes;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.PUT;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import open.dolphin.ai.OllamaClient;
import open.dolphin.ai.SoapDraftStore;
import open.dolphin.session.AISummaryServiceBean;

/**
 * ローカル LLM（Ollama）によるカルテ要約と、診察音声アプリ（medical_scribe）からの SOAP 下書きの受け渡し。
 *
 * custom.properties:
 *   ai.ollama.url      既定 http://host.docker.internal:11434
 *   ai.ollama.model    既定 gpt-oss:20b
 *   ai.ollama.think    既定 low（gpt-oss は low / medium / high、qwen3 は true / false）
 *   ai.ollama.num_ctx  既定 16384
 *   ai.ollama.timeout  既定 300（秒）
 *   ai.summary.max_docs   既定 30
 *   ai.summary.max_chars  既定 20000
 */
@Path("/ai")
public class AIResource extends AbstractResource {

    private static final String SYSTEM_PROMPT =
            "あなたは診療所の医師を補助する、カルテ要約の担当者です。\n"
            + "渡されたカルテ（病名・アレルギー・経過記録）だけを根拠に、次回の診察で医師がすぐ状況をつかめる要約を日本語で書いてください。\n"
            + "\n"
            + "決まり:\n"
            + "- カルテに書かれていないことは書かない。推測や診断の提案はしない。\n"
            + "- 情報がない項目は「記載なし」と書く。\n"
            + "- 日付・数値・薬剤名・用量はカルテの表記のまま残す。\n"
            + "- Markdown の記号（#, *, **, 表）は使わず、プレーンテキストで書く。\n"
            + "- 全体で 600 字程度までにまとめる。\n"
            + "\n"
            + "次の見出しで出力してください:\n"
            + "■ 主な病名\n"
            + "■ アレルギー・注意点\n"
            + "■ 経過の要点\n"
            + "■ 現在の処方・治療\n"
            + "■ 次回の確認事項（カルテに記載があるもののみ）";

    @Inject
    private AISummaryServiceBean aiSummaryServiceBean;

    @GET
    @Path("/summary/{pid}")
    @Produces(MediaType.TEXT_PLAIN + ";charset=UTF-8")
    public String getSummary(@Context HttpServletRequest servletReq, @PathParam("pid") String pid) {

        Properties config = loadConfig();
        int maxDocs = intProp(config, "ai.summary.max_docs", 30);
        int maxChars = intProp(config, "ai.summary.max_chars", 20000);

        String fid = getRemoteFacility(servletReq.getRemoteUser());
        String chart = aiSummaryServiceBean.buildChartText(fid, pid, maxDocs, maxChars);
        if (chart == null) {
            throw error(Response.Status.NOT_FOUND, "患者のカルテが見つかりません: " + pid);
        }

        OllamaClient client = new OllamaClient(
                config.getProperty("ai.ollama.url", "http://host.docker.internal:11434"),
                config.getProperty("ai.ollama.model", "gpt-oss:20b"),
                config.getProperty("ai.ollama.think", "low"),
                intProp(config, "ai.ollama.num_ctx", 16384),
                intProp(config, "ai.ollama.timeout", 300) * 1000);

        long start = System.currentTimeMillis();
        try {
            String summary = client.chat(SYSTEM_PROMPT, "以下のカルテを要約してください。\n\n" + chart);
            Logger.getLogger("open.dolphin").log(Level.INFO, "AI summary: model={0} input={1}chars output={2}chars {3}ms",
                    new Object[]{client.getModel(), chart.length(), summary.length(), System.currentTimeMillis() - start});
            return summary;
        } catch (IOException e) {
            Logger.getLogger("open.dolphin").log(Level.WARNING, "AI summary failed", e);
            throw error(Response.Status.BAD_GATEWAY, "ローカル LLM に接続できませんでした: " + e.getMessage());
        }
    }

    private static final int MAX_DRAFT_CHARS = 20000;

    /**
     * medical_scribe から SOAP 下書きを受け取り、カルテに取り込まれるまで預かる。
     * 同じ患者の前の下書きは置き換える。
     */
    @PUT
    @Path("/soapdraft/{pid}")
    @Consumes(MediaType.TEXT_PLAIN)
    @Produces(MediaType.TEXT_PLAIN + ";charset=UTF-8")
    public String putSoapDraft(@Context HttpServletRequest servletReq, @PathParam("pid") String pid, String text) {
        if (text == null || text.trim().isEmpty()) {
            throw error(Response.Status.BAD_REQUEST, "下書きが空です");
        }
        if (text.length() > MAX_DRAFT_CHARS) {
            throw error(Response.Status.BAD_REQUEST, "下書きが長すぎます（" + MAX_DRAFT_CHARS + " 文字まで）");
        }
        SoapDraftStore.put(getFidPid(servletReq.getRemoteUser(), pid), text);
        Logger.getLogger("open.dolphin").log(Level.INFO, "SOAP draft received: pid={0} {1}chars", new Object[]{pid, text.length()});
        return "OK";
    }

    /**
     * 預かっている SOAP 下書きを取り出す（取り出すと消える）。下書きがなければ空文字。
     */
    @POST
    @Path("/soapdraft/{pid}/take")
    @Produces(MediaType.TEXT_PLAIN + ";charset=UTF-8")
    public String takeSoapDraft(@Context HttpServletRequest servletReq, @PathParam("pid") String pid) {
        SoapDraftStore.Draft draft = SoapDraftStore.take(getFidPid(servletReq.getRemoteUser(), pid));
        return draft == null ? "" : draft.text;
    }

    private static WebApplicationException error(Response.Status status, String message) {
        return new WebApplicationException(Response.status(status)
                .entity(message).type(MediaType.TEXT_PLAIN + ";charset=UTF-8").build());
    }

    private static Properties loadConfig() {
        Properties config = new Properties();
        File f = new File(System.getProperty("jboss.home.dir"), "custom.properties");
        try (InputStreamReader r = new InputStreamReader(new FileInputStream(f), "JISAutoDetect")) {
            config.load(r);
        } catch (IOException e) {
            Logger.getLogger("open.dolphin").log(Level.WARNING, "custom.properties を読めません", e);
        }
        return config;
    }

    private static int intProp(Properties p, String key, int def) {
        try {
            return Integer.parseInt(p.getProperty(key, String.valueOf(def)).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
