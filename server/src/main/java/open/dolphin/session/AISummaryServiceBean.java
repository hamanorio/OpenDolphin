package open.dolphin.session;

import java.beans.XMLDecoder;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.ejb.Stateless;
import javax.inject.Named;
import javax.persistence.EntityManager;
import javax.persistence.NoResultException;
import javax.persistence.PersistenceContext;
import open.dolphin.infomodel.*;

/**
 * AI要約のために、患者のカルテ（アレルギー・病名・経過記録・オーダー）をプレーンテキストにまとめる。
 * 氏名・患者ID・住所などの個人を特定する情報は含めない。
 */
@Named
@Stateless
public class AISummaryServiceBean {

    private static final String QUERY_PATIENT = "from PatientModel p where p.facilityId=:fid and p.patientId=:pid";
    private static final String QUERY_KARTE = "from KarteBean k where k.patient.id=:patientPk";
    private static final String QUERY_ALLERGY = "from ObservationModel o where o.karte.id=:karteId and o.observation='Allergy'";
    private static final String QUERY_DIAGNOSIS = "from RegisteredDiagnosisModel r where r.karte.id=:karteId order by r.started";
    private static final String QUERY_DOCUMENT = "from DocumentModel d where d.karte.id=:karteId and d.status='F' order by d.started desc";
    private static final String QUERY_MODULE = "from ModuleModel m where m.document.id=:id order by m.id";

    private static final Pattern TEXT_ELEMENT = Pattern.compile("<text>(.*?)</text>", Pattern.DOTALL);

    @PersistenceContext
    private EntityManager em;

    /**
     * カルテの内容をテキストにする。
     * @param fid 施設ID
     * @param pid 患者ID
     * @param maxDocs 含める文書の最大数（新しい順）
     * @param maxChars 経過記録部分の最大文字数（超えた分は古い文書から省く）
     * @return カルテのテキスト。患者が見つからなければ null
     */
    public String buildChartText(String fid, String pid, int maxDocs, int maxChars) {

        PatientModel patient;
        try {
            patient = (PatientModel) em.createQuery(QUERY_PATIENT)
                    .setParameter("fid", fid)
                    .setParameter("pid", pid)
                    .getSingleResult();
        } catch (NoResultException e) {
            return null;
        }

        List<KarteBean> kartes = em.createQuery(QUERY_KARTE)
                .setParameter("patientPk", patient.getId())
                .getResultList();
        if (kartes.isEmpty()) {
            return null;
        }
        long karteId = kartes.get(0).getId();

        StringBuilder sb = new StringBuilder();

        // 患者の基本情報（年齢・性別のみ）
        sb.append("【患者】");
        sb.append(nz(patient.getAgeBirthday(), "年齢不明")).append(" / ").append(nz(patient.getGenderDesc(), "性別不明"));
        sb.append("\n\n");

        // アレルギー
        List<ObservationModel> allergies = em.createQuery(QUERY_ALLERGY)
                .setParameter("karteId", karteId)
                .getResultList();
        sb.append("【アレルギー】\n");
        if (allergies.isEmpty()) {
            sb.append("登録なし\n");
        }
        for (ObservationModel o : allergies) {
            sb.append("- ").append(o.getPhenomenon());
            if (o.getCategoryValue() != null) {
                sb.append("（").append(o.getCategoryValue()).append("）");
            }
            if (o.getMemo() != null && !o.getMemo().isEmpty()) {
                sb.append(" ").append(o.getMemo());
            }
            sb.append("\n");
        }
        sb.append("\n");

        // 病名
        List<RegisteredDiagnosisModel> diagnoses = em.createQuery(QUERY_DIAGNOSIS)
                .setParameter("karteId", karteId)
                .getResultList();
        sb.append("【病名】\n");
        if (diagnoses.isEmpty()) {
            sb.append("登録なし\n");
        }
        for (RegisteredDiagnosisModel d : diagnoses) {
            sb.append("- ").append(d.getDiagnosis());
            sb.append(" 開始:").append(nz(d.getStartDate(), "不明"));
            if (d.getEndDate() != null && !d.getEndDate().isEmpty()) {
                sb.append(" 終了:").append(d.getEndDate());
                if (d.getOutcomeDesc() != null) {
                    sb.append("（").append(d.getOutcomeDesc()).append("）");
                }
            } else {
                sb.append("（継続中）");
            }
            sb.append("\n");
        }
        sb.append("\n");

        // 経過記録（新しい順に取り、文字数の上限まで。出力は古い順）
        List<DocumentModel> docs = em.createQuery(QUERY_DOCUMENT)
                .setParameter("karteId", karteId)
                .setMaxResults(maxDocs)
                .getResultList();
        List<String> entries = new ArrayList<>();
        int total = 0;
        int omitted = 0;
        for (DocumentModel doc : docs) {
            String entry = documentToText(doc);
            if (total + entry.length() > maxChars && !entries.isEmpty()) {
                omitted = docs.size() - entries.size();
                break;
            }
            entries.add(entry);
            total += entry.length();
        }
        sb.append("【経過記録】（").append(entries.size()).append("件、古い順）\n");
        if (omitted > 0) {
            sb.append("※ これより古い ").append(omitted).append(" 件は長さの上限のため省略\n");
        }
        if (entries.isEmpty()) {
            sb.append("記録なし\n");
        }
        for (int i = entries.size() - 1; i >= 0; i--) {
            sb.append(entries.get(i));
        }
        return sb.toString();
    }

    private String documentToText(DocumentModel doc) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd");
        StringBuilder sb = new StringBuilder();
        sb.append("--- ").append(sdf.format(doc.getStarted())).append(" ---\n");

        List<ModuleModel> modules = em.createQuery(QUERY_MODULE)
                .setParameter("id", doc.getId())
                .getResultList();
        StringBuilder soa = new StringBuilder();
        StringBuilder plan = new StringBuilder();
        for (ModuleModel m : modules) {
            Object bean = decode(m.getBeanBytes());
            String role = m.getModuleInfoBean().getStampRole();
            if (bean instanceof ProgressCourse) {
                String text = freeTextToPlain(((ProgressCourse) bean).getFreeText());
                if (!text.isEmpty()) {
                    (IInfoModel.ROLE_SOA_SPEC.equals(role) ? soa : plan).append(text).append("\n");
                }
            } else if (bean instanceof ClaimBundle && !IInfoModel.ENTITY_BASE_CHARGE_ORDER.equals(m.getModuleInfoBean().getEntity())) {
                // 初診料・再診料などの基本料は診療内容ではないので含めない
                plan.append(bundleToText(m.getModuleInfoBean().getStampName(), (ClaimBundle) bean)).append("\n");
            }
        }
        if (soa.length() > 0) {
            sb.append("[所見]\n").append(soa);
        }
        if (plan.length() > 0) {
            sb.append("[処置・処方]\n").append(plan);
        }
        return sb.toString();
    }

    private String bundleToText(String stampName, ClaimBundle bundle) {
        StringBuilder sb = new StringBuilder();
        String kind = bundle instanceof BundleDolphin ? ((BundleDolphin) bundle).getOrderName() : null;
        sb.append("・").append(nz(kind, nz(bundle.getClassName(), nz(stampName, "オーダー")))).append(": ");
        ClaimItem[] items = bundle.getClaimItem();
        if (items != null) {
            for (int i = 0; i < items.length; i++) {
                if (i > 0) {
                    sb.append("、");
                }
                sb.append(items[i].getName());
                if (items[i].getNumber() != null && !items[i].getNumber().isEmpty()) {
                    sb.append(" ").append(items[i].getNumber()).append(nz(items[i].getUnit(), ""));
                }
            }
        }
        if (bundle.getAdmin() != null && !bundle.getAdmin().isEmpty()) {
            sb.append(" / ").append(bundle.getAdmin());
            if (bundle.getBundleNumber() != null) {
                sb.append(" × ").append(bundle.getBundleNumber());
            }
        }
        return sb.toString();
    }

    /** 経過記録エディタの保存形式（XML）から本文だけを取り出す。 */
    static String freeTextToPlain(String freeText) {
        if (freeText == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        Matcher m = TEXT_ELEMENT.matcher(freeText);
        while (m.find()) {
            sb.append(m.group(1));
        }
        return unescape(sb.toString()).trim();
    }

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&amp;", "&");
    }

    private static Object decode(byte[] bytes) {
        try (XMLDecoder d = new XMLDecoder(new BufferedInputStream(new ByteArrayInputStream(bytes)))) {
            return d.readObject();
        } catch (Exception e) {
            return null;
        }
    }

    private static String nz(String s, String alt) {
        return (s == null || s.isEmpty()) ? alt : s;
    }
}
