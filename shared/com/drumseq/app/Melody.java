package com.drumseq.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Ligne mélodique d'une séquence (Basse ou Synthé) : des notes posées sur la grille de la séquence.
 * Une note = pas de départ, longueur en pas, hauteur MIDI, vélocité, accent, slide.
 * La liste est remplacée d'un bloc à chaque modification : le séquenceur peut la lire pendant la lecture.
 *
 * Fichier : « bass » / « synth » dans la séquence, écrits seulement s'ils ont des notes :
 * [[pas, longueur, note, vélocité, drapeaux], …] — drapeaux : 1 = accent, 2 = slide.
 */
public class Melody {
    public static final int MAX_NOTES = 512;
    public static final int ACCENT = 1, SLIDE = 2;

    public static final class Note {
        public final int step, len, pitch, vel, flags;

        public Note(int step, int len, int pitch, int vel, int flags) {
            this.step = Kit.clamp(step, 0, Pattern.MAX_STEPS - 1);
            this.len = Kit.clamp(len, 1, Pattern.MAX_STEPS);
            this.pitch = Kit.clamp(pitch, 0, 127);
            this.vel = Kit.clamp(vel, 1, 127);
            this.flags = flags & 3;
        }

        public boolean accent() { return (flags & ACCENT) != 0; }

        public boolean slide() { return (flags & SLIDE) != 0; }

        public Note with(int step, int len, int pitch, int vel, int flags) {
            return new Note(step, len, pitch, vel, flags);
        }
    }

    private static final Note[] NONE = new Note[0];
    /** Notes triées par pas puis par hauteur. Ne jamais modifier le tableau : en mettre un nouveau. */
    public volatile Note[] notes = NONE;

    public boolean isEmpty() { return notes.length == 0; }

    public Melody copy() {
        Melody m = new Melody();
        m.notes = notes; // les notes sont immuables
        return m;
    }

    /** Remplace toutes les notes (triées ici). */
    public void set(java.util.List<Note> list) {
        Note[] a = list.toArray(new Note[0]);
        if (a.length > MAX_NOTES) a = java.util.Arrays.copyOf(a, MAX_NOTES);
        java.util.Arrays.sort(a, (x, y) -> x.step != y.step ? x.step - y.step : x.pitch - y.pitch);
        notes = a;
    }

    public java.util.List<Note> list() {
        return new java.util.ArrayList<>(java.util.Arrays.asList(notes));
    }

    /** Note qui sonne à ce pas et à cette hauteur (commencée avant ou ici), ou null. */
    public Note at(int step, int pitch) {
        for (Note n : notes) if (n.pitch == pitch && n.step <= step && step < n.step + n.len) return n;
        return null;
    }

    /**
     * Change de grille (from → to pas par temps) en gardant la place des notes dans le temps : début et fin
     * vont sur la case la plus proche. Même note au même pas : la plus forte reste. Même règle que la MPC
     * (regridMelody dans joss.cpp).
     */
    public void regrid(int from, int to) {
        if (from == to || isEmpty()) return;
        java.util.List<Note> out = new java.util.ArrayList<>();
        for (Note n : notes) {
            int k = (int) Math.round(n.step * (double) to / from);
            int end = (int) Math.round((n.step + n.len) * (double) to / from);
            if (k >= Pattern.MAX_STEPS) continue;
            Note nw = n.with(k, Math.max(1, end - k), n.pitch, n.vel, n.flags);
            int same = -1;
            for (int i = 0; i < out.size() && same < 0; i++)
                if (out.get(i).step == nw.step && out.get(i).pitch == nw.pitch) same = i;
            if (same < 0) out.add(nw);
            else if (nw.vel > out.get(same).vel) out.set(same, nw);
        }
        set(out);
    }

    public JSONArray toJson() throws JSONException {
        JSONArray a = new JSONArray();
        for (Note n : notes) {
            JSONArray o = new JSONArray();
            o.put(n.step);
            o.put(n.len);
            o.put(n.pitch);
            o.put(n.vel);
            o.put(n.flags);
            a.put(o);
        }
        return a;
    }

    public static Melody fromJson(JSONArray a) {
        Melody m = new Melody();
        if (a == null) return m;
        java.util.List<Note> l = new java.util.ArrayList<>();
        for (int i = 0; i < a.length() && i < MAX_NOTES; i++) {
            JSONArray o = a.optJSONArray(i);
            if (o == null || o.length() < 3) continue;
            l.add(new Note(o.optInt(0, 0), o.optInt(1, 1), o.optInt(2, 48),
                    o.optInt(3, Pattern.DEFAULT_VEL), o.optInt(4, 0)));
        }
        m.set(l);
        return m;
    }

    /** Écrit la ligne dans la séquence si elle a des notes. */
    static void put(JSONObject o, String key, Melody m) throws JSONException {
        if (m != null && !m.isEmpty()) o.put(key, m.toJson());
    }
}
