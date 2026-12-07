package com.htmlcraft.api.parser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * CSS 解析器，将 CSS 文本解析为 {@link CssRule} 列表。
 * <p>支持的选择器：
 * <ul>
 *   <li>标签(div)、类(.class)、ID(#id)、通配(*)、多类(.a.b)、组合(div.a#b)</li>
 *   <li>后代(div span)、子代(div &gt; span)、相邻兄弟(a + b)、一般兄弟(a ~ b)</li>
 *   <li>属性选择器：[attr]、[attr=value]、[attr~=value]、[attr|=value]、[attr^=value]、[attr$=value]、[attr*=value]</li>
 *   <li>结构伪类：:first-child、:last-child、:only-child、:root、:empty、:not(...)、:nth-child(...)、:nth-last-child(...)、:first-of-type、:last-of-type</li>
 * </ul>
 * <p>动态伪类（:hover、:focus、:active 等）在静态渲染中没有状态，规则不会匹配，避免样式“永久生效”。
 * <p>支持逗号分隔的多个选择器共享同一组属性；层叠优先级（ID &gt; 类/属性/伪类 &gt; 标签）由 {@link #specificity()} 提供。
 */
public class CssParser {

    /** 解析 CSS 字符串。 */
    public static List<CssRule> parse(String css) {
        List<CssRule> rules = new ArrayList<>();
        if (css == null || css.isEmpty()) return rules;

        int length = css.length();
        int pos = 0;

        while (pos < length) {
            pos = skipWhitespaceAndComments(css, pos, length);
            if (pos >= length) break;

            int bracePos = css.indexOf('{', pos);
            if (bracePos < 0) break;

            String selectorStr = css.substring(pos, bracePos).trim();
            pos = bracePos + 1;

            int closePos = findMatchingBrace(css, pos - 1);
            if (closePos < 0) closePos = length;

            String propsStr = css.substring(pos, closePos);
            pos = closePos + 1;

            if (selectorStr.isEmpty()) continue;

            List<Selector> selectors = parseSelectors(selectorStr);
            DeclarationBlock block = parseProperties(propsStr);

            for (Selector selector : selectors) {
                rules.add(new CssRule(selector, block.properties, block.important));
            }
        }
        return rules;
    }

    /** 找到与 openBrace 匹配的 '}'（跳过引号与括号内的字符）。 */
    private static int findMatchingBrace(String css, int openBrace) {
        int depth = 0;
        char quote = 0;
        for (int i = openBrace; i < css.length(); i++) {
            char c = css.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth = Math.max(0, depth - 1);
            } else if (c == '}' && depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /** 解析逗号分隔的多个选择器（忽略方括号/圆括号内的逗号）。 */
    private static List<Selector> parseSelectors(String selectorStr) {
        List<Selector> selectors = new ArrayList<>();
        for (String part : splitSelectors(selectorStr)) {
            part = part.trim();
            if (part.isEmpty()) continue;
            Selector sel = parseSelector(part);
            if (sel != null) selectors.add(sel);
        }
        return selectors;
    }

    /** 按顶层逗号拆分选择器组。 */
    private static List<String> splitSelectors(String s) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        int brackets = 0;
        int parens = 0;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '[') {
                brackets++;
            } else if (c == ']') {
                brackets = Math.max(0, brackets - 1);
            } else if (c == '(') {
                parens++;
            } else if (c == ')') {
                parens = Math.max(0, parens - 1);
            } else if (c == ',' && brackets == 0 && parens == 0) {
                parts.add(s.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(s.substring(start));
        return parts;
    }

    /** 解析单个选择器，识别空格/&gt;/+/~ 组合符。 */
    private static Selector parseSelector(String selectorStr) {
        List<SimpleSelector> parts = new ArrayList<>();
        List<Combinator> combinators = new ArrayList<>();

        StringBuilder token = new StringBuilder();
        Combinator pending = null; // 下一个简单选择器之前的组合符
        int brackets = 0;
        int parens = 0;
        char quote = 0;

        for (int i = 0; i < selectorStr.length(); i++) {
            char c = selectorStr.charAt(i);

            if (quote != 0) {
                token.append(c);
                if (c == quote) quote = 0;
                continue;
            }

            if (c == '\'' || c == '"') {
                quote = c;
                token.append(c);
            } else if (c == '[') {
                brackets++;
                token.append(c);
            } else if (c == ']') {
                brackets = Math.max(0, brackets - 1);
                token.append(c);
            } else if (c == '(') {
                parens++;
                token.append(c);
            } else if (c == ')') {
                parens = Math.max(0, parens - 1);
                token.append(c);
            } else if (brackets == 0 && parens == 0
                    && (Character.isWhitespace(c) || c == '>' || c == '+' || c == '~')) {
                // 先结束当前简单选择器
                if (token.length() > 0) {
                    SimpleSelector ss = parseSimpleSelector(token.toString());
                    if (ss != null) {
                        if (!parts.isEmpty()) {
                            combinators.add(pending == null ? Combinator.DESCENDANT : pending);
                        }
                        parts.add(ss);
                    }
                    token.setLength(0);
                    pending = Combinator.DESCENDANT;
                }
                if (c == '>') {
                    pending = Combinator.CHILD;
                } else if (c == '+') {
                    pending = Combinator.ADJACENT;
                } else if (c == '~') {
                    pending = Combinator.GENERAL_SIBLING;
                }
            } else {
                token.append(c);
            }
        }
        if (token.length() > 0) {
            SimpleSelector ss = parseSimpleSelector(token.toString());
            if (ss != null) {
                if (!parts.isEmpty()) {
                    combinators.add(pending == null ? Combinator.DESCENDANT : pending);
                }
                parts.add(ss);
            }
        }
        if (parts.isEmpty()) return null;
        return new Selector(parts, combinators);
    }

    /** 解析简单选择器：tag/.class/#id/* / [attr] / :pseudo 的组合。 */
    private static SimpleSelector parseSimpleSelector(String token) {
        String tag = null;
        String id = null;
        List<String> classes = new ArrayList<>();
        List<AttributeSelector> attributes = new ArrayList<>();
        List<String> pseudoClasses = new ArrayList<>();
        List<SimpleSelector> notArguments = new ArrayList<>();
        boolean universal = false;
        int i = 0;
        int len = token.length();

        if (i < len) {
            char c = token.charAt(i);
            if (c == '*') {
                universal = true;
                i++;
            } else if (Character.isLetter(c)) {
                int start = i;
                while (i < len) {
                    char ch = token.charAt(i);
                    if (Character.isLetterOrDigit(ch) || ch == '-' || ch == '_') {
                        i++;
                    } else {
                        break;
                    }
                }
                tag = token.substring(start, i).toLowerCase(Locale.ROOT);
            }
        }

        while (i < len) {
            char c = token.charAt(i);
            if (c == '.') {
                i++;
                int start = i;
                while (i < len && isIdentChar(token.charAt(i))) i++;
                if (i > start) classes.add(token.substring(start, i));
            } else if (c == '#') {
                i++;
                int start = i;
                while (i < len && isIdentChar(token.charAt(i))) i++;
                if (i > start) id = token.substring(start, i);
            } else if (c == '[') {
                int close = findClosing(token, i, '[', ']');
                if (close < 0) break;
                AttributeSelector attr = parseAttribute(token.substring(i + 1, close));
                if (attr != null) attributes.add(attr);
                i = close + 1;
            } else if (c == ':') {
                i++;
                boolean doubleColon = i < len && token.charAt(i) == ':';
                if (doubleColon) i++;
                int start = i;
                while (i < len && isIdentChar(token.charAt(i))) i++;
                String name = token.substring(start, i).toLowerCase(Locale.ROOT);
                String argument = null;
                if (i < len && token.charAt(i) == '(') {
                    int close = findClosing(token, i, '(', ')');
                    if (close < 0) break;
                    argument = token.substring(i + 1, close).trim();
                    i = close + 1;
                }
                if (!name.isEmpty()) {
                    // 参数随伪类名一起保存（如 nth-child(2n+1)、not(.a)），匹配阶段再解析
                    pseudoClasses.add(argument == null ? name : name + "(" + argument + ")");
                    if ("not".equals(name) && argument != null) {
                        // :not(.a, .b) 中的每个参数都是一个独立条件
                        for (String notPart : splitSelectors(argument)) {
                            SimpleSelector inner = parseSimpleSelector(notPart.trim());
                            if (inner != null) notArguments.add(inner);
                        }
                    }
                }
            } else {
                i++;
            }
        }

        boolean bare = tag == null && id == null && classes.isEmpty() && attributes.isEmpty()
                && pseudoClasses.isEmpty() && !universal;
        return new SimpleSelector(tag, id, classes, attributes, pseudoClasses, notArguments,
                universal, bare);
    }

    private static boolean isIdentChar(char c) {
        return Character.isLetterOrDigit(c) || c == '-' || c == '_';
    }

    private static int findClosing(String s, int open, char openChar, char closeChar) {
        int depth = 0;
        char quote = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == openChar) {
                depth++;
            } else if (c == closeChar) {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    /** 解析 [attr]、[attr=value] 等属性选择器内容。 */
    private static AttributeSelector parseAttribute(String content) {
        content = content.trim();
        if (content.isEmpty()) return null;

        int opPos = -1;
        String op = null;
        String[] ops = {"~=", "|=", "^=", "$=", "*=", "="};
        for (String candidate : ops) {
            int idx = content.indexOf(candidate);
            if (idx > 0 && (opPos < 0 || idx < opPos)) {
                opPos = idx;
                op = candidate;
            }
        }

        if (op == null) {
            return new AttributeSelector(content.toLowerCase(Locale.ROOT), null, null);
        }

        String name = content.substring(0, opPos).trim().toLowerCase(Locale.ROOT);
        String value = content.substring(opPos + op.length()).trim();
        if (value.length() >= 2
                && ((value.charAt(0) == '"' && value.charAt(value.length() - 1) == '"')
                || (value.charAt(0) == '\'' && value.charAt(value.length() - 1) == '\''))) {
            value = value.substring(1, value.length() - 1);
        }
        if (name.isEmpty()) return null;
        return new AttributeSelector(name, op, value);
    }

    /** 属性声明块：普通声明与 !important 声明分开保存，便于层叠排序。 */
    private static final class DeclarationBlock {
        final Map<String, String> properties = new LinkedHashMap<>();
        final Map<String, String> important = new LinkedHashMap<>();
    }

    /** 解析属性声明块（识别括号与引号内的分号）。 */
    private static DeclarationBlock parseProperties(String propsStr) {
        DeclarationBlock block = new DeclarationBlock();
        int depth = 0;
        char quote = 0;
        StringBuilder current = new StringBuilder();

        for (int i = 0; i < propsStr.length(); i++) {
            char c = propsStr.charAt(i);
            if (quote != 0) {
                current.append(c);
                if (c == quote) quote = 0;
            } else if (c == '\'' || c == '"') {
                quote = c;
                current.append(c);
            } else if (c == '(') {
                depth++;
                current.append(c);
            } else if (c == ')') {
                depth = Math.max(0, depth - 1);
                current.append(c);
            } else if (c == ';' && depth == 0) {
                addProperty(block, current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) {
            addProperty(block, current.toString());
        }
        return block;
    }

    /** 将单条声明添加到属性表：`!important` 声明进入独立表。 */
    private static void addProperty(DeclarationBlock block, String decl) {
        decl = decl.trim();
        if (decl.isEmpty()) return;
        int colon = decl.indexOf(':');
        if (colon < 0) return;
        String name = decl.substring(0, colon).trim().toLowerCase(Locale.ROOT);
        String value = decl.substring(colon + 1).trim();
        boolean important = false;
        if (value.toLowerCase(Locale.ROOT).endsWith("!important")) {
            value = value.substring(0, value.length() - "!important".length()).trim();
            important = true;
        }
        if (!name.isEmpty() && !value.isEmpty()) {
            if (important) block.important.put(name, value);
            else block.properties.put(name, value);
        }
    }

    /** 跳过空白字符与 CSS 块注释。 */
    private static int skipWhitespaceAndComments(String css, int pos, int length) {
        while (pos < length) {
            while (pos < length && Character.isWhitespace(css.charAt(pos))) {
                pos++;
            }
            if (pos + 1 < length && css.charAt(pos) == '/' && css.charAt(pos + 1) == '*') {
                pos += 2;
                while (pos + 1 < length && !(css.charAt(pos) == '*' && css.charAt(pos + 1) == '/')) {
                    pos++;
                }
                pos += 2;
            } else {
                break;
            }
        }
        return pos;
    }

    /** 组合符类型。 */
    public enum Combinator {
        DESCENDANT, CHILD, ADJACENT, GENERAL_SIBLING
    }

    /** CSS 规则：选择器 + 属性映射。 */
    public static class CssRule {
        private final Selector selector;
        private final Map<String, String> properties;
        private final Map<String, String> importantProperties;

        public CssRule(Selector selector, Map<String, String> properties) {
            this(selector, properties, new LinkedHashMap<>());
        }

        public CssRule(Selector selector, Map<String, String> properties,
                       Map<String, String> importantProperties) {
            this.selector = selector;
            this.properties = properties;
            this.importantProperties = importantProperties == null ? new LinkedHashMap<>() : importantProperties;
        }

        public Selector getSelector() {
            return selector;
        }

        public Map<String, String> getProperties() {
            return properties;
        }

        /** 带 !important 的属性（层叠时优先于普通声明与内联普通声明）。 */
        public Map<String, String> getImportantProperties() {
            return importantProperties;
        }

        /** 该规则选择器的优先级。 */
        public int getSpecificity() {
            return selector == null ? 0 : selector.specificity();
        }

        @Override
        public String toString() {
            return "CssRule{" + selector + " -> " + properties + "}";
        }
    }

    /** 选择器：简单选择器链 + 组合符（combinators.size() == parts.size() - 1）。 */
    public static class Selector {
        private final List<SimpleSelector> parts;
        private final List<Combinator> combinators;

        public Selector(List<SimpleSelector> parts) {
            this(parts, defaultCombinators(parts));
        }

        public Selector(List<SimpleSelector> parts, List<Combinator> combinators) {
            this.parts = parts;
            this.combinators = combinators;
        }

        private static List<Combinator> defaultCombinators(List<SimpleSelector> parts) {
            List<Combinator> list = new ArrayList<>();
            for (int i = 1; i < parts.size(); i++) list.add(Combinator.DESCENDANT);
            return list;
        }

        public List<SimpleSelector> getParts() {
            return parts;
        }

        public List<Combinator> getCombinators() {
            return combinators;
        }

        /** CSS 优先级：ID*100 + (类+属性+伪类)*10 + 标签。 */
        public int specificity() {
            int score = 0;
            for (SimpleSelector ss : parts) {
                if (ss.getId() != null) score += 100;
                score += (ss.getClasses().size()
                        + ss.getAttributes().size()
                        + ss.getPseudoClasses().size()) * 10;
                if (ss.getTag() != null) score += 1;
            }
            return score;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.size(); i++) {
                if (i > 0) {
                    Combinator c = combinators.size() > i - 1 ? combinators.get(i - 1) : Combinator.DESCENDANT;
                    sb.append(switch (c) {
                        case CHILD -> " > ";
                        case ADJACENT -> " + ";
                        case GENERAL_SIBLING -> " ~ ";
                        default -> " ";
                    });
                }
                sb.append(parts.get(i));
            }
            return sb.toString();
        }
    }

    /** 属性选择器的操作符与值。 */
    public static class AttributeSelector {
        private final String name;
        private final String op;
        private final String value;

        public AttributeSelector(String name, String op, String value) {
            this.name = name;
            this.op = op;
            this.value = value;
        }

        public String getName() {
            return name;
        }

        public String getOp() {
            return op;
        }

        public String getValue() {
            return value;
        }

        @Override
        public String toString() {
            return "[" + name + (op == null ? "" : op + value) + "]";
        }
    }

    /** 简单选择器：标签 + ID + 类 + 属性 + 伪类。 */
    public static class SimpleSelector {
        private final String tag;
        private final String id;
        private final List<String> classes;
        private final List<AttributeSelector> attributes;
        private final List<String> pseudoClasses;
        private final List<SimpleSelector> notArguments;
        private final boolean universal;
        private final boolean bare;

        public SimpleSelector(String tag, String id, List<String> classes, boolean universal) {
            this(tag, id, classes, new ArrayList<>(), new ArrayList<>(), new ArrayList<>(),
                    universal, tag == null);
        }

        public SimpleSelector(String tag, String id, List<String> classes,
                              List<AttributeSelector> attributes, List<String> pseudoClasses,
                              List<SimpleSelector> notArguments, boolean universal, boolean bare) {
            this.tag = tag;
            this.id = id;
            this.classes = classes;
            this.attributes = attributes;
            this.pseudoClasses = pseudoClasses;
            this.notArguments = notArguments;
            this.universal = universal;
            this.bare = bare;
        }

        public String getTag() {
            return tag;
        }

        public String getId() {
            return id;
        }

        public List<String> getClasses() {
            return classes;
        }

        public List<AttributeSelector> getAttributes() {
            return attributes;
        }

        public List<String> getPseudoClasses() {
            return pseudoClasses;
        }

        public List<SimpleSelector> getNotArguments() {
            return notArguments;
        }

        public boolean isUniversal() {
            return universal;
        }

        /** 是否是没有任何约束的简单选择器（理论上不应出现，出现时表示匹配任意元素）。 */
        public boolean isBare() {
            return bare;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            if (universal) {
                sb.append('*');
            } else if (tag != null) {
                sb.append(tag);
            }
            if (id != null) sb.append('#').append(id);
            for (String c : classes) sb.append('.').append(c);
            for (AttributeSelector a : attributes) sb.append(a);
            for (String p : pseudoClasses) sb.append(':').append(p);
            return sb.toString();
        }
    }

    /** 动态伪类：静态渲染没有鼠标/焦点状态，这些伪类永远不匹配。 */
    public static boolean isDynamicPseudo(String name) {
        return switch (name) {
            case "hover", "focus", "active", "visited", "link", "target", "focus-within",
                 "focus-visible", "checked", "disabled", "enabled", "required", "optional",
                 "read-only", "read-write", "valid", "invalid", "in-range", "out-of-range",
                 "default", "indeterminate", "placeholder-shown", "autofill" -> true;
            default -> false;
        };
    }
}
