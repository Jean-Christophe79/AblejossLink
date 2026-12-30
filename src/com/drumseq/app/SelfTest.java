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
            // ssh (MPC Live par le réseau) : seulement signalé, la MPC est facultative
            println("  · ssh (MPC Live) : " + (PrepSend.sshTool() != null ? PrepSend.sshTool() : "absent")
                    + (PrepSend.mpcKey().isFile() ? ", clé présente" : ", pas de clé MPC"));
            // même enregistrement, à un autre volume et coupé autrement ; un autre son
            File la = new File(tmp, "a.wav"), lb = new File(tmp, "b.wav"), lc = new File(tmp, "c.wav");
            writeHit(la, 1, 0, 1);
            writeHit(lb, 0.5, 180, 1);
            writeHit(lc, 1, 0, 1.3);
            double same = PrepListen.sameGain(PrepListen.read(la), PrepListen.read(lb)), not = PrepListen.sameGain(PrepListen.read(la), PrepListen.read(lc));
            check("même sample à un autre volume", Math.abs(same - 6.02) < 0.1 && Double.isNaN(not), same + " dB");
            if (Os.MAC) {   // le même son dans deux FLAC différents (blocs d'une autre taille) : un seul son, pas « … 2 »
                File f1 = new File(tmp, "vol1.flac"), f2 = new File(tmp, "vol2.flac"), f3 = new File(tmp, "vol3.flac"), box = new File(tmp, "Sons FLAC");
                PrepExport.convert(la, 0, 1, f1, 1);
                PrepExport.convert(lc, 0, 1, f3, 1);
                byte[] raw = Files.readAllBytes(f1.toPath());
                raw[raw.length - 1] ^= 1;   // autre fichier, même en-tête
                Files.write(f2.toPath(), raw);
                box.mkdirs();
                String x1 = Sounds.place(f1, "Ride", ".flac", box, n -> null), x2 = Sounds.place(f2, "Ride", ".flac", box, n -> null),
                        x3 = Sounds.place(f3, "Ride", ".flac", box, n -> null);
                check("même son, fichier FLAC différent", x1.equals("Ride.flac") && x2.equals(x1) && x3.equals("Ride 2.flac"), x1 + ", " + x2 + ", " + x3);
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
            sounds(new File(tmp, "noms"));
            drumset(new File(tmp, "drumset"));
            check("dossier de sauvegarde par défaut", new File(System.getProperty("user.home")).isDirectory(),
                    System.getProperty("user.home"));
        } catch (Throwable e) {
            check("exception", false, e.toString());
            for (StackTraceElement t : e.getStackTrace()) println("    at " + t);
        }
        try {
            testGroup();
            testLive();
        } catch (Exception e) {
            check("groupe de la MPC", false, String.valueOf(e));
        }
        println(fails == 0 ? "TOUT EST BON" : fails + " ÉCHEC(S)");
        return fails == 0 ? 0 : 1;
    }

    private static File sound(File f, String content) throws Exception {
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), content.getBytes(StandardCharsets.UTF_8));
        return f;
    }

    private static Song songWith(File root, String rel, String... files) throws Exception {
        Song s = new Song();
        s.name = Setlist.title(rel);
        s.kit = Kit.defaults();
        for (int i = 0; i < files.length; i++) s.kit.samples[i] = files[i];
        File f = new File(root, "Morceaux/" + rel + ".json");
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), s.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
        return s;
    }

    /** Un nom = un seul son : partagé s'il est identique, « Kick 2 » sinon, jamais remplacé. */
    private static void sounds(File root) throws Exception {
        File sons = new File(root, "Sons"), a = sound(new File(root, "a"), "A"), b = sound(new File(root, "b"), "B");
        String n1 = Sounds.place(a, "Kick", ".wav", sons, n -> null), n2 = Sounds.place(a, "Kick", ".wav", sons, n -> null),
                n3 = Sounds.place(b, "Kick", ".wav", sons, n -> null);
        check("un même son partagé, un autre à côté", n1.equals("Kick.wav") && n2.equals(n1) && n3.equals("Kick 2.wav")
                && JossFolder.read(new File(sons, n1)).equals("A"), n1 + ", " + n2 + ", " + n3);
        String n4 = Sounds.place(b, "Snare", ".wav", sons, n -> n.equals("Snare.wav") ? PrepHarmony.md5(a) : null);
        check("nom déjà pris sur l'appareil", n4.equals("Snare 2.wav"), n4);
        // envoi : l'appareil a un autre « Kick », et le bon sous « Kick 3 »
        java.util.Map<String, String> dev = new java.util.HashMap<>();
        dev.put("Kick.wav", PrepHarmony.md5(b));
        dev.put("Kick 2.wav", "autre");
        dev.put("Kick 3.wav", PrepHarmony.md5(a));
        Sounds.Remote remote = ns -> { java.util.Map<String, String> o = new java.util.HashMap<>(dev); o.keySet().retainAll(ns); return o; };
        Song s = songWith(root, "X/un", "Kick.wav");
        boolean ch = Sounds.beforePush(s, sons, remote);
        check("envoi : le son de l'appareil n'est pas remplacé", ch && s.kit.samples[0].equals("Kick 3.wav")
                && JossFolder.read(new File(sons, "Kick 3.wav")).equals("A") && !Sounds.beforePush(s, sons, remote), s.kit.samples[0]);
        // réception : l'autre morceau d'ici garde son « Kick »
        songWith(root, "X/un", "Kick.wav");
        songWith(root, "X/deux", "Kick.wav", "Kick 2.wav");
        File bak = new File(root, "sauvegarde");
        java.util.Map<String, String> moved = Sounds.makeRoom(root, "Kick.wav", "nouveau", "X/un", bak);
        Song two = Song.fromJson(new org.json.JSONObject(JossFolder.read(new File(root, "Morceaux/X/deux.json"))));
        check("réception : les autres morceaux gardent leur son", moved.size() == 1 && moved.containsKey("X/deux")
                && JossFolder.read(new File(sons, two.kit.samples[0])).equals("A") && !two.kit.samples[0].equals("Kick.wav")
                && two.kit.samples[1].equals("Kick 2.wav") && new File(bak, "Morceaux/X/deux.json").isFile(), two.kit.samples[0]);
        // ancien nom repris d'un autre morceau
        sound(new File(sons, "03_Utopie - Clap Feel.wav"), "C");
        Song old = songWith(root, "X/trois", "03_Utopie - Clap Feel.wav", "Kick - doux.wav");
        sound(new File(sons, "Kick - doux.wav"), "D");
        Sounds.clean(old, new java.util.HashSet<>(), sons, n -> null, sons);
        check("nom du morceau enlevé, vrai nom gardé", old.kit.samples[0].equals("Clap Feel.wav")
                && old.kit.samples[1].equals("Kick - doux.wav") && new File(sons, "03_Utopie - Clap Feel.wav").isFile(), old.kit.samples[0]);
    }

    /** DrumSet : lecture du .zip, pads, instruments gardés et réunis, sauvegarde. */
    private static void drumset(File root) throws Exception {
        root.mkdirs();
        File wav = new File(root, "x.wav"), zip = new File(root, "Mon_Set.zip");
        writeTest(wav, false);
        String[] in = {"Mon Set/PAD1_Grosse_caisse.wav", "Mon Set/PAD2_Snare.wav", "Mon Set/pad 12 - Hihat Closed.wav",
                "Mon Set/lisezmoi.txt", "__MACOSX/Mon Set/._PAD3_X.wav", "../../PAD5_Conga Low.wav", "Mon Set/PAD40_Trop.wav"};
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(Files.newOutputStream(zip.toPath()))) {
            for (String n : in) {
                z.putNextEntry(new java.util.zip.ZipEntry(n));
                Files.copy(wav.toPath(), z);
                z.closeEntry();
            }
        }
        DrumSet d = DrumSet.read(zip);
        check("DrumSet lu", d.name.equals("Mon Set") && d.pads.keySet().toString().equals("[1, 2, 5, 12]")
                && d.pads.get(1).label.equals("Grosse caisse") && d.pads.get(12).label.equals("Hihat Closed")
                && d.ignored.size() == 2, d.pads.values() + " ; ignorés " + d.ignored);
        // un morceau : Kick, Snare et Snare 2 réunis, Conga, Cloche gardée (deux lignes)
        Song s = songWith(root, "X/un", "01_Truc - Kick.wav", "Snare.wav", "Snare Verb.wav", "Conga Low.wav", "Cloche.wav", "Cloche.wav");
        com.drumseq.app.Pattern p = new com.drumseq.app.Pattern();
        for (int r = 0; r < 6; r++) { p.cells[r][r] = 50 + r; p.levels[r] = -r; }
        p.cells[1][8] = 40;
        p.cells[2][8] = 90;
        s.sequences.add(p);
        s.arrangement.add(0);
        JossFolder f = new JossFolder(root);
        f.save("X/un", s);
        String before = JossFolder.read(f.songFile("X/un"));
        java.util.Map<String, Integer> to = new java.util.HashMap<>();
        for (java.util.Map.Entry<String, DrumSet.Old> e : DrumSet.instruments(java.util.Collections.singletonMap("X/un", s)).entrySet())
            to.put(e.getKey(), d.guess(e.getValue()));
        check("DrumSet : pads proposés", to.get("snare") == 2 && to.get("snare verb") == 2 && to.get("conga low") == 5
                && to.get("cloche") == 0 && to.get("kick") == 1, to.toString());
        File bak = PrepDrumSet.apply(f, d, java.util.Arrays.asList("X/un"), to, null);
        Song n = f.load("X/un");
        int[][] c = n.sequences.get(0).cells;
        int[] l = n.sequences.get(0).levels;
        check("DrumSet : chaque coup sur son pad", c[0][0] == 50 && c[1][1] == 51 && c[1][2] == 52 && c[1][8] == 90 && c[4][3] == 53
                && c[16][4] == 54 && c[17][5] == 55 && l[1] == 0 && l[16] == -4 && l[17] == -5, "");
        check("DrumSet : sons et noms", DrumSet.padOf(n.kit.samples[0]) == 1 && n.kit.samples[11].startsWith("Mon Set - PAD12_Hihat Closed.")
                && new File(f.sons(), n.kit.samples[11]).isFile() && n.kit.names[0].equals("Grosse caisse")
                && n.kit.samples[16].equals("Cloche.wav") && JossWin.sampleLabel(n.kit.samples[0], "").equals("Grosse caisse"), n.kit.samples[0]);
        check("DrumSet : version d'avant sauvegardée", before.equals(JossFolder.read(new File(bak, "Morceaux/X/un.json"))), "");
        d.close();
        // le même DrumSet remis : rien ne bouge
        String once = JossFolder.read(f.songFile("X/un"));
        DrumSet again = DrumSet.read(zip);
        to.clear();
        for (java.util.Map.Entry<String, DrumSet.Old> e : DrumSet.instruments(java.util.Collections.singletonMap("X/un", n)).entrySet())
            to.put(e.getKey(), again.guess(e.getValue()));
        PrepDrumSet.apply(f, again, java.util.Arrays.asList("X/un"), to, null);
        again.close();
        check("DrumSet remis : rien ne bouge", once.equals(JossFolder.read(f.songFile("X/un"))), "");
        String err = "";
        try { DrumSet.read(wav); } catch (Exception e) { err = e.getMessage(); }
        check("DrumSet : un fichier qui n'est pas un .zip est refusé", err.contains(".zip"), "");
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

    /** Un set dans un groupe de la MPC : places habituelles, même son = même pad, 64 pads au plus. */
    private static void testGroup() throws Exception {
        File dir = Files.createTempDirectory("ablejoss-groupe").toFile();
        try {
            JossFolder f = new JossFolder(dir);
            f.sons().mkdirs();
            Setlist sl = new Setlist();
            sl.name = "Set";
            java.util.Map<String, Song> songs = new java.util.LinkedHashMap<>();
            for (int k = 0; k < 3; k++) {
                Song s = new Song();
                Pattern q = new Pattern();
                for (int r = 0; r < Kit.SIZE; r++) {   // 1er pad commun, une autre snare au 3e morceau, le reste à chacun
                    String n = r == 0 ? "Kick.wav" : r == 1 ? (k == 2 ? "Snare live.wav" : "Snare.wav") : "Bruit " + k + "-" + r + ".wav";
                    Files.write(new File(f.sons(), n).toPath(), n.getBytes(StandardCharsets.UTF_8));
                    s.kit.samples[r] = n;
                    s.kit.names[r] = "x";
                    if (r < 12 || k > 0) q.cells[r][r] = 100;
                }
                s.sequences.add(q);
                sl.songs.add("Set/0" + (k + 1) + "_M" + k);
                songs.put("Set/0" + (k + 1) + "_M" + k, s);
            }
            StringBuilder bad = new StringBuilder();
            for (String t : new String[]{"Kick 707=A1", "BD01=A1", "Bassdrum 2=A1", "Grosse caisse=A1", "Kick 808=A14", "Snare 2=A2", "SD_606=A2", "Snare Verb=A15",
                    "Hihat Closed 707=A3", "CHH=A3", "HH fermé=A3", "HH OPEN=A4", "OH 909=A4", "Charley ouvert=A4", "CLAP3=A5", "Side Stick=A6", "Rim 808=A6",
                    "Tom 505 Low=A7", "Floor Tom=A7", "LowTom=A7", "Tom médium=A8", "Tom 505 Hi=A9", "Tom aigu=A9", "Crash 909=A10", "Ride Stick Edge=A11",
                    "Cowbell Hi 505=A12", "Claves=A13", "Tambo Bang=A16", "China=B1", "Ride Bell=B2", "Splash=B4", "Bongo Hi C78=B9", "Bongo Low C78=B10",
                    "Mid Conga=B11", "Hi Conga=B12", "Conga Low 505=B13", "Timbale=B14", "Lo Timbale=B15", "Agogo=B16", "fusil=", "Bass line HLM=", "Custom 3=", "Shaker="}) {
                int[] at = PrepGroup.places(t.substring(0, t.indexOf('=')));
                String got = at.length == 0 ? "" : PrepGroup.padName(at[0]);
                if (!got.equals(t.substring(t.indexOf('=') + 1))) bad.append(t).append(" → ").append(got).append(" ; ");
            }
            check("groupe : places classiques", bad.length() == 0, bad.toString());
            PrepGroup.Plan p = PrepGroup.plan(f, sl, songs, PrepGroup.fresh("Essai"));
            check("groupe : plus de 64 sons refusés", p.error != null, "");
            p.items.get(1).send = false;
            PrepGroup.place(p);
            boolean[] seen = new boolean[PrepGroup.PADS];
            boolean once = true;
            PrepGroup.Sound live = null;
            for (PrepGroup.Sound s : p.sounds) {
                once &= s.pad >= 0 && !seen[s.pad];
                if (s.pad >= 0) seen[s.pad] = true;
                if (s.label.equals("Snare live")) live = s;
            }
            check("groupe : un pad par son", p.error == null && once && p.sounds.get(0).pad == 0, p.sounds.size() + " sons");
            check("groupe : autre snare, on demande", live != null && live.asked && live.pad == 14, "");
            if (live != null) p.answers.put(live.key, PrepGroup.REPLACE);
            PrepGroup.place(p);
            boolean both = true;
            for (PrepGroup.Sound s : p.sounds) if (s.label.startsWith("Snare")) both &= s.pad == 1;
            check("groupe : une snare pour tous", both, "");
            check("groupe : titres sans numéro", p.items.get(0).title.equals("M0"), p.items.get(0).title);
        } finally {
            PrepDevice.deleteTree(dir);
        }
    }

    /** Un coup de tambour (WAV 16 bits mono), départ avancé de « skip » images. */
    private static void writeHit(File f, double gain, int skip, double pitch) throws Exception {
        int n = 20000;
        byte[] b = new byte[2 * (n - skip)];
        java.util.Random r = new java.util.Random(7);
        double[] x = new double[n];
        for (int i = 300; i < n; i++) x[i] = Math.exp(-i / 4000.0) * (0.8 * Math.sin(i * 0.02 * pitch) + 0.1 * r.nextGaussian());
        for (int i = skip; i < n; i++) {
            int v = (int) Math.round(Math.max(-1, Math.min(1, x[i] * gain)) * 32000);
            b[2 * (i - skip)] = (byte) v;
            b[2 * (i - skip) + 1] = (byte) (v >> 8);
        }
        javax.sound.sampled.AudioFormat af = new javax.sound.sampled.AudioFormat(44100, 16, 1, true, false);
        javax.sound.sampled.AudioSystem.write(new javax.sound.sampled.AudioInputStream(new java.io.ByteArrayInputStream(b), af, n - skip),
                javax.sound.sampled.AudioFileFormat.Type.WAVE, f);
    }

    /** Un morceau de la MPC → un projet Ableton : relu par le lecteur de projets Ableton de l'application. */
    private static void testLive() throws Exception {
        File dir = Files.createTempDirectory("ablejoss-live").toFile();
        try {
            File in = new File(dir, "export");
            new File(in, "Sons").mkdirs();
            for (String w : new String[]{"Drums A1.wav", "Basse scene 1.wav"}) Files.write(new File(in, "Sons/" + w).toPath(), new byte[44]);
            Files.write(new File(in, "morceau.txt").toPath(), String.join("\n", "JossLink export 1", "titre\tÉté & « fin »", "bpm\t97.5", "signature\t4\t4",
                    "scenes\t6", "memo\tCapo <5>", "enchaine\t0\t4\t1", "bloc\t0\t384", "bloc\t1\t384", "bloc\t0\t384", "pisteaudio\t0\t0",
                    "piste\t0\tDrums\t0\t0.64\t0\t1", "pad\t0\t0\tKick & co\tDrums A1.wav\t-3\t100\t48000\t0\t1",
                    "clip\t0\t0\t384\t24\tIntro", "note\t0\t24\t0\t100", "note\t32\t24\t0\t64", "clip\t0\t1\t384\t32\tSuite", "note\t0\t24\t0\t90",
                    "piste\t2\tBasse\t0\t0.3\t0\t0", "clip\t2\t0\t384\t24\tRiff", "note\t0\t48\t45\t100", "son\t2\t0\tBasse scene 1.wav\t0\t100\t48000",
                    "fin", "").getBytes(StandardCharsets.UTF_8));
            PrepLive.Piece p = PrepLive.read(in);
            File als = PrepLive.build(in, p, dir), again = PrepLive.build(in, p, dir);
            AlsProject a;
            try (java.io.InputStream is = new java.io.FileInputStream(als)) { a = AlsProject.read(is); }
            int notes = 0, clips = 0;
            for (AlsProject.Track t : a.tracks) for (java.util.List<AlsProject.Clip> l : java.util.Arrays.asList(t.session, t.arrangement))
                for (AlsProject.Clip c : l) { clips++; notes += c.notes.size(); }
            check("MPC → Ableton : tempo", Math.abs(a.tempoExact - 97.5) < 1e-6, String.valueOf(a.tempoExact));
            check("MPC → Ableton : clips et notes", clips == 8 && notes == 11, clips + " clips, " + notes + " notes");
            check("MPC → Ableton : un projet existant n'est pas touché", !als.equals(again) && als.isFile() && again.isFile(), again.getParentFile().getName());
        } finally {
            PrepDevice.deleteTree(dir);
        }
    }
}
