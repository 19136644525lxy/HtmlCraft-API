package com.htmlcraft.api;

import net.fabricmc.api.ModInitializer;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * HtmlCraft API 主入口类（Fabric 版）。
 * <p>实现 {@link ModInitializer}，在游戏加载阶段完成 API 初始化。
 * <p>原理：Fabric 通过 fabric.mod.json 中 entrypoints.main 指定的类调用 onInitialize，
 * 与 Forge 的 @Mod 注解 + FMLJavaModLoadingContext 等价。
 */
public class HtmlCraftAPI implements ModInitializer {
    public static final String MOD_ID = "htmlcraftapi";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        try {
            com.htmlcraft.api.render.HtmlImages.install();
        } catch (Throwable t) {
            LOGGER.warn("HtmlCraft API image support unavailable", t);
        }
        LOGGER.info("HtmlCraft API 初始化 (Fabric)");
    }

    /** 构建 ResourceLocation 便捷方法（与 Forge 侧映射一致） */
    public static ResourceLocation id(String path) {
        return new ResourceLocation(MOD_ID, path);
    }
}
