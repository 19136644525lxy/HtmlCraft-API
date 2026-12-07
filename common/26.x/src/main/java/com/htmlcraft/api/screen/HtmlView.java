package com.htmlcraft.api.screen;

import com.htmlcraft.api.binding.DataContext;
import com.htmlcraft.api.binding.TemplateEngine;
import com.htmlcraft.api.core.HtmlDocument;
import com.htmlcraft.api.core.HtmlElement;
import com.htmlcraft.api.layout.LayoutEngine;
import com.htmlcraft.api.layout.LayoutNode;
import com.htmlcraft.api.parser.HtmlParser;
import com.htmlcraft.api.render.RenderContext;
import com.htmlcraft.api.render.RenderPipeline;
import com.htmlcraft.api.style.ComputedStyle;
import com.htmlcraft.api.style.StyleCalculator;
import com.htmlcraft.api.style.StyleSheet;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;
import java.util.function.Consumer;

/**
 * 1.3：脱离 Screen 的 HTML 视图，可嵌入 HUD、容器 GUI 或自定义渲染层。
 * <p>用法：
 * <pre>{@code
 * HtmlView view = new HtmlView();
 * view.setContent("<div class='panel'>你好 {{name}}</div>", css);
 * // 每帧：
 * view.layout(200, 60);
 * view.render(graphics, x, y);
 * // 输入：
 * view.mouseMoved(mouseX, mouseY);
 * view.mouseClicked(mouseX, mouseY, 0);
 * }</pre>
 * 与 {@link HtmlScreen} 共享解析、样式、布局和渲染管线，但不依赖 Screen 生命周期。
 */
public class HtmlView {

    /** 点击回调（与 HtmlScreen 相同的事件类型）。 */
    private Consumer<HtmlScreen.ClickEvent> clickHandler;

    private String html = "<div>无内容</div>";
    private String css;
    private DataContext data = new DataContext();

    private HtmlElement rootElement;
    private LayoutNode rootLayout;
    private RenderPipeline pipeline;
    private RenderContext context = new RenderContext();
    private final InteractionState interactionState = new InteractionState();
    private final TransitionAnimator transitions = new TransitionAnimator();

    private int width = 1;
    private int height = 1;
    private int originX;
    private int originY;

    public HtmlView setContent(String html, String css) {
        if (html != null && !html.isEmpty()) {
            this.html = html;
        }
        this.css = css;
        rebuild();
        return this;
    }

    public HtmlView setData(DataContext data) {
        this.data = data != null ? data : new DataContext();
        return this;
    }

    public HtmlView setClickHandler(Consumer<HtmlScreen.ClickEvent> handler) {
        this.clickHandler = handler;
        return this;
    }

    /** 设置期望的布局尺寸并重建（通常每帧或内容变化时调用）。 */
    public HtmlView layout(int width, int height) {
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        rebuild();
        return this;
    }

    public HtmlElement getRootElement() {
        return rootElement;
    }

    public LayoutNode getRootLayout() {
        return rootLayout;
    }

    public RenderPipeline getPipeline() {
        return pipeline;
    }

    private void rebuild() {
        String rendered = TemplateEngine.render(html, data);
        HtmlDocument doc = HtmlParser.parse(rendered);
        HtmlElement root = doc.getRootElement();
        if (root == null) {
            rootElement = null;
            rootLayout = null;
            return;
        }
        rootElement = root;

        interactionState.applyTo(root);
        StyleSheet sheet = new StyleSheet();
        if (css != null && !css.isEmpty()) {
            sheet.loadCss(css);
        }
        StyleCalculator.computeStyles(root, sheet, width, height);

        rootLayout = LayoutEngine.layout(root, width, height);
        pipeline = new RenderPipeline(context);
        pipeline.clear();

        interactionState.beginFrame();
        collectTargets(rootLayout);
        transitions.capture(root);
    }

    private void collectTargets(LayoutNode node) {
        if (node == null) return;
        HtmlElement element = node.getElement();
        if (element != null) {
            ComputedStyle cs = element.getComputedStyle() instanceof ComputedStyle s
                    ? s : ComputedStyle.DEFAULT;
            boolean fixed = cs.getPosition() == ComputedStyle.PositionType.FIXED;
            interactionState.addTarget(element, node,
                    fixed ? 0 : originX, fixed ? 0 : originY,
                    fixed ? 0 : accumulatedScrollY(element));
        }
        List<LayoutNode> children = node.getChildren();
        if (children != null) {
            for (LayoutNode child : children) {
                collectTargets(child);
            }
        }
    }

    private int accumulatedScrollY(HtmlElement element) {
        int sum = 0;
        HtmlElement cur = element;
        while (cur != null) {
            String id = cur.getId();
            if (id != null && !id.isEmpty()) {
                ComputedStyle cs = cur.getComputedStyle() instanceof ComputedStyle s
                        ? s : ComputedStyle.DEFAULT;
                ComputedStyle.Overflow oy = cs.getOverflowY();
                if (oy == ComputedStyle.Overflow.SCROLL || oy == ComputedStyle.Overflow.AUTO) {
                    sum += pipeline.getScroll(id);
                }
            }
            cur = cur.parent();
        }
        return sum;
    }

    /** 渲染到指定屏幕原点（HUD / 任意 GUI 层）。 */
    public void render(GuiGraphicsExtractor graphics, int x, int y) {
        if (rootLayout == null) return;
        if (x != originX || y != originY) {
            originX = x;
            originY = y;
            collectTargetsFresh();
        }
        transitions.update(rootLayout.getElement());
        context.setOffset(originX, originY);
        pipeline.render(graphics, rootLayout);
    }

    private void collectTargetsFresh() {
        interactionState.beginFrame();
        collectTargets(rootLayout);
    }

    /** 鼠标移动（屏幕坐标）：更新 :hover 状态。 */
    public void mouseMoved(double mouseX, double mouseY) {
        if (rootLayout == null) return;
        HtmlElement hovered = interactionState.elementAt(mouseX, mouseY);
        if (interactionState.setHover(hovered)) {
            rebuild();
        }
    }

    /** 鼠标按下（屏幕坐标）：进入 :active。 */
    public void mousePressed(double mouseX, double mouseY, int button) {
        if (rootLayout == null) return;
        HtmlElement target = interactionState.elementAt(mouseX, mouseY);
        if (target != null) {
            interactionState.setActive(target);
            rebuild();
        }
    }

    /** 鼠标松开（屏幕坐标）：退出 :active，触发点击。 */
    public void mouseReleased(double mouseX, double mouseY, int button) {
        if (rootLayout == null) return;
        boolean changed = interactionState.clearActive();
        if (changed) {
            rebuild();
        }
    }

    /** 鼠标点击（屏幕坐标）：命中回调。 */
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (rootLayout == null) return false;
        HtmlElement target = interactionState.elementAt(mouseX, mouseY);
        if (target == null) return false;
        if (clickHandler != null) {
            clickHandler.accept(new HtmlScreen.ClickEvent(target, button,
                    (int) mouseX - originX, (int) mouseY - originY));
        }
        return true;
    }

    /** 滚轮（屏幕坐标）：滚动命中的滚动容器。 */
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (rootLayout == null || pipeline == null) return false;
        HtmlElement target = interactionState.elementAt(mouseX, mouseY);
        while (target != null) {
            String id = target.getId();
            if (id != null && !id.isEmpty()) {
                ComputedStyle cs = target.getComputedStyle() instanceof ComputedStyle s
                        ? s : ComputedStyle.DEFAULT;
                ComputedStyle.Overflow oy = cs.getOverflowY();
                if (oy == ComputedStyle.Overflow.SCROLL || oy == ComputedStyle.Overflow.AUTO) {
                    pipeline.addScroll(id, (int) (-delta * 20));
                    return true;
                }
            }
            target = target.parent();
        }
        return false;
    }

    /** 清除滚动状态与悬停（隐藏视图时调用）。 */
    public void reset() {
        if (pipeline != null) {
            pipeline.clear();
        }
        interactionState.clearHover();
        interactionState.clearActive();
    }
}
