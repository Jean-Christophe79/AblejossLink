package com.drumseq.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * « Une ligne = un son » pour toute une setlist : chaque son (reconnu par le contenu de son sample,
 * ou par sa note MIDI s'il est joué par la boîte à rythme) reçoit une ligne fixe, la même dans tous les
 * morceaux, et tous les morceaux reçoivent le même kit. Ainsi la table de mixage de JossLink (un volume
 * par ligne) règle chaque son une fois pour toute la setlist.
 */
final class PrepHarmony {
    private PrepHarmony() { }

    /** Kit standard de la setlist : le kit, et l'identité du son de chaque ligne (null = ligne libre). */
    static final class SetKit {
        Kit kit = Kit.defaults();
        final String[] id = new String[Kit.SIZE];

        int rowOf(String ident) {
            for (int r = 0; r < Kit.SIZE; r++) if (ident.equals(id[r])) return r;
            return -1;
        }

        int freeRow(String name, int note) {
            int g = AlsImport.guessRow(name, note, Kit.defaults());
            if (g >= 0 && g < Kit.SIZE && id[g] == null) return g;
            for (int r : PrepAssign.SPARE) if (r < Kit.SIZE && id[r] == null) return r;
            for (int r = 0; r < Kit.SIZE; r++) if (id[r] == null) return r;
            return -1;
        }

        void save(File f) throws Exception {
            JSONObject o = new JSONObject();
            o.put("kit", kit.toJson());
            JSONArray a = new JSONArray();
            for (String s : id) a.put(s == null ? "" : s);
            o.put("ids", a);
            Files.write(f.toPath(), o.toString(2).getBytes(StandardCharsets.UTF_8));
        }

        static SetKit load(File f) {
            if (f == null || !f.isFile()) return null;
            try {
                JSONObject o = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                SetKit k = new SetKit();
                JSONObject ko = o.optJSONObject("kit");
                if (ko != null) k.kit = Kit.fromJson(ko);
                JSONArray a = o.optJSONArray("ids");
                if (a != null) for (int i = 0; i < Kit.SIZE && i < a.length(); i++) {
                    String s = a.optString(i, "");
                    k.id[i] = s.isEmpty() ? null : s;
                }
                return k;
            } catch (Exception e) {
                return null;
            }
        }
    }

    /** Identité du son d'une ligne : contenu du sample (empreinte), sinon note MIDI, sinon nom. */
    static String identity(Kit k, int row, Function<String, String> sampleHash) {
        if (k.hasSample(row)) {
            String h = sampleHash.apply(k.samples[row]);
            return h != null ? "smp:" + h : "file:" + k.samples[row];
        }
        if (k.notes[row] >= 0) return "midi:" + k.notes[row];
        return "name:" + k.names[row].toLowerCase(Locale.ROOT);
    }

    /** Nombre de coups de chaque ligne dans le morceau (une séquence compte autant de fois qu'elle est jouée). */
    static int[] hits(Song s) {
        int[] h = new int[Kit.SIZE];
        for (int q = 0; q < s.sequences.size(); q++) {
            Pattern p = s.sequences.get(q);
            int times = 0;
            for (int e : s.arrangement) if (e == q) times++;
            times = Math.max(1, times);
            for (int r = 0; r < Kit.SIZE; r++)
                for (int st = 0; st < Pattern.MAX_STEPS; st++) if (p.cells[r][st] != 0) h[r] += times;
        }
        return h;
    }

    /** Un son de la setlist : où il est, combien il joue. */
    static final class Sound {
        final String id;
        int total;
        final int[] votes = new int[Kit.SIZE];
        String name, sample;
        int note, bestHits = -1;
        boolean sampleMidi;
        final List<String> songs = new ArrayList<>();

        Sound(String id) { this.id = id; }
    }

    /** Résultat : le kit standard, et pour chaque morceau d'où va chaque ligne. */
    static final class Plan {
        SetKit set;
        final Map<String, Sound> sounds = new LinkedHashMap<>();
        /** Par morceau : ligne d'origine → ligne standard (-1 = ligne vide). */
        final Map<String, int[]> moves = new LinkedHashMap<>();
        final List<String> notes = new ArrayList<>();
    }

    /**
     * Construit le kit standard d'après les morceaux (rel → morceau). Les sons déjà présents dans « previous »
     * gardent leur ligne ; les autres prennent la ligne où ils sont le plus joués si elle est libre.
     */
    static Plan plan(Map<String, Song> songs, SetKit previous, Function<String, String> sampleHash) {
        Plan pl = new Plan();
        Map<String, String[]> idsOf = new HashMap<>();
        Map<String, int[]> hitsOf = new HashMap<>();
        Map<Integer, Integer> channels = new HashMap<>();
        for (Map.Entry<String, Song> e : songs.entrySet()) {
            Song s = e.getValue();
            int[] h = hits(s);
            String[] ids = new String[Kit.SIZE];
            for (int r = 0; r < Kit.SIZE; r++) {
                if (h[r] == 0) continue;
                String id = identity(s.kit, r, sampleHash);
                ids[r] = id;
                Sound so = pl.sounds.computeIfAbsent(id, Sound::new);
                so.total += h[r];
                so.votes[r] += h[r];
                if (!so.songs.contains(e.getKey())) so.songs.add(e.getKey());
                if (h[r] > so.bestHits) { // le nom, la note et le sample de l'endroit où il joue le plus
                    so.bestHits = h[r];
                    so.name = s.kit.names[r];
                    so.note = s.kit.notes[r];
                    so.sample = s.kit.hasSample(r) ? s.kit.samples[r] : null;
                    so.sampleMidi = s.kit.hasSample(r) && s.kit.sampleMidi[r];
                }
            }
            idsOf.put(e.getKey(), ids);
            hitsOf.put(e.getKey(), h);
            channels.merge(s.kit.channel, 1, Integer::sum);
        }

        SetKit set = new SetKit();
        if (previous != null) {
            set.kit = previous.kit.copy();
            System.arraycopy(previous.id, 0, set.id, 0, Kit.SIZE);
        }
        List<Sound> order = new ArrayList<>(pl.sounds.values());
        // le son présent dans le plus de morceaux choisit sa ligne d'abord (puis le plus joué)
        order.sort((a, b) -> a.songs.size() != b.songs.size() ? Integer.compare(b.songs.size(), a.songs.size())
                : Integer.compare(b.total, a.total));
        Map<String, Integer> rowOf = new HashMap<>();
        for (Sound so : order) {
            int r = set.rowOf(so.id);
            if (r >= 0) { rowOf.put(so.id, r); continue; }
            // la ligne où il joue le plus, si elle est libre
            Integer[] byVote = new Integer[Kit.SIZE];
            for (int i = 0; i < Kit.SIZE; i++) byVote[i] = i;
            java.util.Arrays.sort(byVote, (a, b) -> Integer.compare(so.votes[b], so.votes[a]));
            for (int c : byVote) if (so.votes[c] > 0 && set.id[c] == null) { r = c; break; }
            if (r < 0) r = set.freeRow(so.name, so.note);
            if (r < 0) { // plus de ligne libre : il partage la ligne d'un son de même famille (ou la moins jouée)
                String fam = AlsImport.family(so.name);
                int least = -1;
                for (int c = 0; c < Kit.SIZE; c++) {
                    Sound o = soundAt(pl, set, c);
                    if (fam != null && o != null && fam.equals(AlsImport.family(o.name))) { r = c; break; }
                    if (least < 0 || (o != null && soundAt(pl, set, least) != null
                            && o.total < soundAt(pl, set, least).total)) least = c;
                }
                if (r < 0) r = least;
                pl.notes.add("« " + so.name + " » partage la ligne " + (r + 1) + " (« " + set.kit.names[r]
                        + " ») : plus de 32 sons différents dans la setlist.");
                rowOf.put(so.id, r);
                continue;
            }
            set.id[r] = so.id;
            set.kit.names[r] = so.name;
            set.kit.notes[r] = so.note;
            set.kit.samples[r] = so.sample;
            set.kit.sampleMidi[r] = so.sampleMidi;
            rowOf.put(so.id, r);
        }
        int ch = set.kit.channel, best = -1;
        for (Map.Entry<Integer, Integer> c : channels.entrySet()) if (c.getValue() > best) { best = c.getValue(); ch = c.getKey(); }
        if (previous == null) set.kit.channel = ch; // sinon le canal du kit de la setlist reste
        pl.set = set;

        for (Map.Entry<String, String[]> e : idsOf.entrySet()) {
            int[] mv = new int[Kit.SIZE];
            java.util.Arrays.fill(mv, -1);
            String[] ids = e.getValue();
            for (int r = 0; r < Kit.SIZE; r++) if (ids[r] != null) mv[r] = rowOf.get(ids[r]);
            pl.moves.put(e.getKey(), mv);
            // deux lignes du morceau qui jouent le même son : elles sont réunies
            for (int a = 0; a < Kit.SIZE; a++) for (int b = a + 1; b < Kit.SIZE; b++) {
                if (mv[a] >= 0 && mv[a] == mv[b])
                    pl.notes.add(Setlist.title(e.getKey()) + " : lignes " + (a + 1) + " et " + (b + 1)
                            + " réunies (même son « " + set.kit.names[mv[a]] + " »).");
            }
        }
        return pl;
    }

    private static Sound soundAt(Plan pl, SetKit set, int row) {
        return set.id[row] == null ? null : pl.sounds.get(set.id[row]);
    }

    /** Déplace les lignes du morceau selon « move » et lui donne le kit standard. */
    static void apply(Song s, int[] move, Kit std) {
        for (Pattern p : s.sequences) {
            int[][] cells = new int[Kit.SIZE][Pattern.MAX_STEPS];
            int[] levels = new int[Kit.SIZE];
            boolean[] set = new boolean[Kit.SIZE];
            for (int r = 0; r < Kit.SIZE; r++) {
                int t = move[r];
                if (t < 0) continue;
                for (int st = 0; st < Pattern.MAX_STEPS; st++)
                    cells[t][st] = Math.max(cells[t][st], p.cells[r][st]);
                if (!set[t]) { levels[t] = p.levels[r]; set[t] = true; }
            }
            for (int r = 0; r < Kit.SIZE; r++) {
                System.arraycopy(cells[r], 0, p.cells[r], 0, Pattern.MAX_STEPS);
                p.levels[r] = levels[r];
            }
            if (p.kit != null) p.kit = std.copy();
        }
        s.kit = std.copy();
    }

    /** Le morceau change-t-il (une ligne déplacée, ou un kit différent) ? */
    static boolean changes(Song s, int[] move, Kit std) throws Exception {
        for (int r = 0; r < Kit.SIZE; r++) if (move[r] >= 0 && move[r] != r) return true;
        return !s.kit.toJson().toString().equals(std.toJson().toString());
    }

    /** Empreinte MD5 d'un fichier du Mac (null s'il est illisible). */
    static String md5(File f) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] d = md.digest(Files.readAllBytes(f.toPath()));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** Texte du kit standard : une ligne par instrument utilisé, avec le nombre de morceaux. */
    static List<String> describe(Plan pl) {
        List<String> out = new ArrayList<>();
        int free = 0;
        for (int r = 0; r < Kit.SIZE; r++) {
            Sound so = soundAt(pl, pl.set, r);
            if (so == null) { free++; continue; }
            String src = so.sample != null ? "sample" : so.note >= 0 ? "MIDI " + Kit.noteName(so.note) : "son interne";
            out.add(String.format(Locale.FRENCH, "%2d. %-20s %-12s %2d morceau(x)", r + 1, cut(so.name, 20), src,
                    so.songs.size()));
        }
        out.add(String.format(Locale.FRENCH, "    + %d ligne(s) libre(s)", free));
        return out;
    }

    private static String cut(String s, int n) { return s.length() > n ? s.substring(0, n - 1) + "…" : s; }
}
