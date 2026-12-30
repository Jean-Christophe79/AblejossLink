package com.drumseq.app;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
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
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

/**
 * Fenêtre principale d'AblejossLink : la setlist JossLink de l'ordinateur, la référence des morceaux.
 * On y règle les instruments de chaque morceau (et de toute la setlist), on y ajoute un morceau depuis
 * un projet Ableton, et on la synchronise avec le téléphone / la tablette.
 */
final class JossWin {
    final Preferences prefs = Preferences.userNodeForPackage(Prep.class);
    final JFrame frame = new JFrame("AblejossLink");

    JossFolder folder;
    String setlistName;
    Setlist setlist;
    /** Morceaux de la setlist, lus depuis le dossier (rel → morceau). */
    final Map<String, Song> songs = new LinkedHashMap<>();
    private String cur;
    private Song song;
    private Prep core;

    private final JLabel dirLbl = new JLabel(" ");
    private final JComboBox<String> setlistBox = new JComboBox<>();
    private final DefaultListModel<String> listModel = new DefaultListModel<>();
    private final JList<String> list = new JList<>(listModel);
    private final JLabel title = new JLabel(" ");
    private final JLabel info = new JLabel(" ");
    /** La piste audio du morceau choisi : ses sons, et le bouton pour les écouter. */
    private final JPanel audioLine = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
    private final JLabel audioText = new JLabel();
    private final JButton audioPlay = new JButton("▶ Écouter");
    private final PrepDrumSet.Player player = new PrepDrumSet.Player();
    final JLabel status = new JLabel(" ");
    private final JCheckBox usedOnly = new JCheckBox("Lignes jouées seulement", true);
    private final JCheckBox allSongs = new JCheckBox("Changer aussi les autres morceaux de la setlist", true);
    /** Pour la MPC : à l'import, chaque pad d'Ableton a sa ligne et son sample (sinon, regroupés pour la boîte à rythme). */
    final JCheckBox mpcPads = new JCheckBox("Pour la MPC : un sample par pad");
    private final InstModel model = new InstModel();
    private final JTable table = new JTable(model) {
        @Override
        public String getToolTipText(java.awt.event.MouseEvent e) {
            int i = rowAtPoint(e.getPoint()), c = columnAtPoint(e.getPoint());
            if (i < 0 || c < 0 || convertColumnIndexToModel(c) != 3 || song == null) return null;
            int r = (Integer) model.getValueAt(convertRowIndexToModel(i), 0) - 1;
            return song.kit.hasSample(r) ? "Fichier : Sons/" + song.kit.samples[r] : null;
        }
    };
    private final List<JButton> needFolder = new ArrayList<>();
    private boolean filling;

    static void start(File dir) {
        SwingUtilities.invokeLater(() -> new JossWin().show(dir));
    }

    private JButton button(String text, String tip, Runnable r, boolean folderNeeded) {
        JButton b = new JButton(text);
        if (tip != null) b.setToolTipText(tip);
        b.addActionListener(e -> r.run());
        if (folderNeeded) needFolder.add(b);
        return b;
    }

    private void show(File start) {
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setLayout(new BorderLayout(8, 8));
        frame.getRootPane().setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        // --- haut : le dossier JossLink et la setlist
        JPanel top = new JPanel(new BorderLayout(8, 4));
        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        row1.add(button("Ouvrir une setlist…", "Ouvre une setlist du Mac : son dossier (celui qui contient Morceaux, "
                + "Sons et Setlists, comme le dossier JossLink de l'appareil)", this::chooseFolder, false));
        row1.add(button("Nouvelle setlist…", "Crée une setlist vide, dans un nouveau dossier à l'endroit de ton choix "
                + "ou à côté de la setlist ouverte ; ajoute ensuite ses morceaux depuis Ableton", this::newSetlist, false));
        row1.add(new JLabel("  "));
        row1.add(new JLabel("Setlist :"));
        row1.add(setlistBox);
        setlistBox.setFont(setlistBox.getFont().deriveFont(Font.BOLD));
        setlistBox.addActionListener(e -> {
            if (filling) return;
            Object o = setlistBox.getSelectedItem();
            if (o != null && !o.equals(setlistName)) openSetlist((String) o, null);
        });
        mpcPads.setSelected(prefs.getBoolean("mpcPads", true));
        mpcPads.setToolTipText("<html>À l'ajout ou au changement d'import d'un morceau : chaque pad du Drum Rack d'Ableton "
                + "a sa propre ligne et son propre sample<br>(la MPC n'a pas de boîte à rythme). Décoché : les pads "
                + "sont regroupés sur les instruments de la boîte à rythme, comme avant.</html>");
        mpcPads.addActionListener(e -> prefs.putBoolean("mpcPads", mpcPads.isSelected()));
        row1.add(new JLabel("  "));
        row1.add(mpcPads);
        top.add(row1, BorderLayout.NORTH);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        JButton sync = button("Synchroniser avec l'appareil…", "Met les mêmes morceaux sur " + Os.THE + " et sur le "
                + "téléphone / la tablette : ce qui a changé d'un côté passe de l'autre ; si un morceau a changé des deux "
                + "côtés, tu choisis (par défaut la version de l'appareil est gardée)", () -> PrepSync.run(this), true);
        sync.setFont(sync.getFont().deriveFont(Font.BOLD));
        right.add(button("Récupérer une setlist de l'appareil…", "Recrée sur " + Os.THE + " une setlist du téléphone / "
                + "de la tablette (morceaux, sons, ordre), à l'endroit de ton choix", this::fetchSetlist, false));
        right.add(sync);
        JButton group = button("Envoyer dans un groupe de la MPC…", "Toute la setlist dans un groupe de la MPC : ses morceaux y partagent "
                + "un seul DrumSet, chaque son à sa place habituelle ; rien n'est remplacé sans ton accord", () -> PrepGroupWin.run(this), true);
        group.setFont(group.getFont().deriveFont(Font.BOLD));
        right.add(group);
        right.add(button("Récupérer un morceau de la MPC vers Ableton…", "Un morceau fait sur la MPC devient un nouveau projet Ableton : "
                + "tempo, clips, notes, samples dans un Drum Rack, et le son de la basse et du synthé", () -> PrepLiveWin.run(this), false));
        right.add(button("Banque de sons…", "Tes sons de base (un dossier par machine : TR-626, CR78…) envoyés sur "
                + "l'appareil : JossLink les propose en premier quand tu choisis un sample", () -> PrepBank.open(this), false));
        right.add(button("Sauvegarder l'appareil…", "Copie tout le dossier JossLink de l'appareil (pour une MPC : tout son "
                + "travail, projets, clips, samples et réglages compris) dans un dossier daté sur " + Os.THE, this::backupDevice, false));

        dirLbl.setForeground(Color.GRAY);
        JPanel row2 = new JPanel(new BorderLayout(8, 0));
        row2.add(dirLbl, BorderLayout.CENTER);
        row2.add(right, BorderLayout.EAST);
        top.add(row2, BorderLayout.SOUTH);
        frame.add(top, BorderLayout.NORTH);

        // --- gauche : les morceaux de la setlist
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean foc) {
                String rel = (String) v;
                String mark = folder == null ? "" : !folder.exists(rel) ? "✗" : folder.mark(rel);
                super.getListCellRendererComponent(l, (i + 1) + ".  " + Setlist.title(rel)
                        + (mark.isEmpty() ? "" : "   " + mark), i, sel, foc);
                if (!sel && mark.equals("✗")) setForeground(new Color(0xC62828));
                else if (!sel && !mark.isEmpty()) setForeground(new Color(0xB26A00));
                setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
                return this;
            }
        });
        list.addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) select(list.getSelectedValue()); });
        JPanel left = new JPanel(new BorderLayout(4, 4));
        left.add(new JScrollPane(list), BorderLayout.CENTER);
        JPanel lb = new JPanel(new java.awt.GridLayout(0, 1, 0, 4));
        JPanel moves = new JPanel(new java.awt.GridLayout(1, 2, 4, 0));
        moves.add(button("▲", "Monter le morceau dans la setlist", () -> move(-1), true));
        moves.add(button("▼", "Descendre le morceau dans la setlist", () -> move(1), true));
        lb.add(moves);
        JPanel edits = new JPanel(new java.awt.GridLayout(1, 2, 4, 0));
        edits.add(button("Renommer…", "Change le nom du morceau (renommé aussi sur l'appareil à la prochaine synchro)",
                this::renameSong, true));
        edits.add(button("Retirer", "Retire le morceau de la setlist (son fichier est gardé)", this::removeSong, true));
        lb.add(edits);
        lb.add(button("Changer l'import (Session / Arrangement…)", "Rouvre les choix d'import du morceau choisi : "
                + "Arrangement et / ou Session, découpage, instruments. Il est reconverti depuis son projet Ableton.",
                this::reimportSong, true));
        JButton add = button("Ajouter un morceau depuis Ableton…", "Convertit un projet Ableton (.als) et l'ajoute à la "
                + "setlist, ses instruments calés sur ceux de la setlist (tu choisis avant de créer)",
                () -> PrepImport.run(this), true);
        add.setFont(add.getFont().deriveFont(Font.BOLD));
        lb.add(add);
        JLabel legend = new JLabel("<html><small>● modifié sur " + Os.THE + " depuis la dernière synchro · "
                + "+ jamais synchronisé · ✗ fichier absent</small></html>");
        legend.setForeground(Color.GRAY);
        lb.add(legend);
        left.add(lb, BorderLayout.SOUTH);
        left.setPreferredSize(new Dimension(300, 400));

        // --- droite : les instruments du morceau choisi
        JPanel main = new JPanel(new BorderLayout(6, 6));
        JPanel head = new JPanel(new BorderLayout(4, 2));
        title.setFont(title.getFont().deriveFont(Font.BOLD, 16f));
        head.add(title, BorderLayout.NORTH);
        JPanel infos = new JPanel(new BorderLayout());
        infos.add(info, BorderLayout.NORTH);
        audioLine.add(audioText);
        audioLine.add(audioPlay);
        infos.add(audioLine, BorderLayout.SOUTH);
        head.add(infos, BorderLayout.CENTER);
        audioPlay.addActionListener(e -> listen());
        new javax.swing.Timer(400, e -> audioPlay.setText(player.playing() ? "■ Arrêter" : "▶ Écouter")).start();
        Runtime.getRuntime().addShutdownHook(new Thread(player::stop));
        JPanel opts = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        opts.add(usedOnly);
        allSongs.setToolTipText("Un réglage changé (nom, note, joué par…) va aussi dans les autres morceaux, sur la même "
                + "ligne, quand elle y joue le même son ou n'y joue pas ; un échange de lignes est fait dans tous les morceaux");
        opts.add(allSongs);
        row1.add(new JLabel("   Boîte à rythme :"));
        for (String n : DrumMaps.names()) machineBox.addItem(n);
        machineBox.setToolTipText("La boîte à rythme jouée en MIDI par toute la setlist : les notes de chaque ligne "
                + "affichent le nom de son instrument sur cette machine");
        machineBox.addActionListener(e -> { if (!filling) setMachine((String) machineBox.getSelectedItem()); });
        row1.add(machineBox);
        head.add(opts, BorderLayout.SOUTH);
        usedOnly.addActionListener(e -> model.refresh());
        main.add(head, BorderLayout.NORTH);

        table.setRowHeight(24);
        table.getTableHeader().setReorderingAllowed(false);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        int[] w = {45, 170, 190, 250, 160, 50, 190};
        for (int i = 0; i < w.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(w[i]);
        table.getColumnModel().getColumn(4).setCellEditor(new DefaultCellEditor(new JComboBox<>(new String[]{BY_SAMPLE, BY_MIDI})));
        table.getColumnModel().getColumn(2).setCellEditor(new DefaultCellEditor(new JComboBox<String>()) {
            @Override
            public Component getTableCellEditorComponent(JTable t, Object value, boolean sel, int row, int col) {
                @SuppressWarnings("unchecked")
                JComboBox<String> cb = (JComboBox<String>) getComponent();
                cb.removeAllItems();
                cb.setMaximumRowCount(24);
                cb.addItem(NO_NOTE);
                int cur = song.kit.notes[model.rows.get(row)];
                boolean has = cur < 0;
                for (int n : DrumMaps.sounds(song.kit.name).keySet()) {
                    if (n == cur) has = true;
                    cb.addItem(noteLabel(song.kit, n));
                }
                if (!has) cb.addItem(noteLabel(song.kit, cur));
                cb.setSelectedItem(value);
                return cb;
            }
        });
        DefaultTableCellRenderer grey = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
                super.getTableCellRendererComponent(t, v, sel, foc, r, c);
                setToolTipText(String.valueOf(v));
                if (!sel) setForeground(model.hitsAt(r) == 0 ? Color.GRAY : String.valueOf(v).startsWith("⚠")
                        ? new Color(0xB26A00) : t.getForeground());
                return this;
            }
        };
        for (int i = 0; i < w.length; i++) table.getColumnModel().getColumn(i).setCellRenderer(grey);
        main.add(new JScrollPane(table), BorderLayout.CENTER);
        JPanel tb = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        tb.add(button("Échanger avec la ligne…", "Échange la ligne choisie avec une autre : les coups suivent leur "
                + "instrument (HH Open ↔ HH Closed…)", this::swap, true));
        tb.add(button("Une ligne = un son (toute la setlist)…", "Chaque son prend la même ligne dans tous les morceaux "
                + "de la setlist : la table de mixage de JossLink se règle une fois pour toutes", this::harmonize, true));
        tb.add(button("Importer un DrumSet…", "<html>Une batterie complète dans un .zip : un son par pad, nommé "
                + "PAD1_Kick.wav, PAD2_Snare.wav…<br>Tu choisis quel pad remplace chaque instrument, pour toute la "
                + "setlist.</html>", () -> PrepDrumSet.run(this), true));
        main.add(tb, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, main);
        split.setDividerLocation(310);
        frame.add(split, BorderLayout.CENTER);

        // --- bas
        JPanel bottom = new JPanel(new BorderLayout(8, 0));
        bottom.add(status, BorderLayout.CENTER);
        bottom.add(button("Créer une setlist depuis un dossier Ableton…", "L'ancienne fenêtre : convertit d'un coup "
                + "tout un dossier de projets Ableton en une nouvelle setlist JossLink", this::oldWindow, false),
                BorderLayout.EAST);
        frame.add(bottom, BorderLayout.SOUTH);

        java.awt.Rectangle scr = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        frame.setSize(Math.min(1200, scr.width), Math.min(760, scr.height));
        try {
            java.net.URL logo = Prep.class.getResource("/logo.png");
            if (logo != null) frame.setIconImage(javax.imageio.ImageIO.read(logo));
        } catch (Exception ignored) {
        }
        frame.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowActivated(java.awt.event.WindowEvent e) { reloadIfChanged(); }
        });
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);

        File d = start != null && JossFolder.looksLike(start) ? start : defaultFolder();
        if (d != null) openFolder(d);
        else {
            dirLbl.setText("Aucun dossier JossLink ouvert : « Ouvrir un dossier JossLink… », ou crée une setlist depuis "
                    + "un dossier Ableton.");
            enable();
        }
    }

    private File defaultFolder() {
        String p = prefs.get("jossDir", null);
        if (p != null && JossFolder.looksLike(new File(p))) return new File(p);
        String a = prefs.get("dir", null); // dossier Ableton de l'ancienne fenêtre → son dossier pour JossLink
        if (a != null) {
            File o = new File(new File(a).getParentFile(), new File(a).getName() + " - pour JossLink");
            if (JossFolder.looksLike(o)) return o;
        }
        return null;
    }

    static final String NO_NOTE = "— aucune (sample seul)";
    private final JComboBox<String> machineBox = new JComboBox<>();

    /** « 42 · Closed Hi-Hat » : la note et le nom de son instrument sur la boîte à rythme du kit. */
    static String noteLabel(Kit k, int n) {
        if (n < 0) return NO_NOTE;
        String s = DrumMaps.sounds(k.name).get(n);
        return n + " · " + (s != null ? s : Kit.noteName(n));
    }

    /** La boîte à rythme de la setlist : celle de la plupart des morceaux. */
    String machine() {
        Map<String, Integer> c = new java.util.HashMap<>();
        for (Song s : songs.values()) c.merge(DrumMaps.machine(s.kit.name).name, 1, Integer::sum);
        String best = DrumMaps.MACHINES[0].name;
        int n = -1;
        for (Map.Entry<String, Integer> e : c.entrySet()) if (e.getValue() > n) { n = e.getValue(); best = e.getKey(); }
        return best;
    }

    private void showMachine() {
        filling = true;
        machineBox.setSelectedItem(machine());
        filling = false;
    }

    /** Toute la setlist passe sur une autre boîte à rythme (option : les notes restées par défaut suivent la machine). */
    private void setMachine(String name) {
        if (songs.isEmpty() || name == null || name.equals(machine())) return;
        Object[] o = {"Adapter les notes", "Garder les notes", "Annuler"};
        int c = JOptionPane.showOptionDialog(frame, "Toute la setlist « " + setlistName + " » joue sur « " + name + " » ?\n\n"
                        + "« Adapter les notes » : chaque ligne encore sur la note par défaut de l'ancienne machine prend celle "
                        + "de la nouvelle (le Kick reste le Kick…) ; les notes réglées à la main sont gardées.\n"
                        + "« Garder les notes » : seuls les noms affichés changent.",
                "Boîte à rythme", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, o, o[0]);
        if (c != 0 && c != 1) { showMachine(); return; }
        final boolean adapt = c == 0;
        final DrumMaps.Machine to = DrumMaps.machine(name);
        Consumer<Kit> change = k -> {
            DrumMaps.Machine from = DrumMaps.machine(k.name);
            if (adapt) for (int r = 0; r < Kit.SIZE; r++)
                if (k.notes[r] == from.notes[r] && to.notes[r] >= 0) k.notes[r] = to.notes[r];
            k.name = to.name;
        };
        List<String> touched = new ArrayList<>(songs.keySet());
        for (Song s : songs.values()) applyKit(s, change);
        updateSetKit(sk -> change.accept(sk.kit));
        if (saveAll(touched)) status.setText("Setlist sur « " + name + " » : " + touched.size()
                + " morceau(x) enregistrés (à synchroniser avec l'appareil).");
        select(cur);
    }

    private void enable() {
        for (JButton b : needFolder) b.setEnabled(folder != null && setlist != null);
    }

    // ------------------------------------------------------------------ dossier et setlist

    private void chooseFolder() {
        File start = folder != null ? folder.dir.getParentFile() : new File(System.getProperty("user.home"));
        File d = Os.chooseDir(frame, "Dossier de la setlist (celui qui contient Morceaux, Sons et Setlists)", start);
        if (d == null) return;
        // choisi un sous-dossier (Setlists, Morceaux/…) : on remonte jusqu'au dossier de la setlist
        for (File x = d; x != null && !JossFolder.looksLike(d); x = x.getParentFile()) if (JossFolder.looksLike(x)) d = x;
        if (!JossFolder.looksLike(d)) {
            JOptionPane.showMessageDialog(frame, "Ce dossier n'a ni « Morceaux » ni « Setlists » : ce n'est pas le dossier "
                    + "d'une setlist JossLink.\nPour en commencer une : « Nouvelle setlist… ».", "AblejossLink",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        openFolder(d);
    }

    /** Nouvelle setlist vide : dans un nouveau dossier (emplacement au choix), ou à côté de la setlist ouverte. */
    private void newSetlist() {
        JTextField name = new JTextField(22);
        String sl = createSetlist("Nouvelle setlist", name, name::getText);
        if (sl != null) status.setText("Setlist « " + sl + " » créée dans " + folder.dir.getAbsolutePath()
                + " : ajoute ses morceaux avec « Ajouter un morceau depuis Ableton… ».");
    }

    /** Récupère une setlist de l'appareil : dossier vide de même nom sur l'ordinateur, puis synchronisation. */
    private void fetchSetlist() {
        withDevice((adb, d, root) -> work("Lecture des setlists de « " + d.label + " »…",
                () -> PrepSend.listNames(adb, d.serial, root + "/Setlists", ".json"), names -> {
                    status.setText(" ");
                    if (names.isEmpty()) {
                        error("Il n'y a aucune setlist sur « " + d.label + " ».");
                        return;
                    }
                    List<String> l = new ArrayList<>(names);
                    java.util.Collections.sort(l, String.CASE_INSENSITIVE_ORDER);
                    JComboBox<String> box = new JComboBox<>(l.toArray(new String[0]));
                    String sl = createSetlist("Récupérer une setlist de « " + d.label + " »", box,
                            () -> (String) box.getSelectedItem());
                    if (sl == null) return;
                    work("Comparaison avec « " + d.label + " »…", () -> PrepSync.compare(folder, adb, d, root),
                            pl -> PrepSync.dialog(this, pl));
                }));
    }

    /** Demande le nom (champ « nameComp ») et l'emplacement, crée le dossier et la setlist vide, et l'ouvre. */
    private String createSetlist(String title, javax.swing.JComponent nameComp, java.util.function.Supplier<String> nameOf) {
        javax.swing.JRadioButton own = new javax.swing.JRadioButton("Dans un nouveau dossier du même nom, sur " + Os.THE + " :", true);
        javax.swing.JRadioButton here = new javax.swing.JRadioButton(folder == null ? "Dans le dossier déjà ouvert"
                : "Dans le dossier déjà ouvert « " + folder.dir.getName() + " », avec ses autres setlists");
        here.setEnabled(folder != null);
        // déjà une setlist de ce nom dans le dossier ouvert : impossible d'y en mettre une deuxième
        Runnable check = () -> {
            String x = nameOf.get();
            boolean dup = folder != null && x != null && folder.setlistNames().contains(PrepExport.cleanName(x.trim()));
            here.setEnabled(folder != null && !dup);
            if (dup && here.isSelected()) own.setSelected(true);
            here.setToolTipText(dup ? "Ce dossier a déjà une setlist de ce nom" : null);
        };
        if (nameComp instanceof JComboBox) ((JComboBox<?>) nameComp).addActionListener(e -> check.run());
        check.run();
        javax.swing.ButtonGroup g = new javax.swing.ButtonGroup();
        g.add(own);
        g.add(here);
        final File[] where = {folder != null ? folder.dir.getParentFile() : Prep.backupRoot(prefs).getParentFile()};
        JLabel whereLbl = new JLabel();
        java.util.function.Consumer<File> showWhere = d -> {
            String nm = nameOf.get() == null ? "" : PrepExport.cleanName(nameOf.get().trim());
            String t = new File(d, nm.isEmpty() ? "…" : nm).getAbsolutePath(), h = System.getProperty("user.home");
            if (t.startsWith(h)) t = "~" + t.substring(h.length());
            if (t.length() > 55) t = "…" + t.substring(t.length() - 54);
            whereLbl.setText(t);
            whereLbl.setToolTipText(new File(d, nm).getAbsolutePath());
        };
        showWhere.accept(where[0]);
        // le dossier porte toujours le nom de la setlist : le chemin affiché suit le nom tapé ou choisi
        if (nameComp instanceof JComboBox) ((JComboBox<?>) nameComp).addActionListener(e -> showWhere.accept(where[0]));
        if (nameComp instanceof JTextField) ((JTextField) nameComp).getDocument().addDocumentListener(
                new javax.swing.event.DocumentListener() {
                    public void insertUpdate(javax.swing.event.DocumentEvent e) { showWhere.accept(where[0]); }
                    public void removeUpdate(javax.swing.event.DocumentEvent e) { showWhere.accept(where[0]); }
                    public void changedUpdate(javax.swing.event.DocumentEvent e) { showWhere.accept(where[0]); }
                });
        JButton pick = new JButton("Choisir l'emplacement…");
        pick.addActionListener(e -> {
            File d = Os.chooseDir(frame, "Où créer le dossier de la setlist", where[0]);
            if (d != null) { where[0] = d; showWhere.accept(d); own.setSelected(true); }
        });
        JPanel p = new JPanel(new java.awt.GridLayout(0, 1, 0, 6));
        JPanel n = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        n.add(new JLabel("Nom de la setlist :"));
        n.add(nameComp);
        p.add(n);
        p.add(own);
        JPanel w = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        w.add(new JLabel("      "));
        w.add(whereLbl);
        w.add(pick);
        p.add(w);
        p.add(here);
        if (JOptionPane.showConfirmDialog(frame, p, title, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return null;
        String sl = PrepExport.cleanName(nameOf.get() == null ? "" : nameOf.get().trim());
        if (sl.isEmpty()) return null;
        File dir = here.isSelected() ? folder.dir : new File(where[0], sl);
        if (!here.isSelected() && dir.exists()) {
            error("Il y a déjà un dossier « " + dir.getName() + " » à cet endroit : choisis un autre emplacement.");
            return null;
        }
        JossFolder f = new JossFolder(dir);
        if (f.setlistNames().contains(sl) || f.setlistFile(sl).exists()) {
            error("Il y a déjà une setlist « " + sl + " » dans ce dossier.");
            return null;
        }
        try {
            new File(dir, "Morceaux/" + sl).mkdirs();
            new File(dir, "Sons").mkdirs();
            Setlist s = new Setlist();
            s.name = sl;
            s.chain = false;
            f.saveSetlist(s);
        } catch (Exception e) {
            error("Création impossible : " + e.getMessage());
            return null;
        }
        if (!here.isSelected()) openFolder(dir);
        else folder = f;
        openFolderSetlist(sl);
        return sl;
    }

    private void openFolderSetlist(String sl) {
        filling = true;
        setlistBox.removeAllItems();
        for (String x : folder.setlistNames()) setlistBox.addItem(x);
        filling = false;
        openSetlist(sl, null);
    }

    private void reimportSong() {
        int i = list.getSelectedIndex();
        if (i < 0) { error("Choisis d'abord un morceau dans la liste."); return; }
        PrepImport.reopen(this, setlist.songs.get(i));
    }

    private void renameSong() {
        int i = list.getSelectedIndex();
        if (i < 0) return;
        String rel = setlist.songs.get(i);
        if (!folder.exists(rel)) return;
        Object v = JOptionPane.showInputDialog(frame, "Nouveau nom de « " + Setlist.title(rel) + " » :", "Renommer",
                JOptionPane.PLAIN_MESSAGE, null, null, Setlist.title(rel));
        if (v == null) return;
        String t = PrepExport.cleanName(v.toString().trim());
        if (t.isEmpty() || t.equals(Setlist.title(rel))) return;
        String to = (rel.contains("/") ? rel.substring(0, rel.lastIndexOf('/') + 1) : "") + t;
        if (folder.exists(to)) {
            error("Il y a déjà un morceau « " + t + " » dans ce dossier.");
            return;
        }
        try {
            folder.rename(rel, to);
        } catch (Exception e) {
            error("Renommage impossible : " + e.getMessage());
            return;
        }
        PrepImport.renamed(folder, rel, to);
        cur = to;
        openSetlist(setlistName, to);
        status.setText("« " + Setlist.title(rel) + " » renommé en « " + t + " »" + (folder.renamed.containsValue(to)
                ? " : il sera aussi renommé sur l'appareil à la prochaine synchro." : "."));
    }

    void openFolder(File d) {
        folder = new JossFolder(d);
        prefs.put("jossDir", d.getAbsolutePath());
        dirLbl.setText(d.getAbsolutePath() + (folder.lastSync > 0 ? "   ·   dernière synchro : "
                + new java.text.SimpleDateFormat("dd/MM HH:mm", Locale.FRENCH).format(new java.util.Date(folder.lastSync))
                + " avec « " + folder.lastDevice + " »" : "   ·   jamais synchronisé"));
        List<String> names = folder.setlistNames();
        filling = true;
        setlistBox.removeAllItems();
        for (String n : names) setlistBox.addItem(n);
        filling = false;
        if (names.isEmpty()) {
            setlist = null;
            listModel.clear();
            status.setText("Aucune setlist dans ce dossier.");
            enable();
            return;
        }
        String pref = prefs.get(setlistKey(d), names.get(0));
        if (!names.contains(pref)) pref = names.get(0);
        openSetlist(pref, null);
    }

    /** Lit la setlist et ses morceaux ; « keep » = morceau à choisir ensuite. */
    /** Titres de tous les morceaux du dossier : préfixes à enlever des noms de sons. */
    static final java.util.Set<String> songTitles = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private void collectTitles(File d) {
        File[] l = d.listFiles();
        if (l == null) return;
        for (File x : l) {
            if (x.isDirectory()) collectTitles(x);
            else if (x.getName().endsWith(".json")) songTitles.add(x.getName().substring(0, x.getName().length() - 5));
        }
    }

    /**
     * Nom à afficher d'un son : celui du sample, sans le nom du morceau devant (« 02_Reveille toi - Kick.flac » →
     * « Kick »). Son importé dans JossLink (« A mon enterrement (3).flac ») : le nom de l'instrument.
     */
    /** Titre d'un morceau, avec ou sans son numéro (« 04_Fist fuck » = « Fist fuck »). */
    private static boolean isSongTitle(String t, java.util.Set<String> songTitles) {
        String b = t.replaceFirst("^\\d{1,3}_", "");
        for (String x : songTitles) if (x.equals(t) || x.replaceFirst("^\\d{1,3}_", "").equals(b)) return true;
        return false;
    }

    static String sampleLabel(String file, String rowName) { return sampleLabel(file, rowName, songTitles); }

    static String sampleLabel(String file, String rowName, java.util.Set<String> songTitles) {
        String set = DrumSet.labelOf(file); // « MonSet - PAD05_Clap.flac » → « Clap »
        if (set != null) return set;
        String n = file;
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        for (int i = n.indexOf(" - "); i >= 0; i = n.indexOf(" - ", i + 1)) {
            String pre = n.substring(0, i);
            // le nom d'un morceau devant : connu ici, ou numéroté (« 05_Dans le cul de manu - Conga Low »)
            if (i + 3 < n.length() && (isSongTitle(pre, songTitles) || pre.matches("\\d{1,3}_.*")))
                return n.substring(i + 3);
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(.*) \\(\\d+\\)").matcher(n);
        boolean song = isSongTitle(n, songTitles) || (m.matches() && isSongTitle(m.group(1), songTitles));
        if (song && rowName != null && !rowName.trim().isEmpty()) return rowName.trim();
        return n;
    }

    void openSetlist(String name, String keep) {
        songTitles.clear();
        if (folder != null) collectTitles(new File(folder.dir, "Morceaux"));
        try {
            setlistName = name;
            setlist = folder.setlist(name);
            prefs.put(setlistKey(folder.dir), name);
            filling = true;
            setlistBox.setSelectedItem(name);
            filling = false;
            frame.setTitle("AblejossLink — setlist « " + name + " »");
            songs.clear();
            List<String> bad = new ArrayList<>();
            for (String rel : setlist.songs) {
                if (!folder.exists(rel)) continue;
                try {
                    songs.put(rel, folder.load(rel));
                } catch (Exception e) {
                    bad.add(Setlist.title(rel));
                }
            }
            String sel = keep != null ? keep : cur;
            listModel.clear();
            for (String rel : setlist.songs) listModel.addElement(rel);
            stamp = folderStamp();
            showMachine();
            int i = sel != null ? setlist.songs.indexOf(sel) : -1;
            list.setSelectedIndex(i >= 0 ? i : setlist.songs.isEmpty() ? -1 : 0);
            if (list.getSelectedIndex() < 0) select(null);
            status.setText(setlist.songs.size() + " morceau(x)" + (bad.isEmpty() ? "" : " · illisible(s) : "
                    + String.join(", ", bad)));
        } catch (Exception e) {
            status.setText("Setlist illisible : " + e.getMessage());
        }
        enable();
    }

    /** Clé de la dernière setlist ouverte d'un dossier (les clés des préférences Java font 80 caractères au plus). */
    private static String setlistKey(File d) {
        return "setlist." + Integer.toHexString(d.getAbsolutePath().hashCode());
    }

    private long stamp;

    /** Date du dernier changement dans le dossier (morceaux, setlists). */
    private long folderStamp() {
        if (folder == null) return 0;
        long m = 0;
        for (String sub : new String[]{"Morceaux", "Setlists"}) m = Math.max(m, newest(new File(folder.dir, sub)));
        return m;
    }

    private static long newest(File f) {
        long m = f.lastModified();
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) m = Math.max(m, newest(x));
        return m;
    }

    /** Retour dans la fenêtre : relit si les fichiers ont changé ailleurs (ancienne fenêtre, Finder…). */
    private void reloadIfChanged() {
        if (folder == null || table.isEditing()) return;
        if (folderStamp() != stamp) {
            File d = folder.dir;
            String keep = cur;
            folder = new JossFolder(d);
            if (setlistName != null && folder.setlistNames().contains(setlistName)) openSetlist(setlistName, keep);
            else openFolder(d);
        }
    }

    void refreshMarks() {
        stamp = folderStamp();
        list.repaint();
    }

    private void saveSetlist() {
        try {
            folder.saveSetlist(setlist);
            refreshMarks();
        } catch (Exception e) {
            error("Setlist non enregistrée : " + e.getMessage());
        }
    }

    private void move(int d) {
        int i = list.getSelectedIndex(), j = i + d;
        if (i < 0 || j < 0 || j >= setlist.songs.size()) return;
        String s = setlist.songs.remove(i);
        setlist.songs.add(j, s);
        listModel.remove(i);
        listModel.add(j, s);
        list.setSelectedIndex(j);
        saveSetlist();
    }

    private void removeSong() {
        int i = list.getSelectedIndex();
        if (i < 0) return;
        String rel = setlist.songs.get(i);
        if (JOptionPane.showConfirmDialog(frame, "Retirer « " + Setlist.title(rel) + " » de la setlist « " + setlistName
                        + " » ?\n(Son fichier est gardé dans Morceaux. À la prochaine synchro, il sera aussi retiré de "
                        + "la setlist de l'appareil.)", "Retirer", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION)
            return;
        setlist.songs.remove(i);
        songs.remove(rel);
        listModel.remove(i);
        list.setSelectedIndex(Math.min(i, listModel.size() - 1));
        saveSetlist();
    }

    // ------------------------------------------------------------------ morceau choisi

    /** Lignes du morceau affiché dont le sample d'Ableton est protégé. */
    private boolean[] protRows = new boolean[Kit.SIZE];

    private void select(String rel) {
        if (table.isEditing()) table.getCellEditor().stopCellEditing();
        if (!java.util.Objects.equals(cur, rel)) player.stop();
        cur = rel;
        song = rel == null ? null : songs.get(rel);
        protRows = PrepImport.protectedRows(folder, rel);
        if (song == null) {
            title.setText(rel == null ? " " : Setlist.title(rel));
            info.setText(rel == null ? " " : "Fichier absent " + Os.OF_THE + " : il sera récupéré à la prochaine synchro "
                    + "s'il est sur l'appareil.");
        } else {
            title.setText(Setlist.title(rel));
            int used = 0;
            for (int h : PrepHarmony.hits(song)) if (h > 0) used++;
            info.setText(String.format(Locale.FRENCH, "%d BPM · %d séquence(s) · %s · %d instrument(s) joué(s) · canal MIDI %d · " + DrumMaps.machine(song.kit.name).name,
                    song.bpm, song.sequences.size(), song.arrangement.isEmpty() ? "mode session"
                            : song.arrangement.size() + " bloc(s) d'arrangement", used,
                    song.kit.channel));
        }
        audioText.setText(song == null ? " " : audioText(song));
        audioPlay.setVisible(Os.MAC && song != null && !song.clips.isEmpty());
        model.refresh();
    }

    /** « ♪ Piste audio : Utopie (2:42), dès le début du morceau ». */
    private String audioText(Song s) {
        if (s.clips.isEmpty()) return "♪ Pas de piste audio";
        StringBuilder b = new StringBuilder("♪ Piste audio : ");
        for (int i = 0; i < s.clips.size() && i < 3; i++) {
            Song.AudioClip c = s.clips.get(i);
            File f = new File(folder.sons(), c.file);
            double len = seconds(f);
            b.append(i > 0 ? " ; " : "").append(c.file.replaceAll("\\.[^.]*$", ""));
            if (!f.isFile()) b.append(" (⚠ fichier absent)");
            else if (len > 0) b.append(" (").append(Song.time(len)).append(")");
            b.append(c.start == 0 ? ", dès le début du morceau" : ", à " + Song.time(s.seconds(c.start)));
        }
        if (s.clips.size() > 3) b.append(" ; et ").append(s.clips.size() - 3).append(" autre(s)");
        return b.append("   ").toString();
    }

    /** Durée d'un fichier FLAC, d'après son en-tête (0 : inconnue). */
    static double seconds(File f) {
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f))) {
            byte[] h = new byte[26];
            in.readFully(h);
            if (h[0] != 'f' || h[1] != 'L' || h[2] != 'a' || h[3] != 'C' || (h[4] & 127) != 0) return 0;
            int rate = (h[18] & 255) << 12 | (h[19] & 255) << 4 | (h[20] & 255) >> 4;
            long n = (long) (h[21] & 15) << 32 | (h[22] & 255L) << 24 | (h[23] & 255) << 16 | (h[24] & 255) << 8 | h[25] & 255;
            return rate == 0 ? 0 : n / (double) rate;
        } catch (java.io.IOException e) {
            return 0;
        }
    }

    /** Écoute la piste audio (un menu s'il y a plusieurs sons) ; un second clic l'arrête. */
    private void listen() {
        if (player.playing()) { player.stop(); return; }
        if (song == null || song.clips.isEmpty()) return;
        if (song.clips.size() == 1) { player.play(new File(folder.sons(), song.clips.get(0).file)); return; }
        javax.swing.JPopupMenu pm = new javax.swing.JPopupMenu();
        for (Song.AudioClip c : song.clips) {
            javax.swing.JMenuItem it = new javax.swing.JMenuItem(Song.time(song.seconds(c.start)) + "  " + c.file.replaceAll("\\.[^.]*$", ""));
            it.addActionListener(e -> player.play(new File(folder.sons(), c.file)));
            pm.add(it);
        }
        pm.show(audioPlay, 0, audioPlay.getHeight());
    }

    /** Identité du son de la ligne r d'un morceau (contenu du sample, sinon note, sinon nom). */
    String identity(Song s, int r) { return PrepHarmony.identity(s.kit, r, folder::soundMd5); }

    static final String BY_SAMPLE = "le sample", BY_MIDI = "la boîte à rythme (si MIDI)";

    private final class InstModel extends AbstractTableModel {
        private final String[] cols = {"Ligne", "Nom", "Note → boîte à rythme", "Sample", "Joué par", "Coups", "Dans la setlist"};
        final List<Integer> rows = new ArrayList<>();
        int[] hits = new int[Kit.SIZE];
        final String[] where = new String[Kit.SIZE];

        void refresh() {
            rows.clear();
            if (song != null) {
                hits = PrepHarmony.hits(song);
                for (int r = 0; r < Kit.SIZE; r++) if (!usedOnly.isSelected() || hits[r] > 0) rows.add(r);
                computeWhere();
            }
            fireTableDataChanged();
        }

        /** Pour chaque ligne jouée : combien d'autres morceaux jouent le même son, sur cette ligne ou ailleurs. */
        private void computeWhere() {
            for (int r = 0; r < Kit.SIZE; r++) {
                where[r] = "";
                if (hits[r] == 0) continue;
                String id = identity(song, r);
                int same = 0;
                java.util.TreeSet<Integer> other = new java.util.TreeSet<>();
                for (Map.Entry<String, Song> e : songs.entrySet()) {
                    if (e.getKey().equals(cur)) continue;
                    Song o = e.getValue();
                    int[] h = PrepHarmony.hits(o);
                    boolean here = false;
                    for (int q = 0; q < Kit.SIZE; q++) {
                        if (h[q] == 0 || !id.equals(identity(o, q))) continue;
                        if (q == r) here = true;
                        else other.add(q + 1);
                    }
                    if (here) same++;
                }
                if (same == 0 && other.isEmpty()) where[r] = "son propre à ce morceau";
                else if (other.isEmpty()) where[r] = "même son dans " + same + " morceau(x)";
                else where[r] = "⚠ " + (same > 0 ? same + " ici, " : "") + "ailleurs ligne " + other.toString()
                        .replaceAll("[\\[\\]]", "");
            }
        }

        int hitsAt(int i) { return i < rows.size() ? hits[rows.get(i)] : 0; }

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return cols.length; }

        @Override public String getColumnName(int c) { return cols[c]; }

        @Override
        public boolean isCellEditable(int i, int c) {
            int r = rows.get(i);
            return c == 1 || c == 2 || (c == 4 && song.kit.hasSample(r));
        }

        @Override
        public Object getValueAt(int i, int c) {
            int r = rows.get(i);
            Kit k = song.kit;
            switch (c) {
                case 0: return r + 1;
                case 1: return k.names[r];
                case 2: return noteLabel(k, k.notes[r]);
                case 3: return k.hasSample(r) ? sampleLabel(k.samples[r], k.names[r])
                        : protRows[r] ? PrepImport.PROTECTED : "— (boîte à rythme)";
                case 4: return !k.hasSample(r) ? "la boîte à rythme" : k.sampleMidi[r] ? BY_MIDI : BY_SAMPLE;
                case 5: return hits[r] == 0 ? "" : hits[r];
                default: return where[r];
            }
        }

        @Override
        public void setValueAt(Object v, int i, int c) {
            final int r = rows.get(i);
            String s = String.valueOf(v).trim();
            if (c == 1) {
                if (s.isEmpty() || s.equals(song.kit.names[r])) return;
                final String name = s.length() > 24 ? s.substring(0, 24) : s;
                editRow(r, k -> k.names[r] = name, "nom « " + name + " »");
            } else if (c == 2) {
                int n;
                try {
                    n = s.startsWith("—") || s.isEmpty() ? -1 : Integer.parseInt(s.replaceAll("^(-?\\d+).*", "$1"));
                } catch (NumberFormatException e) {
                    return;
                }
                if (n < -1 || n > 127 || n == song.kit.notes[r]) return;
                final int note = n;
                editRow(r, k -> k.notes[r] = note, "note " + (n < 0 ? "aucune" : n));
            } else if (c == 4) {
                final boolean midi = BY_MIDI.equals(s);
                if (midi == song.kit.sampleMidi[r]) return;
                editRow(r, k -> k.sampleMidi[r] = midi, midi ? "joué par la boîte à rythme" : "joué par le sample");
            }
        }
    }

    /**
     * Change un réglage de la ligne r dans ce morceau, et (case cochée) dans les autres morceaux de la setlist
     * où cette ligne joue le même son ou ne joue pas. Les fichiers sont enregistrés tout de suite.
     */
    private void editRow(int r, Consumer<Kit> change, String what) {
        String id = identity(song, r);
        List<String> touched = new ArrayList<>();
        touched.add(cur);
        applyKit(song, change);
        if (allSongs.isSelected()) {
            for (Map.Entry<String, Song> e : songs.entrySet()) {
                if (e.getKey().equals(cur)) continue;
                Song o = e.getValue();
                if (PrepHarmony.hits(o)[r] > 0 && !id.equals(identity(o, r))) continue;
                applyKit(o, change);
                touched.add(e.getKey());
            }
        }
        if (allSongs.isSelected()) updateSetKit(k -> { // le kit de référence de la setlist suit le réglage
            if (k.id[r] != null && !k.id[r].equals(id)) return;
            change.accept(k.kit);
            if (k.id[r] != null) k.id[r] = identity(song, r);
        });
        if (saveAll(touched)) status.setText("Ligne " + (r + 1) + " : " + what + " — " + (touched.size() > 1
                ? touched.size() + " morceaux enregistrés" : "enregistré") + " (à synchroniser avec l'appareil).");
        model.refresh();
    }

    private static void applyKit(Song s, Consumer<Kit> change) {
        change.accept(s.kit);
        for (Pattern p : s.sequences) if (p.kit != null) change.accept(p.kit);
    }

    boolean saveAll(List<String> rels) {
        try {
            for (String rel : rels) folder.save(rel, songs.get(rel));
            refreshMarks();
            return true;
        } catch (Exception e) {
            error("Enregistrement impossible : " + e.getMessage());
            return false;
        }
    }

    // ------------------------------------------------------------------ échanger deux lignes

    private void swap() {
        if (song == null) return;
        int i = table.getSelectedRow();
        if (i < 0) {
            JOptionPane.showMessageDialog(frame, "Choisis d'abord une ligne dans le tableau.", "AblejossLink",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        final int a = model.rows.get(i);
        String[] choices = new String[Kit.SIZE - 1];
        int[] rowOf = new int[Kit.SIZE - 1];
        int k = 0;
        for (int r = 0; r < Kit.SIZE; r++) {
            if (r == a) continue;
            rowOf[k] = r;
            choices[k++] = (r + 1) + ". " + song.kit.names[r] + (model.hits[r] > 0 ? "  (jouée ici)" : "  (libre ici)");
        }
        JComboBox<String> box = new JComboBox<>(choices);
        box.setMaximumRowCount(16);
        JCheckBox every = new JCheckBox("Dans tous les morceaux de la setlist (garde la même ligne pour chaque son)",
                allSongs.isSelected());
        JPanel p = new JPanel(new BorderLayout(4, 8));
        p.add(new JLabel("Échanger la ligne " + (a + 1) + " (« " + song.kit.names[a] + " ») avec :"), BorderLayout.NORTH);
        p.add(box, BorderLayout.CENTER);
        p.add(every, BorderLayout.SOUTH);
        if (JOptionPane.showConfirmDialog(frame, p, "Échanger deux lignes", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE) != JOptionPane.OK_OPTION) return;
        int b = rowOf[box.getSelectedIndex()];
        List<String> touched = new ArrayList<>();
        for (Map.Entry<String, Song> e : songs.entrySet()) {
            if (!e.getKey().equals(cur) && !every.isSelected()) continue;
            swapRows(e.getValue(), a, b);
            touched.add(e.getKey());
        }
        if (every.isSelected()) updateSetKit(sk -> { // le kit de référence de la setlist suit l'échange
            swapKit(sk.kit, a, b);
            String t = sk.id[a];
            sk.id[a] = sk.id[b];
            sk.id[b] = t;
        });
        if (saveAll(touched)) status.setText("Lignes " + (a + 1) + " et " + (b + 1) + " échangées dans " + touched.size()
                + " morceau(x) (à synchroniser avec l'appareil).");
        model.refresh();
        int j = model.rows.indexOf(b);
        if (j >= 0) table.setRowSelectionInterval(j, j);
    }

    /** Échange deux lignes d'un morceau : réglages de l'instrument, coups et niveaux de chaque séquence. */
    static void swapRows(Song s, int a, int b) {
        swapKit(s.kit, a, b);
        for (Pattern p : s.sequences) {
            int[] c = p.cells[a];
            p.cells[a] = p.cells[b];
            p.cells[b] = c;
            int l = p.levels[a];
            p.levels[a] = p.levels[b];
            p.levels[b] = l;
            if (p.kit != null) swapKit(p.kit, a, b);
        }
    }

    private static void swapKit(Kit k, int a, int b) {
        String n = k.names[a]; k.names[a] = k.names[b]; k.names[b] = n;
        int t = k.notes[a]; k.notes[a] = k.notes[b]; k.notes[b] = t;
        String s = k.samples[a]; k.samples[a] = k.samples[b]; k.samples[b] = s;
        boolean m = k.sampleMidi[a]; k.sampleMidi[a] = k.sampleMidi[b]; k.sampleMidi[b] = m;
    }

    // ------------------------------------------------------------------ une ligne = un son

    File kitFile() { return new File(folder.dir, "kit-setlist.json"); }

    private void harmonize() {
        if (songs.isEmpty()) return;
        PrepHarmony.SetKit prev = PrepHarmony.SetKit.load(kitFile());
        if (prev != null) { // les réglages viennent des morceaux (tes retouches) ; le fichier ne retient que la ligne de chaque son
            for (int r = 0; r < Kit.SIZE; r++) {
                if (prev.id[r] == null) continue;
                for (Song o : songs.values())
                    if (PrepHarmony.hits(o)[r] > 0 && prev.id[r].equals(identity(o, r))) {
                        PrepImport.copyRow(o.kit, r, prev.kit, r);
                        break;
                    }
            }
        }
        PrepHarmony.Plan pl = PrepHarmony.plan(songs, prev, folder::soundMd5);
        List<String> moved = new ArrayList<>();
        try {
            for (Map.Entry<String, Song> e : songs.entrySet())
                if (PrepHarmony.changes(e.getValue(), pl.moves.get(e.getKey()), pl.set.kit)) moved.add(e.getKey());
        } catch (Exception ex) {
            error(ex.getMessage());
            return;
        }
        StringBuilder b = new StringBuilder();
        b.append("Kit de la setlist « ").append(setlistName).append(" » (une ligne = un son) :\n\n");
        for (String l : PrepHarmony.describe(pl)) b.append(l).append('\n');
        for (String n : pl.notes) b.append("• ").append(n).append('\n');
        b.append('\n').append(moved.isEmpty() ? "Tous les morceaux sont déjà rangés ainsi."
                : moved.size() + " morceau(x) à ranger : " + titles(moved));
        javax.swing.JTextArea ta = new javax.swing.JTextArea(b.toString());
        ta.setEditable(false);
        ta.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane sp = new JScrollPane(ta);
        sp.setPreferredSize(new Dimension(680, 420));
        if (moved.isEmpty()) {
            JOptionPane.showMessageDialog(frame, sp, "Une ligne = un son", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        Object[] o = {"Ranger " + moved.size() + " morceau(x)", "Annuler"};
        if (JOptionPane.showOptionDialog(frame, sp, "Une ligne = un son", JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE, null, o, o[0]) != 0) return;
        for (String rel : moved) PrepHarmony.apply(songs.get(rel), pl.moves.get(rel), pl.set.kit);
        try {
            pl.set.save(kitFile());
        } catch (Exception ex) {
            error(ex.getMessage());
        }
        if (saveAll(moved)) status.setText(moved.size() + " morceau(x) rangé(s) : à synchroniser avec l'appareil.");
        select(cur);
    }

    /** Met à jour kit-setlist.json (s'il existe) : sinon « Une ligne = un son » remettrait les anciennes lignes. */
    private void updateSetKit(Consumer<PrepHarmony.SetKit> change) {
        PrepHarmony.SetKit k = PrepHarmony.SetKit.load(kitFile());
        if (k == null) return;
        change.accept(k);
        try {
            k.save(kitFile());
        } catch (Exception e) {
            error("Kit de la setlist non enregistré : " + e.getMessage());
        }
    }

    static String titles(List<String> rels) {
        StringBuilder b = new StringBuilder();
        for (String r : rels) b.append(b.length() == 0 ? "" : ", ").append(Setlist.title(r));
        return b.toString();
    }

    // ------------------------------------------------------------------ outils

    /** Le moteur d'AblejossLink (attribution des pads, préférences), sans afficher l'ancienne fenêtre. */
    Prep core() {
        if (core == null) {
            core = new Prep();
            core.loadNames();
            core.loadSamples();
        }
        return core;
    }

    private void oldWindow() {
        Prep p = new Prep();
        p.secondary = true;
        p.onCreated = d -> { if (JossFolder.looksLike(d)) openFolder(d); };
        p.show(null);
    }

    void error(String msg) {
        status.setText(msg);
        JOptionPane.showMessageDialog(frame, msg, "AblejossLink", JOptionPane.ERROR_MESSAGE);
    }

    /** Tâche longue hors de l'interface. */
    <T> void work(String what, java.util.concurrent.Callable<T> job, Consumer<T> then) {
        status.setText(what);
        frame.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.WAIT_CURSOR));
        for (JButton b : needFolder) b.setEnabled(false);
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return job.call(); }

            @Override
            protected void done() {
                frame.setCursor(null);
                enable();
                T v;
                try {
                    v = get();
                } catch (Exception e) {
                    Throwable t = e.getCause() != null ? e.getCause() : e;
                    error("Impossible : " + t.getMessage());
                    return;
                }
                then.accept(v);
            }
        }.execute();
    }

    void progress(String s) { SwingUtilities.invokeLater(() -> status.setText(s)); }

    /** Trouve l'appareil branché et son dossier JossLink, puis lance « task ». */
    void withDevice(Prep.DeviceTask task) {
        final String adb = PrepSend.findAdb();   // sans adb : seule la MPC (réseau) est cherchée
        work("Recherche de l'appareil…", () -> {
            List<PrepSend.Device> ok = new ArrayList<>();
            for (PrepSend.Device d : PrepSend.allDevices(adb)) if (d.state.equals("device")) ok.add(d);
            return ok;
        }, ok -> {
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
            work("Recherche du dossier JossLink sur « " + d.label + " »…", () -> PrepSend.findRoot(adb, d.serial), root -> {
                if (root == null) {
                    status.setText("Pas de dossier JossLink sur « " + d.label + " ».");
                    JOptionPane.showMessageDialog(frame, "Pas de dossier JossLink sur « " + d.label + " » : ouvre "
                            + "JossLink une fois sur l'appareil.", "AblejossLink", JOptionPane.INFORMATION_MESSAGE);
                    return;
                }
                task.run(adb, d, root);
            });
        });
    }

    private void backupDevice() {
        withDevice((adb, d, root) -> {
            File base = Prep.backupRoot(prefs);
            Object[] opts = {"Sauvegarder", "Annuler"};
            if (JOptionPane.showOptionDialog(frame, "<html>" + PrepSend.backupWhat(d) + " dans :<br><b>" + base.getAbsolutePath()
                            + "</b><br><br>Chaque sauvegarde va dans un nouveau dossier daté ; rien n'est modifié sur "
                            + "l'appareil.<br>Pense à faire Save dans JossLink avant (le morceau marqué ● n'est pas "
                            + "encore dans le dossier).</html>", "Sauvegarde de l'appareil", JOptionPane.DEFAULT_OPTION,
                    JOptionPane.QUESTION_MESSAGE, null, opts, opts[0]) != 0) { status.setText(" "); return; }
            final File dest = new File(base, new java.text.SimpleDateFormat("yyyy-MM-dd HH'h'mm", Locale.FRENCH)
                    .format(new java.util.Date()) + " - " + d.label.replaceAll("[/:\\\\]", "-"));
            work("Sauvegarde de « " + d.label + " »…", () -> {
                if (PrepSend.isMpc(d.serial)) PrepSend.backupMpc(d.serial, dest);
                else PrepSend.pullDir(adb, d.serial, root, dest);
                int[] n = new int[3];
                Prep.count(dest, n);
                return n;
            }, n -> {
                status.setText(String.format(Locale.FRENCH, "Sauvegarde faite : %d fichier(s).", n[0]));
                Object[] o2 = {Os.OPEN, "OK"};
                if (JOptionPane.showOptionDialog(frame, String.format(Locale.FRENCH,
                        "✓ « %s » est sauvegardé : %d morceau(x), %d son(s), %d fichier(s) en tout.%n%n%s",
                        d.label, n[1], n[2], n[0], dest.getAbsolutePath()), "AblejossLink", JOptionPane.DEFAULT_OPTION,
                        JOptionPane.INFORMATION_MESSAGE, null, o2, o2[0]) == 0) Os.open(dest);
            });
        });
    }
}
