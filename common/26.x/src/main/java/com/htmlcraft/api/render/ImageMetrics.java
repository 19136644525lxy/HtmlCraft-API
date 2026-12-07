package com.htmlcraft.api.render;

/**
 * 图片尺寸查询钩子（平台无关）。
 * <p>
 * 布局层只依赖原版类之外的纯逻辑，因此图片的“原始像素尺寸”由平台在初始化时
 * 注入一个 provider（见 {@link HtmlImages}）。未注入或资源缺失时返回 {@code null}，
 * 调用方使用默认尺寸。
 * <p>
 * 线程安全：provider 在初始化阶段设置一次，之后只读。
 */
public final class ImageMetrics {

    /** 返回 [width, height]；找不到返回 null。 */
    public interface Provider {
        int[] sizeOf(String resourcePath);
    }

    private static volatile Provider provider;

    private ImageMetrics() {}

    public static void setProvider(Provider p) {
        provider = p;
    }

    public static int[] sizeOf(String resourcePath) {
        Provider p = provider;
        if (p == null || resourcePath == null || resourcePath.isEmpty()) {
            return null;
        }
        try {
            int[] size = p.sizeOf(resourcePath);
            if (size != null && size.length >= 2 && size[0] > 0 && size[1] > 0) {
                return size;
            }
        } catch (RuntimeException ignored) {
            // 资源缺失或读取失败：交给调用方用默认值，不向渲染路径抛异常
        }
        return null;
    }
}
