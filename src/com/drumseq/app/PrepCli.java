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
        boolean smp = a.length > 2 && a[2].equals("--samples"); // samples du projet partout
        for (PrepProject p : ps) {
            if (p.project == null) continue;
            PrepAssign.assign(p, kit, new java.util.HashMap<>());
            if (smp) java.util.Arrays.fill(p.useSample, true);
            Map<Integer, String> pads = p.padNames();
            System.out.println("== instruments de " + p.name);
            for (Map.Entry<Integer, Integer> e : p.usage().entrySet()) {
                int n = e.getKey();
                System.out.println("  note " + n + " (" + pads.get(n) + ", " + e.getValue() + " coups) → "
                        + (p.map[n] >= 0 ? kit.names[p.map[n]] : "—"));
            }
        }
        if (java.util.Arrays.asList(a).contains("--harmonize")) {
            System.out.println("== harmonisation");
            for (String d : PrepAssign.harmonize(ps, kit, new java.util.HashMap<>())) System.out.println("  ≠ " + d);
        }
        PrepExport.Report r = PrepExport.run(ps, new File(a[1]), dir.getName(), false, System.out::println);
        for (String s : r.lines) System.out.println(s);
    }
}
