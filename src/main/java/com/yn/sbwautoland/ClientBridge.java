package com.yn.sbwautoland;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.IEventBus;
import static com.yn.sbwautoland.NetworkHandler.*;

@net.minecraftforge.api.distmarker.OnlyIn(net.minecraftforge.api.distmarker.Dist.CLIENT)
public final class ClientBridge {
    public static boolean mounted(int id){return KuangbiaoClientRenderer.isQ5Loaded(id);}
    static void setExtremeMode(boolean enabled){C2Client.extremeMode=enabled;}
    static void register(IEventBus modEventBus){
            modEventBus.addListener(C2DisplayRenderer::register);
            MinecraftForge.EVENT_BUS.addListener(C2Client::tick);
            modEventBus.addListener(ClientKeyMappings::register);
            MinecraftForge.EVENT_BUS.addListener(ClientKeyMappings::onClientTick);
            MinecraftForge.EVENT_BUS.addListener(ParachuteClientRenderer::onRenderLevelStage);
            MinecraftForge.EVENT_BUS.addListener(ParachuteClientRenderer::onClientTick);
            MinecraftForge.EVENT_BUS.addListener(KuangbiaoClientRenderer::onRenderLevelStage);
            MinecraftForge.EVENT_BUS.addListener(KuangbiaoClientRenderer::onRenderGuiOverlay);
            MinecraftForge.EVENT_BUS.addListener(AirportSurveyorClientRenderer::onRenderLevelStage);
    }
    static void map(C2DisplayEntity b){TacticalStrikeMapScreen.open(b);}
    static void openPlanner(){AirportPlannerScreen.open();}
    static void apply(C2Wire.Frame frame){C2Client.apply(frame);}
    static void apply(KuangbiaoDetonatePacket p){KuangbiaoClientRenderer.triggerDetonation(p.x(), p.burstY(), p.groundY(), p.z());}
    static void apply(KuangbiaoSyncPacket p){KuangbiaoClientRenderer.updateState(p.cradles(), p.loadedQ5Ids(), p.bombs());}
    static void apply(ChuteSyncPacket p){ParachuteClientRenderer.updateChutes(p.entries());}
    static void apply(SurveyorSyncPacket p){AirportSurveyorClientRenderer.update(p);}
}
