package com.htmlcraft.api.binding;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 2.0-M3 最小脚本 DSL（Mustache 子集）：{{var}}、{{obj.field}}、{{#if cond}}...{{else}}...{{/if}}、
 * {{#each list}}...{{/each}}。条件支持 == != &gt; &lt; 与变量真值。
 */
public final class MustacheLite {
    private static final Pattern VAR = Pattern.compile("\\{\\{\\s*([\\w.]+)\\s*\\}\\}");
    private static final Pattern IF = Pattern.compile("\\{\\{\\s*#if\\s+([^}]+?)\\s*\\}\\}");
    private static final Pattern EACH = Pattern.compile("\\{\\{\\s*#each\\s+([^}]+?)\\s*\\}\\}");

    private MustacheLite() {
    }

    public static String render(String template, Map<String, ?> data) {
        if (template == null || template.isEmpty()) return "";
        Map<String, Object> scope = data == null ? new HashMap<>() : new HashMap<>(data);
        return renderSection(template, scope);
    }

    private static String renderSection(String template, Map<String, Object> data) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < template.length()) {
            Matcher ifm = IF.matcher(template);
            Matcher eachm = EACH.matcher(template);
            int ifOpen = ifm.find(i) ? ifm.start() : -1;
            int eachOpen = eachm.find(i) ? eachm.start() : -1;
            if (ifOpen < 0 && eachOpen < 0) {
                out.append(replaceVars(template.substring(i), data));
                break;
            }
            boolean isIf = ifOpen >= 0 && (eachOpen < 0 || ifOpen <= eachOpen);
            int open = isIf ? ifOpen : eachOpen;
            out.append(replaceVars(template.substring(i, open), data));
            int tagEnd = template.indexOf("}}", open);
            if (tagEnd < 0) {
                out.append(replaceVars(template.substring(open), data));
                break;
            }
            String tag = template.substring(open + 3, tagEnd).trim();
            String kind = tag.split("\\s+", 2)[0];
            String arg = tag.length() > kind.length() ? tag.substring(kind.length()).trim() : "";
            String closeTag = "{{/" + kind + "}}";
            int close = template.indexOf(closeTag, tagEnd + 2);
            if (close < 0) {
                out.append(replaceVars(template.substring(open), data));
                break;
            }
            String body = template.substring(tagEnd + 2, close);
            if ("if".equals(kind)) {
                boolean cond = eval(arg, data);
                int elseIdx = body.indexOf("{{else}}");
                String thenPart = elseIdx >= 0 ? body.substring(0, elseIdx) : body;
                String elsePart = elseIdx >= 0 ? body.substring(elseIdx + 8) : "";
                out.append(renderSection(cond ? thenPart : elsePart, data));
            } else {
                Object list = resolve(arg, data);
                if (list instanceof Iterable<?> iterable) {
                    for (Object item : iterable) {
                        Map<String, Object> scope = new HashMap<>(data);
                        if (item instanceof Map<?, ?> map) {
                            for (Map.Entry<?, ?> e : map.entrySet()) {
                                scope.put(String.valueOf(e.getKey()), e.getValue());
                            }
                        }
                        scope.put("this", item);
                        out.append(renderSection(body, scope));
                    }
                }
            }
            i = close + closeTag.length();
        }
        return out.toString();
    }

    private static String replaceVars(String text, Map<String, Object> data) {
        Matcher m = VAR.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            Object value = resolve(m.group(1), data);
            m.appendReplacement(sb, Matcher.quoteReplacement(value == null ? "" : escapeHtml(String.valueOf(value))));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static boolean eval(String expr, Map<String, Object> data) {
        String e = expr.trim();
        for (String op : new String[]{"==", "!=", ">=", "<=", ">", "<"}) {
            int idx = e.indexOf(op);
            if (idx > 0) {
                String left = e.substring(0, idx).trim();
                String right = e.substring(idx + op.length()).trim();
                Object l = resolve(left, data);
                Object r = resolve(right, data);
                double ln = toNumber(l);
                double rn = toNumber(r);
                return switch (op) {
                    case "==" -> equalsValue(l, r);
                    case "!=" -> !equalsValue(l, r);
                    case ">" -> ln > rn;
                    case "<" -> ln < rn;
                    case ">=" -> ln >= rn;
                    default -> ln <= rn;
                };
            }
        }
        if (e.startsWith("!")) return !eval(e.substring(1), data);
        Object v = resolve(e, data);
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.doubleValue() != 0;
        return !String.valueOf(v).isEmpty();
    }

    private static Object resolve(String path, Map<String, Object> data) {
        if (path == null || path.isEmpty()) return null;
        String p = path.trim();
        if (p.startsWith("'") && p.endsWith("'") && p.length() >= 2) return p.substring(1, p.length() - 1);
        if (p.startsWith("\"") && p.endsWith("\"") && p.length() >= 2) return p.substring(1, p.length() - 1);
        if (isNumber(p)) return Double.parseDouble(p);
        Object current = data.get(p);
        if (current != null || data.containsKey(p)) return current;
        int dot = p.indexOf('.');
        if (dot > 0) {
            Object base = data.get(p.substring(0, dot));
            if (base instanceof Map<?, ?> map) return map.get(p.substring(dot + 1));
        }
        return null;
    }

    private static boolean equalsValue(Object l, Object r) {
        if (l == null || r == null) return l == r;
        boolean lNum = l instanceof Number;
        boolean rNum = r instanceof Number;
        if (!lNum) lNum = isNumber(String.valueOf(l));
        if (!rNum) rNum = isNumber(String.valueOf(r));
        if (lNum && rNum) return toNumber(l) == toNumber(r);
        return String.valueOf(l).equals(String.valueOf(r));
    }

    private static double toNumber(Object value) {
        if (value instanceof Number n) return n.doubleValue();
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static boolean isNumber(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!(Character.isDigit(c) || c == '.' || c == '-' || c == '+')) return false;
        }
        return true;
    }

    private static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }
}
