package com.drumseq.app;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

/**
 * Un morceau fait sur la MPC → un projet Ableton Live 11 (ou plus récent).
 * La MPC range le morceau dans un dossier (export.cpp dans MPCSeq : morceau.txt + Sons/), copié ici puis converti :
 * batterie = Drum Rack avec un sample par pad ; basse et synthé = une piste de notes et une piste avec le son de la MPC.
 * Rien n'est modifié sur la MPC, et un projet Ableton existant n'est jamais touché.
 */
final class PrepLive {
    private PrepLive() { }

    static final int PPQ = 96, FIRST_NOTE = 36;
    private static final String WORK = "/data/mpcseq", OUT = WORK + "/Export";

    // ---------------------------------------------------------------- le morceau

    static final class Pad { int pad; String name, wav; double db; long frames; int sr; boolean choke, mono; }

    static final class Clip {
        int scene, len, grid;
        String name = "";
        final List<int[]> notes = new ArrayList<>();   // début, durée, hauteur, vélocité
        String wav;                                    // ce clip joué par la MPC
        double db;
        long frames;
        int sr;
    }

    static final class Track {
        int index;
        String name;
        double gain;
        boolean mute, kit;
        final List<Pad> pads = new ArrayList<>();
        final List<Clip> clips = new ArrayList<>();

        Clip clip(int scene) { for (Clip c : clips) if (c.scene == scene) return c; return null; }
    }

    static final class Audio { int tick; double db; String wav, name; long frames; int sr; }

    static final class Piece {
        String title = "", memo = "";
        double bpm = 120, lower, audioDb;
        int num = 4, den = 4, scenes = 1;
        boolean audioMute;
        final Map<Integer, int[]> follow = new TreeMap<>();   // scène → fois, suivante (-1 : stop)
        final List<int[]> blocks = new ArrayList<>();         // arrangement : scène, durée
        final List<Track> tracks = new ArrayList<>();
        final List<Audio> audio = new ArrayList<>();
        final List<String> missing = new ArrayList<>();

        Track track(int i) throws Exception { for (Track t : tracks) if (t.index == i) return t; throw new Exception("morceau exporté illisible"); }

        /** Scènes à écrire : jusqu'à la dernière qui sert. */
        int used() {
            int n = 1;
            for (Track t : tracks) for (Clip c : t.clips) n = Math.max(n, c.scene + 1);
            for (int[] b : blocks) n = Math.max(n, b[0] + 1);
            for (Map.Entry<Integer, int[]> e : follow.entrySet()) if (e.getKey() < n) n = Math.max(n, e.getValue()[1] + 1);
            return n;
        }

        int notes() { int n = 0; for (Track t : tracks) for (Clip c : t.clips) n += c.notes.size(); return n; }
    }

    static Piece read(File dir) throws Exception {
        Piece p = new Piece();
        List<String> lines = Files.readAllLines(new File(dir, "morceau.txt").toPath(), StandardCharsets.UTF_8);
        if (lines.isEmpty() || !lines.get(0).equals("JossLink export 1") || !lines.get(lines.size() - 1).equals("fin"))
            throw new Exception("le morceau est mal arrivé (réseau coupé ?)");
        Clip last = null;
        for (String l : lines) {
            String[] f = l.split("\t", -1);
            switch (f[0]) {
                case "titre": p.title = f[1]; break;
                case "bpm": p.bpm = Double.parseDouble(f[1]); break;
                case "signature": p.num = num(f[1]); p.den = num(f[2]); break;
                case "scenes": p.scenes = num(f[1]); break;
                case "memo": p.memo = f[1]; break;
                case "enchaine": p.follow.put(num(f[1]), new int[]{num(f[2]), num(f[3])}); break;
                case "bloc": p.blocks.add(new int[]{num(f[1]), num(f[2])}); break;
                case "pisteaudio": p.audioDb = Double.parseDouble(f[1]); p.audioMute = f[2].equals("1"); break;
                case "audio": {
                    Audio a = new Audio();
                    a.tick = num(f[1]); a.db = Double.parseDouble(f[2]); a.wav = f[3]; a.frames = Long.parseLong(f[4]); a.sr = num(f[5]); a.name = f[6];
                    p.audio.add(a);
                    break;
                }
                case "piste": {
                    Track t = new Track();
                    t.index = num(f[1]); t.name = f[2]; t.gain = Double.parseDouble(f[4]); t.mute = f[5].equals("1"); t.kit = f[6].equals("1");
                    p.tracks.add(t);
                    break;
                }
                case "pad": {
                    Pad a = new Pad();
                    a.pad = num(f[2]); a.name = f[3]; a.wav = f[4]; a.db = Double.parseDouble(f[5]); a.frames = Long.parseLong(f[6]); a.sr = num(f[7]); a.choke = f[8].equals("1"); a.mono = f[9].equals("1");
                    p.track(num(f[1])).pads.add(a);
                    break;
                }
                case "clip":
                    last = new Clip();
                    last.scene = num(f[2]); last.len = num(f[3]); last.grid = num(f[4]); last.name = f[5];
                    p.track(num(f[1])).clips.add(last);
                    break;
                case "note":
                    if (last != null) last.notes.add(new int[]{num(f[1]), num(f[2]), num(f[3]), num(f[4])});
                    break;
                case "son": {
                    Clip c = p.track(num(f[1])).clip(num(f[2]));
                    if (c == null) break;
                    c.wav = f[3]; c.db = Double.parseDouble(f[4]); c.frames = Long.parseLong(f[5]); c.sr = num(f[6]);
                    break;
                }
                case "baisse": p.lower = Double.parseDouble(f[1]); break;
                case "manque": p.missing.add(f[1]); break;
                default: break;
            }
        }
        return p;
    }

    private static int num(String s) { return Integer.parseInt(s.trim()); }

    // ---------------------------------------------------------------- le projet Ableton

    /**
     * Fabrique « <titre> Project » dans « parent », à partir du dossier exporté. Un projet du même nom reste tel quel :
     * le nouveau prend « (2) ». Rend le fichier .als.
     */
    static File build(File export, Piece p, File parent) throws Exception {
        String title = PrepExport.cleanName(p.title);
        if (title.isEmpty()) title = "Morceau";
        File dir = new File(parent, title + " Project");
        for (int i = 2; dir.exists(); i++) dir = new File(parent, title + " (" + i + ") Project");
        File tmp = new File(parent, "." + dir.getName() + ".en-cours");
        PrepDevice.deleteTree(tmp);
        try {
            File samples = new File(tmp, "Samples/Imported");
            if (!samples.mkdirs() || !new File(tmp, "Ableton Project Info").mkdir()) throw new Exception("impossible d'écrire dans « " + parent + " »");
            File[] wavs = new File(export, "Sons").listFiles((d, n) -> n.endsWith(".wav"));
            if (wavs != null) for (File w : wavs) Files.copy(w.toPath(), new File(samples, w.getName()).toPath());
            File[] src = export.listFiles((d, n) -> n.endsWith(".mpcseq"));
            if (src != null) for (File s : src) Files.copy(s.toPath(), new File(tmp, s.getName()).toPath());
            Document doc = document(p, samples, new File(dir, "Samples/Imported"));
            File als = new File(tmp, title + ".als");
            try (Writer w = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(new FileOutputStream(als)), StandardCharsets.UTF_8))) {
                w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
                xml(doc.getDocumentElement(), w, 0);
            }
            Files.move(tmp.toPath(), dir.toPath());   // apparaît d'un coup, complet
            return new File(dir, title + ".als");
        } finally {
            if (tmp.exists()) PrepDevice.deleteTree(tmp);
        }
    }

    /** La numérotation des réglages : Live veut un numéro différent pour chacun. */
    private static final class Ids { int next = 30000; }

    private static Document document(Piece p, File samples, File finalDir) throws Exception {
        Document doc;
        try (InputStream in = PrepLive.class.getResourceAsStream("/live11.xml")) {
            if (in == null) throw new Exception("modèle Ableton absent de l'application");
            doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in);
        }
        Element set = at(doc.getDocumentElement(), "LiveSet"), tracks = at(set, "Tracks");
        Element midi = at(tracks, "MidiTrack"), audio = at(tracks, "AudioTrack");
        tracks.removeChild(midi);
        tracks.removeChild(audio);
        Ids ids = new Ids();
        Build b = new Build(p, samples, finalDir, ids, midi, audio);
        final int n = p.used();
        List<Element> out = new ArrayList<>();
        final int[] colors = {1, 3, 5, 9};
        for (Track t : p.tracks) {
            int color = colors[t.index & 3];
            boolean sound = false;
            for (Clip c : t.clips) sound |= c.wav != null;
            out.add(b.notes(t, t.kit ? t.name : t.name + " (notes)", color, n));
            if (sound) out.add(b.sound(t, t.name + " (son MPC)", color, n));
        }
        if (!p.audio.isEmpty()) out.add(b.backing(10, n));
        for (int i = 0; i < out.size(); i++) {
            out.get(i).setAttribute("Id", String.valueOf(12 + i));
            tracks.appendChild(out.get(i));
        }
        // scènes, avec leur enchaînement
        Element scenes = at(set, "Scenes"), model = at(scenes, "Scene");
        scenes.removeChild(model);
        int sig = p.num - 1 + 99 * log2(p.den);
        for (int i = 0; i < n; i++) {
            Element s = (Element) model.cloneNode(true);
            s.setAttribute("Id", String.valueOf(i));
            val(s, "Tempo", str(p.bpm));
            val(s, "TimeSignatureId", String.valueOf(sig));
            int[] f = p.follow.get(i);
            if (f != null) {
                Element a = at(s, "FollowAction");
                val(a, "FollowActionEnabled", "true");
                val(a, "LoopIterations", String.valueOf(f[0]));
                int len = 0;
                for (Track t : p.tracks) { Clip c = t.clip(i); if (c != null) len = Math.max(len, c.len); }
                val(a, "FollowTime", str((len == 0 ? 4 * PPQ : len) * f[0] / (double) PPQ));
                val(a, "FollowActionA", String.valueOf(action(i, f[1], n)));
                val(a, "JumpIndexA", String.valueOf(f[1] + 1));
            }
            scenes.appendChild(s);
        }
        // tempo, signature, petite note de concert
        Element master = at(set, "MasterTrack");
        Element tempo = at(master, "DeviceChain/Mixer/Tempo"), ts = at(master, "DeviceChain/Mixer/TimeSignature");
        val(tempo, "Manual", str(p.bpm));
        val(ts, "Manual", String.valueOf(sig));
        for (Element e : all(master, "FloatEvent")) e.setAttribute("Value", str(p.bpm));
        for (Element e : all(master, "EnumEvent")) e.setAttribute("Value", String.valueOf(sig));
        val(set, "Annotation", p.memo);
        val(set, "NextPointeeId", String.valueOf(ids.next + 1));
        return doc;
    }

    /** L'action de Live qui mène de la scène « from » à « to » (-1 : stop). */
    static int action(int from, int to, int scenes) {
        if (to < 0) return AlsProject.FA_STOP;
        if (to == from) return AlsProject.FA_AGAIN;
        if (to == from + 1) return AlsProject.FA_NEXT;
        if (to == from - 1) return AlsProject.FA_PREV;
        if (to == 0) return AlsProject.FA_FIRST;
        if (to == scenes - 1) return AlsProject.FA_LAST;
        return AlsProject.FA_JUMP;
    }

    private static int log2(int v) { return 31 - Integer.numberOfLeadingZeros(Math.max(1, v)); }

    private static final class Build {
        final Piece p;
        final File samples, finalDir;
        final Ids ids;
        final Element midi, audio, midiClip, audioClip;

        Build(Piece p, File samples, File finalDir, Ids ids, Element midi, Element audio) throws Exception {
            this.p = p; this.samples = samples; this.finalDir = finalDir; this.ids = ids; this.midi = midi; this.audio = audio;
            midiClip = take(midi, "MidiClip");
            audioClip = take(audio, "AudioClip");
        }

        private static Element take(Element track, String tag) throws Exception {
            Element c = all(track, tag).get(0);
            c.getParentNode().removeChild(c);
            return c;
        }

        /** Une piste vide, avec sa case par scène. */
        private Element track(Element model, String name, int color, double gain, boolean mute, int scenes) throws Exception {
            Element t = (Element) model.cloneNode(true);
            val(at(t, "Name"), "EffectiveName", name);
            val(at(t, "Name"), "UserName", name);
            val(t, "Color", String.valueOf(color));
            Element mixer = at(t, "DeviceChain/Mixer");
            val(at(mixer, "Volume"), "Manual", str(Math.max(0.0003162277571, Math.min(1.99526238, gain * Math.pow(10, p.lower / 20)))));
            val(at(mixer, "Speaker"), "Manual", String.valueOf(!mute));
            for (String seq : new String[]{"MainSequencer", "FreezeSequencer"}) {
                Element list = at(t, "DeviceChain/" + seq + "/ClipSlotList"), slot = at(list, "ClipSlot");
                for (int i = 1; i < scenes; i++) {
                    Element s = (Element) slot.cloneNode(true);
                    s.setAttribute("Id", String.valueOf(i));
                    list.appendChild(s);
                }
            }
            return t;
        }

        /** Un numéro neuf pour chaque réglage de la piste. */
        private Element number(Element t) {
            NodeWalk.each(t, e -> {
                String g = e.getTagName();
                if (e.hasAttribute("Id") && (g.endsWith("Target") || g.equals("Pointee") || g.startsWith("ControllerTargets.")))
                    e.setAttribute("Id", String.valueOf(ids.next++));
            });
            return t;
        }

        private Element slot(Element t, int scene) throws Exception {
            for (Element s : children(at(t, "DeviceChain/MainSequencer/ClipSlotList")))
                if (s.getAttribute("Id").equals(String.valueOf(scene))) return at(s, "ClipSlot/Value");
            throw new Exception("scène " + (scene + 1) + " absente");
        }

        /** Place un clip dans sa scène, et dans l'arrangement à chaque passage de cette scène. */
        private void put(Element t, int scene, Element clip, String events) throws Exception {
            slot(t, scene).appendChild(clip);
            Element ev = at(t, "DeviceChain/MainSequencer/" + events + "/ArrangerAutomation/Events");
            int at = 0, id = children(ev).size();
            for (int[] b : p.blocks) {
                if (b[0] == scene) {
                    Element c = (Element) clip.cloneNode(true);
                    c.setAttribute("Id", String.valueOf(id++));
                    c.setAttribute("Time", beats(at));
                    val(c, "CurrentStart", beats(at));
                    val(c, "CurrentEnd", beats(at + b[1]));
                    ev.appendChild(c);
                }
                at += b[1];
            }
        }

        /** Dans l'ordre du temps, comme Live les écrit. */
        private void sort(Element t, String events) throws Exception {
            Element ev = at(t, "DeviceChain/MainSequencer/" + events + "/ArrangerAutomation/Events");
            List<Element> l = children(ev);
            l.sort(java.util.Comparator.comparingDouble(e -> Double.parseDouble(e.getAttribute("Time"))));
            for (int i = 0; i < l.size(); i++) { l.get(i).setAttribute("Id", String.valueOf(i)); ev.appendChild(l.get(i)); }
        }

        private void frame(Element c, String name, int color, int len, boolean loop) throws Exception {
            String end = beats(len);
            c.setAttribute("Id", "0");
            c.setAttribute("Time", "0");
            val(c, "CurrentStart", "0");
            val(c, "CurrentEnd", end);
            Element l = at(c, "Loop");
            for (String k : new String[]{"LoopStart", "StartRelative", "HiddenLoopStart"}) val(l, k, "0");
            for (String k : new String[]{"LoopEnd", "OutMarker", "HiddenLoopEnd"}) val(l, k, end);
            val(l, "LoopOn", String.valueOf(loop));
            val(c, "Name", name);
            val(c, "Color", String.valueOf(color));
            for (Element s : all(c, "RemoteableTimeSignature")) { val(s, "Numerator", String.valueOf(p.num)); val(s, "Denominator", String.valueOf(p.den)); }
            val(at(c, "ScrollerTimePreserver"), "RightTime", end);
        }

        Element notes(Track t, String name, int color, int scenes) throws Exception {
            Element e = track(midi, name, color, t.gain, t.mute, scenes);
            Element rack = at(e, "DeviceChain/DeviceChain/Devices/DrumGroupDevice");
            if (t.kit && !t.pads.isEmpty()) rack(rack, t);
            else rack.getParentNode().removeChild(rack);
            for (Clip c : t.clips) {
                Element m = (Element) midiClip.cloneNode(true);
                frame(m, c.name, color, c.len, true);
                Element keys = at(m, "Notes/KeyTracks");
                Map<Integer, List<int[]>> by = new TreeMap<>();
                for (int[] n : c.notes) by.computeIfAbsent(n[2] + (t.kit ? FIRST_NOTE : 0), k -> new ArrayList<>()).add(n);
                int id = 1, k = 0;
                for (Map.Entry<Integer, List<int[]>> x : by.entrySet()) {
                    List<int[]> l = x.getValue();
                    l.sort(java.util.Comparator.comparingInt(n -> n[0]));
                    Element key = child(keys, "KeyTrack"), list = child(key, "Notes");
                    key.setAttribute("Id", String.valueOf(k++));
                    for (int i = 0; i < l.size(); i++) {
                        int[] n = l.get(i);
                        if (i > 0 && l.get(i - 1)[0] == n[0]) continue;   // deux fois la même note au même moment
                        int len = i + 1 < l.size() && l.get(i + 1)[0] > n[0] ? Math.min(n[1], l.get(i + 1)[0] - n[0]) : n[1];
                        Element v = child(list, "MidiNoteEvent");
                        v.setAttribute("Time", beats(n[0]));
                        v.setAttribute("Duration", beats(len));
                        v.setAttribute("Velocity", String.valueOf(n[3]));
                        v.setAttribute("VelocityDeviation", "0");
                        v.setAttribute("OffVelocity", "64");
                        v.setAttribute("Probability", "1");
                        v.setAttribute("IsEnabled", "true");
                        v.setAttribute("NoteId", String.valueOf(id++));
                    }
                    child(key, "MidiKey").setAttribute("Value", String.valueOf(x.getKey()));
                }
                val(at(m, "Notes/NoteIdGenerator"), "NextId", String.valueOf(id));
                grid(m, c.grid);
                put(e, c.scene, m, "ClipTimeable");
            }
            sort(e, "ClipTimeable");
            return number(e);
        }

        /** La grille du clip : doubles croches, ou triolets. */
        private void grid(Element clip, int ticks) throws Exception {
            Element g = at(clip, "Grid");
            int d = ticks == PPQ / 3 ? 8 : ticks == PPQ / 12 ? 32 : 16;
            val(g, "FixedDenominator", String.valueOf(d));
            val(g, "Ntoles", ticks == PPQ / 4 ? "2" : "3");
        }

        private void rack(Element rack, Track t) throws Exception {
            Element list = at(rack, "Branches"), model = at(list, "DrumBranch");
            list.removeChild(model);
            int i = 0;
            for (Pad a : t.pads) {
                Element b = (Element) model.cloneNode(true);
                b.setAttribute("Id", String.valueOf(i++));
                val(at(b, "Name"), "EffectiveName", a.name);
                val(at(b, "Name"), "UserName", a.name);
                Element info = at(b, "BranchInfo");
                val(info, "ReceivingNote", String.valueOf(128 - FIRST_NOTE - a.pad));
                val(info, "ChokeGroup", a.choke ? "1" : "0");
                Element voices = all(b, "Globals").get(0);
                val(voices, "NumVoices", a.mono ? "0" : "3");   // 1 voix, ou 4 comme la MPC
                val(voices, "RetriggerMode", String.valueOf(a.mono));
                Element part = all(b, "MultiSamplePart").get(0);
                val(part, "Name", a.name);
                String end = String.valueOf(Math.max(1, a.frames - 1));
                val(part, "SampleStart", "0");
                val(part, "SampleEnd", end);
                for (String k : new String[]{"SustainLoop", "ReleaseLoop"}) { val(at(part, k), "Start", "0"); val(at(part, k), "End", end); }
                ref(at(part, "SampleRef"), a.wav, a.frames, a.sr);
                Element vol = at(all(b, "VolumeAndPan").get(0), "Volume");
                val(vol, "Manual", str(Math.max(-36, Math.min(36, a.db))));
                list.appendChild(b);
            }
        }

        private void ref(Element r, String wav, long frames, int sr) throws Exception {
            File here = new File(samples, wav);
            if (!here.isFile()) throw new Exception("son absent : " + wav);
            Element f = at(r, "FileRef");
            val(f, "RelativePathType", "3");
            val(f, "RelativePath", "Samples/Imported/" + wav);
            val(f, "Path", new File(finalDir, wav).getAbsolutePath());
            val(f, "Type", "2");
            val(f, "OriginalFileSize", String.valueOf(here.length()));
            val(f, "OriginalCrc", "0");
            val(r, "LastModDate", String.valueOf(here.lastModified() / 1000));
            val(r, "DefaultDuration", String.valueOf(frames));
            val(r, "DefaultSampleRate", String.valueOf(sr));
        }

        private Element audioClip(String name, int color, int len, boolean loop, String wav, double db, long frames, int sr, int warp) throws Exception {
            Element c = (Element) audioClip.cloneNode(true);
            frame(c, name, color, len, loop);
            ref(at(c, "SampleRef"), wav, frames, sr);
            val(c, "SampleVolume", str(Math.min(15.8, Math.pow(10, db / 20))));
            val(c, "WarpMode", String.valueOf(warp));
            for (Element w : all(c, "WarpMarker")) {
                double b = Double.parseDouble(w.getAttribute("BeatTime"));
                w.setAttribute("SecTime", str(b * 60 / p.bpm));   // calé sur le tempo du morceau : rien n'est étiré
            }
            return c;
        }

        /** Les clips tels que la MPC les joue. Pour une batterie, piste coupée : elle sert de modèle pour les effets. */
        Element sound(Track t, String name, int color, int scenes) throws Exception {
            Element e = track(audio, name, color, t.gain, t.mute || t.kit, scenes);
            for (Clip c : t.clips) if (c.wav != null) put(e, c.scene, audioClip(c.name, color, c.len, true, c.wav, c.db, c.frames, c.sr, 1), "Sample");
            sort(e, "Sample");
            return number(e);
        }

        /** La piste audio du morceau (effets, fond) : dans l'arrangement, à sa place. */
        Element backing(int color, int scenes) throws Exception {
            Element e = track(audio, "Audio", color, Math.pow(10, p.audioDb / 20), p.audioMute, scenes);
            Element ev = at(e, "DeviceChain/MainSequencer/Sample/ArrangerAutomation/Events");
            for (Audio a : p.audio) {
                int len = Math.max(1, (int) Math.round(a.frames / (double) a.sr * p.bpm / 60 * PPQ));
                Element c = audioClip(a.name, color, len, false, a.wav, a.db, a.frames, a.sr, 0);
                c.setAttribute("Time", beats(a.tick));
                val(c, "CurrentStart", beats(a.tick));
                val(c, "CurrentEnd", beats(a.tick + len));
                ev.appendChild(c);
            }
            sort(e, "Sample");
            return number(e);
        }
    }

    // ---------------------------------------------------------------- XML

    private interface NodeWalk {
        void on(Element e);
        static void each(Element e, NodeWalk w) { w.on(e); for (Element c : children(e)) each(c, w); }
    }

    private static List<Element> children(Element e) {
        List<Element> l = new ArrayList<>();
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) if (n instanceof Element) l.add((Element) n);
        return l;
    }

    private static List<Element> all(Element e, String tag) {
        List<Element> l = new ArrayList<>();
        NodeWalk.each(e, x -> { if (x != e && x.getTagName().equals(tag)) l.add(x); });
        return l;
    }

    private static Element at(Element e, String path) throws Exception {
        for (String s : path.split("/")) {
            Element f = null;
            for (Element c : children(e)) if (c.getTagName().equals(s)) { f = c; break; }
            if (f == null) throw new Exception("modèle Ableton incomplet : " + s + " (" + path + ")");
            e = f;
        }
        return e;
    }

    private static Element child(Element e, String tag) {
        Element c = e.getOwnerDocument().createElement(tag);
        e.appendChild(c);
        return c;
    }

    private static void val(Element e, String path, String v) throws Exception { at(e, path).setAttribute("Value", v); }

    private static String beats(int ticks) { return str(ticks / (double) PPQ); }

    static String str(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e9) return String.valueOf((long) v);
        return new java.math.BigDecimal(v).round(new java.math.MathContext(15)).stripTrailingZeros().toPlainString();
    }

    private static void xml(Element e, Writer w, int depth) throws Exception {
        for (int i = 0; i < depth; i++) w.write('\t');
        w.write('<');
        w.write(e.getTagName());
        NamedNodeMap a = e.getAttributes();
        for (int i = 0; i < a.getLength(); i++) {
            w.write(' ');
            w.write(a.item(i).getNodeName());
            w.write("=\"");
            w.write(escape(a.item(i).getNodeValue()));
            w.write('"');
        }
        List<Element> l = children(e);
        if (l.isEmpty()) { w.write(" />\n"); return; }
        w.write(">\n");
        for (Element c : l) xml(c, w, depth + 1);
        for (int i = 0; i < depth; i++) w.write('\t');
        w.write("</" + e.getTagName() + ">\n");
    }

    private static String escape(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '&') b.append("&amp;");
            else if (c == '<') b.append("&lt;");
            else if (c == '>') b.append("&gt;");
            else if (c == '"') b.append("&quot;");
            else if (c >= ' ') b.append(c);
        }
        return b.toString();
    }

    // ---------------------------------------------------------------- la MPC

    /** Les morceaux de la MPC, comme l'appli les nomme : « Titre », « Dossier/Titre », « @Groupe/Titre ». Null : version trop ancienne. */
    static List<String> songs(String serial) throws Exception {
        // Une version qui ne connaît pas l'export lancerait l'appli une deuxième fois : on regarde avant.
        String r = PrepSend.mpc(serial, 30, "cd " + WORK + " && grep -q -e --exporter mpcseq && echo oui; true", null);
        if (!r.contains("oui")) return null;
        List<String> own = new ArrayList<>(), joss = new ArrayList<>(), grp = new ArrayList<>();
        for (String l : PrepSend.mpc(serial, 30, "cd " + WORK + "; find Projets Groupes -name '*.mpcseq' 2>/dev/null; true", null).split("\n")) {
            if (!l.endsWith(".mpcseq") || l.contains("/.")) continue;
            String n = l.substring(l.indexOf('/') + 1, l.length() - 7);
            int m = n.indexOf("/Morceaux/");
            if (l.startsWith("Groupes/") && m > 0) grp.add("@" + n.substring(0, m) + n.substring(m + 9));
            else if (l.startsWith("Projets/")) (n.startsWith("JossLink/") ? joss : own).add(n);
        }
        java.text.Collator c = java.text.Collator.getInstance(Locale.FRENCH);
        List<String> out = new ArrayList<>();
        for (List<String> l : List.of(own, grp, joss)) { l.sort(c); out.addAll(l); }
        return out;
    }

    /** Le morceau, tel que rangé sur la MPC, converti dans « parent ». */
    static Object[] fetch(String serial, String name, File parent, java.util.function.Consumer<String> progress) throws Exception {
        File tmp = Files.createTempDirectory("ablejoss-live").toFile(), tar = File.createTempFile("ablejoss-live", ".tar");
        String dir = OUT + "/" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date());
        try {
            progress.accept("La MPC prépare « " + title(name) + " » et enregistre ses sons…");
            PrepSend.mpc(serial, 900, "cd " + WORK + " && r=$(./mpcseq --exporter " + PrepSend.q(name) + " " + dir
                    + " 2>/dev/null); [ \"$r\" = ok ] || { echo \"${r:-export impossible}\" >&2; exit 1; }", null);
            progress.accept("Copie sur " + Os.THE + "…");
            PrepSend.mpcTo(serial, 1800, "tar cf - -C " + dir + " .", tar);
            Process x = new ProcessBuilder("tar", "xf", tar.getAbsolutePath(), "-C", tmp.getAbsolutePath()).redirectErrorStream(true).start();
            if (!x.waitFor(600, TimeUnit.SECONDS) || x.exitValue() != 0) throw new Exception("copie du morceau impossible");
            progress.accept("Création du projet Ableton…");
            Piece p = read(tmp);
            return new Object[]{build(tmp, p, parent), p};
        } finally {
            try { PrepSend.mpc(serial, 60, "rm -rf " + dir + "; rmdir " + OUT + " 2>/dev/null; true", null); } catch (Exception ignored) { }
            PrepDevice.deleteTree(tmp);
            tar.delete();
        }
    }

    static String title(String name) { return name.substring(name.lastIndexOf('/') + 1); }
}
