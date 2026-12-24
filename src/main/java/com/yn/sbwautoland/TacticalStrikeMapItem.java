package com.yn.sbwautoland;


import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

public class TacticalStrikeMapItem extends Item {
    public TacticalStrikeMapItem(Properties props) {
        super(props);
    }

    @Override
    public InteractionResultHolder<ItemStack> m_7203_(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.m_21120_(hand);
        if (level.f_46443_) {
            ClientBridge.map(null);
        }
        return InteractionResultHolder.m_19090_(stack);
    }

}
