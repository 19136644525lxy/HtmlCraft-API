import com.htmlcraft.api.binding.MustacheLite;
import com.htmlcraft.api.core.HtmlElement;
import com.htmlcraft.api.parser.HtmlParser;
import com.htmlcraft.api.screen.EventBus;
import com.htmlcraft.api.screen.FormState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class M2Test {
    static int pass = 0, fail = 0;

    static void check(String name, boolean ok) {
        if (ok) { pass++; System.out.println("ok   " + name); }
        else { fail++; System.out.println("FAIL " + name); }
    }

    public static void main(String[] args) {
        Map<String, Object> data = new HashMap<>();
        data.put("a", 1);
        data.put("name", "<b>x</b>");
        List<Object> items = new ArrayList<>();
        items.add("one"); items.add("two");
        data.put("items", items);

        check("if true", MustacheLite.render("{{#if a == 1}}yes{{else}}no{{/if}}", data).equals("yes"));
        check("if false", MustacheLite.render("{{#if a == 2}}yes{{else}}no{{/if}}", data).equals("no"));
        check("each", MustacheLite.render("{{#each items}}{{this}},{{/each}}", data).equals("one,two,"));
        check("var escaped", MustacheLite.render("{{name}}", data).equals("&lt;b&gt;x&lt;/b&gt;"));
        check("path", MustacheLite.render("{{#if a > 0}}ok{{/if}}", data).equals("ok"));

        var doc = HtmlParser.parse("<body><div id='a'><span id='b'>x</span></div></body>");
        HtmlElement a = doc.findById("a");
        HtmlElement b = doc.findById("b");
        List<String> log = new ArrayList<>();
        EventBus.on(a, EventBus.CLICK, e -> log.add("a:" + e.getCurrentTarget().getId()));
        EventBus.on(b, EventBus.CLICK, e -> log.add("b:" + e.getCurrentTarget().getId()));
        EventBus.dispatch(b, EventBus.HtmlEvent.pointer(EventBus.CLICK, b, 0, 0));
        check("bubbles to root", log.contains("b:b") && log.contains("a:a"));

        log.clear();
        EventBus.on(b, EventBus.CLICK, e -> e.stopPropagation());
        EventBus.dispatch(b, EventBus.HtmlEvent.pointer(EventBus.CLICK, b, 0, 0));
        check("stop propagation", log.contains("b:b") && !log.contains("a:a"));

        FormState form = new FormState();
        HtmlElement input = HtmlParser.parse("<body><input id='i' type='text'/></body>").findById("i");
        check("type char", form.type(input, 'h', -1) && form.getValue(input).equals("h"));
        form.type(input, 'i', -1);
        check("type second", form.getValue(input).equals("hi"));
        form.type(input, '\0', 259);
        check("backspace", form.getValue(input).equals("h"));
        check("empty backspace no crash", form.type(HtmlParser.parse("<body><input id='z'/></body>").findById("z"), '\0', 259));

        HtmlElement check1 = HtmlParser.parse("<body><input id='c' type='checkbox'/></body>").findById("c");
        boolean before = form.isChecked(check1);
        form.setChecked(check1, !before);
        check("checkbox toggle", form.isChecked(check1) == !before);

        HtmlElement select = HtmlParser.parse("<body><select id='s'><option>a</option><option>b</option></select></body>").findById("s");
        check("select text 0", form.selectionText(select).equals("a"));
        form.setSelection(select, 1);
        check("select text 1", form.selectionText(select).equals("b"));

        System.out.println("RESULT pass=" + pass + " fail=" + fail);
    }
}
