package com.htmlcraft.api.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 图片资源工具：路径解析、尺寸缓存、纹理绘制（Minecraft 1.20.1）。
 * <p>
 * 支持 {@code <img src>} 与 {@code background-image: url(...)} 两种用法。
 * 资源路径只允许小写字母、数字、下划线、点、斜杠、连字符，并拒绝 {@code ..}，
 * 避免通过模板/资源包路径穿越读取任意文件。
 * <p>
 * 纹理尺寸从 {@link NativeImage} 读取一次并缓存；读取失败返回 null，
 * 调用方回退到默认尺寸（不会重复刷屏日志）。
 */
public final class HtmlImages {

    /** 图片填充模式，对应 CSS object-fit / background-size。 */
    public enum Fit {
        /** 拉伸铺满（默认）。 */
        FILL,
        /** 等比缩放，完整放入。 */
        CONTAIN,
        /** 等比缩放，铺满并裁剪。 */
        COVER,
        /** 原始尺寸，不缩放。 */
        NONE
    }

    private static final int DEFAULT_WIDTH = 32;
    private static final int DEFAULT_HEIGHT = 32;

    private static final Map<String, int[]> SIZE_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, ResourceLocation> LOCATION_CACHE = new ConcurrentHashMap<>();

    private HtmlImages() {}

    /** 在模组初始化时调用：把资源尺寸能力注入布局层。 */
    public static void install() {
        ImageMetrics.setProvider(HtmlImages::sizeOf);
    }

    /**
     * 规范化为 {@code namespace:path}。
     * <p>
     * 接受 {@code url(...)} 包裹、单/双引号、以及省略命名空间的路径（默认 {@code minecraft}）。
     * 非法路径返回 null。
     */
    public static String normalize(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.startsWith("url(")) {
            s = s.substring(4).trim();
            if (s.endsWith(")")) s = s.substring(0, s.length() - 1).trim();
        }
        if ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'"))) {
            s = s.substring(1, s.length() - 1).trim();
        }
        if (s.isEmpty() || s.contains("..")) return null;
        if (!s.matches("[a-z0-9_.:/-]+")) return null;
        if (!s.contains(":")) {
            s = "minecraft:" + s;
        }
        String pathPart = s.substring(s.indexOf(':') + 1);
        if (pathPart.isEmpty() || pathPart.startsWith("/") || pathPart.endsWith("/")) return null;
        return s;
    }

    /** 规范化为 ResourceLocation；非法返回 null。 */
    public static ResourceLocation location(String raw) {
        String normalized = normalize(raw);
        if (normalized == null) return null;
        return LOCATION_CACHE.computeIfAbsent(normalized, ResourceLocation::tryParse);
    }

    /** 返回 [width, height]；未知或读取失败返回 null。 */
    public static int[] sizeOf(String raw) {
        String normalized = normalize(raw);
        if (normalized == null) return null;
        int[] cached = SIZE_CACHE.get(normalized);
        if (cached != null) {
            return cached.length == 0 ? null : cached;
        }
        int[] size = readSize(normalized);
        SIZE_CACHE.put(normalized, size == null ? new int[0] : size);
        return size;
    }

    private static int[] readSize(String normalized) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return null;
        ResourceLocation loc = location(normalized);
        if (loc == null) return null;
        Optional<Resource> resource = mc.getResourceManager().getResource(loc);
        if (!resource.isPresent()) return null;
        try (InputStream in = resource.get().open(); NativeImage image = NativeImage.read(in)) {
            return new int[] {image.getWidth(), image.getHeight()};
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** 绘制图片；返回是否成功绘制。 */
    public static boolean draw(GuiGraphics graphics, String raw,
                               int x, int y, int w, int h, Fit fit) {
        if (w <= 0 || h <= 0) return false;
        ResourceLocation loc = location(raw);
        if (loc == null) return false;
        int[] size = sizeOf(raw);
        int tw = size != null ? size[0] : DEFAULT_WIDTH;
        int th = size != null ? size[1] : DEFAULT_HEIGHT;
        if (tw <= 0 || th <= 0) return false;

        switch (fit) {
            case CONTAIN: {
                float scale = Math.min((float) w / tw, (float) h / th);
                int dw = Math.max(1, Math.round(tw * scale));
                int dh = Math.max(1, Math.round(th * scale));
                graphics.blit(loc, x + (w - dw) / 2, y + (h - dh) / 2, dw, dh,
                        0.0F, 0.0F, tw, th, tw, th);
                return true;
            }
            case COVER: {
                float scale = Math.max((float) w / tw, (float) h / th);
                int srcW = Math.min(tw, Math.max(1, Math.round(w / scale)));
                int srcH = Math.min(th, Math.max(1, Math.round(h / scale)));
                int u = (tw - srcW) / 2;
                int v = (th - srcH) / 2;
                graphics.blit(loc, x, y, w, h, u, v, srcW, srcH, tw, th);
                return true;
            }
            case NONE: {
                graphics.blit(loc, x, y, Math.min(w, tw), Math.min(h, th),
                        0.0F, 0.0F, tw, th, tw, th);
                return true;
            }
            case FILL:
            default:
                graphics.blit(loc, x, y, w, h, 0.0F, 0.0F, tw, th, tw, th);
                return true;
        }
    }

    /** 解析 CSS object-fit / background-size 关键字。 */
    public static Fit parseFit(String value) {
        if (value == null) return Fit.FILL;
        String v = value.trim().toLowerCase();
        if (v.contains("cover")) return Fit.COVER;
        if (v.contains("contain")) return Fit.CONTAIN;
        if (v.contains("none") || v.contains("auto")) return Fit.NONE;
        return Fit.FILL;
    }

    /** 清除尺寸缓存（资源包重载时调用）。 */
    public static void clearCache() {
        SIZE_CACHE.clear();
        LOCATION_CACHE.clear();
    }
}
