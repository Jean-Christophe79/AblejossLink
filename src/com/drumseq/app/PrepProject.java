package com.drumseq.app;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Un projet Ableton de la setlist : lecture, vérification de la structure, choix des pistes,
 * puis conversion en morceau JossLink (séquences de la boîte à rythme + piste audio).
 *
 * Structure attendue : une piste MIDI « DRUM » (boîte à rythme) et une piste audio « AUDIO TRACK »
 * (le son joué en parallèle). Avec un arrangement : le morceau suit l'arrangement et la piste audio y est placée.
 * Sans arrangement : les clips de Session deviennent des séquences (sans piste audio).
 */
final class PrepProject {
    final File als;
    final String name;
    AlsProject project;
    String error;

    /** Choix de l'utilisateur (pré-remplis par analyze). */
    AlsProject.Track drum;
    AlsProject.Track audio; // null = pas de piste audio
    int how = AlsImport.EXACT;
    /** Séquences seulement : un clip = une séquence, même s'il y a un arrangement (pas de morceau enchaîné). */
    boolean clipsOnly;
    /**
     * Ce qu'on prend du projet Ableton : l'arrangement (le morceau enchaîné, avec la piste audio) et / ou
     * les clips de Session (des séquences en plus, hors arrangement). Par défaut : l'arrangement s'il y en a un.
     */
    boolean withArrangement = true, withSession;

    boolean hasSession() { return drum != null && !drum.session.isEmpty(); }
    /** L'arrangement est importé. */
    boolean useArrangement() { return arrangementMode() && withArrangement; }
    /** Les clips de Session sont importés (toujours s'il n'y a rien d'autre). */
    boolean useSession() { return hasSession() && (withSession || !useArrangement()); }
    /** Note jouée dans Ableton → instrument JossLink de ce morceau (-1 = ignorée, -2 = pas encore attribuée). */
    final int[] map = new int[128];
    /** Notes dont l'instrument joue le sample du pad d'Ableton, dans ce morceau. */
    final boolean[] useSample = new boolean[128];
    /** Instrument samplé : joué en MIDI par la boîte à rythme si une sortie est branchée (1 = oui, 0 = non, -1 = par défaut). */
    final int[] midi = new int[128];

    PrepProject(File als) {
        this.als = als;
        String n = als.getName();
        name = n.toLowerCase(Locale.ROOT).endsWith(".als") ? n.substring(0, n.length() - 4) : n;
        java.util.Arrays.fill(map, -2);
        java.util.Arrays.fill(midi, -1);
    }

    /** Instrument de chaque note pour la conversion (les notes pas encore attribuées sont ignorées). */
    int[] rowOfNote() {
        int[] m = new int[128];
        for (int i = 0; i < 128; i++) m[i] = map[i] == -2 ? -1 : map[i];
        return m;
    }

    File dir() { return als.getParentFile(); }

    /** Lit le projet et choisit les pistes par défaut. */
    void analyze() {
        try (InputStream in = new FileInputStream(als)) {
            project = AlsProject.read(in);
        } catch (Exception e) {
            error = "Lecture impossible : " + e.getMessage();
            return;
        }
        drum = null;
        // plusieurs batteries : celle qu'on entend, pas une piste coupée dans Ableton
        if (drums().size() > 1) off.addAll(silent(als));
        for (AlsProject.Track t : drums()) if (isDrumName(t.name) && !off.contains(t.index)) { drum = t; break; }
        if (drum == null) for (AlsProject.Track t : drums()) if (!off.contains(t.index)) { drum = t; break; }
        if (drum == null) for (AlsProject.Track t : project.tracks) if (isDrumName(t.name)) { drum = t; break; }
        if (drum == null) for (AlsProject.Track t : project.tracks) if (t.drum) { drum = t; break; }
        if (drum == null && !project.tracks.isEmpty()) drum = project.tracks.get(0);
        audio = null;
        // « AUDIO TRACK » d'abord ; sinon une piste qu'on entend : au nom approchant, ou juste après la batterie
        for (AlsProject.Track t : project.audioTracks)
            if (t.name.toUpperCase(Locale.ROOT).contains("AUDIO TRACK") && (audio == null || enabled(audio.arrangement) == 0)) audio = t;
        if (!audioChoices().isEmpty() && off.isEmpty()) off.addAll(silent(als));
        if (audio == null) for (AlsProject.Track t : project.audioTracks) if (isAudioName(t.name) && !off.contains(t.index)) { audio = t; break; }
        if (audio == null && drum != null) {
            for (AlsProject.Track t : project.audioTracks) if (t.index == drum.index + 1 && !off.contains(t.index)) audio = t;
        }
        if (drum == null) error = "Aucune piste MIDI avec des clips dans ce projet.";
    }

    /** Les pistes audio qui ont quelque chose dans l'arrangement. */
    List<AlsProject.Track> audioChoices() {
        List<AlsProject.Track> l = new ArrayList<>();
        if (project != null) for (AlsProject.Track t : project.audioTracks) if (enabled(t.arrangement) > 0) l.add(t);
        return l;
    }

    /** « « AUDIO TRACK » : 1 son, 2:42 ». */
    String audioLabel(AlsProject.Track t) {
        double beats = 0;
        for (AlsProject.Clip c : t.arrangement) if (!c.disabled && c.end > c.start) beats += c.end - c.start;
        int n = enabled(t.arrangement);
        return "« " + t.name + " » : " + n + (n > 1 ? " sons, " : " son, ") + Song.time(beats * 60 / project.tempoExact)
                + (off.contains(t.index) ? "  (coupée dans Ableton)" : "");
    }

    /** Places des pistes coupées dans Ableton (elles, ou leur groupe) ; lu s'il y a plusieurs batteries ou de l'audio. */
    final java.util.Set<Integer> off = new java.util.HashSet<>();

    /** Les pistes de batterie du projet : un Drum Rack et des clips. */
    List<AlsProject.Track> drums() {
        List<AlsProject.Track> l = new ArrayList<>();
        if (project != null) for (AlsProject.Track t : project.tracks) if (t.drum && t.clipCount() > 0) l.add(t);
        return l;
    }

    /** Pistes dont le bouton d'activation est éteint (AlsProject, commun avec Android, ne le lit pas). */
    private static java.util.Set<Integer> silent(File als) {
        final List<String> ids = new ArrayList<>(), groups = new ArrayList<>();
        final List<Boolean> on = new ArrayList<>();
        try (InputStream in = new java.util.zip.GZIPInputStream(new FileInputStream(als), 65536)) {
            javax.xml.parsers.SAXParserFactory.newInstance().newSAXParser().parse(in, new org.xml.sax.helpers.DefaultHandler() {
                final List<String> path = new ArrayList<>();

                @Override public void startElement(String u, String l, String q, org.xml.sax.Attributes a) {
                    path.add(q);
                    int d = path.size();
                    if (d < 4 || !path.get(1).equals("LiveSet") || !path.get(2).equals("Tracks")) return;
                    int k = ids.size() - 1;
                    if (d == 4) { ids.add(String.valueOf(a.getValue("Id"))); groups.add("-1"); on.add(true); }
                    else if (d == 5 && q.equals("TrackGroupId")) groups.set(k, a.getValue("Value"));
                    else if (d == 8 && q.equals("Manual") && path.get(6).equals("Speaker") && path.get(5).equals("Mixer") && path.get(4).equals("DeviceChain"))
                        on.set(k, !"false".equals(a.getValue("Value")));
                }

                @Override public void endElement(String u, String l, String q) { path.remove(path.size() - 1); }
            });
        } catch (Exception e) {
            return java.util.Collections.emptySet();   // pas grave : la première batterie, comme avant
        }
        java.util.Set<Integer> out = new java.util.HashSet<>();
        for (int i = 0; i < ids.size(); i++)
            for (int t = i, n = 0; t >= 0 && n < 20; t = ids.indexOf(groups.get(t)), n++) if (!on.get(t)) out.add(i);
        return out;
    }

    static boolean isDrumName(String n) {
        String s = n.trim().toUpperCase(Locale.ROOT);
        return s.equals("DRUM") || s.equals("DRUMS") || s.startsWith("DRUM ");
    }

    static boolean isAudioName(String n) {
        String s = n.trim().toUpperCase(Locale.ROOT);
        return s.contains("AUDIO") || s.contains("AUSIO");
    }

    boolean arrangementMode() { return drum != null && enabled(drum.arrangement) > 0; }

    static int enabled(List<AlsProject.Clip> l) {
        int n = 0;
        for (AlsProject.Clip c : l) if (!c.disabled && c.end > c.start) n++;
        return n;
    }

    /** Compte rendu de la structure : ce qui a été trouvé et ce qui sera ignoré. */
    List<String> report() {
        List<String> out = new ArrayList<>();
        if (project == null) {
            out.add("✗ " + (error != null ? error : "Projet non lu."));
            return out;
        }
        out.add(String.format(Locale.FRENCH, "Tempo : %s bpm", fmt(project.tempoExact)));
        if (Math.abs(project.tempoExact - project.tempo) > 0.01) {
            out.add(String.format(Locale.FRENCH, "⚠ Tempo non entier : JossLink jouera à %d bpm (décalage progressif avec l'audio).", project.tempo));
        }
        if (drum == null) {
            out.add("✗ Aucune piste MIDI avec des clips.");
            return out;
        }
        if (!isDrumName(drum.name)) out.add("⚠ Pas de piste nommée « DRUM » : boîte à rythme = « " + drum.name + " ».");
        else out.add("✓ Boîte à rythme : « " + drum.name + " »" + (drum.index == 0 ? "" : " (pas en 1re position)"));
        if (off.contains(drum.index)) out.add("⚠ La piste « " + drum.name + " » est coupée dans Ableton.");
        int arr = enabled(drum.arrangement), ses = drum.session.size();
        if (arr > 0) {
            out.add(String.format(Locale.FRENCH, "✓ Arrangement : %d clips sur la piste de la boîte à rythme.", arr));
            if (!withArrangement) out.add("ℹ Arrangement non importé (Session seulement).");
            if (ses > 0) out.add(useSession()
                    ? String.format(Locale.FRENCH, "✓ Session : %d clip(s) → séquences%s.", ses, useArrangement() ? " en plus, hors arrangement" : "")
                    : String.format(Locale.FRENCH, "ℹ Il y a aussi %d clip(s) en Session : non importés (coche « Session » pour les ajouter).", ses));
            if (audio == null) {
                out.add(project.audioTracks.isEmpty() ? "⚠ Aucune piste audio avec des clips : morceau sans piste audio."
                        : "⚠ Pas de piste audio choisie : morceau sans piste audio.");
            } else {
                int n = enabled(audio.arrangement);
                if (n == 0) out.add("⚠ La piste audio « " + audio.name + " » n'a pas de clip dans l'arrangement.");
                else out.add(String.format(Locale.FRENCH, "✓ Piste audio : « %s » (%d clip%s).", audio.name, n, n > 1 ? "s" : ""));
                if (!isAudioName(audio.name)) out.add("⚠ Pas de piste nommée « AUDIO TRACK » : piste audio = « " + audio.name + " ».");
                for (AlsProject.Clip c : audio.arrangement) {
                    if (c.disabled || c.end <= c.start) continue;
                    if (source(c) == null) out.add("✗ Fichier introuvable pour le clip « " + c.name + " » : " + c.file);
                }
            }
        } else if (ses > 0) {
            out.add(String.format(Locale.FRENCH, "✓ Pas d'arrangement : mode Session, %d clip(s) → séquences.", ses));
            int fa = 0;
            for (AlsProject.Clip c : drum.session) if (c.followOn) fa++;
            out.add(fa > 0 ? String.format(Locale.FRENCH, "✓ Follow actions : %d clip(s) → enchaînements des séquences.", fa)
                    : "ℹ Pas de follow action : chaque séquence tourne en boucle (lancement au footswitch ou au menu).");
            if (audio != null) out.add("ℹ En mode Session, la piste audio n'est pas utilisée.");
        } else {
            out.add("✗ La piste « " + drum.name + " » n'a aucun clip.");
        }
        List<String> others = new ArrayList<>();
        for (AlsProject.Track t : project.tracks) if (t != drum) others.add(t.name);
        for (AlsProject.Track t : project.audioTracks) if (t != audio) others.add(t.name);
        if (!others.isEmpty()) out.add("ℹ Pistes ignorées : " + String.join(", ", others));
        return out;
    }

    /** Pire niveau du compte rendu : 0 = ok, 1 = avertissement, 2 = erreur. */
    int level() {
        int l = 0;
        for (String s : report()) {
            if (s.startsWith("✗")) return 2;
            if (s.startsWith("⚠")) l = 1;
        }
        return l;
    }

    static String fmt(double d) {
        return Math.abs(d - Math.rint(d)) < 1e-6 ? String.valueOf((long) Math.rint(d))
                : String.format(Locale.FRENCH, "%.2f", d);
    }

    // ------------------------------------------------------------------ notes de batterie

    /** Notes jouées sur la piste de la boîte à rythme (note → nombre de coups), selon le mode. */
    Map<Integer, Integer> usage() { return drum == null ? Collections.<Integer, Integer>emptyMap() : AlsImport.usage(drum); }

    Map<Integer, String> padNames() { return drum == null ? Collections.<Integer, String>emptyMap() : AlsImport.padNames(drum); }

    /** Note → pad du Drum Rack de la piste de la boîte à rythme (avec son sample éventuel). */
    Map<Integer, AlsProject.Pad> pads() { return drum == null ? Collections.<Integer, AlsProject.Pad>emptyMap() : AlsImport.pads(drum); }

    // ------------------------------------------------------------------ fichier audio d'un clip

    /** Le fichier joué par un clip audio : chemin enregistré, sinon relatif au projet, sinon cherché dans le projet. */
    File source(AlsProject.Clip c) { return resolve(c.absFile, c.file); }

    /** État du sample d'un pad : pas de sample, utilisable, fichier introuvable, protégé par Ableton. */
    static final int SAMPLE_NONE = 0, SAMPLE_OK = 1, SAMPLE_MISSING = 2, SAMPLE_PROTECTED = 3;
    private final Map<AlsProject.Pad, Integer> sampleStates = new java.util.HashMap<>();

    int sampleState(AlsProject.Pad p) {
        if (p == null || !p.hasSample()) return SAMPLE_NONE;
        Integer st = sampleStates.get(p);
        if (st == null) {
            File f = padSample(p);
            st = f == null ? SAMPLE_MISSING : isProtected(f) ? SAMPLE_PROTECTED : SAMPLE_OK;
            sampleStates.put(p, st);
        }
        return st;
    }

    /**
     * Sample des bibliothèques d'Ableton (Core Library, Packs) : le son est chiffré (bloc « able »),
     * seul Live sait le lire. On ne l'exporte pas.
     */
    static boolean isProtected(File f) {
        byte[] h = new byte[64];
        int n;
        try (InputStream in = new FileInputStream(f)) {
            n = in.read(h);
        } catch (Exception e) {
            return false;
        }
        String head = new String(h, 0, Math.max(0, n), java.nio.charset.StandardCharsets.ISO_8859_1);
        return head.startsWith("FORM") && head.contains("able");
    }

    /** Le fichier du sample d'un pad du Drum Rack, ou null (pas de sample, ou fichier introuvable). */
    File padSample(AlsProject.Pad p) { return p == null || !p.hasSample() ? null : resolve(p.sampleAbs, p.sampleFile); }

    /** Chemin absolu enregistré, sinon relatif au projet, sinon cherché dans le dossier du projet. */
    File resolve(String abs, String rel) {
        if (!abs.isEmpty()) {
            File f = new File(abs);
            if (f.isFile()) return f;
        }
        if (!rel.isEmpty()) {
            File f = new File(dir(), rel);
            if (f.isFile()) return f;
        }
        String base = new File(!rel.isEmpty() ? rel : abs).getName();
        return base.isEmpty() ? null : find(dir(), base, 4);
    }

    private static File find(File d, String name, int depth) {
        File[] l = d.listFiles();
        if (l == null) return null;
        for (File f : l) if (f.isFile() && f.getName().equals(name)) return f;
        if (depth > 0) for (File f : l) {
            if (f.isDirectory() && !f.getName().equals("Backup")) {
                File r = find(f, name, depth - 1);
                if (r != null) return r;
            }
        }
        return null;
    }

    /** Position (secondes) dans le fichier audio d'un temps du clip, d'après ses repères de calage. */
    static double secAt(AlsProject.Clip c, double beat, double tempo) {
        if (!c.warped) return beat; // clip non calé : les positions du clip sont en secondes
        List<double[]> m = new ArrayList<>(c.warp);
        Collections.sort(m, (a, b) -> Double.compare(a[1], b[1]));
        if (m.isEmpty()) return beat * 60 / tempo;
        if (m.size() == 1) return m.get(0)[0] + (beat - m.get(0)[1]) * 60 / tempo;
        int i = 0;
        while (i < m.size() - 2 && beat > m.get(i + 1)[1]) i++;
        double[] a = m.get(i), b = m.get(i + 1);
        if (b[1] - a[1] < 1e-9) return a[0];
        return a[0] + (beat - a[1]) * (b[0] - a[0]) / (b[1] - a[1]);
    }

    /** Un morceau d'audio à placer : fichier source, extrait [from, to] en secondes, pas de départ dans le morceau. */
    static final class AudioPart {
        File src;
        double from, to;
        int step;
        String clipName;
    }

    /** Les extraits audio de la piste choisie, placés par rapport au pas 0 du morceau (origin, en temps). */
    List<AudioPart> audioParts(double origin, List<String> warnings) {
        List<AudioPart> out = new ArrayList<>();
        if (audio == null) return out;
        double tempo = project.tempoExact;
        List<AlsProject.Clip> clips = new ArrayList<>();
        for (AlsProject.Clip c : audio.arrangement) if (!c.disabled && c.end > c.start) clips.add(c);
        Collections.sort(clips, (a, b) -> Double.compare(a.start, b.start));
        for (AlsProject.Clip c : clips) {
            File src = source(c);
            if (src == null) {
                warnings.add("Fichier introuvable : " + c.file);
                continue;
            }
            double dur = c.end - c.start;
            double startBeat = c.loopStart + c.startRel;
            if (c.loopOn && dur > c.loopEnd - c.loopStart + 1e-6) {
                warnings.add("Le clip « " + c.name + " » est en boucle dans Ableton : il est joué une seule fois.");
                dur = c.loopEnd - c.loopStart;
            }
            // départ calé sur la grille des pas (double-croches) : l'extrait commence un peu plus loin si besoin
            double rel = c.start - origin;
            double stepPos = Math.max(0, Math.ceil(rel * 4 - 1e-6) / 4.0);
            double skip = stepPos - rel; // temps sautés au début du clip
            if (skip >= dur) continue;
            AudioPart p = new AudioPart();
            p.src = src;
            p.clipName = c.name;
            p.step = (int) Math.round(stepPos * 4);
            if (c.warped) {
                p.from = secAt(c, startBeat + skip, tempo);
                p.to = secAt(c, startBeat + dur, tempo);
                double real = (dur - skip) * 60 / tempo, used = p.to - p.from;
                if (real > 0 && Math.abs(used / real - 1) > 0.01) {
                    warnings.add(String.format(Locale.FRENCH,
                            "Le clip « %s » est étiré dans Ableton (%.0f %%) : JossLink le joue à sa vitesse d'origine, la synchro peut dériver.",
                            c.name, 100 * real / used));
                }
            } else {
                p.from = startBeat + skip * 60 / tempo;
                p.to = startBeat + dur * 60 / tempo;
            }
            if (p.from < 0) p.from = 0;
            if (p.to > p.from) out.add(p);
        }
        return out;
    }
}
