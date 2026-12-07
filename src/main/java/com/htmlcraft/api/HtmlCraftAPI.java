package com.htmlcraft.api;

import com.mojang.logging.LogUtils;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;

@Mod(HtmlCraftAPI.MOD_ID)
public class HtmlCraftAPI {
    public static final String MOD_ID = "htmlcraftapi";
    public static final Logger LOGGER = LogUtils.getLogger();

    public HtmlCraftAPI(FMLJavaModLoadingContext context) {
        LOGGER.info("HtmlCraft API 初始化");
        try {
            com.htmlcraft.api.render.HtmlImages.install();
        } catch (Throwable t) {
            LOGGER.warn("HtmlCraft API 图片支持初始化失败（服务端环境或纹理不可用）", t);
        }
    }
}
