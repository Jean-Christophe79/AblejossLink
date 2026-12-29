package com.drumseq.app;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * DrumSet : une batterie complète dans un seul fichier .zip (ou un dossier), un son par pad :
 * « PAD1_Grosse_caisse.wav », « PAD2_Snare.mp3 »… Le numéro donne le pad, le reste le nom affiché.
 * Une fois converti, le son s'appelle « NomDuSet - PAD01_Grosse caisse.flac » : la MPC lit le numéro du pad dans ce nom
 * (voir drumSetPad dans MPCSeq/core/sample.cpp, à garder d'accord avec NAMED).
 */
final class DrumSet {
    /** Un pad = une ligne JossLink. */
    static final int MAX_PADS = Kit.SIZE;
    private static final long MAX_FILE = 100L << 20;

    static final Pattern FILE = Pattern.compile("(?i)pad[ _-]*0*(\\d{1,3})(?:[ _.-]+(.*))?");
    /** Son d'un DrumSet dans « Sons » : 1 = le set, 2 = le pad, 3 = le nom. */
    static final Pattern NAMED = Pattern.compile("(.+) - PAD(\\d\\d)_(.+)");

    static final class Pad {
        final int n;
        final String label;
        final File file;
        /** Nom dans « Sons », une fois converti. */
        String sound;

        Pad(int n, String label, File file) { this.n = n; this.label = label; this.file = file; }

        @Override public String toString() { return n + " · " + label; }
    }

    final String name;
    final TreeMap<Integer, Pad> pads = new TreeMap<>();
    final List<String> ignored = new ArrayList<>();
    /** Dossier temporaire des fichiers sortis du .zip (null si un dossier a été lu). */
    File tmp;

    private DrumSet(String name) { this.name = name; }

    void close() { if (tmp != null) PrepDevice.deleteTree(tmp); }

    // ------------------------------------------------------------------ lecture

    static DrumSet read(File src) throws Exception {
        String base = src.getName();
        if (src.isFile() && base.lastIndexOf('.') > 0) base = base.substring(0, base.lastIndexOf('.'));
        base = PrepExport.cleanName(base.replace('_', ' ')).replace(" - ", " ").trim();
        if (base.length() > 30) base = base.substring(0, 30).trim();
        DrumSet s = new DrumSet(base.isEmpty() ? "DrumSet" : base);
        try {
            if (src.isDirectory()) s.readDir(src);
            else s.readZip(src);
            if (s.pads.isEmpty()) throw new Exception("aucun son « PAD1_Nom.wav », « PAD2_Nom.wav »… dans « " + src.getName() + " »");
            return s;
        } catch (Exception e) {
            s.close();
            throw e;
        }
    }

    private void readDir(File dir) throws Exception {
        File[] fs = dir.listFiles();
        if (fs == null) throw new Exception("dossier illisible");
        Arrays.sort(fs);
        for (File f : fs) if (f.isFile() && !f.getName().startsWith(".")) add(f.getName(), f);
    }

    private void readZip(File src) throws Exception {
        tmp = Files.createTempDirectory("ablejoss-drumset").toFile();
        ZipFile z;
        try {
            z = new ZipFile(src);
        } catch (java.util.zip.ZipException e) {
            throw new Exception("« " + src.getName() + " » n'est pas un fichier .zip (un .rar est à refaire en .zip : "
                    + "sélectionne les sons, clic droit, Compresser)");
        }
        try {
            int k = 0;
            for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                String full = e.getName().replace('\\', '/');
                String n = full.substring(full.lastIndexOf('/') + 1); // jamais le chemin du .zip : seulement le nom
                if (e.isDirectory() || n.isEmpty() || n.startsWith(".") || full.startsWith("__MACOSX")) continue;
                int dot = n.lastIndexOf('.');
                File f = new File(tmp, ++k + (dot >= 0 ? n.substring(dot).replaceAll("[^.A-Za-z0-9]", "") : ""));
                if (!PrepBank.isAudio(n)) { ignored.add(n); continue; }
                try (InputStream in = z.getInputStream(e); java.io.OutputStream out = Files.newOutputStream(f.toPath())) {
                    byte[] b = new byte[1 << 16];
                    long total = 0;
                    for (int r; (r = in.read(b)) > 0; ) {
                        if ((total += r) > MAX_FILE) throw new Exception("« " + n + " » est trop gros pour un son de batterie");
                        out.write(b, 0, r);
                    }
                }
                add(n, f);
            }
        } finally {
            z.close();
        }
    }

    private void add(String fileName, File f) throws Exception {
        int dot = fileName.lastIndexOf('.');
        String stem = java.text.Normalizer.normalize(dot > 0 ? fileName.substring(0, dot) : fileName, java.text.Normalizer.Form.NFC);
        Matcher m = FILE.matcher(stem);
        if (!PrepBank.isAudio(fileName) || !m.matches()) { ignored.add(fileName); return; }
        int n = Integer.parseInt(m.group(1));
        if (n < 1 || n > MAX_PADS) { ignored.add(fileName + " (pads 1 à " + MAX_PADS + ")"); return; }
        if (pads.containsKey(n)) throw new Exception("deux sons pour le pad " + n + " : « " + pads.get(n).label + " » et « " + fileName + " »");
        String label = m.group(2) == null ? "" : m.group(2).replace('_', ' ').replaceAll("\\s+", " ").trim();
        if (label.isEmpty()) label = "Pad " + n;
        pads.put(n, new Pad(n, label.length() > 24 ? label.substring(0, 24).trim() : label, f));
    }

    /** Convertit les sons et les range dans « Sons ». Un son déjà là est repris, jamais remplacé. */
    void install(File sons) throws Exception {
        for (Pad p : pads.values()) {
            File made = File.createTempFile("josslink-pad", PrepExport.AUDIO_EXT);
            try {
                PrepExport.convert(p.file, 0, 3600, made, 1);
                if (made.length() < 100) throw new Exception("son vide");
                p.sound = Sounds.place(made, String.format(Locale.ROOT, "%s - PAD%02d_%s", name, p.n, PrepExport.cleanName(p.label)),
                        PrepExport.AUDIO_EXT, sons, n -> null);
            } catch (Exception e) {
                throw new Exception("pad " + p.n + " (« " + p.label + " ») : " + e.getMessage(), e);
            } finally {
                made.delete();
            }
        }
    }

    /** Pad d'un son de « Sons » venu d'un DrumSet (0 : non). */
    static int padOf(String sound) {
        Matcher m = named(sound);
        return m == null ? 0 : Integer.parseInt(m.group(2));
    }

    /** Nom affiché d'un son venu d'un DrumSet (null : ce n'en est pas un). */
    static String labelOf(String sound) {
        Matcher m = named(sound);
        return m == null ? null : m.group(3);
    }

    private static Matcher named(String sound) {
        if (sound == null) return null;
        int dot = sound.lastIndexOf('.');
        Matcher m = NAMED.matcher(dot > 0 ? sound.substring(0, dot) : sound);
        if (!m.matches()) return null;
        int n = Integer.parseInt(m.group(2));
        return n >= 1 && n <= MAX_PADS ? m : null;
    }

    // ------------------------------------------------------------------ correspondance

    /** Un instrument de la setlist : tous les sons du même nom, dans tous les morceaux. */
    static final class Old {
        final String label;
        int hits;
        int pad;            // pad du DrumSet dont il vient déjà (0 : aucun)
        String sample;      // l'un de ses sons, pour l'écouter
        final Set<String> songs = new LinkedHashSet<>();

        Old(String label) { this.label = label; }
    }

    static String key(Kit k, int r) { return label(k, r).toLowerCase(Locale.ROOT); }

    static String label(Kit k, int r) { return k.hasSample(r) ? JossWin.sampleLabel(k.samples[r], k.names[r]) : k.names[r].trim(); }

    /** Les instruments joués dans ces morceaux, du plus répandu au plus rare. */
    static Map<String, Old> instruments(Map<String, Song> songs) {
        Map<String, Old> m = new LinkedHashMap<>();
        for (Map.Entry<String, Song> e : songs.entrySet()) {
            Kit k = e.getValue().kit;
            int[] h = PrepHarmony.hits(e.getValue());
            for (int r = 0; r < Kit.SIZE; r++) {
                if (h[r] == 0) continue;
                final int row = r;
                Old o = m.computeIfAbsent(key(k, r), x -> new Old(label(k, row)));
                o.hits += h[r];
                o.songs.add(e.getKey());
                if (o.sample == null && k.hasSample(r)) o.sample = k.samples[r];
                if (o.pad == 0) o.pad = padOf(k.samples[r]);
            }
        }
        List<Map.Entry<String, Old>> l = new ArrayList<>(m.entrySet());
        l.sort((a, b) -> a.getValue().songs.size() != b.getValue().songs.size()
                ? b.getValue().songs.size() - a.getValue().songs.size() : b.getValue().hits - a.getValue().hits);
        Map<String, Old> out = new LinkedHashMap<>();
        for (Map.Entry<String, Old> e : l) out.put(e.getKey(), e.getValue());
        return out;
    }

    /** Pad proposé pour un instrument (0 : garder son son actuel). */
    int guess(Old o) {
        for (Pad p : pads.values()) if (p.label.equalsIgnoreCase(o.label)) return p.n;
        if (pads.containsKey(o.pad)) return o.pad; // il vient d'un DrumSet : même pad dans le nouveau
        String fam = AlsImport.family(english(o.label));
        if (fam == null) return 0;
        Set<String> words = words(english(o.label));
        int best = 0, bestScore = 0;
        for (Pad p : pads.values()) {
            String f = AlsImport.family(english(p.label));
            boolean toms = f != null && fam.startsWith("tom") && f.startsWith("tom");
            if (!fam.equals(f) && !toms) continue;
            int score = fam.equals(f) ? 20 : 10;
            for (String w : words(english(p.label))) if (words.contains(w)) score += 2;
            if (score > bestScore) { bestScore = score; best = p.n; }
        }
        return best;
    }

    /** Noms français des instruments, dans les mots reconnus par AlsImport.family. */
    static String english(String s) {
        String n = " " + java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ") + " ";
        String[] w = {"grosse caisse", "kick", "caisse claire", "snare", "charleston", "hihat", "charley", "hihat", "charly", "hihat",
                "ouverte", "open", "ouvert", "open", "fermee", "closed", "ferme", "closed", "cloche", "cowbell", "tambourin", "tambourine",
                "cymbale", "cymbal", "grave", "low", "aigue", "high", "aigu", "high", "medium", "mid", "main", "hand"};
        for (int i = 0; i < w.length; i += 2) n = n.replace(" " + w[i] + " ", " " + w[i + 1] + " ");
        return n.trim();
    }

    private static Set<String> words(String s) {
        Set<String> out = new LinkedHashSet<>();
        for (String w : s.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (w.equals("high")) w = "hi";
            if (w.equals("low")) w = "lo";
            if (!w.isEmpty()) out.add(w);
        }
        return out;
    }

    // ------------------------------------------------------------------ application

    /** Ligne de chaque instrument gardé, la même dans tous les morceaux. */
    static final class Plan {
        /** Par morceau : ancienne ligne → nouvelle (-1 : ligne non jouée). */
        final Map<String, int[]> moves = new LinkedHashMap<>();
    }

    /** to : instrument → pad (absent ou 0 : il garde son son, sur une ligne hors du DrumSet). */
    Plan plan(Map<String, Song> songs, Map<String, Integer> to) throws Exception {
        List<Integer> free = new ArrayList<>();
        for (int r = 16; r < Kit.SIZE; r++) if (!pads.containsKey(r + 1)) free.add(r);
        for (int r = 0; r < 16; r++) if (!pads.containsKey(r + 1)) free.add(r);
        Map<String, Integer> kept = new LinkedHashMap<>();
        Plan pl = new Plan();
        for (Map.Entry<String, Song> e : songs.entrySet()) {
            Kit k = e.getValue().kit;
            int[] h = PrepHarmony.hits(e.getValue()), mv = new int[Kit.SIZE];
            Arrays.fill(mv, -1);
            Map<String, Integer> seen = new LinkedHashMap<>();
            for (int r = 0; r < Kit.SIZE; r++) {
                if (h[r] == 0) continue;
                String key = key(k, r);
                int pad = to.getOrDefault(key, 0);
                if (pads.containsKey(pad)) { mv[r] = pad - 1; continue; }
                String id = key + "#" + seen.merge(key, 1, Integer::sum); // deux lignes du même nom restent deux lignes
                Integer row = kept.get(id);
                if (row == null) {
                    if (kept.size() >= free.size()) throw new Exception("il n'y a pas assez de lignes pour garder autant "
                            + "d'anciens instruments : " + free.size() + " au plus avec ce DrumSet. Donne un pad à quelques-uns.");
                    kept.put(id, row = free.get(kept.size()));
                }
                mv[r] = row;
            }
            pl.moves.put(e.getKey(), mv);
        }
        return pl;
    }

    /** Met le DrumSet dans un morceau (après install). Coups, vélocités, arrangement… ne changent pas. */
    void apply(Song s, int[] mv) {
        Kit k = s.kit.copy();
        Kit base = DrumMaps.machine(k.name).toKit();
        for (int r = 0; r < Kit.SIZE; r++) {
            Pad p = pads.get(r + 1);
            k.names[r] = p != null ? p.label : base.names[r];
            int g = p != null ? AlsImport.guessRow(english(p.label), -1, base) : r;
            k.notes[r] = g >= 0 ? base.notes[g] : -1;
            k.samples[r] = p != null ? p.sound : null;
            k.sampleMidi[r] = false;
        }
        boolean[] same = new boolean[Kit.SIZE]; // déjà ce son sur ce pad : son niveau est gardé
        for (int r = 0; r < Kit.SIZE; r++) {
            int t = mv[r];
            if (t < 0) continue;
            if (pads.containsKey(t + 1)) { same[r] = k.samples[t].equals(s.kit.samples[r]); continue; }
            k.names[t] = s.kit.names[r];
            k.notes[t] = s.kit.notes[r];
            k.samples[t] = s.kit.samples[r];
            k.sampleMidi[t] = s.kit.sampleMidi[r];
            same[r] = true;
        }
        for (com.drumseq.app.Pattern p : s.sequences) {
            int n = com.drumseq.app.Pattern.MAX_STEPS;
            int[][] cells = new int[Kit.SIZE][n];
            int[] levels = new int[Kit.SIZE];
            for (int r = 0; r < Kit.SIZE; r++) {
                if (mv[r] < 0) continue;
                for (int st = 0; st < n; st++) cells[mv[r]][st] = Math.max(cells[mv[r]][st], p.cells[r][st]);
                if (same[r]) levels[mv[r]] = p.levels[r];
            }
            for (int r = 0; r < Kit.SIZE; r++) {
                System.arraycopy(cells[r], 0, p.cells[r], 0, n);
                p.levels[r] = levels[r];
            }
            if (p.kit != null) p.kit = k.copy();
        }
        s.kit = k;
    }

    /** Kit de référence de la setlist (« Une ligne = un son », import d'un morceau) après l'application. */
    PrepHarmony.SetKit setKit(Collection<Song> songs, java.util.function.Function<String, String> hash) {
        PrepHarmony.SetKit sk = new PrepHarmony.SetKit();
        boolean first = true;
        for (Song s : songs) {
            if (first) { sk.kit = s.kit.copy(); first = false; }
            int[] h = PrepHarmony.hits(s);
            for (int r = 0; r < Kit.SIZE; r++) {
                if (sk.id[r] != null || (h[r] == 0 && !pads.containsKey(r + 1))) continue;
                PrepImport.copyRow(s.kit, r, sk.kit, r);
                sk.id[r] = PrepHarmony.identity(s.kit, r, hash);
            }
        }
        return sk;
    }
}
