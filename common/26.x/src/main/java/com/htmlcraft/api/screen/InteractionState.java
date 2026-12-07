package com.htmlcraft.api.screen;

import com.htmlcraft.api.core.HtmlElement;
import com.htmlcraft.api.core.HtmlNode;
import com.htmlcraft.api.layout.LayoutNode;

import java.util.ArrayList;
import java.util.List;

/**
 * 交互状态（:hover/:active/:focus）的几何命中与状态保持。
 * <p>状态按"元素在 DOM 中的路径"保存，因此跨 rebuild（重新解析 HTML）后仍能恢复；
 * 同一份标记再次解析时路径不变。命中测试使用布局后的绝对屏幕坐标。
 */
public final class InteractionState {

    private static final class Target {
        final HtmlElement element;
        final LayoutNode layout;
        final int offsetX;
        final int offsetY;
        final int scrollY;

        Target(HtmlElement element, LayoutNode layout, int offsetX, int offsetY, int scrollY) {
            this.element = element;
            this.layout = layout;
            this.offsetX = offsetX;
            this.offsetY = offsetY;
            this.scrollY = scrollY;
        }

        boolean contains(double mx, double my) {
            double left = offsetX + layout.getX();
            double top = offsetY + layout.getY() - scrollY;
            return mx >= left && mx < left + layout.getWidth()
                    && my >= top && my < top + layout.getHeight();
        }
    }

    private final List<Target> targets = new ArrayList<>();
    private String hoveredPath;
    private String activePath;
    private String focusedPath;

    /** 开始收集一帧的命中目标（按 DOM 顺序，后绘制者在列表后）。 */
    public void beginFrame() {
        targets.clear();
    }

    public void addTarget(HtmlElement element, LayoutNode layout, int offsetX, int offsetY, int scrollY) {
        if (element == null || layout == null) return;
        targets.add(new Target(element, layout, offsetX, offsetY, scrollY));
    }

    /** 返回坐标处最上层的元素（按绘制顺序逆序），无则 null。 */
    public HtmlElement elementAt(double mx, double my) {
        for (int i = targets.size() - 1; i >= 0; i--) {
            Target t = targets.get(i);
            if (t.contains(mx, my)) return t.element;
        }
        return null;
    }

    /** 更新 hover 目标；返回状态是否发生变化。 */
    public boolean setHover(HtmlElement element) {
        String path = pathOf(element);
        if (equal(path, hoveredPath)) return false;
        hoveredPath = path;
        return true;
    }

    /** 按下时进入 :active，同时把焦点给该元素（遵循最小意外）。 */
    public void setActive(HtmlElement element) {
        activePath = pathOf(element);
        focusedPath = activePath;
    }

    /** 松开时退出 :active；返回状态是否发生变化。 */
    public boolean clearActive() {
        if (activePath == null) return false;
        activePath = null;
        return true;
    }

    /** 清除 hover（鼠标离开窗口）。 */
    public boolean clearHover() {
        if (hoveredPath == null) return false;
        hoveredPath = null;
        return true;
    }

    /**
     * 把保存的路径状态应用到新解析出的 DOM。
     * <p>在样式计算前调用：:hover 会同时作用于祖先（CSS 行为），:focus-within 同理。
     */
    public void applyTo(HtmlElement root) {
        applyPath(root, hoveredPath, "hover", true);
        applyPath(root, activePath, "active", true);
        applyPath(root, focusedPath, "focus", false);
    }

    private void applyPath(HtmlElement root, String path, String state, boolean ancestors) {
        if (path == null) return;
        HtmlElement element = byPath(root, path);
        if (element == null) return;
        element.setPseudoState(state, true);
        if (ancestors) {
            HtmlElement cur = element.parent();
            while (cur != null) {
                cur.setPseudoState(state, true);
                if ("focus".equals(state)) cur.setPseudoState("focus-within", true);
                cur = cur.parent();
            }
        }
    }

    /** 计算元素相对根节点的稳定路径（子节点索引链），如 "0/2/1"。 */
    public static String pathOf(HtmlElement element) {
        if (element == null) return null;
        List<String> parts = new ArrayList<>();
        HtmlElement cur = element;
        while (cur.parent() != null) {
            HtmlElement parent = cur.parent();
            int index = 0;
            boolean found = false;
            for (HtmlNode child : parent.children()) {
                if (child == cur) {
                    found = true;
                    break;
                }
                index++;
            }
            if (!found) return null;
            parts.add(Integer.toString(index));
            cur = parent;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = parts.size() - 1; i >= 0; i--) {
            if (sb.length() > 0) sb.append('/');
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    /** 按路径在新 DOM 中查找元素。 */
    public static HtmlElement byPath(HtmlElement root, String path) {
        if (root == null || path == null || path.isEmpty()) return root;
        HtmlElement cur = root;
        for (String part : path.split("/")) {
            int index;
            try {
                index = Integer.parseInt(part.trim());
            } catch (NumberFormatException e) {
                return null;
            }
            List<HtmlNode> children = cur.children();
            if (index < 0 || index >= children.size()) return null;
            HtmlNode child = children.get(index);
            if (!(child instanceof HtmlElement)) return null;
            cur = (HtmlElement) child;
        }
        return cur;
    }

    private static boolean equal(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
