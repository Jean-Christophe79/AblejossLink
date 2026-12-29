package com.drumseq.app;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Attribution automatique des notes d'un projet Ableton aux instruments JossLink, morceau par morceau.
 *
 * Chaque instrument JossLink ne reçoit qu'un pad d'Ableton tant qu'il reste des instruments libres :
 *  1. d'abord le choix déjà fait à la main pour un pad de même nom (dans un autre morceau) ;
 *  2. puis l'instrument qui correspond au nom du pad (« Hi Hat Closed » → HH Closed), le pad le plus joué en premier ;
 *  3. les pads restants (deuxième caisse claire, sons inconnus…) vont sur des instruments que le morceau n'utilise pas,
 *     de préférence un son proche (deuxième caisse claire → Rim Shot, Clap…).
 * Il ne regroupe deux pads sur un même instrument que s'il n'y a plus d'instrument libre.
 */
final class PrepAssign {
    private PrepAssign() { }

    /**
     * Instruments libres essayés ensuite : les instruments 19–32 et les percussions d'abord,
     * les éléments de base (Kick, Snare, Hats) en dernier.
     */
    static final int[] SPARE = {31, 30, 29, 28, 25, 26, 24, 27, 23, 22, 21, 20, 19, 18,
            9, 10, 16, 15, 14, 13, 17, 8, 7, 6, 12, 4, 11, 5, 2, 3, 1, 0};

    /**
     * Instruments proches, essayés en premier quand celui du pad est déjà pris (numéros du kit par défaut :
     * 18 Kick 2, 19 Snare 2, 20 Snare 3, 21–23 Toms 2, 24 Crash 2, 25 China, 26 Ride Bell, 27 Pedal HH,
     * 28 Low Conga, 29 Agogo, 30 Bongo, 31 Wood Block).
     */
    private static int[] related(String fam) {
        if (fam == null) return new int[0];
        switch (fam) {
            case "kick": return new int[]{18, 6, 10, 17};         // Kick 2, toms graves, conga
            case "snare": return new int[]{19, 20, 12, 4, 16};    // Snare 2 et 3, rim shot, clap, claves
            case "clap": return new int[]{12, 19, 16};
            case "rim": return new int[]{16, 20, 1, 4};
            case "chat": return new int[]{27, 15, 14, 2};         // Pedal HH, shaker, tambourin, HH open
            case "ohat": return new int[]{3, 27, 14, 5};
            case "crash": return new int[]{24, 25, 11};           // Crash 2, China, ride
            case "ride": return new int[]{26, 5, 13};             // Ride Bell
            case "tom": case "tomL": case "tomM": case "tomH": case "timL": case "timH":
                return new int[]{6, 7, 8, 21, 22, 23, 10, 9, 17};
            case "conga": case "bongo": return new int[]{28, 30, 17, 9, 10, 8};
            case "tamb": case "shaker": return new int[]{15, 14, 3};
            case "cowbell": case "agogo": return new int[]{29, 13, 16, 9};
            case "clave": return new int[]{16, 31, 12};
            default: return new int[0];
        }
    }

    /**
     * Attribue les notes encore jamais vues de ce morceau (map[note] == -2).
     * remembered : nom du pad (clé de nameKey) → instrument choisi à la main dans un autre morceau.
     */
    static void assign(PrepProject p, Kit kit, Map<String, Integer> remembered) {
        int[] map = p.map;
        Map<Integer, Integer> usage = p.usage();
        Map<Integer, String> pads = p.padNames();
        boolean[] taken = new boolean[Kit.SIZE];
        List<Integer> todo = new ArrayList<>();
        for (int n : usage.keySet()) {
            if (n < 0 || n > 127) continue;
            if (map[n] == -2) todo.add(n);
            else if (map[n] >= 0 && map[n] < Kit.SIZE) taken[map[n]] = true;
        }
        if (todo.isEmpty()) return;
        // le pad le plus joué choisit en premier ; à égalité, celui qui est sur la note de l'instrument (38 = Snare…)
        todo.sort((a, b) -> {
            int c = Integer.compare(usage.get(b), usage.get(a));
            return c != 0 ? c : Boolean.compare(onOwnNote(b, pads.get(b), kit), onOwnNote(a, pads.get(a), kit));
        });

        List<Integer> left = new ArrayList<>();
        // 1. choix déjà faits à la main pour le même nom de pad
        for (int n : todo) {
            Integer r = remembered.get(nameKey(pads.get(n)));
            if (r != null && r == -1) map[n] = -1;
            else if (r != null && r >= 0 && r < Kit.SIZE && !taken[r]) { map[n] = r; taken[r] = true; }
            else left.add(n);
        }
        todo = left;
        left = new ArrayList<>();
        // 2. l'instrument du même nom (Kick, Snare, HH Closed…), s'il est libre
        for (int n : todo) {
            int r = AlsImport.guessRow(pads.get(n), n, kit);
            if (r >= 0 && !taken[r]) { map[n] = r; taken[r] = true; }
            else left.add(n);
        }
        // 3. les autres : un instrument libre, proche si possible
        for (int n : left) {
            int r = -1;
            for (int c : related(family(pads.get(n), n))) if (c < Kit.SIZE && !taken[c]) { r = c; break; }
            if (r < 0) for (int i : SPARE) if (i < Kit.SIZE && !taken[i]) { r = i; break; }
            if (r >= 0) taken[r] = true;
            else r = AlsImport.guessRow(pads.get(n), n, kit); // plus aucun instrument libre : on regroupe
            map[n] = r;
        }
    }

    /** Le pad est sur la note de son instrument (« Snare » sur 38) : prioritaire à égalité de coups. */
    private static boolean onOwnNote(int note, String padName, Kit kit) {
        int r = AlsImport.guessRow(padName, note, kit);
        return r >= 0 && kit.notes[r] == note;
    }

    /**
     * Le pad de cette note joue en MIDI (si une sortie est branchée) : choix de l'utilisateur, sinon oui quand
     * le pad est sur l'instrument qui lui correspond (« Hihat Closed » sur HH Closed : la boîte à rythme a le bon son),
     * non quand il a été mis sur un instrument libre (deuxième caisse claire sur Rim Shot…).
     */
    static boolean midi(PrepProject p, int note) {
        int m = p.midi[note];
        if (m >= 0) return m == 1;
        int row = p.map[note];
        if (row < 0) return false;
        String pad = p.padNames().get(note);
        Kit kit = Kit.defaults();
        String fam = family(pad, note);
        return fam != null && AlsImport.guessRow(pad, note, kit) == row;
    }

    private static String family(String padName, int note) {
        String f = AlsImport.family(padName);
        return f != null ? f : AlsImport.family(DrumMaps.sounds("General MIDI").get(note));
    }

    /** Clé d'un nom de pad pour mémoriser les choix : minuscules, sans espaces en trop. */
    static String nameKey(String padName) {
        return padName == null ? "" : padName.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    /**
     * Nom de l'instrument qui joue le sample d'un pad : le nom affiché sur le pad dans Ableton
     * (18 caractères au plus) ; à défaut, le nom du fichier du sample.
     */
    static String sampleName(AlsProject.Pad pad) {
        if (pad == null) return "";
        String n = pad.name == null ? "" : pad.name.trim();
        if (n.isEmpty()) {
            String f = !pad.sampleFile.isEmpty() ? pad.sampleFile : pad.sampleAbs;
            n = new File(f.replace('\\', '/')).getName();
            int dot = n.lastIndexOf('.');
            if (dot > 0) n = n.substring(0, dot);
            n = n.replaceAll("(-\\d{1,2})+$", "").trim(); // suffixes des copies faites par Ableton
        }
        return n.length() > 18 ? n.substring(0, 18).trim() : n;
    }
    // ------------------------------------------------------------------ harmonisation de toute la setlist

    /** Clé d'un pad pour reconnaître « le même pad » d'un morceau à l'autre : son nom, sinon sa note. */
    static String padKey(String padName, int note) {
        String k = nameKey(padName);
        return k.isEmpty() ? "#" + note : k;
    }

    /** Clé de chaque note d'un morceau ; deux pads de même nom dans un morceau sont distingués par leur note. */
    static Map<Integer, String> keysOf(PrepProject p) {
        Map<Integer, String> pads = p.padNames();
        Map<String, Integer> count = new java.util.HashMap<>();
        for (int n : p.usage().keySet()) count.merge(padKey(pads.get(n), n), 1, Integer::sum);
        Map<Integer, String> out = new java.util.HashMap<>();
        for (int n : p.usage().keySet()) {
            String k = padKey(pads.get(n), n);
            out.put(n, count.get(k) > 1 ? k + " @" + n : k);
        }
        return out;
    }

    /**
     * Rend les affectations cohérentes sur tous les morceaux : un même pad (même nom dans Ableton) va sur
     * le même instrument JossLink partout. Deux pads joués dans un même morceau ne partagent jamais un
     * instrument tant qu'il en reste de libres ; quand ce n'est pas possible, le morceau concerné reçoit
     * une exception (le moins possible). Les pads le plus joués sur l'ensemble des morceaux choisissent d'abord,
     * en gardant si possible l'instrument que tu leur as donné le plus souvent.
     * Renvoie les pads qui ne sont pas sur le même instrument partout (texte prêt à afficher).
     */
    static List<String> harmonize(List<PrepProject> ps, Kit kit, Map<String, Integer> remembered) {
        Map<String, Integer> total = new java.util.HashMap<>();
        Map<String, int[]> votes = new java.util.HashMap<>(); // [0..SIZE-1] coups par instrument, [SIZE] ignoré
        Map<String, java.util.Set<String>> neighbors = new java.util.HashMap<>();
        Map<String, String> sampleName = new java.util.HashMap<>();
        Map<String, Integer> sampleNote = new java.util.HashMap<>(), sampleHits = new java.util.HashMap<>();
        for (PrepProject p : ps) {
            if (p.project == null || p.drum == null) continue;
            Map<Integer, Integer> usage = p.usage();
            Map<Integer, String> pads = p.padNames();
            Map<Integer, String> keyOf = keysOf(p);
            List<String> keys = new ArrayList<>();
            for (Map.Entry<Integer, Integer> e : usage.entrySet()) {
                int n = e.getKey(), hits = e.getValue();
                if (n < 0 || n > 127) continue;
                String k = keyOf.get(n);
                keys.add(k);
                Integer t = total.get(k);
                total.put(k, (t == null ? 0 : t) + hits);
                if (!sampleHits.containsKey(k) || hits > sampleHits.get(k)) { // l'exemple le plus joué
                    sampleName.put(k, pads.get(n));
                    sampleNote.put(k, n);
                    sampleHits.put(k, hits);
                }
                int[] v = votes.computeIfAbsent(k, x -> new int[Kit.SIZE + 1]);
                int r = p.map[n];
                if (r >= 0 && r < Kit.SIZE) v[r] += hits;
                else if (r == -1) v[Kit.SIZE] += hits;
            }
            for (String a : keys) for (String b : keys) {
                if (!a.equals(b)) neighbors.computeIfAbsent(a, x -> new java.util.HashSet<>()).add(b);
            }
        }
        List<String> order = new ArrayList<>(total.keySet());
        order.sort((a, b) -> Integer.compare(total.get(b), total.get(a)));

        // 1. un instrument par pad, pour toute la setlist
        Map<String, Integer> rowOf = new java.util.HashMap<>();
        for (String k : order) {
            int[] v = votes.get(k);
            Integer rem = remembered.get(k.replaceAll(" @\\d+$", ""));
            int assigned = 0;
            for (int i = 0; i < Kit.SIZE; i++) assigned += v[i];
            if ((rem != null && rem == -1) || (rem == null && v[Kit.SIZE] > assigned)) { // ignoré
                rowOf.put(k, -1);
                continue;
            }
            List<Integer> pref = new ArrayList<>();
            if (rem != null && rem >= 0 && rem < Kit.SIZE) pref.add(rem);
            List<Integer> byVote = new ArrayList<>();
            for (int i = 0; i < Kit.SIZE; i++) if (v[i] > 0) byVote.add(i);
            byVote.sort((a, b) -> Integer.compare(v[b], v[a]));
            pref.addAll(byVote);
            String pad = sampleName.get(k);
            int note = sampleNote.get(k);
            int g = AlsImport.guessRow(pad, note, kit);
            if (g >= 0) pref.add(g);
            for (int c : related(family(pad, note))) pref.add(c);
            for (int c : SPARE) pref.add(c);
            java.util.Set<String> nb = neighbors.getOrDefault(k, java.util.Collections.<String>emptySet());
            int chosen = -1;
            for (int r : pref) {
                if (r < 0 || r >= Kit.SIZE) continue;
                boolean clash = false;
                for (String o : nb) {
                    Integer ro = rowOf.get(o);
                    if (ro != null && ro == r) { clash = true; break; }
                }
                if (!clash) { chosen = r; break; }
            }
            if (chosen < 0) chosen = pref.isEmpty() ? -1 : pref.get(0); // impossible partout : réglé morceau par morceau
            rowOf.put(k, chosen);
        }

        // 2. chaque morceau suit ; s'il y a encore un conflit, le pad le moins joué prend un instrument libre
        Map<String, java.util.Set<Integer>> rowsUsed = new java.util.HashMap<>();
        Map<String, List<String>> where = new java.util.HashMap<>();
        for (PrepProject p : ps) {
            if (p.project == null || p.drum == null) continue;
            Map<Integer, Integer> usage = p.usage();
            Map<Integer, String> pads = p.padNames();
            List<Integer> notes = new ArrayList<>();
            for (int n : usage.keySet()) if (n >= 0 && n < 128) notes.add(n);
            notes.sort((a, b) -> Integer.compare(usage.get(b), usage.get(a)));
            boolean[] taken = new boolean[Kit.SIZE];
            Map<Integer, String> keyOf = keysOf(p);
            for (int n : notes) {
                String k = keyOf.get(n);
                int r = rowOf.get(k);
                if (r >= 0 && taken[r]) {
                    int alt = -1;
                    for (int c : related(family(pads.get(n), n))) if (c < Kit.SIZE && !taken[c]) { alt = c; break; }
                    if (alt < 0) for (int c : SPARE) if (c < Kit.SIZE && !taken[c]) { alt = c; break; }
                    if (alt >= 0) r = alt; // sinon (plus de 32 pads) : on regroupe
                }
                p.map[n] = r;
                if (r >= 0) {
                    taken[r] = true;
                    rowsUsed.computeIfAbsent(k, x -> new java.util.TreeSet<>()).add(r);
                    where.computeIfAbsent(k + "\t" + r, x -> new ArrayList<>()).add(p.name);
                }
            }
        }
        List<String> diff = new ArrayList<>();
        for (String k : order) {
            java.util.Set<Integer> rs = rowsUsed.get(k);
            if (rs == null || rs.size() < 2) continue;
            StringBuilder sb = new StringBuilder("« " + (sampleName.get(k) != null ? sampleName.get(k) : k) + " » : ");
            boolean first = true;
            for (int r : rs) {
                List<String> songs = where.get(k + "\t" + r);
                sb.append(first ? "" : " ; ").append(kit.names[r]).append(" dans ").append(String.join(", ", songs));
                first = false;
            }
            diff.add(sb.toString());
        }
        return diff;
    }

    /**
     * Cale un nouveau morceau sur les morceaux déjà réglés, sans toucher à ceux-ci : un pad déjà connu (même nom)
     * va sur l'instrument qu'il a dans les autres morceaux (le plus fréquent) ; un pad inconnu prend de préférence
     * un instrument que la setlist n'utilise pas encore. Renvoie le détail (texte prêt à afficher).
     */
    static List<String> harmonizeNew(PrepProject np, List<PrepProject> others, Kit kit, Map<String, Integer> remembered) {
        List<String> out = new ArrayList<>();
        if (np.project == null || np.drum == null) return out;
        Map<String, int[]> votes = new java.util.HashMap<>(); // [SIZE] = ignoré
        boolean[] usedInSet = new boolean[Kit.SIZE];
        for (PrepProject p : others) {
            if (p.project == null || p.drum == null) continue;
            Map<Integer, Integer> usage = p.usage();
            Map<Integer, String> keyOf = keysOf(p);
            for (Map.Entry<Integer, Integer> e : usage.entrySet()) {
                int n = e.getKey();
                if (n < 0 || n > 127) continue;
                int[] v = votes.computeIfAbsent(keyOf.get(n).replaceAll(" @\\d+$", ""), x -> new int[Kit.SIZE + 1]);
                int r = p.map[n];
                if (r >= 0 && r < Kit.SIZE) { v[r] += e.getValue(); usedInSet[r] = true; }
                else if (r == -1) v[Kit.SIZE] += e.getValue();
            }
        }
        Map<Integer, Integer> usage = np.usage();
        Map<Integer, String> pads = np.padNames();
        Map<Integer, String> keyOf = keysOf(np);
        List<Integer> notes = new ArrayList<>();
        for (int n : usage.keySet()) if (n >= 0 && n < 128) { notes.add(n); np.map[n] = -2; }
        notes.sort((a, b) -> Integer.compare(usage.get(b), usage.get(a)));
        boolean[] taken = new boolean[Kit.SIZE];
        List<Integer> left = new ArrayList<>();
        Map<Integer, Integer> elsewhere = new java.util.HashMap<>(); // note en conflit → son instrument ailleurs
        // 1. pads connus : le même instrument que dans les autres morceaux
        for (int n : notes) {
            int[] v = votes.get(keyOf.get(n).replaceAll(" @\\d+$", ""));
            String pad = pads.get(n) != null ? pads.get(n) : "note " + n;
            if (v == null) { left.add(n); continue; }
            int best = -1;
            for (int i = 0; i < Kit.SIZE; i++) if (v[i] > 0 && (best < 0 || v[i] > v[best])) best = i;
            if (best < 0 || v[Kit.SIZE] > v[best]) {
                np.map[n] = -1;
                out.add("= « " + pad + " » : ignoré, comme dans les autres morceaux");
            } else if (!taken[best]) {
                np.map[n] = best;
                taken[best] = true;
                out.add("= « " + pad + " » → " + kit.names[best] + " (comme dans les autres morceaux)");
            } else {
                left.add(n);
                elsewhere.put(n, best);
            }
        }
        // 2. pads nouveaux (ou en conflit) : de préférence un instrument que la setlist n'utilise pas encore
        for (int n : left) {
            String pad = pads.get(n);
            Integer rem = remembered.get(nameKey(pad));
            List<Integer> pref = new ArrayList<>();
            if (rem != null && rem >= 0) pref.add(rem);
            int g = AlsImport.guessRow(pad, n, kit);
            if (g >= 0) pref.add(g);
            for (int c : related(family(pad, n))) pref.add(c);
            for (int c : SPARE) pref.add(c);
            int r = -1;
            for (int c : pref) if (c >= 0 && c < Kit.SIZE && !taken[c] && !usedInSet[c]) { r = c; break; }
            if (r < 0) for (int c : pref) if (c >= 0 && c < Kit.SIZE && !taken[c]) { r = c; break; }
            if (r < 0) r = g; // plus aucun instrument libre : on regroupe
            np.map[n] = r;
            if (r >= 0) taken[r] = true;
            Integer was = elsewhere.get(n);
            if (was == null) out.add("+ « " + (pad != null ? pad : "note " + n) + " » (nouveau) → "
                    + (r >= 0 ? kit.names[r] : "—"));
            else out.add("! « " + pad + " » : " + kit.names[was] + " dans les autres morceaux, mais déjà pris ici → "
                    + (r >= 0 ? kit.names[r] : "—"));
        }
        return out;
    }

    /**
     * Pour la MPC (pas de boîte à rythme) : chaque pad d'Ableton joué a sa propre ligne et son propre sample.
     * Les pads déjà seuls sur leur ligne la gardent ; ceux qui la partageaient prennent une ligne libre
     * (plus de Kit.SIZE pads : les moins joués restent groupés). Les notes ignorées (-1) le restent.
     * Renvoie le nombre de pads qui ont changé de ligne.
     */
    static int onePadPerRow(PrepProject pp) {
        Map<Integer, Integer> use = pp.usage();
        Map<Integer, AlsProject.Pad> pads = pp.pads();
        List<Integer> notes = new ArrayList<>();
        for (Map.Entry<Integer, Integer> e : use.entrySet()) {
            int n = e.getKey();
            if (n >= 0 && n < 128 && e.getValue() > 0 && pp.map[n] != -1) notes.add(n);
        }
        notes.sort((a, b) -> Integer.compare(use.get(b), use.get(a)));   // les plus joués d'abord
        boolean[] taken = new boolean[Kit.SIZE];
        List<Integer> moving = new ArrayList<>();
        for (int n : notes) {
            int r = pp.map[n];
            if (r >= 0 && r < Kit.SIZE && !taken[r]) taken[r] = true;
            else moving.add(n);
        }
        int moved = 0;
        for (int n : moving) {
            int r = -1;
            AlsProject.Pad pad = pads.get(n);
            int g = AlsImport.guessRow(pad != null ? pad.name : "", n, Kit.defaults());
            if (g >= 0 && g < Kit.SIZE && !taken[g]) r = g;
            if (r < 0) for (int k = 0; k < Kit.SIZE; k++) if (!taken[k]) { r = k; break; }
            if (r < 0) {   // plus de ligne libre : reste groupé (ou, pas encore attribué, la ligne de son nom)
                if (pp.map[n] < 0 && g >= 0) pp.map[n] = g;
                continue;
            }
            if (pp.map[n] != r) moved++;
            pp.map[n] = r;
            taken[r] = true;
        }
        for (int n : notes) {   // le sample de chaque pad, joué par la MPC (jamais envoyé en MIDI)
            AlsProject.Pad pad = pads.get(n);
            int st = pp.sampleState(pad);
            if (st == PrepProject.SAMPLE_OK) { pp.useSample[n] = true; pp.midi[n] = 0; }
        }
        return moved;
    }
}
