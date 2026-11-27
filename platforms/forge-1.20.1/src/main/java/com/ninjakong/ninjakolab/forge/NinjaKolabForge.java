package com.ninjakong.ninjakolab.forge;

import com.ninjakong.ninjakolab.core.ModSnapshot;
import com.ninjakong.ninjakolab.mc.NinjaKolabPlatform;
import com.ninjakong.ninjakolab.mc.PingTracker;
import com.ninjakong.ninjakolab.mc.PlatformBridge;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.forgespi.language.IConfigurable;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Mod(NinjaKolabPlatform.MODID)
public class NinjaKolabForge implements PlatformBridge {
    public NinjaKolabForge() {
        NinjaKolabPlatform.setBridge(this);
        PingChannel.register();
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ServerTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END && event.getServer() != null) {
                PingTracker.onServerTick(event.getServer());
            }
        });
    }

    @Override
    public Path getConfigDir() {
        return FMLPaths.CONFIGDIR.get();
    }

    @Override
    public String getLoaderName() {
        return "Forge";
    }

    @Override
    public List<ModSnapshot.ModEntry> collectInstalledMods() {
        List<ModSnapshot.ModEntry> result = new ArrayList<>();
        for (IModInfo info : ModList.get().getMods()) {
            String id = info.getModId();
            if (ModSnapshot.isBuiltin(id)) continue;
            String name = info.getDisplayName() != null ? info.getDisplayName() : id;
            String version = info.getVersion() != null ? info.getVersion().toString() : "0";
            result.add(new ModSnapshot.ModEntry(id, name, version, isClientOnlyMod(info)));
        }
        result.sort(Comparator.comparing(ModSnapshot.ModEntry::id));
        return result;
    }

    @Override
    public boolean hasPingChannel(ServerPlayer player) {
        return PingChannel.canSend(player);
    }

    @Override
    public void sendPingRequest(ServerPlayer player, long id) {
        PingChannel.sendRequest(player, id);
    }

    @Override
    public void sendPingTable(ServerPlayer player, Map<UUID, Integer> pings) {
        PingChannel.sendTable(player, pings);
    }

    private static boolean isClientOnlyMod(IModInfo info) {
        if (ModSnapshot.isKnownClientOnly(info.getModId())) return true;
        if (getBooleanConfig(info.getConfig(), "clientSideOnly")) return true;
        IModFileInfo owningFile = info.getOwningFile();
        if (owningFile != null && getBooleanConfig(owningFile.getConfig(), "clientSideOnly")) return true;

        String displayTest = getStringConfig(info.getConfig(), "displayTest");
        if (displayTest == null && owningFile != null) {
            displayTest = getStringConfig(owningFile.getConfig(), "displayTest");
        }
        if ("IGNORE_ALL_VERSION".equalsIgnoreCase(displayTest)
                || "IGNORE_SERVER_VERSION".equalsIgnoreCase(displayTest)) {
            return true;
        }

        Object propClientOnly = info.getModProperties().get("clientSideOnly");
        if (Boolean.TRUE.equals(propClientOnly) || "true".equalsIgnoreCase(String.valueOf(propClientOnly))) {
            return true;
        }

        boolean hasCoreClientDep = false;
        boolean hasServerDep = false;
        for (IModInfo.ModVersion dep : info.getDependencies()) {
            String depId = dep.getModId();
            if ("minecraft".equals(depId) || "forge".equals(depId)) {
                if (dep.getSide() == IModInfo.DependencySide.CLIENT) {
                    hasCoreClientDep = true;
                } else if (dep.getSide() == IModInfo.DependencySide.BOTH || dep.getSide() == IModInfo.DependencySide.SERVER) {
                    hasServerDep = true;
                }
            }
        }
        return hasCoreClientDep && !hasServerDep;
    }

    private static boolean getBooleanConfig(IConfigurable cfg, String key) {
        if (cfg == null) return false;
        Optional<Object> opt = cfg.getConfigElement(key);
        if (opt.isEmpty()) return false;
        Object v = opt.get();
        return Boolean.TRUE.equals(v) || "true".equalsIgnoreCase(String.valueOf(v));
    }

    private static String getStringConfig(IConfigurable cfg, String key) {
        if (cfg == null) return null;
        Optional<Object> opt = cfg.getConfigElement(key);
        return opt.map(String::valueOf).orElse(null);
    }
}
