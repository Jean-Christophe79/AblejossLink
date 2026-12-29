package com.drumseq.app;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;

/** Fenêtre de « Récupérer un morceau de la MPC vers Ableton » : quels morceaux, dans quel dossier. */
final class PrepLiveWin {
    private PrepLiveWin() { }

    static void run(JossWin w) {
        w.work("Recherche de la MPC…", () -> {
            for (PrepSend.Device d : PrepSend.mpcDevices()) if (d.state.equals("device")) return new Object[]{d.serial, PrepLive.songs(d.serial)};
            throw new Exception("la MPC ne répond pas." + PrepSend.noDeviceHint(""));
        }, r -> {
            w.status.setText(" ");
            @SuppressWarnings("unchecked") List<String> names = (List<String>) r[1];
            if (names == null) { w.error("Le JossLink de cette MPC ne sait pas encore exporter vers Ableton : il faut d'abord y installer la nouvelle version."); return; }
            if (names.isEmpty()) { w.error("Il n'y a pas encore de morceau enregistré sur cette MPC."); return; }
            File[] dir = {folder(w)};
            JList<String> list = new JList<>(names.toArray(new String[0]));
            JPanel panel = panel(w, list, dir);
            Object[] opts = {"Convertir", "Annuler"};
            if (JOptionPane.showOptionDialog(w.frame, panel, "Récupérer un morceau de la MPC vers Ableton", JOptionPane.DEFAULT_OPTION,
                    JOptionPane.PLAIN_MESSAGE, null, opts, opts[0]) != 0) return;
            List<String> chosen = list.getSelectedValuesList();
            if (chosen.isEmpty()) { w.error("Choisis au moins un morceau dans la liste."); return; }
            w.prefs.put("liveDir", dir[0].getAbsolutePath());
            w.work("Conversion…", () -> {
                if (!dir[0].isDirectory() && !dir[0].mkdirs()) throw new Exception("impossible de créer « " + dir[0] + " »");
                StringBuilder b = new StringBuilder();
                File last = null;
                int ok = 0;
                for (String n : chosen) {
                    try {
                        Object[] o = PrepLive.fetch((String) r[0], n, dir[0], w::progress);
                        last = (File) o[0];
                        ok++;
                        b.append(summary(last, (PrepLive.Piece) o[1]));
                    } catch (Exception e) {
                        b.append("✗ ").append(PrepLive.title(n)).append(" : ").append(e.getMessage()).append("\n");
                    }
                }
                return new Object[]{b.toString(), ok == 1 ? last.getParentFile() : dir[0], ok};
            }, o -> {
                int ok = (Integer) o[2];
                w.status.setText(ok + " projet(s) Ableton créé(s).");
                Object[] o2 = {Os.OPEN, "OK"};
                String msg = o[0] + (ok == 0 ? "" : "\nBasse et Synthé : la piste « (son MPC) » joue le vrai son de la MPC. Pour changer d'instrument,\n"
                        + "pose-en un sur la piste « (notes) » et coupe l'autre.\n\n" + o[1]);
                if (JOptionPane.showOptionDialog(w.frame, msg, "AblejossLink", JOptionPane.DEFAULT_OPTION,
                        ok == 0 ? JOptionPane.ERROR_MESSAGE : JOptionPane.INFORMATION_MESSAGE, null, o2, o2[0]) == 0) Os.open((File) o[1]);
            });
        });
    }

    private static File folder(JossWin w) {
        return new File(w.prefs.get("liveDir", new File(Prep.backupRoot(w.prefs).getParentFile(), "JossLink vers Ableton").getAbsolutePath()));
    }

    static JPanel panel(JossWin w, JList<String> list, File[] dir) {
        JPanel p = new JPanel(new BorderLayout(8, 8));
        p.add(new JLabel("<html>Choisis un ou plusieurs morceaux. Chacun devient un nouveau projet Ableton Live 11 (ou plus récent).<br>"
                + "Rien n'est modifié sur la MPC, ni dans tes projets Ableton.</html>"), BorderLayout.NORTH);
        list.setVisibleRowCount(16);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean foc) {
                super.getListCellRendererComponent(l, label((String) v), i, sel, foc);
                setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
                return this;
            }
        });
        list.setSelectedIndex(0);
        JScrollPane sp = new JScrollPane(list);
        sp.setPreferredSize(new Dimension(640, 360));
        p.add(sp, BorderLayout.CENTER);
        JPanel south = new JPanel(new BorderLayout(8, 0));
        JLabel where = new JLabel("Dans : " + dir[0]);
        where.setForeground(Color.GRAY);
        JButton change = new JButton("Changer de dossier…");
        change.addActionListener(e -> {
            File d = Os.chooseDir(w == null ? null : w.frame, "Où créer les projets Ableton", dir[0].isDirectory() ? dir[0] : dir[0].getParentFile());
            if (d != null) { dir[0] = d; where.setText("Dans : " + d); }
        });
        south.add(where, BorderLayout.CENTER);
        south.add(change, BorderLayout.EAST);
        p.add(south, BorderLayout.SOUTH);
        return p;
    }

    /** « Titre », avec le groupe ou le dossier derrière. */
    static String label(String name) {
        int i = name.lastIndexOf('/');
        if (i < 0) return name;
        String where = name.substring(0, i), t = name.substring(i + 1);
        return t + "   —   " + (where.startsWith("@") ? "groupe " + where.substring(1) : where);
    }

    static String summary(File als, PrepLive.Piece p) {
        List<String> tracks = new ArrayList<>();
        int clips = 0;
        for (PrepLive.Track t : p.tracks) { tracks.add(t.name); clips += t.clips.size(); }
        StringBuilder b = new StringBuilder(String.format(Locale.FRENCH, "✓ %s : %s ; %d clip(s), %d notes%s%s%n", p.title,
                String.join(", ", tracks), clips, p.notes(), p.blocks.isEmpty() ? "" : ", arrangement", p.audio.isEmpty() ? "" : ", piste audio"));
        for (String m : p.missing) b.append("    son introuvable sur la MPC : ").append(m).append("\n");
        return b.toString();
    }
}
