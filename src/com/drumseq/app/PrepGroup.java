package com.drumseq.app;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * « Envoyer dans un groupe de la MPC » : la setlist entière dans un groupe, dont tous les morceaux partagent un seul
 * DrumSet de 64 pads. Ici on choisit le pad de chaque son (sa place habituelle d'abord) et on prépare l'envoi ;
 * la MPC le vérifie et le range d'un coup (MPCSeq/core/group_in.cpp, à garder d'accord avec write()).
 */
final class PrepGroup {
    static final int PADS = 64, BANK = 16;
    static final String GROUPS = "/data/mpcseq/Groupes", IN = "/data/mpcseq/Reception";
    /** Que faire d'un son dont la place habituelle est prise par un autre. */
    static final int ASIDE = 0, USE = 1, REPLACE = 2;

    /** Sons d'origine de la MPC, dans l'ordre de ses pads (DrumKit::originName). */
    static final String[] ORIGIN = {"Kick", "Snare", "HH fermé", "HH ouvert", "Clap", "Rim", "Tom grave", "Tom médium",
            "Tom aigu", "Crash", "Ride", "Cowbell", "Claves", "Kick long", "Snare 2", "Tambourin"};

    // ------------------------------------------------------------------ le groupe, tel qu'il est sur la MPC

    static final class Pad {
        String name = "", file = "";
        int origin = -1;

        boolean used() { return !file.isEmpty() || origin >= 0; }

        /** Ce que tient le pad, comme grp::holds. */
        String holds() { return !file.isEmpty() ? file : origin >= 0 ? "origine " + origin : "libre"; }
    }

    static final class Group {
        String name;
        boolean isNew;
        final Pad[] pads = new Pad[PADS];
        /** Morceaux du groupe → pads qu'ils jouent. */
        final Map<String, Set<Integer>> songs = new TreeMap<>();
        final Map<String, List<String>> setlists = new TreeMap<>();
        /** Empreinte → fichier de Sons/. */
        final Map<String, String> sounds = new HashMap<>();
    }

    /** Groupe neuf : les 16 sons d'origine, comme grp::create. */
    static Group fresh(String name) {
        Group g = new Group();
        g.name = name;
        g.isNew = true;
        for (int i = 0; i < PADS; i++) {
            g.pads[i] = new Pad();
            if (i < BANK) { g.pads[i].origin = i; g.pads[i].name = ORIGIN[i]; }
        }
        return g;
    }

    /** Lit une copie du dossier d'un groupe (sans ses sons : leurs empreintes sont ajoutées par l'appelant). */
    static Group read(File dir, String name) throws Exception {
        Group g = fresh(name);
        g.isNew = false;
        for (int i = 0; i < PADS; i++) g.pads[i] = new Pad();
        String t = text(new File(dir, "DrumSet.txt"));
        if (!t.startsWith("JossLink batterie ") || !t.endsWith("\nfin\n")) throw new Exception("le DrumSet du groupe « " + name + " » est illisible");
        Pad p = null;
        for (String l : t.split("\n")) {
            if (l.startsWith("pad ")) {
                String[] f = l.split(" ", 3);
                p = g.pads[Integer.parseInt(f[1])];
                p.name = f.length > 2 ? f[2] : "";
            } else if (p != null && l.startsWith("son ")) p.file = l.substring(4);
            else if (p != null && l.startsWith("origine ")) p.origin = Integer.parseInt(l.substring(8).trim());
        }
        List<String> rels = new ArrayList<>();
        list(new File(dir, "Morceaux"), "", ".mpcseq", rels);
        for (String r : rels) {
            Set<Integer> on = new TreeSet<>();
            int track = -1;
            for (String l : text(new File(dir, "Morceaux/" + r + ".mpcseq")).split("\n")) {
                if (l.startsWith("track ")) track = Integer.parseInt(l.substring(6).trim().split(" ")[0]);
                else if (track == 0 && l.startsWith("note ")) on.add(Integer.parseInt(l.split(" ")[3]));
            }
            g.songs.put(nfc(r), on);
        }
        rels.clear();
        list(new File(dir, "Setlists"), "", ".setlist", rels);
        for (String r : rels) {
            List<String> s = new ArrayList<>();
            for (String l : text(new File(dir, "Setlists/" + r + ".setlist")).split("\n")) if (l.startsWith("song ")) s.add(nfc(l.substring(5)));
            g.setlists.put(nfc(r), s);
        }
        return g;
    }

    private static void list(File d, String pre, String ext, List<String> out) {
        File[] fs = d.listFiles();
        if (fs == null) return;
        Arrays.sort(fs);
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (f.isDirectory()) list(f, pre + n + "/", ext, out);
            else if (n.endsWith(ext)) out.add(pre + n.substring(0, n.length() - ext.length()));
        }
    }

    private static String text(File f) throws Exception { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }

    /** Mac écrit parfois « é » en deux signes ; la MPC, en un seul. */
    static String nfc(String s) { return Normalizer.normalize(s, Normalizer.Form.NFC); }

    // ------------------------------------------------------------------ places

    /**
     * Places classiques d'un son d'après son nom, la meilleure d'abord ; vide : pas reconnu. Banque A : la batterie
     * de la MPC ; banque B : les percussions General MIDI (DrumKit::standardName dans MPCSeq/core/kits.cpp).
     */
    static int[] places(String name) {
        String n = " " + DrumSet.english(name).replace("bassdrum", "kick").replace("snr", "snare") + " ";
        boolean hi = n.contains(" hi") || n.contains(" ht "), lo = has(n, " lo", "floor", " lt "), mid = has(n, " mid", " mt ");
        if (has(n, "bass line", "bassline")) return at();
        if (has(n, " hho ", "hihat open", "hi hat open")) return at(3);
        if (n.contains("vibraslap")) return at(22);
        String f = AlsImport.family(n);
        if (f == null) return at();
        switch (f) {
            case "kick": return has(n, "long", "808") ? at(13, 0) : at(0, 13);
            case "snare": return n.contains("verb") ? at(14, 1) : at(1, 14);
            case "chat": return at(2);
            case "ohat": return at(3);
            case "clap": return at(4);
            case "rim": return at(5);
            case "crash": return n.contains("china") || n.contains("chinese") ? at(16) : n.contains("splash") ? at(19) : at(9, 21);
            case "ride": return has(n, "bell", " cup ", "cloche") ? at(17) : at(10, 23);
            case "cowbell": return at(11, 20);
            case "clave": return at(12);
            case "tamb": return at(15, 18);
            case "bongo": return lo ? at(25) : hi ? at(24) : at(24, 25);
            case "conga": return n.contains("mute") || mid ? at(26, 27) : lo ? at(28) : hi || n.contains("open") ? at(27, 26) : at(27, 28, 26);
            case "timL": return at(30);
            case "timH": return hi ? at(29) : at(29, 30);
            case "agogo": return at(31);
            default:
        }
        if (!f.startsWith("tom") || (n.contains("tom") && !n.matches(".* (hi|high|lo|low|mid|floor)?tom.*"))) return at();   // « Custom »
        return lo ? at(6) : hi || n.contains(" tom 1 ") ? at(8) : mid ? at(7) : n.contains(" tom 3 ") ? at(6) : at(7, 6, 8);
    }

    private static int[] at(int... p) { return p; }

    private static boolean has(String n, String... words) {
        for (String w : words) if (n.contains(w)) return true;
        return false;
    }

    /** Son d'origine le plus proche d'une note General MIDI (padForGm dans joss.cpp), -1 : aucun. */
    static int originForNote(int note) {
        switch (note) {
            case 36: return 0;
            case 38: case 40: return 1;
            case 42: case 44: return 2;
            case 46: return 3;
            case 39: return 4;
            case 37: return 5;
            case 41: case 43: case 45: return 6;
            case 47: case 48: return 7;
            case 50: return 8;
            case 49: case 57: return 9;
            case 51: case 59: return 10;
            case 56: return 11;
            case 75: return 12;
            case 35: return 13;
            case 54: return 15;
            default: return -1;
        }
    }

    static String padName(int p) { return (char) ('A' + p / BANK) + String.valueOf(p % BANK + 1); }

    // ------------------------------------------------------------------ le plan

    static final class Item {
        String rel, title;
        Song song;
        boolean exists, send;
        /** Ligne jouée → son. */
        final Map<Integer, Sound> rows = new TreeMap<>();
    }

    static final class Sound {
        /** Empreinte du fichier, ou « origine N ». */
        String key, label, file = "";
        int origin = -1, std = -1, level, hits;
        /** Ses places classiques ; std : la première qui lui revient. */
        int[] places = {};
        final Set<Item> songs = new LinkedHashSet<>();
        /** Pad donné ; own : il y était déjà. */
        int pad = -1;
        boolean own;
        /** Le pad de sa place habituelle, tenu par un autre son : on demande. */
        boolean asked;
        String against = "";
        /** Volumes différents d'un morceau à l'autre. */
        boolean levels;
    }

    static final class Plan {
        final JossFolder folder;
        final String setlist;
        final boolean chain;
        Group group;
        final List<Item> items = new ArrayList<>();
        /** Réponses, par son : gardées quand on coche ou décoche un morceau. */
        final Map<String, Integer> answers = new HashMap<>();
        boolean replaceOrder;
        // calculé par place()
        List<Sound> sounds = new ArrayList<>();
        final Sound[] at = new Sound[PADS];
        final List<String> notes = new ArrayList<>();
        String error;

        Plan(JossFolder folder, String setlist, boolean chain) { this.folder = folder; this.setlist = setlist; this.chain = chain; }

        int count(boolean exists) {
            int n = 0;
            for (Item i : items) if (i.send && i.exists == exists) n++;
            return n;
        }

        int padsUsed() {
            int n = 0;
            for (int p = 0; p < PADS; p++) if (at[p] != null || group.pads[p].used()) n++;
            return n;
        }
    }

    /** Titre d'un morceau dans le groupe : sans le numéro de l'ordre d'Ableton, et un nom que la MPC accepte. */
    static String cleanTitle(String rel) {
        String t = PrepDevice.bare(nfc(Setlist.title(rel)));
        return clean(t.isEmpty() ? nfc(Setlist.title(rel)) : t);
    }

    static String clean(String s) {
        s = nfc(s).replaceAll("[\\\\/:*?\"<>|\\x00-\\x1F]", "").replaceAll("^[ .@]+", "").trim();
        while (s.getBytes(StandardCharsets.UTF_8).length > 60) s = s.substring(0, s.offsetByCodePoints(s.length(), -1));
        return s.trim();
    }

    static Plan plan(JossFolder f, Setlist sl, Map<String, Song> songs, Group g) throws Exception {
        Plan p = new Plan(f, clean(sl.name), sl.chain);
        p.group = g;
        if (p.setlist.isEmpty()) throw new Exception("cette setlist n'a pas de nom");
        Set<String> taken = new LinkedHashSet<>();
        for (String rel : sl.songs) {
            Song s = songs.get(rel);
            if (s == null) { p.notes.add("« " + Setlist.title(rel) + " » n'est pas sur " + Os.THE + " : il ne partira pas."); continue; }
            Item i = new Item();
            i.rel = rel;
            i.song = s;
            String base = cleanTitle(rel);
            i.title = base;
            for (int k = 2; !taken.add(i.title.toLowerCase(Locale.ROOT)); k++) i.title = base + " " + k;
            i.exists = g.songs.containsKey(i.title);
            i.send = !i.exists;   // rien n'est remplacé sans être coché
            p.items.add(i);
        }
        if (p.items.isEmpty()) throw new Exception("cette setlist n'a aucun morceau à envoyer");
        place(p);
        return p;
    }

    /** Donne un pad à chaque son des morceaux cochés, d'après le groupe et les réponses. */
    static void place(Plan p) throws Exception {
        p.error = null;
        p.sounds = new ArrayList<>();
        Arrays.fill(p.at, null);
        Map<String, Sound> all = new LinkedHashMap<>();
        for (Item i : p.items) {
            i.rows.clear();
            if (!i.send || i.song.kit == null) continue;
            Kit k = i.song.kit;
            for (int r = 0; r < Kit.SIZE; r++) {
                int hits = 0;
                for (Pattern q : i.song.sequences) for (int s = 0; s < Math.min(q.length, Pattern.MAX_STEPS); s++) if (q.cells[r][s] > 0) hits++;
                boolean any = hits > 0;   // notes au-delà de la fin : la MPC les garde aussi
                for (Pattern q : i.song.sequences) for (int s = 0; s < Pattern.MAX_STEPS && !any; s++) any = q.cells[r][s] > 0;
                if (!any) continue;
                String key, label;
                int origin = -1;
                if (k.hasSample(r)) {
                    key = p.folder.soundMd5(k.samples[r]);
                    if (key == null) throw new Exception("il manque le son « " + k.samples[r] + " » de « " + i.title + " » dans le dossier de la setlist");
                    label = JossWin.sampleLabel(k.samples[r], k.names[r]);
                } else {
                    origin = originForNote(k.notes[r]);
                    if (origin < 0) {   // un son d'origine n'existe que pour la banque A
                        int[] q = places(k.names[r]);
                        if (q.length > 0 && q[0] < BANK) origin = q[0];
                    }
                    if (origin < 0) origin = 5;
                    key = "origine " + origin;
                    label = ORIGIN[origin];
                }
                Sound s = all.get(key);
                int level = i.song.sequences.isEmpty() ? 0 : i.song.sequences.get(0).levels[r];
                if (s == null) {
                    s = new Sound();
                    s.key = key;
                    s.label = clean(label).isEmpty() ? "Son" : clean(label);
                    s.origin = origin;
                    s.file = origin >= 0 ? "" : k.samples[r];
                    s.level = level;
                    s.places = places(s.label);
                    if (origin >= 0) {   // sa place à lui d'abord, puis l'autre de son instrument
                        List<Integer> l = new ArrayList<>();
                        l.add(origin);
                        for (int q : s.places) if (q >= BANK) l.add(q);
                        s.places = l.stream().mapToInt(Integer::intValue).toArray();
                    }
                    if (s.places.length == 0) s.places = places(k.names[r]);
                    if (s.places.length > 0) s.std = s.places[0];
                    all.put(key, s);
                } else if (s.level != level) s.levels = true;
                s.songs.add(i);
                s.hits += hits;
                i.rows.put(r, s);
            }
        }
        // pads tenus : un son, ou un son d'origine joué par un morceau du groupe qui reste
        boolean[] held = new boolean[PADS];
        for (int n = 0; n < PADS; n++) held[n] = !p.group.pads[n].file.isEmpty();
        for (Map.Entry<String, Set<Integer>> e : p.group.songs.entrySet()) {
            boolean leaves = false;
            for (Item i : p.items) leaves |= i.send && i.title.equals(e.getKey());
            if (!leaves) for (int n : e.getValue()) if (n >= 0 && n < PADS) held[n] = true;
        }
        List<Sound> todo = new ArrayList<>();
        for (Sound s : all.values()) {   // déjà dans le DrumSet : même pad
            for (int n = 0; n < PADS && s.pad < 0; n++) {
                Pad q = p.group.pads[n];
                if (p.at[n] != null || (s.origin >= 0 && n < BANK && !held[n])) continue;   // son d'origine que rien ne joue encore : les samples d'abord
                if (s.origin >= 0 ? q.file.isEmpty() && q.origin == s.origin : !q.file.isEmpty() && q.file.equals(p.group.sounds.get(s.key))) {
                    s.pad = n;
                    s.own = true;
                    p.at[n] = s;
                }
            }
            if (s.pad < 0) todo.add(s);
        }
        // les sons les plus partagés d'abord : ce sont eux, les sons de base
        todo.sort((a, b) -> a.songs.size() != b.songs.size() ? b.songs.size() - a.songs.size() : b.hits - a.hits);
        List<Sound> aside = new ArrayList<>();
        // « Kick 808 » va sur Kick long et « Snare Verb » sur Snare 2, sauf s'il n'y a pas d'autre kick ou d'autre snare
        for (int[] v : new int[][]{{13, 0}, {14, 1}}) {
            boolean main = held[v[1]] || p.at[v[1]] != null;
            for (Sound s : todo) main |= s.std == v[1];
            for (Sound s : todo) if (!main && s.origin < 0 && s.std == v[0]) { s.std = v[1]; main = true; }
        }
        for (Sound s : todo) {
            if (s.std >= 0 && !held[s.std] && p.at[s.std] == null) { s.pad = s.std; p.at[s.std] = s; }
            else aside.add(s);
        }
        List<Sound> free = new ArrayList<>();
        for (Sound s : aside) {
            Sound there = s.std < 0 ? null : p.at[s.std];
            if (s.std >= 0) {
                s.against = there != null ? there.label : p.group.pads[s.std].name;
                // les morceaux qui jouent aussi l'autre ont simplement les deux
                s.asked = there == null || !there.songs.containsAll(s.songs);
            }
            int a = s.asked ? p.answers.getOrDefault(s.key, ASIDE) : ASIDE;
            if (a == ASIDE) free.add(s);
            else if (a == USE) s.pad = s.std;
        }
        Map<Integer, Sound> takes = new HashMap<>();
        for (Sound s : aside) {
            if (!s.asked || p.answers.getOrDefault(s.key, ASIDE) != REPLACE) continue;
            Sound other = takes.put(s.std, s);
            if (other != null) p.error = "« " + other.label + " » et « " + s.label + " » veulent tous les deux remplacer le même son : gardes-en un.";
            Sound was = p.at[s.std];
            if (was != null) was.pad = s.std;   // ceux qui jouaient l'ancien jouent le nouveau
            s.pad = s.std;
            p.at[s.std] = s;
        }
        for (Sound s : todo) {   // son d'origine resté chez lui : rien à changer dans le DrumSet
            Pad q = s.pad < 0 ? null : p.group.pads[s.pad];
            if (q != null && s.origin >= 0 && q.file.isEmpty() && q.origin == s.origin) s.own = true;
        }
        int missing = 0;
        for (Sound s : free) {   // son autre place classique (« Crash 2 »…)
            for (int n : s.places) if (s.pad < 0 && p.at[n] == null && !held[n]) { s.pad = n; p.at[n] = s; }
        }
        for (Sound s : free) {   // sinon banques C et D : les places de A et B restent pour les instruments à venir
            if (s.pad >= 0) continue;
            for (int n = 2 * BANK; n < PADS && s.pad < 0; n++) if (p.at[n] == null && !held[n] && !p.group.pads[n].used()) s.pad = n;
            for (int n = BANK; n < 2 * BANK && s.pad < 0; n++) if (p.at[n] == null && !held[n] && !p.group.pads[n].used()) s.pad = n;
            for (int n = 0; n < BANK && s.pad < 0; n++) if (p.at[n] == null && !held[n]) s.pad = n;
            if (s.pad < 0) missing++;
            else p.at[s.pad] = s;
        }
        if (missing > 0 && p.error == null) p.error = "Il manque " + missing + " pad(s) : le DrumSet n'en a que 64. Prends le son du groupe pour certains, ou envoie moins de morceaux.";
        p.sounds.addAll(all.values());
    }

    /** Sons qui entrent dans le DrumSet (ou changent un pad). */
    static List<Sound> entering(Plan p) {
        List<Sound> out = new ArrayList<>();
        for (int n = 0; n < PADS; n++) {
            Sound s = p.at[n];
            if (s != null && !(s.own && s.pad == n)) out.add(s);
        }
        return out;
    }

    // ------------------------------------------------------------------ l'envoi

    /** Prépare l'envoi dans « dir » (vide). Que des noms simples dans les fichiers : les vrais noms sont dans envoi.txt. */
    static void write(Plan p, File dir) throws Exception {
        if (p.error != null) throw new Exception(p.error);
        StringBuilder o = new StringBuilder("JossLink envoi 1\ngroupe\t").append(p.group.name).append('\n');
        File sons = new File(dir, "Sons"), songs = new File(dir, "Morceaux");
        sons.mkdirs();
        songs.mkdirs();
        Map<String, String> need = new LinkedHashMap<>();   // fichier → son nom dans le groupe
        for (Sound s : entering(p)) if (!s.file.isEmpty()) need.put(s.file, s.label);
        for (Item i : p.items) if (i.send) for (Song.AudioClip c : i.song.clips) need.putIfAbsent(c.file, clean(c.file.substring(0, c.file.lastIndexOf('.'))));
        int n = 0;
        for (String f : need.keySet()) {
            String h = p.folder.soundMd5(f), there = h == null ? null : p.group.sounds.get(h);
            if (h == null) throw new Exception("il manque le son « " + f + " » dans le dossier de la setlist");
            if (there != null) { o.append("la\t").append(f).append('\t').append(there).append('\n'); continue; }
            String at = ++n + f.substring(f.lastIndexOf('.')).toLowerCase(Locale.ROOT);
            Files.copy(new File(p.folder.sons(), f).toPath(), new File(sons, at).toPath());
            o.append("son\t").append(at).append('\t').append(f).append('\t').append(need.get(f)).append('\n');
        }
        for (int q = 0; q < PADS; q++) {
            Sound s = p.at[q];
            if (s == null || (s.own && s.pad == q)) continue;
            o.append("pad\t").append(q).append('\t').append(s.label).append('\t').append(s.file).append('\t').append(s.origin).append('\t')
                    .append(s.level).append('\t').append(p.group.pads[q].holds()).append('\n');
        }
        n = 0;
        for (Item i : p.items) {
            if (!i.send) continue;
            n++;
            Files.write(new File(songs, n + ".json").toPath(), i.song.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
            o.append("morceau\t").append(n).append('\t').append(i.title).append('\t').append(i.exists ? "remplacer" : "nouveau").append('\n');
            for (Map.Entry<Integer, Sound> r : i.rows.entrySet()) o.append("ligne\t").append(r.getKey()).append('\t').append(r.getValue().pad).append('\n');
        }
        String mode = !p.group.setlists.containsKey(p.setlist) ? "nouvelle" : p.replaceOrder ? "remplacer" : "completer";
        o.append("setlist\t").append(p.setlist).append('\t').append(p.chain ? 1 : 0).append('\t').append(mode).append('\n');
        for (Item i : p.items) o.append("titre\t").append(i.title).append('\n');
        o.append("fin\n");
        Files.write(new File(dir, "envoi.txt").toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Les groupes de la MPC ; null : son JossLink est d'avant les groupes. */
    static List<String> groups(String serial) throws Exception {
        String r = PrepSend.mpc(serial, 30, "cd " + GROUPS + " 2>/dev/null || exit 0; echo '##'; for f in *; do [ -f \"$f/DrumSet.txt\" ] && printf '%s\\n' \"$f\"; done; true", null);
        if (!r.startsWith("##")) return null;
        List<String> out = new ArrayList<>();
        for (String l : r.split("\n")) if (!l.startsWith("##") && !l.trim().isEmpty()) out.add(l);
        return out;
    }

    static Group fetch(String serial, String name) throws Exception {
        File tmp = Files.createTempDirectory("ablejoss-groupe").toFile();
        try {
            String dir = GROUPS + "/" + name;
            PrepSend.pull(null, serial, dir + "/DrumSet.txt", new File(tmp, "DrumSet.txt"));
            for (String d : new String[]{"Morceaux", "Setlists"}) PrepSend.pullDir(null, serial, dir + "/" + d, tmp);
            Group g = read(tmp, name);
            List<String> files = new ArrayList<>();
            for (String x : PrepSend.listNames(null, serial, dir + "/Sons", "")) if (!x.equals("*")) files.add(x);
            for (Map.Entry<String, String> e : PrepSend.md5s(null, serial, dir + "/Sons", files).entrySet()) g.sounds.put(e.getValue(), e.getKey());
            return g;
        } finally {
            PrepDevice.deleteTree(tmp);
        }
    }

    /** Envoie et attend que la MPC ait rangé. Vide : c'est fait ; « attente » : elle le fera à l'arrêt de la musique. */
    static String send(String serial, Plan p, java.util.function.Consumer<String> progress) throws Exception {
        File tmp = Files.createTempDirectory("ablejoss-envoi").toFile(), tar = File.createTempFile("ablejoss-envoi", ".tar");
        String id = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date());
        try {
            progress.accept("Préparation de l'envoi…");
            write(p, tmp);
            ProcessBuilder pb = new ProcessBuilder("tar", "--format", "ustar", "-cf", tar.getAbsolutePath(), "-C", tmp.getAbsolutePath(), "envoi.txt", "Sons", "Morceaux");
            pb.environment().put("COPYFILE_DISABLE", "1");   // Mac : pas de fichiers « ._ » cachés
            Process t = pb.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (t.waitFor() != 0) throw new Exception("préparation de l'envoi impossible");
            progress.accept(String.format(Locale.FRENCH, "Envoi vers la MPC (%.1f Mo)…", tar.length() / 1048576.0));
            // Reçu sous un nom caché, puis renommé : la MPC ne voit jamais un envoi à moitié arrivé.
            PrepSend.mpc(serial, 1800, "mkdir -p " + IN + " && cd " + IN + " && mkdir .envoi-" + id + " && if tar xf - -C .envoi-" + id + " && [ -f .envoi-" + id
                    + "/envoi.txt ]; then mv .envoi-" + id + " " + id + "; else rm -rf .envoi-" + id + "; echo 'plus de place sur la MPC, ou réseau coupé' >&2; exit 1; fi", tar);
            progress.accept("La MPC range le set…");
            for (int i = 0; i < 60; i++) {
                Thread.sleep(1000);
                String r = PrepSend.mpc(serial, 30, "cd " + IN + "; [ -f " + id + ".reponse ] && cat " + id + ".reponse && rm -f " + id + ".reponse; true", null).trim();
                if (r.equals("ok")) return "";
                if (!r.isEmpty()) throw new Exception(r);
            }
            return "attente";
        } finally {
            PrepDevice.deleteTree(tmp);
            tar.delete();
        }
    }
}
