package com.drumseq.app;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** « AblejossLink --selftest » : vérifie l'essentiel sur ce système (adb, audio, fichiers, JSON), sans fenêtre. */
final class SelfTest {
    private SelfTest() { }

    private static int fails;
    private static final StringBuilder report = new StringBuilder();

    private static void println(String l) {
        System.out.println(l);
        report.append(l).append(System.lineSeparator());
    }

    private static void check(String what, boolean ok, String detail) {
        println((ok ? "OK    " : "ÉCHEC ") + what + (detail.isEmpty() ? "" : " — " + detail));
        if (!ok) fails++;
    }

    /** Lance les tests ; « reportFile » (facultatif) reçoit aussi le compte rendu (lanceur Windows sans console). */
    static int run(String reportFile) {
        int r = run();
        if (reportFile != null) {
            try {
                Files.write(new File(reportFile).toPath(), report.toString().getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
        }
        return r;
    }

    static int run() {
        println("AblejossLink · " + System.getProperty("os.name") + " " + System.getProperty("os.arch")
                + " · Java " + System.getProperty("java.version"));
        try {
            File tmp = Files.createTempDirectory("ablejoss-test").toFile();
            // adb
            String adb = PrepSend.findAdb();
            check("adb trouvé", adb != null, String.valueOf(adb));
            if (adb != null) {
                try {
                    PrepSend.devices(adb);
                    check("adb répond", true, "");
                } catch (Exception e) {
                    check("adb répond", false, e.getMessage());
                }
            }
            // audio : WAV 24 bits stéréo et AIFF 24 bits (gros-boutiste) → WAV 16 bits, découpé, au gain 0,5
            for (boolean aiff : new boolean[]{false, true}) {
                File src = new File(tmp, aiff ? "test.aif" : "test.wav");
                writeTest(src, aiff);
                File out = new File(tmp, "out" + (aiff ? "-aif" : "") + PrepExport.AUDIO_EXT);
                PrepExport.convert(src, 0.25, 0.75, out, 0.5);
                byte[] b = Files.readAllBytes(out.toPath());
                boolean wav = new String(b, 0, 4, StandardCharsets.US_ASCII).equals("RIFF")
                        || new String(b, 0, 4, StandardCharsets.US_ASCII).equals("fLaC");
                check("audio " + (aiff ? "AIFF" : "WAV") + " 24 bits → " + PrepExport.AUDIO_EXT, wav && b.length > 100,
                        b.length + " octets");
                if (!Os.MAC) {
                    // 1 s à 8000 Hz, stéréo, gardé de 0,25 à 0,75 s : 4000 images × 4 octets
                    int frames = (b.length - 44) / 4;
                    short s0 = (short) ((b[44] & 0xFF) | b[45] << 8);
                    check("audio découpé et au gain", frames == 4000 && Math.abs(s0 - 1000) <= 1,
                            frames + " images, 1er échantillon " + s0 + " (attendu 1000)");
                }
            }
            // fichiers aux noms accentués + JSON
            File songs = new File(tmp, "Morceaux/Setlist été");
            songs.mkdirs();
            Song s = new Song();
            s.name = "Été à l'Olympia — « live »";
            s.kit = Kit.defaults();
            s.kit.samples[0] = "Grosse caisse été.wav";
            File f = new File(songs, PrepExport.cleanName(s.name) + ".json");
            Files.write(f.toPath(), s.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
            Song r = Song.fromJson(new org.json.JSONObject(new String(Files.readAllBytes(f.toPath()),
                    StandardCharsets.UTF_8)));
            check("morceau aux noms accentués écrit et relu", "Grosse caisse été.wav".equals(r.kit.samples[0])
                    && s.name.equals(r.name), f.getName());
            // harmonisation (une ligne = un son) sur deux morceaux
            java.util.Map<String, Song> m = new java.util.LinkedHashMap<>();
            m.put("a", r);
            Song t = Song.fromJson(new org.json.JSONObject(r.toJson().toString()));
            m.put("b", t);
            PrepHarmony.Plan pl = PrepHarmony.plan(m, null, n -> "x" + n);
            check("harmonisation", pl.set != null && pl.moves.size() == 2, "");
            check("dossier de sauvegarde par défaut", new File(System.getProperty("user.home")).isDirectory(),
                    System.getProperty("user.home"));
        } catch (Throwable e) {
            check("exception", false, e.toString());
            for (StackTraceElement t : e.getStackTrace()) println("    at " + t);
        }
        println(fails == 0 ? "TOUT EST BON" : fails + " ÉCHEC(S)");
        return fails == 0 ? 0 : 1;
    }

    /** 1 s de son, 8000 Hz, stéréo, 24 bits, valeur constante 2000 (sur 16 bits). */
    private static void writeTest(File f, boolean aiff) throws Exception {
        int frames = 8000, ch = 2, bps = 3;
        byte[] data = new byte[frames * ch * bps];
        int v = 2000 << 8;
        for (int i = 0; i < frames * ch; i++) {
            int p = i * bps;
            if (aiff) { data[p] = (byte) (v >> 16); data[p + 1] = (byte) (v >> 8); data[p + 2] = (byte) v; }
            else { data[p] = (byte) v; data[p + 1] = (byte) (v >> 8); data[p + 2] = (byte) (v >> 16); }
        }
        javax.sound.sampled.AudioFormat fmt = new javax.sound.sampled.AudioFormat(8000, 24, ch, true, aiff);
        try (javax.sound.sampled.AudioInputStream in = new javax.sound.sampled.AudioInputStream(
                new java.io.ByteArrayInputStream(data), fmt, frames)) {
            javax.sound.sampled.AudioSystem.write(in, aiff ? javax.sound.sampled.AudioFileFormat.Type.AIFF
                    : javax.sound.sampled.AudioFileFormat.Type.WAVE, f);
        }
    }
}
