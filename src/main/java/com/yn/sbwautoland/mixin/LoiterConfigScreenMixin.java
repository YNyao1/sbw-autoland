package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.client.screens.LoiterConfigScreen;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.yn.sbwautoland.AirportConfig;
import com.yn.sbwautoland.AutoLandController;
import com.yn.sbwautoland.ClientAutoLandState;
import com.yn.sbwautoland.NetworkHandler;
import com.yn.sbwautoland.KuangbiaoNukeManager;
import com.yn.sbwautoland.TacticalStrikeMapScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(value = LoiterConfigScreen.class, remap = false)
public abstract class LoiterConfigScreenMixin extends Screen {

    @Shadow @Final
    private VehicleEntity vehicle;

    @Shadow @Final
    private int imageWidth;

    @Shadow @Final
    private int imageHeight;

    @Unique
    private int sbwAutoLand$panelLeft;
    @Unique
    private int sbwAutoLand$panelTop;
    @Unique
    private int sbwAutoLand$panelWidth = 176;
    @Unique
    private int sbwAutoLand$panelHeight = 112;

    protected LoiterConfigScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "m_7856_", at = @At("TAIL"), remap = false)
    private void sbwAutoLand$onInit(CallbackInfo ci) {
        int left = (this.f_96543_ - this.imageWidth) / 2;
        int top = (this.f_96544_ - this.imageHeight) / 2;

        this.sbwAutoLand$panelLeft = left;
        this.sbwAutoLand$panelTop = top + this.imageHeight + 5;

        List<AirportConfig.Airport> airports = AirportConfig.getAirports();
        if (ClientAutoLandState.selectedAirportIndex >= airports.size()) {
            ClientAutoLandState.selectedAirportIndex = 0;
        }

        // Row 1: <  [Airport / Runway]  >
        this.m_142416_(Button.m_253074_(Component.m_237113_("<"), btn -> {
            List<AirportConfig.Airport> list = AirportConfig.getAirports();
            if (!list.isEmpty()) {
                ClientAutoLandState.selectedAirportIndex =
                        (ClientAutoLandState.selectedAirportIndex - 1 + list.size()) % list.size();
                ClientAutoLandState.selectedHangarIndex = 0;
                ClientAutoLandState.clearAirportTelemetry();
            }
        }).m_252987_(sbwAutoLand$panelLeft + 6, sbwAutoLand$panelTop + 16, 16, 15).m_253136_());

        this.m_142416_(Button.m_253074_(Component.m_237113_(">"), btn -> {
            List<AirportConfig.Airport> list = AirportConfig.getAirports();
            if (!list.isEmpty()) {
                ClientAutoLandState.selectedAirportIndex =
                        (ClientAutoLandState.selectedAirportIndex + 1) % list.size();
                ClientAutoLandState.selectedHangarIndex = 0;
                ClientAutoLandState.clearAirportTelemetry();
            }
        }).m_252987_(sbwAutoLand$panelLeft + sbwAutoLand$panelWidth - 22, sbwAutoLand$panelTop + 16, 16, 15).m_253136_());

        // Row 2: <  [Hangar HAS-01..10]  >
        this.m_142416_(Button.m_253074_(Component.m_237113_("<"), btn -> {
            AirportConfig.Airport ap = AirportConfig.getAirport(ClientAutoLandState.selectedAirportIndex);
            if (ap != null && ap.hangars != null && !ap.hangars.isEmpty()) {
                ClientAutoLandState.selectedHangarIndex =
                        (ClientAutoLandState.selectedHangarIndex - 1 + ap.hangars.size()) % ap.hangars.size();
            }
        }).m_252987_(sbwAutoLand$panelLeft + 6, sbwAutoLand$panelTop + 34, 16, 15).m_253136_());

        this.m_142416_(Button.m_253074_(Component.m_237113_(">"), btn -> {
            AirportConfig.Airport ap = AirportConfig.getAirport(ClientAutoLandState.selectedAirportIndex);
            if (ap != null && ap.hangars != null && !ap.hangars.isEmpty()) {
                ClientAutoLandState.selectedHangarIndex =
                        (ClientAutoLandState.selectedHangarIndex + 1) % ap.hangars.size();
            }
        }).m_252987_(sbwAutoLand$panelLeft + sbwAutoLand$panelWidth - 22, sbwAutoLand$panelTop + 34, 16, 15).m_253136_());

        // Row 3: Racetrack Hold  |  Full AutoLand (+Auto Hangar)
        this.m_142416_(Button.m_253074_(Component.m_237113_("五边等待"), btn -> {
            if (this.vehicle != null) {
                NetworkHandler.sendActionToServer(
                        this.vehicle.m_19879_(),
                        AutoLandController.MODE_RACETRACK,
                        ClientAutoLandState.selectedAirportIndex,
                        ClientAutoLandState.selectedHangarIndex
                );
                this.m_7379_();
            }
        }).m_252987_(sbwAutoLand$panelLeft + 6, sbwAutoLand$panelTop + 53, 80, 16).m_253136_());

        this.m_142416_(Button.m_253074_(Component.m_237113_("降落并入库"), btn -> {
            if (this.vehicle != null) {
                NetworkHandler.sendActionToServer(
                        this.vehicle.m_19879_(),
                        AutoLandController.MODE_AUTOLAND,
                        ClientAutoLandState.selectedAirportIndex,
                        ClientAutoLandState.selectedHangarIndex
                );
                this.m_7379_();
            }
        }).m_252987_(sbwAutoLand$panelLeft + 90, sbwAutoLand$panelTop + 53, 80, 16).m_253136_());

        // Row 4: Taxi to Hangar (nose-out)  |  Taxi out & Auto Takeoff
        this.m_142416_(Button.m_253074_(Component.m_237113_("滑回机库"), btn -> {
            if (this.vehicle != null) {
                NetworkHandler.sendActionToServer(
                        this.vehicle.m_19879_(),
                        AutoLandController.MODE_TAXI_HANGAR,
                        ClientAutoLandState.selectedAirportIndex,
                        ClientAutoLandState.selectedHangarIndex
                );
                this.m_7379_();
            }
        }).m_252987_(sbwAutoLand$panelLeft + 6, sbwAutoLand$panelTop + 72, 80, 16).m_253136_());

        this.m_142416_(Button.m_253074_(Component.m_237113_("出库起飞"), btn -> {
            if (this.vehicle != null) {
                NetworkHandler.sendActionToServer(
                        this.vehicle.m_19879_(),
                        AutoLandController.MODE_TAKEOFF,
                        ClientAutoLandState.selectedAirportIndex,
                        ClientAutoLandState.selectedHangarIndex
                );
                this.m_7379_();
            }
        }).m_252987_(sbwAutoLand$panelLeft + 90, sbwAutoLand$panelTop + 72, 80, 16).m_253136_());

        // The route/loiter editor delegates CAS loadouts to the tactical map.
        // Place the link above the native panel so it stays visible at a large GUI scale.
        if (this.vehicle != null && KuangbiaoNukeManager.isQ5(this.vehicle)) {
            this.m_142416_(Button.m_253074_(Component.m_237113_("战术打击地图 · 狂飙一号"), btn ->
                    Minecraft.m_91087_().m_91152_(new TacticalStrikeMapScreen()))
                    .m_252987_(left, Math.max(2, top - 18), imageWidth, 15).m_253136_());
        }
        this.m_142416_(Button.m_253074_(Component.m_237113_("停止自动飞控 / 解除托管"), btn -> {
            if (this.vehicle != null) {
                NetworkHandler.sendActionToServer(
                        this.vehicle.m_19879_(),
                        AutoLandController.MODE_OFF,
                        0,
                        0
                );
                this.m_7379_();
            }
        }).m_252987_(sbwAutoLand$panelLeft + 6, sbwAutoLand$panelTop + 91, 164, 15).m_253136_());
    }

    @Inject(method = "m_88315_", at = @At("HEAD"), remap = false)
    private void sbwAutoLand$onRenderBg(GuiGraphics gg, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        int x = this.sbwAutoLand$panelLeft;
        int y = this.sbwAutoLand$panelTop;
        int w = this.sbwAutoLand$panelWidth;
        int h = this.sbwAutoLand$panelHeight;

        gg.m_280509_(x, y, x + w, y + h, 0xD8141A18);
        int border = 0xFF3A7D5C;
        gg.m_280509_(x, y, x + w, y + 1, border);
        gg.m_280509_(x, y + h - 1, x + w, y + h, border);
        gg.m_280509_(x, y, x + 1, y + h, border);
        gg.m_280509_(x + w - 1, y, x + w, y + h, border);

        gg.m_280509_(x + 1, y + 1, x + w - 1, y + 13, 0xCC1E332A);
        gg.m_280488_(this.f_96547_, "机场自动起降 & 机库滑行", x + 6, y + 3, 0xFF7BFFB0);

        // Airport name box
        gg.m_280509_(x + 24, y + 16, x + w - 24, y + 31, 0xCC0D1210);
        AirportConfig.Airport ap = AirportConfig.getAirport(ClientAutoLandState.selectedAirportIndex);
        String label = (ap != null) ? ap.name : "无可用机场";
        if (label.length() > 16) {
            label = label.substring(0, 15) + "..";
        }
        gg.m_280137_(this.f_96547_, label, x + w / 2, y + 20, 0xFFE8F5E9);

        // Hangar name box
        gg.m_280509_(x + 24, y + 34, x + w - 24, y + 49, 0xCC0D1210);
        String hangarLabel = "无配置机库";
        if (ap != null) {
            AirportConfig.Airport.Hangar hg = ap.getHangar(ClientAutoLandState.selectedHangarIndex);
            if (hg != null) {
                hangarLabel = hg.id + (hg.preferredRunway == null ? " (朝外)" : " / " + hg.preferredRunway);
            }
        }
        gg.m_280137_(this.f_96547_, hangarLabel, x + w / 2, y + 38, 0xFFFFE082);
    }
}
