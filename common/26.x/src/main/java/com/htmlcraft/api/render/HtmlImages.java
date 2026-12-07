package com.htmlcraft.api.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;

import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 1.3：图片渲染工具（26.x，GuiGraphicsExtractor）。
 * <p>26.x 的 {@code blit} 使用归一化 UV（u0..u1 / v0..v1），因此 cover 裁剪
 * 可以直接通过缩小的 UV 子区间实现，无需 scissor。
 */
public final class HtmlImages {

    public enum Fit { FILL, CONTAIN, COVER, NONE }

    private static final Pattern VALID_PATH = Pattern.compile("[a-z0-9_.:/-]+");

    private static final Map<String, Identifier> IDENT_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, int[]> SIZE_CACHE = new ConcurrentHashMap<>();
    private static final Map<Identifier, Boolean> MISSING = new ConcurrentHashMap<>();
    private static final Map<Identifier, DynamicTexture> UPLOADED = new ConcurrentHashMap<>();

    private HtmlImages() {
    }

    public static void install() {
        ImageMetrics.setProvider(HtmlImages::sizeOf);
    }

    /** URL → 规范路径（无命名空间补 minecraft:），非法返回 null。 */
    public static String normalize(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        int lp = s.indexOf("url(");
        if (lp >= 0) {
            int start = lp + 4;
            int end = s.indexOf(')', start);
            if (end < 0) return null;
            s = s.substring(start, end).trim();
        }
        if (s.length() >= 2) {
            char first = s.charAt(0), last = s.charAt(s.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                s = s.substring(1, s.length() - 1);
            }
        }
        s = s.replace('\\', '/');
        if (s.startsWith("minecraft:")) {
            s = s.substring("minecraft:".length());
        }
        if (!VALID_PATH.matcher(s).matches() || s.contains("..")) return null;
        if (s.isEmpty()) return null;
        return "minecraft:" + s;
    }

    public static Identifier location(String normalized) {
        if (normalized == null) return null;
        return IDENT_CACHE.computeIfAbsent(normalized, p -> {
            try {
                return Identifier.tryParse(p);
            } catch (Exception e) {
                return null;
            }
        });
    }

    public static int[] sizeOf(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        return SIZE_CACHE.computeIfAbsent(raw, key -> {
            Identifier id = location(normalize(key));
            if (id == null) return null;
            try {
                Minecraft mc = Minecraft.getInstance();
                if (mc == null) return null;
                Resource res = mc.getResourceManager().getResource(id).orElse(null);
                if (res == null) return null;
                try (InputStream in = res.open()) {
                    NativeImage image = NativeImage.read(in);
                    int[] size = new int[]{image.getWidth(), image.getHeight()};
                    image.close();
                    return size;
                }
            } catch (Exception e) {
                return null;
            }
        });
    }

    public static Identifier ensureTexture(String raw) {
        Identifier id = location(normalize(raw));
        if (id == null) return null;
        if (Boolean.TRUE.equals(MISSING.get(id))) return null;
        if (UPLOADED.containsKey(id)) return id;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) return null;
            Resource res = mc.getResourceManager().getResource(id).orElse(null);
            if (res == null) {
                MISSING.put(id, true);
                return null;
            }
            try (InputStream in = res.open()) {
                NativeImage image = NativeImage.read(in);
                DynamicTexture texture = new DynamicTexture(() -> "htmlcraft-api-image", image);
                TextureManager tm = mc.getTextureManager();
                tm.register(id, texture);
                UPLOADED.put(id, texture);
                SIZE_CACHE.put(raw, new int[]{image.getWidth(), image.getHeight()});
            }
            return id;
        } catch (Exception e) {
            MISSING.put(id, true);
            return null;
        }
    }

    public static void releaseTextures() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            for (Map.Entry<Identifier, DynamicTexture> e : UPLOADED.entrySet()) {
                mc.getTextureManager().release(e.getKey());
                e.getValue().close();
            }
        }
        UPLOADED.clear();
    }

    public static void clearCache() {
        releaseTextures();
        IDENT_CACHE.clear();
        SIZE_CACHE.clear();
        MISSING.clear();
    }

    public static Fit parseFit(String value) {
        if (value == null) return Fit.FILL;
        switch (value.trim().toLowerCase()) {
            case "contain": return Fit.CONTAIN;
            case "cover": return Fit.COVER;
            case "none": return Fit.NONE;
            default: return Fit.FILL;
        }
    }

    /** 按 fit 在 (x, y, w, h) 内绘制图片（26.x 归一化 UV）。 */
    public static void draw(GuiGraphicsExtractor graphics, String raw, int x, int y, int w, int h, Fit fit) {
        int[] intrinsic = sizeOf(raw);
        int texW = intrinsic != null ? intrinsic[0] : 16;
        int texH = intrinsic != null ? intrinsic[1] : 16;
        if (texW <= 0 || texH <= 0) return;
        Identifier id = ensureTexture(raw);
        if (id == null) return;

        double boxRatio = w / (double) h;
        double imgRatio = texW / (double) texH;

        int dx = x, dy = y, dw = w, dh = h;
        float u0 = 0, u1 = 1, v0 = 0, v1 = 1;

        switch (fit) {
            case CONTAIN -> {
                if (imgRatio > boxRatio) {
                    dh = Math.max(1, (int) Math.round(w / imgRatio));
                    dy = y + (h - dh) / 2;
                } else {
                    dw = Math.max(1, (int) Math.round(h * imgRatio));
                    dx = x + (w - dw) / 2;
                }
            }
            case COVER -> {
                if (imgRatio > boxRatio) {
                    double frac = boxRatio / imgRatio;
                    u0 = (float) ((1 - frac) / 2);
                    u1 = (float) ((1 + frac) / 2);
                } else {
                    double frac = imgRatio / boxRatio;
                    v0 = (float) ((1 - frac) / 2);
                    v1 = (float) ((1 + frac) / 2);
                }
            }
            case NONE -> {
                dw = texW;
                dh = texH;
                dx = x + (w - dw) / 2;
                dy = y + (h - dh) / 2;
            }
            default -> { }
        }

        try {
            graphics.blit(id, dx, dy, dx + dw, dy + dh, u0, u1, v0, v1);
        } catch (Exception ignored) {
        }
    }
}
