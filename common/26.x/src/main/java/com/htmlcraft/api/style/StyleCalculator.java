package com.htmlcraft.api.style;

import com.htmlcraft.api.core.HtmlElement;
import com.htmlcraft.api.parser.CssParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Computes the final {@link ComputedStyle} of each HTML element.
 *
 * <p>1.2 changes:</p>
 * <ul>
 *   <li>CSS custom properties ({@code --name: value}) and {@code var(--name, fallback)}.</li>
 *   <li>Percentage, {@code em}, {@code rem}, {@code vw} and {@code vh} lengths.</li>
 *   <li>{@code !important} declarations (via {@link StyleSheet#matchImportant(HtmlElement)}).</li>
 *   <li>Inheritance of {@code color}, {@code font-size}, {@code line-height} and {@code text-align}.</li>
 *   <li>Longhand properties ({@code margin-top}, {@code padding-left}, {@code border-left-color}, ...).</li>
 *   <li>{@code line-height}, {@code min/max-width/height}, {@code box-sizing}.</li>
 * </ul>
 *
 * <p>Length encoding: percentages are stored as {@code PERCENT_BASE - ppm} where ppm is
 * {@code percent * 100}, so that values stay exact integers. Use {@link #resolveLength(int, int)}
 * to turn a stored value into pixels against a reference (containing block) size.</p>
 */
public final class StyleCalculator {

    /** Legacy percentage sentinel, kept for binary compatibility. */
    public static final int PERCENT = Integer.MIN_VALUE;

    private static final int PERCENT_BASE = -1_000_000;
    private static final int DEFAULT_ROOT_FONT_SIZE = 9;

    private StyleCalculator() {
    }

    // ==================== Length helpers ====================

    /** Encodes a percentage (in PPM, i.e. 50% = 5000) as a stored length. */
    public static int percentOf(int ppm) {
        return PERCENT_BASE - ppm;
    }

    /** @return true if the stored value is a percentage. */
    public static boolean isPercent(int raw) {
        return raw <= PERCENT_BASE;
    }

    /** @return percentage in PPM (50% = 5000). Only valid when {@link #isPercent(int)}. */
    public static int percentPpm(int raw) {
        return PERCENT_BASE - raw;
    }

    /**
     * Resolves a stored length to pixels.
     *
     * @param raw       stored value (-1 = auto, percentage encoding, or px)
     * @param reference reference size (containing block content width/height)
     * @return pixel value, or -1 for auto
     */
    public static int resolveLength(int raw, int reference) {
        if (raw == PERCENT) {
            return reference; // legacy 100%
        }
        if (isPercent(raw)) {
            double v = (double) reference * percentPpm(raw) / 10000.0;
            return (int) Math.round(v);
        }
        return raw;
    }

    /**
     * Parses a CSS length.
     *
     * @return pixels, -1 for {@code auto} / unparsable, or an encoded percentage when allowed
     */
    public static int parseLength(String value, int fontSize, int viewportW, int viewportH, boolean allowPercent) {
        if (value == null) {
            return -1;
        }
        String v = value.trim().toLowerCase(Locale.ROOT);
        if (v.isEmpty() || "auto".equals(v) || "initial".equals(v) || "unset".equals(v) || "none".equals(v)) {
            return -1;
        }
        try {
            if (v.endsWith("px")) {
                return Math.round(Float.parseFloat(v.substring(0, v.length() - 2).trim()));
            }
            if (v.endsWith("em")) {
                return Math.round(Float.parseFloat(v.substring(0, v.length() - 2).trim()) * fontSize);
            }
            if (v.endsWith("rem")) {
                return Math.round(Float.parseFloat(v.substring(0, v.length() - 3).trim()) * DEFAULT_ROOT_FONT_SIZE);
            }
            if (v.endsWith("vw")) {
                return Math.round(Float.parseFloat(v.substring(0, v.length() - 2).trim()) * viewportW / 100.0f);
            }
            if (v.endsWith("vh")) {
                return Math.round(Float.parseFloat(v.substring(0, v.length() - 2).trim()) * viewportH / 100.0f);
            }
            if (v.endsWith("%")) {
                if (!allowPercent) {
                    return -1;
                }
                float pct = Float.parseFloat(v.substring(0, v.length() - 1).trim());
                return percentOf(Math.round(pct * 100.0f));
            }
            // 纯数字按像素处理（兼容 "0"）
            return Math.round(Float.parseFloat(v));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ==================== Style computation ====================

    /** Computes styles without viewport information (percentages resolve against 0). */
    public static void computeStyles(HtmlElement root, StyleSheet styleSheet) {
        computeStyles(root, styleSheet, 0, 0);
    }

    /**
     * Computes styles for a whole tree.
     *
     * @param viewportWidth  viewport width for {@code vw}/100% resolution
     * @param viewportHeight viewport height for {@code vh}
     */
    public static void computeStyles(HtmlElement root, StyleSheet styleSheet, int viewportWidth, int viewportHeight) {
        if (root == null) {
            return;
        }
        Ctx ctx = new Ctx();
        ctx.viewportW = Math.max(0, viewportWidth);
        ctx.viewportH = Math.max(0, viewportHeight);
        ctx.fontSize = DEFAULT_ROOT_FONT_SIZE;
        ctx.vars = new HashMap<>();
        computeRecursive(root, styleSheet, null, ctx);
    }

    private static void computeRecursive(HtmlElement element, StyleSheet styleSheet,
                                         ComputedStyle parentStyle, Ctx parentCtx) {
        Ctx ctx = parentCtx.copy();
        if (parentStyle != null) {
            ctx.fontSize = Math.max(1, parentStyle.getFontSize());
        }
        ComputedStyle style = computeSingle(element, styleSheet, parentStyle, ctx);

        Ctx childCtx = ctx.copy();
        childCtx.fontSize = Math.max(1, style.getFontSize());
        childCtx.vars = new HashMap<>(style.getCustomProperties());
        for (HtmlElement child : element.childElements()) {
            computeRecursive(child, styleSheet, style, childCtx);
        }
    }

    private static ComputedStyle computeSingle(HtmlElement element, StyleSheet styleSheet,
                                               ComputedStyle parentStyle, Ctx ctx) {
        Map<String, String> sheetProps = styleSheet == null
                ? new LinkedHashMap<>() : styleSheet.match(element);
        Map<String, String> sheetImportant = styleSheet == null
                ? new LinkedHashMap<>() : styleSheet.matchImportant(element);
        Map<String, String> inlineNormal = new LinkedHashMap<>();
        Map<String, String> inlineImportant = new LinkedHashMap<>();
        parseDeclarations(element.getAttribute("style"), inlineNormal, inlineImportant);

        // 1) 先收集自定义属性（父级已合并进 ctx.vars）
        Map<String, String> vars = new HashMap<>(ctx.vars);
        collectCustomProperties(sheetProps, vars, ctx);
        collectCustomProperties(inlineNormal, vars, ctx);
        collectCustomProperties(sheetImportant, vars, ctx);
        collectCustomProperties(inlineImportant, vars, ctx);
        ctx.vars = vars;

        ComputedStyle style = new ComputedStyle();

        // 2) 层叠顺序：样式表普通 → 内联普通 → 样式表 !important → 内联 !important
        applyProperties(sheetProps, style, ctx);
        applyProperties(inlineNormal, style, ctx);
        applyProperties(sheetImportant, style, ctx);
        applyProperties(inlineImportant, style, ctx);

        // 3) 继承（color / font-size / line-height / text-align）
        if (parentStyle != null) {
            if (!style.isDeclared("color")) {
                style.setColor(parentStyle.getColor());
            }
            if (!style.isDeclared("font-size")) {
                style.setFontSize(parentStyle.getFontSize());
            }
            if (!style.isDeclared("line-height")) {
                style.setLineHeight(parentStyle.getLineHeight());
            }
            if (!style.isDeclared("text-align")) {
                style.setTextAlign(parentStyle.getTextAlign());
            }
        }

        style.setCustomProperties(vars);
        applyImageIntrinsicSize(element, style);
        element.setComputedStyle(style);
        return style;
    }

    /**
     * 1.3：{@code <img>} 的固有尺寸。
     * <p>未显式声明 width/height 时，用资源原始像素尺寸作为初始值，
     * 这样 img 能按图片真实大小参与布局；读取失败则保持 auto。
     */
    private static void applyImageIntrinsicSize(HtmlElement element, ComputedStyle style) {
        if (!"img".equalsIgnoreCase(element.getTagName())) {
            return;
        }
        String src = element.getAttribute("src");
        if (src == null || src.isEmpty()) {
            return;
        }
        int[] size = com.htmlcraft.api.render.ImageMetrics.sizeOf(src);
        if (size == null) {
            return;
        }
        if (!style.isDeclared("width")) {
            style.setWidth(size[0]);
        }
        if (!style.isDeclared("height")) {
            style.setHeight(size[1]);
        }
    }

    private static void collectCustomProperties(Map<String, String> props, Map<String, String> vars, Ctx ctx) {
        if (props == null) {
            return;
        }
        for (Map.Entry<String, String> e : props.entrySet()) {
            if (e.getKey().startsWith("--")) {
                String resolved = resolveVars(e.getValue(), vars, 0);
                if (resolved != null) {
                    vars.put(e.getKey(), resolved.trim());
                }
            }
        }
    }

    /** 简单上下文：当前字号、视口尺寸、CSS 变量表。 */
    private static final class Ctx {
        int viewportW;
        int viewportH;
        int fontSize = DEFAULT_ROOT_FONT_SIZE;
        Map<String, String> vars = new HashMap<>();

        Ctx copy() {
            Ctx c = new Ctx();
            c.viewportW = viewportW;
            c.viewportH = viewportH;
            c.fontSize = fontSize;
            c.vars = vars;
            return c;
        }
    }

    // ==================== var() / 声明解析 ====================

    /** 递归解析 {@code var(--name, fallback)}，最多 8 层。 */
    static String resolveVars(String value, Map<String, String> vars, int depth) {
        if (value == null || depth > 8) {
            return value;
        }
        String result = value;
        int guard = 0;
        int idx;
        while ((idx = result.indexOf("var(")) >= 0 && guard++ < 32) {
            int end = findClosingParen(result, idx + 4);
            if (end < 0) {
                break;
            }
            String inner = result.substring(idx + 4, end);
            List<String> parts = splitTopLevel(inner);
            String name = parts.get(0).trim();
            String replacement = vars == null ? null : vars.get(name);
            if (replacement == null && parts.size() > 1) {
                replacement = resolveVars(parts.get(1), vars, depth + 1);
            }
            if (replacement == null) {
                replacement = "";
            }
            result = result.substring(0, idx) + replacement + result.substring(end + 1);
        }
        return result;
    }

    private static int findClosingParen(String s, int openAfter) {
        int depth = 1;
        for (int i = openAfter; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static List<String> splitTopLevel(String s) {
        List<String> result = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                sb.append(c);
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
                sb.append(c);
            } else if (c == '(') {
                depth++;
                sb.append(c);
            } else if (c == ')') {
                depth--;
                sb.append(c);
            } else if (c == ',' && depth == 0) {
                result.add(sb.toString().trim());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        if (sb.length() > 0) {
            result.add(sb.toString().trim());
        }
        return result;
    }

    /** 解析内联 style 属性（普通 + !important 合并）。保留旧行为供外部使用。 */
    public static Map<String, String> parseInlineStyle(String css) {
        Map<String, String> normal = new LinkedHashMap<>();
        Map<String, String> important = new LinkedHashMap<>();
        parseDeclarations(css, normal, important);
        Map<String, String> merged = new LinkedHashMap<>(normal);
        merged.putAll(important);
        return merged;
    }

    /** 解析声明块，分别输出普通声明与 !important 声明。 */
    static void parseDeclarations(String css, Map<String, String> normal, Map<String, String> important) {
        if (css == null || css.trim().isEmpty()) {
            return;
        }
        int depth = 0;
        char quote = 0;
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < css.length(); i++) {
            char c = css.charAt(i);
            if (quote != 0) {
                current.append(c);
                if (c == quote) {
                    quote = 0;
                }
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
                addDeclaration(current.toString(), normal, important);
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        addDeclaration(current.toString(), normal, important);
    }

    private static void addDeclaration(String decl, Map<String, String> normal, Map<String, String> important) {
        String d = decl.trim();
        if (d.isEmpty()) {
            return;
        }
        int colon = d.indexOf(':');
        if (colon < 0) {
            return;
        }
        String name = d.substring(0, colon).trim().toLowerCase(Locale.ROOT);
        String value = d.substring(colon + 1).trim();
        if (name.isEmpty() || value.isEmpty()) {
            return;
        }
        if (value.toLowerCase(Locale.ROOT).endsWith("!important")) {
            value = value.substring(0, value.length() - "!important".length()).trim();
            important.put(name, value);
        } else {
            normal.put(name, value);
        }
    }

    // ==================== 简写展开 ====================

    private static Map<String, String> expandShorthands(Map<String, String> props) {
        Map<String, String> p = new LinkedHashMap<>(props);
        expandBox(p, "margin");
        expandBox(p, "padding");
        expandBorderWidth(p);
        return p;
    }

    private static void expandBox(Map<String, String> p, String prefix) {
        String shorthand = p.remove(prefix);
        if (shorthand == null) {
            return;
        }
        boolean hasLonghand = p.containsKey(prefix + "-top") || p.containsKey(prefix + "-right")
                || p.containsKey(prefix + "-bottom") || p.containsKey(prefix + "-left");
        if (hasLonghand) {
            return; // 长写属性优先，简写忽略
        }
        String[] parts = shorthand.trim().split("\\s+");
        String top;
        String right;
        String bottom;
        String left;
        switch (parts.length) {
            case 1:
                top = right = bottom = left = parts[0];
                break;
            case 2:
                top = bottom = parts[0];
                left = right = parts[1];
                break;
            case 3:
                top = parts[0];
                left = right = parts[1];
                bottom = parts[2];
                break;
            default:
                top = parts[0];
                right = parts[1];
                bottom = parts[2];
                left = parts[3];
                break;
        }
        p.put(prefix + "-top", top);
        p.put(prefix + "-right", right);
        p.put(prefix + "-bottom", bottom);
        p.put(prefix + "-left", left);
    }

    private static void expandBorderWidth(Map<String, String> p) {
        String shorthand = p.remove("border-width");
        if (shorthand == null) {
            return;
        }
        boolean hasLonghand = p.containsKey("border-top-width") || p.containsKey("border-right-width")
                || p.containsKey("border-bottom-width") || p.containsKey("border-left-width");
        if (hasLonghand) {
            return;
        }
        String[] parts = shorthand.trim().split("\\s+");
        String top;
        String right;
        String bottom;
        String left;
        switch (parts.length) {
            case 1:
                top = right = bottom = left = parts[0];
                break;
            case 2:
                top = bottom = parts[0];
                left = right = parts[1];
                break;
            case 3:
                top = parts[0];
                left = right = parts[1];
                bottom = parts[2];
                break;
            default:
                top = parts[0];
                right = parts[1];
                bottom = parts[2];
                left = parts[3];
                break;
        }
        p.put("border-top-width", top);
        p.put("border-right-width", right);
        p.put("border-bottom-width", bottom);
        p.put("border-left-width", left);
    }

    // ==================== 属性应用 ====================

    private static void applyProperties(Map<String, String> rawProps, ComputedStyle style, Ctx ctx) {
        if (rawProps == null || rawProps.isEmpty()) {
            return;
        }
        Map<String, String> resolved = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : rawProps.entrySet()) {
            String value = resolveVars(e.getValue(), ctx.vars, 0);
            if (value != null && !value.trim().isEmpty()) {
                resolved.put(e.getKey(), value.trim());
            }
        }
        Map<String, String> props = expandShorthands(resolved);

        // font-size 先应用：line-height: 1.5、em 单位等依赖元素自身字号，与声明顺序无关
        String fontSizeValue = props.get("font-size");
        if (fontSizeValue != null) {
            style.setFontSize(parseFontSize(fontSizeValue, ctx.fontSize, ctx.viewportW, ctx.viewportH));
            style.markDeclared("font-size");
        }
        // 同一元素内其余属性使用元素自身字号解析 em
        ctx.fontSize = style.getFontSize();

        for (Map.Entry<String, String> e : props.entrySet()) {
            String name = e.getKey();
            String value = e.getValue();
            switch (name) {
                case "color":
                    style.setColor(parseColor(value, style.getColor()));
                    style.markDeclared("color");
                    break;
                case "background-color":
                    style.setBackgroundColor(parseColor(value, style.getBackgroundColor()));
                    style.markDeclared("background-color");
                    break;
                case "background":
                    if (value.contains("url(")) {
                        style.setBackgroundImage(extractUrl(value));
                        if (value.contains("cover")) style.setBackgroundSize("cover");
                        else if (value.contains("contain")) style.setBackgroundSize("contain");
                        else if (value.contains("100%")) style.setBackgroundSize("fill");
                    } else if (value.contains("linear-gradient(")) {
                        style.setLinearGradient(parseLinearGradient(value));
                    } else if (!value.contains("url(")) {
                        style.setBackgroundColor(parseColor(value, style.getBackgroundColor()));
                    }
                    style.markDeclared("background");
                    break;
                case "background-image":
                    if (value.contains("url(")) {
                        style.setBackgroundImage(extractUrl(value));
                    } else {
                        style.setLinearGradient(parseLinearGradient(value));
                    }
                    style.markDeclared("background-image");
                    break;
                case "background-size":
                    style.setBackgroundSize(value.trim().toLowerCase());
                    style.markDeclared("background-size");
                    break;
                case "object-fit":
                    style.setObjectFit(value.trim().toLowerCase());
                    style.markDeclared("object-fit");
                    break;
                case "transform":
                    applyTransform(value, style);
                    style.markDeclared("transform");
                    break;
                case "transition":
                    applyTransition(value, style);
                    style.markDeclared("transition");
                    break;
                case "vertical-align":
                    style.setVerticalAlign(parseVerticalAlign(value));
                    style.markDeclared("vertical-align");
                    break;
                case "border-color":
                    style.setBorderColor(parseColor(value, style.getBorderColor()));
                    style.markDeclared("border-color");
                    break;
                case "border-top-color":
                    style.setBorderTopColor(parseColor(value, style.getBorderTopColor()));
                    style.markDeclared("border-top-color");
                    break;
                case "border-right-color":
                    style.setBorderRightColor(parseColor(value, style.getBorderRightColor()));
                    style.markDeclared("border-right-color");
                    break;
                case "border-bottom-color":
                    style.setBorderBottomColor(parseColor(value, style.getBorderBottomColor()));
                    style.markDeclared("border-bottom-color");
                    break;
                case "border-left-color":
                    style.setBorderLeftColor(parseColor(value, style.getBorderLeftColor()));
                    style.markDeclared("border-left-color");
                    break;
                case "border":
                    applyBorderShorthand(value, style, -1);
                    style.markDeclared("border");
                    break;
                case "border-top":
                    applyBorderShorthand(value, style, 0);
                    style.markDeclared("border-top");
                    break;
                case "border-right":
                    applyBorderShorthand(value, style, 1);
                    style.markDeclared("border-right");
                    break;
                case "border-bottom":
                    applyBorderShorthand(value, style, 2);
                    style.markDeclared("border-bottom");
                    break;
                case "border-left":
                    applyBorderShorthand(value, style, 3);
                    style.markDeclared("border-left");
                    break;
                case "border-width":
                    style.setBorderWidth(nonNegative(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, false)));
                    style.markDeclared("border-width");
                    break;
                case "border-top-width":
                    style.setBorderTopWidth(nonNegative(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, false)));
                    style.markDeclared("border-top-width");
                    break;
                case "border-right-width":
                    style.setBorderRightWidth(nonNegative(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, false)));
                    style.markDeclared("border-right-width");
                    break;
                case "border-bottom-width":
                    style.setBorderBottomWidth(nonNegative(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, false)));
                    style.markDeclared("border-bottom-width");
                    break;
                case "border-left-width":
                    style.setBorderLeftWidth(nonNegative(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, false)));
                    style.markDeclared("border-left-width");
                    break;
                case "width":
                    style.setWidth(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, true));
                    style.markDeclared("width");
                    break;
                case "height":
                    style.setHeight(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, true));
                    style.markDeclared("height");
                    break;
                case "min-width":
                    style.setMinWidth(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, true));
                    style.markDeclared("min-width");
                    break;
                case "max-width":
                    style.setMaxWidth(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, true));
                    style.markDeclared("max-width");
                    break;
                case "min-height":
                    style.setMinHeight(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, true));
                    style.markDeclared("min-height");
                    break;
                case "max-height":
                    style.setMaxHeight(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, true));
                    style.markDeclared("max-height");
                    break;
                case "padding-top":
                    style.setPaddingTop(nonNegative(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, false)));
                    style.markDeclared("padding-top");
                    break;
                case "padding-right":
                    style.setPaddingRight(nonNegative(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, false)));
                    style.markDeclared("padding-right");
                    break;
                case "padding-bottom":
                    style.setPaddingBottom(nonNegative(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, false)));
                    style.markDeclared("padding-bottom");
                    break;
                case "padding-left":
                    style.setPaddingLeft(nonNegative(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, false)));
                    style.markDeclared("padding-left");
                    break;
                case "margin-top":
                    style.setMarginTop(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, false));
                    style.markDeclared("margin-top");
                    break;
                case "margin-right":
                    style.setMarginRight(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, false));
                    style.markDeclared("margin-right");
                    break;
                case "margin-bottom":
                    style.setMarginBottom(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, false));
                    style.markDeclared("margin-bottom");
                    break;
                case "margin-left":
                    style.setMarginLeft(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, false));
                    style.markDeclared("margin-left");
                    break;
                case "display":
                    style.setDisplay(parseDisplay(value));
                    style.markDeclared("display");
                    break;
                case "flex-direction":
                    style.setFlexDirection(parseFlexDirection(value));
                    style.markDeclared("flex-direction");
                    break;
                case "justify-content":
                    style.setJustifyContent(parseJustifyContent(value));
                    style.markDeclared("justify-content");
                    break;
                case "align-items":
                    style.setAlignItems(parseAlignItems(value));
                    style.markDeclared("align-items");
                    break;
                case "gap":
                    style.setGap(nonNegative(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, false)));
                    style.markDeclared("gap");
                    break;
                case "grid-template-columns":
                    style.setGridColumns(parseGridColumns(value));
                    style.markDeclared("grid-template-columns");
                    break;
                case "font-size":
                    // 已在循环前统一处理（保证 line-height/em 使用元素自身字号）
                    break;
                case "line-height":
                    style.setLineHeight(parseLineHeight(value, style.getFontSize(), ctx.viewportW, ctx.viewportH));
                    style.markDeclared("line-height");
                    break;
                case "text-align":
                    style.setTextAlign(parseTextAlign(value));
                    style.markDeclared("text-align");
                    break;
                case "opacity":
                    style.setOpacity(parseFloat(value, 1.0f));
                    style.markDeclared("opacity");
                    break;
                case "position":
                    style.setPosition(parsePosition(value));
                    style.markDeclared("position");
                    break;
                case "left":
                    style.setLeft(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, true));
                    style.markDeclared("left");
                    break;
                case "top":
                    style.setTop(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, true));
                    style.markDeclared("top");
                    break;
                case "right":
                    style.setRight(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, true));
                    style.markDeclared("right");
                    break;
                case "bottom":
                    style.setBottom(parseLength(value, ctx.fontSize, ctx.viewportW, ctx.viewportH, true));
                    style.markDeclared("bottom");
                    break;
                case "z-index":
                    style.setZIndex((int) parseFloat(value, style.getZIndex()));
                    style.markDeclared("z-index");
                    break;
                case "overflow":
                    style.setOverflow(parseOverflow(value));
                    style.markDeclared("overflow");
                    break;
                case "overflow-x":
                    style.setOverflowX(parseOverflow(value));
                    style.markDeclared("overflow-x");
                    break;
                case "overflow-y":
                    style.setOverflowY(parseOverflow(value));
                    style.markDeclared("overflow-y");
                    break;
                case "border-radius":
                    style.setBorderRadius(parseBorderRadius(value));
                    style.markDeclared("border-radius");
                    break;
                case "box-shadow":
                    style.setBoxShadow(parseBoxShadow(value));
                    style.markDeclared("box-shadow");
                    break;
                case "box-sizing":
                    style.setBorderBox("border-box".equals(value.trim().toLowerCase(Locale.ROOT)));
                    style.markDeclared("box-sizing");
                    break;
                default:
                    break;
            }
        }
    }

    /** 解析 {@code border[-side]} 简写：`1px solid #333`。side: -1=四边, 0/1/2/3=上右下左。 */
    private static void applyBorderShorthand(String value, ComputedStyle style, int side) {
        String[] params = value.trim().split("\\s+");
        int width = -1;
        int color = Integer.MIN_VALUE;
        for (String param : params) {
            String token = param.trim();
            if (token.isEmpty() || "solid".equalsIgnoreCase(token) || "dashed".equalsIgnoreCase(token)
                    || "dotted".equalsIgnoreCase(token) || "none".equalsIgnoreCase(token)) {
                continue;
            }
            if (isColorToken(token)) {
                int c = parseColor(token, Integer.MIN_VALUE);
                if (c != Integer.MIN_VALUE) {
                    color = c;
                }
                continue;
            }
            int w = parseLength(token, 9, 0, 0, false);
            if (w >= 0) {
                width = w;
            }
        }
        if (width >= 0) {
            if (side < 0) {
                style.setBorderWidth(width);
            } else {
                switch (side) {
                    case 0: style.setBorderTopWidth(width); break;
                    case 1: style.setBorderRightWidth(width); break;
                    case 2: style.setBorderBottomWidth(width); break;
                    default: style.setBorderLeftWidth(width); break;
                }
            }
        }
        if (color != Integer.MIN_VALUE) {
            if (side < 0) {
                style.setBorderColor(color);
            } else {
                switch (side) {
                    case 0: style.setBorderTopColor(color); break;
                    case 1: style.setBorderRightColor(color); break;
                    case 2: style.setBorderBottomColor(color); break;
                    default: style.setBorderLeftColor(color); break;
                }
            }
        }
    }

    private static boolean isColorToken(String token) {
        String t = token.toLowerCase(Locale.ROOT);
        return t.startsWith("#") || t.startsWith("rgb(") || t.startsWith("rgba(") || isColorName(t);
    }

    private static int nonNegative(int v) {
        return v < 0 ? 0 : v;
    }

    private static int parseFontSize(String value, int parentFontSize, int viewportW, int viewportH) {
        String v = value.trim().toLowerCase(Locale.ROOT);
        if (v.endsWith("%")) {
            try {
                float pct = Float.parseFloat(v.substring(0, v.length() - 1).trim());
                return Math.max(1, Math.round(parentFontSize * pct / 100.0f));
            } catch (NumberFormatException e) {
                return parentFontSize;
            }
        }
        int size = parseLength(value, parentFontSize, viewportW, viewportH, false);
        return size > 0 ? size : parentFontSize;
    }

    private static int parseBorderRadius(String value) {
        if (value == null) {
            return 0;
        }
        String v = value.trim().toLowerCase(Locale.ROOT);
        if (v.endsWith("px")) {
            int px = parseLength(v, 9, 0, 0, false);
            return Math.max(0, px);
        }
        if (v.endsWith("%")) {
            return 0; // 百分比圆角需要元素尺寸，布局阶段无法确定，按旧行为忽略
        }
        return 0;
    }

    private static int parseLineHeight(String value, int fontSize, int viewportW, int viewportH) {
        String v = value.trim().toLowerCase(Locale.ROOT);
        if ("normal".equals(v) || v.isEmpty()) {
            return -1;
        }
        if (v.endsWith("px") || v.endsWith("em") || v.endsWith("rem") || v.endsWith("vw") || v.endsWith("vh")) {
            int px = parseLength(value, fontSize, viewportW, viewportH, false);
            return px > 0 ? px : -1;
        }
        try {
            float multiplier = Float.parseFloat(v);
            return Math.round(multiplier * fontSize);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ==================== 颜色解析 ====================

    /**
     * Parses a CSS color.
     * Supports #RGB, #RRGGBB, #RRGGBBAA, rgb(), rgba() and common CSS color names.
     */
    public static int parseColor(String value, int defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) {
            return defaultValue;
        }
        Integer named = NAMED_COLORS.get(trimmed);
        if (named != null) {
            return named;
        }
        if ("transparent".equals(trimmed)) {
            return 0x00000000;
        }

        if (trimmed.startsWith("rgba(") && trimmed.endsWith(")")) {
            return parseRgbColor(trimmed.substring(5, trimmed.length() - 1), true, defaultValue);
        }
        if (trimmed.startsWith("rgb(") && trimmed.endsWith(")")) {
            return parseRgbColor(trimmed.substring(4, trimmed.length() - 1), false, defaultValue);
        }

        if (!trimmed.startsWith("#")) {
            return defaultValue;
        }
        String hex = trimmed.substring(1);
        try {
            switch (hex.length()) {
                case 3: { // #RGB -> #RRGGBB
                    int r = Character.digit(hex.charAt(0), 16);
                    int g = Character.digit(hex.charAt(1), 16);
                    int b = Character.digit(hex.charAt(2), 16);
                    if (r < 0 || g < 0 || b < 0) {
                        return defaultValue;
                    }
                    r = r * 16 + r;
                    g = g * 16 + g;
                    b = b * 16 + b;
                    return 0xFF000000 | (r << 16) | (g << 8) | b;
                }
                case 6: { // #RRGGBB
                    return 0xFF000000 | Integer.parseInt(hex, 16);
                }
                case 8: { // #RRGGBBAA -> ARGB
                    int r = Integer.parseInt(hex.substring(0, 2), 16);
                    int g = Integer.parseInt(hex.substring(2, 4), 16);
                    int b = Integer.parseInt(hex.substring(4, 6), 16);
                    int a = Integer.parseInt(hex.substring(6, 8), 16);
                    return (a << 24) | (r << 16) | (g << 8) | b;
                }
                default:
                    return defaultValue;
            }
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static final Map<String, Integer> NAMED_COLORS = createNamedColors();

    private static Map<String, Integer> createNamedColors() {
        Map<String, Integer> m = new HashMap<>();
        m.put("black", 0xFF000000);
        m.put("silver", 0xFFC0C0C0);
        m.put("gray", 0xFF808080);
        m.put("grey", 0xFF808080);
        m.put("white", 0xFFFFFFFF);
        m.put("maroon", 0xFF800000);
        m.put("red", 0xFFFF0000);
        m.put("purple", 0xFF800080);
        m.put("fuchsia", 0xFFFF00FF);
        m.put("green", 0xFF008000);
        m.put("lime", 0xFF00FF00);
        m.put("olive", 0xFF808000);
        m.put("yellow", 0xFFFFFF00);
        m.put("navy", 0xFF000080);
        m.put("blue", 0xFF0000FF);
        m.put("teal", 0xFF008080);
        m.put("aqua", 0xFF00FFFF);
        m.put("cyan", 0xFF00FFFF);
        m.put("orange", 0xFFFFA500);
        m.put("pink", 0xFFFFC0CB);
        m.put("brown", 0xFFA52A2A);
        m.put("gold", 0xFFFFD700);
        m.put("indigo", 0xFF4B0082);
        m.put("violet", 0xFFEE82EE);
        m.put("magenta", 0xFFFF00FF);
        m.put("darkgray", 0xFFA9A9A9);
        m.put("darkgrey", 0xFFA9A9A9);
        m.put("lightgray", 0xFFD3D3D3);
        m.put("lightgrey", 0xFFD3D3D3);
        m.put("dimgray", 0xFF696969);
        m.put("slategray", 0xFF708090);
        m.put("slategrey", 0xFF708090);
        m.put("crimson", 0xFFDC143C);
        m.put("tomato", 0xFFFF6347);
        m.put("coral", 0xFFFF7F50);
        m.put("salmon", 0xFFFA8072);
        m.put("khaki", 0xFFF0E68C);
        m.put("beige", 0xFFF5F5DC);
        m.put("ivory", 0xFFFFFFF0);
        m.put("lavender", 0xFFE6E6FA);
        m.put("plum", 0xFFDDA0DD);
        m.put("orchid", 0xFFDA70D6);
        m.put("turquoise", 0xFF40E0D0);
        m.put("skyblue", 0xFF87CEEB);
        m.put("steelblue", 0xFF4682B4);
        m.put("royalblue", 0xFF4169E1);
        m.put("midnightblue", 0xFF191970);
        m.put("forestgreen", 0xFF228B22);
        m.put("seagreen", 0xFF2E8B57);
        m.put("darkgreen", 0xFF006400);
        m.put("darkred", 0xFF8B0000);
        m.put("firebrick", 0xFFB22222);
        m.put("saddlebrown", 0xFF8B4513);
        m.put("peru", 0xFFCD853F);
        m.put("tan", 0xFFD2B48C);
        m.put("wheat", 0xFFF5DEB3);
        m.put("chocolate", 0xFFD2691E);
        return java.util.Collections.unmodifiableMap(m);
    }

    private static int parseRgbColor(String inner, boolean hasAlpha, int defaultValue) {
        try {
            String[] parts = inner.split(",");
            if (hasAlpha && parts.length >= 4) {
                int r = clamp255(parseIntOrPercent(parts[0].trim()));
                int g = clamp255(parseIntOrPercent(parts[1].trim()));
                int b = clamp255(parseIntOrPercent(parts[2].trim()));
                float a = Math.max(0f, Math.min(1f, Float.parseFloat(parts[3].trim())));
                int alpha = (int) (a * 255);
                return (alpha << 24) | (r << 16) | (g << 8) | b;
            } else if (!hasAlpha && parts.length >= 3) {
                int r = clamp255(parseIntOrPercent(parts[0].trim()));
                int g = clamp255(parseIntOrPercent(parts[1].trim()));
                int b = clamp255(parseIntOrPercent(parts[2].trim()));
                return 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        } catch (NumberFormatException e) {
            // fall through
        }
        return defaultValue;
    }

    /** 解析整数或百分比（如 "50%" -> 128, "128" -> 128） */
    private static int parseIntOrPercent(String s) {
        if (s.endsWith("%")) {
            float p = Float.parseFloat(s.substring(0, s.length() - 1));
            return Math.round(p * 255f / 100f);
        }
        return Integer.parseInt(s);
    }

    private static int clamp255(int v) {
        return Math.max(0, Math.min(255, v));
    }

    /**
     * Parses a size value. Kept for compatibility.
     *
     * @return pixels, -1 for auto, {@link #PERCENT} for percentages
     */
    public static int parseSize(String value) {
        if (value == null) {
            return -1;
        }
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        if ("auto".equals(trimmed)) {
            return -1;
        }
        if (trimmed.endsWith("%")) {
            return PERCENT;
        }
        if (trimmed.endsWith("px")) {
            trimmed = trimmed.substring(0, trimmed.length() - 2).trim();
        }
        try {
            return Integer.parseInt(trimmed);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static ComputedStyle.DisplayType parseDisplay(String value) {
        if (value == null) {
            return ComputedStyle.DisplayType.BLOCK;
        }
        switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "flex":   return ComputedStyle.DisplayType.FLEX;
            case "inline": return ComputedStyle.DisplayType.INLINE;
            case "inline-block": return ComputedStyle.DisplayType.INLINE_BLOCK;
            case "grid":   return ComputedStyle.DisplayType.GRID;
            case "none":   return ComputedStyle.DisplayType.NONE;
            default:       return ComputedStyle.DisplayType.BLOCK;
        }
    }

    private static int parseGridColumns(String value) {
        if (value == null) return 0;
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        if (trimmed.startsWith("repeat(") && trimmed.endsWith(")")) {
            String inner = trimmed.substring(7, trimmed.length() - 1);
            String[] parts = inner.split(",");
            try {
                return Integer.parseInt(parts[0].trim());
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        String[] tokens = trimmed.split("\\s+");
        int count = 0;
        for (String t : tokens) {
            if (t.equals("1fr") || t.endsWith("fr") || t.endsWith("px") || t.equals("auto")) {
                count++;
            }
        }
        return count;
    }

    private static ComputedStyle.FlexDirection parseFlexDirection(String value) {
        if (value == null) {
            return ComputedStyle.FlexDirection.ROW;
        }
        switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "column": return ComputedStyle.FlexDirection.COLUMN;
            default:       return ComputedStyle.FlexDirection.ROW;
        }
    }

    private static ComputedStyle.JustifyContent parseJustifyContent(String value) {
        if (value == null) {
            return ComputedStyle.JustifyContent.FLEX_START;
        }
        switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "center":        return ComputedStyle.JustifyContent.CENTER;
            case "flex-end":      return ComputedStyle.JustifyContent.FLEX_END;
            case "space-between": return ComputedStyle.JustifyContent.SPACE_BETWEEN;
            case "space-around":  return ComputedStyle.JustifyContent.SPACE_AROUND;
            default:              return ComputedStyle.JustifyContent.FLEX_START;
        }
    }

    private static ComputedStyle.AlignItems parseAlignItems(String value) {
        if (value == null) {
            return ComputedStyle.AlignItems.FLEX_START;
        }
        switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "center":   return ComputedStyle.AlignItems.CENTER;
            case "flex-end": return ComputedStyle.AlignItems.FLEX_END;
            case "stretch":  return ComputedStyle.AlignItems.STRETCH;
            default:         return ComputedStyle.AlignItems.FLEX_START;
        }
    }

    private static ComputedStyle.TextAlign parseTextAlign(String value) {
        if (value == null) {
            return ComputedStyle.TextAlign.LEFT;
        }
        switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "center": return ComputedStyle.TextAlign.CENTER;
            case "right":  return ComputedStyle.TextAlign.RIGHT;
            default:       return ComputedStyle.TextAlign.LEFT;
        }
    }

    private static float parseFloat(String value, float defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        try {
            return Float.parseFloat(value.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static ComputedStyle.PositionType parsePosition(String value) {
        if (value == null) return ComputedStyle.PositionType.STATIC;
        switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "relative": return ComputedStyle.PositionType.RELATIVE;
            case "absolute": return ComputedStyle.PositionType.ABSOLUTE;
            case "fixed":    return ComputedStyle.PositionType.FIXED;
            default:         return ComputedStyle.PositionType.STATIC;
        }
    }

    private static ComputedStyle.Overflow parseOverflow(String value) {
        if (value == null) return ComputedStyle.Overflow.VISIBLE;
        switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "hidden": return ComputedStyle.Overflow.HIDDEN;
            case "scroll": return ComputedStyle.Overflow.SCROLL;
            case "auto":   return ComputedStyle.Overflow.AUTO;
            default:       return ComputedStyle.Overflow.VISIBLE;
        }
    }

    private static ComputedStyle.LinearGradient parseLinearGradient(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        int start = trimmed.indexOf('(');
        int end = trimmed.lastIndexOf(')');
        if (start < 0 || end < 0 || end < start) return null;
        String inner = trimmed.substring(start + 1, end).trim();
        if (inner.isEmpty()) return null;

        List<String> parts = splitTopLevel(inner);
        if (parts.size() < 2) return null;

        ComputedStyle.GradientDir dir = ComputedStyle.GradientDir.TO_BOTTOM;
        int colorIdx = 0;

        String first = parts.get(0).trim().toLowerCase(Locale.ROOT);
        if (first.startsWith("to ")) {
            switch (first) {
                case "to top":    dir = ComputedStyle.GradientDir.TO_TOP;    break;
                case "to bottom": dir = ComputedStyle.GradientDir.TO_BOTTOM; break;
                case "to left":   dir = ComputedStyle.GradientDir.TO_LEFT;   break;
                case "to right":  dir = ComputedStyle.GradientDir.TO_RIGHT;  break;
                default: dir = ComputedStyle.GradientDir.TO_BOTTOM;
            }
            colorIdx = 1;
        } else if (first.endsWith("deg")) {
            try {
                double deg = Double.parseDouble(first.substring(0, first.length() - 3).trim());
                dir = degToDir(deg);
                colorIdx = 1;
            } catch (NumberFormatException ignored) { }
        }

        if (colorIdx + 1 >= parts.size()) return null;
        int c1 = parseColor(parts.get(colorIdx), 0);
        int c2 = parseColor(parts.get(colorIdx + 1), 0);
        if (c1 == 0 && c2 == 0) return null;

        return new ComputedStyle.LinearGradient(dir, c1, c2);
    }

    private static ComputedStyle.GradientDir degToDir(double deg) {
        double d = ((deg % 360) + 360) % 360;
        if (d >= 315 || d < 45)   return ComputedStyle.GradientDir.TO_TOP;
        if (d >= 45  && d < 135)  return ComputedStyle.GradientDir.TO_RIGHT;
        if (d >= 135 && d < 225)  return ComputedStyle.GradientDir.TO_BOTTOM;
        return ComputedStyle.GradientDir.TO_LEFT;
    }

    private static ComputedStyle.BoxShadow parseBoxShadow(String value) {
        if (value == null || value.trim().isEmpty()) return null;
        List<String> parts = splitTopLevel(value);
        if (parts.size() != 1) {
            value = parts.get(0);
        }
        List<String> tokens = tokenizeShadow(value);
        if (tokens.size() < 2) return null;

        int offsetX = 0, offsetY = 0, blur = 0, spread = 0, color = 0x80000000;
        int[] ints = new int[4];
        int intCount = 0;

        for (String tok : tokens) {
            String t = tok.trim();
            if (isColorToken(t)) {
                color = parseColor(t, 0x80000000);
                continue;
            }
            int sz = parseSize(t);
            if (sz != -1 || t.equals("0") || t.equals("0px")) {
                int real = (t.equals("0") || t.equals("0px")) ? 0 : sz;
                if (intCount < 4) ints[intCount++] = real;
            }
        }
        if (intCount >= 2) {
            offsetX = ints[0];
            offsetY = ints[1];
            if (intCount >= 3) blur = ints[2];
            if (intCount >= 4) spread = ints[3];
        }
        if (offsetX == 0 && offsetY == 0 && blur == 0 && spread == 0) return null;
        return new ComputedStyle.BoxShadow(offsetX, offsetY, blur, spread, color);
    }

    private static boolean isColorName(String v) {
        if (v == null) return false;
        return NAMED_COLORS.containsKey(v.trim().toLowerCase(Locale.ROOT))
                || "transparent".equalsIgnoreCase(v.trim());
    }

    private static List<String> tokenizeShadow(String s) {
        List<String> tokens = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') depth--;
            if ((c == ' ' || c == '\t') && depth == 0) {
                if (sb.length() > 0) {
                    tokens.add(sb.toString());
                    sb.setLength(0);
                }
            } else {
                sb.append(c);
            }
        }
        if (sb.length() > 0) tokens.add(sb.toString());
        return tokens;
    }

    // ===== 1.3：图片 URL / transform / transition =====

    /** 从 url(...) 中提取资源路径（保留原文中的引号，交给 HtmlImages 规范化）。 */
    private static String extractUrl(String value) {
        int idx = value.indexOf("url(");
        if (idx < 0) return null;
        int end = value.indexOf(')', idx + 4);
        if (end < 0) return null;
        return value.substring(idx + 4, end).trim();
    }

    /** 解析 transform: translate(x, y) scale(s)；只支持这两个函数（受限语义）。 */
    private static void applyTransform(String value, ComputedStyle style) {
        String v = value.toLowerCase(Locale.ROOT).trim();
        int t = v.indexOf("translate(");
        if (t >= 0) {
            int end = v.indexOf(')', t);
            if (end > t) {
                String[] parts = v.substring(t + 10, end).split(",");
                if (parts.length >= 1) style.setTransformTranslateX(parseFloatSafe(parts[0].replace("px", "").trim(), 0f));
                if (parts.length >= 2) style.setTransformTranslateY(parseFloatSafe(parts[1].replace("px", "").trim(), 0f));
            }
        }
        int s = v.indexOf("scale(");
        if (s >= 0) {
            int end = v.indexOf(')', s);
            if (end > s) {
                style.setTransformScale(parseFloatSafe(v.substring(s + 6, end).trim(), 1f));
            }
        }
    }

    /** 解析 vertical-align。 */
    private static ComputedStyle.VerticalAlign parseVerticalAlign(String value) {
        String v = value.trim().toLowerCase(Locale.ROOT);
        if ("middle".equals(v)) return ComputedStyle.VerticalAlign.MIDDLE;
        if ("top".equals(v) || "text-top".equals(v)) return ComputedStyle.VerticalAlign.TOP;
        if ("bottom".equals(v) || "text-bottom".equals(v)) return ComputedStyle.VerticalAlign.BOTTOM;
        return ComputedStyle.VerticalAlign.BASELINE;
    }

    /** 解析 transition: <property> <duration>ms[, ...]；只记录第一个时长，逗号分隔多个属性。 */
    private static void applyTransition(String value, ComputedStyle style) {
        String v = value.toLowerCase(Locale.ROOT);
        int ms = 0;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d+(?:\\.\\d+)?)\\s*(ms|s)\\b").matcher(v);
        if (m.find()) {
            while (true) {
                float num = parseFloatSafe(m.group(1), 0f);
                ms = Math.max(ms, Math.round("s".equals(m.group(2)) ? num * 1000f : num));
                if (!m.find()) break;
            }
        }
        style.setTransitionDuration(ms);
        for (String part : v.split(",")) {
            String prop = part.trim().split("\\s+")[0];
            if (!prop.isEmpty() && !prop.matches("\\d.*")) {
                style.addTransitionProperty(prop);
            }
        }
    }

    private static float parseFloatSafe(String s, float fallback) {
        try {
            return Float.parseFloat(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
