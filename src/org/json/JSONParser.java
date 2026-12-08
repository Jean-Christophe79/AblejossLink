package org.json;

/** Lecture d'un texte JSON (objets, tableaux, chaînes, nombres, true / false / null). */
final class JSONParser {
    private final String t;
    private int i;

    JSONParser(String text) { t = text; }

    Object parseAll() throws JSONException {
        Object v = value();
        skip();
        if (i < t.length()) throw err("texte en trop");
        return v;
    }

    private JSONException err(String what) { return new JSONException("JSON illisible (" + what + ", position " + i + ")"); }

    private void skip() {
        while (i < t.length() && Character.isWhitespace(t.charAt(i))) i++;
    }

    private Object value() throws JSONException {
        skip();
        if (i >= t.length()) throw err("fin inattendue");
        char c = t.charAt(i);
        if (c == '{') return object();
        if (c == '[') return array();
        if (c == '"') return string();
        if (t.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
        if (t.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
        if (t.startsWith("null", i)) { i += 4; return null; }
        return number();
    }

    private JSONObject object() throws JSONException {
        JSONObject o = new JSONObject();
        i++; // {
        skip();
        if (i < t.length() && t.charAt(i) == '}') { i++; return o; }
        while (true) {
            skip();
            if (i >= t.length() || t.charAt(i) != '"') throw err("clé attendue");
            String k = string();
            skip();
            if (i >= t.length() || t.charAt(i) != ':') throw err("« : » attendu");
            i++;
            Object v = value();
            if (v != null) o.map.put(k, v);
            skip();
            if (i >= t.length()) throw err("fin inattendue");
            char c = t.charAt(i++);
            if (c == '}') return o;
            if (c != ',') throw err("« , » attendu");
        }
    }

    private JSONArray array() throws JSONException {
        JSONArray a = new JSONArray();
        i++; // [
        skip();
        if (i < t.length() && t.charAt(i) == ']') { i++; return a; }
        while (true) {
            a.list.add(value());
            skip();
            if (i >= t.length()) throw err("fin inattendue");
            char c = t.charAt(i++);
            if (c == ']') return a;
            if (c != ',') throw err("« , » attendu");
        }
    }

    private String string() throws JSONException {
        StringBuilder b = new StringBuilder();
        i++; // "
        while (i < t.length()) {
            char c = t.charAt(i++);
            if (c == '"') return b.toString();
            if (c != '\\') { b.append(c); continue; }
            if (i >= t.length()) break;
            char e = t.charAt(i++);
            switch (e) {
                case 'n': b.append('\n'); break;
                case 't': b.append('\t'); break;
                case 'r': b.append('\r'); break;
                case 'b': b.append('\b'); break;
                case 'f': b.append('\f'); break;
                case 'u':
                    if (i + 4 > t.length()) throw err("\\u incomplet");
                    b.append((char) Integer.parseInt(t.substring(i, i + 4), 16));
                    i += 4;
                    break;
                default: b.append(e); // " \ /
            }
        }
        throw err("chaîne non fermée");
    }

    private Object number() throws JSONException {
        int s = i;
        while (i < t.length() && "+-0123456789.eE".indexOf(t.charAt(i)) >= 0) i++;
        String n = t.substring(s, i);
        if (n.isEmpty()) throw err("valeur attendue");
        try {
            if (n.indexOf('.') < 0 && n.indexOf('e') < 0 && n.indexOf('E') < 0) {
                long l = Long.parseLong(n);
                if (l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE) return (int) l;
                return l;
            }
            return Double.parseDouble(n);
        } catch (NumberFormatException e) {
            throw err("nombre « " + n + " »");
        }
    }
}
