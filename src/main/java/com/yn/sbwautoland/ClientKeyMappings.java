package com.yn.sbwautoland;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.event.TickEvent;
import org.lwjgl.glfw.GLFW;

public final class ClientKeyMappings {
    private static final String CATEGORY = "key.categories.sbw_autoland";
    private static final KeyMapping AIRDROP = new KeyMapping("key.sbw_autoland.airdrop",
            KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_KP_7, CATEGORY);
    private static final KeyMapping TOGGLE_HATCH = new KeyMapping("key.sbw_autoland.toggle_hatch",
            KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_KP_8, CATEGORY);
    private static final KeyMapping TOGGLE_CARGO = new KeyMapping("key.sbw_autoland.toggle_cargo",
            KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_KP_9, CATEGORY);
    private static final KeyMapping KUANGBIAO_RELEASE = new KeyMapping("key.sbw_autoland.kuangbiao_release",
            KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_B, CATEGORY);

    public static void register(RegisterKeyMappingsEvent event) {
        event.register(AIRDROP);
        event.register(TOGGLE_HATCH);
        event.register(TOGGLE_CARGO);
        event.register(KUANGBIAO_RELEASE);
    }

    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.m_91087_();
        boolean inGame = mc.f_91080_ == null && mc.f_91074_ != null && mc.f_91073_ != null;

        // m_90859_ is KeyMapping.consumeClick() in the Forge 1.20.1 SRG namespace.
        while (AIRDROP.m_90859_()) {
            if (inGame && AirdropManager.isTransportC130(mc.f_91074_.m_20202_())) {
                NetworkHandler.sendAirdropTrigger();
            }
        }
        while (TOGGLE_HATCH.m_90859_()) {
            if (inGame) NetworkHandler.sendToggleHatch();
        }
        while (TOGGLE_CARGO.m_90859_()) {
            if (inGame) NetworkHandler.sendToggleCargo();
        }
        while (KUANGBIAO_RELEASE.m_90859_()) {
            if (inGame) NetworkHandler.sendKuangbiaoRelease();
        }
    }
}
