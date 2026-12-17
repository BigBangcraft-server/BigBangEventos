package br.com.bigbangcraft.eventos.bingo;

import com.pedrodalben.bigbangeventos.api.module.BigBangEventModule;
import com.pedrodalben.bigbangeventos.api.module.EventModuleContext;
import com.pedrodalben.bigbangeventos.platform.PlatformScheduler.ScheduledHandle;
import java.time.Duration;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;

public final class BingoEntrypoint implements ModInitializer, BigBangEventModule {
    // Fabric creates separate instances for the main entrypoint and the SDK entrypoint.
    private static final BingoModule BINGO = new BingoModule();
    private static MinecraftServer server;
    private ScheduledHandle ticker;

    @Override public void onInitialize() {
        BINGO.register();
        ServerLifecycleEvents.SERVER_STARTING.register(value -> server = value);
        ServerLifecycleEvents.SERVER_STOPPED.register(value -> server = null);
    }

    @Override public String id() { return "bingo"; }
    @Override public String name() { return "BigBangEventos Bingo"; }
    @Override public String version() {
        return FabricLoader.getInstance().getModContainer("bigbangeventos_bingo").orElseThrow()
                .getMetadata().getVersion().getFriendlyString();
    }
    @Override public int requiredApiVersion() { return 4; }

    @Override public void onEnable(EventModuleContext context) {
        BINGO.start(server, context.configDirectory());
        ticker = context.scheduler().scheduleRepeating(Duration.ofSeconds(1), BINGO::tick);
    }

    @Override public void onDisable(EventModuleContext context) {
        if (ticker != null) ticker.cancel();
        BINGO.stop();
    }
}
