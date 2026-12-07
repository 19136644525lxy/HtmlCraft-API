package com.htmlcraft.api.screen;

import com.htmlcraft.api.core.HtmlElement;
import com.htmlcraft.api.core.HtmlNode;
import com.htmlcraft.api.core.HtmlText;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 2.0-M2 表单状态（最小可用）：input/textarea 文本值、checkbox/radio 勾选、select 选项索引、焦点。
 * 纯 Java，渲染与输入分发由 RenderPipeline / HtmlScreen 调用。
 */
public final class FormState {
    private static final String FOCUS_PATH = "__focus__";

    private final Map<String, String> values = new ConcurrentHashMap<>();
    private final Map<String, Boolean> checked = new ConcurrentHashMap<>();
    private final Map<String, Integer> selections = new ConcurrentHashMap<>();
    private volatile String focusedPath;
    private volatile long caretBlink = System.currentTimeMillis();

    public String getValue(HtmlElement element) {
        String key = key(element);
        String v = values.get(key);
        if (v != null) return v;
        String attr = element.getAttribute("value");
        return attr == null ? "" : attr;
    }

    public void setValue(HtmlElement element, String value) {
        values.put(key(element), value == null ? "" : value);
        caretBlink = System.currentTimeMillis();
    }

    public boolean isChecked(HtmlElement element) {
        Boolean v = checked.get(key(element));
        if (v != null) return v;
        return element.getAttribute("checked") != null;
    }

    public void setChecked(HtmlElement element, boolean value) {
        checked.put(key(element), value);
    }

    public int getSelection(HtmlElement element) {
        Integer v = selections.get(key(element));
        if (v != null) return v;
        String selected = element.getAttribute("data-selected");
        try {
            return selected == null ? 0 : Integer.parseInt(selected);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public void setSelection(HtmlElement element, int index) {
        selections.put(key(element), Math.max(0, index));
    }

    public HtmlElement focused() {
        return null;
    }

    public String getFocusedPath() {
        return focusedPath;
    }

    public boolean isFocused(HtmlElement element) {
        return focusedPath != null && focusedPath.equals(pathOf(element));
    }

    public void focus(HtmlElement element) {
        focusedPath = element == null ? null : pathOf(element);
        caretBlink = System.currentTimeMillis();
    }

    public void blur() {
        focusedPath = null;
    }

    /** 处理一个可打印字符 / 退格 / 回车；返回是否消费。 */
    public boolean type(HtmlElement element, char ch, int keyCode) {
        if (element == null) return false;
        String tag = element.getTagName();
        boolean text = "input".equals(tag) || "textarea".equals(tag);
        if (!text) return false;
        String current = getValue(element);
        if (keyCode == 259) { // GLFW_KEY_BACKSPACE
            if (!current.isEmpty()) setValue(element, current.substring(0, current.length() - 1));
            return true;
        }
        if (keyCode == 257 || keyCode == 335) { // enter / kp enter
            EventBus.dispatch(element, EventBus.HtmlEvent.keyboard(EventBus.CHANGE, element, keyCode, '\0'));
            return true;
        }
        if (ch != '\0') {
            setValue(element, current + ch);
            EventBus.dispatch(element, EventBus.HtmlEvent.keyboard(EventBus.INPUT, element, keyCode, ch));
            return true;
        }
        return false;
    }

    public long caretBlink() {
        return caretBlink;
    }

    /** select 当前选中 option 的文本。 */
    public String selectionText(HtmlElement select) {
        java.util.List<HtmlElement> options = select.childElements();
        if (options.isEmpty()) return "";
        int index = getSelection(select) % options.size();
        StringBuilder sb = new StringBuilder();
        for (HtmlNode child : options.get(index).children()) {
            if (child.isText()) sb.append(((HtmlText) child).text());
        }
        return sb.toString().trim();
    }

    public static String key(HtmlElement element) {
        String id = element.getId();
        if (id != null && !id.isEmpty()) return "id:" + id;
        String name = element.getAttribute("name");
        if (name != null && !name.isEmpty()) return "name:" + name;
        return "path:" + pathOf(element);
    }

    /** 用子节点索引链表示元素路径（与 InteractionState 一致）。 */
    public static String pathOf(HtmlElement element) {
        StringBuilder sb = new StringBuilder();
        HtmlElement current = element;
        while (current != null && current.parent() != null) {
            HtmlElement parent = current.parent();
            int index = 0;
            for (HtmlElement child : parent.childElements()) {
                if (child == current) break;
                index++;
            }
            sb.insert(0, "/" + index);
            current = parent;
        }
        return sb.length() == 0 ? "0" : sb.toString();
    }
}
