package com.htmlcraft.api.screen;

import com.htmlcraft.api.core.HtmlElement;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * 2.0-M2 最小 DOM 事件系统：注册、冒泡、阻止传播。
 */
public final class EventBus {
    public static final String CLICK = "click";
    public static final String POINTER_DOWN = "pointerdown";
    public static final String POINTER_UP = "pointerup";
    public static final String POINTER_ENTER = "pointerenter";
    public static final String POINTER_LEAVE = "pointerleave";
    public static final String KEY_DOWN = "keydown";
    public static final String KEY_UP = "keyup";
    public static final String INPUT = "input";
    public static final String CHANGE = "change";
    public static final String SUBMIT = "submit";

    private static final Map<HtmlElement, Map<String, List<Consumer<HtmlEvent>>>> LISTENERS =
            new ConcurrentHashMap<>();

    private EventBus() {
    }

    public static void on(HtmlElement element, String type, Consumer<HtmlEvent> listener) {
        if (element == null || type == null || listener == null) return;
        LISTENERS.computeIfAbsent(element, k -> new ConcurrentHashMap<>())
                .computeIfAbsent(type, k -> new CopyOnWriteArrayList<>())
                .add(listener);
    }

    public static void off(HtmlElement element, String type) {
        if (element == null) return;
        Map<String, List<Consumer<HtmlEvent>>> map = LISTENERS.get(element);
        if (map != null && type != null) map.remove(type);
    }

    /** 从 target 冒泡到根，返回是否未 preventDefault。 */
    public static boolean dispatch(HtmlElement target, HtmlEvent event) {
        HtmlElement current = target;
        while (current != null) {
            event.currentTarget = current;
            Map<String, List<Consumer<HtmlEvent>>> map = LISTENERS.get(current);
            if (map != null) {
                for (Consumer<HtmlEvent> listener : map.getOrDefault(event.getType(), List.of())) {
                    try {
                        listener.accept(event);
                    } catch (RuntimeException ignored) {
                        // 监听器异常不打断渲染
                    }
                }
            }
            if (event.isPropagationStopped() || !event.isBubbles()) break;
            current = current.parent();
        }
        return !event.isPrevented();
    }

    public static void clear(HtmlElement root) {
        if (root == null) return;
        LISTENERS.remove(root);
        for (HtmlElement child : root.childElements()) {
            clear(child);
        }
    }

    public static final class HtmlEvent {
        private final String type;
        private final HtmlElement target;
        private HtmlElement currentTarget;
        private final int x;
        private final int y;
        private final int key;
        private final char character;
        private boolean bubbles = true;
        private boolean prevented;
        private boolean stopped;

        public HtmlEvent(String type, HtmlElement target, int x, int y, int key, char character) {
            this.type = type;
            this.target = target;
            this.x = x;
            this.y = y;
            this.key = key;
            this.character = character;
        }

        public static HtmlEvent pointer(String type, HtmlElement target, int x, int y) {
            return new HtmlEvent(type, target, x, y, -1, '\0');
        }

        public static HtmlEvent keyboard(String type, HtmlElement target, int key, char character) {
            return new HtmlEvent(type, target, 0, 0, key, character);
        }

        public String getType() { return type; }
        public HtmlElement getTarget() { return target; }
        public HtmlElement getCurrentTarget() { return currentTarget; }
        public int getX() { return x; }
        public int getY() { return y; }
        public int getKey() { return key; }
        public char getCharacter() { return character; }
        public boolean isBubbles() { return bubbles; }
        public boolean isPrevented() { return prevented; }
        public boolean isPropagationStopped() { return stopped; }

        public HtmlEvent nonBubbling() {
            this.bubbles = false;
            return this;
        }

        public void stopPropagation() { this.stopped = true; }
        public void preventDefault() { this.prevented = true; }
    }
}
