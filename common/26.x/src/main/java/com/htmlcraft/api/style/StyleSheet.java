package com.htmlcraft.api.style;

import com.htmlcraft.api.core.HtmlElement;
import com.htmlcraft.api.core.HtmlNode;
import com.htmlcraft.api.core.HtmlText;
import com.htmlcraft.api.parser.CssParser;
import com.htmlcraft.api.parser.CssParser.AttributeSelector;
import com.htmlcraft.api.parser.CssParser.Combinator;
import com.htmlcraft.api.parser.CssParser.CssRule;
import com.htmlcraft.api.parser.CssParser.Selector;
import com.htmlcraft.api.parser.CssParser.SimpleSelector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 样式表，包含 CSS 规则列表并提供元素匹配能力。
 * <p>线程安全：规则列表使用 CopyOnWriteArrayList。
 * <p>层叠规则：按选择器优先级从低到高应用，同优先级时后定义的规则覆盖先定义的规则；
 * 内联 style 由 {@link StyleCalculator} 在样式表之后应用，因此总是覆盖样式表。
 */
public class StyleSheet {

    private final CopyOnWriteArrayList<CssRule> rules = new CopyOnWriteArrayList<>();

    /** 添加单条规则。 */
    public void addRule(CssRule rule) {
        if (rule != null) rules.add(rule);
    }

    /** 批量添加规则。 */
    public void addRules(List<CssRule> newRules) {
        if (newRules != null) {
            for (CssRule rule : newRules) {
                if (rule != null) rules.add(rule);
            }
        }
    }

    /** 从 CSS 文本批量加载规则。 */
    public void loadCss(String css) {
        addRules(CssParser.parse(css));
    }

    /** 获取所有规则（不可变视图）。 */
    public List<CssRule> getRules() {
        return Collections.unmodifiableList(rules);
    }

    /** 清空所有规则。 */
    public void clear() {
        rules.clear();
    }

    /**
     * 匹配元素，返回合并后的普通属性 Map（不含 {@code !important} 声明）。
     * <p>按（优先级，源码顺序）升序依次应用，因此高优先级、后定义的规则胜出。
     */
    public Map<String, String> match(HtmlElement element) {
        return matchDeclarations(element, false);
    }

    /**
     * 匹配元素，返回合并后的 {@code !important} 属性 Map。
     * <p>层叠时应先应用 {@link #match(HtmlElement)} 与内联普通声明，再应用本方法与内联 {@code !important}。
     */
    public Map<String, String> matchImportant(HtmlElement element) {
        return matchDeclarations(element, true);
    }

    private Map<String, String> matchDeclarations(HtmlElement element, boolean important) {
        if (element == null) return new HashMap<>();

        List<MatchedRule> matched = new ArrayList<>();
        int index = 0;
        for (CssRule rule : rules) {
            if (rule != null && matches(rule.getSelector(), element)) {
                matched.add(new MatchedRule(rule, index));
            }
            index++;
        }

        matched.sort((a, b) -> {
            int cmp = Integer.compare(a.specificity, b.specificity);
            return cmp != 0 ? cmp : Integer.compare(a.index, b.index);
        });

        Map<String, String> result = new LinkedHashMap<>();
        for (MatchedRule mr : matched) {
            Map<String, String> props = important ? mr.rule.getImportantProperties() : mr.rule.getProperties();
            if (props != null) result.putAll(props);
        }
        return result;
    }

    /**
     * 检查选择器是否匹配指定元素。
     * <p>从右往左匹配，支持后代/子代/相邻兄弟/一般兄弟组合符。
     */
    private boolean matches(Selector selector, HtmlElement element) {
        if (selector == null || element == null) return false;
        List<SimpleSelector> parts = selector.getParts();
        if (parts.isEmpty()) return false;
        return matchAt(selector, parts.size() - 1, element);
    }

    private boolean matchAt(Selector selector, int index, HtmlElement element) {
        List<SimpleSelector> parts = selector.getParts();
        if (!matchesSimple(parts.get(index), element)) return false;
        if (index == 0) return true;

        Combinator combinator = selector.getCombinators().size() > index - 1
                ? selector.getCombinators().get(index - 1)
                : Combinator.DESCENDANT;

        switch (combinator) {
            case CHILD: {
                HtmlElement parent = element.parent();
                return parent != null && matchAt(selector, index - 1, parent);
            }
            case ADJACENT: {
                HtmlElement prev = previousElementSibling(element);
                return prev != null && matchAt(selector, index - 1, prev);
            }
            case GENERAL_SIBLING: {
                HtmlElement cur = previousElementSibling(element);
                while (cur != null) {
                    if (matchAt(selector, index - 1, cur)) return true;
                    cur = previousElementSibling(cur);
                }
                return false;
            }
            case DESCENDANT:
            default: {
                HtmlElement ancestor = element.parent();
                while (ancestor != null) {
                    if (matchAt(selector, index - 1, ancestor)) return true;
                    ancestor = ancestor.parent();
                }
                return false;
            }
        }
    }

    /** 检查简单选择器是否匹配单个元素。 */
    private boolean matchesSimple(SimpleSelector ss, HtmlElement element) {
        if (ss == null || element == null) return false;

        if (ss.getTag() != null && !ss.getTag().equals(element.getTagName())) return false;

        if (ss.getId() != null && !ss.getId().equals(element.getId())) return false;

        for (String cls : ss.getClasses()) {
            if (!element.hasClass(cls)) return false;
        }

        for (AttributeSelector attr : ss.getAttributes()) {
            if (!matchesAttribute(attr, element)) return false;
        }

        for (String pseudo : ss.getPseudoClasses()) {
            if (!matchesPseudo(pseudo, ss, element)) return false;
        }

        for (SimpleSelector not : ss.getNotArguments()) {
            if (matchesSimple(not, element)) return false;
        }

        return true;
    }

    private boolean matchesAttribute(AttributeSelector attr, HtmlElement element) {
        String actual = element.getAttribute(attr.getName());
        if (actual == null) return false;
        if (attr.getOp() == null) return true;

        String expected = attr.getValue();
        if (expected == null) return false;
        return switch (attr.getOp()) {
            case "=" -> actual.equals(expected);
            case "~=" -> containsToken(actual, expected);
            case "|=" -> actual.equals(expected) || actual.startsWith(expected + "-");
            case "^=" -> !expected.isEmpty() && actual.startsWith(expected);
            case "$=" -> !expected.isEmpty() && actual.endsWith(expected);
            case "*=" -> !expected.isEmpty() && actual.contains(expected);
            default -> false;
        };
    }

    private static boolean containsToken(String value, String token) {
        for (String part : value.split("\\s+")) {
            if (part.equals(token)) return true;
        }
        return false;
    }

    private boolean matchesPseudo(String pseudo, SimpleSelector ss, HtmlElement element) {
        String name = pseudo.toLowerCase(Locale.ROOT);
        int argStart = name.indexOf('(');
        if (argStart >= 0) name = name.substring(0, argStart);
        switch (name) {
            case "not":
                // 参数在 SimpleSelector.notArguments 中单独检查
                return true;
            case "first-child":
                return previousElementSibling(element) == null;
            case "last-child":
                return nextElementSibling(element) == null;
            case "only-child":
                return previousElementSibling(element) == null && nextElementSibling(element) == null;
            case "first-of-type":
                return previousOfType(element) == null;
            case "last-of-type":
                return nextOfType(element) == null;
            case "only-of-type":
                return previousOfType(element) == null && nextOfType(element) == null;
            case "root":
                return element.parent() == null;
            case "empty":
                return isEmptyElement(element);
            case "nth-child":
                return matchesNth(pseudo, element, false);
            case "nth-last-child":
                return matchesNth(pseudo, element, true);
            default:
                // 动态伪类（:hover/:active/:focus/...）：读取元素当前状态。
                // 界面层在交互时写入状态，静态渲染时未写入则不匹配。
                if (isDynamicPseudo(name)) {
                    return element.hasPseudoState(name);
                }
                return false;
        }
    }

    /** 是否为可随交互变化的动态伪类 */
    private static boolean isDynamicPseudo(String name) {
        switch (name) {
            case "hover":
            case "active":
            case "focus":
            case "focus-visible":
            case "focus-within":
            case "visited":
            case "link":
            case "target":
            case "checked":
            case "disabled":
            case "enabled":
                return true;
            default:
                return false;
        }
    }

    private static boolean isEmptyElement(HtmlElement element) {
        for (HtmlNode child : element.children()) {
            if (child instanceof HtmlElement) return false;
            if (child instanceof HtmlText text && !text.text().trim().isEmpty()) return false;
        }
        return true;
    }

    private boolean matchesNth(String pseudo, HtmlElement element, boolean fromEnd) {
        // 参数保存在伪类名后面的括号中，解析时未单独存储；这里从 notArguments 无法拿到，
        // 因此由 Selector 解析阶段把参数追加到伪类名之后（"nth-child(2n+1)" 形式）。
        String expression = extractArgument(pseudo);
        if (expression == null) return false;

        int index = 1;
        if (fromEnd) {
            HtmlElement cur = nextElementSibling(element);
            while (cur != null) {
                index++;
                cur = nextElementSibling(cur);
            }
        } else {
            HtmlElement cur = previousElementSibling(element);
            while (cur != null) {
                index++;
                cur = previousElementSibling(cur);
            }
        }
        return matchesNthExpression(expression, index);
    }

    private static String extractArgument(String pseudo) {
        int open = pseudo.indexOf('(');
        int close = pseudo.lastIndexOf(')');
        if (open < 0 || close <= open) return null;
        return pseudo.substring(open + 1, close).trim().toLowerCase(Locale.ROOT);
    }

    /** 支持 odd/even/整数/An+B。 */
    private static boolean matchesNthExpression(String expr, int index) {
        if (expr.isEmpty()) return false;
        if ("odd".equals(expr)) return index % 2 == 1;
        if ("even".equals(expr)) return index % 2 == 0;

        expr = expr.replace(" ", "");
        int nPos = expr.indexOf('n');
        if (nPos < 0) {
            try {
                return index == Integer.parseInt(expr);
            } catch (NumberFormatException e) {
                return false;
            }
        }

        String aPart = expr.substring(0, nPos);
        String bPart = expr.substring(nPos + 1);
        int a;
        if (aPart.isEmpty() || "+".equals(aPart)) a = 1;
        else if ("-".equals(aPart)) a = -1;
        else {
            try {
                a = Integer.parseInt(aPart);
            } catch (NumberFormatException e) {
                return false;
            }
        }
        int b = 0;
        if (!bPart.isEmpty()) {
            try {
                b = Integer.parseInt(bPart);
            } catch (NumberFormatException e) {
                return false;
            }
        }
        if (a == 0) return index == b;
        int diff = index - b;
        return diff % a == 0 && diff / a >= 0;
    }

    private static HtmlElement previousElementSibling(HtmlElement element) {
        return sibling(element, false);
    }

    private static HtmlElement nextElementSibling(HtmlElement element) {
        return sibling(element, true);
    }

    private static HtmlElement sibling(HtmlElement element, boolean forward) {
        HtmlElement parent = element.parent();
        if (parent == null) return null;
        List<HtmlElement> siblings = elementChildren(parent);
        int index = siblings.indexOf(element);
        if (index < 0) return null;
        int target = forward ? index + 1 : index - 1;
        return target >= 0 && target < siblings.size() ? siblings.get(target) : null;
    }

    private static HtmlElement previousOfType(HtmlElement element) {
        return ofType(element, false);
    }

    private static HtmlElement nextOfType(HtmlElement element) {
        return ofType(element, true);
    }

    private static HtmlElement ofType(HtmlElement element, boolean forward) {
        HtmlElement parent = element.parent();
        if (parent == null) return null;
        List<HtmlElement> siblings = elementChildren(parent);
        int index = siblings.indexOf(element);
        if (index < 0) return null;
        for (int i = index + (forward ? 1 : -1); i >= 0 && i < siblings.size(); i += forward ? 1 : -1) {
            HtmlElement candidate = siblings.get(i);
            if (candidate.tagName().equals(element.tagName())) return candidate;
        }
        return null;
    }

    private static List<HtmlElement> elementChildren(HtmlElement parent) {
        List<HtmlElement> list = new ArrayList<>();
        for (HtmlNode child : parent.children()) {
            if (child instanceof HtmlElement el) list.add(el);
        }
        return list;
    }

    private static final class MatchedRule {
        final CssRule rule;
        final int specificity;
        final int index;

        MatchedRule(CssRule rule, int index) {
            this.rule = rule;
            this.specificity = rule.getSpecificity();
            this.index = index;
        }
    }
}
