package com.htmlcraft.api;

import com.htmlcraft.api.binding.DataContext;
import com.htmlcraft.api.binding.TemplateEngine;
import com.htmlcraft.api.screen.HtmlScreen;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/**
 * HtmlCraft API 对外统一入口（Fabric 26.2 版）。
 * 提供便捷的 HTML 渲染 Screen 创建方法。
 * <p>26.2 变化：Text 类重命名为 Component（包路径 net.minecraft.network.chat）。
 */
public class HtmlRendererAPI {

    /** 创建一个 HTML Screen 构建器。 */
    public static Builder createScreen(Component title) {
        return new Builder(title);
    }

    /**
     * Screen 构建器。
     * 通过链式调用配置 HTML 内容、CSS 样式、数据上下文与点击回调，
     * 最终 {@link #build()} 生成可被 {@code client.gui.setScreen(screen)} 打开的 {@link HtmlScreen}。
     */
    public static class Builder {
        private final Component title;
        private String html;
        private String css;
        private DataContext dataContext;
        private Consumer<HtmlScreen.ClickEvent> clickHandler;
        private int preferredWidth = -1;
        private int preferredHeight = -1;

        Builder(Component title) {
            this.title = title;
        }

        public Builder html(String html) {
            this.html = html;
            return this;
        }

        public Builder css(String css) {
            this.css = css;
            return this;
        }

        public Builder data(DataContext context) {
            this.dataContext = context;
            return this;
        }

        public Builder onClick(Consumer<HtmlScreen.ClickEvent> handler) {
            this.clickHandler = handler;
            return this;
        }

        /** Preferred content size; &lt;=0 means use screen size. */
        public Builder preferredSize(int width, int height) {
            this.preferredWidth = width;
            this.preferredHeight = height;
            return this;
        }

        /**
         * 构建 HtmlScreen 实例。
         * <p>每次 {@link HtmlScreen#init()} 会重新调用 {@link #getHtml()}，
         * 因此模板中的 {{variable}} 会在屏幕初始化时根据当前 DataContext 渲染。
         *
         * @return 配置完成的 HtmlScreen
         */
        public HtmlScreen build() {
            final String finalHtml = html != null ? html : "<div>无内容</div>";
            final String finalCss = css;
            final DataContext finalData = dataContext != null ? dataContext : new DataContext();
            final Consumer<HtmlScreen.ClickEvent> finalHandler = clickHandler;

            HtmlScreen screen = new HtmlScreen(title) {
                @Override
                protected String getHtml() {
                    return TemplateEngine.render(finalHtml, finalData);
                }

                @Override
                protected String getCss() {
                    return finalCss;
                }
            };
            if (finalHandler != null) {
                screen.setClickHandler(finalHandler);
            }
            if (preferredWidth > 0 && preferredHeight > 0) {
                screen.setPreferredSize(preferredWidth, preferredHeight);
            }
            return screen;
        }
    }
}
