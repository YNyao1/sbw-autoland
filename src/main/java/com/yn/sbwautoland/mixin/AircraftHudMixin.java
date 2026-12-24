package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.client.overlay.weapon.AircraftHud;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.yn.sbwautoland.AutoLandController;
import com.yn.sbwautoland.ClientAutoLandState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AircraftHud.class, remap = false)
public class AircraftHudMixin {

    @Inject(method = "render", at = @At("TAIL"), remap = false)
    private void sbwAutoLand$onHudRender(VehicleEntity vehicle, Player player, ForgeGui gui,
                                         GuiGraphics gg, float partialTick, int screenWidth, int screenHeight,
                                         CallbackInfo ci) {
        if (vehicle == null || !ClientAutoLandState.isActiveFor(vehicle.m_19879_())) {
            return;
        }

        Font font = Minecraft.m_91087_().f_91062_;
        int phase = ClientAutoLandState.phase;

        int lampColor;
        int borderColor;
        String statusText;

        switch (phase) {
            case AutoLandController.PHASE_ALIGNED:
                boolean pulse = ((System.currentTimeMillis() / 280L) % 2L) == 0L;
                lampColor = pulse ? 0xFF00FF66 : 0xFF00CC44;
                borderColor = 0xFF00E676;
                statusText = "直线对准 · 可按 [Shift] 接管手动降落";
                break;
            case AutoLandController.PHASE_TURNING:
                lampColor = 0xFFFFCC00;
                borderColor = 0xFFD4A017;
                statusText = "半椭圆盘旋中 · 等待切入直线进近段";
                break;
            case AutoLandController.PHASE_GLIDESLOPE:
                lampColor = 0xFF29B6F6;
                borderColor = 0xFF0288D1;
                statusText = "全自动下滑着陆中 (按 W 可随时复飞)";
                break;
            case AutoLandController.PHASE_ROLLOUT:
                lampColor = 0xFFFFFFFF;
                borderColor = 0xFFB0BEC5;
                statusText = "主轮接地 · 跑道匀减速滑行刹停中";
                break;
            case AutoLandController.PHASE_TAXI_TO_HANGAR:
                lampColor = 0xFFFF9800;
                borderColor = 0xFFE65100;
                statusText = "地面自动滑行前往目标机库门口...";
                break;
            case AutoLandController.PHASE_BACK_IN_HANGAR:
                lampColor = 0xFFCE93D8;
                borderColor = 0xFF8E24AA;
                statusText = "调头机头朝外 · 平稳倒车入库中...";
                break;
            case AutoLandController.PHASE_TAXI_TO_RUNWAY:
                lampColor = 0xFF26C6DA;
                borderColor = 0xFF00838F;
                statusText = "出库自动滑行至跑道起始起飞点...";
                break;
            case AutoLandController.PHASE_TAKEOFF_ROLL:
                lampColor = 0xFFFFEE58;
                borderColor = 0xFFFBC02D;
                statusText = "跑道对准 · 满油门加速滑跑起飞！";
                break;
            case AutoLandController.PHASE_CLIMB:
                lampColor = 0xFF4FC3F7;
                borderColor = 0xFF039BE5;
                statusText = "离地升空 · 收起落架爬升至巡航高度...";
                break;
            default:
                lampColor = 0xFF4DD0E1;
                borderColor = 0xFF26A69A;
                statusText = "飞往目标机场五边进近航线...";
                break;
        }

        String line1 = ClientAutoLandState.airportName + "  |  " + statusText;
        String line2 = String.format("距目标 %.0fm   |   偏航 %+.1fm   |   相对高度 %+.0fm",
                ClientAutoLandState.distToRunway,
                ClientAutoLandState.crossErr,
                ClientAutoLandState.altAboveRunway);

        int textW = Math.max(font.m_92895_(line1), font.m_92895_(line2));
        int boxW = textW + 32;
        int boxH = 28;
        int x = (screenWidth - boxW) / 2;
        int y = 34;

        gg.m_280509_(x, y, x + boxW, y + boxH, 0xB80E1412);
        gg.m_280509_(x, y, x + boxW, y + 1, borderColor);
        gg.m_280509_(x, y + boxH - 1, x + boxW, y + boxH, borderColor);
        gg.m_280509_(x, y, x + 1, y + boxH, borderColor);
        gg.m_280509_(x + wSafe(boxW), y, x + boxW, y + boxH, borderColor);

        int lx = x + 8;
        int ly = y + 9;
        gg.m_280509_(lx - 1, ly - 1, lx + 11, ly + 11, (lampColor & 0x00FFFFFF) | 0x55000000);
        gg.m_280509_(lx, ly, lx + 10, ly + 10, lampColor);
        gg.m_280509_(lx + 2, ly + 2, lx + 5, ly + 5, 0xCCFFFFFF);

        gg.m_280488_(font, line1, x + 24, y + 5, (phase == AutoLandController.PHASE_ALIGNED) ? 0xFF80FF9E : 0xFFE8F5E9);
        gg.m_280488_(font, line2, x + 24, y + 16, 0xFFB0BEC5);
    }

    private static int wSafe(int boxW) {
        return boxW - 1;
    }
}
