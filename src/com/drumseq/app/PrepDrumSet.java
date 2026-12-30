package com.drumseq.app;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.DefaultCellEditor;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

/** « Importer un DrumSet… » : choix du .zip, ancien instrument → pad pour toute la setlist, morceaux à changer. */
final class PrepDrumSet {
    private PrepDrumSet() { }

    static final String KEEP = "— garder le son actuel";

    static void run(JossWin w) {
        if (w.songs.isEmpty()) { w.error("Cette setlist n'a pas encore de morceau."); return; }
        Object[] from = {"Un fichier de l'ordinateur…", "Un DrumSet créé sur la MPC…", "Annuler"};
        int c = javax.swing.JOptionPane.showOptionDialog(w.frame, "Où est le DrumSet ?", "Importer un DrumSet",
                javax.swing.JOptionPane.DEFAULT_OPTION, javax.swing.JOptionPane.QUESTION_MESSAGE, null, from, from[0]);
        if (c == 1) { fromMpc(w); return; }
        if (c != 0) return;
        File f = choose(w);
        if (f == null) return;
        w.work("Lecture de « " + f.getName() + " »…", () -> DrumSet.read(f), set -> {
            w.status.setText(" ");
            dialog(w, set);
        });
    }

    /** Les DrumSets faits sur la MPC (MENU, Samples, « Créer un DrumSet ») : lus seulement, rien n'y change. */
    private static void fromMpc(JossWin w) {
        w.work("Recherche de la MPC…", () -> {
            java.util.List<PrepSend.Device> l = PrepSend.mpcDevices();
            for (PrepSend.Device d : l) if (d.state.equals("device")) return d.serial;
            throw new Exception("la MPC ne répond pas." + PrepSend.noDeviceHint(""));
        }, serial -> w.work("Lecture des DrumSets de la MPC…", () -> PrepSend.listNames(null, serial, PrepSend.MPC_DRUMSETS, ".zip"), names -> {
            w.status.setText(" ");
            if (names.isEmpty()) {
                w.error("Pas encore de DrumSet sur la MPC. Pour en faire un : MENU, Samples, « Créer un DrumSet ».");
                return;
            }
            Object n = javax.swing.JOptionPane.showInputDialog(w.frame, "Quel DrumSet de la MPC ?", "Importer un DrumSet",
                    javax.swing.JOptionPane.QUESTION_MESSAGE, null, names.toArray(), names.get(0));
            if (n == null) return;
            w.work("Copie de « " + n + " »…", () -> fetch(serial, (String) n), set -> {
                w.status.setText(" ");
                dialog(w, set);
            });
        }));
    }

    /** Un DrumSet de la MPC, lu par une copie temporaire. */
    static DrumSet fetch(String serial, String name) throws Exception {
        File tmp = java.nio.file.Files.createTempDirectory("ablejoss-mpcset").toFile();
        try {
            File zip = new File(tmp, name + ".zip");
            PrepSend.pull(null, serial, PrepSend.MPC_DRUMSETS + "/" + name + ".zip", zip);
            return DrumSet.read(zip);
        } finally {
            PrepDevice.deleteTree(tmp);
        }
    }

    /** Un .zip, ou l'un des sons d'un dossier (tout le dossier est alors pris). */
    private static File choose(JossWin w) {
        String title = "DrumSet : un .zip de sons PAD1_Nom.wav, PAD2_Nom.wav…";
        File start = new File(w.prefs.get("drumsetDir", System.getProperty("user.home")));
        File f;
        if (Os.MAC) {
            java.awt.FileDialog fd = new java.awt.FileDialog(w.frame, title, java.awt.FileDialog.LOAD);
            fd.setDirectory(start.getAbsolutePath());
            fd.setFilenameFilter((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".zip") || PrepBank.isAudio(n));
            fd.setVisible(true);
            f = fd.getFile() == null ? null : new File(fd.getDirectory(), fd.getFile());
        } else {
            javax.swing.JFileChooser fc = new javax.swing.JFileChooser(start);
            fc.setDialogTitle(title);
            f = fc.showOpenDialog(w.frame) == javax.swing.JFileChooser.APPROVE_OPTION ? fc.getSelectedFile() : null;
        }
        if (f == null) return null;
        w.prefs.put("drumsetDir", f.getParent());
        return PrepBank.isAudio(f.getName()) ? f.getParentFile() : f;
    }

    private static final class Model extends AbstractTableModel {
        final List<DrumSet.Old> olds;
        final Object[] pad;

        Model(List<DrumSet.Old> olds, DrumSet set) {
            this.olds = olds;
            pad = new Object[olds.size()];
            for (int i = 0; i < pad.length; i++) {
                DrumSet.Pad p = set.pads.get(set.guess(olds.get(i)));
                pad[i] = p == null ? KEEP : p;
            }
        }

        @Override public int getRowCount() { return pad.length; }

        @Override public int getColumnCount() { return 4; }

        @Override public String getColumnName(int c) { return new String[]{"Instrument actuel", "Morceaux", "Coups", "Joué par le pad"}[c]; }

        @Override public boolean isCellEditable(int r, int c) { return c == 3; }

        @Override
        public Object getValueAt(int r, int c) {
            DrumSet.Old o = olds.get(r);
            return c == 0 ? o.label : c == 1 ? o.songs.size() : c == 2 ? o.hits : pad[r];
        }

        @Override public void setValueAt(Object v, int r, int c) {
            if (v == null) return;
            pad[r] = v;
            fireTableRowsUpdated(r, r);
        }
    }

    /** Ce que montre la fenêtre, et ce qui y est choisi. */
    static final class Form {
        final JPanel panel = new JPanel(new BorderLayout(10, 8));
        final Map<String, JCheckBox> ticks = new LinkedHashMap<>();
        final Player player = new Player();
        List<String> keys;
        Model model;
        JTable table;
    }

    static Form form(JossWin w, DrumSet set) {
        final Form fm = new Form();
        final Map<String, DrumSet.Old> inst = DrumSet.instruments(w.songs);
        final List<String> keys = new ArrayList<>(inst.keySet());
        final Model model = new Model(new ArrayList<>(inst.values()), set);
        final JTable t = new JTable(model);
        fm.keys = keys;
        fm.model = model;
        fm.table = t;
        t.setRowHeight(24);
        t.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        t.getTableHeader().setReorderingAllowed(false);
        int[] wd = {230, 70, 60, 230};
        for (int i = 0; i < wd.length; i++) t.getColumnModel().getColumn(i).setPreferredWidth(wd[i]);
        JComboBox<Object> box = new JComboBox<>();
        box.setMaximumRowCount(24);
        box.addItem(KEEP);
        for (DrumSet.Pad p : set.pads.values()) box.addItem(p);
        t.getColumnModel().getColumn(3).setCellEditor(new DefaultCellEditor(box));
        final Map<String, JCheckBox> ticks = fm.ticks;
        t.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable x, Object v, boolean sel, boolean foc, int r, int c) {
                super.getTableCellRendererComponent(x, v, sel, foc, r, c);
                setToolTipText(c < 3 ? JossWin.titles(new ArrayList<>(model.olds.get(r).songs)) : "Clique pour choisir le pad");
                if (!sel) setForeground(model.pad[r] == KEEP ? new Color(0xB26A00) : x.getForeground());
                return this;
            }
        });

        JPanel songs = new JPanel();
        songs.setLayout(new BoxLayout(songs, BoxLayout.Y_AXIS));
        for (String rel : w.songs.keySet()) {
            JCheckBox c = new JCheckBox(Setlist.title(rel), true);
            ticks.put(rel, c);
            songs.add(c);
        }
        final JLabel notes = new JLabel(" ");
        final Runnable refresh = () -> notes.setText(describe(set, picked(w.songs, ticks), mapping(keys, model)));
        for (JCheckBox c : ticks.values()) c.addActionListener(e -> refresh.run());
        model.addTableModelListener(e -> refresh.run());
        refresh.run();

        JPanel p = fm.panel;
        StringBuilder head = new StringBuilder("<html><b>DrumSet « " + esc(set.name) + " » : " + set.pads.size() + " pad(s).</b><br>"
                + "Pour chaque instrument de la setlist, choisis le pad qui le remplace. Les rythmes, les vélocités et "
                + "l'arrangement ne changent pas.<br>Tu as retouché des morceaux sur l'appareil ? Synchronise d'abord, puis reviens ici.");
        if (!set.ignored.isEmpty()) head.append("<br><font color='#B26A00'>Fichiers ignorés (nom attendu : PAD1_Nom.wav) : ")
                .append(esc(short_(String.join(", ", set.ignored)))).append("</font>");
        p.add(new JLabel(head.append("</html>").toString()), BorderLayout.NORTH);
        JScrollPane ts = new JScrollPane(t);
        ts.setPreferredSize(new Dimension(600, 430));
        p.add(ts, BorderLayout.CENTER);
        JPanel right = new JPanel(new BorderLayout(4, 4));
        right.add(new JLabel("Morceaux à changer :"), BorderLayout.NORTH);
        JScrollPane ss = new JScrollPane(songs);
        ss.setPreferredSize(new Dimension(270, 430));
        right.add(ss, BorderLayout.CENTER);
        p.add(right, BorderLayout.EAST);

        JPanel south = new JPanel(new BorderLayout(4, 4));
        JPanel listen = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        JButton before = new JButton("▶ Son actuel"), after = new JButton("▶ Son du pad");
        final Player player = fm.player;
        before.addActionListener(e -> {
            int r = t.getSelectedRow();
            if (r >= 0 && model.olds.get(r).sample != null) player.play(new File(w.folder.sons(), model.olds.get(r).sample));
        });
        after.addActionListener(e -> {
            int r = t.getSelectedRow();
            if (r >= 0 && model.pad[r] instanceof DrumSet.Pad) player.play(((DrumSet.Pad) model.pad[r]).file);
        });
        Runnable en = () -> {
            int r = t.getSelectedRow();
            before.setEnabled(r >= 0 && model.olds.get(r).sample != null);
            after.setEnabled(r >= 0 && model.pad[r] instanceof DrumSet.Pad);
        };
        t.getSelectionModel().addListSelectionListener(e -> en.run());
        model.addTableModelListener(e -> en.run());
        en.run();
        listen.add(before);
        listen.add(after);
        JLabel hint = new JLabel("(choisis une ligne pour écouter)");
        hint.setForeground(Color.GRAY);
        listen.add(hint);
        south.add(listen, BorderLayout.NORTH);
        notes.setBorder(BorderFactory.createEmptyBorder(4, 4, 0, 4));
        notes.setVerticalAlignment(JLabel.TOP);
        notes.setPreferredSize(new Dimension(860, 84));
        south.add(notes, BorderLayout.CENTER);
        p.add(south, BorderLayout.SOUTH);
        return fm;
    }

    static void dialog(JossWin w, DrumSet set) {
        final Form fm = form(w, set);
        final JTable t = fm.table;
        Object[] o = {"Mettre ce DrumSet", "Annuler"};
        int c;
        try {
            c = JOptionPane.showOptionDialog(w.frame, fm.panel, "Importer un DrumSet", JOptionPane.DEFAULT_OPTION,
                    JOptionPane.PLAIN_MESSAGE, null, o, o[0]);
            if (t.isEditing()) t.getCellEditor().stopCellEditing();
        } finally {
            fm.player.stop();
        }
        final Map<String, Song> chosen = picked(w.songs, fm.ticks);
        if (c != 0 || chosen.isEmpty()) { set.close(); return; }
        final Map<String, Integer> to = mapping(fm.keys, fm.model);
        final JossFolder folder = w.folder;
        final boolean all = chosen.size() == w.songs.size();
        w.work("DrumSet « " + set.name + " » : conversion des sons…", () -> {
            try {
                return apply(folder, set, new ArrayList<>(chosen.keySet()), to, all ? w.kitFile() : null);
            } finally {
                set.close();
            }
        }, bak -> {
            w.openSetlist(w.setlistName, null);
            w.status.setText("DrumSet « " + set.name + " » mis dans " + chosen.size() + " morceau(x) : à synchroniser avec l'appareil.");
            JOptionPane.showMessageDialog(w.frame, "✓ DrumSet « " + set.name + " » mis dans " + chosen.size() + " morceau(x).\n\n"
                    + "Pour l'avoir sur l'appareil : « Synchroniser avec l'appareil… ».\n\nLes versions d'avant sont dans :\n"
                    + bak.getAbsolutePath(), "AblejossLink", JOptionPane.INFORMATION_MESSAGE);
        });
    }

    private static Map<String, Song> picked(Map<String, Song> songs, Map<String, JCheckBox> ticks) {
        Map<String, Song> m = new LinkedHashMap<>();
        for (Map.Entry<String, Song> e : songs.entrySet()) if (ticks.get(e.getKey()).isSelected()) m.put(e.getKey(), e.getValue());
        return m;
    }

    private static Map<String, Integer> mapping(List<String> keys, Model model) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < keys.size(); i++) m.put(keys.get(i), model.pad[i] instanceof DrumSet.Pad ? ((DrumSet.Pad) model.pad[i]).n : 0);
        return m;
    }

    /** Ce qui mérite d'être vu avant de valider : instruments gardés, instruments réunis sur un même pad. */
    static String describe(DrumSet set, Map<String, Song> songs, Map<String, Integer> to) {
        List<String> kept = new ArrayList<>(), joined = new ArrayList<>();
        Map<String, DrumSet.Old> inst = DrumSet.instruments(songs);
        for (Map.Entry<String, DrumSet.Old> e : inst.entrySet()) if (to.getOrDefault(e.getKey(), 0) == 0) kept.add(e.getValue().label);
        for (DrumSet.Pad p : set.pads.values()) {
            int n = 0;
            java.util.TreeSet<String> who = new java.util.TreeSet<>();
            for (Song s : songs.values()) {
                java.util.TreeSet<String> here = new java.util.TreeSet<>();
                int[] h = PrepHarmony.hits(s);
                int lines = 0;
                for (int r = 0; r < Kit.SIZE; r++)
                    if (h[r] > 0 && to.getOrDefault(DrumSet.key(s.kit, r), 0) == p.n) { here.add(DrumSet.label(s.kit, r)); lines++; }
                if (lines > 1) { n++; who.addAll(here); }
            }
            if (n > 0) joined.add("pad " + p.n + " : " + String.join(" + ", who) + " (" + n + " morceau(x))");
        }
        StringBuilder b = new StringBuilder("<html><body style='width:650px'>");
        b.append(songs.size()).append(" morceau(x) coché(s). ");
        if (!kept.isEmpty()) b.append("<font color='#B26A00'>Gardent leur son : ").append(esc(short_(String.join(", ", kept)))).append(".</font> ");
        if (!joined.isEmpty()) b.append("<br><font color='#B26A00'>Réunis sur le même pad : ").append(esc(short_(String.join(" ; ", joined)))).append(".</font>");
        return b.append("</body></html>").toString();
    }

    /**
     * Met le DrumSet dans ces morceaux du dossier. Tout est préparé avant d'écrire quoi que ce soit ; les morceaux
     * sont copiés dans les sauvegardes, dont le dossier est renvoyé. kitFile : kit commun de la setlist (null : inchangé).
     */
    static File apply(JossFolder f, DrumSet set, List<String> rels, Map<String, Integer> to, File kitFile) throws Exception {
        Map<String, Song> songs = new LinkedHashMap<>();
        for (String rel : rels) songs.put(rel, f.load(rel));
        DrumSet.Plan pl = set.plan(songs, to);
        set.install(f.sons());
        for (Map.Entry<String, Song> e : songs.entrySet()) set.apply(e.getValue(), pl.moves.get(e.getKey()));
        String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd HH'h'mm ss", Locale.FRENCH).format(new java.util.Date());
        File bak = new File(f.dir, "Sauvegardes " + (Os.MAC ? "Mac" : "ordinateur") + "/" + stamp + " avant DrumSet");
        for (String rel : rels) PrepDevice.copy(f.songFile(rel), new File(bak, "Morceaux/" + rel + ".json"));
        boolean kit = kitFile != null && kitFile.isFile();
        if (kit) PrepDevice.copy(kitFile, new File(bak, kitFile.getName()));
        for (Map.Entry<String, Song> e : songs.entrySet()) f.save(e.getKey(), e.getValue());
        if (kit) set.setKit(songs.values(), f::soundMd5).save(kitFile);
        PrepImport.moved(f, pl.moves);
        return bak;
    }

    private static String short_(String s) { return s.length() > 260 ? s.substring(0, 257) + "…" : s; }

    private static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;"); }

    /** Écoute d'un son : celui de l'appli Mac (tous les formats), sinon Java (WAV et AIFF). */
    static final class Player {
        private Process proc;
        private javax.sound.sampled.Clip clip;

        void play(File f) {
            stop();
            try {
                if (Os.MAC) {
                    proc = new ProcessBuilder("afplay", f.getAbsolutePath()).redirectErrorStream(true).start();
                    return;
                }
                clip = javax.sound.sampled.AudioSystem.getClip();
                clip.open(javax.sound.sampled.AudioSystem.getAudioInputStream(f));
                clip.start();
            } catch (Exception e) {
                java.awt.Toolkit.getDefaultToolkit().beep();
            }
        }

        boolean playing() { return proc != null && proc.isAlive() || clip != null && clip.isRunning(); }

        void stop() {
            if (proc != null) proc.destroy();
            if (clip != null) clip.close();
            proc = null;
            clip = null;
        }
    }
}
