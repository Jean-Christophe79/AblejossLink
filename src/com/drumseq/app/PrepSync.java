package com.drumseq.app;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.swing.DefaultCellEditor;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

/**
 * Synchronisation du dossier JossLink de l'ordinateur avec l'appareil, dans les deux sens.
 * Chaque morceau est comparé à son état de la dernière synchronisation : ce qui a changé d'un seul côté passe
 * de l'autre ; ce qui a changé des deux côtés est montré, et par défaut la version de l'appareil est gardée.
 * Tout ce qui est remplacé (d'un côté ou de l'autre) est d'abord sauvegardé sur l'ordinateur.
 */
final class PrepSync {
    private PrepSync() { }

    static final int SAME = 0, PUSH = 1, PULL = 2, CONFLICT = 3, DEV_GONE = 4, MISSING = 5, RENAME = 6;
    static final String A_REN = "→ Renommer sur l'appareil", A_REN_DEV = "Renommer, en gardant la version de l'appareil",
            A_REN_MAC = "Renommer, avec la version " + Os.OF_THE;
    static final String A_PUSH = "→ Envoyer sur l'appareil", A_PULL = "← Récupérer sur " + Os.THE,
            A_KEEP_DEV = "Garder la version de l'appareil", A_KEEP_MAC = "Garder la version " + Os.OF_THE,
            A_RESEND = "→ Renvoyer sur l'appareil", A_SEND_MAC = "→ Remplacer par la version " + Os.OF_THE,
            A_NOTHING = "Rien pour l'instant", A_NONE = "—";

    static final class Item {
        String rel, mac, dev, base;
        /** Renommage : nom du morceau sur l'appareil. */
        String oldRel;
        long devTime, macTime;
        int kind;
        String[] choices = {A_NONE};
        String choice = A_NONE;

        boolean pull() { return choice.equals(A_PULL) || choice.equals(A_KEEP_DEV); }

        boolean push() {
            return choice.equals(A_PUSH) || choice.equals(A_KEEP_MAC) || choice.equals(A_RESEND) || choice.equals(A_SEND_MAC);
        }

        /** Action proposée au départ (l'appareil protégé). */
        String proposed;

        /** L'action qui rend l'appareil identique à l'ordinateur. */
        String macChoice() {
            for (String c : new String[]{A_PUSH, A_KEEP_MAC, A_SEND_MAC, A_RESEND, A_REN_MAC, A_REN})
                for (String x : choices) if (x.equals(c)) return c;
            for (String x : choices) if (x.equals(A_NOTHING)) return A_NOTHING;
            return choice;
        }

        boolean renameIt() { return kind == RENAME && !choice.equals(A_NOTHING); }

        /** Identique des deux côtés après la synchronisation. */
        boolean done() { return kind == SAME || pull() || push() || renameIt(); }
    }

    static final class SlPlan {
        String name;
        Setlist mac, dev;
        List<String> base, result;
        String note;
        /** Setlist seulement sur l'appareil (créée ou renommée dans JossLink) : récupérée sur l'ordinateur. */
        boolean macMissing;
        /** « Tout comme sur l'ordinateur » : setlist laissée de côté (seulement sur l'appareil). */
        boolean skip;
        List<String> proposedResult;
        String proposedNote;

        /** L'appareil prend l'ordre de l'ordinateur (true), ou le choix proposé (false). */
        void macMode(boolean on) {
            if (proposedResult == null) { proposedResult = result; proposedNote = note; }
            skip = on && macMissing;
            if (!on) { result = proposedResult; note = proposedNote; return; }
            if (macMissing) { result = proposedResult; note = "seulement sur l'appareil : laissée telle quelle"; return; }
            result = new ArrayList<>(mac.songs);
            note = dev != null && dev.songs.equals(mac.songs) ? null : "ordre " + Os.OF_THE + " envoyé sur l'appareil";
        }
    }

    static final class Plan {
        String adb, serial, root, label;
        final List<Item> items = new ArrayList<>();
        final List<SlPlan> setlists = new ArrayList<>();
        /** Renommages dont l'ancien nom n'est pas sur l'appareil : le nouveau est simplement envoyé. */
        final Map<String, String> renamedOnlyHere = new java.util.LinkedHashMap<>();

        /** Presets utilisateur du synthé (JossLink, Synthe/presets.json) : fusion emplacement par emplacement. */
        String presetsMerged;
        boolean presetsToMac, presetsToDev;
        String presetsNote;
        /** Morceaux d'ici dont un son a changé de nom pendant l'échange, et leur empreinte d'avant : à envoyer la prochaine fois. */
        final Map<String, String> touched = new java.util.HashMap<>();

        int changes() {
            int n = presetsToMac || presetsToDev ? 1 : 0;
            for (Item i : items) if (i.kind != SAME) n++;
            for (SlPlan s : setlists) if (s.dev == null || !s.result.equals(s.mac.songs) || !s.result.equals(s.dev.songs)) n++;
            return n;
        }
    }

    static void run(JossWin w) {
        if (w.folder == null) return;
        w.withDevice((adb, d, root) -> w.work("Comparaison avec « " + d.label + " »…",
                () -> compare(w.folder, adb, d, root), pl -> dialog(w, pl)));
    }

    // ------------------------------------------------------------------ comparaison

    static Plan compare(JossFolder f, String adb, PrepSend.Device d, String root) throws Exception {
        Plan pl = new Plan();
        pl.adb = adb;
        pl.serial = d.serial;
        pl.root = root;
        pl.label = d.label;
        Set<String> devNames = new java.util.HashSet<>(PrepSend.listNames(adb, d.serial, root + "/Setlists", ".json"));
        Set<String> rels = new LinkedHashSet<>();
        File tmp = Files.createTempDirectory("ablejoss").toFile();
        try {
            for (String name : f.setlistNames()) {
                SlPlan s = new SlPlan();
                s.name = name;
                s.mac = f.setlist(name);
                if (devNames.contains(name))
                    s.dev = PrepSend.parseSetlist(PrepSend.pullText(adb, d.serial, root + "/Setlists/" + name + ".json", tmp));
                s.base = f.baseSetlists.get(name);
                merge(s);
                pl.setlists.add(s);
                rels.addAll(s.mac.songs);
                if (s.dev != null) rels.addAll(s.dev.songs);
            }
            // setlists de l'appareil absentes de l'ordinateur, faites de morceaux de ce dossier (créées ou renommées dans JossLink)
            List<String> mine = f.setlistNames();
            for (String name : devNames) {
                if (mine.contains(name)) continue;
                Setlist dev = PrepSend.parseSetlist(PrepSend.pullText(adb, d.serial, root + "/Setlists/" + name + ".json", tmp));
                boolean ours = false;
                for (String r : dev.songs)
                    if (r.contains("/") && new File(f.dir, "Morceaux/" + r.substring(0, r.lastIndexOf('/'))).isDirectory()) ours = true;
                if (!ours) continue;
                SlPlan s = new SlPlan();
                s.name = name;
                s.macMissing = true;
                s.mac = new Setlist();
                s.mac.name = name;
                s.dev = dev;
                s.base = f.baseSetlists.get(name);
                merge(s);
                pl.setlists.add(s);
                rels.addAll(dev.songs);
            }
        } finally {
            PrepDevice.deleteTree(tmp);
        }
        // renommages faits sur l'ordinateur : l'ancien nom disparaît des setlists et des morceaux à comparer
        for (Map.Entry<String, String> e : f.renamed.entrySet()) {
            String from = e.getKey(), to = e.getValue();
            for (SlPlan s : pl.setlists) {
                int i = s.result.indexOf(from);
                if (i < 0) continue;
                if (s.result.contains(to)) s.result.remove(i);
                else s.result.set(i, to);
                if (s.note == null && s.dev != null && !s.result.equals(s.dev.songs)) s.note = "morceau renommé";
            }
            rels.remove(from);
            rels.add(to);
        }
        List<String> files = new ArrayList<>();
        for (String r : rels) files.add(r + ".json");
        for (String r : f.renamed.keySet()) files.add(r + ".json");
        Map<String, String> dm = PrepSend.md5s(adb, d.serial, root + "/Morceaux", files);
        Map<String, Long> dt = PrepSend.mtimes(adb, d.serial, root + "/Morceaux", files);
        for (String r : rels) {
            String from = null;
            for (Map.Entry<String, String> e : f.renamed.entrySet()) if (e.getValue().equals(r)) from = e.getKey();
            if (from != null && dm.get(from + ".json") != null) {
                Item i = new Item();
                i.rel = r;
                i.oldRel = from;
                i.kind = RENAME;
                i.mac = f.md5(r);
                i.dev = dm.get(from + ".json");
                i.base = f.base.get(from);
                i.devTime = dt.getOrDefault(from + ".json", 0L);
                i.macTime = f.songFile(r).lastModified() / 1000;
                i.choices = i.dev.equals(i.base) ? new String[]{A_REN, A_NOTHING} : new String[]{A_REN_DEV, A_REN_MAC, A_NOTHING};
                i.choice = i.choices[0];
                pl.items.add(i);
                continue;
            }
            if (from != null) pl.renamedOnlyHere.put(from, r);
            Item i = new Item();
            i.rel = r;
            i.mac = f.md5(r);
            i.dev = dm.get(r + ".json");
            i.base = f.base.get(r);
            i.devTime = dt.getOrDefault(r + ".json", 0L);
            i.macTime = f.songFile(r).lastModified() / 1000;
            classify(i);
            pl.items.add(i);
        }
        comparePresets(pl, f);
        return pl;
    }

    static final String PRESETS = "Synthe/presets.json";

    /**
     * Presets du synthé : pour chaque emplacement (17 à 32), la version la plus récente (date « t ») est gardée,
     * d'un côté comme de l'autre. Pas de conflit à trancher : un son enregistré plus tard remplace l'ancien.
     */
    static void comparePresets(Plan pl, JossFolder f) throws Exception {
        File mf = new File(f.dir, PRESETS);
        String mac = mf.isFile() ? new String(Files.readAllBytes(mf.toPath()), StandardCharsets.UTF_8) : "";
        String dev = "";
        if (PrepSend.listNames(pl.adb, pl.serial, pl.root + "/Synthe", ".json").contains("presets")) {
            File tmp = Files.createTempDirectory("ablejoss").toFile();
            try {
                dev = PrepSend.pullText(pl.adb, pl.serial, pl.root + "/" + PRESETS, tmp);
            } finally {
                PrepDevice.deleteTree(tmp);
            }
        }
        Map<Integer, org.json.JSONObject> m = presetSlots(mac), d = presetSlots(dev);
        java.util.TreeMap<Integer, org.json.JSONObject> out = new java.util.TreeMap<>();
        int toMac = 0, toDev = 0;
        Set<Integer> all = new java.util.TreeSet<>(m.keySet());
        all.addAll(d.keySet());
        for (int slot : all) {
            org.json.JSONObject a = m.get(slot), b = d.get(slot);
            long ta = a == null ? -1 : a.optLong("t", 0), tb = b == null ? -1 : b.optLong("t", 0);
            if (ta >= tb) { out.put(slot, a); if (ta != tb) toDev++; }
            else { out.put(slot, b); toMac++; }
        }
        if (toMac + toDev == 0) return;
        org.json.JSONArray arr = new org.json.JSONArray();
        for (org.json.JSONObject o : out.values()) arr.put(o);
        org.json.JSONObject root = new org.json.JSONObject();
        root.put("presets", arr);
        pl.presetsMerged = root.toString(2);
        pl.presetsToMac = toMac > 0;
        pl.presetsToDev = toDev > 0;
        List<String> parts = new ArrayList<>();
        if (toMac > 0) parts.add(toMac + " récupéré(s) sur " + Os.THE);
        if (toDev > 0) parts.add(toDev + " envoyé(s) sur l'appareil");
        pl.presetsNote = "Sons du synthé (presets 17-32) : " + String.join(", ", parts);
    }

    private static Map<Integer, org.json.JSONObject> presetSlots(String txt) {
        Map<Integer, org.json.JSONObject> m = new HashMap<>();
        if (txt == null || txt.trim().isEmpty()) return m;
        try {
            org.json.JSONArray arr = new org.json.JSONObject(txt).optJSONArray("presets");
            for (int i = 0; arr != null && i < arr.length(); i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o != null && o.optInt("slot", 0) >= 17 && o.optInt("slot", 0) <= 32) m.put(o.optInt("slot", 0), o);
            }
        } catch (Exception ignored) { // fichier abîmé : traité comme vide (l'autre côté le remplace)
        }
        return m;
    }

    /** Écrit la fusion des presets des deux côtés (après sauvegarde des versions remplacées). */
    static void applyPresets(JossFolder f, Plan pl, File macBak, File devBak, File tmp) throws Exception {
        if (pl.presetsMerged == null) return;
        File mf = new File(f.dir, PRESETS);
        if (pl.presetsToMac) {
            if (mf.isFile()) PrepDevice.copy(mf, new File(macBak, PRESETS));
            JossFolder.write(mf, pl.presetsMerged);
        }
        if (pl.presetsToDev) {
            if (PrepSend.listNames(pl.adb, pl.serial, pl.root + "/Synthe", ".json").contains("presets"))
                saveRemote(pl, PRESETS, devBak, tmp);
            File sf = new File(tmp, "presets.json");
            Files.write(sf.toPath(), pl.presetsMerged.getBytes(StandardCharsets.UTF_8));
            PrepSend.mkdirs(pl.adb, pl.serial, pl.root + "/Synthe");
            PrepSend.push(pl.adb, pl.serial, sf, pl.root + "/" + PRESETS);
        }
    }

    /** Qui a changé depuis la dernière synchronisation, et l'action proposée (l'appareil est protégé). */
    static void classify(Item i) {
        if (i.mac != null && i.dev != null) {
            if (i.mac.equals(i.dev)) i.kind = SAME;
            else if (i.base != null && i.dev.equals(i.base)) i.kind = PUSH;
            else if (i.base != null && i.mac.equals(i.base)) i.kind = PULL;
            else i.kind = CONFLICT;
        } else if (i.dev != null) i.kind = PULL;
        else if (i.mac != null) i.kind = i.base == null ? PUSH : DEV_GONE;
        else i.kind = MISSING;
        switch (i.kind) {
            case PUSH: i.choices = new String[]{A_PUSH, A_NOTHING}; break;
            case PULL: i.choices = i.mac != null ? new String[]{A_PULL, A_SEND_MAC, A_NOTHING} : new String[]{A_PULL, A_NOTHING}; break;
            case CONFLICT: i.choices = new String[]{A_KEEP_DEV, A_KEEP_MAC, A_NOTHING}; break;
            case DEV_GONE: i.choices = new String[]{A_RESEND, A_NOTHING}; break;
            default: i.choices = new String[]{A_NONE};
        }
        i.choice = i.choices[0];
    }

    /** Ordre de la setlist après synchronisation : celui qui a changé gagne ; les deux : celui de l'appareil + les changements de l'ordinateur. */
    static void merge(SlPlan s) {
        if (s.macMissing) {
            s.result = new ArrayList<>(s.dev.songs);
            s.note = "seulement sur l'appareil (créée ou renommée dans JossLink) : récupérée sur " + Os.THE;
            return;
        }
        if (s.dev == null) {
            s.result = new ArrayList<>(s.mac.songs);
            s.note = "pas encore sur l'appareil : envoyée";
            return;
        }
        boolean macCh = s.base == null ? !s.mac.songs.equals(s.dev.songs) : !s.mac.songs.equals(s.base);
        boolean devCh = s.base != null && !s.dev.songs.equals(s.base);
        if (s.mac.songs.equals(s.dev.songs)) {
            s.result = new ArrayList<>(s.dev.songs);
            s.note = null;
        } else if (s.base != null && !macCh) {
            s.result = new ArrayList<>(s.dev.songs);
            s.note = "changée sur l'appareil : récupérée";
        } else if (s.base != null && !devCh) {
            s.result = new ArrayList<>(s.mac.songs);
            s.note = "changée sur " + Os.THE + " : envoyée";
        } else { // changée des deux côtés (ou première synchronisation) : l'ordre de l'appareil, plus les ajouts et retraits de l'ordinateur
            List<String> r = new ArrayList<>(s.dev.songs);
            if (s.base != null) for (String x : s.base) if (!s.mac.songs.contains(x)) r.remove(x);
            List<String> added = new ArrayList<>();
            for (String x : s.mac.songs) if (!r.contains(x) && (s.base == null || !s.base.contains(x))) added.add(x);
            PrepSend.mergeNew(r, s.mac.songs, added);
            s.result = r;
            s.note = "différente des deux côtés : ordre de l'appareil gardé" + (added.isEmpty() ? ""
                    : ", + " + JossWin.titles(added));
        }
    }

    // ------------------------------------------------------------------ fenêtre

    private static String kindText(Item i) {
        switch (i.kind) {
            case SAME: return "identique";
            case PUSH: return i.dev == null ? "nouveau sur " + Os.THE : "modifié sur " + Os.THE;
            case PULL: return i.mac == null ? "seulement sur l'appareil" : "modifié sur l'appareil";
            case CONFLICT: return i.base == null ? "différent (1re synchro) · plus récent : " + newer(i)
                    : "⚠ modifié des deux côtés · plus récent : " + newer(i);
            case DEV_GONE: return "supprimé de l'appareil";
            case RENAME: return "renommé sur " + Os.THE + " (avant : « " + Setlist.title(i.oldRel) + " »)"
                    + (i.dev.equals(i.base) ? "" : " · ⚠ modifié aussi sur l'appareil");
            default: return "fichier introuvable des deux côtés";
        }
    }

    private static String newer(Item i) { return i.devTime >= i.macTime ? "l'appareil" : Os.THE; }

    static void dialog(JossWin w, Plan pl) {
        int same = 0;
        final List<Item> shown = new ArrayList<>();
        for (Item i : pl.items) if (i.kind == SAME) same++; else shown.add(i);
        StringBuilder sl = new StringBuilder();
        for (SlPlan s : pl.setlists) if (s.note != null) sl.append("Setlist « ").append(s.name).append(" » : ").append(s.note).append('\n');
        if (pl.presetsNote != null) sl.append(pl.presetsNote).append('\n');
        if (pl.changes() == 0) {
            try {
                finish(w.folder, pl);
            } catch (Exception e) {
                w.error(e.getMessage());
                return;
            }
            w.openFolder(w.folder.dir);
            w.status.setText("Tout est synchronisé avec « " + pl.label + " ».");
            JOptionPane.showMessageDialog(w.frame, "✓ Tout est déjà synchronisé avec « " + pl.label + " » : "
                    + same + " morceau(x) identique(s).", "AblejossLink", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        AbstractTableModel tm = new AbstractTableModel() {
            final String[] cols = {"Morceau", "Situation", "Action"};

            @Override public int getRowCount() { return shown.size(); }

            @Override public int getColumnCount() { return cols.length; }

            @Override public String getColumnName(int c) { return cols[c]; }

            @Override public boolean isCellEditable(int r, int c) { return c == 2 && shown.get(r).choices.length > 1; }

            @Override
            public Object getValueAt(int r, int c) {
                Item i = shown.get(r);
                return c == 0 ? Setlist.title(i.rel) : c == 1 ? kindText(i) : i.choice;
            }

            @Override public void setValueAt(Object v, int r, int c) { if (v != null) shown.get(r).choice = v.toString(); }
        };
        JTable t = new JTable(tm);
        t.setRowHeight(24);
        t.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        t.getColumnModel().getColumn(0).setPreferredWidth(240);
        t.getColumnModel().getColumn(1).setPreferredWidth(330);
        t.getColumnModel().getColumn(2).setPreferredWidth(260);
        t.getColumnModel().getColumn(2).setCellEditor(new DefaultCellEditor(new JComboBox<String>()) {
            @Override
            public Component getTableCellEditorComponent(JTable tb, Object value, boolean sel, int row, int col) {
                @SuppressWarnings("unchecked")
                JComboBox<String> cb = (JComboBox<String>) getComponent();
                cb.removeAllItems();
                for (String s : shown.get(row).choices) cb.addItem(s);
                cb.setSelectedItem(value);
                return cb;
            }
        });
        t.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable tb, Object v, boolean sel, boolean foc, int r, int c) {
                boolean menu = c == 2 && shown.get(r).choices.length > 1;
                super.getTableCellRendererComponent(tb, menu ? v + "   ▾" : v, sel, foc, r, c);
                if (!sel) setForeground(String.valueOf(v).startsWith("⚠") ? new Color(0xB26A00)
                        : menu ? new Color(0x1F5FBF) : tb.getForeground());
                setToolTipText(menu ? "Clique pour choisir l'action de ce morceau" : null);
                return this;
            }
        });
        JTextArea details = new JTextArea("Choisis un morceau pour voir ses différences.");
        details.setEditable(false);
        details.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        t.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting() || t.getSelectedRow() < 0) return;
            showDiff(w.folder, pl, shown.get(t.getSelectedRow()), details);
        });
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(t), new JScrollPane(details));
        split.setResizeWeight(0.6);
        java.awt.Rectangle scr = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        final int W = Math.min(820, scr.width - 120);
        split.setPreferredSize(new Dimension(W, Math.min(380, scr.height - 380)));
        JPanel p = new JPanel(new BorderLayout(6, 8));
        p.add(new JLabel("<html><body style='width:" + (W - 40) + "px'><b>Synchronisation avec « " + pl.label + " »</b> — " + same + " morceau(x) identique(s), "
                + shown.size() + " à traiter. Les morceaux de l'appareil sont protégés : s'ils ont changé des deux côtés, "
                + "la version de l'appareil est gardée sauf si tu choisis l'autre. Ce qui est remplacé est d'abord "
                + "sauvegardé.<br><b>Pour chaque morceau, clique sur son action (▾) pour la changer.</b><br>Dans JossLink, fais <b>Save</b> avant (un morceau marqué ● n'est pas encore dans son "
                + "fichier)." + (pl.presetsNote != null ? "<br>" + pl.presetsNote + "." : "") + "</html>"), BorderLayout.NORTH);
        p.add(split, BorderLayout.CENTER);
        for (Item i : shown) i.proposed = i.choice;
        // ordre de chaque setlist : proposé, ou celui de l'ordinateur
        JPanel slp = new JPanel(new java.awt.GridBagLayout());
        java.awt.GridBagConstraints g = new java.awt.GridBagConstraints();
        g.anchor = java.awt.GridBagConstraints.WEST;
        g.insets = new java.awt.Insets(1, 0, 1, 8);
        final List<Runnable> slRefresh = new ArrayList<>();
        int y = 0;
        for (SlPlan s : pl.setlists) {
            s.macMode(true);
            String macNote = s.note;
            boolean differs = !s.result.equals(s.proposedResult) || s.macMissing;
            s.macMode(false);
            if (s.note == null && !differs) continue;
            g.gridx = 0; g.gridy = y; g.weightx = 0;
            slp.add(new JLabel("Setlist « " + s.name + " » :"), g);
            g.gridx = 1; g.weightx = 1;
            if (!differs) {
                slp.add(new JLabel(s.note), g);
            } else {
                JComboBox<String> cb = new JComboBox<>(new String[]{s.proposedNote, macNote});
                cb.addActionListener(e -> s.macMode(cb.getSelectedIndex() == 1));
                slp.add(cb, g);
                slRefresh.add(() -> cb.setSelectedIndex(s.skip || (s.result != s.proposedResult) ? 1 : 0));
            }
            y++;
        }
        javax.swing.JButton allProposed = new javax.swing.JButton("Tout : choix proposés (l'appareil est protégé)");
        javax.swing.JButton allMac = new javax.swing.JButton("Tout comme sur " + Os.THE);
        allMac.setToolTipText("Chaque morceau et chaque setlist prennent la version " + Os.OF_THE
                + " ; tu peux ensuite changer morceau par morceau");
        java.util.function.Consumer<Boolean> mode = on -> {
            if (t.isEditing()) t.getCellEditor().stopCellEditing();
            for (Item i : shown) i.choice = on ? i.macChoice() : i.proposed;
            for (SlPlan s : pl.setlists) s.macMode(on);
            for (Runnable r : slRefresh) r.run();
            tm.fireTableDataChanged();
        };
        allProposed.addActionListener(e -> mode.accept(false));
        allMac.addActionListener(e -> mode.accept(true));
        JPanel south = new JPanel(new BorderLayout(0, 6));
        south.add(slp, BorderLayout.CENTER);
        JPanel modes = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 6, 0));
        modes.add(new JLabel("Pour tous les morceaux :"));
        modes.add(allProposed);
        modes.add(allMac);
        south.add(modes, BorderLayout.SOUTH);
        p.add(south, BorderLayout.SOUTH);
        if (shown.isEmpty()) p.remove(split);
        Object[] o = {"Synchroniser", "Annuler"};
        int c = JOptionPane.showOptionDialog(w.frame, p, "Synchroniser avec l'appareil", JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, o, o[0]);
        if (t.isEditing()) t.getCellEditor().stopCellEditing();
        if (c != 0) { w.status.setText(" "); return; }
        w.work("Synchronisation avec « " + pl.label + " »…", () -> apply(w, pl), msg -> {
            w.openFolder(w.folder.dir);
            JOptionPane.showMessageDialog(w.frame, msg, "AblejossLink", JOptionPane.INFORMATION_MESSAGE);
        });
    }

    private static void showDiff(JossFolder f, Plan pl, Item i, JTextArea out) {
        if (i.mac == null || i.dev == null) {
            out.setText("« " + Setlist.title(i.rel) + " » : " + kindText(i) + ".");
            return;
        }
        out.setText("Lecture des deux versions…");
        new SwingWorker<List<String>, Void>() {
            @Override
            protected List<String> doInBackground() throws Exception {
                File tmp = Files.createTempDirectory("ablejoss").toFile();
                try {
                    Song d = Song.fromJson(new org.json.JSONObject(PrepSend.pullText(pl.adb, pl.serial,
                            pl.root + "/Morceaux/" + i.rel + ".json", tmp)));
                    return PrepDevice.songDiff(d, f.load(i.rel));
                } finally {
                    PrepDevice.deleteTree(tmp);
                }
            }

            @Override
            protected void done() {
                StringBuilder b = new StringBuilder("« " + Setlist.title(i.rel) + " » : appareil (" + date(i.devTime)
                        + ") ↔ " + Os.THE + " (" + date(i.macTime) + ")\n\n");
                try {
                    List<String> l = get();
                    if (l.isEmpty()) b.append("Même contenu (seule la mise en forme du fichier diffère).");
                    for (String x : l) b.append("• ").append(x).append('\n');
                } catch (Exception e) {
                    b.append("Lecture impossible : ").append(e.getMessage());
                }
                out.setText(b.toString());
                out.setCaretPosition(0);
            }
        }.execute();
    }

    private static String date(long s) {
        return s <= 0 ? "?" : new java.text.SimpleDateFormat("dd/MM HH:mm", Locale.FRENCH).format(new java.util.Date(s * 1000));
    }

    // ------------------------------------------------------------------ application

    static String apply(JossWin w, Plan pl) throws Exception {
        JossFolder f = w.folder;
        String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd HH'h'mm ss", Locale.FRENCH).format(new java.util.Date());
        File macBak = new File(f.dir, "Sauvegardes " + (Os.MAC ? "Mac" : "ordinateur") + "/" + stamp);
        File devBak = new File(f.dir, "Sauvegardes appareil/" + stamp);
        File tmp = Files.createTempDirectory("ablejoss").toFile();
        int pulled = 0, pushed = 0, sounds = 0, renamedN = 0;
        try {
            for (Item i : pl.items) {
                if (i.renameIt() || i.pull() || i.push()) pl.touched.remove(i.rel);
                if (i.renameIt()) {
                    w.progress("↻ " + Setlist.title(i.rel));
                    File lf = f.songFile(i.rel);
                    if (i.choice.equals(A_REN_DEV)) { // la version de l'appareil, sous le nouveau nom
                        PrepDevice.copy(lf, new File(macBak, "Morceaux/" + i.rel + ".json"));
                        PrepSend.pull(pl.adb, pl.serial, pl.root + "/Morceaux/" + i.oldRel + ".json", lf);
                        Song s = f.load(i.rel);
                        s.name = Setlist.title(i.rel);
                        f.save(i.rel, s);
                        sounds += pullSounds(f, pl, i.rel, s, macBak);
                    }
                    saveRemote(pl, "Morceaux/" + i.oldRel + ".json", devBak, tmp);
                    sounds += pushSounds(f, pl, i.rel, macBak, devBak);
                    int k = i.rel.lastIndexOf('/');
                    if (k > 0) PrepSend.mkdirs(pl.adb, pl.serial, pl.root + "/Morceaux/" + i.rel.substring(0, k));
                    PrepSend.push(pl.adb, pl.serial, lf, pl.root + "/Morceaux/" + i.rel + ".json");
                    PrepSend.delete(pl.adb, pl.serial, pl.root + "/Morceaux/" + i.oldRel + ".json");
                    renamedN++;
                    continue;
                }
                if (i.pull()) {
                    w.progress("← " + Setlist.title(i.rel));
                    File lf = f.songFile(i.rel);
                    if (lf.isFile()) PrepDevice.copy(lf, new File(macBak, "Morceaux/" + i.rel + ".json"));
                    PrepSend.pull(pl.adb, pl.serial, pl.root + "/Morceaux/" + i.rel + ".json", lf);
                    sounds += pullSounds(f, pl, i.rel, f.load(i.rel), macBak);
                    pulled++;
                } else if (i.push()) {
                    w.progress("→ " + Setlist.title(i.rel));
                    if (i.dev != null) saveRemote(pl, "Morceaux/" + i.rel + ".json", devBak, tmp);
                    sounds += pushSounds(f, pl, i.rel, macBak, devBak);
                    int k = i.rel.lastIndexOf('/');
                    if (k > 0) PrepSend.mkdirs(pl.adb, pl.serial, pl.root + "/Morceaux/" + i.rel.substring(0, k));
                    PrepSend.push(pl.adb, pl.serial, f.songFile(i.rel), pl.root + "/Morceaux/" + i.rel + ".json");
                    pushed++;
                }
            }
            List<String> lines = new ArrayList<>();
            for (SlPlan s : pl.setlists) {
                if (s.skip) continue;
                Setlist out = new Setlist();
                out.name = s.name;
                out.chain = s.dev != null ? s.dev.chain : s.mac.chain;
                out.songs.addAll(s.result);
                String json = out.toJson().toString(2);
                if (!s.result.equals(s.mac.songs) || !f.setlistFile(s.name).isFile()) {
                    if (f.setlistFile(s.name).isFile())
                        PrepDevice.copy(f.setlistFile(s.name), new File(macBak, "Setlists/" + s.name + ".json"));
                    JossFolder.write(f.setlistFile(s.name), json);
                }
                if (s.dev == null || !s.result.equals(s.dev.songs)) {
                    if (s.dev != null) saveRemote(pl, "Setlists/" + s.name + ".json", devBak, tmp);
                    File sf = new File(tmp, "setlist.json");
                    Files.write(sf.toPath(), json.getBytes(StandardCharsets.UTF_8));
                    PrepSend.mkdirs(pl.adb, pl.serial, pl.root + "/Setlists");
                    PrepSend.push(pl.adb, pl.serial, sf, pl.root + "/Setlists/" + s.name + ".json");
                }
                if (s.note != null) lines.add("Setlist « " + s.name + " » : " + s.note + ".");
            }
            applyPresets(f, pl, macBak, devBak, tmp);
            if (pl.presetsNote != null) lines.add(pl.presetsNote + ".");
            finish(f, pl);
            StringBuilder b = new StringBuilder("✓ Synchronisé avec « " + pl.label + " ».\n");
            if (pushed > 0) b.append("→ ").append(pushed).append(" morceau(x) envoyé(s) sur l'appareil.\n");
            if (renamedN > 0) b.append("↻ ").append(renamedN).append(" morceau(x) renommé(s) sur l'appareil.\n");
            if (pulled > 0) b.append("← ").append(pulled).append(" morceau(x) récupéré(s) sur ").append(Os.THE).append(".\n");
            if (sounds > 0) b.append(sounds).append(" son(s) copié(s).\n");
            for (String l : lines) b.append(l).append('\n');
            int left = 0;
            for (Item i : pl.items) if (!i.done()) left++;
            if (left > 0) b.append(left).append(" morceau(x) laissé(s) tel(s) quel(s) : ils restent différents.\n");
            if (macBak.isDirectory() || devBak.isDirectory())
                b.append("\nVersions remplacées sauvegardées dans :\n").append(macBak.getParentFile().getParent()).append('\n');
            b.append("\nDans JossLink : recharge la setlist (Load → Setlists).");
            return b.toString();
        } finally {
            PrepDevice.deleteTree(tmp);
        }
    }

    /** Retient l'état commun : morceaux identiques des deux côtés, ordre des setlists. */
    static void finish(JossFolder f, Plan pl) throws Exception {
        for (Item i : pl.items) {
            if (!i.done()) continue;
            f.base.put(i.rel, pl.touched.getOrDefault(i.rel, f.md5(i.rel)));
            if (i.kind == RENAME) {
                f.base.remove(i.oldRel);
                f.renamed.remove(i.oldRel);
            } else {
                for (Map.Entry<String, String> e : pl.renamedOnlyHere.entrySet())
                    if (e.getValue().equals(i.rel)) {
                        f.base.remove(e.getKey());
                        f.renamed.remove(e.getKey());
                    }
            }
        }
        for (SlPlan s : pl.setlists) if (!s.skip) f.baseSetlists.put(s.name, new ArrayList<>(s.result));
        f.lastDevice = pl.label;
        f.lastSync = System.currentTimeMillis();
        f.saveState();
    }

    /** Copie d'un fichier de l'appareil dans la sauvegarde, avant de le remplacer. */
    private static void saveRemote(Plan pl, String path, File devBak, File tmp) throws Exception {
        String old = PrepSend.pullText(pl.adb, pl.serial, pl.root + "/" + path, tmp);
        File bf = new File(devBak, path);
        bf.getParentFile().mkdirs();
        Files.write(bf.toPath(), old.getBytes(StandardCharsets.UTF_8));
    }

    private static int pullSounds(JossFolder f, Plan pl, String rel, Song s, File macBak) throws Exception {
        Set<String> need = PrepDevice.soundsOf(s);
        Map<String, String> dm = PrepSend.md5s(pl.adb, pl.serial, pl.root + "/Sons", need);
        int n = 0;
        for (String name : need) {
            String h = dm.get(name);
            if (h == null || h.equals(f.soundMd5(name))) continue;
            File lf = new File(f.sons(), name);
            if (lf.isFile()) PrepDevice.copy(lf, new File(macBak, "Sons/" + name));
            for (Map.Entry<String, String> e : Sounds.makeRoom(f.dir, name, h, rel, macBak).entrySet())
                pl.touched.putIfAbsent(e.getKey(), e.getValue());
            PrepSend.pull(pl.adb, pl.serial, pl.root + "/Sons/" + name, lf);
            n++;
        }
        return n;
    }

    private static int pushSounds(JossFolder f, Plan pl, String rel, File macBak, File devBak) throws Exception {
        Song s = f.load(rel);
        if (Sounds.beforePush(s, f.sons(), ns -> PrepSend.md5s(pl.adb, pl.serial, pl.root + "/Sons", ns))) {
            File old = new File(macBak, "Morceaux/" + rel + ".json");
            if (!old.isFile()) PrepDevice.copy(f.songFile(rel), old);
            f.save(rel, s);
        }
        Set<String> need = PrepDevice.soundsOf(s);
        Map<String, String> dm = PrepSend.md5s(pl.adb, pl.serial, pl.root + "/Sons", need);
        int n = 0;
        for (String name : need) {
            String h = f.soundMd5(name);
            if (h == null || h.equals(dm.get(name))) continue;
            if (dm.get(name) != null) PrepSend.pull(pl.adb, pl.serial, pl.root + "/Sons/" + name, new File(devBak, "Sons/" + name));
            PrepSend.push(pl.adb, pl.serial, new File(f.sons(), name), pl.root + "/Sons/" + name);
            n++;
        }
        return n;
    }
}
