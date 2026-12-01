package open.dolphin.ai;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 診察音声アプリ（medical_scribe）から届いた SOAP 下書きを、カルテに取り込まれるまで預かる。
 * サーバーのメモリにだけ置く（再起動すると消える。下書きは medical_scribe 側にも残っている）。
 */
public final class SoapDraftStore {

    /** 取り込まれないまま、これより古くなった下書きは捨てる */
    private static final long EXPIRE_MILLIS = 24L * 60 * 60 * 1000;

    public static final class Draft {
        public final String text;
        public final long created;

        Draft(String text, long created) {
            this.text = text;
            this.created = created;
        }
    }

    private static final Map<String, Draft> DRAFTS = new ConcurrentHashMap<>();

    private SoapDraftStore() {
    }

    /** 下書きを預かる（同じ患者の前の下書きは置き換える）。 */
    public static void put(String fidPid, String text) {
        purge();
        DRAFTS.put(fidPid, new Draft(text, System.currentTimeMillis()));
    }

    /** 下書きを取り出して消す。なければ null。 */
    public static Draft take(String fidPid) {
        purge();
        return DRAFTS.remove(fidPid);
    }

    /** 下書きを見る（消さない）。なければ null。 */
    public static Draft peek(String fidPid) {
        purge();
        return DRAFTS.get(fidPid);
    }

    private static void purge() {
        long limit = System.currentTimeMillis() - EXPIRE_MILLIS;
        for (Iterator<Draft> it = DRAFTS.values().iterator(); it.hasNext();) {
            if (it.next().created < limit) {
                it.remove();
            }
        }
    }
}
