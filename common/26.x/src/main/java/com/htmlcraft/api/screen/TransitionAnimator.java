package com.htmlcraft.api.screen;

import com.htmlcraft.api.core.HtmlElement;
import com.htmlcraft.api.core.HtmlNode;
import com.htmlcraft.api.style.ComputedStyle;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 1.3：paint-only 过渡动画（颜色 / 透明度）。
 * <p>只对 {@code transition: color 200ms, opacity 200ms} 这类属性做插值，
 * 不触发布局；每帧在渲染前用 {@link #update(HtmlElement)} 把插值结果写回样式。
 * <p>时长解析在 {@code StyleCalculator}，属性名以逗号分隔，支持 {@code all}。
 */
public final class TransitionAnimator {

    private static final class Entry {
        int fromColor;
        int toColor;
        float fromOpacity;
        float toOpacity;
        long startMs;
        int durationMs;
        boolean color;
        boolean opacity;
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    private static ComputedStyle styleOf(HtmlElement element) {
        return element.getComputedStyle() instanceof ComputedStyle s ? s : ComputedStyle.DEFAULT;
    }

    /** 样式计算完成后调用：登记每个元素的过渡目标。 */
    public void capture(HtmlElement root) {
        if (root == null) return;
        walk(root);
    }

    private void walk(HtmlElement element) {
        ComputedStyle cs = styleOf(element);
        int duration = cs.getTransitionDuration();
        if (duration > 0) {
            java.util.Set<String> props = cs.getTransitionProperties();
            boolean color = props.contains("color") || props.contains("all");
            boolean opacity = props.contains("opacity") || props.contains("all");
            if (color || opacity) {
                String path = InteractionState.pathOf(element);
                Entry old = entries.get(path);
                Entry e = new Entry();
                e.durationMs = duration;
                e.color = color;
                e.opacity = opacity;
                e.toColor = cs.getColor();
                e.toOpacity = cs.getOpacity();
                if (old != null) {
                    boolean sameTarget = (!color || old.toColor == e.toColor)
                            && (!opacity || old.toOpacity == e.toOpacity);
                    if (sameTarget) {
                        entries.put(path, old);
                        next(element);
                        return;
                    }
                    e.fromColor = old.toColor;
                    e.fromOpacity = old.toOpacity;
                } else {
                    e.fromColor = e.toColor;
                    e.fromOpacity = e.toOpacity;
                }
                e.startMs = System.currentTimeMillis();
                entries.put(path, e);
            }
        }
        next(element);
    }

    private void next(HtmlElement element) {
        for (HtmlNode node : element.children()) {
            if (node.isElement()) {
                walk((HtmlElement) node);
            }
        }
    }

    /** 每帧渲染前调用：把当前时间对应的插值写回样式。 */
    public void update(HtmlElement root) {
        if (root == null) return;
        updateWalk(root, System.currentTimeMillis());
    }

    private void updateWalk(HtmlElement element, long now) {
        Entry e = entries.get(InteractionState.pathOf(element));
        if (e != null) {
            float p = e.durationMs <= 0 ? 1f
                    : Math.min(1f, (now - e.startMs) / (float) e.durationMs);
            // smoothstep 缓动
            float eased = p * p * (3f - 2f * p);
            ComputedStyle cs = styleOf(element);
            if (e.color) {
                cs.setColor(lerpColor(e.fromColor, e.toColor, eased));
            }
            if (e.opacity) {
                cs.setOpacity(e.fromOpacity + (e.toOpacity - e.fromOpacity) * eased);
            }
        }
        for (HtmlNode node : element.children()) {
            if (node.isElement()) {
                updateWalk((HtmlElement) node, now);
            }
        }
    }

    /** 清空所有动画状态。 */
    public void clear() {
        entries.clear();
    }

    static int lerpColor(int a, int b, float t) {
        int aa = (a >>> 24) & 0xFF, ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int ba = (b >>> 24) & 0xFF, br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int ra = Math.round(aa + (ba - aa) * t);
        int rr = Math.round(ar + (br - ar) * t);
        int rg = Math.round(ag + (bg - ag) * t);
        int rb = Math.round(ab + (bb - ab) * t);
        return (ra << 24) | (rr << 16) | (rg << 8) | rb;
    }
}
