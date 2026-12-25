package com.yn.sbwautoland;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(SbwAutoLandMod.MODID)
public class SbwAutoLandMod {
    public static final String MODID = "sbw_autoland";
    public static final Logger LOGGER = LoggerFactory.getLogger(MODID);

    public SbwAutoLandMod() {
        SbwAutoLandConfig.register(ModLoadingContext.get());
        IEventBus modEventBus = FMLJavaModLoadingContext.get().getModEventBus();
        MinecraftForge.EVENT_BUS.addListener(this::onServerStarting);
        MinecraftForge.EVENT_BUS.addListener(this::onServerStopping);
        C2Display.register(modEventBus);
        ModItems.register(modEventBus);
        MinecraftForge.EVENT_BUS.addListener(C2Display::protect);
        MinecraftForge.EVENT_BUS.addListener(EngagementPolicy::preventSecondaryBlast);
        MinecraftForge.EVENT_BUS.addListener(EngagementPolicy::detonate);
        MinecraftForge.EVENT_BUS.addListener(EngagementPolicy::destroy);
        MinecraftForge.EVENT_BUS.addListener(EngagementPolicy::grief);
        MinecraftForge.EVENT_BUS.addListener(EngagementPolicy::projectile);
        MinecraftForge.EVENT_BUS.addListener(EngagementPolicy::place);
        MinecraftForge.EVENT_BUS.addListener(UnitRegistry::join);
        MinecraftForge.EVENT_BUS.addListener(UnitRegistry::load);
        MinecraftForge.EVENT_BUS.addListener(UnitRegistry::unload);
        MinecraftForge.EVENT_BUS.addListener(UnitRegistry::leave);
        MinecraftForge.EVENT_BUS.addListener(C2Server::tick);
        MinecraftForge.EVENT_BUS.addListener(C2Server::seat);
        MinecraftForge.EVENT_BUS.addListener(C2Server::logout);
        MinecraftForge.EVENT_BUS.addListener(ChunkForceLoadManager::tick);
        modEventBus.addListener(this::onCommonSetup);
        MinecraftForge.EVENT_BUS.addListener(this::onRegisterCommands);
        MinecraftForge.EVENT_BUS.addListener(CasMissionManager::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(CasMissionManager::onServerStopping);
        MinecraftForge.EVENT_BUS.addListener(AirdropManager::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(AirdropManager::onServerStopping);
        MinecraftForge.EVENT_BUS.addListener(AirdropSortieManager::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(AirdropSortieManager::onServerStopping);
        MinecraftForge.EVENT_BUS.addListener(AirdropManager::onEntityJoinLevel);
        MinecraftForge.EVENT_BUS.addListener(AirdropManager::onEntityLeaveLevel);
        MinecraftForge.EVENT_BUS.addListener(AirdropManager::onLivingFall);
        MinecraftForge.EVENT_BUS.addListener(AirdropManager::onLivingAttack);
        MinecraftForge.EVENT_BUS.addListener(LaserDesignatorItem::onLeftClickEmpty);
        MinecraftForge.EVENT_BUS.addListener(LaserDesignatorItem::onLeftClickBlock);
        MinecraftForge.EVENT_BUS.addListener(LaserDesignatorItem::onAttackEntity);
        MinecraftForge.EVENT_BUS.addListener(SbwInfiniteAmmoBoxItem::onEntityInteract);
        MinecraftForge.EVENT_BUS.addListener(SbwInfiniteAmmoBoxItem::onLivingTick);
        MinecraftForge.EVENT_BUS.addListener(KuangbiaoNukeManager::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(KuangbiaoNukeManager::onServerStopping);
        MinecraftForge.EVENT_BUS.addListener(KuangbiaoBombItem::onEntityInteract);
        MinecraftForge.EVENT_BUS.addListener(IffIdentifierItem::onEntityInteract);
        MinecraftForge.EVENT_BUS.addListener(KuangbiaoCradleItem::onRightClickBlock);
        MinecraftForge.EVENT_BUS.addListener(AirportSurveyorItem::onLeftClickEmpty);
        MinecraftForge.EVENT_BUS.addListener(AirportSurveyorItem::onLeftClickBlock);
        MinecraftForge.EVENT_BUS.addListener(C2Server::stop);
        MinecraftForge.EVENT_BUS.addListener(ChunkForceLoadManager::stop);
        if (net.minecraftforge.fml.loading.FMLEnvironment.dist.isClient()) {
            ClientBridge.register(modEventBus);
        }
    }

    private void onServerStarting(ServerStartingEvent event) {
        AirportConfig.loadForServer(event.getServer());
    }

    private void onServerStopping(ServerStoppingEvent event) {
        AirportSurveyorItem.clearSessions();
        AirportConfig.save();
        AirportConfig.unloadWorld();
    }

    private void onCommonSetup(final FMLCommonSetupEvent event) {
        event.enqueueWork(NetworkHandler::register);
        LOGGER.info("[SBW AutoLand] Initialized with {} airports.", AirportConfig.getAirports().size());
    }

    private void onRegisterCommands(final RegisterCommandsEvent event) {
        AutoLandCommand.register(event.getDispatcher());
    }
}
