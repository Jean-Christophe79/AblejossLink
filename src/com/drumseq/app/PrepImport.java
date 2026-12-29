package com.drumseq.app;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import javax.swing.DefaultCellEditor;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

/**
 * « Ajouter un morceau depuis Ableton » : le projet est converti, chaque pad d'Ableton reçoit une ligne JossLink
 * calée sur la setlist (même son → même ligne et mêmes réglages, son nouveau → ligne libre), et l'utilisateur
 * corrige ce tableau avant de créer le morceau. Ensuite seul le morceau JossLink compte.
 */
final class PrepImport {
    private PrepImport() { }

    /** Ce que la setlist joue sur chaque ligne : le son le plus répandu et ses réglages. */
    static final class Ref {
        final String[] id = new String[Kit.SIZE];
        final int[] songs = new int[Kit.SIZE];
        Kit kit = Kit.defaults();
        int channel = 10;
        String machine;
        /** Identité → nombre de morceaux qui jouent ce son, par ligne. */
        final Map<String, int[]> votes = new HashMap<>();

        boolean used(int r) { return id[r] != null; }
    }

    static Ref ref(Map<String, Song> songs, String skip, Function<String, String> hash) {
        Ref f = new Ref();
        Map<String, Integer>[] count = newMaps();
        Map<String, int[]> best = new HashMap<>(); // ligne:identité → {coups, index du morceau}
        List<Song> list = new ArrayList<>();
        Map<Integer, Integer> channels = new HashMap<>();
        for (Map.Entry<String, Song> e : songs.entrySet()) {
            if (e.getKey().equals(skip)) continue;
            Song s = e.getValue();
            list.add(s);
            channels.merge(s.kit.channel, 1, Integer::sum);
            int[] h = PrepHarmony.hits(s);
            for (int r = 0; r < Kit.SIZE; r++) {
                if (h[r] == 0) continue;
                String id = PrepHarmony.identity(s.kit, r, hash);
                count[r].merge(id, 1, Integer::sum);
                f.votes.computeIfAbsent(id, k -> new int[Kit.SIZE])[r]++;
                int[] b = best.get(r + ":" + id);
                if (b == null || h[r] > b[0]) best.put(r + ":" + id, new int[]{h[r], list.size() - 1});
            }
        }
        int bc = -1;
        for (Map.Entry<Integer, Integer> c : channels.entrySet()) if (c.getValue() > bc) { bc = c.getValue(); f.channel = c.getKey(); }
        Map<String, Integer> machines = new HashMap<>();
        for (Song s : list) machines.merge(DrumMaps.machine(s.kit.name).name, 1, Integer::sum);
        int bm = -1;
        for (Map.Entry<String, Integer> c : machines.entrySet()) if (c.getValue() > bm) { bm = c.getValue(); f.machine = c.getKey(); }
        for (int r = 0; r < Kit.SIZE; r++) {
            String top = null;
            int n = 0;
            for (Map.Entry<String, Integer> e : count[r].entrySet()) if (e.getValue() > n) { n = e.getValue(); top = e.getKey(); }
            if (top == null) continue;
            f.id[r] = top;
            f.songs[r] = n;
            Kit k = list.get(best.get(r + ":" + top)[1]).kit;
            copyRow(k, r, f.kit, r);
        }
        return f;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Integer>[] newMaps() {
        Map<String, Integer>[] m = new Map[Kit.SIZE];
        for (int i = 0; i < Kit.SIZE; i++) m[i] = new HashMap<>();
        return m;
    }

    static void copyRow(Kit from, int a, Kit to, int b) {
        to.names[b] = from.names[a];
        to.notes[b] = from.notes[a];
        to.samples[b] = from.samples[a];
        to.sampleMidi[b] = from.sampleMidi[a];
    }

    /** Un import en cours. */
    static final class Imp {
        PrepProject pp;
        Song s0;
        /** Le mode d'import a changé dans la fenêtre : le morceau doit être reconverti. */
        boolean reconvert;
        File sounds;
        final List<String> warn = new ArrayList<>();
        Ref ref;
        Function<String, String> hash;
        /** Pads joués (notes), du plus joué au moins joué. */
        final List<Integer> notes = new ArrayList<>();
        int[] row0, prop, choice;
        final Map<Integer, String> padName = new HashMap<>(), sample = new HashMap<>(), id = new HashMap<>();
        Map<Integer, Integer> usage;
        String replace; // morceau de la setlist remplacé (« dossier/nom »), sinon null
        String folderName;
        /** Pads dont le sample est protégé par Ableton (chiffré, illisible hors de Live). */
        final java.util.Set<Integer> prot = new HashSet<>();
    }

    static void run(JossWin w) {
        File als = chooseAls(w);
        if (als == null) return;
        w.work("Lecture et conversion de « " + als.getName() + " »…", () -> prepare(w, als, null), imp -> dialog(w, imp));
    }

    // ------------------------------------------------------------------ revenir sur un import

    /** Projet Ableton d'origine de chaque morceau, et les choix d'import : « .ablejoss-sources.properties » du dossier. */
    static final String SOURCES = ".ablejoss-sources.properties";

    /** Sample d'un pad chiffré par Ableton (bibliothèque, pack) : à exporter en WAV dans Live pour l'avoir. */
    static final String PROTECTED = "⚠ protégé par Ableton : à exporter en WAV";

    /** Lignes d'un morceau dont le sample d'Ableton est protégé (retenues à l'import). */
    static boolean[] protectedRows(JossFolder f, String rel) {
        boolean[] out = new boolean[Kit.SIZE];
        String v = f == null || rel == null ? null : sources(f).getProperty(rel + ".protege");
        if (v != null) for (String x : v.split(",")) {
            try { int r = Integer.parseInt(x.trim()); if (r >= 0 && r < Kit.SIZE) out[r] = true; }
            catch (NumberFormatException ignored) { /* entrée abîmée : ignorée */ }
        }
        return out;
    }

    static java.util.Properties sources(JossFolder f) {
        java.util.Properties p = new java.util.Properties();
        try (java.io.Reader r = new java.io.InputStreamReader(new java.io.FileInputStream(new File(f.dir, SOURCES)),
                java.nio.charset.StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (Exception ignored) { /* pas encore de fichier */ }
        return p;
    }

    static void saveSources(JossFolder f, java.util.Properties p) {
        try (java.io.Writer wr = new java.io.OutputStreamWriter(new java.io.FileOutputStream(new File(f.dir, SOURCES)),
                java.nio.charset.StandardCharsets.UTF_8)) {
            p.store(wr, "AblejossLink : projet Ableton d'origine de chaque morceau et choix d'import");
        } catch (Exception ignored) { /* pas grave : on redemandera le projet */ }
    }

    /** Le morceau a été renommé : son origine suit. */
    static void renamed(JossFolder f, String from, String to) {
        java.util.Properties p = sources(f);
        for (String k : new String[]{"", ".choix", ".protege"}) {
            String v = p.getProperty(from + k);
            if (v == null) continue;
            p.remove(from + k);
            p.setProperty(to + k, v);
        }
        saveSources(f, p);
    }

    /** Les lignes ont changé de place (DrumSet) : celles dont le sample d'Ableton est protégé suivent. */
    static void moved(JossFolder f, java.util.Map<String, int[]> moves) {
        java.util.Properties p = sources(f);
        boolean any = false;
        for (java.util.Map.Entry<String, int[]> e : moves.entrySet()) {
            String k = e.getKey() + ".protege";
            if (p.getProperty(k) == null) continue;
            boolean[] was = protectedRows(f, e.getKey());
            StringBuilder b = new StringBuilder();
            for (int r = 0; r < Kit.SIZE; r++) if (was[r] && e.getValue()[r] >= 0) b.append(b.length() == 0 ? "" : ",").append(e.getValue()[r]);
            if (b.length() == 0) p.remove(k);
            else p.setProperty(k, b.toString());
            any = true;
        }
        if (any) saveSources(f, p);
    }

    private static String choices(PrepProject pp) {
        return (pp.withArrangement ? "arr" : "-") + "," + (pp.withSession ? "ses" : "-") + "," + pp.how + "," + (pp.clipsOnly ? "clips" : "-");
    }

    private static void applyChoices(PrepProject pp, String c) {
        if (c == null) return;
        String[] v = c.split(",");
        if (v.length < 4) return;
        pp.withArrangement = v[0].equals("arr");
        pp.withSession = v[1].equals("ses");
        try { pp.how = Integer.parseInt(v[2]); } catch (NumberFormatException ignored) { /* garde le défaut */ }
        pp.clipsOnly = v[3].equals("clips");
        if (!pp.withArrangement && !pp.withSession) pp.withArrangement = true;
    }

    /** Projet Ableton d'un morceau importé avant qu'on retienne l'origine : un .als du même nom près du dossier. */
    private static File guessAls(JossFolder f, String title) {
        String want = PrepDevice.bare(PrepExport.cleanName(title));
        File best = null;
        java.util.ArrayDeque<File[]> todo = new java.util.ArrayDeque<>();
        File top = f.dir.getParentFile();
        if (top == null) return null;
        todo.add(new File[]{top, new File("0")});
        while (!todo.isEmpty()) {
            File[] cur = todo.poll();
            int depth = Integer.parseInt(cur[1].getName());
            File[] fs = cur[0].listFiles();
            if (fs == null) continue;
            for (File x : fs) {
                String n = x.getName();
                if (n.startsWith(".") || n.equals("Backup") || n.startsWith("Sauvegardes")) continue;
                if (x.isDirectory()) { if (depth < 3) todo.add(new File[]{x, new File(String.valueOf(depth + 1))}); continue; }
                if (!n.toLowerCase(Locale.ROOT).endsWith(".als")) continue;
                String t = PrepDevice.bare(PrepExport.cleanName(n.substring(0, n.length() - 4)));
                if (t.equalsIgnoreCase(want) && (best == null || x.lastModified() > best.lastModified())) best = x;
            }
        }
        return best;
    }

    /**
     * Revenir sur l'import d'un morceau de la setlist (Arrangement / Session, découpage, instruments) : il est
     * reconverti depuis son projet Ableton, sans repasser par « Ajouter depuis Ableton ».
     */
    static void reopen(JossWin w, String rel) {
        java.util.Properties p = sources(w.folder);
        String path = p.getProperty(rel);
        File als = path != null && new File(path).isFile() ? new File(path) : guessAls(w.folder, Setlist.title(rel));
        if (als == null) {
            JOptionPane.showMessageDialog(w.frame, "Je ne retrouve pas le projet Ableton de « " + Setlist.title(rel)
                    + " ».\nChoisis-le une fois : AblejossLink s'en souviendra.", "AblejossLink", JOptionPane.INFORMATION_MESSAGE);
            als = chooseAls(w);
            if (als == null) return;
        }
        final File f = als;
        final String c = p.getProperty(rel + ".choix");
        w.work("Lecture de « " + f.getName() + " »…", () -> {
            return prepare(w, f, rel, c);
        }, imp -> dialog(w, imp));
    }

    private static File chooseAls(JossWin w) {
        String last = w.prefs.get("alsDir", w.prefs.get("dir", System.getProperty("user.home")));
        File start = new File(last);
        File f;
        if (Os.MAC) {
            java.awt.FileDialog fd = new java.awt.FileDialog(w.frame, "Projet Ableton (.als) à ajouter", java.awt.FileDialog.LOAD);
            fd.setDirectory(start.getAbsolutePath());
            fd.setFilenameFilter((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".als"));
            fd.setVisible(true);
            f = fd.getFile() == null ? null : new File(fd.getDirectory(), fd.getFile());
        } else {
            javax.swing.JFileChooser fc = new javax.swing.JFileChooser(start);
            fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Projet Ableton (.als)", "als"));
            fc.setDialogTitle("Projet Ableton (.als) à ajouter");
            f = fc.showOpenDialog(w.frame) == javax.swing.JFileChooser.APPROVE_OPTION ? fc.getSelectedFile() : null;
        }
        if (f != null && f.getParentFile() != null && f.getParentFile().getParentFile() != null)
            w.prefs.put("alsDir", f.getParentFile().getParent());
        return f;
    }

    /** Conversion, puis proposition de ligne pour chaque pad d'après la setlist. */
    static Imp prepare(JossWin w, File als, String replace) throws Exception { return prepare(w, als, replace, null); }

    static Imp prepare(JossWin w, File als, String replace, String choix) throws Exception {
        Imp m = new Imp();
        m.pp = new PrepProject(als);
        m.pp.analyze();
        if (m.pp.error != null) throw new Exception(m.pp.error);
        StringBuilder bad = new StringBuilder();
        for (String l : m.pp.report()) if (l.startsWith("✗")) bad.append(l).append('\n');
        if (bad.length() > 0) throw new Exception("« " + m.pp.name + " » n'est pas convertible :\n" + bad
                + "\nOuvre-le dans « Créer une setlist depuis un dossier Ableton… » pour choisir ses pistes.");
        Prep core = w.core();
        core.loadProject(m.pp);
        core.guessNotes(m.pp);
        applyChoices(m.pp, choix);   // les choix faits la dernière fois pour ce morceau
        if (w.mpcPads.isSelected()) {   // pour la MPC : chaque pad d'Ableton avec son propre sample
            int mv = PrepAssign.onePadPerRow(m.pp);
            if (mv > 0) m.warn.add("Pour la MPC : " + mv + " pad(s) sur leur propre ligne, avec leur sample.");
        }

        // morceau remplacé : même titre (numéro devant ignoré)
        String want = PrepDevice.bare(PrepExport.cleanName(m.pp.name));
        for (String r : w.setlist.songs) if (PrepDevice.bare(Setlist.title(r)).equalsIgnoreCase(want)) { m.replace = r; break; }
        if (replace != null) m.replace = replace;   // « Changer l'import » : ce morceau-là, même renommé
        m.folderName = w.setlistName;
        for (String r : w.setlist.songs) if (r.contains("/")) { m.folderName = r.substring(0, r.lastIndexOf('/')); break; }

        // conversion (sons dans un dossier temporaire ; un nom déjà pris dans la setlist n'est repris que pour le même son)
        m.sounds = Files.createTempDirectory("ablejoss-import").toFile();
        m.row0 = m.pp.rowOfNote();
        m.s0 = PrepExport.build(m.pp, m.row0, m.pp.useSample, m.sounds, w.folder::soundMd5, m.warn);
        final File snd = m.sounds;
        final JossFolder folder = w.folder;
        m.hash = n -> {
            File f = new File(snd, n);
            return f.isFile() ? PrepHarmony.md5(f) : folder.soundMd5(n);
        };
        m.ref = ref(w.songs, m.replace, m.hash);

        // ligne proposée pour chaque ligne du morceau converti
        int[] h = PrepHarmony.hits(m.s0);
        int[] target = new int[Kit.SIZE];
        Arrays.fill(target, -1);
        boolean[] taken = new boolean[Kit.SIZE];
        String[] ids = new String[Kit.SIZE];
        Integer[] order = new Integer[Kit.SIZE];
        for (int r = 0; r < Kit.SIZE; r++) {
            order[r] = r;
            if (h[r] > 0) ids[r] = PrepHarmony.identity(m.s0.kit, r, m.hash);
        }
        Arrays.sort(order, (a, b) -> Integer.compare(h[b], h[a]));
        // 1. les sons déjà dans la setlist : la ligne où le plus de morceaux les jouent
        for (int q : order) {
            if (h[q] == 0) continue;
            int[] v = m.ref.votes.get(ids[q]);
            if (v == null) continue;
            int best = -1;
            for (int r = 0; r < Kit.SIZE; r++) if (v[r] > 0 && !taken[r] && (best < 0 || v[r] > v[best])) best = r;
            if (best >= 0) { target[q] = best; taken[best] = true; }
        }
        // 2. les sons nouveaux : une ligne que la setlist n'utilise pas (la sienne, celle de son nom, une de réserve)
        for (int q : order) {
            if (h[q] == 0 || target[q] >= 0) continue;
            int r = -1;
            if (!m.ref.used(q) && !taken[q]) r = q;
            if (r < 0) {
                int g = AlsImport.guessRow(m.s0.kit.names[q], m.s0.kit.notes[q], Kit.defaults());
                if (g >= 0 && g < Kit.SIZE && !m.ref.used(g) && !taken[g]) r = g;
            }
            if (r < 0) for (int s : PrepAssign.SPARE) if (s < Kit.SIZE && !m.ref.used(s) && !taken[s]) { r = s; break; }
            if (r < 0) for (int s = 0; s < Kit.SIZE; s++) if (!taken[s]) { r = s; break; }
            if (r < 0) r = q;
            target[q] = r;
            taken[r] = true;
        }
        m.usage = m.pp.usage();
        Map<Integer, String> names = m.pp.padNames();
        Map<Integer, AlsProject.Pad> pads = m.pp.pads();
        for (Map.Entry<Integer, Integer> e : m.usage.entrySet()) if (e.getKey() >= 0 && e.getKey() < 128) m.notes.add(e.getKey());
        m.notes.sort((a, b) -> Integer.compare(m.usage.get(b), m.usage.get(a)));
        m.prop = new int[128];
        Arrays.fill(m.prop, -1);
        for (int n : m.notes) {
            int r0 = m.row0[n];
            m.prop[n] = r0 >= 0 ? target[r0] : -1;
            String pn = names.get(n);
            m.padName.put(n, pn == null ? "" : pn);
            AlsProject.Pad pad = pads.get(n);
            m.sample.put(n, pad != null && pad.hasSample() && m.pp.useSample[n] ? PrepAssign.sampleName(pad) : "");
            if (m.pp.sampleState(pad) == PrepProject.SAMPLE_PROTECTED) m.prot.add(n);
            if (r0 >= 0) m.id.put(n, ids[r0]);
        }
        m.choice = m.prop.clone();
        return m;
    }

    /** Remarque sur le choix d'une note : même son que la setlist, son nouveau, nom du pad ≠ note… */
    static String remark(Imp m, int n) {
        int r = m.choice[n];
        if (r < 0) return "ignoré";
        List<String> out = new ArrayList<>();
        for (int o : m.notes) if (o != n && m.choice[o] == r) { out.add("⚠ même ligne que la note " + o); break; }
        String id = m.id.get(n);
        if (m.ref.used(r)) {
            if (id != null && id.equals(m.ref.id[r])) out.add("même son que dans " + m.ref.songs[r] + " morceau(x)");
            else out.add("⚠ remplace « " + m.ref.kit.names[r] + " » de la setlist dans ce morceau");
        } else out.add(m.ref.votes.containsKey(id) ? "son de la setlist, ailleurs" : "nouveau son, ligne libre");
        String pf = AlsImport.family(m.padName.get(n));
        String gm = DrumMaps.sounds("General MIDI").get(n);
        String nf = gm == null ? null : AlsImport.family(gm);
        // charleston ouvert / fermé : le nom du pad et la touche se contredisent (pad renommé, ou mauvais sample)
        if (pf != null && nf != null && !pf.equals(nf) && pf.endsWith("hat") && nf.endsWith("hat"))
            out.add("⚠ pad « " + m.padName.get(n) + " » sur la touche " + n + " (« " + gm + " » dans Ableton)");
        return String.join(" · ", out);
    }

    // ------------------------------------------------------------------ fenêtre de choix

    private static void dialog(JossWin w, Imp m) {
        String[] lines = new String[Kit.SIZE + 1];
        lines[0] = "— ignorer ce pad";
        for (int r = 0; r < Kit.SIZE; r++)
            lines[r + 1] = (r + 1) + ". " + (m.ref.used(r) ? m.ref.kit.names[r] + "  (setlist)" : "libre");
        AbstractTableModel tm = new AbstractTableModel() {
            final String[] cols = {"Touche", "Pad d'Ableton", "Sample joué", "Coups", "Ligne JossLink", "Remarque"};

            @Override public int getRowCount() { return m.notes.size(); }

            @Override public int getColumnCount() { return cols.length; }

            @Override public String getColumnName(int c) { return cols[c]; }

            @Override public boolean isCellEditable(int r, int c) { return c == 4; }

            @Override
            public Object getValueAt(int i, int c) {
                int n = m.notes.get(i);
                switch (c) {
                    case 0: return n + " (" + Kit.noteName(n) + ")";
                    case 1: return m.padName.get(n);
                    case 2: return !m.sample.get(n).isEmpty() ? m.sample.get(n)
                            : m.prot.contains(n) ? PROTECTED : "— (boîte à rythme)";
                    case 3: return m.usage.get(n);
                    case 4: return lines[m.choice[n] + 1];
                    default: return remark(m, n);
                }
            }

            @Override
            public void setValueAt(Object v, int i, int c) {
                int k = Arrays.asList(lines).indexOf(String.valueOf(v));
                if (k < 0) return;
                m.choice[m.notes.get(i)] = k - 1;
                fireTableDataChanged();
            }
        };
        JTable t = new JTable(tm);
        t.setRowHeight(24);
        JComboBox<String> box = new JComboBox<>(lines);
        box.setMaximumRowCount(20);
        t.getColumnModel().getColumn(4).setCellEditor(new DefaultCellEditor(box));
        int[] wd = {80, 150, 170, 50, 210, 380};
        for (int i = 0; i < wd.length; i++) t.getColumnModel().getColumn(i).setPreferredWidth(wd[i]);
        t.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable tb, Object v, boolean sel, boolean foc, int r, int c) {
                super.getTableCellRendererComponent(tb, v, sel, foc, r, c);
                setToolTipText(String.valueOf(v));
                if (!sel) setForeground(c == 5 && String.valueOf(v).contains("⚠") ? new Color(0xB26A00)
                        : c == 4 && m.choice[m.notes.get(r)] != m.prop[m.notes.get(r)] ? new Color(0x1565C0) : tb.getForeground());
                return this;
            }
        });
        JScrollPane sp = new JScrollPane(t);
        sp.setPreferredSize(new Dimension(1060, Math.min(420, 60 + 24 * m.notes.size())));

        JPanel p = new JPanel(new BorderLayout(6, 8));
        StringBuilder head = new StringBuilder("<html><b>« " + m.pp.name + " »</b> → setlist « " + w.setlistName + " »<br>");
        head.append(String.format(Locale.FRENCH, "%d séquence(s), %s%s. ", m.s0.sequences.size(),
                m.s0.arrangement.isEmpty() ? "mode session" : m.s0.arrangement.size() + " bloc(s)",
                m.s0.clips.isEmpty() ? "" : ", piste audio"));
        head.append("Pour chaque pad joué dans Ableton, la ligne JossLink proposée d'après les autres morceaux de la "
                + "setlist : <b>un son déjà dans la setlist reprend sa ligne et ses réglages</b>, un son nouveau va sur "
                + "une ligne libre. Change la colonne « Ligne JossLink » si besoin.");
        if (m.replace != null) head.append("<br><b>Remplace « ").append(Setlist.title(m.replace))
                .append(" »</b> (l'ancienne version est sauvegardée sur ").append(Os.THE).append(").");
        head.append("</html>");
        JLabel hl = new JLabel(head.toString());
        hl.setPreferredSize(new Dimension(1060, 80));
        p.add(hl, BorderLayout.NORTH);
        p.add(sp, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(4, 4));
        JPanel form = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        JTextField name = new JTextField(m.replace != null ? Setlist.title(m.replace) : PrepExport.cleanName(m.pp.name), 24);
        form.add(new JLabel("Nom dans JossLink :"));
        form.add(name);
        List<String> order = new ArrayList<>(w.setlist.songs);
        order.remove(m.replace);
        String[] places = new String[order.size() + 1];
        places[0] = "Au début de la setlist";
        for (int i = 0; i < order.size(); i++) places[i + 1] = "Après « " + Setlist.title(order.get(i)) + " »";
        JComboBox<String> where = new JComboBox<>(places);
        int at = m.replace != null ? w.setlist.songs.indexOf(m.replace) : order.size();
        where.setSelectedIndex(Math.max(0, Math.min(at, order.size())));
        form.add(new JLabel("   Place :"));
        form.add(where);
        // ce qu'on importe : l'arrangement (morceau complet ou ses clips en séquences) et / ou les clips de Session
        final int[] howVal = {AlsImport.EXACT, AlsImport.PARTS, AlsImport.SIMPLE, -1};
        JComboBox<String> howBox = new JComboBox<>(new String[]{
                "morceau complet, optimisé : le moins de séquences possible, sans changer une note",
                "morceau complet, découpé en parties comme dans Ableton",
                "morceau complet, simplifié : variantes à 1 ou 2 coups près fusionnées",
                "ses clips en séquences seulement (pas d'enchaînement)"});
        int h0 = 3;
        if (!m.pp.clipsOnly) for (int i = 0; i < 3; i++) if (howVal[i] == m.pp.how) h0 = i;
        howBox.setSelectedIndex(h0);
        boolean hasArr = m.pp.arrangementMode(), hasSes = m.pp.hasSession();
        int nSes = hasSes ? m.pp.drum.session.size() : 0;
        javax.swing.JCheckBox arrBox = new javax.swing.JCheckBox("Arrangement :", hasArr && m.pp.withArrangement);
        javax.swing.JCheckBox sesBox = new javax.swing.JCheckBox("Session : " + nSes + " clip" + (nSes > 1 ? "s" : "")
                + " → séquences" + (hasArr ? " en plus (hors arrangement)" : ""), m.pp.useSession());
        arrBox.setEnabled(hasArr && hasSes);
        sesBox.setEnabled(hasArr && hasSes);
        howBox.setEnabled(arrBox.isSelected());
        // toujours au moins l'un des deux
        arrBox.addActionListener(e -> {
            if (!arrBox.isSelected() && !sesBox.isSelected()) sesBox.setSelected(true);
            howBox.setEnabled(arrBox.isSelected());
        });
        sesBox.addActionListener(e -> {
            if (!arrBox.isSelected() && !sesBox.isSelected()) { arrBox.setSelected(true); howBox.setEnabled(true); }
        });
        JPanel howRow = new JPanel(new java.awt.GridLayout(0, 1, 0, 2));
        JPanel arrRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        arrRow.add(new JLabel("Importer :"));
        arrRow.add(arrBox);
        arrRow.add(howBox);
        if (!hasArr) { howBox.setEnabled(false); arrRow.add(new JLabel("(pas d'arrangement dans ce projet)")); }
        JPanel sesRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        sesRow.add(new JLabel("                 "));
        sesRow.add(sesBox);
        if (!hasSes) sesRow.add(new JLabel("(pas de clip en Session)"));
        howRow.add(arrRow);
        howRow.add(sesRow);
        south.add(howRow, BorderLayout.SOUTH);
        south.add(form, BorderLayout.NORTH);
        if (!m.warn.isEmpty()) {
            JTextArea wa = new JTextArea("⚠ " + String.join("\n⚠ ", m.warn));
            wa.setEditable(false);
            wa.setOpaque(false);
            wa.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            south.add(wa, BorderLayout.CENTER);
        }
        p.add(south, BorderLayout.SOUTH);

        Object[] o = {m.replace != null ? "Remplacer le morceau" : "Créer le morceau", "Annuler"};
        int c = JOptionPane.showOptionDialog(w.frame, p, "Ajouter depuis Ableton", JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, o, o[0]);
        if (t.isEditing()) t.getCellEditor().stopCellEditing();
        if (c != 0) {
            PrepDevice.deleteTree(m.sounds);
            w.status.setText(" ");
            return;
        }
        String title = PrepExport.cleanName(name.getText().trim());
        if (title.isEmpty()) title = PrepExport.cleanName(m.pp.name);
        final String rel = m.replace != null && Setlist.title(m.replace).equals(title) ? m.replace : m.folderName + "/" + title;
        if (!rel.equals(m.replace) && w.folder.exists(rel)
                && JOptionPane.showConfirmDialog(w.frame, "Un morceau « " + title + " » existe déjà dans le dossier. "
                + "Le remplacer ?", "AblejossLink", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
            PrepDevice.deleteTree(m.sounds);
            return;
        }
        int hs = howBox.getSelectedIndex();
        boolean wantClips = hs == 3, modeChanged = wantClips != m.pp.clipsOnly
                || (!wantClips && howVal[hs] != m.pp.how);
        if (m.pp.arrangementMode() && modeChanged) {
            m.pp.clipsOnly = wantClips;
            if (!wantClips) m.pp.how = howVal[hs];
            m.reconvert = true;
        }
        if (hasArr && hasSes && (arrBox.isSelected() != m.pp.withArrangement || sesBox.isSelected() != m.pp.withSession)) {
            m.pp.withArrangement = arrBox.isSelected();
            m.pp.withSession = sesBox.isSelected();
            m.reconvert = true;
        }
        final int pos = where.getSelectedIndex();
        final String after = pos == 0 ? null : order.get(pos - 1);
        final String songTitle = title;
        w.work("Création de « " + title + " »…", () -> create(w, m, rel, songTitle, after), msg -> {
            w.openSetlist(w.setlistName, rel);
            Object[] o2 = {"Synchroniser maintenant…", "Plus tard"};
            if (JOptionPane.showOptionDialog(w.frame, msg, "AblejossLink", JOptionPane.DEFAULT_OPTION,
                    JOptionPane.INFORMATION_MESSAGE, null, o2, o2[0]) == 0) PrepSync.run(w);
        });
    }

    // ------------------------------------------------------------------ création

    static String create(JossWin w, Imp m, String rel, String title, String after) throws Exception {
        try {
            boolean same = !m.reconvert; // autre mode d'import : nouvelle conversion
            for (int n : m.notes) if (m.choice[n] != m.prop[n]) same = false;
            Song s;
            File sounds = m.sounds;
            if (same) { // le morceau converti, ses lignes déplacées comme proposé
                int[] move = new int[Kit.SIZE];
                Arrays.fill(move, -1);
                Kit moved = Kit.defaults();
                for (int n : m.notes) {
                    int r0 = m.row0[n];
                    if (r0 >= 0 && m.choice[n] >= 0) {
                        move[r0] = m.choice[n];
                        copyRow(m.s0.kit, r0, moved, m.choice[n]);
                    }
                }
                moved.channel = m.s0.kit.channel;
                moved.velocity = m.s0.kit.velocity;
                s = m.s0;
                PrepHarmony.apply(s, move, moved);
            } else { // choix changés : nouvelle conversion avec ces lignes
                w.progress("Conversion avec tes choix…");
                Arrays.fill(m.pp.map, -1);
                for (int n : m.notes) m.pp.map[n] = m.choice[n];
                PrepDevice.deleteTree(sounds);
                sounds = Files.createTempDirectory("ablejoss-import").toFile();
                m.sounds = sounds;
                List<String> warn = new ArrayList<>();
                s = PrepExport.build(m.pp, m.pp.rowOfNote(), m.pp.useSample, sounds, w.folder::soundMd5, warn);
            }
            // réglages de la setlist sur les lignes qui jouent le même son, et sur les lignes que ce morceau ne joue pas
            final File snd = sounds;
            Function<String, String> hash = n -> {
                File f = new File(snd, n);
                return f.isFile() ? PrepHarmony.md5(f) : w.folder.soundMd5(n);
            };
            int[] h = PrepHarmony.hits(s);
            Kit k = s.kit.copy();
            for (int r = 0; r < Kit.SIZE; r++) {
                if (!m.ref.used(r)) continue;
                if (h[r] == 0 || m.ref.id[r].equals(PrepHarmony.identity(s.kit, r, hash))) copyRow(m.ref.kit, r, k, r);
            }
            if (!m.ref.votes.isEmpty()) k.channel = m.ref.channel;
            if (m.ref.machine != null) { // la boîte à rythme de la setlist ; les lignes propres au morceau prennent ses notes par défaut
                DrumMaps.Machine from = DrumMaps.machine(k.name), to = DrumMaps.machine(m.ref.machine);
                for (int r = 0; r < Kit.SIZE; r++)
                    if (!(m.ref.used(r) && (h[r] == 0 || m.ref.id[r].equals(PrepHarmony.identity(s.kit, r, hash))))
                            && k.notes[r] == from.notes[r] && to.notes[r] >= 0) k.notes[r] = to.notes[r];
                k.name = to.name;
            }
            s.kit = k;
            for (Pattern p : s.sequences) if (p.kit != null) p.kit = k.copy();
            s.name = title;
            Sounds.clean(s, JossWin.songTitles, sounds, w.folder::soundMd5, sounds, w.folder.sons());
            // fichiers : ancienne version sauvegardée, sons utilisés copiés dans Sons, morceau, setlist
            String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd HH'h'mm ss", Locale.FRENCH).format(new java.util.Date());
            File backup = new File(w.folder.dir, "Sauvegardes " + (Os.MAC ? "Mac" : "ordinateur") + "/" + stamp);
            List<String> backed = new ArrayList<>();
            for (String old : new String[]{m.replace, rel}) {
                if (old != null && w.folder.exists(old) && !backed.contains(old)) {
                    PrepDevice.copy(w.folder.songFile(old), new File(backup, "Morceaux/" + old + ".json"));
                    backed.add(old);
                }
            }
            int copied = 0;
            for (String n : PrepDevice.soundsOf(s)) {
                File f = new File(sounds, n);
                if (f.isFile()) { PrepDevice.copy(f, new File(w.folder.sons(), n)); copied++; }
            }
            w.folder.save(rel, s);
            w.songs.put(rel, s);
            java.util.Properties src = sources(w.folder);   // pour pouvoir revenir sur ces choix plus tard
            if (m.replace != null && !m.replace.equals(rel)) {
                src.remove(m.replace); src.remove(m.replace + ".choix"); src.remove(m.replace + ".protege");
            }
            src.setProperty(rel, m.pp.als.getAbsolutePath());
            src.setProperty(rel + ".choix", choices(m.pp));
            StringBuilder protRows = new StringBuilder(), protNames = new StringBuilder();
            boolean[] seen = new boolean[Kit.SIZE];
            for (int n : m.notes) {
                int r = m.choice[n];
                if (!m.prot.contains(n) || r < 0 || r >= Kit.SIZE || s.kit.hasSample(r) || seen[r]) continue;
                seen[r] = true;
                protRows.append(r).append(',');
                protNames.append(protNames.length() == 0 ? "" : ", ").append("« ").append(m.padName.get(n)).append(" »");
            }
            if (protRows.length() > 0) src.setProperty(rel + ".protege", protRows.substring(0, protRows.length() - 1));
            else src.remove(rel + ".protege");
            saveSources(w.folder, src);
            Setlist sl = w.folder.setlist(w.setlistName);
            sl.songs.remove(m.replace);
            sl.songs.remove(rel);
            int at = after == null ? 0 : sl.songs.indexOf(after) + 1;
            if (after != null && at == 0) at = sl.songs.size();
            sl.songs.add(at, rel);
            w.folder.saveSetlist(sl);
            int same2 = 0, fresh = 0;
            for (int r = 0; r < Kit.SIZE; r++) {
                if (h[r] == 0) continue;
                if (m.ref.used(r) && m.ref.id[r].equals(PrepHarmony.identity(s.kit, r, hash))) same2++;
                else fresh++;
            }
            return "✓ « " + title + " » " + (m.replace != null ? "remplacé" : "ajouté") + " : place " + (sl.songs.indexOf(rel) + 1)
                    + "/" + sl.songs.size() + " de la setlist « " + w.setlistName + " ».\n"
                    + same2 + " instrument(s) avec les réglages de la setlist, " + fresh + " propre(s) à ce morceau, "
                    + copied + " son(s) ajouté(s) dans Sons."
                    + (backed.isEmpty() ? "" : "\nAncienne version sauvegardée : " + backup.getAbsolutePath())
                    + (protNames.length() == 0 ? "" : "\n\n⚠ Sample(s) protégé(s) par Ableton : " + protNames
                    + ".\nIls sont chiffrés (pack Ableton) : l'appareil joue à la place un son de la banque. Pour avoir "
                    + "le vrai son, exporte ce pad en WAV dans Ableton, glisse le WAV sur le pad, puis « Changer l'import… ».")
                    + "\n\nIl est sur " + Os.THE + " : synchronise pour le mettre sur l'appareil.";
        } finally {
            PrepDevice.deleteTree(m.sounds);
        }
    }
}
