package com.drumseq.app;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Noms des sons du dossier « Sons ». Un son garde le nom qu'il a dans Ableton (« Clap Feel.flac »), sans le nom du
 * morceau, et sert à tous les morceaux qui le jouent. Un nom = un seul son : un son différent qui porte le même nom
 * devient « Clap Feel 2 », il ne remplace jamais l'autre (ni sur l'ordinateur, ni sur l'appareil).
 */
final class Sounds {
    private Sounds() { }

    /** Les empreintes (md5) des fichiers de ce nom sur l'appareil ; ceux qui n'y sont pas sont absents. */
    interface Remote { Map<String, String> md5s(Collection<String> names) throws Exception; }

    private static String stem(String file) {
        int d = file.lastIndexOf('.');
        return d > 0 ? file.substring(0, d) : file;
    }

    private static String ext(String file) {
        int d = file.lastIndexOf('.');
        return d > 0 ? file.substring(d) : "";
    }

    /**
     * Range le fichier « made » dans « dir » sous « base » (ou « base 2 »…) et renvoie son nom. Le même son déjà là
     * est repris. taken : empreinte d'un nom déjà pris ailleurs (appareil, dossier de la setlist), sinon null.
     */
    static String place(File made, String base, String ext, File dir, Function<String, String> taken) throws Exception {
        String h = PrepHarmony.md5(made);
        if (h == null) throw new Exception("son illisible");
        if (base.trim().isEmpty()) base = "Sample";
        for (int k = 1; ; k++) {
            String name = base + (k > 1 ? " " + k : "") + ext, other = taken.apply(name);
            File f = new File(dir, name);
            if (f.isFile()) {
                if (sameAudio(f, made) && (other == null || other.equals(PrepHarmony.md5(f)))) return name;
                continue;
            }
            if (other != null && !other.equals(h)) continue;
            PrepDevice.copy(made, f);
            return name;
        }
    }

    /**
     * Le même son : le même fichier, ou deux FLAC du même contenu. L'outil du Mac n'écrit pas deux fois le même FLAC
     * pour un même son ; l'empreinte du son lui-même est dans l'en-tête du fichier.
     */
    static boolean sameAudio(File a, File b) {
        String x = flacAudio(a);
        if (x != null && x.equals(flacAudio(b))) return true;
        String h = PrepHarmony.md5(a);
        return h != null && h.equals(PrepHarmony.md5(b));
    }

    /** Format, durée et empreinte du son, lus dans l'en-tête d'un FLAC ; null : pas un FLAC, ou empreinte absente. */
    private static String flacAudio(File f) {
        byte[] h = new byte[42];
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f))) {
            in.readFully(h);
        } catch (java.io.IOException e) {
            return null;
        }
        if (h[0] != 'f' || h[1] != 'L' || h[2] != 'a' || h[3] != 'C' || (h[4] & 127) != 0) return null;
        StringBuilder b = new StringBuilder();
        int sum = 0;
        for (int i = 18; i < 42; i++) {
            b.append(String.format("%02x", h[i]));
            if (i >= 26) sum |= h[i];
        }
        return sum == 0 ? null : b.toString();
    }

    /** Les sons de « made » que le dossier « sons » a déjà, même sous un autre nom : le morceau prend le fichier du dossier. */
    static void reuse(Song s, File made, File sons) throws Exception {
        File[] have = sons.listFiles((d, n) -> !n.startsWith(".") && n.endsWith(PrepExport.AUDIO_EXT));
        if (have == null) return;
        java.util.Arrays.sort(have, (a, b) -> {   // « Kick » plutôt que « Kick 2 »
            int c = Integer.compare(a.getName().length(), b.getName().length());
            return c != 0 ? c : a.getName().compareTo(b.getName());
        });
        Map<String, File> known = new HashMap<>();
        for (File f : have) {
            String a = flacAudio(f);
            if (a != null) known.putIfAbsent(a, f);
        }
        Map<String, String> names = new HashMap<>();
        for (String n : PrepDevice.soundsOf(s)) {
            File m = new File(made, n), same = new File(sons, n);
            String a = m.isFile() ? flacAudio(m) : null;
            File k = a == null ? null : a.equals(flacAudio(same)) ? same : known.get(a);
            if (k == null) continue;
            if (!k.getName().equals(n)) {
                if (new File(made, k.getName()).isFile()) continue;   // ce nom sert déjà à un autre son du morceau
                Files.delete(m.toPath());
                names.put(n, k.getName());
            }
            PrepDevice.copy(k, new File(made, k.getName()));
        }
        rename(s, names);
    }

    /** Change les noms de fichiers dans le morceau (kit, kits des séquences, piste audio). */
    static void rename(Song s, Map<String, String> names) {
        if (names.isEmpty()) return;
        rename(s.kit, names);
        for (Pattern p : s.sequences) if (p.kit != s.kit) rename(p.kit, names);
        for (Song.AudioClip c : s.clips) c.file = names.getOrDefault(c.file, c.file);
    }

    private static void rename(Kit k, Map<String, String> names) {
        if (k == null) return;
        for (int r = 0; r < Kit.SIZE; r++) if (k.hasSample(r)) k.samples[r] = names.getOrDefault(k.samples[r], k.samples[r]);
    }

    /**
     * Sons nommés à l'ancienne (« 03_Utopie - Kick », repris des autres morceaux de la setlist) : ce morceau utilise
     * « Kick ». L'ancien fichier reste, d'autres morceaux s'en servent. from : dossiers où les chercher.
     */
    static void clean(Song s, java.util.Set<String> titles, File dir, Function<String, String> taken, File... from)
            throws Exception {
        Map<String, String> names = new HashMap<>();
        for (String n : PrepDevice.soundsOf(s)) {
            String label = JossWin.sampleLabel(n, null, titles);
            if (label.equals(stem(n))) continue;
            for (File d : from) {
                File f = d == null ? null : new File(d, n);
                if (f == null || !f.isFile()) continue;
                names.put(n, place(f, label, ext(n), dir, taken));
                break;
            }
        }
        rename(s, names);
    }

    /**
     * Avant d'envoyer un morceau : un de ses sons porte le même nom qu'un son différent de l'appareil ? Il prend un
     * nom libre, dans « sons » et dans le morceau. Vrai si le morceau a changé (à enregistrer avant l'envoi).
     */
    static boolean beforePush(Song s, File sons, Remote remote) throws Exception {
        Map<String, String> dev = remote.md5s(PrepDevice.soundsOf(s)), names = new HashMap<>();
        for (String n : PrepDevice.soundsOf(s)) {
            File f = new File(sons, n);
            String d = dev.get(n);
            if (!f.isFile() || d == null || d.equals(PrepHarmony.md5(f))) continue;
            List<String> tries = new ArrayList<>();
            for (int k = 1; k <= 60; k++) tries.add(stem(n) + (k > 1 ? " " + k : "") + ext(n));
            names.put(n, place(f, stem(n), ext(n), sons, remote.md5s(tries)::get));
        }
        rename(s, names);
        return !names.isEmpty();
    }

    /**
     * Avant de recevoir le son « name » (empreinte md5) dans le dossier root : si un autre son y porte ce nom et sert
     * à d'autres morceaux que « rel », il prend un nom libre et ces morceaux le suivent. Renvoie ces morceaux, avec
     * leur empreinte d'avant ; ils sont copiés dans « backup » avant d'être changés.
     */
    static Map<String, String> makeRoom(File root, String name, String md5, String rel, File backup) throws Exception {
        Map<String, String> changed = new LinkedHashMap<>();
        File sons = new File(root, "Sons"), old = new File(sons, name);
        if (!old.isFile() || md5.equals(PrepHarmony.md5(old))) return changed;
        Map<String, Song> users = new LinkedHashMap<>();
        File songs = new File(root, "Morceaux");
        List<String> rels = new ArrayList<>();
        list(songs, "", rels);
        for (String r : rels) {
            if (r.equals(rel)) continue;
            try {
                Song s = Song.fromJson(new org.json.JSONObject(JossFolder.read(new File(songs, r + ".json"))));
                if (PrepDevice.soundsOf(s).contains(name)) users.put(r, s);
            } catch (org.json.JSONException e) { // pas un morceau : laissé tel quel
            }
        }
        if (users.isEmpty()) return changed;
        String to = place(old, stem(name), ext(name), sons, n -> n.equals(name) ? md5 : null);
        Map<String, String> names = java.util.Collections.singletonMap(name, to);
        for (Map.Entry<String, Song> e : users.entrySet()) {
            File f = new File(songs, e.getKey() + ".json");
            changed.put(e.getKey(), PrepHarmony.md5(f));
            PrepDevice.copy(f, new File(backup, "Morceaux/" + e.getKey() + ".json"));
            rename(e.getValue(), names);
            JossFolder.write(f, e.getValue().toJson().toString(2));
        }
        File kit = new File(root, "kit-setlist.json"); // kit commun de la setlist : il nomme aussi ses sons
        if (kit.isFile()) {
            String t = JossFolder.read(kit), q = quoted(name);
            if (t.contains(q)) {
                PrepDevice.copy(kit, new File(backup, "kit-setlist.json"));
                Files.write(kit.toPath(), t.replace(q, quoted(to)).getBytes(StandardCharsets.UTF_8));
            }
        }
        return changed;
    }

    private static String quoted(String v) {
        String o = new org.json.JSONArray().put(v).toString();
        return o.substring(o.indexOf('"'), o.lastIndexOf('"') + 1);
    }

    private static void list(File d, String pre, List<String> out) {
        File[] fs = d.listFiles();
        if (fs == null) return;
        java.util.Arrays.sort(fs);
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (f.isDirectory()) list(f, pre + n + "/", out);
            else if (n.endsWith(".json")) out.add(pre + n.substring(0, n.length() - 5));
        }
    }
}
