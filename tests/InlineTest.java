import com.htmlcraft.api.core.HtmlElement;
import com.htmlcraft.api.core.HtmlNode;
import com.htmlcraft.api.layout.LayoutEngine;
import com.htmlcraft.api.layout.LayoutNode;
import com.htmlcraft.api.parser.HtmlParser;
import com.htmlcraft.api.style.StyleCalculator;
import com.htmlcraft.api.style.StyleSheet;

public class InlineTest {
    static int pass, fail;
    static void check(String name, boolean ok) { if (ok) { pass++; System.out.println("ok   " + name); } else { fail++; System.out.println("FAIL " + name); } }

    public static void main(String[] args) {
        // 1. 文本 + inline 元素按 DOM 顺序排在同一行
        var doc = HtmlParser.parse("<body><div id='box'>Hi <span id='s' style='display:inline;width:30px;height:12px'>X</span> tail</div></body>");
        var sheet = new StyleSheet();
        sheet.loadCss("#box { width: 200px; height: 60px; font-size: 10px; }");
        StyleCalculator.computeStyles(doc.getRootElement(), sheet, 800, 600);
        LayoutNode root = LayoutEngine.layout(doc.getRootElement(), 800, 600);
        LayoutNode box = find(root, "box");
        LayoutNode span = find(root, "s");
        check("box found", box != null && span != null);
        if (box != null && span != null) {
            LayoutNode firstText = null;
            for (LayoutNode c : box.getChildren()) { if (c.isTextNode()) { firstText = c; break; } }
            check("text node present", firstText != null);
            if (firstText != null) {
                check("span after text", span.getX() >= firstText.getX() + firstText.getWidth());
                check("same line", span.getY() == firstText.getY());
            }
        }

        // 2. 窄容器文本换行：高度增加
        var doc2 = HtmlParser.parse("<body><div id='narrow'>Hello world foo bar baz</div></body>");
        var sheet2 = new StyleSheet();
        sheet2.loadCss("#narrow { width: 40px; height: 200px; font-size: 10px; display: block; }");
        StyleCalculator.computeStyles(doc2.getRootElement(), sheet2, 800, 600);
        LayoutNode root2 = LayoutEngine.layout(doc2.getRootElement(), 800, 600);
        LayoutNode narrow = find(root2, "narrow");
        LayoutNode text = null;
        if (narrow != null) for (LayoutNode c : narrow.getChildren()) if (c.isTextNode()) { text = c; break; }
        check("narrow text wraps", text != null && text.getHeight() > 14);

        // 3. 纯 inline 元素（无文本）仍走块布局，不崩溃
        var doc3 = HtmlParser.parse("<body><div id='d'><span>T</span></div></body>");
        var sheet3 = new StyleSheet();
        sheet3.loadCss("#d { width: 100px; height: 50px; }");
        StyleCalculator.computeStyles(doc3.getRootElement(), sheet3, 800, 600);
        LayoutNode root3 = LayoutEngine.layout(doc3.getRootElement(), 800, 600);
        check("no text no crash", find(root3, "d") != null);

        // 4. 块级元素在文本流中另起一行
        var doc5 = HtmlParser.parse("<body><div id='m'>before <div id='blk' style='height:20px'>B</div> after</div></body>");
        var sheet5 = new StyleSheet();
        sheet5.loadCss("#m { width: 200px; height: 200px; font-size: 10px; }");
        StyleCalculator.computeStyles(doc5.getRootElement(), sheet5, 800, 600);
        LayoutNode root5 = LayoutEngine.layout(doc5.getRootElement(), 800, 600);
        LayoutNode m5 = find(root5, "m");
        LayoutNode blk5 = find(root5, "blk");
        LayoutNode before5 = null, after5 = null;
        if (m5 != null) {
            for (LayoutNode c : m5.getChildren()) {
                if (!c.isTextNode()) continue;
                String s = c.getTextContent();
                if (s.contains("before")) before5 = c;
                if (s.contains("after")) after5 = c;
            }
        }
        check("block breaks line", before5 != null && blk5 != null && after5 != null
                && before5.getY() + before5.getHeight() <= blk5.getY()
                && blk5.getY() + blk5.getHeight() <= after5.getY());

        // 5. vertical-align 基线/底部对齐
        var doc6 = HtmlParser.parse("<body><div id='v'>text <span id='s' style='width:10px;height:10px;vertical-align:bottom'>x</span></div></body>");
        var sheet6 = new StyleSheet();
        sheet6.loadCss("#v { width: 200px; height: 100px; font-size: 10px; }");
        StyleCalculator.computeStyles(doc6.getRootElement(), sheet6, 800, 600);
        LayoutNode root6 = LayoutEngine.layout(doc6.getRootElement(), 800, 600);
        LayoutNode v = find(root6, "v");
        LayoutNode s = find(root6, "s");
        check("vertical-align offset", v != null && s != null && s.getY() > v.getY());

        // 6. 两遍布局：box-sizing:border-box 的内容宽度 = 宽 - padding - border
        var doc7 = HtmlParser.parse("<body><div id='bb'><div id='c' style='height:10px'></div></div></body>");
        var sheet7 = new StyleSheet();
        sheet7.loadCss("#bb { width: 200px; padding: 10px; border: 2px solid #000; box-sizing: border-box; }");
        StyleCalculator.computeStyles(doc7.getRootElement(), sheet7, 800, 600);
        LayoutNode root7 = LayoutEngine.layout(doc7.getRootElement(), 800, 600);
        LayoutNode bb = find(root7, "bb");
        LayoutNode c = find(root7, "c");
        check("border-box child width", bb != null && c != null && c.getWidth() == 176);
        check("border-box child inset", bb != null && c != null && c.getX() == bb.getX() + 12);
        check("measure cache stored", c != null && c.getMeasuredWidth() == 176);

        // 7. 显式高度不被内容覆盖
        var doc8 = HtmlParser.parse("<body><div id='h'><div id='hc'></div></div></body>");
        var sheet8 = new StyleSheet();
        sheet8.loadCss("#h { width: 100px; height: 80px; } #hc { width: 20px; height: 40px; }");
        StyleCalculator.computeStyles(doc8.getRootElement(), sheet8, 800, 600);
        LayoutNode root8 = LayoutEngine.layout(doc8.getRootElement(), 800, 600);
        LayoutNode h = find(root8, "h");
        check("explicit height kept", h != null && h.getHeight() == 80);

        // 8. absolute 子元素不撑大父容器
        var doc9 = HtmlParser.parse("<body><div id='p'><div id='ab' style='position:absolute;width:400px;height:400px'></div></div></body>");
        var sheet9 = new StyleSheet();
        sheet9.loadCss("#p { width: 100px; height: 50px; }");
        StyleCalculator.computeStyles(doc9.getRootElement(), sheet9, 800, 600);
        LayoutNode root9 = LayoutEngine.layout(doc9.getRootElement(), 800, 600);
        LayoutNode p = find(root9, "p");
        check("absolute child no expand", p != null && p.getHeight() == 50);

        // 9. flex 子元素超出时父容器宽度不被回填撑大
        var doc10 = HtmlParser.parse("<body><div id='f'><div id='f1' style='width:100px;height:20px'></div><div id='f2' style='width:100px;height:20px'></div></div></body>");
        var sheet10 = new StyleSheet();
        sheet10.loadCss("#f { display: flex; width: 150px; height: 40px; }");
        StyleCalculator.computeStyles(doc10.getRootElement(), sheet10, 800, 600);
        LayoutNode root10 = LayoutEngine.layout(doc10.getRootElement(), 800, 600);
        LayoutNode f = find(root10, "f");
        check("flex width not expanded", f != null && f.getWidth() == 150);

        System.out.println("RESULT pass=" + pass + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }

    static LayoutNode find(LayoutNode node, String id) {
        if (node.getElement() != null && id.equals(node.getElement().getId())) return node;
        for (LayoutNode c : node.getChildren()) { LayoutNode r = find(c, id); if (r != null) return r; }
        return null;
    }
}
