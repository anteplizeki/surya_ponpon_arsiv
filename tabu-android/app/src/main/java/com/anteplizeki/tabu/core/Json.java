package com.anteplizeki.tabu.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Küçük JSON yazıcı + okuyucu. Dış bağımlılık istemediğimiz için elle yazıldı. */
public final class Json {

    private Json() {}

    // ----------------------------------------------------------------- yazma

    /** Sırası korunan JSON nesnesi. Değerler ham JSON parçası olarak tutulur. */
    public static final class Obj {
        private final StringBuilder sb = new StringBuilder("{");
        private boolean first = true;

        private Obj sep() {
            if (!first) sb.append(',');
            first = false;
            return this;
        }

        public Obj raw(String key, String rawJson) {
            sep().sb.append(str(key)).append(':').append(rawJson);
            return this;
        }

        public Obj put(String key, String value) { return raw(key, value == null ? "null" : str(value)); }
        public Obj put(String key, long value)   { return raw(key, Long.toString(value)); }
        public Obj put(String key, boolean value){ return raw(key, Boolean.toString(value)); }
        public Obj put(String key, Obj value)    { return raw(key, value == null ? "null" : value.toString()); }
        public Obj put(String key, Arr value)    { return raw(key, value == null ? "null" : value.toString()); }

        @Override public String toString() { return sb.toString() + "}"; }
    }

    /** JSON dizisi. */
    public static final class Arr {
        private final StringBuilder sb = new StringBuilder("[");
        private boolean first = true;

        private Arr sep() {
            if (!first) sb.append(',');
            first = false;
            return this;
        }

        public Arr raw(String rawJson) { sep().sb.append(rawJson); return this; }
        public Arr add(String value)   { return raw(value == null ? "null" : str(value)); }
        public Arr add(Obj value)      { return raw(value == null ? "null" : value.toString()); }

        @Override public String toString() { return sb.toString() + "]"; }
    }

    /** Bir metni JSON dizgisi olarak tırnaklar ve kaçışlar. */
    public static String str(String s) {
        if (s == null) return "null";
        StringBuilder out = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':  out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n");  break;
                case '\r': out.append("\\r");  break;
                case '\t': out.append("\\t");  break;
                case '\b': out.append("\\b");  break;
                case '\f': out.append("\\f");  break;
                default:
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
            }
        }
        return out.append('"').toString();
    }

    // ---------------------------------------------------------------- okuma

    /**
     * words.json'u okumaya yetecek kadar JSON ayrıştırıcı.
     * Nesne -> Map<String,Object>, dizi -> List<Object>, dizgi -> String,
     * sayı -> Double, true/false -> Boolean, null -> null.
     */
    public static Object parse(String text) {
        Parser p = new Parser(text);
        p.ws();
        Object value = p.value();
        p.ws();
        if (p.i < p.s.length()) throw new IllegalArgumentException("JSON sonunda fazlalık var: konum " + p.i);
        return value;
    }

    private static final class Parser {
        private final String s;
        private int i;

        Parser(String s) { this.s = s; }

        void ws() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }

        char peek() {
            if (i >= s.length()) throw new IllegalArgumentException("JSON beklenmedik yerde bitti");
            return s.charAt(i);
        }

        void expect(char c) {
            if (peek() != c) throw new IllegalArgumentException("'" + c + "' bekleniyordu, konum " + i);
            i++;
        }

        Object value() {
            char c = peek();
            switch (c) {
                case '{': return object();
                case '[': return array();
                case '"': return string();
                case 't': literal("true");  return Boolean.TRUE;
                case 'f': literal("false"); return Boolean.FALSE;
                case 'n': literal("null");  return null;
                default:  return number();
            }
        }

        void literal(String word) {
            if (!s.startsWith(word, i)) throw new IllegalArgumentException("'" + word + "' bekleniyordu, konum " + i);
            i += word.length();
        }

        Map<String, Object> object() {
            Map<String, Object> map = new LinkedHashMap<>();
            expect('{');
            ws();
            if (peek() == '}') { i++; return map; }
            while (true) {
                ws();
                String key = string();
                ws();
                expect(':');
                ws();
                map.put(key, value());
                ws();
                char c = peek();
                i++;
                if (c == '}') return map;
                if (c != ',') throw new IllegalArgumentException("',' veya '}' bekleniyordu, konum " + (i - 1));
            }
        }

        List<Object> array() {
            List<Object> list = new ArrayList<>();
            expect('[');
            ws();
            if (peek() == ']') { i++; return list; }
            while (true) {
                ws();
                list.add(value());
                ws();
                char c = peek();
                i++;
                if (c == ']') return list;
                if (c != ',') throw new IllegalArgumentException("',' veya ']' bekleniyordu, konum " + (i - 1));
            }
        }

        String string() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (true) {
                char c = peek();
                i++;
                if (c == '"') return out.toString();
                if (c != '\\') { out.append(c); continue; }
                char e = peek();
                i++;
                switch (e) {
                    case '"':  out.append('"');  break;
                    case '\\': out.append('\\'); break;
                    case '/':  out.append('/');  break;
                    case 'b':  out.append('\b'); break;
                    case 'f':  out.append('\f'); break;
                    case 'n':  out.append('\n'); break;
                    case 'r':  out.append('\r'); break;
                    case 't':  out.append('\t'); break;
                    case 'u':
                        out.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default: throw new IllegalArgumentException("Geçersiz kaçış: \\" + e);
                }
            }
        }

        Double number() {
            int start = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            if (start == i) throw new IllegalArgumentException("Sayı bekleniyordu, konum " + i);
            return Double.valueOf(s.substring(start, i));
        }
    }
}
