package com.drumseq.app;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.AbstractTableModel;

/** Fenêtre de « Envoyer dans un groupe de la MPC » : quel groupe, quels morceaux, et les sons qui se gênent. */
final class PrepGroupWin {
    private PrepGroupWin() { }

    private static final String NEW = "+ Nouveau groupe…";

    static void run(JossWin w) {
        if (w.setlist == null || w.songs.isEmpty()) { w.error("Cette setlist n'a pas encore de morceau."); return; }
        w.work("Recherche de la MPC…", () -> {
            for (PrepSend.Device d : PrepSend.mpcDevices()) if (d.state.equals("device")) return new Object[]{d.serial, PrepGroup.groups(d.serial)};
            throw new Exception("la MPC ne répond pas." + PrepSend.noDeviceHint(""));
        }, r -> {
            w.status.setText(" ");
            String serial = (String) r[0];
            @SuppressWarnings("unchecked") List<String> names = (List<String>) r[1];
            if (names == null) {
                w.error("Le JossLink de cette MPC ne connaît pas encore les groupes : il faut d'abord y installer la nouvelle version.");
                return;
            }
            PrepGroup.Group[] fresh = new PrepGroup.Group[1];
            String g = choose(w, names, fresh);
            if (g == null) return;
            w.work("Lecture du groupe « " + g + " »…", () -> PrepGroup.plan(w.folder, w.setlist, w.songs, fresh[0] != null ? fresh[0] : PrepGroup.fetch(serial, g)), p -> {
                w.status.setText(" ");
                if (!ask(w, p)) return;
                w.work("Envoi vers « " + g + " »…", () -> PrepGroup.send(serial, p, w::progress), res -> done(w, p, res));
            });
        });
    }

    private static String choose(JossWin w, List<String> names, PrepGroup.Group[] fresh) {
        List<String> l = new ArrayList<>(names);
        l.add(NEW);
        String last = w.prefs.get("mpcGroup", "");
        Object c = JOptionPane.showInputDialog(w.frame, "Dans quel groupe de la MPC envoyer la setlist « " + w.setlistName + " » ?\n"
                + "Tous les morceaux d'un groupe partagent le même DrumSet.", "Envoyer dans un groupe", JOptionPane.QUESTION_MESSAGE, null,
                l.toArray(), l.contains(last) ? last : l.get(0));
        if (c == null) return null;
        String g = (String) c;
        if (g.equals(NEW)) {
            String n = JOptionPane.showInputDialog(w.frame, "Nom du nouveau groupe :", "Envoyer dans un groupe", JOptionPane.QUESTION_MESSAGE);
            if (n == null) return null;
            g = PrepGroup.clean(n);
            if (g.isEmpty()) return null;
            for (String x : names) if (x.equalsIgnoreCase(g)) { w.error("Le groupe « " + x + " » existe déjà : choisis-le dans la liste."); return null; }
            fresh[0] = PrepGroup.fresh(g);
        }
        w.prefs.put("mpcGroup", g);
        return g;
    }

    private static String names(PrepGroup.Sound s) {
        StringBuilder b = new StringBuilder();
        for (PrepGroup.Item i : s.songs) b.append(b.length() == 0 ? "" : ", ").append(i.title);
        return b.toString();
    }

    /** Le contenu de la fenêtre ; refresh relit le plan après chaque changement. */
    static JPanel panel(PrepGroup.Plan p) {
        List<PrepGroup.Sound> asked = new ArrayList<>();
        JLabel sum = new JLabel(), qTitle = new JLabel(), err = new JLabel(" ");
        err.setForeground(new Color(0xC62828));
        Runnable[] refresh = new Runnable[1];

        AbstractTableModel sm = new AbstractTableModel() {
            @Override public int getRowCount() { return p.items.size(); }
            @Override public int getColumnCount() { return 3; }
            @Override public String getColumnName(int c) { return new String[]{"Envoyer", "Morceau", "Dans le groupe"}[c]; }
            @Override public Class<?> getColumnClass(int c) { return c == 0 ? Boolean.class : String.class; }
            @Override public boolean isCellEditable(int r, int c) { return c == 0; }
            @Override public Object getValueAt(int r, int c) {
                PrepGroup.Item i = p.items.get(r);
                if (c == 0) return i.send;
                if (c == 1) return i.title;
                return !i.exists ? "nouveau" : i.send ? "batterie remplacée ; Percus, Basse et Synthé de la MPC gardés" : "déjà là : laissé tel quel";
            }
            @Override public void setValueAt(Object v, int r, int c) { p.items.get(r).send = (Boolean) v; refresh[0].run(); }
        };
        AbstractTableModel qm = new AbstractTableModel() {
            @Override public int getRowCount() { return asked.size(); }
            @Override public int getColumnCount() { return 4; }
            @Override public String getColumnName(int c) { return new String[]{"Son", "Joué dans", "À sa place dans le groupe", "Que faire ?"}[c]; }
            @Override public boolean isCellEditable(int r, int c) { return c == 3; }
            @Override public Object getValueAt(int r, int c) {
                PrepGroup.Sound s = asked.get(r);
                return c == 0 ? s.label : c == 1 ? names(s) : c == 2 ? s.against + " (" + PrepGroup.padName(s.std) + ")" : choices(s)[p.answers.getOrDefault(s.key, PrepGroup.ASIDE)];
            }
            @Override public void setValueAt(Object v, int r, int c) {
                PrepGroup.Sound s = asked.get(r);
                String[] ch = choices(s);
                for (int k = 0; k < ch.length; k++) if (ch[k].equals(v)) p.answers.put(s.key, k);
                refresh[0].run();
            }
        };
        JTable st = new JTable(sm), qt = new JTable(qm);
        for (JTable t : new JTable[]{st, qt}) { t.setRowHeight(24); t.getTableHeader().setReorderingAllowed(false); }
        st.getColumnModel().getColumn(0).setMaxWidth(70);
        st.getColumnModel().getColumn(2).setPreferredWidth(330);
        int[] w = {150, 210, 180, 300};
        for (int i = 0; i < w.length; i++) qt.getColumnModel().getColumn(i).setPreferredWidth(w[i]);
        qt.getColumnModel().getColumn(3).setCellEditor(new DefaultCellEditor(new JComboBox<String>()) {
            @Override public java.awt.Component getTableCellEditorComponent(JTable t, Object v, boolean sel, int r, int c) {
                @SuppressWarnings("unchecked") JComboBox<String> cb = (JComboBox<String>) getComponent();
                cb.setModel(new javax.swing.DefaultComboBoxModel<>(choices(asked.get(r))));
                cb.setSelectedItem(v);
                return cb;
            }
        });

        JPanel south = new JPanel(new BorderLayout(4, 6));
        JPanel set = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        List<String> there = p.group.setlists.get(p.setlist);
        if (there == null) set.add(new JLabel("Setlist « " + p.setlist + " » : créée dans le groupe."));
        else {
            set.add(new JLabel("Setlist « " + p.setlist + " » : déjà là, les nouveaux morceaux s'y ajoutent.  "));
            JCheckBox cb = new JCheckBox("Remplacer aussi son ordre par celui-ci", p.replaceOrder);
            cb.addActionListener(e -> p.replaceOrder = cb.isSelected());
            set.add(cb);
        }
        JPanel lines = new JPanel(new java.awt.GridLayout(0, 1, 0, 3));
        lines.add(set);
        lines.add(sum);
        lines.add(err);
        south.add(lines, BorderLayout.CENTER);

        JPanel songs = new JPanel(new BorderLayout(4, 4)), quest = new JPanel(new BorderLayout(4, 4));
        songs.add(new JLabel("Morceaux de « " + p.setlist + " » → groupe « " + p.group.name + " »"), BorderLayout.NORTH);
        songs.add(new JScrollPane(st), BorderLayout.CENTER);
        quest.add(qTitle, BorderLayout.NORTH);
        JScrollPane qs = new JScrollPane(qt);
        quest.add(qs, BorderLayout.CENTER);
        songs.setPreferredSize(new Dimension(900, 230));
        quest.setPreferredSize(new Dimension(900, 250));
        JPanel center = new JPanel(new java.awt.GridLayout(2, 1, 0, 8));
        center.add(songs);
        center.add(quest);
        JPanel all = new JPanel(new BorderLayout(6, 8));
        all.add(center, BorderLayout.CENTER);
        all.add(south, BorderLayout.SOUTH);
        all.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));

        refresh[0] = () -> {
            String fail = null;
            try { PrepGroup.place(p); } catch (Exception e) { fail = e.getMessage(); }
            p.error = fail != null ? fail : p.error;
            asked.clear();
            for (PrepGroup.Sound s : p.sounds) if (s.asked) asked.add(s);
            int levels = 0, bare = 0, audio = 0, melody = 0;
            for (PrepGroup.Sound s : p.sounds) { if (s.levels) levels++; if (s.origin >= 0) bare++; }
            for (PrepGroup.Item i : p.items) {
                if (!i.send) continue;
                if (!i.song.clips.isEmpty()) audio++;
                boolean m = false;
                for (Pattern q : i.song.sequences) m |= !q.bass.isEmpty() || !q.synth.isEmpty();
                if (m) melody++;
            }
            qTitle.setText(asked.isEmpty() ? "Aucun son ne prend la place d'un autre."
                    : "<html>" + asked.size() + " son(s) dont la place habituelle est déjà prise par un autre. <b>Sans rien changer, chacun garde son propre son.</b></html>");
            StringBuilder b = new StringBuilder("<html>DrumSet : " + PrepGroup.entering(p).size() + " son(s) ajouté(s), " + p.padsUsed() + " pads pris sur 64.");
            if (audio > 0) b.append(" Piste audio dans ").append(audio).append(" morceau(x).");
            if (levels > 0) b.append("<br>").append(levels).append(" son(s) ont un volume différent d'un morceau à l'autre : dans un groupe, il est commun.");
            if (bare > 0) b.append("<br>").append(bare).append(" instrument(s) sans sample : joués par un son d'origine de la MPC.");
            if (melody > 0) b.append("<br>").append(melody).append(" morceau(x) avec une Basse ou un Synthé faits sur le téléphone : ces lignes ne partent pas.");
            for (String n : p.notes) b.append("<br>").append(n);
            sum.setText(b + "</html>");
            err.setText(p.error == null ? " " : p.error);
            qm.fireTableDataChanged();
            st.repaint();
        };
        refresh[0].run();
        return all;
    }

    private static String[] choices(PrepGroup.Sound s) {
        return new String[]{"Garder « " + s.label + " », sur un pad libre", "Prendre « " + s.against + " » à la place",
                "Remplacer « " + s.against + " » dans tout le groupe"};
    }

    private static boolean ask(JossWin w, PrepGroup.Plan p) {
        JPanel all = panel(p);
        while (true) {
            Object[] o = {"Envoyer", "Annuler"};
            if (JOptionPane.showOptionDialog(w.frame, all, "Envoyer dans un groupe de la MPC", JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, o, o[0]) != 0) return false;
            String no = p.error != null ? p.error : p.count(false) + p.count(true) == 0 && !p.replaceOrder ? "Coche au moins un morceau à envoyer." : null;
            if (no == null) break;
            JOptionPane.showMessageDialog(w.frame, no, "AblejossLink", JOptionPane.WARNING_MESSAGE);
        }
        List<String> old = new ArrayList<>();
        for (PrepGroup.Sound s : p.sounds) if (s.asked && p.answers.getOrDefault(s.key, 0) == PrepGroup.REPLACE && !p.group.songs.isEmpty()) old.add("« " + s.against + " » devient « " + s.label + " »");
        if (old.isEmpty()) return true;
        Object[] o = {"Oui, tout le groupe", "Annuler"};
        return JOptionPane.showOptionDialog(w.frame, "Changé dans tous les morceaux du groupe « " + p.group.name + " », même ceux qui y sont déjà :\n\n" + String.join("\n", old),
                "Changer des sons du groupe", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, o, o[1]) == 0;
    }

    private static void done(JossWin w, PrepGroup.Plan p, String res) {
        String what = p.count(false) + " nouveau(x) morceau(x)" + (p.count(true) > 0 ? ", " + p.count(true) + " remplacé(s)" : "");
        String m = res.isEmpty() ? "✓ " + what + " dans le groupe « " + p.group.name + " ».\n\nSur la MPC : PROJETS, « " + p.group.name + " », setlist « " + p.setlist + " »."
                : "Le set est bien arrivé sur la MPC, mais elle ne l'a pas encore rangé.\n\nElle le fera dès que la musique sera arrêtée et qu'aucune question ne sera ouverte à l'écran.";
        w.status.setText(res.isEmpty() ? "Set envoyé dans « " + p.group.name + " »." : "Set arrivé, en attente sur la MPC.");
        JOptionPane.showMessageDialog(w.frame, m, "AblejossLink", JOptionPane.INFORMATION_MESSAGE);
    }
}
