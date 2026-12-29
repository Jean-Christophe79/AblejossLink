package org.json;

import java.util.LinkedHashMap;
import java.util.Map;

/** Version Mac minimale de org.json.JSONObject : ce dont JossLink a besoin pour lire et écrire ses fichiers. */
public class JSONObject {
    final Map<String, Object> map = new LinkedHashMap<>();

    public JSONObject() { }

    /** Lit un objet JSON. */
    public JSONObject(String json) throws JSONException {
        Object v = new JSONParser(json).parseAll();
        if (!(v instanceof JSONObject)) throw new JSONException("JSON : un objet { … } est attendu");
        map.putAll(((JSONObject) v).map);
    }

    public JSONObject put(String k, Object v) throws JSONException {
        if (k == null) throw new JSONException("clé nulle");
        if (v == null) map.remove(k); else map.put(k, v);
        return this;
    }

    public JSONObject put(String k, int v) throws JSONException { return put(k, (Object) v); }
    public JSONObject put(String k, long v) throws JSONException { return put(k, (Object) v); }
    public JSONObject put(String k, double v) throws JSONException { return put(k, (Object) v); }
    public JSONObject put(String k, boolean v) throws JSONException { return put(k, (Object) v); }

    public Object opt(String k) { return map.get(k); }
    public boolean has(String k) { return map.containsKey(k); }
    public int length() { return map.size(); }

    public int optInt(String k) { return optInt(k, 0); }
    public int optInt(String k, int def) {
        Object v = map.get(k);
        if (v instanceof Number) return ((Number) v).intValue();
        try { return v instanceof String ? (int) Double.parseDouble((String) v) : def; } catch (NumberFormatException e) { return def; }
    }

    public long optLong(String k, long def) {
        Object v = map.get(k);
        if (v instanceof Number) return ((Number) v).longValue();
        try { return v instanceof String ? Long.parseLong((String) v) : def; } catch (NumberFormatException e) { return def; }
    }

    public boolean optBoolean(String k) { return optBoolean(k, false); }
    public boolean optBoolean(String k, boolean def) {
        Object v = map.get(k);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof String) return Boolean.parseBoolean((String) v);
        return def;
    }

    public String optString(String k) { return optString(k, ""); }
    public String optString(String k, String def) {
        Object v = map.get(k);
        return v == null ? def : v.toString();
    }

    public JSONArray optJSONArray(String k) {
        Object v = map.get(k);
        return v instanceof JSONArray ? (JSONArray) v : null;
    }

    public JSONObject optJSONObject(String k) {
        Object v = map.get(k);
        return v instanceof JSONObject ? (JSONObject) v : null;
    }

    @Override
    public String toString() { return toString(0); }

    public String toString(int indent) {
        StringBuilder sb = new StringBuilder();
        write(sb, this, indent, 0);
        return sb.toString();
    }

    static void write(StringBuilder sb, Object v, int indent, int level) {
        if (v instanceof JSONObject) {
            Map<String, Object> m = ((JSONObject) v).map;
            if (m.isEmpty()) { sb.append("{}"); return; }
            sb.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> e : m.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                newline(sb, indent, level + 1);
                quote(sb, e.getKey());
                sb.append(indent > 0 ? ": " : ":");
                write(sb, e.getValue(), indent, level + 1);
            }
            newline(sb, indent, level);
            sb.append('}');
        } else if (v instanceof JSONArray) {
            java.util.List<Object> l = ((JSONArray) v).list;
            if (l.isEmpty()) { sb.append("[]"); return; }
            sb.append('[');
            for (int i = 0; i < l.size(); i++) {
                if (i > 0) sb.append(',');
                newline(sb, indent, level + 1);
                write(sb, l.get(i), indent, level + 1);
            }
            newline(sb, indent, level);
            sb.append(']');
        } else if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) sb.append("null");
            else if (d == Math.rint(d) && Math.abs(d) < 1e15) sb.append((long) d);
            else sb.append(v.toString());
        } else if (v instanceof Boolean) {
            sb.append(v.toString());
        } else if (v == null) {
            sb.append("null");
        } else {
            quote(sb, v.toString());
        }
    }

    private static void newline(StringBuilder sb, int indent, int level) {
        if (indent <= 0) return;
        sb.append('\n');
        for (int i = 0; i < indent * level; i++) sb.append(' ');
    }

    static void quote(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
    }
}
