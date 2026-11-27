package com.ninjakong.ninjakolab.mc;

import com.mojang.logging.LogUtils;
import com.ninjakong.ninjakolab.core.PartyConfigData;
import org.slf4j.Logger;

public final class NinjaKolabPlatform {
    public static final String MODID = "ninjakolab";
    public static final Logger LOGGER = LogUtils.getLogger();
    private static volatile PlatformBridge bridge;

    private NinjaKolabPlatform() {
    }

    public static void setBridge(PlatformBridge b) {
        bridge = b;
        PartyConfigData.setConfigDirSupplier(b::getConfigDir);
    }

    public static PlatformBridge get() {
        return bridge;
    }
}
