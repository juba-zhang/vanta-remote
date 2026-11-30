package com.vanta.remote.net;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 JSON 解析器：账号服务返回的都是扁平对象/数组，够用即可。
 * 支持 object / array / string / number / true / false / null，不支持注释与 NaN。
 */
public final class MiniJson {

    private final String s;
    private int i;

    private MiniJson(String s) {
        this.s = s;
    }

    public static Object parse(String text) {
        MiniJson p = new MiniJson(text == null ? "" : text);
        p.skipWs();
        Object v = p.value();
        p.skipWs();
        return v;
    }

    /** 解析失败返回 null，调用方按「空响应」处理。 */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        try {
            Object v = parse(text);
            return v instanceof Map ? (Map<String, Object>) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    public static String str(Map<String, Object> o, String key) {
        if (o == null) return "";
        Object v = o.get(key);
        return v == null ? "" : String.valueOf(v);
    }

    public static boolean bool(Map<String, Object> o, String key) {
        if (o == null) return false;
        Object v = o.get(key);
        if (v instanceof Boolean) return (Boolean) v;
        return "true".equals(String.valueOf(v));
    }

    public static int num(Map<String, Object> o, String key, int def) {
        if (o == null) return def;
        Object v = o.get(key);
        if (v instanceof Number) return ((Number) v).intValue();
        try {
            return Integer.parseInt(String.valueOf(v));
        } catch (Throwable t) {
            return def;
        }
    }

    public static long lng(Map<String, Object> o, String key, long def) {
        if (o == null) return def;
        Object v = o.get(key);
        if (v instanceof Number) return ((Number) v).longValue();
        try {
            return Long.parseLong(String.valueOf(v));
        } catch (Throwable t) {
            return def;
        }
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> list(Map<String, Object> o, String key) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (o == null) return out;
        Object v = o.get(key);
        if (v instanceof List) {
            for (Object e : (List<Object>) v) {
                if (e instanceof Map) out.add((Map<String, Object>) e);
            }
        }
        return out;
    }

    /* ------------------------------ 内部 ------------------------------ */

    private Object value() {
        char c = peek();
        switch (c) {
            case '{': return object();
            case '[': return array();
            case '"': return string();
            case 't': expect("true"); return Boolean.TRUE;
            case 'f': expect("false"); return Boolean.FALSE;
            case 'n': expect("null"); return null;
            default: return number();
        }
    }

    private Map<String, Object> object() {
        Map<String, Object> m = new LinkedHashMap<>();
        i++; // {
        skipWs();
        if (peek() == '}') { i++; return m; }
        while (true) {
            skipWs();
            String k = string();
            skipWs();
            i++; // :
            skipWs();
            m.put(k, value());
            skipWs();
            char c = s.charAt(i++);
            if (c == '}') break;
            if (c != ',') throw new IllegalStateException("JSON 对象格式错误 @" + i);
        }
        return m;
    }

    private List<Object> array() {
        List<Object> a = new ArrayList<>();
        i++; // [
        skipWs();
        if (peek() == ']') { i++; return a; }
        while (true) {
            skipWs();
            a.add(value());
            skipWs();
            char c = s.charAt(i++);
            if (c == ']') break;
            if (c != ',') throw new IllegalStateException("JSON 数组格式错误 @" + i);
        }
        return a;
    }

    private String string() {
        if (peek() != '"') throw new IllegalStateException("期望字符串 @" + i);
        i++;
        StringBuilder sb = new StringBuilder();
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '"') return sb.toString();
            if (c == '\\') {
                char e = s.charAt(i++);
                switch (e) {
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'u':
                        sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default: sb.append(e);
                }
            } else {
                sb.append(c);
            }
        }
        throw new IllegalStateException("字符串没有闭合");
    }

    private Object number() {
        int start = i;
        while (i < s.length()) {
            char c = s.charAt(i);
            if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') {
                i++;
            } else {
                break;
            }
        }
        String n = s.substring(start, i);
        if (n.isEmpty()) throw new IllegalStateException("非法数字 @" + start);
        if (n.indexOf('.') < 0 && n.indexOf('e') < 0 && n.indexOf('E') < 0) {
            try {
                return Long.parseLong(n);
            } catch (NumberFormatException ignored) {
            }
        }
        return Double.parseDouble(n);
    }

    private char peek() {
        if (i >= s.length()) throw new IllegalStateException("JSON 提前结束");
        return s.charAt(i);
    }

    private void skipWs() {
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') i++;
            else break;
        }
    }

    private void expect(String word) {
        if (!s.startsWith(word, i)) throw new IllegalStateException("期望 " + word + " @" + i);
        i += word.length();
    }
}
