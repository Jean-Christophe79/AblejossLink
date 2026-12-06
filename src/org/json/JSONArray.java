package org.json;

import java.util.ArrayList;
import java.util.List;

/** Version Mac minimale de org.json.JSONArray. */
public class JSONArray {
    final List<Object> list = new ArrayList<>();

    public JSONArray() { }

    public JSONArray put(Object v) { list.add(v); return this; }
    public JSONArray put(int v) { list.add(v); return this; }
    public JSONArray put(long v) { list.add(v); return this; }
    public JSONArray put(double v) { list.add(v); return this; }
    public JSONArray put(boolean v) { list.add(v); return this; }

    public int length() { return list.size(); }

    public Object opt(int i) { return i >= 0 && i < list.size() ? list.get(i) : null; }

    public int optInt(int i) { return optInt(i, 0); }
    public int optInt(int i, int def) {
        Object v = opt(i);
        return v instanceof Number ? ((Number) v).intValue() : def;
    }

    public String optString(int i) { return optString(i, ""); }
    public String optString(int i, String def) {
        Object v = opt(i);
        return v == null ? def : v.toString();
    }

    public JSONObject optJSONObject(int i) {
        Object v = opt(i);
        return v instanceof JSONObject ? (JSONObject) v : null;
    }

    public JSONArray optJSONArray(int i) {
        Object v = opt(i);
        return v instanceof JSONArray ? (JSONArray) v : null;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        JSONObject.write(sb, this, 0, 0);
        return sb.toString();
    }
}
