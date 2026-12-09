package com.drumseq.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Envoi du dossier préparé vers le téléphone / la tablette, par câble USB (outil adb d'Android).
 * Il faut le « débogage USB » activé sur l'appareil. Rien n'est effacé sur l'appareil, et un morceau déjà
 * présent n'est remplacé que si on le demande (il a pu être retouché dans JossLink).
 */
final class PrepSend {
    /** Dossier JossLink proposé par défaut sur l'appareil. */
    static final String DEFAULT_ROOT = "/sdcard/Documents/JossLink";

    static final class Device {
        String serial, state, label;

        @Override public String toString() { return label; }
    }

    private PrepSend() { }

    /** L'outil adb : Android Studio, Homebrew, winget, paquets Linux, ou le PATH. null s'il est introuvable. */
    static String findAdb() {
        String home = System.getProperty("user.home");
        java.util.List<String> cands = new ArrayList<>();
        for (String env : new String[]{"ANDROID_HOME", "ANDROID_SDK_ROOT"}) {
            String v = System.getenv(env);
            if (v != null) cands.add(v + "/platform-tools/adb" + (Os.WIN ? ".exe" : ""));
        }
        if (Os.WIN) {
            String la = System.getenv("LOCALAPPDATA");
            if (la != null) {
                cands.add(la + "\\Android\\Sdk\\platform-tools\\adb.exe");
                cands.add(la + "\\Microsoft\\WinGet\\Links\\adb.exe");
            }
            cands.add(home + "\\scoop\\shims\\adb.exe");
            cands.add("C:\\ProgramData\\chocolatey\\bin\\adb.exe");
        } else {
            cands.add(home + "/Library/Android/sdk/platform-tools/adb");
            cands.add(home + "/Android/Sdk/platform-tools/adb");
            cands.add("/opt/homebrew/bin/adb");
            cands.add("/usr/local/bin/adb");
            cands.add("/usr/bin/adb");
        }
        for (String c : cands) if (new File(c).isFile() && new File(c).canExecute()) return c;
        String w = Os.which("adb");
        if (w != null) return w;
        if (Os.WIN && System.getenv("LOCALAPPDATA") != null) { // winget : le dossier du paquet
            File pk = new File(System.getenv("LOCALAPPDATA"), "Microsoft/WinGet/Packages");
            File[] ds = pk.listFiles((d, n) -> n.startsWith("Google.PlatformTools"));
            if (ds != null) for (File d : ds) {
                File f = new File(d, "platform-tools/adb.exe");
                if (f.isFile()) return f.getAbsolutePath();
            }
        }
        return null;
    }

    /** Appareils branchés (y compris ceux qui n'ont pas encore autorisé ce Mac : state = unauthorized). */
    static List<Device> devices(String adb) throws Exception {
        List<Device> out = new ArrayList<>();
        for (String line : run(adb, 20, "devices", "-l").split("\n")) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("List of") || line.startsWith("*")) continue;
            String[] p = line.split("\\s+");
            if (p.length < 2) continue;
            Device d = new Device();
            d.serial = p[0];
            d.state = p[1];
            String model = null;
            for (String s : p) if (s.startsWith("model:")) model = s.substring(6).replace('_', ' ');
            d.label = (model != null ? model : d.serial) + (d.state.equals("device") ? "" : " (" + d.state + ")");
            out.add(d);
        }
        return out;
    }

    /**
     * Dossier JossLink de l'appareil : Documents/JossLink s'il existe, sinon un dossier qui contient
     * déjà Morceaux et Setlists (dossier choisi ailleurs dans JossLink). null si aucun n'est trouvé.
     */
    static String findRoot(String adb, String serial) throws Exception {
        if (isJossLinkDir(adb, serial, DEFAULT_ROOT)) return DEFAULT_ROOT;
        String found = shell(adb, serial, 60, "find /sdcard -maxdepth 4 -type d -name Setlists 2>/dev/null");
        for (String line : found.split("\n")) {
            line = line.trim();
            if (!line.endsWith("/Setlists")) continue;
            String parent = line.substring(0, line.length() - "/Setlists".length());
            if (parent.contains("/Android/")) continue;
            if (isJossLinkDir(adb, serial, parent)) return parent;
        }
        return null;
    }

    private static boolean isJossLinkDir(String adb, String serial, String dir) throws Exception {
        String r = shell(adb, serial, 20, "[ -d " + q(dir + "/Morceaux") + " ] && echo yes");
        return r.trim().equals("yes");
    }

    /** Ce qu'il y a à envoyer, comparé à ce qui est déjà sur l'appareil. */
    static final class Plan {
        String root;
        File out;
        /** Morceaux (« dossier/nom ») absents de l'appareil, et ceux qui y sont déjà. */
        final List<String> newSongs = new ArrayList<>(), existingSongs = new ArrayList<>();
        final java.util.Map<String, File> songFiles = new java.util.LinkedHashMap<>();
        /** Fichiers présents sur l'appareil (chemins complets). */
        final java.util.Set<String> remote = new java.util.HashSet<>();
    }

    /** Bilan d'un envoi. */
    static final class Result {
        int added, replaced, sounds;
        final List<String> setlistNotes = new ArrayList<>();
    }

    /** Liste ce qui est déjà sur l'appareil (morceaux, sons, setlists) pour ne rien écraser sans le dire. */
    static Plan plan(String adb, String serial, String root, File out) throws Exception {
        Plan p = new Plan();
        p.root = root;
        p.out = out;
        List<String> dirs = new ArrayList<>();
        File[] folders = new File(out, "Morceaux").listFiles(File::isDirectory);
        if (folders != null) {
            Arrays.sort(folders);
            for (File d : folders) {
                dirs.add(root + "/Morceaux/" + d.getName());
                for (File f : files(d, ".json")) {
                    String n = f.getName();
                    p.songFiles.put(d.getName() + "/" + n.substring(0, n.length() - 5), f);
                }
            }
        }
        dirs.add(root + "/Sons");
        dirs.add(root + "/Setlists");
        if (p.songFiles.isEmpty() && files(new File(out, "Sons"), null).isEmpty()
                && files(new File(out, "Setlists"), ".json").isEmpty())
            throw new Exception("le dossier « " + out.getName() + " » est vide.");
        StringBuilder cmd = new StringBuilder();
        for (String d : dirs) cmd.append("echo ").append(q("##" + d)).append("; ls -1 ").append(q(d)).append(" 2>/dev/null; ");
        String cur = null;
        for (String line : shell(adb, serial, 60, cmd.toString()).split("\n")) {
            line = line.replace("\r", "");
            if (line.startsWith("##")) cur = line.substring(2);
            else if (cur != null && !line.trim().isEmpty()) p.remote.add(cur + "/" + line);
        }
        for (String rel : p.songFiles.keySet())
            (p.remote.contains(root + "/Morceaux/" + rel + ".json") ? p.existingSongs : p.newSongs).add(rel);
        return p;
    }

    /**
     * Envoie les nouveaux morceaux et ceux de « replace » (déjà sur l'appareil, à remplacer), les sons qui manquent
     * ou qui vont avec un morceau envoyé, et met à jour les setlists : une setlist déjà sur l'appareil n'est pas
     * remplacée, on y ajoute seulement les nouveaux morceaux (à leur place dans l'ordre d'Ableton).
     */
    static Result send(String adb, String serial, Plan p, java.util.Set<String> replace, Consumer<String> progress)
            throws Exception {
        return send(adb, serial, p, replace, null, progress);
    }

    /**
     * only != null : n'envoie que ces morceaux (« dossier/nom »), remplacés s'ils sont déjà sur l'appareil,
     * avec leurs sons, et les ajoute à la setlist de l'appareil s'ils n'y sont pas. Rien d'autre ne part.
     */
    static Result send(String adb, String serial, Plan p, java.util.Set<String> replace, java.util.Set<String> only,
                       Consumer<String> progress) throws Exception {
        Result res = new Result();
        if (only != null) replace = only;
        String root = p.root;
        List<String[]> jobs = new ArrayList<>(); // {fichier local, chemin distant}
        List<String> sentText = new ArrayList<>();
        for (java.util.Map.Entry<String, File> e : p.songFiles.entrySet()) {
            String rel = e.getKey();
            boolean isNew = p.newSongs.contains(rel);
            if (only != null && !only.contains(rel)) continue;
            if (!isNew && !replace.contains(rel)) continue;
            if (isNew) res.added++;
            else res.replaced++;
            jobs.add(new String[]{e.getValue().getAbsolutePath(), root + "/Morceaux/" + rel + ".json"});
            sentText.add(new String(java.nio.file.Files.readAllBytes(e.getValue().toPath()), StandardCharsets.UTF_8));
        }
        for (File f : files(new File(p.out, "Sons"), null)) {
            String dst = root + "/Sons/" + f.getName();
            boolean used = false;
            String esc = f.getName().replace("\\", "\\\\").replace("\"", "\\\"");
            for (String t : sentText) if (t.contains(esc)) { used = true; break; }
            if (used || (only == null && !p.remote.contains(dst))) {
                jobs.add(new String[]{f.getAbsolutePath(), dst});
                res.sounds++;
            }
        }
        File tmp = java.nio.file.Files.createTempDirectory("ablejoss").toFile();
        try {
            for (File f : files(new File(p.out, "Setlists"), ".json")) {
                String dst = root + "/Setlists/" + f.getName();
                Setlist local = parseSetlist(read(f));
                if (only != null) { // la setlist ne garde que les morceaux qui seront sur l'appareil
                    List<String> keep = new ArrayList<>();
                    for (String s : local.songs)
                        if (only.contains(s) || p.remote.contains(root + "/Morceaux/" + s + ".json")) keep.add(s);
                    local.songs.clear();
                    local.songs.addAll(keep);
                }
                if (!p.remote.contains(dst)) {
                    if (only != null) {
                        File mine = new File(tmp, f.getName());
                        java.nio.file.Files.write(mine.toPath(), local.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
                        jobs.add(new String[]{mine.getAbsolutePath(), dst});
                    } else
                    jobs.add(new String[]{f.getAbsolutePath(), dst});
                    res.setlistNotes.add("setlist « " + local.name + " » créée");
                    continue;
                }
                File got = new File(tmp, "remote-" + f.getName());
                run(adb, 60, "-s", serial, "pull", dst, got.getAbsolutePath());
                Setlist dev = parseSetlist(read(got));
                List<String> added = mergeNew(dev.songs, local.songs,
                        only != null ? new ArrayList<>(only) : p.newSongs);
                if (added.isEmpty()) {
                    res.setlistNotes.add("setlist « " + dev.name + " » laissée telle quelle");
                    continue;
                }
                File merged = new File(tmp, f.getName());
                java.nio.file.Files.write(merged.toPath(), dev.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
                jobs.add(new String[]{merged.getAbsolutePath(), dst});
                StringBuilder b = new StringBuilder();
                for (String a : added) b.append(b.length() == 0 ? "" : ", ").append(Setlist.title(a));
                res.setlistNotes.add("setlist « " + dev.name + " » : ajouté " + b);
            }
            List<String> dirs = new ArrayList<>();
            for (String[] j : jobs) {
                String d = j[1].substring(0, j[1].lastIndexOf('/'));
                if (!dirs.contains(d)) dirs.add(d);
            }
            if (!dirs.isEmpty()) {
                StringBuilder mk = new StringBuilder("mkdir -p");
                for (String d : dirs) mk.append(' ').append(q(d));
                shell(adb, serial, 30, mk.toString());
            }
            int n = 0;
            for (String[] j : jobs) {
                n++;
                progress.accept(n + "/" + jobs.size() + " · " + new File(j[0]).getName());
                run(adb, 600, "-s", serial, "push", j[0], j[1]);
            }
        } finally {
            File[] fs = tmp.listFiles();
            if (fs != null) for (File f : fs) f.delete();
            tmp.delete();
        }
        return res;
    }

    /**
     * Ajoute à « dev » (la setlist de l'appareil, gardée telle quelle) les morceaux de « local » qui sont nouveaux,
     * juste après le morceau qui les précède dans « local » (à la fin s'il n'y est pas). Renvoie ceux ajoutés.
     */
    static List<String> mergeNew(List<String> dev, List<String> local, List<String> newSongs) {
        List<String> added = new ArrayList<>();
        for (int i = 0; i < local.size(); i++) {
            String s = local.get(i);
            if (!newSongs.contains(s) || dev.contains(s)) continue;
            int at = dev.size();
            for (int k = i - 1; k >= 0; k--) {
                int j = dev.indexOf(local.get(k));
                if (j >= 0) { at = j + 1; break; }
            }
            if (at == dev.size() && i == 0 && !dev.isEmpty()) at = 0;
            dev.add(at, s);
            added.add(s);
        }
        return added;
    }

    /** Lecture d'une setlist JossLink (name, chain, songs) : la petite bibliothèque JSON du Mac ne sait qu'écrire. */
    static Setlist parseSetlist(String t) throws Exception {
        Setlist sl = new Setlist();
        int[] pos = {0};
        while (true) {
            String key = nextString(t, pos);
            if (key == null) break;
            int i = pos[0];
            while (i < t.length() && (t.charAt(i) == ':' || Character.isWhitespace(t.charAt(i)))) i++;
            pos[0] = i;
            if (key.equals("name")) sl.name = nextString(t, pos);
            else if (key.equals("chain")) sl.chain = t.startsWith("true", i);
            else if (key.equals("songs") && i < t.length() && t.charAt(i) == '[') {
                int j = i + 1;
                while (true) {
                    while (j < t.length() && (t.charAt(j) == ',' || Character.isWhitespace(t.charAt(j)))) j++;
                    if (j >= t.length() || t.charAt(j) != '"') break;
                    pos[0] = j;
                    sl.songs.add(nextString(t, pos));
                    j = pos[0];
                }
                pos[0] = j;
            }
        }
        return sl;
    }

    /** La prochaine chaîne JSON à partir de pos[0] (échappements gérés), ou null. */
    private static String nextString(String t, int[] pos) {
        int i = t.indexOf('"', pos[0]);
        if (i < 0) return null;
        StringBuilder b = new StringBuilder();
        for (i++; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '"') { pos[0] = i + 1; return b.toString(); }
            if (c == '\\' && i + 1 < t.length()) {
                char e = t.charAt(++i);
                switch (e) {
                    case 'n': b.append('\n'); break;
                    case 't': b.append('\t'); break;
                    case 'r': b.append('\r'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'u': b.append((char) Integer.parseInt(t.substring(i + 1, i + 5), 16)); i += 4; break;
                    default: b.append(e);
                }
            } else b.append(c);
        }
        return null;
    }

    private static String read(File f) throws Exception {
        return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static List<File> files(File dir, String ext) {
        File[] fs = dir.listFiles(f -> f.isFile() && !f.getName().startsWith(".")
                && (ext == null || f.getName().toLowerCase().endsWith(ext)));
        List<File> out = new ArrayList<>();
        if (fs == null) return out;
        Arrays.sort(fs);
        out.addAll(Arrays.asList(fs));
        return out;
    }

    /** Contenu d'un fichier texte de l'appareil. */
    static String pullText(String adb, String serial, String remote, File tmpDir) throws Exception {
        File f = File.createTempFile("pull", ".json", tmpDir);
        try {
            run(adb, 120, "-s", serial, "pull", remote, f.getAbsolutePath());
            return read(f);
        } finally {
            f.delete();
        }
    }

    /** Copie tout le dossier « remote » de l'appareil dans « dest » (créé) du Mac. */
    static void pullDir(String adb, String serial, String remote, File dest) throws Exception {
        dest.mkdirs();
        run(adb, 3600, "-s", serial, "pull", remote, dest.getAbsolutePath());
    }

    /** Envoie un fichier du Mac vers l'appareil (le dossier doit exister). */
    static void push(String adb, String serial, File local, String remote) throws Exception {
        run(adb, 600, "-s", serial, "push", local.getAbsolutePath(), remote);
    }

    /** Empreintes MD5 des fichiers « names » du dossier « dir » de l'appareil (nom → empreinte). */
    static java.util.Map<String, String> md5s(String adb, String serial, String dir, java.util.Collection<String> names)
            throws Exception {
        java.util.Map<String, String> out = new java.util.HashMap<>();
        List<String> all = new ArrayList<>(names);
        for (int i = 0; i < all.size(); i += 40) {
            StringBuilder cmd = new StringBuilder("cd ").append(q(dir)).append(" && md5sum");
            for (String n : all.subList(i, Math.min(all.size(), i + 40))) cmd.append(' ').append(q(n));
            cmd.append(" 2>/dev/null");
            for (String line : shell(adb, serial, 120, cmd.toString()).split("\n")) {
                line = line.replace("\r", "");
                int sp = line.indexOf("  ");
                if (sp == 32) out.put(line.substring(sp + 2), line.substring(0, 32));
            }
        }
        return out;
    }

    /** Noms des fichiers du dossier « dir » de l'appareil qui finissent par « suffix » (sans le suffixe), triés. */
    static List<String> listNames(String adb, String serial, String dir, String suffix) throws Exception {
        List<String> out = new ArrayList<>();
        for (String line : shell(adb, serial, 60, "ls -1 " + q(dir) + " 2>/dev/null").split("\n")) {
            line = line.replace("\r", "").trim();
            if (line.endsWith(suffix) && line.length() > suffix.length())
                out.add(line.substring(0, line.length() - suffix.length()));
        }
        java.util.Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /** Date de modification (secondes) des fichiers « names » du dossier « dir » de l'appareil. */
    static java.util.Map<String, Long> mtimes(String adb, String serial, String dir, java.util.Collection<String> names)
            throws Exception {
        java.util.Map<String, Long> out = new java.util.HashMap<>();
        List<String> all = new ArrayList<>(names);
        for (int i = 0; i < all.size(); i += 40) {
            StringBuilder cmd = new StringBuilder("cd ").append(q(dir)).append(" && stat -c '%Y|%n'");
            for (String n : all.subList(i, Math.min(all.size(), i + 40))) cmd.append(' ').append(q(n));
            cmd.append(" 2>/dev/null");
            for (String line : shell(adb, serial, 120, cmd.toString()).split("\n")) {
                line = line.replace("\r", "");
                int k = line.indexOf('|');
                if (k <= 0) continue;
                try {
                    out.put(line.substring(k + 1), Long.parseLong(line.substring(0, k)));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return out;
    }

    /** Crée un dossier sur l'appareil (et ses parents). */
    static void mkdirs(String adb, String serial, String dir) throws Exception {
        shell(adb, serial, 60, "mkdir -p " + q(dir));
    }

    /** Copie un fichier de l'appareil vers « local » (dossiers créés). */
    static void pull(String adb, String serial, String remote, File local) throws Exception {
        local.getParentFile().mkdirs();
        run(adb, 600, "-s", serial, "pull", remote, local.getAbsolutePath());
    }

    /** Chemin entre apostrophes pour le shell de l'appareil. */
    private static String q(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    private static String shell(String adb, String serial, int timeoutSec, String cmd) throws Exception {
        return run(adb, timeoutSec, "-s", serial, "shell", cmd);
    }

    private static String run(String adb, int timeoutSec, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add(adb);
        cmd.addAll(Arrays.asList(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream in = p.getInputStream()) {
                byte[] b = new byte[8192];
                int k;
                while ((k = in.read(b)) > 0) bo.write(b, 0, k);
            } catch (Exception ignored) { }
        });
        reader.start();
        if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new Exception("l'appareil ne répond pas (câble débranché ?)");
        }
        reader.join(2000);
        String o = new String(bo.toByteArray(), StandardCharsets.UTF_8);
        if (p.exitValue() != 0 && args.length > 0 && !args[0].equals("devices")) {
            String msg = o.trim();
            boolean shellCmd = Arrays.asList(args).contains("shell");
            if (!shellCmd || msg.contains("error:")) throw new Exception(msg.isEmpty() ? "échec de adb" : msg);
        }
        return o;
    }
}
