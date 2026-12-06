package com.drumseq.app;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Version ligne de commande (tests) : java -cp … com.drumseq.app.PrepCli &lt;dossier setlist&gt; &lt;dossier de sortie&gt;. */
public final class PrepCli {
    public static void main(String[] a) {
        File dir = new File(a[0]);
        List<PrepProject> ps = new ArrayList<>();
        for (File f : Prep.findProjects(dir)) {
            PrepProject p = new PrepProject(f);
            p.analyze();
            ps.add(p);
            System.out.println("== " + p.name);
            for (String s : p.report()) System.out.println("  " + s);
        }
        Kit kit = Kit.defaults();
        int[] map = new int[128];
        java.util.Arrays.fill(map, -2);
        for (PrepProject p : ps) {
            Map<Integer, String> pads = p.padNames();
            for (Map.Entry<Integer, Integer> e : p.usage().entrySet()) {
                int n = e.getKey();
                if (map[n] == -2) map[n] = AlsImport.guessRow(pads.get(n), n, kit);
                System.out.println("  note " + n + " (" + pads.get(n) + ", " + e.getValue() + " coups) → "
                        + (map[n] >= 0 ? kit.names[map[n]] : "—"));
            }
        }
        for (int i = 0; i < 128; i++) if (map[i] == -2) map[i] = -1;
        PrepExport.Report r = PrepExport.run(ps, map, new File(a[1]), dir.getName(), false, System.out::println);
        for (String s : r.lines) System.out.println(s);
    }
}
