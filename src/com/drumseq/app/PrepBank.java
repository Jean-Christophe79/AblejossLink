package com.drumseq.app;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;

/**
 * Banque de sons : un dossier du Mac (une machine par sous-dossier : TR-626, CR78…) recopié sur l'appareil
 * dans « Banque ». JossLink la propose en premier quand on choisit un sample pour un instrument.
 * L'envoi n'ajoute ou ne met à jour que des fichiers de la banque : il ne touche ni aux morceaux ni à « Sons ».
 */
final class PrepBank {
    private PrepBank() { }

    static final String DIR = "bank.dir", LOOSE = "bank.loose";

    static boolean isAudio(String n) {
        String l = n.toLowerCase(Locale.ROOT);
        return !l.startsWith(".") && (l.endsWith(".wav") || l.endsWith(".flac") || l.endsWith(".mp3")
                || l.endsWith(".ogg") || l.endsWith(".m4a") || l.endsWith(".aif") || l.endsWith(".aiff"));
    }

    /** Machine → fichiers. Les sons posés à la racine vont dans la machine « loose ». */
    static Map<String, List<File>> scan(File dir, String loose) {
        Map<String, List<File>> m = new LinkedHashMap<>();
        File[] fs = dir.listFiles();
        if (fs == null) return m;
        java.util.Arrays.sort(fs, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        List<File> root = new ArrayList<>();
        for (File f : fs) {
            if (f.isFile() && isAudio(f.getName())) root.add(f);
            if (!f.isDirectory() || f.getName().startsWith(".")) continue;
            File[] in = f.listFiles();
            List<File> l = new ArrayList<>();
            if (in != null) for (File g : in) if (g.isFile() && isAudio(g.getName())) l.add(g);
            l.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            if (!l.isEmpty()) m.computeIfAbsent(f.getName(), k -> new ArrayList<>()).addAll(l);
        }
        if (!root.isEmpty()) m.computeIfAbsent(loose, k -> new ArrayList<>()).addAll(0, root);
        return m;
    }

    static void open(JossWin w) {
        final JDialog d = new JDialog(w.frame, "Banque de sons", true);
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        final JLabel info = new JLabel();
        final JTextField loose = new JTextField(w.prefs.get(LOOSE, "TR-626"), 14);
        final JLabel dirL = new JLabel();
        Runnable refresh = () -> {
            String s = w.prefs.get(DIR, null);
            File dir = s == null ? null : new File(s);
            if (dir == null || !dir.isDirectory()) {
                dirL.setText("Dossier : (aucun)");
                info.setText("<html><div style='width:420px'>Choisis le dossier de tes sons : un sous-dossier par "
                        + "machine (TR-626, CR78…). Sur l'appareil, quand tu choisis un sample pour un instrument, "
                        + "JossLink proposera d'abord ces sons, triés par machine.</div></html>");
                return;
            }
            dirL.setText("Dossier : " + shortPath(dir));
            StringBuilder b = new StringBuilder("<html><div style='width:420px'>");
            int n = 0;
            for (Map.Entry<String, List<File>> e : scan(dir, loose.getText().trim()).entrySet()) {
                b.append("<b>").append(esc(e.getKey())).append("</b> : ").append(e.getValue().size()).append(" sons<br>");
                n += e.getValue().size();
            }
            b.append(n == 0 ? "Aucun son dans ce dossier." : "<br>" + n + " sons en tout.").append("</div></html>");
            info.setText(b.toString());
        };
        refresh.run();
        JButton choose = new JButton("Choisir le dossier…");
        choose.addActionListener(e -> {
            String s = w.prefs.get(DIR, null);
            File f = Os.chooseDir(w.frame, "Dossier de la banque de sons", s == null ? null : new File(s));
            if (f != null) { w.prefs.put(DIR, f.getAbsolutePath()); refresh.run(); d.pack(); }
        });
        loose.addActionListener(e -> { w.prefs.put(LOOSE, loose.getText().trim()); refresh.run(); d.pack(); });
        loose.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override public void focusLost(java.awt.event.FocusEvent e) {
                w.prefs.put(LOOSE, loose.getText().trim()); refresh.run(); d.pack();
            }
        });
        JButton send = new JButton("Envoyer à l'appareil");
        send.addActionListener(e -> {
            String s = w.prefs.get(DIR, null);
            String lo = loose.getText().trim().isEmpty() ? "Banque" : loose.getText().trim().replaceAll("[\\\\/:]", "_");
            w.prefs.put(LOOSE, lo);
            if (s == null || !new File(s).isDirectory()) { w.error("Choisis d'abord le dossier de la banque."); return; }
            d.dispose();
            final Map<String, List<File>> m = scan(new File(s), lo);
            w.withDevice((adb, dev, root) -> w.work("Envoi de la banque de sons…", () -> send(w, adb, dev.serial, root, m),
                    r -> javax.swing.JOptionPane.showMessageDialog(w.frame, r, "Banque de sons",
                            javax.swing.JOptionPane.INFORMATION_MESSAGE)));
        });
        JButton close = new JButton("Fermer");
        close.addActionListener(e -> d.dispose());

        JPanel r1 = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 6, 0));
        r1.add(dirL);
        r1.add(choose);
        JPanel r2 = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 6, 0));
        r2.add(new JLabel("Sons posés directement dans le dossier → machine :"));
        r2.add(loose);
        JPanel r3 = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 6, 0));
        r3.add(close);
        r3.add(send);
        for (JPanel x : new JPanel[]{r1, r2}) x.setAlignmentX(0f);
        info.setAlignmentX(0f);
        r3.setAlignmentX(0f);
        p.add(r1);
        p.add(javax.swing.Box.createVerticalStrut(6));
        p.add(r2);
        p.add(javax.swing.Box.createVerticalStrut(10));
        p.add(info);
        p.add(javax.swing.Box.createVerticalStrut(12));
        p.add(r3);
        d.setContentPane(p);
        d.pack();
        d.setLocationRelativeTo(w.frame);
        d.setVisible(true);
    }

    /** Envoie ce qui manque ou a changé ; renvoie le compte rendu. */
    static String send(JossWin w, String adb, String serial, String root, Map<String, List<File>> m) throws Exception {
        int sent = 0, same = 0;
        for (Map.Entry<String, List<File>> e : m.entrySet()) {
            String dir = root + "/Banque/" + e.getKey();
            PrepSend.mkdirs(adb, serial, dir);
            List<String> names = new ArrayList<>();
            for (File f : e.getValue()) names.add(f.getName());
            Map<String, String> dev = PrepSend.md5s(adb, serial, dir, names);
            for (File f : e.getValue()) {
                String md = PrepHarmony.md5(f);
                if (md != null && md.equalsIgnoreCase(dev.get(f.getName()))) { same++; continue; }
                w.progress("Banque : " + e.getKey() + " / " + f.getName());
                PrepSend.push(adb, serial, f, dir + "/" + f.getName());
                sent++;
            }
        }
        return "Banque de sons sur l'appareil : " + sent + " son(s) envoyé(s), " + same + " déjà à jour.\n\n"
                + "Dans JossLink : Config → Affectations des instruments → touche le sample d'un instrument.";
    }

    static String shortPath(File f) {
        String p = f.getAbsolutePath(), h = System.getProperty("user.home");
        if (h != null && p.startsWith(h)) p = "~" + p.substring(h.length());
        return p.length() > 60 ? "…" + p.substring(p.length() - 59) : p;
    }

    private static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;"); }
}
