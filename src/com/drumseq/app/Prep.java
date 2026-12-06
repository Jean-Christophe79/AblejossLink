package com.drumseq.app;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FileDialog;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.prefs.Preferences;

import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.UIManager;
import javax.swing.table.AbstractTableModel;

/**
 * AblejossLink : prépare une setlist de projets Ableton pour JossLink, sur le Mac.
 * Choix du dossier → vérification de chaque projet → choix des pistes et des instruments → dossier à copier.
 */
public final class Prep {
    private static final Kit KIT = Kit.defaults();
    private static final String[] HOW = {"Optimisé : le moins de séquences, sans changer une note",
            "Simplifié : fusionne aussi les variantes presque identiques",
            "Une partie par clip d'Ableton"};
    private static final int[] HOW_VAL = {AlsImport.EXACT, AlsImport.SIMPLE, AlsImport.PARTS};

    private final Preferences prefs = Preferences.userNodeForPackage(Prep.class);
    /** Note jouée dans Ableton → instrument JossLink (-1 = ignorée, -2 = pas encore vue). Commun à tous les projets. */
    private final int[] map = new int[128];

    private final JFrame frame = new JFrame("AblejossLink");
    private final JLabel dirLbl = new JLabel();
    private final DefaultListModel<PrepProject> listModel = new DefaultListModel<>();
    private final JList<PrepProject> list = new JList<>(listModel);
    private final JLabel title = new JLabel(" ");
    private final JTextArea report = new JTextArea();
    private final JComboBox<String> drumBox = new JComboBox<>();
    private final JComboBox<String> audioBox = new JComboBox<>();
    private final JComboBox<String> howBox = new JComboBox<>(HOW);
    private final NotesModel notes = new NotesModel();
    private final JCheckBox chain = new JCheckBox("Enchaîner les morceaux sans arrêt dans la setlist");
    private final JLabel status = new JLabel(" ");
    private final JButton exportBtn = new JButton("Créer le dossier pour JossLink…");
    private File dir;
    private PrepProject cur;
    private boolean filling;

    public static void main(String[] args) {
        System.setProperty("apple.awt.application.name", "AblejossLink");
        try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); } catch (Exception ignored) { }
        SwingUtilities.invokeLater(() -> new Prep().show(args.length > 0 ? new File(args[0]) : null));
    }

    private void show(File start) {
        loadMap();
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setLayout(new BorderLayout(8, 8));
        frame.getRootPane().setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        // --- haut : dossier de la setlist
        JPanel top = new JPanel(new BorderLayout(8, 0));
        JLabel help = new JLabel("<html>Choisis le dossier de la setlist (un projet Ableton par morceau). "
                + "Piste <b>DRUM</b> = boîte à rythme, piste <b>AUDIO TRACK</b> = son joué en parallèle.</html>");
        top.add(help, BorderLayout.NORTH);
        JPanel dirRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        JButton choose = new JButton("Choisir le dossier…");
        choose.addActionListener(e -> chooseDir());
        JButton reload = new JButton("Relire");
        reload.addActionListener(e -> { if (dir != null) open(dir); });
        dirRow.add(choose);
        dirRow.add(reload);
        dirRow.add(dirLbl);
        top.add(dirRow, BorderLayout.CENTER);
        frame.add(top, BorderLayout.NORTH);

        // --- gauche : les projets
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean foc) {
                PrepProject p = (PrepProject) v;
                int lv = p.level();
                String mark = lv == 0 ? "✓" : lv == 1 ? "⚠" : "✗";
                super.getListCellRendererComponent(l, mark + "  " + p.name, i, sel, foc);
                if (!sel) setForeground(lv == 0 ? new Color(0x2E7D32) : lv == 1 ? new Color(0xB26A00) : new Color(0xC62828));
                setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
                return this;
            }
        });
        list.addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) select(list.getSelectedValue()); });
        JScrollPane left = new JScrollPane(list);
        left.setPreferredSize(new Dimension(300, 400));

        // --- droite : le projet choisi
        JPanel right = new JPanel(new BorderLayout(6, 6));
        title.setFont(title.getFont().deriveFont(Font.BOLD, 16f));
        right.add(title, BorderLayout.NORTH);
        JPanel mid = new JPanel(new BorderLayout(6, 6));
        report.setEditable(false);
        report.setLineWrap(true);
        report.setWrapStyleWord(true);
        report.setRows(7);
        report.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        mid.add(new JScrollPane(report), BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(3, 0, 3, 8);
        g.anchor = GridBagConstraints.WEST;
        g.gridy = 0;
        form.add(new JLabel("Boîte à rythme :"), g);
        g.fill = GridBagConstraints.HORIZONTAL;
        g.weightx = 1;
        form.add(drumBox, g);
        g.gridy = 1;
        g.weightx = 0;
        g.fill = GridBagConstraints.NONE;
        form.add(new JLabel("Piste audio :"), g);
        g.fill = GridBagConstraints.HORIZONTAL;
        g.weightx = 1;
        form.add(audioBox, g);
        g.gridy = 2;
        g.weightx = 0;
        g.fill = GridBagConstraints.NONE;
        form.add(new JLabel("Découpage :"), g);
        g.fill = GridBagConstraints.HORIZONTAL;
        g.weightx = 1;
        form.add(howBox, g);
        drumBox.addActionListener(e -> onChoice());
        audioBox.addActionListener(e -> onChoice());
        howBox.addActionListener(e -> onChoice());

        JPanel tablePanel = new JPanel(new BorderLayout(4, 4));
        tablePanel.add(new JLabel("<html><b>Instruments</b> — pour chaque note jouée dans Ableton, l'instrument "
                + "JossLink (gardé pour tous les morceaux) :</html>"), BorderLayout.NORTH);
        JTable table = new JTable(notes);
        table.setRowHeight(24);
        JComboBox<String> inst = new JComboBox<>(instrumentChoices());
        table.getColumnModel().getColumn(3).setCellEditor(new DefaultCellEditor(inst));
        table.getColumnModel().getColumn(0).setPreferredWidth(70);
        table.getColumnModel().getColumn(1).setPreferredWidth(200);
        table.getColumnModel().getColumn(2).setPreferredWidth(60);
        table.getColumnModel().getColumn(3).setPreferredWidth(200);
        tablePanel.add(new JScrollPane(table), BorderLayout.CENTER);

        JPanel center = new JPanel(new BorderLayout(6, 10));
        center.add(form, BorderLayout.NORTH);
        center.add(tablePanel, BorderLayout.CENTER);
        mid.add(center, BorderLayout.CENTER);
        right.add(mid, BorderLayout.CENTER);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setDividerLocation(320);
        frame.add(split, BorderLayout.CENTER);

        // --- bas : création du dossier
        JPanel bottom = new JPanel(new BorderLayout(8, 0));
        chain.setSelected(prefs.getBoolean("chain", false));
        chain.addActionListener(e -> prefs.putBoolean("chain", chain.isSelected()));
        bottom.add(chain, BorderLayout.WEST);
        bottom.add(status, BorderLayout.CENTER);
        exportBtn.setEnabled(false);
        exportBtn.addActionListener(e -> export());
        bottom.add(exportBtn, BorderLayout.EAST);
        frame.add(bottom, BorderLayout.SOUTH);

        frame.setSize(1150, 760);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);

        File d = start;
        if (d == null) {
            String last = prefs.get("dir", null);
            if (last != null && new File(last).isDirectory()) d = new File(last);
        }
        if (d != null) open(d);
        else dirLbl.setText("aucun dossier choisi");
    }

    private static String[] instrumentChoices() {
        String[] s = new String[Kit.SIZE + 1];
        s[0] = "— (ignorer)";
        for (int i = 0; i < Kit.SIZE; i++) s[i + 1] = (i + 1) + ". " + KIT.names[i];
        return s;
    }

    // ------------------------------------------------------------------ dossier et projets

    private void chooseDir() {
        System.setProperty("apple.awt.fileDialogForDirectories", "true");
        FileDialog fd = new FileDialog(frame, "Dossier de la setlist", FileDialog.LOAD);
        if (dir != null) fd.setDirectory(dir.getParent());
        fd.setVisible(true);
        System.setProperty("apple.awt.fileDialogForDirectories", "false");
        if (fd.getFile() == null) return;
        open(new File(fd.getDirectory(), fd.getFile()));
    }

    /** Projets Ableton d'un dossier : les .als à la racine et dans chaque sous-dossier (sauf Backup), triés par nom. */
    static List<File> findProjects(File d) {
        List<File> out = new ArrayList<>();
        File[] l = d.listFiles();
        if (l == null) return out;
        Arrays.sort(l, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File f : l) {
            if (f.isFile() && isAls(f)) out.add(f);
            else if (f.isDirectory() && !f.getName().equals("Backup")) {
                File[] in = f.listFiles();
                if (in == null) continue;
                Arrays.sort(in, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                for (File g : in) if (g.isFile() && isAls(g)) out.add(g);
            }
        }
        return out;
    }

    private static boolean isAls(File f) {
        return f.getName().toLowerCase(Locale.ROOT).endsWith(".als") && !f.getName().startsWith(".");
    }

    private void open(File d) {
        dir = d;
        prefs.put("dir", d.getAbsolutePath());
        dirLbl.setText(d.getAbsolutePath());
        listModel.clear();
        cur = null;
        select(null);
        exportBtn.setEnabled(false);
        final List<File> files = findProjects(d);
        if (files.isEmpty()) {
            status.setText("Aucun projet Ableton (.als) dans ce dossier.");
            return;
        }
        status.setText("Lecture de " + files.size() + " projet(s)…");
        new SwingWorker<Void, PrepProject>() {
            @Override
            protected Void doInBackground() {
                for (File f : files) {
                    PrepProject p = new PrepProject(f);
                    p.analyze();
                    publish(p);
                }
                return null;
            }

            @Override
            protected void process(List<PrepProject> ps) {
                for (PrepProject p : ps) {
                    guessNotes(p);
                    listModel.addElement(p);
                }
                if (list.getSelectedIndex() < 0 && !listModel.isEmpty()) list.setSelectedIndex(0);
            }

            @Override
            protected void done() {
                int bad = 0, warn = 0;
                for (int i = 0; i < listModel.size(); i++) {
                    int lv = listModel.get(i).level();
                    if (lv == 2) bad++;
                    else if (lv == 1) warn++;
                }
                status.setText(String.format(Locale.FRENCH, "%d projet(s) · %d à vérifier (⚠) · %d à corriger (✗)",
                        listModel.size(), warn, bad));
                exportBtn.setEnabled(listModel.size() > bad);
                saveMap();
            }
        }.execute();
    }

    /** Notes jamais vues : instrument deviné d'après le nom du pad (Kick, Snare, Hat…). */
    private void guessNotes(PrepProject p) {
        Map<Integer, String> pads = p.padNames();
        for (int n : p.usage().keySet()) {
            if (n >= 0 && n < 128 && map[n] == -2) map[n] = AlsImport.guessRow(pads.get(n), n, KIT);
        }
    }

    // ------------------------------------------------------------------ projet choisi

    private void select(PrepProject p) {
        cur = p;
        filling = true;
        drumBox.removeAllItems();
        audioBox.removeAllItems();
        if (p == null || p.project == null) {
            title.setText(p == null ? " " : p.name);
            report.setText(p == null ? "" : String.join("\n", p.report()));
            notes.set(null);
            drumBox.setEnabled(false);
            audioBox.setEnabled(false);
            howBox.setEnabled(false);
            filling = false;
            return;
        }
        title.setText(p.name);
        for (AlsProject.Track t : p.project.tracks) drumBox.addItem(trackLabel(t));
        audioBox.addItem("— aucune —");
        for (AlsProject.Track t : p.project.audioTracks) audioBox.addItem(trackLabel(t));
        drumBox.setSelectedIndex(p.drum == null ? -1 : p.project.tracks.indexOf(p.drum));
        audioBox.setSelectedIndex(p.audio == null ? 0 : 1 + p.project.audioTracks.indexOf(p.audio));
        int h = 0;
        for (int i = 0; i < HOW_VAL.length; i++) if (HOW_VAL[i] == p.how) h = i;
        howBox.setSelectedIndex(h);
        drumBox.setEnabled(true);
        audioBox.setEnabled(true);
        filling = false;
        refresh();
    }

    private static String trackLabel(AlsProject.Track t) {
        return (t.index + 1) + ". " + t.name + "   (" + PrepProject.enabled(t.arrangement) + " clips dans l'arrangement, "
                + t.session.size() + " en Session)";
    }

    private void onChoice() {
        if (filling || cur == null || cur.project == null) return;
        int d = drumBox.getSelectedIndex();
        if (d >= 0) cur.drum = cur.project.tracks.get(d);
        int a = audioBox.getSelectedIndex();
        cur.audio = a <= 0 ? null : cur.project.audioTracks.get(a - 1);
        cur.how = HOW_VAL[Math.max(0, howBox.getSelectedIndex())];
        guessNotes(cur);
        refresh();
    }

    private void refresh() {
        report.setText(String.join("\n", cur.report()));
        report.setCaretPosition(0);
        howBox.setEnabled(cur.arrangementMode());
        notes.set(cur);
        list.repaint();
    }

    // ------------------------------------------------------------------ table des notes

    private final class NotesModel extends AbstractTableModel {
        private final List<int[]> rows = new ArrayList<>(); // {note, coups}
        private Map<Integer, String> pads;

        void set(PrepProject p) {
            rows.clear();
            pads = null;
            if (p != null && p.drum != null) {
                pads = p.padNames();
                for (Map.Entry<Integer, Integer> e : p.usage().entrySet()) rows.add(new int[]{e.getKey(), e.getValue()});
            }
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return 4; }

        @Override
        public String getColumnName(int c) {
            return new String[]{"Note", "Pad (Drum Rack)", "Coups", "Instrument JossLink"}[c];
        }

        @Override public boolean isCellEditable(int r, int c) { return c == 3; }

        @Override
        public Object getValueAt(int r, int c) {
            int n = rows.get(r)[0];
            switch (c) {
                case 0: return Kit.noteName(n) + "  (" + n + ")";
                case 1: {
                    String s = pads != null ? pads.get(n) : null;
                    return s != null ? s : "";
                }
                case 2: return rows.get(r)[1];
                default: {
                    int row = map[n];
                    return row >= 0 && row < Kit.SIZE ? (row + 1) + ". " + KIT.names[row] : "— (ignorer)";
                }
            }
        }

        @Override
        public void setValueAt(Object v, int r, int c) {
            int n = rows.get(r)[0];
            String s = String.valueOf(v);
            int row = -1;
            int dot = s.indexOf('.');
            if (dot > 0) {
                try { row = Integer.parseInt(s.substring(0, dot).trim()) - 1; } catch (NumberFormatException ignored) { }
            }
            map[n] = row;
            saveMap();
            fireTableRowsUpdated(r, r);
        }
    }

    private void loadMap() {
        Arrays.fill(map, -2);
        String s = prefs.get("map", "");
        for (String e : s.split(",")) {
            int k = e.indexOf(':');
            if (k <= 0) continue;
            try {
                int n = Integer.parseInt(e.substring(0, k)), r = Integer.parseInt(e.substring(k + 1));
                if (n >= 0 && n < 128 && r >= -1 && r < Kit.SIZE) map[n] = r;
            } catch (NumberFormatException ignored) { }
        }
    }

    private void saveMap() {
        StringBuilder sb = new StringBuilder();
        for (int n = 0; n < 128; n++) if (map[n] != -2) sb.append(sb.length() > 0 ? "," : "").append(n).append(':').append(map[n]);
        prefs.put("map", sb.toString());
    }

    // ------------------------------------------------------------------ création du dossier

    private void export() {
        if (dir == null || listModel.isEmpty()) return;
        final File out = new File(dir.getParentFile(), dir.getName() + " - pour JossLink");
        if (out.exists()) {
            int r = JOptionPane.showConfirmDialog(frame, "Le dossier « " + out.getName() + " » existe déjà : "
                    + "les morceaux et les sons de même nom seront remplacés. Continuer ?", "AblejossLink",
                    JOptionPane.OK_CANCEL_OPTION);
            if (r != JOptionPane.OK_OPTION) return;
        }
        final List<PrepProject> ps = new ArrayList<>();
        for (int i = 0; i < listModel.size(); i++) ps.add(listModel.get(i));
        final int[] m = new int[128];
        for (int i = 0; i < 128; i++) m[i] = map[i] == -2 ? -1 : map[i];
        exportBtn.setEnabled(false);
        new SwingWorker<PrepExport.Report, String>() {
            @Override
            protected PrepExport.Report doInBackground() {
                return PrepExport.run(ps, m, out, dir.getName(), chain.isSelected(), this::publish);
            }

            @Override
            protected void process(List<String> s) { status.setText("Conversion : " + s.get(s.size() - 1)); }

            @Override
            protected void done() {
                exportBtn.setEnabled(true);
                PrepExport.Report r;
                try { r = get(); } catch (Exception e) {
                    status.setText("Erreur : " + e.getMessage());
                    return;
                }
                status.setText(String.format(Locale.FRENCH, "%d morceau(x) prêt(s)%s", r.songs,
                        r.failed > 0 ? " · " + r.failed + " ignoré(s)" : ""));
                showReport(r, out);
            }
        }.execute();
    }

    private void showReport(PrepExport.Report r, File out) {
        StringBuilder sb = new StringBuilder();
        for (String s : r.lines) sb.append(s).append('\n');
        sb.append("\nDossier créé :\n").append(out.getAbsolutePath()).append("\n\n")
                .append("Copie son contenu (Morceaux, Sons, Setlists) dans le dossier « Documents/JossLink » ")
                .append("du téléphone ou de la tablette, puis dans JossLink : Load → Setlists (live)…");
        JTextArea ta = new JTextArea(sb.toString());
        ta.setEditable(false);
        ta.setLineWrap(true);
        ta.setWrapStyleWord(true);
        JScrollPane sp = new JScrollPane(ta);
        sp.setPreferredSize(new Dimension(640, 380));
        Object[] opts = {"Ouvrir dans le Finder", "Fermer"};
        int c = JOptionPane.showOptionDialog(frame, sp, "AblejossLink", JOptionPane.DEFAULT_OPTION,
                JOptionPane.INFORMATION_MESSAGE, null, opts, opts[0]);
        if (c == 0) {
            try { Desktop.getDesktop().open(out); } catch (Exception ignored) { }
        }
    }
}
