package com.drumseq.app;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Réglages d'une ligne mélodique (Basse ou Synthé) dans les instruments d'un morceau ou d'un pattern :
 * où elle joue (téléphone, MIDI, les deux), son canal MIDI, son niveau, et son son (JSON du synthé).
 * Fichier : « bassLine » / « synthLine » dans le kit.
 */
public class Line {
    public static final int OUT_PHONE = 0, OUT_MIDI = 1, OUT_BOTH = 2;
    public static final int LEVEL_MIN_DB = -24, LEVEL_MAX_DB = 6;

    public int out = OUT_PHONE;
    public int channel;
    public int levelDb;
    /** Son : réglages complets du synthé (JSON avec nom), vide = son par défaut. */
    public String patch = "";

    public Line(int channel) { this.channel = channel; }

    public boolean toPhone() { return out != OUT_MIDI; }

    public boolean toMidi() { return out != OUT_PHONE; }

    public Line copy() {
        Line l = new Line(channel);
        l.out = out;
        l.levelDb = levelDb;
        l.patch = patch;
        return l;
    }

    public boolean same(Line o) {
        return o != null && out == o.out && channel == o.channel && levelDb == o.levelDb && patch.equals(o.patch);
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("out", out);
        o.put("channel", channel);
        if (levelDb != 0) o.put("levelDb", levelDb);
        if (patch != null && !patch.isEmpty()) o.put("patch", new JSONObject(patch));
        return o;
    }

    public static Line fromJson(JSONObject o, int defChannel) {
        Line l = new Line(defChannel);
        if (o == null) return l;
        l.out = Kit.clamp(o.optInt("out", OUT_PHONE), 0, 2);
        l.channel = Kit.clamp(o.optInt("channel", defChannel), 1, 16);
        l.levelDb = Kit.clamp(o.optInt("levelDb", 0), LEVEL_MIN_DB, LEVEL_MAX_DB);
        JSONObject p = o.optJSONObject("patch");
        l.patch = p != null ? p.toString() : "";
        return l;
    }
}
