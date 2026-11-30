package open.dolphin.impl.pinfo;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.print.PrinterException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.ResourceBundle;
import java.util.concurrent.ExecutionException;
import javax.swing.*;
import javax.swing.event.DocumentListener;
import open.dolphin.client.AbstractChartDocument;
import open.dolphin.client.AutoKanjiListener;
import open.dolphin.client.BundleTransferHandler;
import open.dolphin.client.ClientContext;
import open.dolphin.client.CutCopyPasteAdapter;
import open.dolphin.client.GUIConst;
import open.dolphin.delegater.DocumentDelegater;
import open.dolphin.infomodel.PatientFreeDocumentModel;

/**
 * サマリー対応
 *
 * @author S.Oh@Life Sciences Computing Corporation.
 */
public class FreeDocument extends AbstractChartDocument {
    
    // Title
//    private static final String TITLE = "サマリー";
    
    private boolean dirty;

    private JPanel freeDocPanel;
    
    private JTextArea freeDocArea;

    private PatientFreeDocumentModel model;

    private JButton aiSummaryButton;

    private JLabel aiStatusLabel;
    
    /** 
     * Creates new FreeDocument 
     */
    public FreeDocument() {
        String title = ClientContext.getMyBundle(FreeDocument.class).getString("title.document");
        setTitle(title);
    }
    
    private void initialize() {
        
        freeDocArea = new JTextArea();
        freeDocArea.putClientProperty("karteCompositor", this);
        freeDocArea.setLineWrap(true);
        freeDocArea.setMargin(new java.awt.Insets(3, 3, 2, 2));
        freeDocArea.addFocusListener(AutoKanjiListener.getInstance());
        //freeDocArea.setEnabled(!getContext().isReadOnly());
        freeDocArea.setEditable(!getContext().isReadOnly());
        freeDocPanel = new JPanel(new BorderLayout());
        final JScrollPane scroller = new JScrollPane(freeDocArea);
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                if(scroller != null) {
                    scroller.getVerticalScrollBar().setValue(0);
                }
                freeDocArea.setCaretPosition(0);
            }
        });
        freeDocArea.setTransferHandler(new TransferHandler() {
            @Override
            public boolean importData(TransferHandler.TransferSupport support) {
                return false;
            }
        });
        freeDocPanel.add(scroller, BorderLayout.CENTER);
        freeDocPanel.add(createAIToolbar(), BorderLayout.NORTH);

        Dimension size = freeDocPanel.getPreferredSize();
        int h = size.height;
        int w = 268;
        size = new Dimension(w, h);
        freeDocPanel.setMinimumSize(size);
        freeDocPanel.setMaximumSize(size);
        
        setUI(freeDocPanel);
        
        DocumentDelegater ddl = new DocumentDelegater();
        try {
            model = ddl.getPatientFreeDocument(getContext().getPatient().getPatientId());
        } catch (Exception ex) {
        } catch (Throwable ex) {
        }
        if(model == null) {
            model = new PatientFreeDocumentModel();
        }
        freeDocArea.setText(model.getComment());
        
        freeDocArea.getDocument().addDocumentListener(new DocumentListener() {
            
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                dirtySet();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                dirtySet();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
            }
        });

        // TransferHandlerを設定する
        freeDocArea.setTransferHandler(new BundleTransferHandler(getContext().getChartMediator(), freeDocArea));

        if(!getContext().isReadOnly()) {
            freeDocArea.addMouseListener(CutCopyPasteAdapter.getInstance());
        }
        
        enter();
    }
    
    private JPanel createAIToolbar() {
        ResourceBundle bundle = ClientContext.getMyBundle(FreeDocument.class);
        aiSummaryButton = new JButton(bundle.getString("ai.button"));
        aiSummaryButton.setToolTipText(bundle.getString("ai.tooltip"));
        aiSummaryButton.setEnabled(!getContext().isReadOnly());
        aiSummaryButton.addActionListener(e -> runAISummary());
        aiStatusLabel = new JLabel();
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        bar.add(aiSummaryButton);
        bar.add(aiStatusLabel);
        return bar;
    }

    /**
     * ローカル LLM でカルテを要約し、サマリーの先頭に日付つきで追記して保存する。
     */
    private void runAISummary() {
        final ResourceBundle bundle = ClientContext.getMyBundle(FreeDocument.class);
        final String pid = getContext().getPatient().getPatientId();
        aiSummaryButton.setEnabled(false);
        aiStatusLabel.setText(bundle.getString("ai.running"));

        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                return new DocumentDelegater().getAISummary(pid);
            }

            @Override
            protected void done() {
                aiSummaryButton.setEnabled(!getContext().isReadOnly());
                aiStatusLabel.setText("");
                String summary;
                try {
                    summary = get();
                } catch (InterruptedException | ExecutionException ex) {
                    String msg = String.valueOf(ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage());
                    String key = msg.contains("404") ? "ai.error.notfound"
                               : msg.contains("502") ? "ai.error.llm" : "ai.error.other";
                    JOptionPane.showMessageDialog(getUI(), bundle.getString(key) + "\n(" + msg + ")",
                            bundle.getString("ai.button"), JOptionPane.ERROR_MESSAGE);
                    return;
                }
                if (summary == null || summary.trim().isEmpty()) {
                    JOptionPane.showMessageDialog(getUI(), bundle.getString("ai.error.empty"),
                            bundle.getString("ai.button"), JOptionPane.WARNING_MESSAGE);
                    return;
                }
                String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date());
                StringBuilder sb = new StringBuilder();
                sb.append("\u3010").append(bundle.getString("ai.header")).append(" ").append(stamp).append("\u3011\n");
                sb.append(summary.trim()).append("\n");
                sb.append(bundle.getString("ai.footer")).append("\n\n");
                freeDocArea.insert(sb.toString(), 0);
                freeDocArea.setCaretPosition(0);
                dirtySet();
                save();
            }
        }.execute();
    }

    private void dirtySet() {
        dirty = true;
    }
    
    @Override
    public void start() {
        initialize();
    }
    
    @Override
    public void stop() {
        save();
    }
    
    @Override
    public void enter() {
        super.enter();
        getContext().enabledAction(GUIConst.ACTION_NEW_KARTE, false);           // 新規カルテ
        getContext().enabledAction(GUIConst.ACTION_NEW_DOCUMENT, false);        // 新規文書
        getContext().enabledAction(GUIConst.ACTION_MODIFY_KARTE, false);        // 修正
        getContext().enabledAction(GUIConst.ACTION_DELETE, false);              // 削除
        getContext().enabledAction(GUIConst.ACTION_PRINT, false);               // 印刷   
        getContext().enabledAction(GUIConst.ACTION_ASCENDING, false);           // 昇順
        getContext().enabledAction(GUIConst.ACTION_DESCENDING, false);          // 降順
        getContext().enabledAction(GUIConst.ACTION_SHOW_MODIFIED, false);       // 修正履歴表示
        getContext().enabledAction(GUIConst.ACTION_SEND_CLAIM, false);          // CLAIM送信
        getContext().enabledAction(GUIConst.ACTION_CREATE_PRISCRIPTION, false); // 処方箋印刷
        getContext().enabledAction(GUIConst.ACTION_CHECK_INTERACTION, false);   // 併用禁忌チェック
    }
    
    @Override
    public boolean isDirty() {
//        if (stateMgr != null) {
//            return stateMgr.isDirtyState();
//        } else {
//            return super.isDirty();
//        }
        return false;
    }
    
    /**
     * 患者情報を更新する。
     */
    @Override
    public void save() {
        
        if (!dirty || getContext().isReadOnly()) {
            return;
        }

        if (model == null) {
            model =  new PatientFreeDocumentModel();
        }
        Date confirmed = new Date();
        model.setFacilityPatId(getContext().getPatient().getPatientId());
        model.setConfirmed(confirmed);
        model.setComment(freeDocArea.getText());

        final DocumentDelegater ddl = new DocumentDelegater();
        final PatientFreeDocumentModel saveModel = model;
        dirty = false;

        Runnable r = new Runnable() {

            @Override
            public void run() {
                try {
                    ddl.updatePatientFreeDocument(saveModel);
                    //context = null;
                } catch (Exception e) {
                }
            }
        };

        Thread t = new Thread(r);
        t.setPriority(Thread.NORM_PRIORITY);
        t.start();
    }
    
    @Override
    public void print() {
        if(freeDocArea != null && freeDocArea.getText().length() > 0) {
            try {
                freeDocArea.print();
            } catch (PrinterException ex) {
            }
        }
    }
}