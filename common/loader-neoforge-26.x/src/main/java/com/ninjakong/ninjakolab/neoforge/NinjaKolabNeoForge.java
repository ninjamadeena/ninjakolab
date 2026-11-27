package com.ninjakong.ninjakolab.neoforge;

import com.ninjakong.ninjakolab.core.ModSnapshot;
import com.ninjakong.ninjakolab.core.PingStore;
import com.ninjakong.ninjakolab.mc.NinjaKolabPlatform;
import com.ninjakong.ninjakolab.mc.PingTracker;
import com.ninjakong.ninjakolab.mc.PlatformBridge;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.HandlerThread;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforgespi.language.IConfigurable;
import net.neoforged.neoforgespi.language.IModFileInfo;
import net.neoforged.neoforgespi.language.IModInfo;
import net.neoforged.neoforgespi.language.ModFileScanData;

import java.lang.annotation.ElementType;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Mod(NinjaKolabPlatform.MODID)
public class NinjaKolabNeoForge implements PlatformBridge {
    public NinjaKolabNeoForge(IEventBus modBus, ModContainer container) {
        NinjaKolabPlatform.setBridge(this);
        modBus.addListener(this::registerPayloads);
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> PingTracker.onServerTick(e.getServer()));
    }

    private void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1").optional().executesOn(HandlerThread.NETWORK);
        registrar.playToClient(PingPayloads.Request.TYPE, PingPayloads.Request.CODEC, this::onPingRequest);
        registrar.playToServer(PingPayloads.Response.TYPE, PingPayloads.Response.CODEC, this::onPingResponse);
        registrar.playToClient(PingPayloads.Table.TYPE, PingPayloads.Table.CODEC, this::onPingTable);
    }

    private void onPingRequest(PingPayloads.Request payload, IPayloadContext context) {
        context.reply(new PingPayloads.Response(payload.id()));
    }

    private void onPingResponse(PingPayloads.Response payload, IPayloadContext context) {
        if (context.player() != null) {
            PingTracker.onPingResponse(context.player().getUUID(), payload.id());
        }
    }

    private void onPingTable(PingPayloads.Table payload, IPayloadContext context) {
        PingStore.replace(payload.pings());
    }

    @Override
    public Path getConfigDir() {
        return FMLPaths.CONFIGDIR.get();
    }

    @Override
    public String getLoaderName() {
        return "NeoForge";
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
        return player.connection.hasChannel(PingPayloads.Request.TYPE);
    }

    @Override
    public void sendPingRequest(ServerPlayer player, long id) {
        PacketDistributor.sendToPlayer(player, new PingPayloads.Request(id));
    }

    @Override
    public void sendPingTable(ServerPlayer player, Map<UUID, Integer> pings) {
        PacketDistributor.sendToPlayer(player, new PingPayloads.Table(pings));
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

        if (owningFile != null && owningFile.getFile() != null) {
            ModFileScanData scan = owningFile.getFile().getScanResult();
            if (scan != null) {
                List<ModFileScanData.AnnotationData> modAnnotations = scan.getAnnotatedBy(Mod.class, ElementType.TYPE)
                        .filter(a -> info.getModId().equals(a.annotationData().get("value")))
                        .toList();
                if (!modAnnotations.isEmpty()) {
                    boolean allClientDist = true;
                    for (ModFileScanData.AnnotationData ann : modAnnotations) {
                        if (!isClientOnlyDistAttribute(ann.annotationData().get("dist"))) {
                            allClientDist = false;
                            break;
                        }
                    }
                    if (allClientDist) return true;
                }
            }
        }

        boolean hasCoreClientDep = false;
        boolean hasServerDep = false;
        for (IModInfo.ModVersion dep : info.getDependencies()) {
            String depId = dep.getModId();
            if ("minecraft".equals(depId) || "neoforge".equals(depId)) {
                if (dep.getSide() == IModInfo.DependencySide.CLIENT) {
                    hasCoreClientDep = true;
                } else if (dep.getSide() == IModInfo.DependencySide.BOTH || dep.getSide() == IModInfo.DependencySide.SERVER) {
                    hasServerDep = true;
                }
            }
        }
        return hasCoreClientDep && !hasServerDep;
    }

    private static boolean isClientOnlyDistAttribute(Object distObj) {
        if (distObj == null) return false;
        if (distObj instanceof List<?> list) {
            if (list.isEmpty()) return false;
            for (Object item : list) {
                if (!String.valueOf(item).contains("CLIENT")) return false;
            }
            return true;
        }
        String s = String.valueOf(distObj);
        return s.contains("CLIENT") && !s.contains("DEDICATED_SERVER");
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
