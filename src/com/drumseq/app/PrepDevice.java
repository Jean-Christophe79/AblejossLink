package com.drumseq.app;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.table.AbstractTableModel;

/**
 * Fenêtre « Appareil » : une setlist de JossLink (téléphone / tablette) comparée à sa copie sur l'ordinateur,
 * morceau par morceau, dans les deux sens. Les morceaux de l'appareil sont protégés : rien n'y est réécrit
 * sans le choisir. On peut aussi y ajouter un projet Ableton, calé sur les réglages d'instruments de la setlist.
 */
final class PrepDevice {

    static final int SAME = 0, DIFF = 1, DEV_ONLY = 2, MAC_ONLY = 3, MISSING = 4;
    static final String KEEP = "Garder tel quel (appareil protégé)", PULL = "← Récupérer sur " + Os.THE,
            PUSH = "→ Remplacer sur l'appareil", ADD = "→ Ajouter à l'appareil", NOTHING = "Rien",
            NONE = "—";

    private final Prep owner;
    private final String adb, root;
    private final PrepSend.Device dev;

    private JDialog win;
    private final JComboBox<String> setlistBox = new JComboBox<>();
    private final JLabel localLbl = new JLabel(" ");
    private final JLabel status = new JLabel(" ");
    private final JTextArea details = new JTextArea();
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final JButton applyBtn = new JButton("Appliquer les actions choisies…");
    private final JButton addBtn = new JButton("Ajouter un projet Ableton à cette setlist…");
    private final JButton pullAllBtn = new JButton("Tout récupérer sur " + Os.THE);

    /** Setlist affichée. */
    private String name;
    Setlist devSl, locSl;
    /** Dossier pour JossLink sur l'ordinateur (Morceaux, Sons, Setlists) ; null = pas encore choisi. */
    private File local;
    private final List<Row> rows = new ArrayList<>();

    static final class Row {
        String rel;
        int state;
        boolean inDevSl, inLocSl;
        String devMd5, locMd5;
        long devTime, locTime;
        String[] choices = {NONE};
        String choice = NONE;
    }

    PrepDevice(Prep owner, String adb, PrepSend.Device dev, String root) {
        this.owner = owner;
        this.adb = adb;
        this.dev = dev;
        this.root = root;
    }

    /** Ouvre la fenêtre pour l'appareil branché. */
    static void open(Prep owner) {
        owner.withDevice((adb, d, root) -> new PrepDevice(owner, adb, d, root).show());
    }

    // ------------------------------------------------------------------ fenêtre

    private void show() {
        win = new JDialog(owner.frame, "Appareil · " + dev.label, false);
        win.setLayout(new BorderLayout(8, 8));
        win.getRootPane().setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        JPanel top = new JPanel(new BorderLayout(6, 4));
        JPanel slRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        slRow.add(new JLabel("Setlist sur « " + dev.label + " » :"));
        slRow.add(setlistBox);
        JButton refresh = new JButton("Relire");
        refresh.addActionListener(e -> { if (name != null) load(name); });
        slRow.add(refresh);
        top.add(slRow, BorderLayout.NORTH);
        JPanel locRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        locRow.add(new JLabel("Sur " + Os.THE + " :"));
        locRow.add(localLbl);
        JButton chooseLocal = new JButton("Changer…");
        chooseLocal.addActionListener(e -> { if (name != null && chooseLocal()) load(name); });
        locRow.add(chooseLocal);
        top.add(locRow, BorderLayout.CENTER);
        JLabel help = new JLabel("<html>Les morceaux de l'appareil sont <b>protégés</b> : rien n'y est réécrit sans le "
                + "choisir dans la colonne Action. Choisis un morceau pour voir ses différences.</html>");
        top.add(help, BorderLayout.SOUTH);
        win.add(top, BorderLayout.NORTH);

        table.setRowHeight(22);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(0).setPreferredWidth(230);
        table.getColumnModel().getColumn(1).setPreferredWidth(130);
        table.getColumnModel().getColumn(2).setPreferredWidth(130);
        table.getColumnModel().getColumn(3).setPreferredWidth(250);
        table.getColumnModel().getColumn(4).setPreferredWidth(250);
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) showDetails();
        });
        details.setEditable(false);
        details.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        details.setText("Choisis un morceau pour voir ses différences entre l'appareil et " + Os.THE + ".");
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table), new JScrollPane(details));
        split.setResizeWeight(0.62);
        win.add(split, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(6, 4));
        bottom.add(status, BorderLayout.NORTH);
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        addBtn.addActionListener(e -> addProject());
        pullAllBtn.setToolTipText("Met dans la colonne Action « Récupérer » pour tous les morceaux qui sont seulement sur "
                + "l'appareil ou différents : " + Os.THE + " reçoit la version de l'appareil (les retouches)");
        pullAllBtn.addActionListener(e -> pullAll());
        applyBtn.addActionListener(e -> apply());
        JButton close = new JButton("Fermer");
        close.addActionListener(e -> win.dispose());
        btns.add(addBtn);
        btns.add(pullAllBtn);
        btns.add(applyBtn);
        btns.add(close);
        bottom.add(btns, BorderLayout.SOUTH);
        win.add(bottom, BorderLayout.SOUTH);
        enableButtons(false);

        java.awt.Rectangle scr = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        win.setSize(Math.min(1060, scr.width), Math.min(700, scr.height));
        win.setLocationRelativeTo(owner.frame);
        win.setVisible(true);

        work("Lecture des setlists de « " + dev.label + " »…",
                () -> PrepSend.listNames(adb, dev.serial, root + "/Setlists", ".json"), names -> {
                    if (names.isEmpty()) {
                        status.setText("Aucune setlist sur l'appareil.");
                        return;
                    }
                    for (String n : names) setlistBox.addItem(n);
                    String pref = owner.dir != null ? PrepExport.cleanName(owner.dir.getName()) : null;
                    if (pref != null && names.contains(pref)) setlistBox.setSelectedItem(pref);
                    setlistBox.addActionListener(e -> {
                        Object o = setlistBox.getSelectedItem();
                        if (o != null && !o.equals(name)) load((String) o);
                    });
                    load((String) setlistBox.getSelectedItem());
                });
    }

    private void enableButtons(boolean on) {
        applyBtn.setEnabled(on);
        addBtn.setEnabled(on);
        pullAllBtn.setEnabled(on && local != null);
        setlistBox.setEnabled(on || setlistBox.getItemCount() > 0);
    }

    /** Tâche longue hors de l'interface ; message d'erreur dans cette fenêtre. */
    private <T> void work(String what, java.util.concurrent.Callable<T> job, java.util.function.Consumer<T> then) {
        status.setText(what);
        enableButtons(false);
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return job.call(); }

            @Override
            protected void done() {
                enableButtons(name != null);
                T v;
                try {
                    v = get();
                } catch (Exception e) {
                    Throwable t = e.getCause() != null ? e.getCause() : e;
                    status.setText("Impossible : " + t.getMessage());
                    JOptionPane.showMessageDialog(win, "Impossible : " + t.getMessage(), "AblejossLink",
                            JOptionPane.ERROR_MESSAGE);
                    return;
                }
                then.accept(v);
            }
        }.execute();
    }

    private void progress(String s) { SwingUtilities.invokeLater(() -> status.setText(s)); }

    // ------------------------------------------------------------------ dossier sur l'ordinateur

    /** Le dossier pour JossLink de cette setlist : celui d'AblejossLink, sinon celui choisi la dernière fois. */
    private File localFor(String setlist) {
        if (owner.dir != null && PrepExport.cleanName(owner.dir.getName()).equals(setlist)) return owner.outDir();
        String p = owner.prefs.get("local." + setlist, null);
        return p != null && new File(p).isDirectory() ? new File(p) : null;
    }

    private boolean chooseLocal() {
        javax.swing.JFileChooser fc = new javax.swing.JFileChooser(local != null ? local.getParentFile()
                : new File(System.getProperty("user.home")));
        fc.setFileSelectionMode(javax.swing.JFileChooser.DIRECTORIES_ONLY);
        fc.setDialogTitle("Dossier pour JossLink de « " + name + " » (Morceaux, Sons, Setlists)");
        if (fc.showOpenDialog(win) != javax.swing.JFileChooser.APPROVE_OPTION) return false;
        local = fc.getSelectedFile();
        owner.prefs.put("local." + name, local.getAbsolutePath());
        return true;
    }

    // ------------------------------------------------------------------ comparaison

    static final class Loaded {
        Setlist dev, loc;
        File local;
        final List<Row> rows = new ArrayList<>();
    }

    private void load(final String setlist) {
        name = setlist;
        final File loc = localFor(setlist);
        work("Comparaison de « " + setlist + " »…", () -> compare(setlist, loc), r -> {
            devSl = r.dev;
            locSl = r.loc;
            local = r.local;
            rows.clear();
            rows.addAll(r.rows);
            model.fireTableDataChanged();
            localLbl.setText(local == null ? "pas de dossier pour cette setlist (« Changer… » pour en choisir un)"
                    : local.getAbsolutePath());
            int same = 0, diff = 0, devOnly = 0, macOnly = 0;
            for (Row w : rows) {
                if (w.state == SAME) same++;
                else if (w.state == DIFF) diff++;
                else if (w.state == DEV_ONLY) devOnly++;
                else if (w.state == MAC_ONLY) macOnly++;
            }
            status.setText(String.format(Locale.FRENCH, "%d identique(s) · %d différent(s) · %d seulement sur l'appareil"
                    + " · %d seulement sur %s%s", same, diff, devOnly, macOnly, Os.THE, orderNote()));
            enableButtons(true);
        });
    }

    /** « · ordre différent » si les morceaux communs ne sont pas dans le même ordre. */
    private String orderNote() {
        if (devSl == null || locSl == null) return "";
        List<String> a = new ArrayList<>(devSl.songs), b = new ArrayList<>(locSl.songs);
        a.retainAll(locSl.songs);
        b.retainAll(devSl.songs);
        return a.equals(b) ? "" : " · ordre de la setlist différent (celui de l'appareil est gardé)";
    }

    Loaded compare(String setlist, File loc) throws Exception {
        Loaded r = new Loaded();
        r.local = loc;
        File tmp = Files.createTempDirectory("ablejoss").toFile();
        try {
            r.dev = PrepSend.parseSetlist(PrepSend.pullText(adb, dev.serial, root + "/Setlists/" + setlist + ".json", tmp));
        } finally {
            deleteTree(tmp);
        }
        r.loc = loc == null ? null : localSetlist(loc, setlist);
        List<String> all = new ArrayList<>(r.dev.songs);
        if (r.loc != null) for (String s : r.loc.songs) if (!all.contains(s)) all.add(s);
        List<String> files = new ArrayList<>();
        for (String s : all) files.add(s + ".json");
        Map<String, String> md5 = PrepSend.md5s(adb, dev.serial, root + "/Morceaux", files);
        Map<String, Long> times = PrepSend.mtimes(adb, dev.serial, root + "/Morceaux", files);
        for (String s : all) {
            Row w = new Row();
            w.rel = s;
            w.inDevSl = r.dev.songs.contains(s);
            w.inLocSl = r.loc != null && r.loc.songs.contains(s);
            w.devMd5 = md5.get(s + ".json");
            w.devTime = times.getOrDefault(s + ".json", 0L);
            File lf = loc == null ? null : new File(loc, "Morceaux/" + s + ".json");
            if (lf != null && lf.isFile()) {
                w.locMd5 = PrepHarmony.md5(lf);
                w.locTime = lf.lastModified() / 1000;
            }
            if (w.devMd5 != null && w.locMd5 != null) w.state = w.devMd5.equals(w.locMd5) ? SAME : DIFF;
            else if (w.devMd5 != null) w.state = DEV_ONLY;
            else if (w.locMd5 != null) w.state = MAC_ONLY;
            else w.state = MISSING;
            switch (w.state) {
                case DIFF: w.choices = new String[]{KEEP, PULL, PUSH}; break;
                case DEV_ONLY: w.choices = new String[]{PULL, NOTHING}; break;
                case MAC_ONLY: w.choices = new String[]{NOTHING, ADD}; break;
                default: w.choices = new String[]{NONE};
            }
            w.choice = w.choices[0];
            if (w.state == DEV_ONLY && loc == null) w.choice = NOTHING;
            r.rows.add(w);
        }
        return r;
    }

    /** La setlist du dossier pour JossLink : son fichier, sinon les morceaux de son dossier. */
    private static Setlist localSetlist(File loc, String setlist) throws Exception {
        File f = new File(loc, "Setlists/" + setlist + ".json");
        if (f.isFile()) return PrepSend.parseSetlist(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        Setlist s = new Setlist();
        s.name = setlist;
        File[] fs = new File(loc, "Morceaux/" + setlist).listFiles((d, n) -> n.endsWith(".json"));
        if (fs != null) {
            java.util.Arrays.sort(fs);
            for (File x : fs) s.songs.add(setlist + "/" + x.getName().substring(0, x.getName().length() - 5));
        }
        return s;
    }

    private void pullAll() {
        for (Row w : rows) {
            if (w.state == DIFF || w.state == DEV_ONLY) w.choice = PULL;
        }
        model.fireTableDataChanged();
        status.setText("« Récupérer » choisi pour les morceaux différents ou seulement sur l'appareil : "
                + "vérifie puis « Appliquer les actions choisies… ».");
    }

    // ------------------------------------------------------------------ différences d'un morceau

    private void showDetails() {
        int i = table.getSelectedRow();
        if (i < 0 || i >= rows.size()) return;
        final Row w = rows.get(i);
        if (w.state != DIFF) {
            details.setText(describeOne(w));
            return;
        }
        details.setText("Lecture des deux versions…");
        work("Comparaison de « " + Setlist.title(w.rel) + " »…", () -> {
            File tmp = Files.createTempDirectory("ablejoss").toFile();
            try {
                Song d = Song.fromJson(new org.json.JSONObject(PrepSend.pullText(adb, dev.serial,
                        root + "/Morceaux/" + w.rel + ".json", tmp)));
                Song m = Song.fromJson(new org.json.JSONObject(new String(Files.readAllBytes(
                        new File(local, "Morceaux/" + w.rel + ".json").toPath()), StandardCharsets.UTF_8)));
                return songDiff(d, m);
            } finally {
                deleteTree(tmp);
            }
        }, lines -> {
            StringBuilder b = new StringBuilder("« " + Setlist.title(w.rel) + " » : différences (appareil ↔ " + Os.THE + ")\n");
            b.append(w.devTime > w.locTime ? "La version de l'appareil est la plus récente" : "La version " + Os.OF_THE
                    + " est la plus récente").append(" (appareil ").append(date(w.devTime)).append(", ")
                    .append(Os.THE).append(' ').append(date(w.locTime)).append(").\n\n");
            if (lines.isEmpty()) b.append("Même contenu (seule la mise en forme du fichier diffère).\n");
            for (String l : lines) b.append("• ").append(l).append('\n');
            details.setText(b.toString());
            details.setCaretPosition(0);
            status.setText(" ");
        });
    }

    private String describeOne(Row w) {
        String t = "« " + Setlist.title(w.rel) + " » : ";
        switch (w.state) {
            case SAME: return t + "identique sur l'appareil et sur " + Os.THE + ".";
            case DEV_ONLY: return t + "seulement sur l'appareil" + (w.inDevSl ? "" : " (et pas dans sa setlist)")
                    + ".\n« Récupérer » le copie sur " + Os.THE + " (avec ses sons) et l'ajoute à la setlist " + Os.OF_THE + ".";
            case MAC_ONLY: return t + "seulement sur " + Os.THE + ".\n« Ajouter à l'appareil » l'envoie avec ses sons "
                    + "et l'ajoute à la setlist de l'appareil, à sa place.";
            default: return t + "dans une setlist mais son fichier est introuvable, ni sur l'appareil ni sur " + Os.THE + ".";
        }
    }

    /** « 1/16 » (binaire), « 1/8 T » (triolets de croches)… */
    private static String grid(int beat) {
        return beat == 3 ? "1/8 T" : beat == 6 ? "1/16 T" : beat == 12 ? "1/48" : "1/16";
    }

    /** Différences lisibles entre deux versions d'un morceau (a = appareil, b = ordinateur). */
    static List<String> songDiff(Song a, Song b) throws Exception {
        List<String> out = new ArrayList<>();
        if (a.bpm != b.bpm) out.add("tempo : " + a.bpm + " ↔ " + b.bpm + " BPM");
        if (a.sequences.size() != b.sequences.size())
            out.add("séquences : " + a.sequences.size() + " ↔ " + b.sequences.size());
        int n = Math.min(a.sequences.size(), b.sequences.size()), notes = 0, levels = 0;
        for (int i = 0; i < n; i++) {
            Pattern p = a.sequences.get(i), q = b.sequences.get(i);
            if (!p.name.equals(q.name)) out.add("séquence " + (i + 1) + " renommée : « " + p.name + " » ↔ « " + q.name + " »");
            if (p.length != q.length) out.add("séquence « " + p.name + " » : " + p.length + " ↔ " + q.length + " pas");
            if (p.beat != q.beat) out.add("séquence « " + p.name + " » : grille " + grid(p.beat) + " ↔ " + grid(q.beat));
            boolean nd = false, ld = false;
            for (int r = 0; r < Kit.SIZE; r++) {
                if (p.levels[r] != q.levels[r]) ld = true;
                for (int s = 0; s < Pattern.MAX_STEPS; s++) if (p.cells[r][s] != q.cells[r][s]) { nd = true; break; }
            }
            if (nd) notes++;
            if (ld) levels++;
        }
        if (notes > 0) out.add(notes + " séquence(s) avec des notes différentes");
        if (levels > 0) out.add(levels + " séquence(s) avec des niveaux d'instruments différents");
        if (!a.arrangement.toString().equals(b.arrangement.toString()) || a.arrangement.size() != b.arrangement.size())
            out.add("arrangement : " + a.arrangement.size() + " ↔ " + b.arrangement.size() + " bloc(s)"
                    + (a.arrangement.size() == b.arrangement.size() ? " (ordre ou contenu différent)" : ""));
        if (a.clips.size() != b.clips.size()) out.add("piste audio : " + a.clips.size() + " ↔ " + b.clips.size() + " son(s)");
        if (a.audioLevel != b.audioLevel) out.add("volume de la piste audio : " + a.audioLevel + " ↔ " + b.audioLevel + " dB");
        if (a.kit != null && b.kit != null) {
            if (!a.kit.name.equals(b.kit.name)) out.add("boîte à rythme : " + a.kit.name + " ↔ " + b.kit.name);
            if (a.kit.channel != b.kit.channel) out.add("canal MIDI : " + a.kit.channel + " ↔ " + b.kit.channel);
            for (int r = 0; r < Kit.SIZE; r++) {
                List<String> d = new ArrayList<>();
                if (!a.kit.names[r].equals(b.kit.names[r])) d.add("nom « " + a.kit.names[r] + " » ↔ « " + b.kit.names[r] + " »");
                if (a.kit.notes[r] != b.kit.notes[r])
                    d.add("note " + JossWin.noteLabel(a.kit, a.kit.notes[r]) + " ↔ " + JossWin.noteLabel(b.kit, b.kit.notes[r]));
                String sa = a.kit.hasSample(r) ? a.kit.samples[r] : "—", sb = b.kit.hasSample(r) ? b.kit.samples[r] : "—";
                if (!sa.equals(sb)) d.add("sample « " + (a.kit.hasSample(r) ? JossWin.sampleLabel(sa, a.kit.names[r]) : sa)
                        + " » ↔ « " + (b.kit.hasSample(r) ? JossWin.sampleLabel(sb, b.kit.names[r]) : sb) + " »");
                if (a.kit.hasSample(r) && b.kit.hasSample(r) && a.kit.sampleMidi[r] != b.kit.sampleMidi[r])
                    d.add("joué par " + (a.kit.sampleMidi[r] ? "la boîte à rythme" : "le sample") + " ↔ "
                            + (b.kit.sampleMidi[r] ? "la boîte à rythme" : "le sample"));
                if (!d.isEmpty()) out.add("instrument " + (r + 1) + " (" + a.kit.names[r] + ") : " + String.join(", ", d));
            }
        }
        String fa = trig(a.start) + trig(a.stop) + a.launchMode, fb = trig(b.start) + trig(b.stop) + b.launchMode;
        for (Pattern p : a.sequences) fa += trig(p.trigger);
        for (Pattern p : b.sequences) fb += trig(p.trigger);
        if (!fa.equals(fb)) out.add("réglages du footswitch différents");
        return out;
    }

    private static String trig(Trigger t) { return t == null ? "-" : t.type + ":" + t.channel + ":" + t.number + ";"; }

    private static String date(long s) {
        return s <= 0 ? "?" : new java.text.SimpleDateFormat("dd/MM HH:mm", Locale.FRENCH).format(new java.util.Date(s * 1000));
    }

    // ------------------------------------------------------------------ appliquer

    private void apply() {
        final List<Row> pull = new ArrayList<>(), push = new ArrayList<>(), add = new ArrayList<>();
        for (Row w : rows) {
            if (w.choice.equals(PULL)) pull.add(w);
            else if (w.choice.equals(PUSH)) push.add(w);
            else if (w.choice.equals(ADD)) add.add(w);
        }
        if (pull.isEmpty() && push.isEmpty() && add.isEmpty()) {
            JOptionPane.showMessageDialog(win, "Aucune action choisie : tout reste tel quel.", "AblejossLink",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (!pull.isEmpty() && local == null) {
            JOptionPane.showMessageDialog(win, "Choisis d'abord sur " + Os.THE + " le dossier pour JossLink de cette "
                    + "setlist (bouton « Changer… »).", "AblejossLink", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        StringBuilder b = new StringBuilder();
        if (!pull.isEmpty()) {
            b.append("Récupérer sur ").append(Os.THE).append(" (version de l'appareil) :\n");
            for (Row w : pull) b.append("   ").append(Setlist.title(w.rel)).append('\n');
        }
        if (!push.isEmpty()) {
            b.append("REMPLACER sur l'appareil par la version de ").append(Os.THE).append(" :\n");
            for (Row w : push) b.append("   ").append(Setlist.title(w.rel)).append('\n');
            b.append("   (les versions de l'appareil sont d'abord sauvegardées sur ").append(Os.THE).append(")\n");
        }
        if (!add.isEmpty()) {
            b.append("Ajouter à l'appareil :\n");
            for (Row w : add) b.append("   ").append(Setlist.title(w.rel)).append('\n');
        }
        b.append("\nDans JossLink : enregistre ton travail avant, et recharge la setlist après.");
        if (JOptionPane.showConfirmDialog(win, b.toString(), "Appliquer ?", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE) != JOptionPane.OK_OPTION) return;
        final File loc = local;
        final String sl = name;
        work("Synchronisation…", () -> doApply(loc, sl, pull, push, add), msg -> {
            JOptionPane.showMessageDialog(win, msg, "AblejossLink", JOptionPane.INFORMATION_MESSAGE);
            load(sl);
        });
    }

    String doApply(File loc, String sl, List<Row> pull, List<Row> push, List<Row> add) throws Exception {
        String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd HH'h'mm ss", Locale.FRENCH).format(new java.util.Date());
        File backupBase = loc != null ? loc : new File(System.getProperty("user.home"), "JossLink Sauvegardes");
        File devBackup = new File(backupBase, "Sauvegardes appareil/" + stamp);
        File macBackup = new File(backupBase, "Sauvegardes " + (Os.MAC ? "Mac" : "ordinateur") + "/" + stamp);
        File tmp = Files.createTempDirectory("ablejoss").toFile();
        int sounds = 0;
        List<String> lines = new ArrayList<>();
        try {
            // ← récupérer : la version de l'appareil va sur l'ordinateur (l'ancienne y est sauvegardée)
            for (Row w : pull) {
                progress("Récupération · " + Setlist.title(w.rel));
                File lf = new File(loc, "Morceaux/" + w.rel + ".json");
                if (lf.isFile()) copy(lf, new File(macBackup, "Morceaux/" + w.rel + ".json"));
                PrepSend.pull(adb, dev.serial, root + "/Morceaux/" + w.rel + ".json", lf);
                Song s = Song.fromJson(new org.json.JSONObject(new String(Files.readAllBytes(lf.toPath()),
                        StandardCharsets.UTF_8)));
                Set<String> need = soundsOf(s);
                Map<String, String> dm = PrepSend.md5s(adb, dev.serial, root + "/Sons", need);
                for (String n : need) {
                    File f = new File(loc, "Sons/" + n);
                    String h = dm.get(n);
                    if (h == null || (f.isFile() && h.equals(PrepHarmony.md5(f)))) continue;
                    if (f.isFile()) copy(f, new File(macBackup, "Sons/" + n));
                    Sounds.makeRoom(loc, n, h, w.rel, macBackup);
                    PrepSend.pull(adb, dev.serial, root + "/Sons/" + n, f);
                    sounds++;
                }
            }
            if (!pull.isEmpty()) { // la setlist de l'ordinateur reçoit les morceaux récupérés, dans l'ordre de l'appareil
                Setlist ls = localSetlist(loc, sl);
                List<String> got = new ArrayList<>();
                for (Row w : pull) if (!ls.songs.contains(w.rel)) got.add(w.rel);
                if (!got.isEmpty()) {
                    PrepSend.mergeNew(ls.songs, devSl.songs, got); // ajoute à sa place, dans ls.songs
                }
                ls.name = sl;
                File f = new File(loc, "Setlists/" + sl + ".json");
                if (f.isFile()) copy(f, new File(macBackup, "Setlists/" + sl + ".json"));
                f.getParentFile().mkdirs();
                Files.write(f.toPath(), ls.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
                lines.add("✓ " + pull.size() + " morceau(x) récupéré(s) sur " + Os.THE + ".");
            }
            // → remplacer / ajouter sur l'appareil (les versions remplacées sont sauvegardées avant)
            List<Row> send = new ArrayList<>(push);
            send.addAll(add);
            Map<String, String> devSounds = null;
            for (Row w : send) {
                progress("Envoi · " + Setlist.title(w.rel));
                File lf = new File(loc, "Morceaux/" + w.rel + ".json");
                if (w.devMd5 != null) {
                    String old = PrepSend.pullText(adb, dev.serial, root + "/Morceaux/" + w.rel + ".json", tmp);
                    File bf = new File(devBackup, "Morceaux/" + w.rel + ".json");
                    bf.getParentFile().mkdirs();
                    Files.write(bf.toPath(), old.getBytes(StandardCharsets.UTF_8));
                }
                Song s = Song.fromJson(new org.json.JSONObject(new String(Files.readAllBytes(lf.toPath()),
                        StandardCharsets.UTF_8)));
                if (Sounds.beforePush(s, new File(loc, "Sons"), ns -> PrepSend.md5s(adb, dev.serial, root + "/Sons", ns))) {
                    copy(lf, new File(macBackup, "Morceaux/" + w.rel + ".json"));
                    Files.write(lf.toPath(), s.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
                }
                Set<String> need = soundsOf(s);
                if (devSounds == null) devSounds = new HashMap<>();
                devSounds.putAll(PrepSend.md5s(adb, dev.serial, root + "/Sons", need));
                for (String n : need) {
                    File f = new File(loc, "Sons/" + n);
                    if (!f.isFile() || PrepHarmony.md5(f).equals(devSounds.get(n))) continue;
                    PrepSend.push(adb, dev.serial, f, root + "/Sons/" + n);
                    sounds++;
                }
                int k = w.rel.lastIndexOf('/');
                if (k > 0) PrepSend.mkdirs(adb, dev.serial, root + "/Morceaux/" + w.rel.substring(0, k));
                PrepSend.push(adb, dev.serial, lf, root + "/Morceaux/" + w.rel + ".json");
            }
            if (!push.isEmpty()) lines.add("✓ " + push.size() + " morceau(x) remplacé(s) sur l'appareil (anciennes versions : "
                    + devBackup.getAbsolutePath() + ").");
            if (!add.isEmpty()) {
                List<String> news = new ArrayList<>();
                for (Row w : add) if (!devSl.songs.contains(w.rel)) news.add(w.rel);
                if (!news.isEmpty()) {
                    String old = PrepSend.pullText(adb, dev.serial, root + "/Setlists/" + sl + ".json", tmp);
                    File bf = new File(devBackup, "Setlists/" + sl + ".json");
                    bf.getParentFile().mkdirs();
                    Files.write(bf.toPath(), old.getBytes(StandardCharsets.UTF_8));
                    Setlist ds = PrepSend.parseSetlist(old);
                    List<String> order = locSl != null ? locSl.songs : news;
                    PrepSend.mergeNew(ds.songs, order, news); // ajoute à sa place, dans ds.songs
                    ds.name = sl;
                    File f = new File(tmp, "setlist.json");
                    Files.write(f.toPath(), ds.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
                    PrepSend.push(adb, dev.serial, f, root + "/Setlists/" + sl + ".json");
                }
                lines.add("✓ " + add.size() + " morceau(x) ajouté(s) à l'appareil et à sa setlist.");
            }
            if (sounds > 0) lines.add("✓ " + sounds + " son(s) copié(s).");
            lines.add("");
            lines.add("Dans JossLink : Load → Setlists → " + sl + ".");
            return String.join("\n", lines);
        } finally {
            deleteTree(tmp);
        }
    }

    /** Sons utilisés par un morceau : samples du kit (et des séquences) et piste audio. */
    static Set<String> soundsOf(Song s) {
        Set<String> out = new TreeSet<>();
        if (s.kit != null) for (int r = 0; r < Kit.SIZE; r++) if (s.kit.hasSample(r)) out.add(s.kit.samples[r]);
        for (Pattern p : s.sequences)
            if (p.kit != null) for (int r = 0; r < Kit.SIZE; r++) if (p.kit.hasSample(r)) out.add(p.kit.samples[r]);
        for (Song.AudioClip c : s.clips) out.add(c.file);
        return out;
    }

    // ------------------------------------------------------------------ ajouter un projet Ableton

    static final class NewSong {
        PrepProject pp;
        Song song;
        String rel;
        boolean exists;
        File sounds;
        final List<String> recap = new ArrayList<>(), warn = new ArrayList<>(), notes = new ArrayList<>();
        int kept, moved, fresh;
    }

    private void addProject() {
        File als = chooseAls();
        if (als == null) return;
        final String sl = name;
        work("Lecture de « " + als.getName() + " » et des morceaux de la setlist…", () -> buildNew(als, sl), ns -> {
            if (ns.exists) {
                Object[] o = {"Remplacer « " + Setlist.title(ns.rel) + " » sur l'appareil", "Annuler"};
                int c = JOptionPane.showOptionDialog(win, "« " + Setlist.title(ns.rel) + " » est déjà sur l'appareil "
                                + "(protégé). Le remplacer par cette nouvelle conversion ?\n(La version de l'appareil sera "
                                + "d'abord sauvegardée sur " + Os.THE + ".)", "Déjà sur l'appareil",
                        JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, o, o[1]);
                if (c != 0) { deleteTree(ns.sounds); status.setText(" "); return; }
            }
            previewNew(ns, sl);
        });
    }

    private File chooseAls() {
        File start = owner.dir != null ? owner.dir : new File(System.getProperty("user.home"));
        if (Os.MAC) {
            java.awt.FileDialog fd = new java.awt.FileDialog(win, "Projet Ableton (.als) à ajouter", java.awt.FileDialog.LOAD);
            fd.setDirectory(start.getAbsolutePath());
            fd.setFilenameFilter((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".als"));
            fd.setVisible(true);
            return fd.getFile() == null ? null : new File(fd.getDirectory(), fd.getFile());
        }
        javax.swing.JFileChooser fc = new javax.swing.JFileChooser(start);
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Projet Ableton (.als)", "als"));
        fc.setDialogTitle("Projet Ableton (.als) à ajouter");
        return fc.showOpenDialog(win) == javax.swing.JFileChooser.APPROVE_OPTION ? fc.getSelectedFile() : null;
    }

    /**
     * Convertit le projet, puis range ses instruments selon la setlist de l'appareil : chaque son déjà présent
     * dans la setlist (reconnu à son contenu) reprend sa ligne et ses réglages (nom, note, canal…), les autres
     * prennent les lignes libres.
     */
    NewSong buildNew(File als, String sl) throws Exception {
        NewSong ns = new NewSong();
        ns.pp = new PrepProject(als);
        ns.pp.analyze();
        if (ns.pp.error != null) throw new Exception(ns.pp.error);
        owner.loadProject(ns.pp);
        owner.guessNotes(ns.pp);
        // la setlist de l'appareil
        File tmp = Files.createTempDirectory("ablejoss").toFile();
        Map<String, Song> devSongs = new LinkedHashMap<>();
        Set<String> devSamples = new LinkedHashSet<>();
        Setlist ds;
        try {
            ds = PrepSend.parseSetlist(PrepSend.pullText(adb, dev.serial, root + "/Setlists/" + sl + ".json", tmp));
            for (String rel : ds.songs) {
                progress("Lecture · " + Setlist.title(rel));
                try {
                    Song s = Song.fromJson(new org.json.JSONObject(PrepSend.pullText(adb, dev.serial,
                            root + "/Morceaux/" + rel + ".json", tmp)));
                    devSongs.put(rel, s);
                    devSamples.addAll(soundsOf(s));
                } catch (Exception ignored) { // morceau absent : ignoré
                }
            }
        } finally {
            deleteTree(tmp);
        }
        String folder = sl;
        if (!ds.songs.isEmpty() && ds.songs.get(0).contains("/")) folder = ds.songs.get(0).substring(0, ds.songs.get(0).lastIndexOf('/'));
        ns.rel = folder + "/" + PrepExport.cleanName(ns.pp.name);
        String want = bare(PrepExport.cleanName(ns.pp.name));
        for (String r : ds.songs) // même morceau, numéroté dans la setlist (« 12_Punk en carton »)
            if (bare(Setlist.title(r)).equalsIgnoreCase(want)) { ns.rel = r; break; }
        ns.exists = !PrepSend.md5s(adb, dev.serial, root + "/Morceaux", java.util.Collections.singleton(ns.rel + ".json")).isEmpty();
        Song previous = devSongs.remove(ns.rel); // remplacement : la nouvelle version ne se cale pas sur l'ancienne
        // empreintes des sons de l'appareil (un nom déjà pris n'est repris que pour le même son)
        progress("Empreintes des sons de l'appareil…");
        Set<String> devNames = new TreeSet<>(PrepSend.listNames(adb, dev.serial, root + "/Sons", ""));
        final Map<String, String> devHash = PrepSend.md5s(adb, dev.serial, root + "/Sons", devNames);
        // conversion
        progress("Conversion de « " + ns.pp.name + " »…");
        ns.sounds = Files.createTempDirectory("ablejoss-sons").toFile();
        Song s = PrepExport.build(ns.pp, ns.pp.rowOfNote(), ns.pp.useSample, ns.sounds, devHash::get, ns.warn);
        s.name = PrepExport.cleanName(ns.pp.name);
        final File snd = ns.sounds;
        java.util.function.Function<String, String> hash = n -> {
            File f = new File(snd, n);
            return f.isFile() ? PrepHarmony.md5(f) : devHash.get(n);
        };
        // rangement selon la setlist
        int[] hits = PrepHarmony.hits(s);
        if (!devSongs.isEmpty()) {
            Map<String, Song> all = new LinkedHashMap<>(devSongs);
            all.put(ns.rel, s);
            PrepHarmony.Plan pl = PrepHarmony.plan(all, null, hash);
            int[] mv = pl.moves.get(ns.rel);
            for (int r = 0; r < Kit.SIZE; r++) {
                if (hits[r] == 0 || mv[r] < 0) continue;
                String id = PrepHarmony.identity(s.kit, r, hash);
                boolean inSetlist = false;
                for (Song o : devSongs.values()) {
                    int[] h = PrepHarmony.hits(o);
                    for (int q = 0; q < Kit.SIZE && !inSetlist; q++)
                        if (h[q] > 0 && id.equals(PrepHarmony.identity(o.kit, q, hash))) inSetlist = true;
                    if (inSetlist) break;
                }
                if (inSetlist) ns.kept++;
                else ns.fresh++;
                if (mv[r] != r) ns.moved++;
            }
            for (String n : pl.notes) if (n.startsWith(Setlist.title(ns.rel) + " :")) ns.notes.add(n);
            PrepHarmony.apply(s, mv, pl.set.kit);
            Set<String> titles = new java.util.HashSet<>();
            for (String r : devSongs.keySet()) titles.add(Setlist.title(r));
            Sounds.clean(s, titles, ns.sounds, devHash::get, ns.sounds, local == null ? null : new File(local, "Sons"));
            int[] rowOfNote = ns.pp.rowOfNote().clone();
            for (int n = 0; n < rowOfNote.length; n++)
                if (rowOfNote[n] >= 0 && rowOfNote[n] < mv.length && mv[rowOfNote[n]] >= 0) rowOfNote[n] = mv[rowOfNote[n]];
            ns.recap.addAll(PrepExport.recap(ns.pp, s, rowOfNote));
        } else {
            ns.recap.addAll(PrepExport.recap(ns.pp, s, ns.pp.rowOfNote()));
        }
        ns.song = s;
        return ns;
    }

    /** Titre sans numéro devant : « 12_Punk en carton » → « Punk en carton ». */
    static String bare(String t) { return t.replaceFirst("^\\d+\\s*[_.\\- ]\\s*", "").trim(); }

    private void previewNew(NewSong ns, String sl) {
        StringBuilder b = new StringBuilder();
        b.append("« ").append(Setlist.title(ns.rel)).append(" » → setlist « ").append(sl).append(" » de « ")
                .append(dev.label).append(" »\n\n");
        b.append(String.format(Locale.FRENCH, "%d séquence(s), %s%s%n", ns.song.sequences.size(),
                ns.song.arrangement.isEmpty() ? "mode session" : ns.song.arrangement.size() + " bloc(s)",
                ns.song.clips.isEmpty() ? "" : ", piste audio : " + ns.song.clips.size() + " son(s)"));
        b.append(String.format(Locale.FRENCH, "Instruments : %d son(s) déjà dans la setlist (même ligne et mêmes réglages "
                + "que dans les autres morceaux), %d nouveau(x) son(s) sur des lignes libres.%n", ns.kept, ns.fresh));
        b.append("Les réglages d'instruments de la setlist (notes, noms, canal…) ne changent pas.\n\n");
        for (String l : ns.recap) b.append("  ").append(l).append('\n');
        for (String n : ns.notes) b.append("• ").append(n).append('\n');
        for (String w : ns.warn) b.append("⚠ ").append(w).append('\n');
        JTextArea ta = new JTextArea(b.toString());
        ta.setEditable(false);
        ta.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane sp = new JScrollPane(ta);
        sp.setPreferredSize(new Dimension(760, 420));
        // place dans la setlist
        List<String> order = devSl != null ? new ArrayList<>(devSl.songs) : new ArrayList<>();
        order.remove(ns.rel);
        String[] places = new String[order.size() + 1];
        places[0] = "À la fin de la setlist";
        for (int i = 0; i < order.size(); i++) places[i + 1] = "Après « " + Setlist.title(order.get(i)) + " »";
        JComboBox<String> where = new JComboBox<>(places);
        int at = devSl != null ? devSl.songs.indexOf(ns.rel) : -1;
        if (at > 0) where.setSelectedIndex(at); // remplacement : même place
        JPanel p = new JPanel(new BorderLayout(6, 8));
        p.add(sp, BorderLayout.CENTER);
        JPanel wp = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        wp.add(new JLabel("Place dans la setlist :"));
        wp.add(where);
        p.add(wp, BorderLayout.SOUTH);
        Object[] o = {ns.exists ? "Remplacer sur l'appareil" : "Ajouter à l'appareil", "Annuler"};
        int c = JOptionPane.showOptionDialog(win, p, "Ajouter un projet Ableton", JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE, null, o, o[0]);
        if (c != 0) {
            deleteTree(ns.sounds);
            status.setText(" ");
            return;
        }
        final int pos = where.getSelectedIndex();
        final File loc = local;
        work("Envoi de « " + Setlist.title(ns.rel) + " »…", () -> sendNew(ns, sl, order, pos, loc), msg -> {
            JOptionPane.showMessageDialog(win, msg, "AblejossLink", JOptionPane.INFORMATION_MESSAGE);
            load(sl);
        });
    }

    String sendNew(NewSong ns, String sl, List<String> order, int pos, File loc) throws Exception {
        File tmp = Files.createTempDirectory("ablejoss").toFile();
        String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd HH'h'mm ss", Locale.FRENCH).format(new java.util.Date());
        File backupBase = loc != null ? loc : new File(System.getProperty("user.home"), "JossLink Sauvegardes");
        File devBackup = new File(backupBase, "Sauvegardes appareil/" + stamp);
        try {
            // sons nouveaux (absents de l'appareil, ou différents sous le même nom)
            Set<String> need = soundsOf(ns.song);
            Map<String, String> dm = PrepSend.md5s(adb, dev.serial, root + "/Sons", need);
            int sounds = 0;
            for (String n : need) {
                File f = new File(ns.sounds, n);
                if (!f.isFile() || PrepHarmony.md5(f).equals(dm.get(n))) continue;
                progress("Envoi du son « " + n + " »…");
                PrepSend.push(adb, dev.serial, f, root + "/Sons/" + n);
                sounds++;
            }
            // le morceau (l'ancienne version est sauvegardée)
            if (ns.exists) {
                String old = PrepSend.pullText(adb, dev.serial, root + "/Morceaux/" + ns.rel + ".json", tmp);
                File bf = new File(devBackup, "Morceaux/" + ns.rel + ".json");
                bf.getParentFile().mkdirs();
                Files.write(bf.toPath(), old.getBytes(StandardCharsets.UTF_8));
            }
            byte[] json = ns.song.toJson().toString(2).getBytes(StandardCharsets.UTF_8);
            File sf = new File(tmp, "song.json");
            Files.write(sf.toPath(), json);
            PrepSend.mkdirs(adb, dev.serial, root + "/Morceaux/" + ns.rel.substring(0, ns.rel.lastIndexOf('/')));
            PrepSend.push(adb, dev.serial, sf, root + "/Morceaux/" + ns.rel + ".json");
            // la setlist de l'appareil
            String old = PrepSend.pullText(adb, dev.serial, root + "/Setlists/" + sl + ".json", tmp);
            File bf = new File(devBackup, "Setlists/" + sl + ".json");
            bf.getParentFile().mkdirs();
            Files.write(bf.toPath(), old.getBytes(StandardCharsets.UTF_8));
            Setlist ds = PrepSend.parseSetlist(old);
            ds.songs.remove(ns.rel);
            int at = pos <= 0 ? ds.songs.size() : Math.min(ds.songs.size(), ds.songs.indexOf(order.get(pos - 1)) + 1);
            if (at <= 0 && pos > 0) at = ds.songs.size();
            ds.songs.add(at, ns.rel);
            ds.name = sl;
            File lf = new File(tmp, "setlist.json");
            Files.write(lf.toPath(), ds.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
            PrepSend.push(adb, dev.serial, lf, root + "/Setlists/" + sl + ".json");
            // la copie sur l'ordinateur
            String copied = "";
            if (loc != null) {
                File mf = new File(loc, "Morceaux/" + ns.rel + ".json");
                mf.getParentFile().mkdirs();
                Files.write(mf.toPath(), json);
                File[] fs = ns.sounds.listFiles();
                if (fs != null) for (File f : fs) {
                    Sounds.makeRoom(loc, f.getName(), PrepHarmony.md5(f), ns.rel, new File(backupBase, "Sauvegardes "
                            + (Os.MAC ? "Mac" : "ordinateur") + "/" + stamp));
                    copy(f, new File(loc, "Sons/" + f.getName()));
                }
                File lsf = new File(loc, "Setlists/" + sl + ".json");
                lsf.getParentFile().mkdirs();
                Files.write(lsf.toPath(), ds.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
                copied = "\nCopie sur " + Os.THE + " : " + loc.getAbsolutePath();
            }
            return "✓ « " + Setlist.title(ns.rel) + " » " + (ns.exists ? "remplacé" : "ajouté") + " sur « " + dev.label
                    + " », place " + (at + 1) + "/" + ds.songs.size() + " de la setlist « " + sl + " »"
                    + (sounds > 0 ? ", " + sounds + " son(s) envoyé(s)" : "") + "." + copied
                    + (ns.exists ? "\nAncienne version sauvegardée : " + devBackup.getAbsolutePath() : "")
                    + "\n\nDans JossLink : Load → Setlists → " + sl + ".";
        } finally {
            deleteTree(tmp);
            deleteTree(ns.sounds);
        }
    }

    // ------------------------------------------------------------------ outils

    static void copy(File from, File to) throws Exception {
        to.getParentFile().mkdirs();
        Files.copy(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    static void deleteTree(File f) {
        if (f == null) return;
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) deleteTree(x);
        f.delete();
    }

    // ------------------------------------------------------------------ tableau

    private final class Model extends AbstractTableModel {
        private final String[] cols = {"Morceau", "Appareil", Os.MAC ? "Mac" : Os.WIN ? "PC" : "Ordinateur", "Différence", "Action"};

        @Override public int getRowCount() { return rows.size(); }

        @Override public int getColumnCount() { return cols.length; }

        @Override public String getColumnName(int c) { return cols[c]; }

        @Override public boolean isCellEditable(int r, int c) { return c == 4 && rows.get(r).choices.length > 1; }

        @Override
        public Object getValueAt(int r, int c) {
            Row w = rows.get(r);
            switch (c) {
                case 0: return Setlist.title(w.rel);
                case 1: return w.devMd5 == null ? "—" : "✓ " + date(w.devTime) + (w.inDevSl ? "" : " (hors setlist)");
                case 2: return w.locMd5 == null ? "—" : "✓ " + date(w.locTime) + (w.inLocSl ? "" : " (hors setlist)");
                case 3:
                    switch (w.state) {
                        case SAME: return "identique";
                        case DIFF: return "différent · plus récent sur " + (w.devTime >= w.locTime ? "l'appareil" : Os.THE);
                        case DEV_ONLY: return "seulement sur l'appareil";
                        case MAC_ONLY: return "seulement sur " + Os.THE;
                        default: return "fichier introuvable";
                    }
                default: return w.choice;
            }
        }

        @Override
        public void setValueAt(Object v, int r, int c) {
            if (c == 4 && v != null) rows.get(r).choice = v.toString();
        }
    }

    {
        // l'éditeur de la colonne Action propose les choix de la ligne
        table.setDefaultEditor(Object.class, null);
        table.getColumnModel().getColumn(4).setCellEditor(new DefaultCellEditor(new JComboBox<String>()) {
            @Override
            public java.awt.Component getTableCellEditorComponent(JTable t, Object value, boolean sel, int row, int col) {
                @SuppressWarnings("unchecked")
                JComboBox<String> cb = (JComboBox<String>) getComponent();
                cb.removeAllItems();
                for (String s : rows.get(row).choices) cb.addItem(s);
                cb.setSelectedItem(value);
                return cb;
            }
        });
    }
}
