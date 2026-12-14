package src;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import ec.satoolkit.algorithm.implementation.TramoSeatsProcessingFactory;
import ec.satoolkit.tramoseats.TramoSeatsSpecification;
import ec.tstoolkit.algorithm.CompositeResults;
import ec.tstoolkit.algorithm.ProcessingContext;
import ec.tstoolkit.jdr.sa.TramoSeatsResults;
import ec.tstoolkit.jdr.ws.MultiProcessing;
import ec.tstoolkit.jdr.ws.SaItem;
import ec.tstoolkit.jdr.ws.Workspace;
import ec.tstoolkit.timeseries.simplets.TsData;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.prefs.Preferences;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.UIManager;
import javax.swing.filechooser.FileNameExtensionFilter;

/**
 * Applicazione da usare al posto di R (a migrazione da TS+ ultimata), con due schede:
 *
 *  - "Workspace -> JSON": estrae le specifiche JSON da un workspace di JDemetra+, come
 *    JD_JSON_from_materialized_workspace (JSON ridotto) + from_reduced_to_full_JD_JSON_file
 *    (JSON completo) in R. Il lavoro lo fa WorkspaceToJson.
 *  - "JSON -> Workspace": destagiona le serie con le specifiche JSON (completo o ridotto), i dati
 *    grezzi e i regressori, e salva il workspace e i report diagnostici, come
 *    JD_JSON_file_processor in R. E' la stessa elaborazione di AppGui, senza la verifica.
 *  - "Execute and compare": esegue un modello NEW e/o un modello OLD, ciascuno da workspace oppure
 *    da JSON + dati grezzi + regressori; scrive i report diagnostici nelle sottocartelle new e old e
 *    i grafici delle serie destagionalizzate in comparisons.pdf (new in blu, old in rosso, come
 *    compare_sa_ts in R), oppure in sa_new.pdf / sa_old.pdf se il modello e' uno solo.
 *
 * Output della scheda "JSON -> Workspace" (nella cartella di output):
 *   workspace_java/workspace.xml                            workspace generato
 *   processing_problems.out, processing_model_details.out   report diagnostici (se richiesti)
 *
 * Avvio: doppio clic sul JAR, oppure  java -jar JD_JSON_workspace_json.jar
 *
 * @author alessandro.piovani@istat.it
 */
public class AppWorkspaceJson extends JFrame {

    private static final Color HINT = new Color(130, 130, 130);
    private static final Color OK = new Color(0, 128, 0);
    // nodo separato da AppGui: le due app ricordano percorsi diversi
    private final Preferences prefs = Preferences.userRoot().node("JD_JSON_processor/AppWorkspaceJson");

    // ---- scheda Workspace -> JSON
    private final JTextField wsField      = new JTextField(40);
    private final JTextField wsRegrField  = new JTextField(40);
    private final JTextField jsonOutField = new JTextField(40);
    private final JTextField redName      = new JTextField(WorkspaceToJson.DEFAULT_REDUCED_FILE, 22);
    private final JTextField fullName     = new JTextField(WorkspaceToJson.DEFAULT_FULL_FILE, 22);
    private final JCheckBox  redBox       = new JCheckBox("JSON ridotto", true);
    private final JCheckBox  fullBox      = new JCheckBox("JSON completo", true);
    private final JButton    toJsonButton = new JButton("Estrai JSON");
    private final JButton    openJsonDir  = new JButton("Apri cartella di output");
    private final JLabel     jsonStatus   = new JLabel(" ");

    // ---- scheda JSON -> Workspace
    private final JTextField rawField     = new JTextField(40);
    private final JTextField regrField    = new JTextField(40);
    private final JTextField specField    = new JTextField(40);
    private final JTextField wsOutField   = new JTextField(40);
    private final JCheckBox  diagBox      = new JCheckBox("Report diagnostici (come in R)", true);
    private final JButton    toWsButton   = new JButton("Crea workspace");
    private final JButton    openDiag     = new JButton("Apri report diagnostici");
    private final JButton    openWsDir    = new JButton("Apri cartella di output");
    private final JLabel     wsStatus     = new JLabel(" ");

    // ---- scheda Execute and compare
    private final ModelPanel newModel = new ModelPanel("new", "Modello NEW");
    private final ModelPanel oldModel = new ModelPanel("old", "Modello OLD");
    private final JTextField cmpOutField  = new JTextField(40);
    private final JButton    cmpButton    = new JButton("Esegui");
    private final JButton    openPdf      = new JButton("Apri PDF");
    private final JButton    openCmpDir   = new JButton("Apri cartella di output");
    private final JLabel     cmpStatus    = new JLabel(" ");
    private String lastPdf;

    private final JTextArea console = new JTextArea(16, 100);
    private String lastDiag;

    public AppWorkspaceJson() {
        super("JDemetra+ - specifiche JSON e workspace");
        setDefaultCloseOperation(EXIT_ON_CLOSE);

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Workspace \u2192 JSON", buildToJsonTab());
        tabs.addTab("JSON \u2192 Workspace", buildToWsTab());
        tabs.addTab("Execute and compare", buildCompareTab());

        console.setEditable(false);
        console.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane scroll = new JScrollPane(console);
        scroll.setBorder(BorderFactory.createTitledBorder("Console"));
        JButton clear = new JButton("Pulisci console");
        clear.addActionListener(e -> console.setText(""));
        JPanel consolePanel = new JPanel(new BorderLayout());
        consolePanel.add(scroll, BorderLayout.CENTER);
        JPanel clearRow = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        clearRow.add(clear);
        consolePanel.add(clearRow, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tabs, consolePanel);
        split.setResizeWeight(0);
        getContentPane().add(split, BorderLayout.CENTER);

        loadPrefs();
        tabs.setSelectedIndex(Math.max(0, Math.min(tabs.getTabCount() - 1, prefs.getInt("tab", 0))));
        tabs.addChangeListener(e -> prefs.putInt("tab", tabs.getSelectedIndex()));
        redirectConsole();
        pack();
        setMinimumSize(new Dimension(900, 600));
        setLocationRelativeTo(null);
    }

    // ------------------------------------------------------------------ schede

    private JPanel buildToJsonTab() {
        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        int row = 0;
        row = addFileRow(form, row, "Workspace:", wsField, "(file .xml del workspace)", fileButton(wsField, false, "xml"));
        row = addFileRow(form, row, "Cartella regressori:", wsRegrField, "(facoltativa: controlla solo che i file esistano)", fileButton(wsRegrField, true, null));
        row = addFileRow(form, row, "Cartella di output:", jsonOutField, "(dove salvare i JSON)", fileButton(jsonOutField, true, null));

        JPanel names = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        redBox.addActionListener(e -> redName.setEnabled(redBox.isSelected()));
        fullBox.addActionListener(e -> fullName.setEnabled(fullBox.isSelected()));
        names.add(redBox);
        names.add(redName);
        names.add(fullBox);
        names.add(fullName);
        addRow(form, row++, new JLabel("File da produrre:"), names, null, null);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        toJsonButton.addActionListener(e -> runToJson());
        openJsonDir.setEnabled(false);
        openJsonDir.addActionListener(e -> openFile(jsonOutField.getText().trim()));
        jsonStatus.setFont(jsonStatus.getFont().deriveFont(Font.BOLD));
        buttons.add(toJsonButton);
        buttons.add(openJsonDir);
        buttons.add(jsonStatus);
        addRow(form, row++, new JLabel(""), buttons, null, null);
        return wrap(form);
    }

    private JPanel buildToWsTab() {
        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        int row = 0;
        row = addFileRow(form, row, "Dati grezzi:", rawField, "(es. grezzi.csv)", fileButton(rawField, false, "csv"));
        row = addFileRow(form, row, "Cartella regressori:", regrField, "(es. cartella regr)", fileButton(regrField, true, null));
        row = addFileRow(form, row, "Specifiche JSON:", specField, "(completo o ridotto, es. specifications_new.txt)", fileButton(specField, false, null));

        JPanel diagRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        JLabel diagHint = new JLabel("   (processing_problems.out, processing_model_details.out)");
        diagHint.setForeground(HINT);
        diagRow.add(diagBox);
        diagRow.add(diagHint);
        addRow(form, row++, new JLabel(""), diagRow, null, null);
        row = addFileRow(form, row, "Cartella di output:", wsOutField, "(workspace e report)", fileButton(wsOutField, true, null));

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        toWsButton.addActionListener(e -> runToWs());
        openDiag.setEnabled(false);
        openDiag.addActionListener(e -> openFile(lastDiag));
        openWsDir.setEnabled(false);
        openWsDir.addActionListener(e -> openFile(wsOutField.getText().trim()));
        wsStatus.setFont(wsStatus.getFont().deriveFont(Font.BOLD));
        buttons.add(toWsButton);
        buttons.add(openDiag);
        buttons.add(openWsDir);
        buttons.add(wsStatus);
        addRow(form, row++, new JLabel(""), buttons, null, null);
        return wrap(form);
    }

    private JPanel buildCompareTab() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.weightx = 1;
        g.insets = new Insets(2, 0, 2, 0);
        g.gridy = 0;
        p.add(newModel.panel, g);
        g.gridy = 1;
        p.add(oldModel.panel, g);

        JPanel form = new JPanel(new GridBagLayout());
        int row = 0;
        row = addFileRow(form, row, "Cartella di output:", cmpOutField,
                "(sottocartelle new e old con i report; comparisons.pdf, sa_new.pdf o sa_old.pdf)", fileButton(cmpOutField, true, null));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        cmpButton.addActionListener(e -> runCompare());
        openPdf.setEnabled(false);
        openPdf.addActionListener(e -> openFile(lastPdf));
        openCmpDir.setEnabled(false);
        openCmpDir.addActionListener(e -> openFile(cmpOutField.getText().trim()));
        cmpStatus.setFont(cmpStatus.getFont().deriveFont(Font.BOLD));
        buttons.add(cmpButton);
        buttons.add(openPdf);
        buttons.add(openCmpDir);
        buttons.add(cmpStatus);
        addRow(form, row++, new JLabel(""), buttons, null, null);
        g.gridy = 2;
        p.add(form, g);
        return wrap(p);
    }

    /** Riquadro di un modello (new o old): da workspace oppure da JSON + dati grezzi + regressori. */
    private final class ModelPanel {
        final String key;
        final JPanel panel = new JPanel(new GridBagLayout());
        final JCheckBox use;
        final JRadioButton fromWs = new JRadioButton("da workspace", true);
        final JRadioButton fromJson = new JRadioButton("da JSON + dati grezzi + regressori");
        final JTextField ws = new JTextField(40);
        final JTextField spec = new JTextField(40);
        final JTextField raw = new JTextField(40);
        final JTextField regr = new JTextField(40);
        final JButton wsBtn, specBtn, rawBtn, regrBtn;

        ModelPanel(String key, String title) {
            this.key = key;
            panel.setBorder(BorderFactory.createTitledBorder(title));
            use = new JCheckBox("Usa questo modello", true);
            ButtonGroup bg = new ButtonGroup();
            bg.add(fromWs);
            bg.add(fromJson);
            JPanel head = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
            head.add(use);
            head.add(fromWs);
            head.add(fromJson);
            int row = 0;
            addRow(panel, row++, new JLabel(""), head, null, null);
            wsBtn = fileButton(ws, false, "xml");
            specBtn = fileButton(spec, false, null);
            rawBtn = fileButton(raw, false, "csv");
            regrBtn = fileButton(regr, true, null);
            row = addFileRow(panel, row, "Workspace:", ws, "(file .xml del workspace)", wsBtn);
            row = addFileRow(panel, row, "Specifiche JSON:", spec, "(completo o ridotto)", specBtn);
            row = addFileRow(panel, row, "Dati grezzi:", raw, "(es. grezzi.csv)", rawBtn);
            row = addFileRow(panel, row, "Cartella regressori:", regr, "(es. cartella regr)", regrBtn);
            use.addActionListener(e -> update());
            fromWs.addActionListener(e -> update());
            fromJson.addActionListener(e -> update());
        }

        void update() {
            boolean on = use.isSelected();
            boolean w = on && fromWs.isSelected();
            boolean j = on && fromJson.isSelected();
            fromWs.setEnabled(on);
            fromJson.setEnabled(on);
            ws.setEnabled(w);
            wsBtn.setEnabled(w);
            for (JTextField f : new JTextField[]{spec, raw, regr}) f.setEnabled(j);
            for (JButton b : new JButton[]{specBtn, rawBtn, regrBtn}) b.setEnabled(j);
        }

        /** Dati del modello per l'elaborazione (null se il modello non e' usato). */
        ModelInput read() {
            if (!use.isSelected()) {
                return null;
            }
            String name = "new".equals(key) ? "Modello NEW" : "Modello OLD";
            ModelInput in = new ModelInput();
            in.key = key;
            in.fromWorkspace = fromWs.isSelected();
            if (in.fromWorkspace) {
                in.workspace = requireFile(ws, name + " - Workspace", false);
            } else {
                in.spec = requireFile(spec, name + " - Specifiche JSON", false);
                in.raw = requireFile(raw, name + " - Dati grezzi", false);
                in.regr = requireFile(regr, name + " - Cartella regressori", true);
            }
            return in;
        }

        void load() {
            use.setSelected(prefs.getBoolean(key + ".use", true));
            fromJson.setSelected(prefs.getBoolean(key + ".json", false));
            fromWs.setSelected(!fromJson.isSelected());
            ws.setText(prefs.get(key + ".ws", ""));
            spec.setText(prefs.get(key + ".spec", ""));
            raw.setText(prefs.get(key + ".raw", ""));
            regr.setText(prefs.get(key + ".regr", ""));
            update();
        }

        void save() {
            prefs.putBoolean(key + ".use", use.isSelected());
            prefs.putBoolean(key + ".json", fromJson.isSelected());
            prefs.put(key + ".ws", ws.getText().trim());
            prefs.put(key + ".spec", spec.getText().trim());
            prefs.put(key + ".raw", raw.getText().trim());
            prefs.put(key + ".regr", regr.getText().trim());
        }
    }

    /** Tiene il modulo in alto nella scheda. */
    private static JPanel wrap(JPanel form) {
        JPanel p = new JPanel(new BorderLayout());
        p.add(form, BorderLayout.NORTH);
        return p;
    }

    // ------------------------------------------------------------------ layout (come AppGui)

    private int addFileRow(JPanel p, int row, String label, JTextField field, String hint, JButton browse) {
        JLabel h = new JLabel(hint);
        h.setForeground(HINT);
        addRow(p, row, new JLabel(label), field, browse, h);
        return row + 1;
    }

    private void addRow(JPanel p, int row, JLabel label, java.awt.Component main, JButton browse, JLabel hint) {
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(3, 3, 3, 3);
        g.gridy = row;
        g.gridx = 0;
        g.anchor = GridBagConstraints.LINE_END;
        p.add(label, g);
        g.gridx = 1;
        g.anchor = GridBagConstraints.LINE_START;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.weightx = 1;
        p.add(main, g);
        g.weightx = 0;
        g.fill = GridBagConstraints.NONE;
        if (browse != null) {
            g.gridx = 2;
            p.add(browse, g);
        }
        if (hint != null) {
            g.gridx = 3;
            p.add(hint, g);
        }
    }

    private JButton fileButton(JTextField field, boolean dir, String ext) {
        JButton b = new JButton("Sfoglia...");
        b.addActionListener(e -> choose(field, dir, ext));
        return b;
    }

    private void choose(JTextField field, boolean dir, String ext) {
        JFileChooser fc = new JFileChooser();
        String current = field.getText().trim();
        if (!current.isEmpty()) {
            File f = new File(current);
            fc.setCurrentDirectory(f.isDirectory() ? f : f.getParentFile());
        }
        if (dir) {
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        } else if (ext != null) {
            fc.setFileFilter(new FileNameExtensionFilter("*." + ext, ext));
        }
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            field.setText(fc.getSelectedFile().getPath());
        }
    }

    // ------------------------------------------------------------------ Workspace -> JSON

    private void runToJson() {
        final String ws, regr, outDir;
        try {
            ws = requireFile(wsField, "Workspace", false);
            regr = wsRegrField.getText().trim().isEmpty() ? null : requireFile(wsRegrField, "Cartella regressori", true);
            outDir = requireFile(jsonOutField, "Cartella di output", true);
            if (!redBox.isSelected() && !fullBox.isSelected()) {
                throw new IllegalArgumentException("Scegliere almeno un JSON da produrre");
            }
            if (redBox.isSelected() && redName.getText().trim().isEmpty()
                    || fullBox.isSelected() && fullName.getText().trim().isEmpty()) {
                throw new IllegalArgumentException("Indicare il nome del file JSON");
            }
        } catch (IllegalArgumentException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Dati mancanti o non validi", JOptionPane.WARNING_MESSAGE);
            return;
        }
        savePrefs();
        final boolean red = redBox.isSelected(), full = fullBox.isSelected();
        final String redFile = redName.getText().trim(), fullFile = fullName.getText().trim();
        run(toJsonButton, openJsonDir, jsonStatus, () -> {
            System.out.println("Lettura del workspace: " + ws);
            WorkspaceToJson.Result r = new WorkspaceToJson(regr).extract(ws);
            for (String w : r.warnings) {
                System.out.println("ATTENZIONE: " + w);
            }
            System.out.println(r.seriesNames.size() + " serie: " + String.join(", ", r.seriesNames));
            if (red) {
                File f = new File(outDir, redFile);
                WorkspaceToJson.writeFile(r.reduced, f.getPath());
                System.out.println("JSON RIDOTTO SALVATO: " + f);
            }
            if (full) {
                File f = new File(outDir, fullFile);
                WorkspaceToJson.writeFile(r.full, f.getPath());
                System.out.println("JSON COMPLETO SALVATO: " + f);
            }
            System.out.println("_______________________________________________________________");
            return r.warnings.isEmpty() ? "JSON PRODOTTI" : "JSON PRODOTTI (con avvisi, vedi console)";
        });
    }

    // ------------------------------------------------------------------ JSON -> Workspace

    private void runToWs() {
        final String raw, regr, spec, outDir;
        try {
            raw = requireFile(rawField, "Dati grezzi", false);
            regr = requireFile(regrField, "Cartella regressori", true);
            spec = requireFile(specField, "Specifiche JSON", false);
            outDir = requireFile(wsOutField, "Cartella di output", true);
        } catch (IllegalArgumentException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Dati mancanti o non validi", JOptionPane.WARNING_MESSAGE);
            return;
        }
        savePrefs();
        final boolean diag = diagBox.isSelected();
        openDiag.setEnabled(false);
        lastDiag = null;
        run(toWsButton, openWsDir, wsStatus, () -> {
            String problems = createWorkspace(raw, regr, spec, outDir, diag);
            if (problems != null) {
                lastDiag = problems;
                SwingUtilities.invokeLater(() -> openDiag.setEnabled(true));
            }
            return "WORKSPACE CREATO";
        });
    }

    /**
     * Destagionalizzazione delle serie del JSON e salvataggio del workspace (stessa elaborazione di
     * AppGui senza la verifica). Restituisce il percorso di processing_problems.out, oppure null se
     * i report diagnostici non sono richiesti.
     */
    static String createWorkspace(String rawDataFile, String regressorsDir, String specFile,
            String outputDir, boolean diagnosticReports) throws Exception {
        ProcessingContext context = new ProcessingContext();
        Workspace ws = new Workspace(context);
        MultiProcessing mp = ws.newMultiProcessing("All");

        DiagnosticReports reports = new DiagnosticReports(diagnosticReports, false);
        if (diagnosticReports) {
            reports.setOutputDir(outputDir);
        }
        List<String> names = processJson(rawDataFile, regressorsDir, specFile, context, (seriesName, data, spec, rslt) -> {
            reports.add(seriesName, rslt);
            mp.add(seriesName, data, spec);
        });
        int nSeries = names.size();

        File out = new File(outputDir);
        File wsDir = new File(out, "workspace_java");
        if (!wsDir.isDirectory() && !wsDir.mkdirs()) {
            throw new IOException("Impossibile creare la cartella di output: " + wsDir);
        }
        File wsFile = new File(wsDir, "workspace.xml");
        if (!ws.save(wsFile.getPath())) {
            throw new IOException("Salvataggio del workspace non riuscito: " + wsFile);
        }
        System.out.println(nSeries + " serie. WS SAVED: " + wsFile);

        String problems = null;
        if (diagnosticReports) {
            reports.produce();
            problems = new File(out, reports.getProblemsFileName()).getPath();
            System.out.println("REPORT DIAGNOSTICI SALVATI: " + problems
                    + ", " + new File(out, reports.getDetailsFileName()));
        }
        System.out.println("_______________________________________________________________");
        return problems;
    }

    // ------------------------------------------------------------------ Execute and compare

    private void runCompare() {
        final ModelInput nIn, oIn;
        final String outDir;
        try {
            nIn = newModel.read();
            oIn = oldModel.read();
            if (nIn == null && oIn == null) {
                throw new IllegalArgumentException("Scegliere almeno un modello (NEW o OLD)");
            }
            outDir = requireFile(cmpOutField, "Cartella di output", true);
        } catch (IllegalArgumentException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Dati mancanti o non validi", JOptionPane.WARNING_MESSAGE);
            return;
        }
        savePrefs();
        openPdf.setEnabled(false);
        lastPdf = null;
        run(cmpButton, openCmpDir, cmpStatus, () -> {
            File pdf = executeAndCompare(nIn, oIn, new File(outDir));
            lastPdf = pdf.getPath();
            SwingUtilities.invokeLater(() -> openPdf.setEnabled(true));
            return nIn != null && oIn != null ? "CONFRONTO COMPLETATO" : "ELABORAZIONE COMPLETATA";
        });
    }

    /** Un modello da eseguire: da workspace oppure da JSON + dati grezzi + regressori. */
    static final class ModelInput {
        String key;             // "new" oppure "old": nome della sottocartella e del PDF
        boolean fromWorkspace;
        String workspace;
        String spec, raw, regr;
    }

    /**
     * Esegue i modelli indicati (uno o entrambi). Per ciascuno scrive i report diagnostici nella
     * sottocartella new / old. Poi i grafici delle serie destagionalizzate: comparisons.pdf se ci sono
     * entrambi i modelli (new in blu, old in rosso, come compare_sa_ts in R), altrimenti sa_new.pdf o
     * sa_old.pdf. Restituisce il file PDF.
     */
    static File executeAndCompare(ModelInput newIn, ModelInput oldIn, File outDir) throws Exception {
        Map<String, TsData> newSa = newIn == null ? null : executeModel(newIn, new File(outDir, "new"));
        Map<String, TsData> oldSa = oldIn == null ? null : executeModel(oldIn, new File(outDir, "old"));

        String pdfName = newSa != null && oldSa != null ? "comparisons.pdf" : newSa != null ? "sa_new.pdf" : "sa_old.pdf";
        File pdf = new File(outDir, pdfName);
        SaPlotsPdf.write(pdf, newSa, oldSa);
        if (newSa != null && oldSa != null) {
            int common = 0;
            for (String s : newSa.keySet()) if (oldSa.containsKey(s)) common++;
            System.out.println("Serie: " + newSa.size() + " nel modello NEW, " + oldSa.size() + " nel modello OLD, "
                    + common + " in entrambi");
            if (common < newSa.size() || common < oldSa.size()) {
                System.out.println("ATTENZIONE: alcune serie sono in un solo modello: nel PDF hanno una sola linea");
            }
        }
        System.out.println("GRAFICI SALVATI: " + pdf);
        System.out.println("_______________________________________________________________");
        return pdf;
    }

    /** Esegue un modello e scrive i suoi report diagnostici in dir; restituisce le serie destagionalizzate. */
    static Map<String, TsData> executeModel(ModelInput in, File dir) throws Exception {
        String label = "Modello " + in.key.toUpperCase(Locale.ROOT);
        System.out.println("=== " + label + (in.fromWorkspace ? " da workspace: " + in.workspace : " da JSON: " + in.spec));
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Impossibile creare la cartella di output: " + dir);
        }
        DiagnosticReports reports = new DiagnosticReports(true, false);
        reports.setOutputDir(dir.getPath());
        Map<String, TsData> sa = new LinkedHashMap<>();

        if (in.fromWorkspace) {
            // come compare_sa_ts in R: si calcola il workspace e si leggono i risultati (prima elaborazione)
            Workspace ws = Workspace.open(in.workspace);
            if (ws == null || ws.getMultiProcessingCount() == 0) {
                throw new IOException(label + ": workspace vuoto o non leggibile: " + in.workspace);
            }
            if (ws.getMultiProcessingCount() > 1) {
                System.out.println("ATTENZIONE: il workspace contiene " + ws.getMultiProcessingCount()
                        + " elaborazioni (SAProcessing): come in R viene letta solo la prima");
            }
            ws.computeAll();
            MultiProcessing mp = ws.getMultiProcessing(0);
            for (int k = 0; k < mp.size(); k++) {
                SaItem item = mp.get(k);
                String name = item.getSaDefinition().getTs() == null ? "" : item.getSaDefinition().getTs().getName();
                name = name == null ? "" : name.replaceFirst("(?s)^.*\n", "");
                Object r = item.getResults();
                if (!(r instanceof TramoSeatsResults)) {
                    System.out.println("ATTENZIONE: serie " + name + " senza risultati TRAMO-SEATS, ignorata");
                    continue;
                }
                if (sa.containsKey(name)) {
                    System.out.println("ATTENZIONE: serie " + name + " presente piu' volte, uso la prima");
                    continue;
                }
                TramoSeatsResults tr = (TramoSeatsResults) r;
                TsData s = tr.getData("sa", TsData.class);
                if (s == null) {
                    System.out.println("ATTENZIONE: serie " + name + " senza serie destagionalizzata, ignorata");
                    continue;
                }
                System.out.println("Series Name: " + name);
                reports.add(name, tr);
                sa.put(name, s);
            }
        } else {
            processJson(in.raw, in.regr, in.spec, new ProcessingContext(), (seriesName, data, spec, rslt) -> {
                TsData s = rslt == null ? null : rslt.getData("sa", TsData.class);
                if (s == null) {
                    System.out.println("ATTENZIONE: serie " + seriesName + " senza serie destagionalizzata, ignorata");
                    return;
                }
                if (sa.containsKey(seriesName)) {
                    System.out.println("ATTENZIONE: serie " + seriesName + " presente piu' volte, uso la prima");
                    return;
                }
                reports.add(seriesName, rslt);
                sa.put(seriesName, s);
            });
        }
        reports.produce();
        System.out.println(label + ": " + sa.size() + " serie. REPORT DIAGNOSTICI SALVATI: "
                + new File(dir, reports.getProblemsFileName()) + ", " + new File(dir, reports.getDetailsFileName()));
        return sa;
    }

    /** Cosa fare con ogni serie elaborata da processJson. */
    interface SeriesSink {
        void accept(String seriesName, TsData data, TramoSeatsSpecification spec, CompositeResults rslt) throws Exception;
    }

    /**
     * Destagiona le serie del JSON (completo o ridotto) con i dati grezzi e i regressori, come AppGui.
     * Per ogni serie chiama sink con i dati usati, la specifica e i risultati. Restituisce i nomi delle serie.
     */
    static List<String> processJson(String rawDataFile, String regressorsDir, String specFile,
            ProcessingContext context, SeriesSink sink) throws Exception {
        System.out.println("Lettura dati grezzi: " + rawDataFile);
        DataReaderCSV_IstatFormat reader = new DataReaderCSV_IstatFormat();
        Map<String, TsData> tsDataMap = reader.readData(rawDataFile);

        System.out.println("Lettura specifiche: " + specFile);
        List<Map<String, Object>> jsonData = JsonReader.readJsonFile(specFile);

        ObjectMapper mapper = new ObjectMapper();
        mapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        mapper.enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY);
        mapper.enable(DeserializationFeature.ACCEPT_EMPTY_STRING_AS_NULL_OBJECT);

        List<String> names = new ArrayList<>();
        for (Map<String, Object> data : jsonData) {
            String seriesName = data.get("series_name").toString();
            System.out.println("Series Name: " + seriesName);

            TsData raw = tsDataMap.get(seriesName);
            if (raw == null) {
                throw new IllegalArgumentException("Serie " + seriesName
                        + ": presente nelle specifiche JSON ma non nei dati grezzi (" + rawDataFile + ")");
            }

            DestSpecificationsModel model = mapper.readValue(mapper.writeValueAsString(data), DestSpecificationsModel.class);
            if (model.getFrequency() > 0 && raw.getFrequency().intValue() != model.getFrequency()) {
                throw new IllegalArgumentException("Serie " + seriesName + ": i dati grezzi sono stati letti con frequenza "
                        + raw.getFrequency().intValue() + ", ma il modello JSON ha frequency " + model.getFrequency()
                        + " (controllare le date del file dei dati grezzi)");
            }
            TSmodelSetup tsModelSetup = new TSmodelSetup(model, context, regressorsDir + File.separator, raw);
            TramoSeatsSpecification spec = tsModelSetup.getTsSpec();

            CompositeResults rslt = TramoSeatsProcessingFactory.process(tsModelSetup.getTsData(), spec, context);
            if (rslt == null || rslt.getData("sa", TsData.class) == null) {
                throw new IllegalStateException(failureMessage(seriesName, tsModelSetup.getTsData(), spec, rslt));
            }
            sink.accept(seriesName, tsModelSetup.getTsData(), spec, rslt);
            names.add(seriesName);
        }
        return names;
    }

    /**
     * Messaggio per una serie che JD+ non riesce a elaborare: messaggi di JD+ e controllo dei dati
     * (con la trasformazione logaritmica i valori devono essere tutti positivi: uno 0, un valore
     * negativo o un codice di dato mancante come -99999 fanno fallire il preprocessing).
     */
    static String failureMessage(String seriesName, TsData data, TramoSeatsSpecification spec, CompositeResults rslt) {
        StringBuilder sb = new StringBuilder("Serie " + seriesName + ": elaborazione JD+ non riuscita");
        if (rslt != null && rslt.getProcessingInformation() != null && !rslt.getProcessingInformation().isEmpty()) {
            sb.append(" ").append(rslt.getProcessingInformation());
        }
        List<String> nonPositive = new ArrayList<>();
        int nNaN = 0;
        for (int k = 0; k < data.getLength(); k++) {
            double v = data.get(k);
            if (Double.isNaN(v)) {
                nNaN++;
            } else if (v <= 0) {
                nonPositive.add(data.getDomain().get(k) + " = " + v);
            }
        }
        String fun = String.valueOf(spec.getTramoSpecification().getTransform().getFunction());
        if (!nonPositive.isEmpty() && !"None".equals(fun)) {
            sb.append(". Trasformazione ").append(fun).append(" con ").append(nonPositive.size())
              .append(" valori nulli o negativi nei dati grezzi (es. codici di dato mancante come -99999): ")
              .append(String.join(", ", nonPositive.subList(0, Math.min(10, nonPositive.size()))))
              .append(nonPositive.size() > 10 ? ", ..." : "");
        }
        if (nNaN > 0) {
            sb.append(". Valori mancanti nei dati: ").append(nNaN);
        }
        sb.append(". Dati: ").append(data.getStart()).append(" - ").append(data.getLastPeriod())
          .append(", ").append(data.getLength()).append(" osservazioni");
        return sb.toString();
    }

    // ------------------------------------------------------------------ esecuzione in background

    private void run(JButton button, JButton openDir, JLabel status, Callable<String> task) {
        button.setEnabled(false);
        status.setForeground(Color.DARK_GRAY);
        status.setText("Elaborazione in corso...");
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                return task.call();
            }

            @Override
            protected void done() {
                button.setEnabled(true);
                openDir.setEnabled(true);
                try {
                    String msg = get();
                    status.setForeground(msg.contains("avvisi") ? new Color(200, 100, 0) : OK);
                    status.setText(msg);
                } catch (InterruptedException | ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    StringWriter sw = new StringWriter();
                    cause.printStackTrace(new PrintWriter(sw));
                    System.err.println(sw);
                    status.setForeground(Color.RED);
                    status.setText("ERRORE");
                    String msg = cause.getMessage() != null ? cause.getMessage() : cause.toString();
                    JOptionPane.showMessageDialog(AppWorkspaceJson.this, msg, "Elaborazione interrotta", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private static String requireFile(JTextField f, String name, boolean dir) {
        String s = f.getText().trim();
        if (s.isEmpty()) {
            throw new IllegalArgumentException("Indicare: " + name);
        }
        File file = new File(s);
        if (dir ? !file.isDirectory() : !file.isFile()) {
            throw new IllegalArgumentException(name + ": " + (dir ? "cartella" : "file") + " non trovato\n" + s);
        }
        return s;
    }

    private void openFile(String path) {
        if (path == null || path.isEmpty()) {
            return;
        }
        try {
            Desktop.getDesktop().open(new File(path));
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "Impossibile aprire " + path + "\n" + ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ console

    private void redirectConsole() {
        OutputStream os = new OutputStream() {
            @Override
            public synchronized void write(int b) {
                write(new byte[]{(byte) b}, 0, 1);
            }

            @Override
            public synchronized void write(byte[] b, int off, int len) {
                final String s = new String(b, off, len, StandardCharsets.UTF_8);
                SwingUtilities.invokeLater(() -> {
                    console.append(s);
                    console.setCaretPosition(console.getDocument().getLength());
                });
            }
        };
        PrintStream ps;
        try {
            ps = new PrintStream(os, true, "UTF-8");
        } catch (java.io.UnsupportedEncodingException ex) {
            ps = new PrintStream(os, true);
        }
        System.setOut(ps);
        System.setErr(ps);
    }

    // ------------------------------------------------------------------ preferenze (ultimi percorsi usati)

    private void loadPrefs() {
        String jar = jarDirectory();
        wsField.setText(prefs.get("ws", ""));
        wsRegrField.setText(prefs.get("wsRegr", ""));
        jsonOutField.setText(prefs.get("jsonOut", jar));
        redName.setText(prefs.get("redName", WorkspaceToJson.DEFAULT_REDUCED_FILE));
        fullName.setText(prefs.get("fullName", WorkspaceToJson.DEFAULT_FULL_FILE));
        redBox.setSelected(prefs.getBoolean("red", true));
        fullBox.setSelected(prefs.getBoolean("full", true));
        redName.setEnabled(redBox.isSelected());
        fullName.setEnabled(fullBox.isSelected());
        rawField.setText(prefs.get("raw", ""));
        regrField.setText(prefs.get("regr", ""));
        specField.setText(prefs.get("spec", ""));
        wsOutField.setText(prefs.get("wsOut", jar));
        diagBox.setSelected(prefs.getBoolean("diag", true));
        newModel.load();
        oldModel.load();
        cmpOutField.setText(prefs.get("cmpOut", jar));
    }

    private void savePrefs() {
        prefs.put("ws", wsField.getText().trim());
        prefs.put("wsRegr", wsRegrField.getText().trim());
        prefs.put("jsonOut", jsonOutField.getText().trim());
        prefs.put("redName", redName.getText().trim());
        prefs.put("fullName", fullName.getText().trim());
        prefs.putBoolean("red", redBox.isSelected());
        prefs.putBoolean("full", fullBox.isSelected());
        prefs.put("raw", rawField.getText().trim());
        prefs.put("regr", regrField.getText().trim());
        prefs.put("spec", specField.getText().trim());
        prefs.put("wsOut", wsOutField.getText().trim());
        prefs.putBoolean("diag", diagBox.isSelected());
        newModel.save();
        oldModel.save();
        prefs.put("cmpOut", cmpOutField.getText().trim());
    }

    private static String jarDirectory() {
        try {
            File f = new File(AppWorkspaceJson.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return (f.isFile() ? f.getParentFile() : f).getPath();
        } catch (Exception ex) {
            return System.getProperty("user.dir");
        }
    }

    public static void main(String[] args) {
        try {
            // grafica del sistema operativo (su Windows: pulsanti e campi di Windows), come AppGui
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // look and feel di default
        }
        SwingUtilities.invokeLater(() -> new AppWorkspaceJson().setVisible(true));
    }
}
