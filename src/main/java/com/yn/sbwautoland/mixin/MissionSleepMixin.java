package com.yn.sbwautoland.mixin;

import com.yn.sbwautoland.EngagementPolicy;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.SleepStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.ArrayList;
import java.util.List;

/**
 * Excludes unmanned MissionPilotFakePlayer instances from vanilla sleep-percentage calculations
 * so active CAS/airdrop sorties never block players from sleeping through the night.
 */
@Mixin(SleepStatus.class)
public abstract class MissionSleepMixin {
    @ModifyVariable(method = "update(Ljava/util/List;)Z", at = @At("HEAD"), argsOnly = true, require = 1)
    private List<ServerPlayer> sbw$excludeMissionPilotsUpdate(List<ServerPlayer> players) {
        return sbw$filter(players);
    }

    @ModifyVariable(method = "areEnoughDeepSleeping(ILjava/util/List;)Z", at = @At("HEAD"), argsOnly = true, require = 1)
    private List<ServerPlayer> sbw$excludeMissionPilotsDeep(List<ServerPlayer> players) {
        return sbw$filter(players);
    }

    @Unique
    private static List<ServerPlayer> sbw$filter(List<ServerPlayer> players) {
        if (players == null || players.isEmpty()) return players;
        boolean hasPilot = false;
        for (ServerPlayer p : players) {
            if (EngagementPolicy.missionPilot(p)) {
                hasPilot = true;
                break;
            }
        }
        if (!hasPilot) return players;
        List<ServerPlayer> filtered = new ArrayList<>(players.size());
        for (ServerPlayer p : players) {
            if (!EngagementPolicy.missionPilot(p)) filtered.add(p);
        }
        return filtered;
    }
}
