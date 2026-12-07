package com.htmlcraft.api.layout;

import com.htmlcraft.api.core.HtmlElement;
import com.htmlcraft.api.core.HtmlNode;
import com.htmlcraft.api.core.HtmlText;
import com.htmlcraft.api.style.ComputedStyle;
import com.htmlcraft.api.style.StyleCalculator;
import com.htmlcraft.api.style.ComputedStyle.AlignItems;
import com.htmlcraft.api.style.ComputedStyle.DisplayType;
import com.htmlcraft.api.style.ComputedStyle.FlexDirection;
import com.htmlcraft.api.style.ComputedStyle.JustifyContent;
import com.htmlcraft.api.style.ComputedStyle.PositionType;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * 布局引擎，递归计算 DOM 树中每个元素的位置和尺寸。
 * <p>支持 Block 布局（块级垂直堆叠 + 行内水平流）和 Flex 布局（ROW / COLUMN）。
 * <p>同时处理 HtmlText 文本节点，为其创建虚拟 LayoutNode 以支持精确布局。
 */
public class LayoutEngine {

    /** 1.3：最近一次 layout 的 viewport（用于 position:fixed 的坐标基准）。 */
    private static int viewportW;
    private static int viewportH;
    /** root 内容区原点（padding + border 之后）。 */
    private static int rootContentX;
    private static int rootContentY;

    private LayoutEngine() {
    }

    /**
     * 执行布局计算。
     */
    public static LayoutNode layout(HtmlElement root, int contentWidth, int contentHeight) {
        LayoutNode rootNode = new LayoutNode(root);
        rootNode.setWidth(contentWidth);
        rootNode.setHeight(contentHeight);
        int prevW = viewportW, prevH = viewportH, prevX = rootContentX, prevY = rootContentY;
        viewportW = contentWidth;
        viewportH = contentHeight;
        ComputedStyle rootStyle = root != null ? getStyle(root) : null;
        if (rootStyle != null) {
            rootContentX = rootStyle.getPadding()[3] + rootStyle.getBorderLeftWidth();
            rootContentY = rootStyle.getPadding()[0] + rootStyle.getBorderTopWidth();
        } else {
            rootContentX = 0;
            rootContentY = 0;
        }
        try {
            rootNode.setMeasuredWidth(contentWidth);
            rootNode.setMeasuredHeight(contentHeight);

            // 第一遍：measure（后序），把每个元素的 used 宽高写入缓存
            Map<HtmlElement, Measurement> measurements = new IdentityHashMap<>();
            measureTree(root, contentWidth, contentHeight, measurements);

            // 第二遍：arrange，只消费缓存，不再按内容回填父尺寸
            layoutChildren(rootNode, contentWidth, contentHeight, measurements);
        } finally {
            viewportW = prevW;
            viewportH = prevH;
            rootContentX = prevX;
            rootContentY = prevY;
        }
        return rootNode;
    }

    /**
     * 递归布局子元素。
     * 1. 收集文本节点并布局到父容器内容区
     * 2. 收集元素节点并分发到 Block/Flex/Grid 布局
     * 3. 布局 absolute 定位元素
     */
    private static void layoutChildren(LayoutNode parent, int availableWidth, int availableHeight,
                                       Map<HtmlElement, Measurement> measurements) {
        HtmlElement element = parent.getElement();
        ComputedStyle style = getStyle(element);
        if (style.getDisplay() == DisplayType.NONE) return;

        int[] padding = style.getPadding();
        int contentX = padding[3] + style.getBorderLeftWidth();
        int contentY = padding[0] + style.getBorderTopWidth();
        int contentW = Math.max(0, availableWidth - padding[1] - padding[3] - style.getHorizontalBorder());
        int contentH = Math.max(0, availableHeight - padding[0] - padding[2] - style.getVerticalBorder());

        // 收集文本节点和元素节点
        List<HtmlText> textNodes = new ArrayList<>();
        List<HtmlElement> flowElements = new ArrayList<>();
        List<HtmlElement> absChildren = new ArrayList<>();
        List<HtmlElement> fixedChildren = new ArrayList<>();

        for (HtmlNode node : element.children()) {
            if (node.isText()) {
                String t = ((HtmlText) node).text();
                if (t != null && !t.trim().isEmpty()) {
                    textNodes.add((HtmlText) node);
                }
            } else if (node.isElement()) {
                HtmlElement c = (HtmlElement) node;
                ComputedStyle cs = getStyle(c);
                if (cs.getDisplay() == DisplayType.NONE) continue;
                PositionType pt = cs.getPosition();
                if (pt == PositionType.FIXED) {
                    fixedChildren.add(c);
                } else if (pt == PositionType.ABSOLUTE) {
                    absChildren.add(c);
                } else {
                    flowElements.add(c);
                }
            }
        }

        // --- 2.0-M1：文本与元素混排（容器同时含文本与流式子元素时按 DOM 顺序排列） ---
        boolean mixedFlow = !textNodes.isEmpty() && !flowElements.isEmpty();
        if (mixedFlow) {
            layoutMixedFlow(parent, element, style, contentX, contentY, contentW, measurements);
        } else {
            // --- 布局文本节点（垂直居中排列） ---
            if (!textNodes.isEmpty()) {
                layoutTextNodes(parent, style, contentX, contentY, contentW, textNodes);
            }

            // 计算文本占用的底部位置
            int textBottom = contentY;
            for (LayoutNode child : parent.getChildren()) {
                if (child.isTextNode()) {
                    textBottom = Math.max(textBottom, child.getY() + child.getHeight());
                }
            }

            // --- 布局元素节点（在文本之后） ---
            int elementStartY = textBottom;
            if (textBottom > contentY) {
                elementStartY = textBottom + 4;
            }
            int remainingH = Math.max(0, contentY + contentH - elementStartY);

            if (!flowElements.isEmpty()) {
                if (style.getDisplay() == DisplayType.FLEX) {
                    layoutFlex(parent, style, contentX, elementStartY, contentW, remainingH, flowElements, measurements);
                } else if (style.getDisplay() == DisplayType.GRID && style.getGridColumns() > 0) {
                    layoutGrid(parent, style, contentX, elementStartY, contentW, remainingH, flowElements, measurements);
                } else {
                    layoutBlock(parent, style, contentX, elementStartY, contentW, remainingH, flowElements, measurements);
                }
            }
        }

        // --- 布局 absolute 元素 ---
        int parentContentW = Math.max(1, parent.getWidth() - padding[1] - padding[3] - style.getHorizontalBorder());
        int parentContentH = Math.max(1, parent.getHeight() - padding[0] - padding[2] - style.getVerticalBorder());
        for (HtmlElement abs : absChildren) {
            ComputedStyle cs = getStyle(abs);
            int[] margin = cs.getMargin();
            int childW = explicitWidth(cs, parentContentW);
            if (childW < 0) {
                childW = measuredWidth(abs, measurements, 0);
                if (childW <= 0) childW = 30;
            }
            int childH = cs.getHeight() >= 0
                    ? clampBox(boxHeight(cs, parentContentH), cs.getMinHeight(), cs.getMaxHeight(), parentContentH)
                    : measuredHeight(abs, measurements, childW);
            childH = clampBox(childH, cs.getMinHeight(), cs.getMaxHeight(), parentContentH);

            int cx = contentX + margin[3];
            int cy = contentY + margin[0];
            int L = cs.getLeft(), R = cs.getRight(), T = cs.getTop(), B = cs.getBottom();
            int UNSET = Integer.MIN_VALUE;

            if (L != UNSET) {
                cx = contentX + StyleCalculator.resolveLength(L, parentContentW) + margin[3];
            } else if (R != UNSET) {
                cx = contentX + parentContentW - childW - margin[1] - StyleCalculator.resolveLength(R, parentContentW);
            }
            if (T != UNSET) {
                cy = contentY + StyleCalculator.resolveLength(T, parentContentH) + margin[0];
            } else if (B != UNSET) {
                cy = contentY + parentContentH - childH - margin[2] - StyleCalculator.resolveLength(B, parentContentH);
            }
            LayoutNode childNode = createChildNode(parent, abs, cx, cy, childW, childH);
            layoutChildren(childNode, childW, childH, measurements);
        }

        // --- 布局 fixed 元素：坐标相对 viewport，不参与父流 ---
        for (HtmlElement fixed : fixedChildren) {
            ComputedStyle cs = getStyle(fixed);
            int[] margin = cs.getMargin();
            int childW = explicitWidth(cs, viewportW);
            if (childW < 0) {
                childW = measuredWidth(fixed, measurements, 0);
                if (childW <= 0) childW = 30;
            }
            int childH = cs.getHeight() >= 0
                    ? clampBox(boxHeight(cs, viewportH), cs.getMinHeight(), cs.getMaxHeight(), viewportH)
                    : measuredHeight(fixed, measurements, childW);
            childH = clampBox(childH, cs.getMinHeight(), cs.getMaxHeight(), viewportH);

            int cx = rootContentX + margin[3];
            int cy = rootContentY + margin[0];
            int L = cs.getLeft(), R = cs.getRight(), T = cs.getTop(), B = cs.getBottom();
            int UNSET = Integer.MIN_VALUE;
            if (L != UNSET) {
                cx = rootContentX + StyleCalculator.resolveLength(L, viewportW) + margin[3];
            } else if (R != UNSET) {
                cx = rootContentX + viewportW - childW - margin[1] - StyleCalculator.resolveLength(R, viewportW);
            }
            if (T != UNSET) {
                cy = rootContentY + StyleCalculator.resolveLength(T, viewportH) + margin[0];
            } else if (B != UNSET) {
                cy = rootContentY + viewportH - childH - margin[2] - StyleCalculator.resolveLength(B, viewportH);
            }
            LayoutNode childNode = createChildNode(parent, fixed, cx, cy, childW, childH);
            layoutChildren(childNode, childW, childH, measurements);
        }

        // 父尺寸定稿：只补固定像素高度（宽度在 measure 阶段已定），不再按内容回填宽度
        finalizeAutoHeight(parent, style, availableHeight);
    }

    /**
     * 布局文本节点：垂直居中排列在父容器内容区。
     */
    private static void layoutTextNodes(LayoutNode parent, ComputedStyle style,
                                        int contentX, int contentY, int contentW,
                                        List<HtmlText> textNodes) {
        int fontSize = Math.max(8, style.getFontSize());
        int lineH = style.getLineHeight() > 0 ? style.getLineHeight() : Math.max(14, fontSize + 2);
        int totalTextH = textNodes.size() * lineH;

        int availableH = Math.max(1, parent.getHeight() - style.getPadding()[0] - style.getPadding()[2]);
        int startOffset = Math.max(0, (availableH - totalTextH) / 2);
        int curY = contentY + startOffset;

        ComputedStyle.TextAlign align = style.getTextAlign();

        for (HtmlText textNode : textNodes) {
            String text = textNode.text();
            if (text == null || text.isEmpty()) continue;

            int textW = estimateTextWidth(text, fontSize);
            int lines = Math.max(1, (textW + Math.max(1, contentW) - 1) / Math.max(1, contentW));
            int textH = lines * lineH;

            int drawX = contentX;
            if (align == ComputedStyle.TextAlign.CENTER) {
                drawX = contentX + (contentW - textW) / 2;
            } else if (align == ComputedStyle.TextAlign.RIGHT) {
                drawX = contentX + contentW - textW;
            }

            LayoutNode textLayout = new LayoutNode(textNode);
            textLayout.setX(drawX);
            textLayout.setY(curY);
            textLayout.setWidth(textW);
            textLayout.setHeight(textH);
            parent.addChild(textLayout);

            curY += textH;
        }
    }

    /**
     * 2.0-M1：文本与元素混排。文本与 inline 元素同行排列，块级元素另起一行占满内容宽度。
     */
    private static void layoutMixedFlow(LayoutNode parent, HtmlElement parentEl, ComputedStyle style,
                                        int contentX, int contentY, int contentW,
                                        Map<HtmlElement, Measurement> measurements) {
        int fontSize = Math.max(8, style.getFontSize());
        int lineH = style.getLineHeight() > 0 ? style.getLineHeight() : Math.max(14, fontSize + 2);
        int x = contentX;
        int y = contentY;
        int currentLineH = lineH;

        for (HtmlNode node : parentEl.children()) {
            if (node.isText()) {
                String text = ((HtmlText) node).text();
                if (text == null || text.trim().isEmpty()) continue;
                int avail = Math.max(1, contentX + contentW - x);
                int naturalW = estimateTextWidth(text, fontSize);
                int w = Math.min(naturalW, avail);
                int lines = Math.max(1, (naturalW + w - 1) / Math.max(1, w));
                int h = lines * lineH;
                if (x > contentX && x + w > contentX + contentW) {
                    x = contentX;
                    y += currentLineH;
                    currentLineH = lineH;
                    w = Math.min(naturalW, contentW);
                }
                LayoutNode tn = new LayoutNode((HtmlText) node);
                tn.setX(x);
                tn.setY(y);
                tn.setWidth(w);
                tn.setHeight(h);
                parent.addChild(tn);
                x += w;
                currentLineH = Math.max(currentLineH, h);
            } else if (node.isElement()) {
                HtmlElement el = (HtmlElement) node;
                ComputedStyle cs = getStyle(el);
                if (cs.getDisplay() == DisplayType.NONE || cs.getPosition() == PositionType.ABSOLUTE
                        || cs.getPosition() == PositionType.FIXED) continue;
                boolean inline = cs.getDisplay() == DisplayType.INLINE || cs.getDisplay() == DisplayType.INLINE_BLOCK;
                int[] margin = cs.getMargin();
                int w;
                int h;
                if (inline) {
                    w = explicitWidth(cs, contentW);
                    if (w < 0) {
                        w = measuredWidth(el, measurements, 1);
                        if (w <= 0) w = 1;
                    }
                    h = cs.getHeight() >= 0
                            ? clampBox(boxHeight(cs, contentW), cs.getMinHeight(), cs.getMaxHeight(), contentW)
                            : Math.max(lineH, measuredHeight(el, measurements, w));
                } else {
                    int available = Math.max(1, contentW - margin[1] - margin[3]);
                    w = explicitWidth(cs, contentW);
                    if (w < 0) w = measuredWidth(el, measurements, available);
                    h = cs.getHeight() >= 0
                            ? clampBox(boxHeight(cs, contentW), cs.getMinHeight(), cs.getMaxHeight(), contentW)
                            : measureHeight(el, w);
                }
                if (inline) {
                    if (x > contentX && x + w > contentX + contentW) {
                        x = contentX;
                        y += currentLineH;
                        currentLineH = lineH;
                    }
                    x += margin[3];
                    int boxH = h + margin[0] + margin[2];
                    int lineStart = y;
                    int vaOffset;
                    switch (cs.getVerticalAlign()) {
                        case TOP:
                            vaOffset = 0;
                            break;
                        case MIDDLE:
                            vaOffset = Math.max(0, (currentLineH - boxH) / 2);
                            break;
                        case BOTTOM:
                            vaOffset = Math.max(0, currentLineH - boxH);
                            break;
                        default:
                            vaOffset = Math.max(0, (int) (currentLineH * 0.8f) - h - margin[2]);
                    }
                    LayoutNode child = createChildNode(parent, el, x, lineStart + vaOffset + margin[0], w, h);
                    layoutChildren(child, w, h, measurements);
                    x += w + margin[1];
                    currentLineH = Math.max(currentLineH, vaOffset + boxH);
                } else {
                    if (x > contentX) {
                        y += currentLineH;
                        currentLineH = lineH;
                    }
                    x = contentX + margin[3];
                    LayoutNode child = createChildNode(parent, el, x, y + margin[0], w, h);
                    layoutChildren(child, w, h, measurements);
                    y += h + margin[0] + margin[2];
                    x = contentX;
                    currentLineH = lineH;
                }
            }
        }
    }

    /**
     * 父节点尺寸定稿。
     * <p>宽度和高度在 measure 阶段已确定（显式值或内容推导值），这里只做一件事：
     * 若父节点高度为 auto，则把它设为至少能容纳所有流内子节点的像素高度。
     * <p>absolute/fixed 子节点脱离文档流，不参与定稿。
     */
    private static void finalizeAutoHeight(LayoutNode parent, ComputedStyle style, int availableHeight) {
        int[] padding = style.getPadding();
        int maxBottom = 0;
        for (LayoutNode child : parent.getChildren()) {
            HtmlElement childEl = child.getElement();
            if (childEl != null) {
                PositionType pos = getStyle(childEl).getPosition();
                if (pos == PositionType.ABSOLUTE || pos == PositionType.FIXED) continue;
            }
            maxBottom = Math.max(maxBottom, child.getY() + child.getHeight());
        }
        // 子节点坐标相对父节点 border-box（渲染时由父级累积偏移），因此这里不加 parent.getY()
        int contentH = Math.max(0, maxBottom - padding[0] - style.getBorderTopWidth());
        int height = Math.max(parent.getHeight(), contentH + padding[0] + padding[2] + style.getVerticalBorder());
        parent.setHeight(clampBox(height, style.getMinHeight(), style.getMaxHeight(), Math.max(1, availableHeight)));
    }

    // ===== 1.3：两遍布局（measure 阶段） =====

    /** measure 结果：元素在给定宽度下的 border-box 尺寸。 */
    private static final class Measurement {
        final int width;
        final int height;

        Measurement(int width, int height) {
            this.width = width;
            this.height = height;
        }
    }

    /**
     * 第一遍布局：后序遍历元素树，把每个元素在父容器给定宽度下的
     * border-box 宽高写入 measure 缓存，供 arrange 阶段直接消费。
     */
    private static void measureTree(HtmlElement element, int usedWidth, int usedHeight,
                                    Map<HtmlElement, Measurement> measurements) {
        ComputedStyle cs = getStyle(element);
        List<HtmlElement> children = new ArrayList<>();
        for (HtmlNode child : element.children()) {
            if (child.isElement()) {
                HtmlElement el = (HtmlElement) child;
                if (getStyle(el).getDisplay() != DisplayType.NONE) children.add(el);
            }
        }
        for (HtmlElement child : children) {
            int childWidth = measureChildWidth(cs, child, usedWidth);
            measureTree(child, childWidth, 0, measurements);
        }
        measurements.put(element, new Measurement(usedWidth, measureHeight(element, usedWidth)));
    }

    /**
     * 按父容器的布局方式推算子元素的 border-box 宽度（即用于测量子元素的可用宽度）。
     */
    private static int measureChildWidth(ComputedStyle parentStyle, HtmlElement child, int parentWidth) {
        ComputedStyle cs = getStyle(child);
        int[] margin = cs.getMargin();
        int reference = cs.getPosition() == PositionType.FIXED ? Math.max(1, viewportW) : parentWidth;
        int contentWidth = contentWidthFor(parentStyle, reference);
        int explicit = explicitWidth(cs, contentWidth);
        if (cs.getPosition() == PositionType.ABSOLUTE || cs.getPosition() == PositionType.FIXED) {
            return explicit >= 0 ? explicit : Math.max(30, measureWidth(child));
        }
        if (parentStyle.getDisplay() == DisplayType.FLEX) {
            if (parentStyle.getFlexDirection() == FlexDirection.ROW) {
                return explicit >= 0 ? explicit : Math.max(1, measureWidth(child));
            }
            return explicit >= 0 ? explicit : Math.max(0, contentWidth - margin[1] - margin[3]);
        }
        if (parentStyle.getDisplay() == DisplayType.GRID) {
            int cols = Math.max(1, parentStyle.getGridColumns());
            int gap = parentStyle.getGap();
            int cellW = Math.max(1, (contentWidth - gap * (cols - 1)) / cols);
            return explicit >= 0 ? explicit : Math.max(0, cellW - margin[1] - margin[3]);
        }
        if (cs.getDisplay() == DisplayType.INLINE || cs.getDisplay() == DisplayType.INLINE_BLOCK) {
            return explicit >= 0 ? explicit : Math.max(1, measureWidth(child));
        }
        return explicit >= 0 ? explicit : Math.max(0, contentWidth - margin[1] - margin[3]);
    }

    /**
     * 父元素内容盒宽度：border-box 宽度减去左右 padding 与边框。
     */
    private static int contentWidthFor(ComputedStyle style, int borderBoxWidth) {
        int[] padding = style.getPadding();
        return Math.max(0, borderBoxWidth - padding[1] - padding[3] - style.getHorizontalBorder());
    }

    /**
     * 元素的显式 border-box 宽度；auto 时返回 -1。
     */
    private static int explicitWidth(ComputedStyle cs, int reference) {
        if (cs.getWidth() < 0) return -1;
        int w = clampBox(boxWidth(cs, reference), cs.getMinWidth(), cs.getMaxWidth(), reference);
        return Math.max(0, w);
    }

    /**
     * 从 measure 缓存读取元素宽度；缓存缺失时回退到现算。
     */
    private static int measuredWidth(HtmlElement element, Map<HtmlElement, Measurement> measurements,
                                     int fallbackWidth) {
        Measurement m = measurements == null ? null : measurements.get(element);
        if (m != null && m.width > 0) return m.width;
        return fallbackWidth > 0 ? fallbackWidth : Math.max(1, measureWidth(element));
    }

    /**
     * 从 measure 缓存读取元素高度；缓存缺失时按给定宽度现算。
     */
    private static int measuredHeight(HtmlElement element, Map<HtmlElement, Measurement> measurements,
                                      int fallbackWidth) {
        Measurement m = measurements == null ? null : measurements.get(element);
        if (m != null && m.height > 0) return m.height;
        return measureHeight(element, Math.max(1, fallbackWidth));
    }

    // ===== 1.2：尺寸解析辅助 =====

    /**
     * 将已声明的宽度换算成 border-box 宽度。
     * content-box 时加上 padding 与边框；border-box 时直接使用声明值。
     */
    private static int boxWidth(ComputedStyle cs, int reference) {
        int raw = cs.getWidth();
        if (raw < 0) return -1;
        int declared = Math.max(0, StyleCalculator.resolveLength(raw, reference));
        if (cs.isBorderBox()) return declared;
        return declared + cs.getPadding()[1] + cs.getPadding()[3] + cs.getHorizontalBorder();
    }

    /** 将已声明的高度换算成 border-box 高度。 */
    private static int boxHeight(ComputedStyle cs, int reference) {
        int raw = cs.getHeight();
        if (raw < 0) return -1;
        int declared = Math.max(0, StyleCalculator.resolveLength(raw, reference));
        if (cs.isBorderBox()) return declared;
        return declared + cs.getPadding()[0] + cs.getPadding()[2] + cs.getVerticalBorder();
    }

    /** 应用 min/max 约束（三者都是 border-box 像素值）。 */
    private static int clampBox(int value, int minRaw, int maxRaw, int reference) {
        int v = value;
        if (minRaw >= 0) {
            int min = StyleCalculator.resolveLength(minRaw, reference);
            if (v < min) v = min;
        }
        if (maxRaw >= 0) {
            int max = StyleCalculator.resolveLength(maxRaw, reference);
            if (max >= 0 && v > max) v = max;
        }
        return v;
    }

    // ===== Block 布局 =====

    private static void layoutBlock(LayoutNode parent, ComputedStyle style,
                                    int x, int y, int w, int h,
                                    List<HtmlElement> flowChildren,
                                    Map<HtmlElement, Measurement> measurements) {
        int blockY = y;
        int inlineX = x;
        int lineAscent = 0;
        int maxRight = x;
        int[] padding = style.getPadding();

        for (HtmlElement child : flowChildren) {
            ComputedStyle cs = getStyle(child);
            if (cs.getDisplay() == DisplayType.NONE) continue;
            int[] margin = cs.getMargin();

            if (cs.getDisplay() == DisplayType.INLINE || cs.getDisplay() == DisplayType.INLINE_BLOCK) {
                int childW = explicitWidth(cs, w);
                if (childW < 0) childW = measuredWidth(child, measurements, 0);
                int estH = cs.getHeight() >= 0
                        ? clampBox(boxHeight(cs, h), cs.getMinHeight(), cs.getMaxHeight(), h)
                        : measuredHeight(child, measurements, childW);
                estH = clampBox(estH, cs.getMinHeight(), cs.getMaxHeight(), h);
                int childX = inlineX + margin[3];
                if (inlineX > x && childX + childW + margin[1] > x + w) {
                    blockY += lineAscent;
                    inlineX = x;
                    lineAscent = 0;
                    childX = inlineX + margin[3];
                }
                int childY = blockY + margin[0];
                LayoutNode childNode = createChildNode(parent, child, childX, childY, childW, estH);
                layoutChildren(childNode, childW, estH, measurements);
                int actualH = childNode.getHeight();
                childNode.setHeight(actualH);
                inlineX = childX + childW + margin[1];
                lineAscent = Math.max(lineAscent, actualH + margin[0] + margin[2]);
                maxRight = Math.max(maxRight, inlineX);
            } else {
                if (lineAscent > 0) {
                    blockY += lineAscent;
                    inlineX = x;
                    lineAscent = 0;
                }
                int childX = x + margin[3];
                int childY = blockY + margin[0];
                int childW = explicitWidth(cs, w);
                if (childW < 0) childW = measuredWidth(child, measurements, Math.max(0, w - margin[1] - margin[3]));
                int estH = cs.getHeight() >= 0
                        ? clampBox(boxHeight(cs, h), cs.getMinHeight(), cs.getMaxHeight(), h)
                        : measuredHeight(child, measurements, childW);
                estH = clampBox(estH, cs.getMinHeight(), cs.getMaxHeight(), h);
                LayoutNode childNode = createChildNode(parent, child, childX, childY, childW, estH);
                layoutChildren(childNode, childW, estH, measurements);
                int actualH = childNode.getHeight();
                childNode.setHeight(actualH);
                blockY = childY + actualH + margin[2];
                maxRight = Math.max(maxRight, childX + childW + margin[1]);
            }
        }

        if (lineAscent > 0) {
            blockY += lineAscent;
        }
        // 宽度与高度均由 measure 阶段确定，arrange 不再回填父尺寸
    }

    // ===== Grid 布局 =====

    private static void layoutGrid(LayoutNode parent, ComputedStyle style,
                                    int x, int y, int w, int h,
                                    List<HtmlElement> flowChildren,
                                    Map<HtmlElement, Measurement> measurements) {
        int cols = style.getGridColumns();
        if (cols <= 0) {
            layoutBlock(parent, style, x, y, w, h, flowChildren, measurements);
            return;
        }

        int gap = style.getGap();
        int cellW = Math.max(1, (w - gap * (cols - 1)) / cols);
        int actualRowW = cellW * cols + gap * (cols - 1);

        List<HtmlElement> visible = new ArrayList<>();
        for (HtmlElement child : flowChildren) {
            if (getStyle(child).getDisplay() != DisplayType.NONE) {
                visible.add(child);
            }
        }
        if (visible.isEmpty()) return;

        int maxBottom = y;
        int col = 0;
        int rowY = y;

        for (HtmlElement child : visible) {
            ComputedStyle cs = getStyle(child);
            int[] margin = cs.getMargin();

            int cellX = x + col * (cellW + gap) + margin[3];
            int cellY = rowY + margin[0];
            int childW = explicitWidth(cs, cellW);
            if (childW < 0) childW = measuredWidth(child, measurements, Math.max(0, cellW - margin[1] - margin[3]));
            int estH = cs.getHeight() >= 0
                    ? clampBox(boxHeight(cs, rowY), cs.getMinHeight(), cs.getMaxHeight(), rowY)
                    : measuredHeight(child, measurements, childW);
            estH = clampBox(estH, cs.getMinHeight(), cs.getMaxHeight(), cellW);

            LayoutNode childNode = createChildNode(parent, child, cellX, cellY, childW, estH);
            layoutChildren(childNode, childW, estH, measurements);
            int actualH = childNode.getHeight();
            childNode.setHeight(actualH);

            maxBottom = Math.max(maxBottom, cellY + actualH + margin[2]);

            col++;
            if (col >= cols) {
                col = 0;
                rowY = maxBottom + gap;
            }
        }
        // 宽度与高度均由 measure 阶段确定，arrange 不再回填父尺寸
    }

    // ===== Flex 布局 =====

    private static void layoutFlex(LayoutNode parent, ComputedStyle style,
                                   int x, int y, int w, int h,
                                   List<HtmlElement> flowChildren,
                                   Map<HtmlElement, Measurement> measurements) {
        List<HtmlElement> visible = new ArrayList<>();
        for (HtmlElement child : flowChildren) {
            if (getStyle(child).getDisplay() != DisplayType.NONE) {
                visible.add(child);
            }
        }
        if (visible.isEmpty()) return;

        FlexDirection dir = style.getFlexDirection();
        int gap = style.getGap();
        boolean isRow = dir == FlexDirection.ROW;
        int count = visible.size();

        LayoutNode[] childNodes = new LayoutNode[count];
        for (int i = 0; i < count; i++) {
            HtmlElement child = visible.get(i);
            ComputedStyle cs = getStyle(child);
            int[] margin = cs.getMargin();

            if (isRow) {
                int cw = explicitWidth(cs, w);
                if (cw < 0) cw = Math.max(1, measuredWidth(child, measurements, 1));
                int ch = cs.getHeight() >= 0
                        ? clampBox(boxHeight(cs, h), cs.getMinHeight(), cs.getMaxHeight(), h)
                        : measuredHeight(child, measurements, cw);
                ch = clampBox(ch, cs.getMinHeight(), cs.getMaxHeight(), h);
                childNodes[i] = new LayoutNode(child);
                childNodes[i].setMeasuredWidth(cw);
                childNodes[i].setMeasuredHeight(ch);
                childNodes[i].setWidth(cw);
                childNodes[i].setHeight(ch);
                layoutChildren(childNodes[i], cw, ch, measurements);
                ch = childNodes[i].getHeight();
                childNodes[i].setHeight(ch);
            } else {
                int cw = explicitWidth(cs, w);
                if (cw < 0) cw = Math.max(0, w - margin[1] - margin[3]);
                int ch = cs.getHeight() >= 0
                        ? clampBox(boxHeight(cs, h), cs.getMinHeight(), cs.getMaxHeight(), h)
                        : measuredHeight(child, measurements, cw);
                ch = clampBox(ch, cs.getMinHeight(), cs.getMaxHeight(), h);
                childNodes[i] = new LayoutNode(child);
                childNodes[i].setMeasuredWidth(cw);
                childNodes[i].setMeasuredHeight(ch);
                childNodes[i].setWidth(cw);
                childNodes[i].setHeight(ch);
                layoutChildren(childNodes[i], cw, ch, measurements);
                ch = childNodes[i].getHeight();
                childNodes[i].setHeight(ch);
            }
        }

        int[] mainSizes = new int[count];
        int[] crossSizes = new int[count];
        int[] leadMain = new int[count];
        int[] trailMain = new int[count];
        int[] leadCross = new int[count];
        int[] trailCross = new int[count];
        int totalMain = 0;

        for (int i = 0; i < count; i++) {
            HtmlElement child = visible.get(i);
            ComputedStyle cs = getStyle(child);
            int[] margin = cs.getMargin();

            if (isRow) {
                mainSizes[i] = childNodes[i].getWidth();
                crossSizes[i] = childNodes[i].getHeight();
                leadMain[i] = margin[3];
                trailMain[i] = margin[1];
                leadCross[i] = margin[0];
                trailCross[i] = margin[2];
            } else {
                crossSizes[i] = childNodes[i].getWidth();
                mainSizes[i] = childNodes[i].getHeight();
                leadMain[i] = margin[0];
                trailMain[i] = margin[2];
                leadCross[i] = margin[3];
                trailCross[i] = margin[1];
            }
            totalMain += mainSizes[i] + leadMain[i] + trailMain[i];
        }
        totalMain += gap * Math.max(0, count - 1);

        int containerMain = isRow ? w : h;
        int containerCross = isRow ? h : w;
        int freeSpace = containerMain - totalMain;

        int[] mainOffsets = computeMainOffsets(
                style.getJustifyContent(), count, mainSizes,
                leadMain, trailMain, gap, freeSpace);

        AlignItems align = style.getAlignItems();

        for (int i = 0; i < count; i++) {
            HtmlElement child = visible.get(i);
            ComputedStyle cs = getStyle(child);

            int crossSize;
            boolean crossAuto = isRow ? cs.getHeight() <= 0 : cs.getWidth() <= 0;
            if (align == AlignItems.STRETCH && crossAuto) {
                crossSize = Math.max(0, containerCross - leadCross[i] - trailCross[i]);
            } else {
                crossSize = crossSizes[i];
            }

            int crossPos = computeCrossPosition(
                    align, crossSize, containerCross, leadCross[i], trailCross[i]);

            int childX, childY, childW, childH;
            if (isRow) {
                childX = x + mainOffsets[i];
                childY = y + crossPos;
                childW = mainSizes[i];
                childH = crossSize;
            } else {
                childX = x + crossPos;
                childY = y + mainOffsets[i];
                childW = crossSize;
                childH = mainSizes[i];
            }

            childNodes[i].setX(childX);
            childNodes[i].setY(childY);
            childNodes[i].setWidth(childW);
            childNodes[i].setHeight(childH);
            parent.addChild(childNodes[i]);
        }
        // 宽度与高度均由 measure 阶段确定，arrange 不再回填父尺寸
    }

    private static int[] computeMainOffsets(JustifyContent justify, int count,
                                            int[] mainSizes, int[] leadMain,
                                            int[] trailMain, int gap, int freeSpace) {
        int[] offsets = new int[count];
        if (count == 0) return offsets;

        int base = 0;
        for (int i = 0; i < count; i++) {
            offsets[i] = base + leadMain[i];
            base += leadMain[i] + mainSizes[i] + trailMain[i];
            if (i < count - 1) base += gap;
        }

        if (freeSpace <= 0) return offsets;

        switch (justify) {
            case FLEX_START -> { /* 已计算 */ }
            case CENTER -> {
                int shift = freeSpace / 2;
                for (int i = 0; i < count; i++) offsets[i] += shift;
            }
            case FLEX_END -> {
                for (int i = 0; i < count; i++) offsets[i] += freeSpace;
            }
            case SPACE_BETWEEN -> {
                if (count > 1) {
                    int spacing = freeSpace / (count - 1);
                    for (int i = 1; i < count; i++) offsets[i] += spacing * i;
                }
            }
            case SPACE_AROUND -> {
                int spacing = freeSpace / count;
                for (int i = 0; i < count; i++) offsets[i] += spacing / 2 + spacing * i;
            }
        }
        return offsets;
    }

    private static int computeCrossPosition(AlignItems align, int childCross,
                                            int containerCross,
                                            int leadCross, int trailCross) {
        int available = containerCross - leadCross - trailCross;
        return switch (align) {
            case FLEX_START, STRETCH -> leadCross;
            case CENTER -> leadCross + (available - childCross) / 2;
            case FLEX_END -> containerCross - trailCross - childCross;
        };
    }

    // ===== 尺寸测量 =====

    private static int measureWidth(HtmlElement element) {
        ComputedStyle style = getStyle(element);
        int[] padding = style.getPadding();
        int textWidth = estimateTextWidth(element, style.getFontSize());

        int childrenWidth = 0;
        for (HtmlElement child : element.getChildren()) {
            ComputedStyle cs = getStyle(child);
            if (cs.getDisplay() == DisplayType.NONE) continue;
            if (cs.getPosition() == PositionType.ABSOLUTE || cs.getPosition() == PositionType.FIXED) continue;
            int[] cm = cs.getMargin();
            int cw = cs.getWidth() >= 0 ? Math.max(0, StyleCalculator.resolveLength(cs.getWidth(), Math.max(1, textWidth)))
                    : measureWidth(child);
            childrenWidth += cw + cm[1] + cm[3];
        }
        return Math.max(textWidth, childrenWidth) + padding[1] + padding[3] + style.getHorizontalBorder();
    }

    private static int measureHeight(HtmlElement element, int width) {
        ComputedStyle style = getStyle(element);
        int rawHeight = style.getHeight();
        if (rawHeight >= 0 && !StyleCalculator.isPercent(rawHeight)) {
            return Math.max(0, boxHeight(style, width));
        }

        int[] padding = style.getPadding();
        int fontSize = style.getFontSize();
        int contentWidth = Math.max(1, width - padding[1] - padding[3] - style.getHorizontalBorder());

        int textHeight = estimateTextHeight(element, fontSize, contentWidth);

        int blockHeight = 0;
        int inlineHeight = 0;
        int inlineRowHeight = 0;
        int inlineRowWidth = 0;

        for (HtmlElement child : element.getChildren()) {
            ComputedStyle cs = getStyle(child);
            if (cs.getDisplay() == DisplayType.NONE) continue;
            if (cs.getPosition() == PositionType.ABSOLUTE || cs.getPosition() == PositionType.FIXED) continue;
            int[] cm = cs.getMargin();
            int cw = cs.getWidth() >= 0 ? cs.getWidth() : contentWidth;
            int ch = cs.getHeight() >= 0 && !StyleCalculator.isPercent(cs.getHeight())
                    ? boxHeight(cs, contentWidth)
                    : measureHeight(child, cw);

            if (cs.getDisplay() == DisplayType.INLINE || cs.getDisplay() == DisplayType.INLINE_BLOCK) {
                int childTotalW = cw + cm[1] + cm[3];
                int childTotalH = ch + cm[0] + cm[2];
                if (inlineRowWidth > 0 && inlineRowWidth + childTotalW > contentWidth) {
                    inlineHeight += inlineRowHeight;
                    inlineRowHeight = 0;
                    inlineRowWidth = 0;
                }
                inlineRowWidth += childTotalW;
                inlineRowHeight = Math.max(inlineRowHeight, childTotalH);
            } else {
                blockHeight += ch + cm[0] + cm[2];
            }
        }
        inlineHeight += inlineRowHeight;

        return Math.max(textHeight, blockHeight + inlineHeight) + padding[0] + padding[2]
                + style.getVerticalBorder();
    }

    /** 估算文本像素宽度（支持中英文混排） */
    private static int estimateTextWidth(String text, int fontSize) {
        if (text == null || text.isEmpty()) return 0;
        int width = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c > 127) {
                width += fontSize;
            } else {
                width += Math.max(1, fontSize / 2);
            }
        }
        return width;
    }

    private static int estimateTextWidth(HtmlElement element, int fontSize) {
        String text = getTextContent(element);
        if (text.isEmpty()) return 0;
        return estimateTextWidth(text, fontSize);
    }

    private static int estimateTextHeight(HtmlElement element, int fontSize, int contentWidth) {
        String text = getTextContent(element);
        if (text.isEmpty()) return 0;
        int charWidth = Math.max(1, fontSize / 2);
        int textPixels = text.length() * charWidth;
        int lines = Math.max(1, (textPixels + contentWidth - 1) / contentWidth);
        int lineH = Math.max(14, fontSize + 2);
        return lines * lineH;
    }

    private static String getTextContent(HtmlElement element) {
        StringBuilder sb = new StringBuilder();
        for (HtmlNode node : element.children()) {
            if (node.isText()) {
                sb.append(((HtmlText) node).text());
            } else if (node.isElement()) {
                sb.append(getTextContent((HtmlElement) node));
            }
        }
        return sb.toString();
    }

    // ===== 工具方法 =====

    private static ComputedStyle getStyle(HtmlElement element) {
        if (element.getComputedStyle() instanceof ComputedStyle cs) return cs;
        return ComputedStyle.DEFAULT;
    }

    private static LayoutNode createChildNode(LayoutNode parent, HtmlElement child,
                                              int x, int y, int w, int h) {
        LayoutNode node = new LayoutNode(child);
        node.setX(x);
        node.setY(y);
        node.setWidth(w);
        node.setHeight(h);
        node.setMeasuredWidth(w);
        node.setMeasuredHeight(h);
        parent.addChild(node);
        return node;
    }
}
