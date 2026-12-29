package com.drumseq.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Le dossier JossLink sur l'ordinateur (Morceaux, Sons, Setlists) : la référence des morceaux.
 * Il retient aussi l'état de la dernière synchronisation avec l'appareil (empreinte de chaque morceau
 * et ordre de chaque setlist), pour savoir ensuite qui a changé quoi.
 */
final class JossFolder {
    static final String STATE = ".ablejoss-sync.json";

    final File dir;
    /** Empreinte de chaque morceau (« dossier/nom ») à la dernière synchronisation. */
    final Map<String, String> base = new LinkedHashMap<>();
    /** Ordre de chaque setlist à la dernière synchronisation. */
    final Map<String, List<String>> baseSetlists = new LinkedHashMap<>();
    /** Morceaux renommés sur l'ordinateur depuis la dernière synchronisation (ancien nom → nouveau). */
    final Map<String, String> renamed = new LinkedHashMap<>();
    /** Appareil de la dernière synchronisation, et sa date. */
    String lastDevice = "";
    long lastSync;
    private final Map<String, String[]> soundHash = new HashMap<>();

    JossFolder(File dir) {
        this.dir = dir;
        loadState();
    }

    File sons() { return new File(dir, "Sons"); }

    File songFile(String rel) { return new File(dir, "Morceaux/" + rel + ".json"); }

    File setlistFile(String name) { return new File(dir, "Setlists/" + name + ".json"); }

    /** Un dossier JossLink : il a « Morceaux » (ou « Setlists »). */
    static boolean looksLike(File d) {
        return d != null && (new File(d, "Morceaux").isDirectory() || new File(d, "Setlists").isDirectory());
    }

    /** Noms des setlists : fichiers de « Setlists », sinon les dossiers de « Morceaux ». */
    List<String> setlistNames() {
        List<String> out = new ArrayList<>();
        File[] fs = new File(dir, "Setlists").listFiles((d, n) -> n.endsWith(".json") && !n.startsWith("."));
        if (fs != null) for (File f : fs) out.add(f.getName().substring(0, f.getName().length() - 5));
        if (out.isEmpty()) {
            File[] ds = new File(dir, "Morceaux").listFiles(File::isDirectory);
            if (ds != null) for (File d : ds) out.add(d.getName());
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /** La setlist : son fichier, sinon les morceaux du dossier du même nom. */
    Setlist setlist(String name) throws Exception {
        File f = setlistFile(name);
        if (f.isFile()) return PrepSend.parseSetlist(read(f));
        Setlist s = new Setlist();
        s.name = name;
        s.chain = false;
        File[] fs = new File(dir, "Morceaux/" + name).listFiles((d, n) -> n.endsWith(".json"));
        if (fs != null) {
            Arrays.sort(fs);
            for (File x : fs) s.songs.add(name + "/" + x.getName().substring(0, x.getName().length() - 5));
        }
        return s;
    }

    /**
     * Renomme un morceau : son fichier, son nom, et sa place dans toutes les setlists du dossier. S'il est déjà sur
     * l'appareil, le renommage est retenu pour que la prochaine synchronisation le renomme aussi là-bas.
     */
    void rename(String from, String to) throws Exception {
        Song s = load(from);
        s.name = Setlist.title(to);
        save(to, s);
        Files.delete(songFile(from).toPath());
        for (String n : setlistNames()) {
            if (!setlistFile(n).isFile()) continue;
            Setlist sl = setlist(n);
            int i = sl.songs.indexOf(from);
            if (i < 0) continue;
            sl.songs.set(i, to);
            saveSetlist(sl);
        }
        String origin = null;
        for (Map.Entry<String, String> e : renamed.entrySet()) if (e.getValue().equals(from)) origin = e.getKey();
        if (origin != null) {
            if (origin.equals(to)) renamed.remove(origin); // revenu à son nom d'origine
            else renamed.put(origin, to);
        } else if (base.containsKey(from)) renamed.put(from, to);
        saveState();
    }

    void saveSetlist(Setlist s) throws Exception {
        write(setlistFile(s.name), s.toJson().toString(2));
    }

    Song load(String rel) throws Exception {
        return Song.fromJson(new JSONObject(read(songFile(rel))));
    }

    void save(String rel, Song s) throws Exception {
        write(songFile(rel), s.toJson().toString(2));
    }

    boolean exists(String rel) { return songFile(rel).isFile(); }

    String md5(String rel) {
        File f = songFile(rel);
        return f.isFile() ? PrepHarmony.md5(f) : null;
    }

    /** Empreinte d'un son de « Sons » (null s'il n'y est pas), gardée tant que le fichier ne change pas. */
    String soundMd5(String name) {
        File f = new File(sons(), name);
        if (!f.isFile()) return null;
        String stamp = f.length() + ":" + f.lastModified();
        String[] c = soundHash.get(name);
        if (c != null && c[0].equals(stamp)) return c[1];
        String h = PrepHarmony.md5(f);
        soundHash.put(name, new String[]{stamp, h});
        return h;
    }

    // ------------------------------------------------------------------ état de la synchronisation

    private void loadState() {
        File f = new File(dir, STATE);
        if (!f.isFile()) return;
        try {
            JSONObject o = new JSONObject(read(f));
            lastDevice = o.optString("device", "");
            lastSync = o.optLong("time", 0);
            JSONArray a = o.optJSONArray("songs");
            if (a != null) for (int i = 0; i < a.length(); i++) {
                JSONObject s = a.optJSONObject(i);
                if (s != null) base.put(s.optString("rel"), s.optString("md5"));
            }
            JSONArray rn = o.optJSONArray("renamed");
            if (rn != null) for (int i = 0; i < rn.length(); i++) {
                JSONObject s = rn.optJSONObject(i);
                if (s != null) renamed.put(s.optString("from"), s.optString("to"));
            }
            JSONArray l = o.optJSONArray("setlists");
            if (l != null) for (int i = 0; i < l.length(); i++) {
                JSONObject s = l.optJSONObject(i);
                if (s == null) continue;
                List<String> songs = new ArrayList<>();
                JSONArray x = s.optJSONArray("songs");
                if (x != null) for (int k = 0; k < x.length(); k++) songs.add(x.optString(k));
                baseSetlists.put(s.optString("name"), songs);
            }
        } catch (Exception ignored) { // état illisible : comme une première synchronisation
            base.clear();
            baseSetlists.clear();
            renamed.clear();
        }
    }

    void saveState() throws Exception {
        JSONObject o = new JSONObject();
        o.put("device", lastDevice);
        o.put("time", lastSync);
        JSONArray a = new JSONArray();
        for (Map.Entry<String, String> e : base.entrySet()) {
            JSONObject s = new JSONObject();
            s.put("rel", e.getKey());
            s.put("md5", e.getValue());
            a.put(s);
        }
        o.put("songs", a);
        JSONArray l = new JSONArray();
        for (Map.Entry<String, List<String>> e : baseSetlists.entrySet()) {
            JSONObject s = new JSONObject();
            s.put("name", e.getKey());
            JSONArray x = new JSONArray();
            for (String r : e.getValue()) x.put(r);
            s.put("songs", x);
            l.put(s);
        }
        o.put("setlists", l);
        JSONArray rn = new JSONArray();
        for (Map.Entry<String, String> e : renamed.entrySet()) {
            JSONObject s = new JSONObject();
            s.put("from", e.getKey());
            s.put("to", e.getValue());
            rn.put(s);
        }
        o.put("renamed", rn);
        write(new File(dir, STATE), o.toString(2));
    }

    /** « ● » modifié ici depuis la dernière synchronisation, « + » jamais synchronisé, « » à jour. */
    String mark(String rel) {
        String b = base.get(rel);
        if (b == null) return "+";
        String m = md5(rel);
        return b.equals(m) ? "" : "●";
    }

    // ------------------------------------------------------------------ fichiers

    static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    static void write(File f, String text) throws Exception {
        f.getParentFile().mkdirs();
        File tmp = new File(f.getParentFile(), "." + f.getName() + ".tmp");
        Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
        Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }
}
