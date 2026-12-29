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
import javax.swing.Box;
import javax.swing.BoxLayout;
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

    final Preferences prefs = Preferences.userNodeForPackage(Prep.class);
    /** Choix faits à la main : nom du pad d'Ableton → instrument JossLink, repris dans les autres morceaux. */
    private final Map<String, Integer> remembered = new java.util.HashMap<>();
    /** Anciennes cases « Sample du projet » (communes à tous les morceaux) : point de départ des morceaux pas encore vus. */
    private final boolean[] oldSamples = new boolean[128];

    final JFrame frame = new JFrame("AblejossLink");
    private final JLabel dirLbl = new JLabel();
    private final DefaultListModel<PrepProject> listModel = new DefaultListModel<>();
    private final JList<PrepProject> list = new JList<>(listModel);
    private final JLabel title = new JLabel(" ");
    private final JTextArea report = new JTextArea();
    private final JComboBox<String> drumBox = new JComboBox<>();
    private final JComboBox<String> audioBox = new JComboBox<>();
    private final JComboBox<String> howBox = new JComboBox<>(HOW);
    /** Ce qu'on importe de chaque morceau : l'arrangement et / ou les clips de Session. */
    private final JCheckBox arrChk = new JCheckBox("Arrangement (le morceau enchaîné, avec la piste audio)");
    private final JCheckBox sesChk = new JCheckBox("Session (chaque clip → une séquence en plus)");
    private final NotesModel notes = new NotesModel();
    private JTable table;
    private final JCheckBox chain = new JCheckBox("Enchaîner les morceaux sans arrêt dans la setlist");
    private final JLabel status = new JLabel(" ");
    private final JButton exportBtn = new JButton("Créer le dossier pour JossLink…");
    private final JButton sendBtn = new JButton("Envoyer vers l'appareil (USB)…");
    private final JButton oneBtn = new JButton("Ce morceau seul : créer et envoyer…");
    private final JButton kitBtn = new JButton("Une ligne = un son (appareil)…");
    File dir;
    private PrepProject cur;
    private boolean filling;

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("--selftest")) System.exit(SelfTest.run(args.length > 1 ? args[1] : null));
        System.setProperty("apple.awt.application.name", "AblejossLink");
        try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); } catch (Exception ignored) { }
        JossWin.start(args.length > 0 ? new File(args[0]) : null);
    }

    /** Ouverte depuis la fenêtre principale : la fermer ne quitte pas AblejossLink. */
    boolean secondary;

    void show(File start) {
        loadNames();
        loadSamples();
        frame.setDefaultCloseOperation(secondary ? JFrame.DISPOSE_ON_CLOSE : JFrame.EXIT_ON_CLOSE);
        if (secondary) frame.setTitle("AblejossLink · créer une setlist depuis Ableton");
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
        JButton backup = new JButton("Sauvegarder l'appareil sur " + Os.THE + "…");
        backup.setToolTipText("Copie tout le dossier JossLink du téléphone / de la tablette (morceaux, sons, setlists, "
                + "kits, patterns) dans un dossier daté sur " + Os.THE + ", par câble USB");
        backup.addActionListener(e -> backupDevice());
        JPanel backupRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 4));
        backupRow.add(backup);
        top.add(backupRow, BorderLayout.EAST);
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
        g.gridy = 3;
        g.weightx = 0;
        g.fill = GridBagConstraints.NONE;
        form.add(new JLabel("Importer :"), g);
        JPanel what = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        what.add(arrChk);
        what.add(sesChk);
        g.fill = GridBagConstraints.HORIZONTAL;
        g.weightx = 1;
        form.add(what, g);
        arrChk.addActionListener(e -> { if (!arrChk.isSelected() && !sesChk.isSelected()) sesChk.setSelected(true); onChoice(); });
        sesChk.addActionListener(e -> { if (!arrChk.isSelected() && !sesChk.isSelected()) arrChk.setSelected(true); onChoice(); });
        drumBox.addActionListener(e -> onChoice());
        audioBox.addActionListener(e -> onChoice());
        howBox.addActionListener(e -> onChoice());

        JPanel tablePanel = new JPanel(new BorderLayout(4, 4));
        JPanel tableTop = new JPanel(new BorderLayout(8, 0));
        tableTop.add(new JLabel("<html><b>Instruments</b> — pour chaque note jouée dans Ableton, l'instrument "
                + "JossLink (un seul pad par instrument tant qu'il en reste de libres), ou coche « Sample du projet » "
                + "pour jouer le sample du pad d'Ableton. Tes choix sont repris pour les pads de même nom "
                + "dans les autres morceaux.</html>"), BorderLayout.CENTER);
        JButton again = new JButton("Proposer à nouveau");
        again.setToolTipText("Refait l'attribution automatique des instruments de ce morceau");
        again.addActionListener(e -> reassign());
        JButton harmo = new JButton("Harmoniser tous les morceaux…");
        harmo.setToolTipText("Un même pad d'Ableton va sur le même instrument JossLink dans tous les morceaux");
        harmo.addActionListener(e -> harmonizeAll());
        JPanel tableBtns = new JPanel(new java.awt.GridLayout(2, 1, 0, 4));
        tableBtns.add(again);
        tableBtns.add(harmo);
        tableTop.add(tableBtns, BorderLayout.EAST);
        tablePanel.add(tableTop, BorderLayout.NORTH);
        final JTable table = new JTable(notes);
        this.table = table;
        table.getTableHeader().setReorderingAllowed(false); // un clic sur l'en-tête « tout » ne déplace pas la colonne
        // case « Tout » dans l'en-tête de la colonne des samples
        final javax.swing.JCheckBox all = new javax.swing.JCheckBox("Sample du projet (tout)");
        all.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        all.setOpaque(false);
        table.getColumnModel().getColumn(4).setHeaderRenderer((t, v, sel, foc, r, c) -> {
            all.setSelected(notes.allChecked());
            all.setEnabled(notes.anySample());
            return all;
        });
        table.getTableHeader().addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (table.columnAtPoint(e.getPoint()) == 4 && notes.anySample()) {
                    notes.checkAll(!notes.allChecked());
                    table.getTableHeader().repaint();
                }
            }
        });
        notes.addTableModelListener(e -> table.getTableHeader().repaint());
        table.setRowHeight(24);
        JComboBox<String> inst = new JComboBox<>(instrumentChoices());
        // point vert : instrument JossLink qu'aucune autre note de ce morceau n'utilise encore
        inst.setMaximumRowCount(Math.min(Kit.SIZE + 1, 24));
        final javax.swing.Icon freeDot = new DotIcon(new Color(0x2E9D3A)), noDot = new DotIcon(null);
        inst.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean foc) {
                super.getListCellRendererComponent(l, v, i, sel, foc);
                int row = rowOfChoice(String.valueOf(v));
                boolean[] used = notes.usedRows(table.getEditingRow());
                setIcon(row >= 0 && !used[row] ? freeDot : noDot);
                return this;
            }
        });
        table.getColumnModel().getColumn(3).setCellEditor(new DefaultCellEditor(inst));
        table.getColumnModel().getColumn(0).setPreferredWidth(70);
        table.getColumnModel().getColumn(1).setPreferredWidth(200);
        table.getColumnModel().getColumn(2).setPreferredWidth(60);
        table.getColumnModel().getColumn(3).setPreferredWidth(170);
        table.getColumnModel().getColumn(4).setPreferredWidth(170);
        table.getColumnModel().getColumn(5).setPreferredWidth(150);
        table.getTableHeader().setToolTipText("MIDI si sortie détectée : l'instrument est joué par la boîte à rythme "
                + "quand une sortie MIDI est branchée, sinon par le sample");
        final javax.swing.JCheckBox cellBox = new javax.swing.JCheckBox();
        cellBox.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        final javax.swing.table.DefaultTableCellRenderer cellText = new javax.swing.table.DefaultTableCellRenderer();
        cellText.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        javax.swing.table.TableCellRenderer boxRenderer = (t, v, sel, foc, r, c) -> {
            if (v instanceof Boolean) {
                cellBox.setSelected((Boolean) v);
                cellBox.setOpaque(true);
                cellBox.setBackground(sel ? t.getSelectionBackground() : t.getBackground());
                return cellBox;
            }
            java.awt.Component comp = cellText.getTableCellRendererComponent(t, v, sel, foc, r, c);
            if (!sel) comp.setForeground(java.awt.Color.GRAY);
            return comp;
        };
        table.getColumnModel().getColumn(4).setCellRenderer(boxRenderer);
        table.getColumnModel().getColumn(5).setCellRenderer(boxRenderer);
        javax.swing.JCheckBox editBox = new javax.swing.JCheckBox();
        editBox.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        table.getColumnModel().getColumn(4).setCellEditor(new DefaultCellEditor(editBox));
        javax.swing.JCheckBox midiBox = new javax.swing.JCheckBox();
        midiBox.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        table.getColumnModel().getColumn(5).setCellEditor(new DefaultCellEditor(midiBox));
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
        exportBtn.setEnabled(false); oneBtn.setEnabled(exportBtn.isEnabled()); kitBtn.setEnabled(dir != null);
        exportBtn.addActionListener(e -> export());
        sendBtn.setEnabled(false);
        sendBtn.setToolTipText("Copie le dossier préparé dans JossLink sur le téléphone / la tablette, par câble USB");
        sendBtn.addActionListener(e -> { if (dir != null) sendToDevice(outDir(), null); });
        oneBtn.setEnabled(false);
        oneBtn.setToolTipText("Crée seulement le morceau choisi dans la liste et l'envoie seul vers l'appareil "
                + "(ajouté à la setlist) ; les autres morceaux ne sont pas touchés");
        oneBtn.addActionListener(e -> sendOne());
        kitBtn.setEnabled(false);
        kitBtn.setToolTipText("Sur l'appareil : chaque son a la même ligne dans tous les morceaux de la setlist "
                + "(tes retouches sont gardées) — la table de mixage de JossLink règle chaque son une fois pour toutes");
        kitBtn.addActionListener(e -> harmonizeDevice());
        // deux lignes de boutons : la setlist (créer, envoyer), puis un morceau seul et le kit de l'appareil
        JPanel btns = new JPanel(new java.awt.GridLayout(2, 1, 0, 4));
        JPanel row1 = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 6, 0));
        row1.add(sendBtn);
        row1.add(exportBtn);
        JPanel row2 = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 6, 0));
        row2.add(kitBtn);
        row2.add(oneBtn);
        btns.add(row2);
        btns.add(row1);
        bottom.add(btns, BorderLayout.EAST);
        frame.add(bottom, BorderLayout.SOUTH);

        java.awt.Rectangle scr = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        frame.setSize(Math.min(1150, scr.width), Math.min(760, scr.height));
        try { // logo dans la barre de titre et la barre des tâches (Windows, Linux)
            java.net.URL logo = Prep.class.getResource("/logo.png");
            if (logo != null) frame.setIconImage(javax.imageio.ImageIO.read(logo));
        } catch (Exception ignored) {
        }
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

    /** N° d'instrument (0…) d'un choix « 4. HH Closed », -1 pour « — (ignorer) ». */
    private static int rowOfChoice(String s) {
        int dot = s.indexOf('.');
        if (dot <= 0) return -1;
        try { return Integer.parseInt(s.substring(0, dot).trim()) - 1; } catch (NumberFormatException e) { return -1; }
    }

    /** Petit rond de couleur devant un choix (ou une place vide de même taille, pour l'alignement). */
    private static final class DotIcon implements javax.swing.Icon {
        private final Color c;

        DotIcon(Color c) { this.c = c; }

        @Override public int getIconWidth() { return 12; }

        @Override public int getIconHeight() { return 10; }

        @Override
        public void paintIcon(Component comp, java.awt.Graphics g, int x, int y) {
            if (c == null) return;
            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(c);
            g2.fillOval(x + 1, y + 1, 8, 8);
            g2.dispose();
        }
    }

    private static String[] instrumentChoices() {
        String[] s = new String[Kit.SIZE + 1];
        s[0] = "— (ignorer)";
        for (int i = 0; i < Kit.SIZE; i++) s[i + 1] = (i + 1) + ". " + KIT.names[i];
        return s;
    }

    // ------------------------------------------------------------------ dossier et projets

    private void chooseDir() {
        if (!Os.MAC) { // le sélecteur de dossiers natif n'existe que sur Mac
            javax.swing.JFileChooser fc = new javax.swing.JFileChooser(dir != null ? dir.getParentFile() : null);
            fc.setFileSelectionMode(javax.swing.JFileChooser.DIRECTORIES_ONLY);
            fc.setDialogTitle("Dossier de la setlist");
            if (fc.showOpenDialog(frame) == javax.swing.JFileChooser.APPROVE_OPTION) open(fc.getSelectedFile());
            return;
        }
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
        exportBtn.setEnabled(false); oneBtn.setEnabled(exportBtn.isEnabled()); kitBtn.setEnabled(dir != null);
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
                    loadProject(p);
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
                exportBtn.setEnabled(listModel.size() > bad); oneBtn.setEnabled(exportBtn.isEnabled()); kitBtn.setEnabled(dir != null);
                sendBtn.setEnabled(outDir().isDirectory());
                List<PrepProject> news = newProjects();
                if (!news.isEmpty()) SwingUtilities.invokeLater(() -> offerNew(news));
            }
        }.execute();
    }

    /**
     * Morceaux pas encore dans le dossier pour JossLink (ajoutés à la setlist depuis la dernière création).
     * Vide si le dossier n'a encore aucun morceau (première fois : on traite tout).
     */
    private List<PrepProject> newProjects() {
        List<PrepProject> out = new ArrayList<>();
        if (dir == null) return out;
        File songs = new File(outDir(), "Morceaux/" + PrepExport.cleanName(dir.getName()));
        File[] have = songs.listFiles(f -> f.getName().endsWith(".json"));
        if (have == null || have.length == 0) return out;
        for (int i = 0; i < listModel.size(); i++) {
            PrepProject p = listModel.get(i);
            if (p.project == null || p.drum == null || p.level() >= 2) continue;
            if (!new File(songs, PrepExport.cleanName(p.name) + ".json").isFile()) out.add(p);
        }
        return out;
    }

    /** Nouveau morceau dans la setlist : le caler sur les autres, ne créer et n'envoyer que lui. */
    private void offerNew(List<PrepProject> news) {
        StringBuilder names = new StringBuilder();
        for (PrepProject p : news) names.append("   • ").append(p.name).append('\n');
        Object[] opts = {"Traiter seulement " + (news.size() > 1 ? "les nouveaux" : "le nouveau"), "Non, plus tard"};
        int c = JOptionPane.showOptionDialog(frame, (news.size() > 1 ? "Nouveaux morceaux" : "Nouveau morceau")
                        + " dans la setlist (pas encore dans le dossier pour JossLink) :\n\n" + names
                        + "\nLe traiter seul ?\n"
                        + "  1. ses instruments sont calés sur ceux de tes autres morceaux (eux ne changent pas) ;\n"
                        + "  2. seul ce morceau est créé dans le dossier pour JossLink ;\n"
                        + "  3. à l'envoi, seul lui part vers l'appareil et il est ajouté à la setlist ;\n"
                        + "     les morceaux déjà sur l'appareil (et tes retouches) ne sont pas touchés.",
                "AblejossLink", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, opts, opts[0]);
        if (c != 0) return;
        if (table != null && table.isEditing()) table.getCellEditor().cancelCellEditing();
        List<PrepProject> others = new ArrayList<>();
        for (int i = 0; i < listModel.size(); i++) if (!news.contains(listModel.get(i))) others.add(listModel.get(i));
        StringBuilder sb = new StringBuilder();
        for (PrepProject p : news) {
            List<String> lines = PrepAssign.harmonizeNew(p, others, KIT, remembered);
            saveProject(p);
            sb.append(p.name).append(" :\n");
            for (String l : lines) sb.append("  ").append(l).append('\n');
            sb.append('\n');
        }
        list.setSelectedValue(news.get(0), true);
        if (cur != null) notes.set(cur);
        sb.append("=  même instrument que dans tes autres morceaux\n"
                + "+  pad nouveau : un instrument encore libre dans la setlist si possible\n"
                + "!  pas possible ici (instrument déjà pris dans ce morceau)\n\n"
                + "Tu peux encore modifier dans le tableau avant de créer.");
        JTextArea ta = new JTextArea(sb.toString());
        ta.setEditable(false);
        ta.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane sp = new JScrollPane(ta);
        sp.setPreferredSize(new Dimension(640, 360));
        Object[] o2 = {"Créer " + (news.size() > 1 ? "ces morceaux" : "ce morceau") + " et l'envoyer…", "Vérifier d'abord"};
        int c2 = JOptionPane.showOptionDialog(frame, sp, "Calé sur tes autres morceaux", JOptionPane.DEFAULT_OPTION,
                JOptionPane.INFORMATION_MESSAGE, null, o2, o2[0]);
        if (c2 == 0) export(new java.util.HashSet<>(news), false);
        else status.setText("Vérifie, puis « Créer le dossier pour JossLink… » → seulement les nouveaux.");
    }

    /** Notes pas encore attribuées : un instrument par pad, d'après son nom, puis sur les instruments libres. */
    void guessNotes(PrepProject p) {
        if (p.project == null) return;
        PrepAssign.assign(p, KIT, remembered);
        saveProject(p);
    }

    /** « Harmoniser » : un même pad (même nom dans Ableton) va sur le même instrument dans tous les morceaux. */
    private void harmonizeAll() {
        if (listModel.isEmpty()) return;
        int ok = JOptionPane.showConfirmDialog(frame,
                "Rendre les instruments cohérents sur tous les morceaux de la setlist ?\n\n"
                        + "Un même pad d'Ableton (même nom) ira sur le même instrument JossLink partout. "
                        + "Les pads joués ensemble dans un morceau restent sur des instruments différents.\n"
                        + "Les affectations de chaque morceau sont remplacées (les pads ignorés le restent, "
                        + "les cases « Sample du projet » et « MIDI » sont gardées).",
                "Harmoniser", JOptionPane.OK_CANCEL_OPTION);
        if (ok != JOptionPane.OK_OPTION) return;
        if (table != null && table.isEditing()) table.getCellEditor().cancelCellEditing();
        List<PrepProject> ps = new ArrayList<>();
        for (int i = 0; i < listModel.size(); i++) ps.add(listModel.get(i));
        List<String> diff = PrepAssign.harmonize(ps, KIT, remembered);
        for (PrepProject p : ps) if (p.project != null) saveProject(p);
        if (cur != null) notes.set(cur);
        String msg = diff.isEmpty()
                ? "C'est fait : chaque pad va sur le même instrument JossLink dans tous les morceaux."
                : "C'est fait. " + diff.size() + " pad(s) ne peuvent pas être sur le même instrument partout "
                + "(trop de pads différents joués ensemble) :\n\n" + String.join("\n", diff);
        JTextArea ta = new JTextArea(msg);
        ta.setEditable(false);
        ta.setLineWrap(true);
        ta.setWrapStyleWord(true);
        JScrollPane sp = new JScrollPane(ta);
        sp.setPreferredSize(new Dimension(560, diff.isEmpty() ? 80 : 260));
        JOptionPane.showMessageDialog(frame, sp, "Harmoniser", JOptionPane.INFORMATION_MESSAGE);
    }

    /** « Proposer à nouveau » : refait l'attribution automatique des notes du morceau affiché. */
    private void reassign() {
        if (cur == null || cur.project == null) return;
        if (table != null && table.isEditing()) table.getCellEditor().cancelCellEditing();
        for (int n : cur.usage().keySet()) if (n >= 0 && n < 128) cur.map[n] = -2;
        guessNotes(cur);
        notes.set(cur);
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
            arrChk.setEnabled(false);
            sesChk.setEnabled(false);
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
        if (cur.arrangementMode() && cur.hasSession()) {
            cur.withArrangement = arrChk.isSelected();
            cur.withSession = sesChk.isSelected();
        }
        guessNotes(cur);
        refresh();
    }

    private void refresh() {
        report.setText(String.join("\n", cur.report()));
        report.setCaretPosition(0);
        boolean both = cur.arrangementMode() && cur.hasSession();
        boolean f = filling;
        filling = true;
        arrChk.setSelected(cur.useArrangement());
        sesChk.setSelected(cur.useSession());
        filling = f;
        arrChk.setEnabled(both);
        sesChk.setEnabled(both);
        howBox.setEnabled(cur.useArrangement());
        notes.set(cur);
        list.repaint();
    }

    // ------------------------------------------------------------------ table des notes

    private final class NotesModel extends AbstractTableModel {
        private final List<int[]> rows = new ArrayList<>(); // {note, coups}
        private Map<Integer, String> pads;
        private Map<Integer, AlsProject.Pad> padInfo;
        private PrepProject proj;

        void set(PrepProject p) {
            // une case en cours d'édition (liste ouverte…) est validée avant de changer de morceau :
            // sinon elle resterait accrochée à une ligne qui n'existe plus, et la table serait bloquée
            if (table != null && table.isEditing() && !table.getCellEditor().stopCellEditing()) {
                table.getCellEditor().cancelCellEditing();
            }
            rows.clear();
            pads = null;
            padInfo = null;
            proj = p;
            if (p != null && p.drum != null) {
                pads = p.padNames();
                padInfo = p.pads();
                for (Map.Entry<Integer, Integer> e : p.usage().entrySet()) rows.add(new int[]{e.getKey(), e.getValue()});
            }
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return 6; }

        @Override
        public String getColumnName(int c) {
            return new String[]{"Note", "Pad (Drum Rack)", "Coups", "Instrument JossLink", "Sample du projet",
                    "MIDI si sortie détectée"}[c];
        }

        private int state(int r) {
            int n = rows.get(r)[0];
            AlsProject.Pad p = padInfo != null ? padInfo.get(n) : null;
            return proj == null ? PrepProject.SAMPLE_NONE : proj.sampleState(p);
        }

        /** Le pad de cette ligne a un sample utilisable, et la note va sur un instrument. */
        boolean eligible(int r) { return state(r) == PrepProject.SAMPLE_OK && proj.map[rows.get(r)[0]] >= 0; }

        boolean anySample() {
            for (int r = 0; r < rows.size(); r++) if (eligible(r)) return true;
            return false;
        }

        boolean allChecked() {
            boolean any = false;
            for (int r = 0; r < rows.size(); r++) {
                if (!eligible(r)) continue;
                any = true;
                if (!proj.useSample[rows.get(r)[0]]) return false;
            }
            return any;
        }

        void checkAll(boolean on) {
            for (int r = 0; r < rows.size(); r++) if (eligible(r)) proj.useSample[rows.get(r)[0]] = on;
            saveProject(proj);
            fireTableDataChanged();
        }

        /** Instruments JossLink déjà pris par les notes de ce morceau (sauf la ligne except). */
        boolean[] usedRows(int except) {
            boolean[] u = new boolean[Kit.SIZE];
            if (proj == null) return u;
            for (int r = 0; r < rows.size(); r++) {
                if (r == except) continue;
                int row = proj.map[rows.get(r)[0]];
                if (row >= 0 && row < Kit.SIZE) u[row] = true;
            }
            return u;
        }

        /** La case MIDI n'a de sens que pour un instrument qui joue le sample du projet. */
        boolean midiChoice(int r) { return eligible(r) && proj.useSample[rows.get(r)[0]]; }

        @Override
        public boolean isCellEditable(int r, int c) {
            return r >= 0 && r < rows.size() && (c == 3 || (c == 4 && eligible(r)) || (c == 5 && midiChoice(r)));
        }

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
                case 5: return midiChoice(r) ? Boolean.valueOf(PrepAssign.midi(proj, n)) : "";
                case 4: {
                    if (eligible(r)) return Boolean.valueOf(proj.useSample[n]);
                    switch (state(r)) {
                        case PrepProject.SAMPLE_PROTECTED: return "protégé (Ableton)";
                        case PrepProject.SAMPLE_MISSING: return "fichier introuvable";
                        case PrepProject.SAMPLE_OK: return "—";
                        default: return "pas de sample";
                    }
                }
                default: {
                    int row = proj.map[n];
                    if (row < 0 || row >= Kit.SIZE) return "— (ignorer)";
                    // instrument qui joue le sample du pad : il prendra le nom du sample dans JossLink
                    if (proj.useSample[n] && eligible(r)) return (row + 1) + ". " + PrepAssign.sampleName(padInfo.get(n));
                    return (row + 1) + ". " + KIT.names[row];
                }
            }
        }

        @Override
        public void setValueAt(Object v, int r, int c) {
            if (r < 0 || r >= rows.size()) return; // ligne d'un autre morceau
            int n = rows.get(r)[0];
            if (c == 5) {
                proj.midi[n] = Boolean.TRUE.equals(v) ? 1 : 0;
                saveProject(proj);
                fireTableRowsUpdated(r, r);
                return;
            }
            if (c == 4) {
                proj.useSample[n] = Boolean.TRUE.equals(v);
                saveProject(proj);
                fireTableRowsUpdated(r, r);
                return;
            }
            String s = String.valueOf(v);
            int row = -1;
            int dot = s.indexOf('.');
            if (dot > 0) {
                try { row = Integer.parseInt(s.substring(0, dot).trim()) - 1; } catch (NumberFormatException ignored) { }
            }
            proj.map[n] = row;
            saveProject(proj);
            String pad = pads != null ? pads.get(n) : null;
            if (pad != null && !pad.trim().isEmpty()) { // repris pour les pads de même nom dans les autres morceaux
                remembered.put(PrepAssign.nameKey(pad), row);
                saveNames();
            }
            fireTableRowsUpdated(r, r);
        }
    }

    void loadNames() {
        remembered.clear();
        for (String e : prefs.get("names", "").split("\n")) {
            int k = e.lastIndexOf('\t');
            if (k <= 0) continue;
            try {
                int r = Integer.parseInt(e.substring(k + 1));
                if (r >= -1 && r < Kit.SIZE) remembered.put(e.substring(0, k), r);
            } catch (NumberFormatException ignored) { }
        }
    }

    private void saveNames() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : remembered.entrySet()) {
            String line = e.getKey().replace('\n', ' ').replace('\t', ' ') + "\t" + e.getValue() + "\n";
            if (sb.length() + line.length() > Preferences.MAX_VALUE_LENGTH) break;
            sb.append(line);
        }
        prefs.put("names", sb.toString());
    }

    void loadSamples() {
        Arrays.fill(oldSamples, false);
        for (String e : prefs.get("samples", "").split(",")) {
            try {
                int n = Integer.parseInt(e.trim());
                if (n >= 0 && n < 128) oldSamples[n] = true;
            } catch (NumberFormatException ignored) { }
        }
    }

    /** Clé des réglages d'un morceau (le chemin du projet, en abrégé). */
    private static String projectKey(PrepProject p) {
        return "p." + Integer.toHexString(p.als.getAbsolutePath().hashCode());
    }

    /** Instruments et samples du projet choisis pour ce morceau : « note:instrument,… ; note,… ». */
    void loadProject(PrepProject p) {
        Arrays.fill(p.map, -2);
        Arrays.fill(p.midi, -1);
        String v = prefs.get(projectKey(p), null);
        if (v == null) {
            System.arraycopy(oldSamples, 0, p.useSample, 0, 128);
            return;
        }
        Arrays.fill(p.useSample, false);
        String[] parts = v.split(";", -1);
        for (String e : parts[0].split(",")) {
            int k = e.indexOf(':');
            if (k <= 0) continue;
            try {
                int n = Integer.parseInt(e.substring(0, k)), r = Integer.parseInt(e.substring(k + 1));
                if (n >= 0 && n < 128 && r >= -1 && r < Kit.SIZE) p.map[n] = r;
            } catch (NumberFormatException ignored) { }
        }
        if (parts.length > 1) for (String e : parts[1].split(",")) {
            try {
                int n = Integer.parseInt(e.trim());
                if (n >= 0 && n < 128) p.useSample[n] = true;
            } catch (NumberFormatException ignored) { }
        }
        if (parts.length > 2) for (String e : parts[2].split(",")) {
            int k = e.indexOf(':');
            if (k <= 0) continue;
            try {
                int n = Integer.parseInt(e.substring(0, k)), m = Integer.parseInt(e.substring(k + 1));
                if (n >= 0 && n < 128 && (m == 0 || m == 1)) p.midi[n] = m;
            } catch (NumberFormatException ignored) { }
        }
    }

    private void saveProject(PrepProject p) {
        StringBuilder sb = new StringBuilder();
        for (int n = 0; n < 128; n++) if (p.map[n] != -2) sb.append(sb.length() > 0 ? "," : "").append(n).append(':').append(p.map[n]);
        sb.append(';');
        boolean first = true;
        for (int n = 0; n < 128; n++) if (p.useSample[n]) { sb.append(first ? "" : ",").append(n); first = false; }
        sb.append(';');
        first = true;
        for (int n = 0; n < 128; n++) if (p.midi[n] >= 0) { sb.append(first ? "" : ",").append(n).append(':').append(p.midi[n]); first = false; }
        prefs.put(projectKey(p), sb.toString());
    }

    // ------------------------------------------------------------------ création du dossier

    /** Appelé quand le dossier de la setlist vient d'être créé (la fenêtre principale l'ouvre). */
    java.util.function.Consumer<File> onCreated;

    private String outKey() { return "out." + Integer.toHexString(dir.getAbsolutePath().hashCode()); }

    /**
     * Dossier de la setlist pour JossLink : celui choisi pour ce dossier Ableton (il porte le nom de la setlist),
     * sinon l'ancien « … - pour JossLink » à côté du dossier Ableton.
     */
    File outDir() {
        String p = prefs.get(outKey(), null);
        if (p != null) return new File(p);
        return new File(dir.getParentFile(), dir.getName() + " - pour JossLink");
    }

    /** Pas encore de dossier pour cette setlist : demande où le créer ; il prend le nom de la setlist. */
    private boolean chooseOutDir() {
        if (prefs.get(outKey(), null) != null || outDir().isDirectory()) return true;
        String name = PrepExport.cleanName(dir.getName());
        String last = prefs.get("jossDir", null);
        File start = last != null && new File(last).getParentFile() != null ? new File(last).getParentFile()
                : dir.getParentFile().getParentFile();
        if (JOptionPane.showConfirmDialog(frame, "La setlist « " + name + " » va être créée dans un dossier qui porte "
                + "son nom : « " + name + " ».\n\nChoisis maintenant où placer ce dossier sur " + Os.THE + ".",
                "Emplacement de la setlist", JOptionPane.OK_CANCEL_OPTION, JOptionPane.INFORMATION_MESSAGE)
                != JOptionPane.OK_OPTION) return false;
        while (true) {
            File where = Os.chooseDir(frame, "Où créer le dossier de la setlist « " + name + " » ?", start);
            if (where == null) return false;
            File out = new File(where, name);
            String why = null;
            if (out.getAbsoluteFile().equals(dir.getAbsoluteFile()) || where.getAbsoluteFile().equals(dir.getAbsoluteFile()))
                why = "C'est le dossier des projets Ableton : choisis un autre endroit (le dossier de la setlist "
                        + "porte le même nom).";
            else if (out.exists() && !JossFolder.looksLike(out))
                why = "Il y a déjà un dossier « " + name + " » à cet endroit, qui n'est pas une setlist JossLink : "
                        + "choisis un autre emplacement.";
            if (why == null) {
                prefs.put(outKey(), out.getAbsolutePath());
                return true;
            }
            JOptionPane.showMessageDialog(frame, why, "AblejossLink", JOptionPane.WARNING_MESSAGE);
            start = where;
        }
    }

    private void export() {
        if (dir == null || listModel.isEmpty()) return;
        if (!chooseOutDir()) return;
        List<PrepProject> news = newProjects();
        if (!news.isEmpty()) {
            Object[] opts = {"Seulement les nouveaux (" + news.size() + ")", "Tout recréer", "Annuler"};
            int c = JOptionPane.showOptionDialog(frame, "Le dossier « " + outDir().getName() + " » contient déjà "
                            + "les autres morceaux.\n\nNe créer que les nouveaux ? (les autres restent tels quels)",
                    "AblejossLink", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, opts, opts[0]);
            if (c == 0) export(new java.util.HashSet<>(news), false);
            else if (c == 1) export(null, false);
            return;
        }
        if (outDir().exists()) {
            int r = JOptionPane.showConfirmDialog(frame, "Le dossier « " + outDir().getName() + " » existe déjà : "
                    + "les morceaux et les sons de même nom y seront remplacés (rien n'est encore envoyé à l'appareil). "
                    + "Continuer ?", "AblejossLink", JOptionPane.OK_CANCEL_OPTION);
            if (r != JOptionPane.OK_OPTION) return;
        }
        export(null, false);
    }

    /** Chemin du morceau d'un projet dans le dossier pour JossLink et sur l'appareil : « setlist/morceau ». */
    private String relOf(PrepProject p) {
        return PrepExport.cleanName(dir.getName()) + "/" + PrepExport.cleanName(p.name);
    }

    /** Le morceau choisi dans la liste, seul : créé dans le dossier pour JossLink puis envoyé seul vers l'appareil. */
    private void sendOne() {
        if (dir == null || cur == null) return;
        if (cur.project == null || cur.drum == null || cur.level() >= 2) {
            JOptionPane.showMessageDialog(frame, "« " + cur.name + " » est à corriger d'abord (voir ✗).",
                    "AblejossLink", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (table != null && table.isEditing()) table.getCellEditor().stopCellEditing();
        int c = JOptionPane.showConfirmDialog(frame, "Créer « " + cur.name + " » seul et l'envoyer vers l'appareil ?\n\n"
                        + "• Seul ce morceau est (re)créé dans le dossier pour JossLink, avec les instruments du tableau.\n"
                        + "• Seul lui part vers l'appareil, avec ses sons, et il est ajouté à la setlist s'il n'y est pas.\n"
                        + "• Les autres morceaux, ici et sur l'appareil, ne sont pas touchés.",
                "Ce morceau seul", JOptionPane.OK_CANCEL_OPTION);
        if (c != JOptionPane.OK_OPTION) return;
        export(java.util.Collections.singleton(cur), true);
    }

    /** Crée le dossier pour JossLink : tous les morceaux, ou seulement « only ». */
    private void export(final java.util.Set<PrepProject> only, final boolean sendAfter) {
        if (!chooseOutDir()) return;
        final File out = outDir();
        final List<PrepProject> ps = new ArrayList<>();
        for (int i = 0; i < listModel.size(); i++) ps.add(listModel.get(i));
        exportBtn.setEnabled(false); oneBtn.setEnabled(exportBtn.isEnabled()); kitBtn.setEnabled(dir != null);
        new SwingWorker<PrepExport.Report, String>() {
            @Override
            protected PrepExport.Report doInBackground() {
                return PrepExport.run(ps, only, out, dir.getName(), chain.isSelected(), this::publish);
            }

            @Override
            protected void process(List<String> s) { status.setText("Conversion : " + s.get(s.size() - 1)); }

            @Override
            protected void done() {
                exportBtn.setEnabled(true); oneBtn.setEnabled(exportBtn.isEnabled()); kitBtn.setEnabled(dir != null);
                sendBtn.setEnabled(out.isDirectory());
                PrepExport.Report r;
                try { r = get(); } catch (Exception e) {
                    status.setText("Erreur : " + e.getMessage());
                    return;
                }
                status.setText(String.format(Locale.FRENCH, "%d morceau(x) prêt(s)%s", r.songs,
                        r.failed > 0 ? " · " + r.failed + " ignoré(s)" : ""));
                if (r.songs > 0 && onCreated != null) onCreated.accept(out);
                if (sendAfter && r.songs > 0 && only != null && only.size() == 1) {
                    sendToDevice(out, relOf(only.iterator().next()));
                    return;
                }
                showReport(r, out);
            }
        }.execute();
    }

    private void showReport(PrepExport.Report r, File out) {
        StringBuilder sb = new StringBuilder();
        for (String s : r.lines) sb.append(s).append('\n');
        sb.append("\nDossier créé :\n").append(out.getAbsolutePath()).append("\n\n")
                .append("Envoie-le par câble USB (bouton « Envoyer vers l'appareil »), ou copie le contenu de ")
                .append("Morceaux, Sons et Setlists dans « Documents/JossLink » du téléphone ou de la tablette. ")
                .append("Puis dans JossLink : Load → Setlists (live)…");
        JTextArea ta = new JTextArea(sb.toString());
        ta.setEditable(false);
        ta.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12)); // récapitulatifs alignés
        ta.setLineWrap(true);
        ta.setWrapStyleWord(true);
        JScrollPane sp = new JScrollPane(ta);
        sp.setPreferredSize(new Dimension(820, 480));
        Object[] opts = {"Envoyer vers l'appareil (USB)…", Os.OPEN, "Fermer"};
        int c = JOptionPane.showOptionDialog(frame, sp, "AblejossLink", JOptionPane.DEFAULT_OPTION,
                JOptionPane.INFORMATION_MESSAGE, null, opts, opts[0]);
        if (c == 0) {
            sendToDevice(out, null);
        } else if (c == 1) {
            Os.open(out);
        }
    }

    // ------------------------------------------------------------------ envoi vers l'appareil (USB)

    /** Tâche en arrière-plan, puis suite dans l'interface (erreur : message). */
    private <T> void background(String what, java.util.concurrent.Callable<T> job, java.util.function.Consumer<T> then) {
        sendBtn.setEnabled(false);
        exportBtn.setEnabled(false); oneBtn.setEnabled(exportBtn.isEnabled()); kitBtn.setEnabled(dir != null);
        status.setText(what);
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return job.call(); }

            @Override
            protected void done() {
                exportBtn.setEnabled(dir != null && !listModel.isEmpty()); oneBtn.setEnabled(exportBtn.isEnabled()); kitBtn.setEnabled(dir != null);
                sendBtn.setEnabled(dir != null && outDir().isDirectory());
                T v;
                try {
                    v = get();
                } catch (Exception e) {
                    Throwable t = e.getCause() != null ? e.getCause() : e;
                    status.setText("Impossible : " + t.getMessage());
                    JOptionPane.showMessageDialog(frame, "Impossible : " + t.getMessage(), "AblejossLink",
                            JOptionPane.ERROR_MESSAGE);
                    return;
                }
                then.accept(v);
            }
        }.execute();
    }

    /** only != null : n'envoyer que ce morceau (« setlist/morceau »). */
    private void sendToDevice(final File out, final String only) {
        if (!out.isDirectory()) {
            JOptionPane.showMessageDialog(frame, "Crée d'abord le dossier pour JossLink.", "AblejossLink",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        final String adb = PrepSend.findAdb();   // sans adb : seule la MPC (réseau) est cherchée
        background("Recherche de l'appareil…", () -> PrepSend.allDevices(adb), list -> {
            List<PrepSend.Device> ok = new ArrayList<>();
            boolean unauthorized = false;
            for (PrepSend.Device d : list) {
                if (d.state.equals("device")) ok.add(d);
                else if (d.state.equals("unauthorized")) unauthorized = true;
            }
            if (ok.isEmpty()) {
                status.setText("Aucun appareil prêt.");
                JOptionPane.showMessageDialog(frame, unauthorized
                        ? "L'appareil est branché mais n'a pas encore autorisé " + Os.THIS + ".\n\n"
                        + "Déverrouille-le : à la question « Autoriser le débogage USB ? », coche "
                        + "« Toujours autoriser » puis Autoriser. Puis réessaie."
                        : "Aucun téléphone ni tablette trouvé.\n\n"
                        + "1. Branche l'appareil en USB et déverrouille-le.\n"
                        + "2. Active le « débogage USB » (une seule fois) : Paramètres → À propos du téléphone → "
                        + "Informations sur le logiciel → touche 7 fois « Numéro de version » ; puis Paramètres → "
                        + "Options de développement → Débogage USB.\n"
                        + "3. Accepte « Autoriser le débogage USB ? » sur l'appareil, puis réessaie."
                        + PrepSend.noDeviceHint(adb),
                        "AblejossLink", JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            PrepSend.Device dev = ok.get(0);
            if (ok.size() > 1) {
                Object c = JOptionPane.showInputDialog(frame, "Envoyer vers quel appareil ?", "AblejossLink",
                        JOptionPane.QUESTION_MESSAGE, null, ok.toArray(), ok.get(0));
                if (c == null) { status.setText(" "); return; }
                dev = (PrepSend.Device) c;
            }
            final PrepSend.Device d = dev;
            background("Recherche du dossier JossLink sur « " + d.label + " »…",
                    () -> PrepSend.findRoot(adb, d.serial), root -> {
                        String r = root;
                        if (r == null) {
                            int c = JOptionPane.showConfirmDialog(frame, "Pas de dossier JossLink trouvé sur « " + d.label
                                    + " ».\n\nLe créer dans « Documents/JossLink » ?\n(Dans JossLink : Config → Dossier "
                                    + "d'enregistrement → choisis ce dossier.)", "AblejossLink", JOptionPane.OK_CANCEL_OPTION);
                            if (c != JOptionPane.OK_OPTION) { status.setText(" "); return; }
                            r = PrepSend.DEFAULT_ROOT;
                        }
                        final String rr = r;
                        background("Comparaison avec « " + d.label + " »…",
                                () -> PrepSend.plan(adb, d.serial, rr, out), plan -> {
                            final java.util.Set<String> replace;
                            if (only != null) {
                                if (!plan.songFiles.containsKey(only)) {
                                    status.setText("Morceau introuvable dans le dossier pour JossLink.");
                                    return;
                                }
                                if (plan.existingSongs.contains(only) && JOptionPane.showConfirmDialog(frame,
                                        "« " + Setlist.title(only) + " » est déjà sur « " + d.label + " ».\n\n"
                                                + "Le remplacer par cette version ? Les retouches faites dans JossLink "
                                                + "sur ce morceau seront perdues.", "AblejossLink",
                                        JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
                                    status.setText(" ");
                                    return;
                                }
                                replace = java.util.Collections.singleton(only);
                            } else {
                                replace = chooseReplace(plan, d.label);
                                if (replace == null) { status.setText(" "); return; }
                            }
                            background("Envoi vers « " + d.label + " »…", () -> PrepSend.send(adb, d.serial, plan, replace,
                                    only == null ? null : replace,
                                    msg -> SwingUtilities.invokeLater(() -> status.setText("Envoi : " + msg))), res -> {
                                StringBuilder b = new StringBuilder();
                                b.append(String.format(Locale.FRENCH, "✓ Envoyé vers « %s » (%s) :\n\n", d.label,
                                        rr.replace("/sdcard/", "")));
                                b.append(String.format(Locale.FRENCH, "• %d nouveau(x) morceau(x)\n", res.added));
                                if (res.replaced > 0)
                                    b.append(String.format(Locale.FRENCH, "• %d morceau(x) remplacé(s)\n", res.replaced));
                                b.append(String.format(Locale.FRENCH, "• %d son(s)\n", res.sounds));
                                for (String n : res.setlistNotes) b.append("• ").append(n).append('\n');
                                int kept = plan.existingSongs.size() - res.replaced;
                                if (kept > 0) b.append(String.format(Locale.FRENCH,
                                        "\n%d morceau(x) déjà sur l'appareil laissé(s) tel(s) quel(s).", kept));
                                b.append("\nRien n'a été effacé sur l'appareil.\n\nDans JossLink : Load → Setlists (live)…");
                                status.setText(String.format(Locale.FRENCH, "Envoyé : %d nouveau(x), %d remplacé(s)",
                                        res.added, res.replaced));
                                JOptionPane.showMessageDialog(frame, b.toString(), "AblejossLink",
                                        JOptionPane.INFORMATION_MESSAGE);
                            });
                        });
                    });
        });
    }

    /**
     * Fenêtre avant l'envoi : les nouveaux morceaux partent, ceux déjà sur l'appareil restent tels quels
     * sauf ceux qu'on coche. Renvoie les morceaux à remplacer, ou null si annulé.
     */
    private java.util.Set<String> chooseReplace(PrepSend.Plan plan, String device) {
        java.util.Set<String> replace = new java.util.HashSet<>();
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.add(new JLabel(plan.newSongs.isEmpty() ? "Aucun nouveau morceau."
                : "Nouveaux morceaux (envoyés et ajoutés à la setlist de l'appareil) :"));
        for (String s : plan.newSongs) p.add(new JLabel("    ＋ " + Setlist.title(s)));
        List<JCheckBox> boxes = new ArrayList<>();
        if (!plan.existingSongs.isEmpty()) {
            p.add(Box.createVerticalStrut(10));
            p.add(new JLabel("<html>Déjà sur « " + device + " » : ils restent <b>tels quels</b> (tu as pu les retoucher "
                    + "dans JossLink).<br>Coche seulement ceux à <b>remplacer</b> par la version d'Ableton "
                    + "(les retouches faites dans JossLink seront perdues) :</html>"));
            for (String s : plan.existingSongs) {
                JCheckBox c = new JCheckBox(Setlist.title(s));
                c.putClientProperty("rel", s);
                boxes.add(c);
                p.add(c);
            }
        }
        JScrollPane sp = new JScrollPane(p);
        sp.setBorder(null);
        sp.setPreferredSize(new Dimension(520, Math.min(460, 60 + 24 * (plan.newSongs.size() + boxes.size()))));
        int r = JOptionPane.showConfirmDialog(frame, sp, "Envoyer vers « " + device + " »",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (r != JOptionPane.OK_OPTION) return null;
        for (JCheckBox c : boxes) if (c.isSelected()) replace.add((String) c.getClientProperty("rel"));
        return replace;
    }

    // ------------------------------------------------------------------ une ligne = un son (setlist de l'appareil)

    interface DeviceTask { void run(String adb, PrepSend.Device d, String root); }

    /** Trouve l'appareil branché et son dossier JossLink, puis lance « task » (messages d'aide sinon). */
    void withDevice(DeviceTask task) {
        final String adb = PrepSend.findAdb();   // sans adb : seule la MPC (réseau) est cherchée
        background("Recherche de l'appareil…", () -> PrepSend.allDevices(adb), list -> {
            List<PrepSend.Device> ok = new ArrayList<>();
            for (PrepSend.Device d : list) if (d.state.equals("device")) ok.add(d);
            if (ok.isEmpty()) {
                status.setText("Aucun appareil prêt.");
                JOptionPane.showMessageDialog(frame, "Aucun téléphone ni tablette prêt : branche-le en USB, "
                        + "déverrouille-le et autorise " + Os.THIS + " (débogage USB)." + PrepSend.noDeviceHint(adb), "AblejossLink",
                        JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            PrepSend.Device dev = ok.get(0);
            if (ok.size() > 1) {
                Object c = JOptionPane.showInputDialog(frame, "Quel appareil ?", "AblejossLink",
                        JOptionPane.QUESTION_MESSAGE, null, ok.toArray(), ok.get(0));
                if (c == null) { status.setText(" "); return; }
                dev = (PrepSend.Device) c;
            }
            final PrepSend.Device d = dev;
            background("Recherche du dossier JossLink sur « " + d.label + " »…",
                    () -> PrepSend.findRoot(adb, d.serial), root -> {
                        if (root == null) {
                            status.setText("Pas de dossier JossLink sur « " + d.label + " ».");
                            return;
                        }
                        task.run(adb, d, root);
                    });
        });
    }

    /** Kit standard de la setlist (une ligne = un son), gardé à côté des morceaux préparés. */
    private File kitFile() { return new File(outDir(), "kit-setlist.json"); }

    /** Ce qui a été lu sur l'appareil pour l'harmoniser. */
    private static final class DeviceSet {
        final Map<String, Song> songs = new java.util.LinkedHashMap<>();
        final List<String> missing = new ArrayList<>(), changed = new ArrayList<>();
        PrepHarmony.Plan plan;
        File backup;
        String setlistName;
    }

    private void harmonizeDevice() {
        if (dir == null) return;
        withDevice((adb, d, root) -> background("Lecture des morceaux de « " + d.label + " »…",
                () -> readDevice(adb, d.serial, root), ds -> previewHarmony(adb, d, root, ds)));
    }

    /** Récupère la setlist et ses morceaux sur l'appareil (copie de sauvegarde sur le Mac), et prépare le kit. */
    private DeviceSet readDevice(String adb, String serial, String root) throws Exception {
        DeviceSet ds = new DeviceSet();
        ds.setlistName = PrepExport.cleanName(dir.getName());
        File tmp = java.nio.file.Files.createTempDirectory("ablejoss").toFile();
        try {
            String slText;
            try {
                slText = PrepSend.pullText(adb, serial, root + "/Setlists/" + ds.setlistName + ".json", tmp);
            } catch (Exception e) {
                throw new Exception("la setlist « " + ds.setlistName + " » n'est pas sur l'appareil.");
            }
            Setlist sl = PrepSend.parseSetlist(slText);
            ds.backup = new File(outDir(), "Sauvegardes appareil/" + new java.text.SimpleDateFormat(
                    "yyyy-MM-dd HH'h'mm ss", Locale.FRENCH).format(new java.util.Date()));
            java.util.Set<String> samples = new java.util.TreeSet<>();
            for (String rel : sl.songs) {
                String text;
                try {
                    text = PrepSend.pullText(adb, serial, root + "/Morceaux/" + rel + ".json", tmp);
                } catch (Exception e) {
                    ds.missing.add(rel);
                    continue;
                }
                File b = new File(ds.backup, "Morceaux/" + rel + ".json");
                b.getParentFile().mkdirs();
                java.nio.file.Files.write(b.toPath(), text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                Song s = Song.fromJson(new org.json.JSONObject(text));
                ds.songs.put(rel, s);
                for (int r = 0; r < Kit.SIZE; r++) if (s.kit.hasSample(r)) samples.add(s.kit.samples[r]);
            }
            File sb = new File(ds.backup, "Setlists/" + ds.setlistName + ".json");
            sb.getParentFile().mkdirs();
            java.nio.file.Files.write(sb.toPath(), slText.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (ds.songs.isEmpty()) throw new Exception("aucun morceau de la setlist trouvé sur l'appareil.");
            Map<String, String> hash = PrepSend.md5s(adb, serial, root + "/Sons", samples);
            ds.plan = PrepHarmony.plan(ds.songs, PrepHarmony.SetKit.load(kitFile()), hash::get);
            for (Map.Entry<String, Song> e : ds.songs.entrySet())
                if (PrepHarmony.changes(e.getValue(), ds.plan.moves.get(e.getKey()), ds.plan.set.kit))
                    ds.changed.add(e.getKey());
            return ds;
        } finally {
            File[] fs = tmp.listFiles();
            if (fs != null) for (File f : fs) f.delete();
            tmp.delete();
        }
    }

    private void previewHarmony(String adb, PrepSend.Device d, String root, DeviceSet ds) {
        StringBuilder b = new StringBuilder();
        b.append("Kit de la setlist « ").append(ds.setlistName).append(" » : chaque son a sa ligne, ")
                .append("la même dans tous les morceaux.\n\n");
        for (String l : PrepHarmony.describe(ds.plan)) b.append(l).append('\n');
        if (!ds.plan.notes.isEmpty()) {
            b.append('\n');
            for (String n : ds.plan.notes) b.append("• ").append(n).append('\n');
        }
        b.append(String.format(Locale.FRENCH, "%n%d morceau(x) sur %d à modifier sur « %s » ", ds.changed.size(),
                ds.songs.size(), d.label)).append("(lignes déplacées, kit commun) ; les notes, les blocs et tes ")
                .append("retouches sont gardés.\n");
        for (String m : ds.missing) b.append("• absent de l'appareil, ignoré : ").append(Setlist.title(m)).append('\n');
        b.append("\nSauvegarde des morceaux de l'appareil, avant toute modification :\n")
                .append(ds.backup.getAbsolutePath()).append("\n\n")
                .append("AVANT d'appliquer : dans JossLink, enregistre ton travail.\n")
                .append("APRÈS : recharge la setlist (Load → Setlists) et n'enregistre pas un morceau qui était ouvert ")
                .append("avant ; règle une fois la table de mixage (les sons ont changé de ligne).");
        JTextArea ta = new JTextArea(b.toString());
        ta.setEditable(false);
        ta.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane sp = new JScrollPane(ta);
        sp.setPreferredSize(new Dimension(760, 520));
        if (ds.changed.isEmpty()) {
            JOptionPane.showMessageDialog(frame, sp, "Déjà harmonisée", JOptionPane.INFORMATION_MESSAGE);
            status.setText("La setlist de l'appareil est déjà harmonisée.");
            return;
        }
        Object[] opts = {"Appliquer sur « " + d.label + " »", "Annuler"};
        int c = JOptionPane.showOptionDialog(frame, sp, "Une ligne = un son", JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE, null, opts, opts[1]);
        if (c != 0) { status.setText(" "); return; }
        background("Harmonisation sur « " + d.label + " »…", () -> applyDevice(adb, d.serial, root, ds), n -> {
            status.setText(String.format(Locale.FRENCH, "Setlist harmonisée : %d morceau(x) modifié(s).", n));
            JOptionPane.showMessageDialog(frame, String.format(Locale.FRENCH,
                    "✓ %d morceau(x) harmonisé(s) sur « %s ».%n%nDans JossLink : Load → Setlists → %s, "
                            + "puis règle la table de mixage une fois : chaque réglage vaut pour toute la setlist."
                            + "%n%nSauvegarde (morceaux d'avant) :%n%s",
                    n, d.label, ds.setlistName, ds.backup.getAbsolutePath()),
                    "AblejossLink", JOptionPane.INFORMATION_MESSAGE);
        });
    }

    /** Réorganise et renvoie les morceaux modifiés ; met aussi à jour les copies du dossier pour JossLink. */
    private int applyDevice(String adb, String serial, String root, DeviceSet ds) throws Exception {
        File tmp = java.nio.file.Files.createTempDirectory("ablejoss").toFile();
        int n = 0;
        try {
            for (String rel : ds.changed) {
                Song s = ds.songs.get(rel);
                PrepHarmony.apply(s, ds.plan.moves.get(rel), ds.plan.set.kit);
                byte[] json = s.toJson().toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                File f = new File(tmp, "song" + n + ".json");
                java.nio.file.Files.write(f.toPath(), json);
                final int k = n + 1;
                SwingUtilities.invokeLater(() -> status.setText(String.format(Locale.FRENCH, "Harmonisation %d/%d · %s",
                        k, ds.changed.size(), Setlist.title(rel))));
                PrepSend.push(adb, serial, f, root + "/Morceaux/" + rel + ".json");
                File local = new File(outDir(), "Morceaux/" + rel + ".json");
                if (local.isFile()) java.nio.file.Files.write(local.toPath(), json);
                n++;
            }
            outDir().mkdirs();
            ds.plan.set.save(kitFile());
            return n;
        } finally {
            File[] fs = tmp.listFiles();
            if (fs != null) for (File f : fs) f.delete();
            tmp.delete();
        }
    }

    // ------------------------------------------------------------------ sauvegarde de l'appareil

    private File backupRoot() { return backupRoot(prefs); }

    static File backupRoot(Preferences prefs) {
        File home = new File(System.getProperty("user.home"));
        File music = new File(home, "Music");
        if (!music.isDirectory() && new File(home, "Musique").isDirectory()) music = new File(home, "Musique");
        if (!music.isDirectory()) music = home;
        return new File(prefs.get("backupDir", new File(music, "JossLink Sauvegardes").getAbsolutePath()));
    }

    /** Copie tout le dossier JossLink de l'appareil dans un dossier daté du Mac. */
    private void backupDevice() {
        withDevice((adb, d, root) -> {
            Object[] opts = {"Sauvegarder", "Autre dossier…", "Annuler"};
            int c = JOptionPane.showOptionDialog(frame, "<html>" + PrepSend.backupWhat(d) + " dans :<br><b>" + backupRoot().getAbsolutePath()
                            + "</b><br><br>Chaque sauvegarde va dans un nouveau dossier daté ; rien n'est modifié "
                            + "sur l'appareil.<br>Pense à faire Save dans JossLink avant (le morceau marqué ● n'est "
                            + "pas encore dans le dossier).</html>", "Sauvegarde de l'appareil",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, opts, opts[0]);
            if (c == 1) {
                javax.swing.JFileChooser fc = new javax.swing.JFileChooser(backupRoot().getParentFile());
                fc.setFileSelectionMode(javax.swing.JFileChooser.DIRECTORIES_ONLY);
                fc.setDialogTitle("Dossier des sauvegardes JossLink");
                if (fc.showOpenDialog(frame) != javax.swing.JFileChooser.APPROVE_OPTION) { status.setText(" "); return; }
                prefs.put("backupDir", fc.getSelectedFile().getAbsolutePath());
            } else if (c != 0) {
                status.setText(" ");
                return;
            }
            final File dest = new File(backupRoot(), new java.text.SimpleDateFormat("yyyy-MM-dd HH'h'mm",
                    Locale.FRENCH).format(new java.util.Date()) + " - " + d.label.replaceAll("[/:\\\\]", "-"));
            background("Sauvegarde de « " + d.label + " »…", () -> {
                if (PrepSend.isMpc(d.serial)) PrepSend.backupMpc(d.serial, dest);
                else PrepSend.pullDir(adb, d.serial, root, dest);
                int[] n = new int[3];
                count(dest, n);
                return n;
            }, n -> {
                status.setText(String.format(Locale.FRENCH, "Sauvegarde faite : %d fichier(s).", n[0]));
                Object[] o2 = {Os.OPEN, "OK"};
                int k = JOptionPane.showOptionDialog(frame, String.format(Locale.FRENCH,
                        "✓ « %s » est sauvegardé : %d morceau(x), %d son(s), %d fichier(s) en tout.%n%n%s",
                        d.label, n[1], n[2], n[0], dest.getAbsolutePath()), "AblejossLink",
                        JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE, null, o2, o2[0]);
                if (k == 0) {
                    Os.open(dest);
                }
            });
        });
    }

    /** n[0] = fichiers, n[1] = morceaux (Morceaux/…/*.json), n[2] = sons (Sons/…). */
    static void count(File f, int[] n) {
        File[] fs = f.listFiles();
        if (fs == null) return;
        for (File x : fs) {
            if (x.isDirectory()) { count(x, n); continue; }
            n[0]++;
            String p = x.getPath();
            String sep = File.separator;
            if (p.contains(sep + "Morceaux" + sep) && p.endsWith(".json")) n[1]++;
            if (p.contains(sep + "Sons" + sep)) n[2]++;
        }
    }
}
