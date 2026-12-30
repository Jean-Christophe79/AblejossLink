package com.drumseq.app;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Écrit le dossier à copier dans « Documents/JossLink » du téléphone ou de la tablette :
 *   Morceaux/&lt;setlist&gt;/&lt;morceau&gt;.json   les morceaux (séquences, instruments, piste audio)
 *   Sons/&lt;morceau&gt;.flac                 l'audio, découpé et converti (FLAC : sans perte, lu par Android)
 *   Setlists/&lt;setlist&gt;.json             la setlist, dans l'ordre des projets
 */
final class PrepExport {
    static final class Report {
        final List<String> lines = new ArrayList<>();
        int songs, failed;
    }

    private PrepExport() { }

    /** Chaque morceau avec ses instruments (PrepProject.map) et ses samples du projet (PrepProject.useSample). */
    static Report run(List<PrepProject> projects, File outRoot, String setlistName,
                      boolean chain, Consumer<String> progress) {
        return run(projects, null, outRoot, setlistName, chain, progress);
    }

    /**
     * only != null : ne crée que ces morceaux ; les autres, déjà dans le dossier, sont gardés tels quels
     * (la setlist les contient toujours, dans l'ordre des projets).
     */
    static Report run(List<PrepProject> projects, Set<PrepProject> only, File outRoot, String setlistName,
                      boolean chain, Consumer<String> progress) {
        Report rep = new Report();
        String folder = cleanName(setlistName);
        File songsDir = new File(outRoot, "Morceaux/" + folder);
        File soundsDir = new File(outRoot, "Sons");
        File setlistsDir = new File(outRoot, "Setlists");
        songsDir.mkdirs();
        soundsDir.mkdirs();
        setlistsDir.mkdirs();
        Setlist sl = new Setlist();
        sl.name = folder;
        sl.chain = chain;
        int i = 0, kept = 0;
        // kit standard de la setlist (une ligne = un son) : les morceaux créés s'y rangent
        File kitFile = new File(outRoot, "kit-setlist.json");
        PrepHarmony.SetKit setKit = kitFile.isFile() ? PrepHarmony.SetKit.load(kitFile) : null;
        for (PrepProject pp : projects) {
            i++;
            if (only != null && !only.contains(pp)) {
                if (new File(songsDir, cleanName(pp.name) + ".json").isFile()) {
                    sl.songs.add(folder + "/" + cleanName(pp.name));
                    kept++;
                }
                continue;
            }
            progress.accept(String.format(Locale.FRENCH, "%d/%d · %s", i, projects.size(), pp.name));
            if (pp.project == null || pp.drum == null || pp.level() >= 2) {
                rep.failed++;
                rep.lines.add("✗ " + pp.name + " : ignoré (structure à corriger, voir le compte rendu).");
                continue;
            }
            try {
                List<String> warn = new ArrayList<>();
                Song s = build(pp, pp.rowOfNote(), pp.useSample, soundsDir, n -> null, warn);
                int[] shown = pp.rowOfNote();
                if (setKit != null) {
                    Map<String, Song> one = new HashMap<>();
                    one.put("x", s);
                    PrepHarmony.Plan hp = PrepHarmony.plan(one, setKit,
                            n -> PrepHarmony.md5(new File(soundsDir, n)));
                    int[] mv = hp.moves.get("x");
                    PrepHarmony.apply(s, mv, hp.set.kit);
                    shown = shown.clone();
                    for (int n = 0; n < shown.length; n++)
                        if (shown[n] >= 0 && shown[n] < mv.length && mv[shown[n]] >= 0) shown[n] = mv[shown[n]];
                    for (String n : hp.notes) warn.add(n);
                    Set<String> titles = new HashSet<>();
                    for (PrepProject x : projects) titles.add(cleanName(x.name));
                    Sounds.clean(s, titles, soundsDir, n -> null, soundsDir);
                    setKit = hp.set;
                    setKit.save(kitFile);
                    warn.add("rangé selon le kit de la setlist (une ligne = un son)");
                }
                File f = new File(songsDir, cleanName(s.name) + ".json");
                Files.write(f.toPath(), s.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
                sl.songs.add(folder + "/" + cleanName(s.name));
                rep.songs++;
                int fol = 0, smp = 0;
                for (Pattern q : s.sequences) if (q.repeat > 0) fol++;
                for (int k = 0; k < Kit.SIZE; k++) if (s.kit.hasSample(k)) smp++;
                rep.lines.add(String.format(Locale.FRENCH, "✓ %s : %d séquences, %s%s%s", s.name, s.sequences.size(),
                        s.arrangement.isEmpty() ? "mode session" : s.arrangement.size() + " blocs",
                        (fol > 0 ? ", " + fol + " enchaînement(s)" : "") + (smp > 0 ? ", " + smp + " sample(s) du projet" : ""),
                        s.clips.isEmpty() ? "" : ", " + s.clips.size() + " son(s) audio"));
                for (String w : warn) rep.lines.add("    ⚠ " + w);
                for (String c : recap(pp, s, shown)) rep.lines.add("      " + c);
            } catch (Exception e) {
                rep.failed++;
                rep.lines.add("✗ " + pp.name + " : " + e.getMessage());
            }
        }
        if (kept > 0) rep.lines.add(String.format(Locale.FRENCH,
                "· %d autre(s) morceau(x) déjà dans le dossier, gardé(s) tel(s) quel(s).", kept));
        try {
            Files.write(new File(setlistsDir, folder + ".json").toPath(),
                    sl.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
            rep.lines.add("✓ Setlist « " + folder + " » : " + sl.songs.size() + " morceau(x).");
        } catch (Exception e) {
            rep.lines.add("✗ Setlist : " + e.getMessage());
        }
        return rep;
    }

    /** Le morceau JossLink d'un projet. */
    static Song build(PrepProject pp, int[] rowOfNote, boolean[] useSample, File soundsDir,
                      java.util.function.Function<String, String> taken, List<String> warn) throws Exception {
        AlsProject p = pp.project;
        // Arrangement et / ou Session, au choix pour chaque morceau
        boolean useArr = pp.useArrangement(), useSes = pp.useSession();
        boolean arr = useArr && !pp.clipsOnly;
        AlsImport.Result r = null;
        if (useArr) r = arr ? AlsImport.fromArrangement(p, pp.drum, rowOfNote, pp.how)
                : AlsImport.fromClips(p, only(pp.drum, true), rowOfNote);
        if (useSes) {
            AlsImport.Result ses = AlsImport.fromClips(p, only(pp.drum, false), rowOfNote);
            r = r == null ? ses : append(r, ses);
        }
        if (r == null) r = AlsImport.fromClips(p, pp.drum, rowOfNote);
        if (r.sequences.isEmpty()) throw new IOException("aucune note à importer sur « " + pp.drum.name + " »");
        Song s = new Song();
        s.name = pp.name;
        s.bpm = Kit.clamp(p.tempo, Sequencer.MIN_BPM, Sequencer.MAX_BPM);
        s.kit = Kit.defaults();
        projectSamples(pp, s.kit, rowOfNote, useSample, soundsDir, taken, warn);
        padNames(pp, s.kit, rowOfNote);
        s.sequences.addAll(r.sequences);
        s.arrangement.addAll(r.arrangement);
        if (r.dropped > 0) warn.add(r.dropped + " partie(s) au-delà de la limite de séquences : non importées.");
        if (r.truncated) warn.add("Tout ce qui dépasse 64 pas a été coupé.");
        if (r.changed > 0) warn.add("Simplification : " + r.changed + " coup(s) modifié(s).");
        if (r.followRandom > 0) warn.add(r.followRandom + " follow action(s) au hasard : JossLink garde toujours la plus probable.");
        if (r.followApprox > 0) warn.add(r.followApprox + " enchaînement(s) approximatif(s) (durée ou nombre de fois) : à vérifier.");
        if (!r.ignored.isEmpty()) {
            int n = 0;
            for (int c : r.ignored.values()) n += c;
            warn.add(n + " coup(s) sur des notes non attribuées (ignorés).");
        }
        if (arr) {
            List<PrepProject.AudioPart> parts = pp.audioParts(r.origin, warn);
            int k = 0;
            for (PrepProject.AudioPart part : parts) {
                k++;
                String base = cleanName(pp.name) + (parts.size() > 1 ? " (" + k + ")" : "");
                File made = File.createTempFile("josslink-son", AUDIO_EXT);
                String file;
                try {
                    convert(part.src, part.from, part.to, made, 1);
                    file = Sounds.place(made, base, AUDIO_EXT, soundsDir, taken);
                } finally {
                    made.delete();
                }
                s.clips.add(new Song.AudioClip(file, part.step));
            }
        }
        return s;
    }

    /** La piste avec seulement ses clips d'arrangement (arr) ou seulement ceux de Session. */
    static AlsProject.Track only(AlsProject.Track t, boolean arr) {
        AlsProject.Track o = new AlsProject.Track();
        o.name = t.name;
        o.index = t.index;
        o.drum = t.drum;
        o.audio = t.audio;
        o.pads.addAll(t.pads);
        if (arr) o.arrangement.addAll(t.arrangement);
        else o.session.addAll(t.session);
        return o;
    }

    /** Les séquences de Session après celles de l'arrangement (leurs enchaînements suivent). */
    static AlsImport.Result append(AlsImport.Result a, AlsImport.Result b) {
        int off = a.sequences.size();
        for (Pattern q : b.sequences) {
            if (a.sequences.size() >= Song.MAX_SEQ) { a.dropped++; continue; }
            if (q.follow >= 0) q.follow += off;
            if (q.follow >= Song.MAX_SEQ) { q.follow = Pattern.FOLLOW_STOP; q.repeat = 0; }
            a.sequences.add(q);
        }
        a.dropped += b.dropped;
        a.truncated |= b.truncated;
        a.changed += b.changed;
        a.follows += b.follows;
        a.followRandom += b.followRandom;
        a.followApprox += b.followApprox;
        for (java.util.Map.Entry<Integer, Integer> e : b.ignored.entrySet()) a.ignored.merge(e.getKey(), e.getValue(), Integer::sum);
        return a;
    }

    // ------------------------------------------------------------------ noms des instruments

    /**
     * Chaque instrument qui reçoit un pad prend le nom de ce pad dans Ableton (sample du projet ou non) ;
     * plusieurs pads sur un instrument : le plus joué. Les instruments sans pad gardent leur nom JossLink.
     */
    static void padNames(PrepProject pp, Kit kit, int[] rowOfNote) {
        int[] best = bestNotes(pp, rowOfNote);
        java.util.Map<Integer, AlsProject.Pad> pads = pp.pads();
        for (int row = 0; row < Kit.SIZE; row++) {
            if (best[row] < 0) continue;
            String n = PrepAssign.sampleName(pads.get(best[row]));
            if (n.isEmpty()) {
                String gm = DrumMaps.sounds("General MIDI").get(best[row]);
                if (gm != null) n = gm.length() > 18 ? gm.substring(0, 18).trim() : gm;
            }
            if (!n.isEmpty()) kit.names[row] = n;
        }
    }

    /** Pour chaque instrument : la note (le pad) la plus jouée qui y va, -1 si aucune. */
    static int[] bestNotes(PrepProject pp, int[] rowOfNote) {
        int[] best = new int[Kit.SIZE], hits = new int[Kit.SIZE];
        java.util.Arrays.fill(best, -1);
        for (java.util.Map.Entry<Integer, Integer> e : pp.usage().entrySet()) {
            int n = e.getKey();
            if (n < 0 || n > 127) continue;
            int r = rowOfNote[n];
            if (r < 0 || r >= Kit.SIZE) continue;
            if (e.getValue() > hits[r]) { hits[r] = e.getValue(); best[r] = n; }
        }
        return best;
    }

    /**
     * Récapitulatif d'un morceau : pour chaque instrument utilisé, le nom affiché dans JossLink,
     * le ou les pads d'Ableton qui y vont, et la note MIDI envoyée à la boîte à rythme.
     */
    static List<String> recap(PrepProject pp, Song s, int[] rowOfNote) {
        List<String> out = new ArrayList<>();
        java.util.Map<Integer, String> pads = pp.padNames();
        Kit def = Kit.defaults();
        for (int row = 0; row < Kit.SIZE; row++) {
            StringBuilder from = new StringBuilder();
            for (int n : pp.usage().keySet()) {
                if (n < 0 || n > 127 || rowOfNote[n] != row) continue;
                String pad = pads.get(n);
                if (from.length() > 0) from.append(" + ");
                from.append(pad != null ? "« " + pad + " »" : "note").append(" (").append(n).append(')');
            }
            if (from.length() == 0) continue;
            String midi = s.kit.hasSample(row) && !s.kit.sampleMidi[row] ? "sample seul"
                    : "MIDI " + s.kit.notes[row] + " = " + def.names[row] + (s.kit.hasSample(row) ? ", sinon sample" : "");
            out.add(String.format(Locale.FRENCH, "%-18s ← %s · %s", s.kit.names[row], from, midi));
        }
        int ign = 0;
        for (int n : pp.usage().keySet()) if (n >= 0 && n < 128 && rowOfNote[n] < 0) ign++;
        if (ign > 0) out.add(ign + " pad(s) ignoré(s)");
        return out;
    }

    // ------------------------------------------------------------------ samples du projet

    /**
     * Instruments qui jouent le sample de leur pad dans le Drum Rack d'Ableton (notes cochées) :
     * le sample est découpé comme dans Simpler (début / fin, volume), converti en FLAC dans « Sons »,
     * et l'instrument prend le nom du pad dans Ableton. Plusieurs notes cochées sur un même instrument : la plus jouée.
     */
    static void projectSamples(PrepProject pp, Kit kit, int[] rowOfNote, boolean[] useSample, File soundsDir,
                               java.util.function.Function<String, String> taken, List<String> warn) throws Exception {
        java.util.Map<Integer, Integer> usage = pp.usage();
        java.util.Map<Integer, AlsProject.Pad> pads = pp.pads();
        for (int row = 0; row < Kit.SIZE; row++) {
            int best = -1, bestHits = -1, candidates = 0;
            for (java.util.Map.Entry<Integer, Integer> e : usage.entrySet()) {
                int n = e.getKey();
                if (n < 0 || n > 127 || !useSample[n] || rowOfNote[n] != row) continue;
                AlsProject.Pad pad = pads.get(n);
                int st = pp.sampleState(pad);
                if (st == PrepProject.SAMPLE_NONE) continue;
                if (st == PrepProject.SAMPLE_PROTECTED) {
                    warn.add("« " + pad.name + " » : sample protégé de la bibliothèque Ableton, non exportable "
                            + "(instrument JossLink gardé).");
                    continue;
                }
                candidates++;
                if (e.getValue() > bestHits) { best = n; bestHits = e.getValue(); }
            }
            if (best < 0) continue;
            AlsProject.Pad pad = pads.get(best);
            File src = pp.padSample(pad);
            if (src == null) {
                warn.add("Sample introuvable pour « " + pad.name + " » : " + pad.sampleFile + " (instrument JossLink gardé).");
                continue;
            }
            if (candidates > 1) {
                warn.add(kit.names[row] + " : plusieurs pads cochés vont sur cet instrument, « " + pad.name
                        + " » (le plus joué) est utilisé.");
            }
            // le nom du sample, sans celui du morceau : le même son sert à tous les morceaux (Sounds)
            String base = cleanName(pad.name), file;
            if (base.isEmpty()) base = cleanName(PrepAssign.sampleName(pad));
            double from = 0, to = Double.MAX_VALUE;
            if (pad.sampleRate > 0 && pad.sampleStart >= 0 && pad.sampleEnd > pad.sampleStart) {
                from = pad.sampleStart / pad.sampleRate;
                to = (pad.sampleEnd + 1) / pad.sampleRate;
            }
            File dst = File.createTempFile("josslink-son", AUDIO_EXT);
            try {
                convert(src, from, to, dst, pad.sampleVolume);
                file = Sounds.place(dst, base, AUDIO_EXT, soundsDir, taken);
            } catch (Exception e) {
                warn.add("« " + pad.name + " » : sample illisible (" + e.getMessage() + "), instrument JossLink gardé.");
                continue;
            } finally {
                dst.delete();
            }
            kit.samples[row] = file;
            kit.sampleMidi[row] = PrepAssign.midi(pp, best); // la boîte à rythme si elle est branchée, sinon le sample
            kit.names[row] = PrepAssign.sampleName(pad);
        }
    }

    // ------------------------------------------------------------------ audio

    /** Sons créés : FLAC sur Mac (afconvert, sans perte et plus léger), WAV 16 bits ailleurs. */
    static final String AUDIO_EXT = Os.MAC ? ".flac" : ".wav";

    /** Extrait [from, to] (secondes) du fichier, au gain donné (1 = tel quel), en FLAC (Mac) ou WAV 16 bits. */
    static void convert(File src, double from, double to, File out, double gain) throws Exception {
        if (!Os.MAC || Boolean.getBoolean("ablejoss.javaAudio")) {
            File wav = File.createTempFile("josslink", ".wav");
            try {
                toWav16(src, wav);
                if (out.exists()) out.delete();
                trimWav(wav, out, from, to, gain);
            } finally {
                wav.delete();
            }
            return;
        }
        File wav = File.createTempFile("josslink", ".wav");
        File cut = File.createTempFile("josslink-cut", ".wav");
        try {
            exec("afconvert", "-f", "WAVE", "-d", "LEI16", src.getAbsolutePath(), wav.getAbsolutePath());
            trimWav(wav, cut, from, to, gain, 8192);
            if (out.exists()) out.delete();
            exec("afconvert", "-f", "flac", "-d", "flac", cut.getAbsolutePath(), out.getAbsolutePath());
        } finally {
            wav.delete();
            cut.delete();
        }
    }

    /**
     * Fichier audio → WAV PCM 16 bits. WAV et AIFF (8, 16, 24, 32 bits, flottant) sont lus en Java ;
     * les autres formats (MP3, FLAC, OGG, M4A…) passent par ffmpeg s'il est installé.
     */
    static void toWav16(File src, File dst) throws Exception {
        String n = src.getName().toLowerCase(Locale.ROOT);
        if (n.endsWith(".wav") || n.endsWith(".aif") || n.endsWith(".aiff") || n.endsWith(".aifc")) {
            try {
                decodePcm(src, dst);
                return;
            } catch (javax.sound.sampled.UnsupportedAudioFileException | IOException e) {
                // format particulier : ffmpeg, s'il est là
            }
        }
        String ff = Os.which("ffmpeg");
        if (ff == null) {
            int dot = n.lastIndexOf('.');
            throw new IOException("format « " + (dot >= 0 ? n.substring(dot + 1) : n) + " » de « " + src.getName()
                    + " » : installe ffmpeg pour le convertir ("
                    + (Os.WIN ? "dans PowerShell : winget install Gyan.FFmpeg" : Os.MAC ? "brew install ffmpeg"
                    : "sudo apt install ffmpeg") + ", puis relance AblejossLink), ou convertis-le en WAV.");
        }
        exec(ff, "-v", "error", "-y", "-i", src.getAbsolutePath(), "-c:a", "pcm_s16le", "-f", "wav",
                dst.getAbsolutePath());
    }

    /** N'importe quel son → WAV 16 bits, par l'outil du système. */
    static void toPcm(File src, File dst) throws Exception {
        if (Os.MAC && !Boolean.getBoolean("ablejoss.javaAudio")) exec("afconvert", "-f", "WAVE", "-d", "LEI16", src.getAbsolutePath(), dst.getAbsolutePath());
        else toWav16(src, dst);
    }

    private static void decodePcm(File src, File dst) throws Exception {
        try (javax.sound.sampled.AudioInputStream in = javax.sound.sampled.AudioSystem.getAudioInputStream(src);
             RandomAccessFile out = new RandomAccessFile(dst, "rw")) {
            javax.sound.sampled.AudioFormat f = in.getFormat();
            javax.sound.sampled.AudioFormat.Encoding enc = f.getEncoding();
            final boolean flt = enc.equals(javax.sound.sampled.AudioFormat.Encoding.PCM_FLOAT);
            final boolean uns = enc.equals(javax.sound.sampled.AudioFormat.Encoding.PCM_UNSIGNED);
            if (!flt && !uns && !enc.equals(javax.sound.sampled.AudioFormat.Encoding.PCM_SIGNED))
                throw new IOException("encodage " + enc);
            final int bits = f.getSampleSizeInBits(), bps = bits / 8, ch = f.getChannels();
            final boolean be = f.isBigEndian();
            if (bits % 8 != 0 || bps < 1 || bps > 8 || ch < 1 || (flt && bps != 4 && bps != 8))
                throw new IOException("format " + f);
            final int rate = Math.round(f.getSampleRate());
            out.setLength(0);
            out.write(new byte[44]);
            byte[] ib = new byte[bps * ch * 4096];
            byte[] ob = new byte[2 * ch * 4096];
            long total = 0;
            int have = 0;
            while (true) {
                int k = in.read(ib, have, ib.length - have);
                if (k < 0) break;
                have += k;
                int whole = have / bps;
                int o = 0;
                for (int i = 0; i < whole; i++) {
                    int p = i * bps;
                    long v = 0;
                    for (int j = 0; j < bps; j++) {
                        int b = ib[p + (be ? j : bps - 1 - j)] & 0xFF;
                        v = (v << 8) | b;
                    }
                    int s16;
                    if (flt) {
                        double d = bps == 4 ? Float.intBitsToFloat((int) v) : Double.longBitsToDouble(v);
                        s16 = (int) Math.round(Math.max(-1, Math.min(1, d)) * 32767);
                    } else if (uns) {
                        s16 = (int) ((v - (1L << (bits - 1))) << 16 >> bits);
                    } else {
                        v = v << (64 - bits) >> (64 - bits); // signe
                        s16 = bits <= 16 ? (int) (v << (16 - bits))
                                : (int) Math.max(-32768, Math.min(32767, (v + (1L << (bits - 17))) >> (bits - 16)));
                    }
                    ob[o++] = (byte) s16;
                    ob[o++] = (byte) (s16 >> 8);
                }
                out.write(ob, 0, o);
                total += o;
                int rest = have - whole * bps;
                System.arraycopy(ib, whole * bps, ib, 0, rest);
                have = rest;
            }
            byte[] h = new byte[44];
            put(h, 0, "RIFF");
            le32(h, 4, (int) (36 + total));
            put(h, 8, "WAVE");
            put(h, 12, "fmt ");
            le32(h, 16, 16);
            le16(h, 20, 1);
            le16(h, 22, ch);
            le32(h, 24, rate);
            le32(h, 28, rate * ch * 2);
            le16(h, 32, ch * 2);
            le16(h, 34, 16);
            put(h, 36, "data");
            le32(h, 40, (int) total);
            out.seek(0);
            out.write(h);
        }
    }

    private static void exec(String... cmd) throws Exception {
        Process pr = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        byte[] msg = readAll(pr.getInputStream());
        if (pr.waitFor() != 0) {
            throw new IOException("conversion audio impossible : " + new String(msg, StandardCharsets.UTF_8).trim());
        }
    }

    private static byte[] readAll(java.io.InputStream in) throws IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        return bo.toByteArray();
    }

    /** Copie la portion [from, to] (secondes) d'un WAV PCM 16 bits dans un nouveau WAV. */
    static void trimWav(File in, File out, double from, double to, double gain) throws IOException {
        trimWav(in, out, from, to, gain, 0);
    }

    /**
     * Idem, complété par du silence jusqu'à « minFrames » images : l'encodeur FLAC du Mac (afconvert)
     * produit un fichier vide pour un son plus court qu'un bloc (≈ 4 600 images, 0,1 s).
     */
    static void trimWav(File in, File out, double from, double to, double gain, long minFrames) throws IOException {
        final boolean scale = Math.abs(gain - 1) > 1e-4;
        try (RandomAccessFile f = new RandomAccessFile(in, "r")) {
            byte[] h = new byte[12];
            f.readFully(h);
            if (!new String(h, 0, 4, StandardCharsets.US_ASCII).equals("RIFF")) throw new IOException("WAV illisible");
            int channels = 0, rate = 0, bits = 0;
            long dataOff = -1, dataLen = 0;
            long pos = 12, size = f.length();
            byte[] ch = new byte[8];
            while (pos + 8 <= size) {
                f.seek(pos);
                f.readFully(ch);
                String id = new String(ch, 0, 4, StandardCharsets.US_ASCII);
                long len = le32(ch, 4) & 0xFFFFFFFFL;
                if (id.equals("fmt ")) {
                    byte[] fm = new byte[16];
                    f.readFully(fm);
                    channels = le16(fm, 2);
                    rate = le32(fm, 4);
                    bits = le16(fm, 14);
                } else if (id.equals("data")) {
                    dataOff = pos + 8;
                    dataLen = Math.min(len, size - dataOff);
                    break;
                }
                pos += 8 + len + (len & 1);
            }
            if (dataOff < 0 || channels <= 0 || rate <= 0 || bits != 16) throw new IOException("WAV illisible");
            int frameBytes = channels * 2;
            long frames = dataLen / frameBytes;
            long a = Math.max(0, Math.min(frames, Math.round(from * rate)));
            long b = Math.max(a, Math.min(frames, Math.round(to * rate)));
            long bytes = (b - a) * frameBytes;
            long pad = Math.max(0, minFrames - (b - a)) * frameBytes;
            try (OutputStream o = new java.io.BufferedOutputStream(new FileOutputStream(out), 1 << 16)) {
                byte[] hd = new byte[44];
                put(hd, 0, "RIFF");
                le32(hd, 4, (int) (36 + bytes + pad));
                put(hd, 8, "WAVE");
                put(hd, 12, "fmt ");
                le32(hd, 16, 16);
                le16(hd, 20, 1);
                le16(hd, 22, channels);
                le32(hd, 24, rate);
                le32(hd, 28, rate * frameBytes);
                le16(hd, 32, frameBytes);
                le16(hd, 34, 16);
                put(hd, 36, "data");
                le32(hd, 40, (int) (bytes + pad));
                o.write(hd);
                f.seek(dataOff + a * frameBytes);
                byte[] buf = new byte[1 << 16];
                long left = bytes;
                while (left > 0) {
                    int n = f.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n <= 0) break;
                    if (scale) { // volume du pad : échantillons 16 bits multipliés, écrêtés
                        for (int i = 0; i + 1 < n; i += 2) {
                            int v = (int) Math.round((short) ((buf[i] & 0xFF) | (buf[i + 1] << 8)) * gain);
                            v = Math.max(-32768, Math.min(32767, v));
                            buf[i] = (byte) v;
                            buf[i + 1] = (byte) (v >> 8);
                        }
                    }
                    o.write(buf, 0, n);
                    left -= n;
                }
                for (long z = pad; z > 0; z -= Math.min(z, buf.length)) o.write(new byte[(int) Math.min(z, buf.length)]);
            }
        }
    }

    private static int le16(byte[] b, int o) { return (b[o] & 0xFF) | (b[o + 1] & 0xFF) << 8; }

    private static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | (b[o + 1] & 0xFF) << 8 | (b[o + 2] & 0xFF) << 16 | (b[o + 3] & 0xFF) << 24;
    }

    private static void le16(byte[] b, int o, int v) { b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); }

    private static void le32(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >> 8);
        b[o + 2] = (byte) (v >> 16);
        b[o + 3] = (byte) (v >> 24);
    }

    private static void put(byte[] b, int o, String s) {
        for (int i = 0; i < 4; i++) b[o + i] = (byte) s.charAt(i);
    }

    /** Même règle que l'appli (Storage.cleanName) pour les noms de fichiers. */
    static String cleanName(String name) {
        String s = name == null ? "" : name.trim();
        s = s.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1F]", "_");
        if (s.length() > 60) s = s.substring(0, 60);
        return s;
    }
}
