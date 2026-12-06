package com.drumseq.app;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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

    static Report run(List<PrepProject> projects, int[] rowOfNote, File outRoot, String setlistName,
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
        Set<String> usedSounds = new HashSet<>();
        int i = 0;
        for (PrepProject pp : projects) {
            i++;
            progress.accept(String.format(Locale.FRENCH, "%d/%d · %s", i, projects.size(), pp.name));
            if (pp.project == null || pp.drum == null || pp.level() >= 2) {
                rep.failed++;
                rep.lines.add("✗ " + pp.name + " : ignoré (structure à corriger, voir le compte rendu).");
                continue;
            }
            try {
                List<String> warn = new ArrayList<>();
                Song s = build(pp, rowOfNote, soundsDir, usedSounds, warn);
                File f = new File(songsDir, cleanName(s.name) + ".json");
                Files.write(f.toPath(), s.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
                sl.songs.add(folder + "/" + cleanName(s.name));
                rep.songs++;
                int fol = 0;
                for (Pattern q : s.sequences) if (q.repeat > 0) fol++;
                rep.lines.add(String.format(Locale.FRENCH, "✓ %s : %d séquences, %s%s%s", s.name, s.sequences.size(),
                        s.arrangement.isEmpty() ? "mode session" : s.arrangement.size() + " blocs",
                        fol > 0 ? ", " + fol + " enchaînement(s)" : "",
                        s.clips.isEmpty() ? "" : ", " + s.clips.size() + " son(s) audio"));
                for (String w : warn) rep.lines.add("    ⚠ " + w);
            } catch (Exception e) {
                rep.failed++;
                rep.lines.add("✗ " + pp.name + " : " + e.getMessage());
            }
        }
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
    static Song build(PrepProject pp, int[] rowOfNote, File soundsDir, Set<String> usedSounds, List<String> warn)
            throws Exception {
        AlsProject p = pp.project;
        boolean arr = pp.arrangementMode();
        AlsImport.Result r = arr ? AlsImport.fromArrangement(p, pp.drum, rowOfNote, pp.how)
                : AlsImport.fromClips(p, pp.drum, rowOfNote);
        if (r.sequences.isEmpty()) throw new IOException("aucune note à importer sur « " + pp.drum.name + " »");
        Song s = new Song();
        s.name = pp.name;
        s.bpm = Kit.clamp(p.tempo, Sequencer.MIN_BPM, Sequencer.MAX_BPM);
        s.kit = Kit.defaults();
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
                String file = base + ".flac";
                for (int n = 2; usedSounds.contains(file); n++) file = base + " " + n + ".flac";
                usedSounds.add(file);
                convert(part.src, part.from, part.to, new File(soundsDir, file));
                s.clips.add(new Song.AudioClip(file, part.step));
            }
        }
        return s;
    }

    // ------------------------------------------------------------------ audio

    /** Extrait [from, to] (secondes) du fichier, en FLAC 16 bits (outil afconvert du Mac). */
    static void convert(File src, double from, double to, File out) throws Exception {
        File wav = File.createTempFile("josslink", ".wav");
        File cut = File.createTempFile("josslink-cut", ".wav");
        try {
            exec("afconvert", "-f", "WAVE", "-d", "LEI16", src.getAbsolutePath(), wav.getAbsolutePath());
            trimWav(wav, cut, from, to);
            if (out.exists()) out.delete();
            exec("afconvert", "-f", "flac", "-d", "flac", cut.getAbsolutePath(), out.getAbsolutePath());
        } finally {
            wav.delete();
            cut.delete();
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
    static void trimWav(File in, File out, double from, double to) throws IOException {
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
            try (OutputStream o = new java.io.BufferedOutputStream(new FileOutputStream(out), 1 << 16)) {
                byte[] hd = new byte[44];
                put(hd, 0, "RIFF");
                le32(hd, 4, (int) (36 + bytes));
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
                le32(hd, 40, (int) bytes);
                o.write(hd);
                f.seek(dataOff + a * frameBytes);
                byte[] buf = new byte[1 << 16];
                long left = bytes;
                while (left > 0) {
                    int n = f.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n <= 0) break;
                    o.write(buf, 0, n);
                    left -= n;
                }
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
