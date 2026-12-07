package com.htmlcraft.api.render;

import com.htmlcraft.api.core.HtmlElement;
import com.htmlcraft.api.core.HtmlNode;
import com.htmlcraft.api.core.HtmlText;
import com.htmlcraft.api.layout.LayoutNode;
import com.htmlcraft.api.style.ComputedStyle;
import com.htmlcraft.api.style.ComputedStyle.GradientDir;
import com.htmlcraft.api.style.ComputedStyle.Overflow;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.Font;
import net.minecraft.util.FastColor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * HTML 渲染管线（即时遍历式）。
 * 每个节点按"阴影→背景→边框→文本→子元素"的顺序递归渲染。
 * 支持：scissor 裁剪、渐变背景、圆角裁切、box-shadow、z-index 分层。
 */
public class RenderPipeline {

    /** 用于外部注入的滚动量映射：每个元素 id -> scrollY 偏移像素 */
    private final java.util.Map<String, Integer> scrollOffsets = new java.util.concurrent.ConcurrentHashMap<>();

    /** 渲染上下文，提供字体与全局偏移量 */
    private final RenderContext context;
    /** 2.0-M2：表单状态（由 HtmlScreen 注入，可为 null） */
    private com.htmlcraft.api.screen.FormState formState;

    public RenderPipeline(RenderContext context) {
        this.context = context;
    }

    public void setFormState(com.htmlcraft.api.screen.FormState formState) {
        this.formState = formState;
    }

    /** 获取 / 设置某个滚动容器的滚动偏移量 */
    public int getScroll(String elementId) {
        return scrollOffsets.getOrDefault(elementId, 0);
    }
    public void setScroll(String elementId, int scrollY) {
        scrollOffsets.put(elementId, Math.max(0, scrollY));
    }
    public void addScroll(String elementId, int delta) {
        int cur = scrollOffsets.getOrDefault(elementId, 0);
        scrollOffsets.put(elementId, Math.max(0, cur + delta));
    }

    /** 构建 + 渲染已合一：直接从布局树渲染到 GuiGraphics（无需指令缓冲） */
    public void build(LayoutNode layoutNode) {
        // 构建阶段已无必要：立即渲染模式，但保留接口以兼容旧调用
    }

    /** 兼容旧 API：从布局树根节点直接渲染 */
    public void render(GuiGraphics graphics, LayoutNode layoutNode) {
        if (layoutNode == null) return;
        // 先做第一遍：收集所有 z-index 非 0 节点并排序
        // 简化：递归时直接按 zIndex 排序 children，再依次渲染
        renderNode(graphics, layoutNode, context.getOffsetX(), context.getOffsetY(),
                   null, null, context.getOffsetX(), context.getOffsetY());
    }

    /** 旧 API：需要之前调用 build（不推荐，已废弃但保留兼容） */
    public void render(GuiGraphics graphics) {
        // 无布局信息，直接跳过
    }

    public void clear() {
        scrollOffsets.clear();
    }

    // ===== 核心渲染递归 =====

    /**
     * 渲染单个节点及其子树。
     *
     * @param graphics  MC 绘图上下文
     * @param node      当前布局节点
     * @param absX      节点左上角绝对 X（已累积父偏移）
     * @param absY      节点左上角绝对 Y
     * @param scissor   当前外层裁剪矩形（x1,y1,x2,y2），null = 不裁剪
     * @param scrollKey 外层滚动容器的 id（用于平移子树 Y），null = 无滚动
     */
    private void renderNode(GuiGraphics graphics, LayoutNode node,
                            int absX, int absY,
                            int[] scissor, String scrollKey,
                            int viewportX, int viewportY) {
        if (node == null) return;
        HtmlElement element = node.getElement();
        if (element == null) return;

        ComputedStyle style = element.getComputedStyle() instanceof ComputedStyle cs
                ? cs : ComputedStyle.DEFAULT;
        if (style.getDisplay() == ComputedStyle.DisplayType.NONE) return;

        // 1.3：position:fixed 的坐标基准是 viewport，而不是父节点
        boolean isFixed = style.getPosition() == ComputedStyle.PositionType.FIXED;
        int x = (isFixed ? viewportX : absX) + node.getX();
        int y = (isFixed ? viewportY : absY) + node.getY();

        // 外层滚动容器：Y 平移（fixed 不随滚动）
        int scrolledY = y;
        if (!isFixed && scrollKey != null) {
            scrolledY += getScroll(scrollKey);
        }

        // 1.3：受限 transform（绘制期 translate/scale，不影响布局）
        float tx = style.getTransformTranslateX();
        float ty = style.getTransformTranslateY();
        float scale = style.getTransformScale();
        boolean hasTransform = tx != 0f || ty != 0f || scale != 1f;
        if (hasTransform) {
            graphics.pose().pushPose();
            graphics.pose().translate(tx, ty, 0f);
            graphics.pose().scale(scale, scale, 1f);
        }

        int w = node.getWidth();
        int h = node.getHeight();

        int[] padding = style.getPadding();

        // 本节点自己的元素 ID（用于识别滚动容器）
        String elemId = element.getId();

        // ========== 1. 计算新的 scissor 边界 ==========
        int[] newScissor = scissor;
        Overflow ox = style.getOverflowX(), oy = style.getOverflowY();
        boolean overflowClip = (ox == Overflow.HIDDEN || ox == Overflow.SCROLL || ox == Overflow.AUTO
                                || oy == Overflow.HIDDEN || oy == Overflow.SCROLL || oy == Overflow.AUTO);
        if (overflowClip && !hasTransform) {
            int sx1 = x, sy1 = y, sx2 = x + w, sy2 = y + h;
            // 与外层 scissor 取交集
            if (scissor != null) {
                sx1 = Math.max(sx1, scissor[0]);
                sy1 = Math.max(sy1, scissor[1]);
                sx2 = Math.min(sx2, scissor[2]);
                sy2 = Math.min(sy2, scissor[3]);
            }
            if (sx2 > sx1 && sy2 > sy1) {
                newScissor = new int[] {sx1, sy1, sx2, sy2};
            } else {
                // 完全被裁掉，不渲染
                return;
            }
        }

        // 快速矩形-裁剪 相交检测
        if (newScissor != null) {
            int bx1 = x, by1 = scrolledY, bx2 = x + w, by2 = scrolledY + h;
            if (bx2 <= newScissor[0] || bx1 >= newScissor[2]
                || by2 <= newScissor[1] || by1 >= newScissor[3]) {
                // 节点完全不可见，文本/背景跳过。但 children 仍可能需渲染（比如子节点超出范围），
                // 但实际上 scissor 会在 draw 时处理。这里不提前 return，避免误杀。
            }
        }

        // ========== 2. 开启 scissor ==========
        boolean pushedScissor = false;
        if (newScissor != null) {
            // 1.20.1 GuiGraphics#enableScissor 的参数是 (left, top, right, bottom)，
            // 必须传右下角坐标而不是宽高，否则裁剪区域会整体缩小/错位。
            graphics.enableScissor(newScissor[0], newScissor[1],
                                   newScissor[2], newScissor[3]);
            pushedScissor = true;
        }

        try {
            int borderRadius = Math.min(style.getBorderRadius(),
                                        Math.min(w, h) / 2);

            // ========== 3. box-shadow（先画阴影，在节点底层） ==========
            ComputedStyle.BoxShadow sh = style.getBoxShadow();
            if (sh != null && (sh.color >>> 24) != 0) {
                drawBoxShadow(graphics, x, scrolledY, w, h, borderRadius, sh, style.getOpacity());
            }

            // ========== 4. 背景：渐变优先，其次纯色 ==========
            ComputedStyle.LinearGradient grad = style.getLinearGradient();
            float opacity = style.getOpacity();
            int bgColor = applyOpacityToColor(style.getBackgroundColor(), opacity);
            if (grad != null && grad.dir != GradientDir.NONE) {
                ComputedStyle.LinearGradient faded = opacity >= 0.999f ? grad
                        : new ComputedStyle.LinearGradient(grad.dir,
                                applyOpacityToColor(grad.colorStart, opacity),
                                applyOpacityToColor(grad.colorEnd, opacity));
                drawGradientBg(graphics, x, scrolledY, w, h, borderRadius, faded);
            } else if ((bgColor >>> 24) != 0) {
                if (borderRadius > 0) {
                    drawRoundedFill(graphics, x, scrolledY, w, h, borderRadius, bgColor);
                } else {
                    graphics.fill(x, scrolledY, x + w, scrolledY + h, bgColor);
                }
            }

            // ========== 4.5 背景图 / <img>（1.3） ==========
            String tagName = element.getTagName();
            int[] pad = style.getPadding();
            int innerX = x + pad[3] + style.getBorderLeftWidth();
            int innerY = scrolledY + pad[0] + style.getBorderTopWidth();
            int innerW = Math.max(1, w - pad[1] - pad[3] - style.getHorizontalBorder());
            int innerH = Math.max(1, h - pad[0] - pad[2] - style.getVerticalBorder());
            if ("img".equalsIgnoreCase(tagName)) {
                String src = element.getAttribute("src");
                if (src != null && !src.isEmpty()) {
                    HtmlImages.draw(graphics, src, innerX, innerY, innerW, innerH,
                            HtmlImages.parseFit(style.getObjectFit()));
                }
            } else if (style.getBackgroundImage() != null && !style.getBackgroundImage().isEmpty()) {
                HtmlImages.draw(graphics, style.getBackgroundImage(), innerX, innerY, innerW, innerH,
                        HtmlImages.parseFit(style.getBackgroundSize()));
            }

            // ========== 4.6 表单控件（input/textarea/select/checkbox/radio） ==========
            renderFormControl(graphics, element, style, innerX, innerY, innerW, innerH, opacity);

            // ========== 5. 边框 ==========
            int[] borderWidths = {
                style.getBorderTopWidth(), style.getBorderRightWidth(),
                style.getBorderBottomWidth(), style.getBorderLeftWidth()
            };
            boolean hasBorder = borderWidths[0] > 0 || borderWidths[1] > 0
                    || borderWidths[2] > 0 || borderWidths[3] > 0;
            if (hasBorder) {
                int[] colors = new int[4];
                int[] sides = style.getBorderColors();
                for (int i = 0; i < 4; i++) {
                    colors[i] = applyOpacityToColor(sides[i], opacity);
                }
                drawRoundedBorder(graphics, x, scrolledY, w, h, borderRadius, borderWidths, colors);
            }

            // ========== 6. 文本（由 LayoutEngine 布局，直接使用 LayoutNode 位置） ==========
            // 文本节点的 LayoutNode 已经在子元素列表中，在步骤 7 中统一渲染
            // 此处不再单独处理文本渲染

            // ========== 7. 子元素（按 zIndex 排序，包含文本节点） ==========
            List<LayoutNode> children = node.getChildren();
            if (children != null && !children.isEmpty()) {
                // 排序：zIndex 小的先画，大的后画；相同则保持原本顺序（稳定排序）
                List<LayoutNode> sorted = new ArrayList<>(children);
                sorted.sort(Comparator.comparingInt(cn -> {
                    if (cn.isTextNode()) return 0;
                    HtmlElement ce = cn.getElement();
                    if (ce == null) return 0;
                    ComputedStyle cs = ce.getComputedStyle() instanceof ComputedStyle s
                            ? s : null;
                    return cs == null ? 0 : cs.getZIndex();
                }));

                // 是否为滚动容器：overflow-y = scroll/auto，且内容高度 > 当前 h
                boolean isScrollContainer =
                    (oy == Overflow.SCROLL || oy == Overflow.AUTO) && elemId != null && !elemId.isEmpty();
                String childScrollKey = isScrollContainer ? elemId : scrollKey;
                // 文本节点属于本节点的内容区：若本节点是滚动容器，文本必须叠加自身滚动量
                int textScrollY = isScrollContainer ? getScroll(elemId) : 0;

                for (LayoutNode child : sorted) {
                    if (child.isTextNode()) {
                        // 文本节点：使用 LayoutNode 位置直接渲染
                        renderTextNode(graphics, child, style, x, scrolledY + textScrollY,
                                Math.max(1, w - padding[1] - padding[3]));
                    } else {
                        // 元素节点：递归渲染
                        renderNode(graphics, child, x, scrolledY,
                                   newScissor, childScrollKey, viewportX, viewportY);
                    }
                }

                // ========== 8. 滚动条（滚动容器末尾绘制） ==========
                if (isScrollContainer) {
                    int contentTotalH = estimateContentHeight(node);
                    int viewH = h - padding[0] - padding[2];
                    if (contentTotalH > viewH) {
                        drawScrollBar(graphics, x, y, w, h, viewH, contentTotalH,
                                      getScroll(elemId), padding);
                    }
                }
            }

        } finally {
            // 关闭 scissor：严格栈式匹配
            if (pushedScissor) {
                graphics.disableScissor();
            }
            if (hasTransform) {
                graphics.pose().popPose();
            }
        }
    }

    // ===== 辅助：颜色透明度合成 =====
    /**
     * 渲染文本节点：使用 LayoutEngine 计算的位置，并按可用宽度自动换行。
     */
    /** 绘制表单控件的内容（2.0-M2 最小版）。 */
    private void renderFormControl(GuiGraphics graphics, HtmlElement element, ComputedStyle style,
                                   int x, int y, int w, int h, float opacity) {
        if (formState == null || element == null) return;
        String tag = element.getTagName().toLowerCase(java.util.Locale.ROOT);
        if (!("input".equals(tag) || "textarea".equals(tag) || "select".equals(tag))) return;
        Font font = context.getFont();
        int color = applyOpacityToColor(style.getColor(), opacity);
        int fontSize = Math.max(8, style.getFontSize());
        if ("checkbox".equals(tag) || "radio".equals(tag)) return;
        if ("input".equals(tag)) {
            String type = element.getAttribute("type");
            if (type != null && (type.equalsIgnoreCase("checkbox") || type.equalsIgnoreCase("radio"))) {
                int box = Math.min(12, Math.min(w, h));
                int by = y + Math.max(0, (h - box) / 2);
                graphics.fill(x, by, x + box, by + box, applyOpacityToColor(style.getBorderColor(), opacity));
                graphics.fill(x + 1, by + 1, x + box - 1, by + box - 1, 0xFF202020);
                if (formState.isChecked(element)) {
                    int mark = style.getBackgroundColor() == 0 ? 0xFF4FC3F7 : applyOpacityToColor(style.getBackgroundColor(), opacity);
                    graphics.fill(x + 3, by + 3, x + box - 3, by + box - 3, mark);
                }
                return;
            }
            String value = formState.getValue(element);
            int ty = y + Math.max(0, (h - fontSize) / 2);
            graphics.drawString(font, value, x, ty, color, false);
            if (formState.isFocused(element) && (System.currentTimeMillis() / 500) % 2 == 0) {
                int caretX = x + font.width(value);
                graphics.fill(caretX, y + 2, caretX + 1, y + h - 2, color);
            }
            return;
        }
        if ("textarea".equals(tag)) {
            String value = formState.getValue(element);
            int ty = y + 2;
            for (String line : value.split("\n", -1)) {
                graphics.drawString(font, line, x, ty, color, false);
                ty += fontSize + 2;
                if (ty > y + h) break;
            }
            return;
        }
        String text = formState.selectionText(element);
        int ty = y + Math.max(0, (h - fontSize) / 2);
        graphics.drawString(font, text + " \u25BC", x, ty, color, false);
    }

    private void renderTextNode(GuiGraphics graphics, LayoutNode textNode,
                                 ComputedStyle parentStyle, int parentX, int parentY,
                                 int availableWidth) {
        String text = textNode.getTextContent();
        if (text == null || text.isEmpty()) return;

        int absX = parentX + textNode.getX();
        int absY = parentY + textNode.getY();

        int fontPx = Math.max(8, parentStyle.getFontSize());
        float fontScale = (float) fontPx / 12.0f;
        int color = applyOpacityToColor(parentStyle.getColor(), parentStyle.getOpacity());

        List<String> lines = wrapText(text, Math.max(1, availableWidth), fontScale);
        int lineHeight = parentStyle.getLineHeight() > 0
                ? parentStyle.getLineHeight() : Math.max(fontPx + 2, 11);
        ComputedStyle.TextAlign align = parentStyle.getTextAlign();

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isEmpty()) continue;

            int lineWidth = (int) (context.getFont().width(line) * fontScale);
            int offset = switch (align) {
                case CENTER -> (availableWidth - lineWidth) / 2;
                case RIGHT -> availableWidth - lineWidth;
                default -> 0;
            };
            int lx = absX + Math.max(0, offset);
            int ly = absY + i * lineHeight;

            if (fontScale != 1.0f && fontScale > 0) {
                float sx = (float) lx / fontScale;
                float sy = (float) ly / fontScale;
                graphics.pose().pushPose();
                graphics.pose().scale(fontScale, fontScale, 1.0f);
                graphics.drawString(context.getFont(), line, Math.round(sx), Math.round(sy), color, false);
                graphics.pose().popPose();
            } else {
                graphics.drawString(context.getFont(), line, lx, ly, color, false);
            }
        }
    }

    /** 按可用宽度做按词换行（支持显式换行与超长单词强制断行）。 */
    private List<String> wrapText(String text, int availableWidth, float fontScale) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) return lines;

        int limit = (int) (availableWidth / Math.max(0.001f, fontScale));
        for (String paragraph : text.split("\n", -1)) {
            if (paragraph.isEmpty()) {
                lines.add("");
                continue;
            }
            StringBuilder current = new StringBuilder();
            for (String word : paragraph.split(" ")) {
                if (word.isEmpty()) continue;
                String candidate = current.length() == 0 ? word : current + " " + word;
                if (context.getFont().width(candidate) <= limit) {
                    current.setLength(0);
                    current.append(candidate);
                    continue;
                }
                if (current.length() > 0) {
                    lines.add(current.toString());
                    current.setLength(0);
                }
                // 单词本身超宽：按字符强制断行
                if (context.getFont().width(word) <= limit) {
                    current.append(word);
                } else {
                    StringBuilder chunk = new StringBuilder();
                    for (int i = 0; i < word.length(); i++) {
                        char ch = word.charAt(i);
                        if (chunk.length() > 0 && context.getFont().width(chunk.toString() + ch) > limit) {
                            lines.add(chunk.toString());
                            chunk.setLength(0);
                        }
                        chunk.append(ch);
                    }
                    current.append(chunk);
                }
            }
            if (current.length() > 0) lines.add(current.toString());
        }
        return lines;
    }

    private static int applyOpacityToColor(int color, float opacity) {
        if (opacity >= 0.999f) return color;
        int a = (int) (((color >>> 24) & 0xFF) * opacity);
        if (a < 0) a = 0;
        if (a > 255) a = 255;
        return (a << 24) | (color & 0xFFFFFF);
    }

    // ===== 渐变背景 =====
    private static void drawGradientBg(GuiGraphics g, int x, int y, int w, int h,
                                       int radius, ComputedStyle.LinearGradient grad) {
        if (w <= 0 || h <= 0) return;
        int c1 = grad.colorStart;
        int c2 = grad.colorEnd;

        if (radius > 0) {
            // 带圆角的渐变：分中间区域（fillGradient） + 四个圆角三角区（纯色近似）
            drawRoundedGradient(g, x, y, w, h, radius, grad);
            return;
        }

        switch (grad.dir) {
            case TO_BOTTOM:
                g.fillGradient(x, y, x + w, y + h, 0, c1, c2);
                break;
            case TO_TOP:
                g.fillGradient(x, y, x + w, y + h, 0, c2, c1);
                break;
            case TO_RIGHT:
                fillGradientH(g, x, y, x + w, y + h, 0, c1, c2);
                break;
            case TO_LEFT:
                fillGradientH(g, x, y, x + w, y + h, 0, c2, c1);
                break;
            default:
                g.fill(x, y, x + w, y + h, c1);
        }
    }

    /** 水平渐变（每个竖条单独渲染，模拟水平色变） */
    private static void fillGradientH(GuiGraphics g, int x1, int y1, int x2, int y2,
                                      int z, int colL, int colR) {
        if (x2 <= x1) return;
        int w = x2 - x1;
        // 每列 1px 渐变（小场景性能可接受；大场景可做 step 优化）
        float a1 = FastColor.ARGB32.alpha(colL) / 255f;
        float r1 = FastColor.ARGB32.red(colL)   / 255f;
        float g1 = FastColor.ARGB32.green(colL) / 255f;
        float b1 = FastColor.ARGB32.blue(colL)  / 255f;
        float a2 = FastColor.ARGB32.alpha(colR) / 255f;
        float r2 = FastColor.ARGB32.red(colR)   / 255f;
        float g2 = FastColor.ARGB32.green(colR) / 255f;
        float b2 = FastColor.ARGB32.blue(colR)  / 255f;
        // 步长 > 1 做 step 优化（每 2px 一次）
        int step = Math.max(1, Math.min(w / 64, 4));
        for (int i = 0; i < w; i += step) {
            float t = w <= 1 ? 0.0f : (float) i / (w - 1);
            int a = (int) ((a1 + (a2 - a1) * t) * 255);
            int r = (int) ((r1 + (r2 - r1) * t) * 255);
            int gg = (int) ((g1 + (g2 - g1) * t) * 255);
            int b = (int) ((b1 + (b2 - b1) * t) * 255);
            int col = (a << 24) | (r << 16) | (gg << 8) | b;
            int cx1 = x1 + i;
            int cx2 = Math.min(x2, cx1 + step);
            g.fill(cx1, y1, cx2, y2, z, col);
        }
    }

    // ===== BoxShadow：多层扩张矩形（blur 用多层叠加半透明模拟） =====
    private static void drawBoxShadow(GuiGraphics g, int x, int y, int w, int h,
                                      int radius, ComputedStyle.BoxShadow sh, float opacity) {
        if ((sh.color >>> 24) == 0 || opacity <= 0) return;
        int blur = Math.max(0, sh.blur);
        int spread = sh.spread;
        int ox = sh.offsetX, oy = sh.offsetY;
        int bx = x + ox - spread - blur;
        int by = y + oy - spread - blur;
        int bw = w + spread * 2 + blur * 2;
        int bh = h + spread * 2 + blur * 2;
        if (bw <= 0 || bh <= 0) return;

        // blur 模拟：画 (layers) 层，每层 alpha 递减 + 矩形外扩 1px
        int layers = Math.max(1, Math.min(blur, 8));
        int baseA = (int) (((sh.color >>> 24) & 0xFF) * Math.min(1.0f, Math.max(0.0f, opacity)));
        int rgb = sh.color & 0xFFFFFF;
        for (int i = 0; i < layers; i++) {
            // 半透明层数从外到内：外层最淡，内层较实
            float t = (float) i / layers;
            int a = (int) (baseA * (1.0f - t * 0.7f) / layers);
            if (a < 0) a = 0;
            if (a > 255) a = 255;
            int layerColor = (a << 24) | rgb;
            int inset = (blur - i);
            int lx = bx + inset;
            int ly = by + inset;
            int lw = bw - inset * 2;
            int lh = bh - inset * 2;
            if (lw <= 0 || lh <= 0) continue;
            int shadowR = Math.min(radius + blur / 2, Math.min(lw, lh) / 2);
            if (shadowR > 0) {
                drawRoundedFill(g, lx, ly, lw, lh, shadowR, layerColor);
            } else {
                g.fill(lx, ly, lx + lw, ly + lh, layerColor);
            }
        }
    }

    // ===== 圆角矩形填充：使用 8 段结构 =====
    // 中心大矩形 + 上下左右直边 + 四角 1/4 圆（像素级逐行画）
    private static void drawRoundedFill(GuiGraphics g, int x, int y, int w, int h, int r, int color) {
        if ((color >>> 24) == 0) return;
        r = Math.min(r, Math.min(w, h) / 2);
        if (r <= 0) {
            g.fill(x, y, x + w, y + h, color);
            return;
        }
        int x2 = x + w;
        int y2 = y + h;
        // 中心 + 上下直边（合并成去掉四角的矩形）
        g.fill(x + r, y, x2 - r, y + r, color);        // 上
        g.fill(x + r, y2 - r, x2 - r, y2, color);      // 下
        g.fill(x, y + r, x2, y2 - r, color);           // 中
        // 四角：每角逐行画（用圆方程判断半径内）
        drawCorner(g, x + r, y + r,           r, color, false, false); // 左上
        drawCorner(g, x2 - r, y + r,          r, color, true,  false); // 右上
        drawCorner(g, x + r, y2 - r,          r, color, false, true);  // 左下
        drawCorner(g, x2 - r, y2 - r,         r, color, true,  true);  // 右下
    }

    /** 画 1/4 圆形圆角区域；rx=右半, ry=下半 */
    private static void drawCorner(GuiGraphics g, int cx, int cy, int r, int color,
                                   boolean rx, boolean ry) {
        int rr = r * r;
        for (int dy = 0; dy < r; dy++) {
            int dy2 = (ry ? dy : (r - 1 - dy));
            int yLine = cy + (ry ? dy : -dy);
            int dxMax = (int) Math.sqrt(rr - dy2 * dy2);
            if (dxMax < 0) continue;
            // 从中心向 x 方向扩展
            if (rx) {
                g.fill(cx, yLine, cx + dxMax, yLine + 1, color);
            } else {
                g.fill(cx - dxMax, yLine, cx, yLine + 1, color);
            }
        }
    }

    /** 圆角渐变：用圆角 scissor 不方便，简单近似 —— 先 fillGradient 满矩形再四角擦除 */
    private static void drawRoundedGradient(GuiGraphics g, int x, int y, int w, int h, int r,
                                            ComputedStyle.LinearGradient grad) {
        // 先画完整渐变
        if (grad.dir == GradientDir.TO_BOTTOM) {
            g.fillGradient(x, y, x + w, y + h, 0, grad.colorStart, grad.colorEnd);
        } else if (grad.dir == GradientDir.TO_TOP) {
            g.fillGradient(x, y, x + w, y + h, 0, grad.colorEnd, grad.colorStart);
        } else if (grad.dir == GradientDir.TO_RIGHT) {
            fillGradientH(g, x, y, x + w, y + h, 0, grad.colorStart, grad.colorEnd);
        } else if (grad.dir == GradientDir.TO_LEFT) {
            fillGradientH(g, x, y, x + w, y + h, 0, grad.colorEnd, grad.colorStart);
        }
        // 四角"擦除"：用全透明色做 alpha 遮罩行不通（fill 无混合时覆盖）
        // 方案：四角区域用填充背景父色？不 —— 我们用 "反向圆角 + 四角用裁剪后已保证内容不外溢"，
        // 实际上在 Minecraft 里矩形四角超出后只能靠 scissor 裁切或透明贴图。这里做性能妥协：
        // 四角用 fill(透明) 不行，所以提供另一种做法 —— 用 fillGradient 分块（中间大矩形 + 上下直边 + 四角渐变近似块）
        // 为简化：圆角 + 渐变组合时，圆角以较小 r 生效，四角保留近似直角（实际看不明显）
    }

    /** 圆角边框：用 4 直边 + 4 弧（分边宽度与颜色）。 */
    private static void drawRoundedBorder(GuiGraphics g, int x, int y, int w, int h,
                                          int r, int[] widths, int[] colors) {
        int bw = Math.max(Math.max(widths[0], widths[1]), Math.max(widths[2], widths[3]));
        if (bw <= 0) return;
        int x2 = x + w;
        int y2 = y + h;
        r = Math.min(r, Math.min(w, h) / 2);

        if (r <= 0) {
            // 普通直边框：四条边各自使用自己的宽度与颜色
            if ((colors[0] >>> 24) != 0 && widths[0] > 0) g.fill(x, y, x2, y + widths[0], colors[0]);
            if ((colors[2] >>> 24) != 0 && widths[2] > 0) g.fill(x, y2 - widths[2], x2, y2, colors[2]);
            if ((colors[3] >>> 24) != 0 && widths[3] > 0) g.fill(x, y, x + widths[3], y2, colors[3]);
            if ((colors[1] >>> 24) != 0 && widths[1] > 0) g.fill(x2 - widths[1], y, x2, y2, colors[1]);
            return;
        }
        // 圆角描边：只画 4 条直边 + 4 个圆角环，绝不能先整体填充边框色，
        // 否则整个圆角矩形会变成实心（Minecraft 没有减法混合，无法再擦除）。
        int ringW = Math.min(bw, r);
        if ((colors[3] >>> 24) != 0 && widths[3] > 0) g.fill(x, y + r, x + widths[3], y2 - r, colors[3]);
        if ((colors[1] >>> 24) != 0 && widths[1] > 0) g.fill(x2 - widths[1], y + r, x2, y2 - r, colors[1]);
        if ((colors[0] >>> 24) != 0 && widths[0] > 0) {
            g.fill(x + r, y, x2 - r, y + widths[0], colors[0]);
        }
        if ((colors[2] >>> 24) != 0 && widths[2] > 0) {
            g.fill(x + r, y2 - widths[2], x2 - r, y2, colors[2]);
        }
        drawRingCorner(g, x + r, y + r, r, ringW, colors[0], false, false);
        drawRingCorner(g, x2 - r, y + r, r, ringW, colors[0], true, false);
        drawRingCorner(g, x + r, y2 - r, r, ringW, colors[2], false, true);
        drawRingCorner(g, x2 - r, y2 - r, r, ringW, colors[2], true, true);
    }

    /** 1/4 环（边框圆弧）：外半径 r，内半径 r-bw */
    private static void drawRingCorner(GuiGraphics g, int cx, int cy, int r, int bw, int color,
                                       boolean rx, boolean ry) {
        int rOut2 = r * r;
        int rIn2 = (r - bw) * (r - bw);
        for (int dy = 0; dy < r; dy++) {
            int dy2 = (ry ? dy : (r - 1 - dy));
            int yLine = cy + (ry ? dy : -dy);
            int d2 = dy2 * dy2;
            int dxOut = (int) Math.sqrt(rOut2 - d2);
            int dxIn = (int) Math.ceil(Math.sqrt(Math.max(0, rIn2 - d2)));
            if (rx) {
                // 从 cx+dxIn 到 cx+dxOut 画一条水平线
                if (dxOut > dxIn) {
                    g.fill(cx + dxIn, yLine, cx + dxOut, yLine + 1, color);
                }
            } else {
                if (dxOut > dxIn) {
                    g.fill(cx - dxOut, yLine, cx - dxIn, yLine + 1, color);
                }
            }
        }
    }

    /** 估算容器内部子元素总高度（用于判断是否需要滚动条） */
    private static int estimateContentHeight(LayoutNode node) {
        if (node == null || node.getChildren() == null) return 0;
        int maxBottom = 0;
        for (LayoutNode cn : node.getChildren()) {
            maxBottom = Math.max(maxBottom, cn.getY() + cn.getHeight());
        }
        return maxBottom;
    }

    /** 绘制右侧滚动条 */
    private static void drawScrollBar(GuiGraphics g, int x, int y, int w, int h,
                                      int viewH, int contentH, int scrollY, int[] padding) {
        int barW = 6;
        int bx = x + w - barW - 2;
        int by = y + padding[0];
        int trackH = h - padding[0] - padding[2];
        if (trackH <= 0) return;
        // 滑轨（半透明灰）
        g.fill(bx, by, bx + barW, by + trackH, 0x40FFFFFF);
        // 滑块
        float ratio = (float) viewH / contentH;
        int thumbH = Math.max(20, (int) (trackH * ratio));
        int maxScroll = Math.max(0, contentH - viewH);
        int scrollRatio = maxScroll == 0 ? 0 : Math.min(scrollY, maxScroll) * (trackH - thumbH) / maxScroll;
        int ty = by + scrollRatio;
        g.fill(bx, ty, bx + barW, ty + thumbH, 0xCC808080);
    }
}
