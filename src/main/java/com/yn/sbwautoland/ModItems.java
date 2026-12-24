package com.yn.sbwautoland;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public class ModItems {
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, SbwAutoLandMod.MODID);

    public static final DeferredRegister<CreativeModeTab> CREATIVE_MODE_TABS =
            DeferredRegister.create(Registries.f_279569_, SbwAutoLandMod.MODID);

    public static final RegistryObject<Item> LASER_DESIGNATOR = ITEMS.register(
            "laser_designator",
            () -> new LaserDesignatorItem(new Item.Properties().m_41487_(1))
    );

    public static final RegistryObject<Item> TACTICAL_STRIKE_MAP = ITEMS.register(
            "tactical_strike_map",
            () -> new TacticalStrikeMapItem(new Item.Properties().m_41487_(1))
    );

    public static final RegistryObject<Item> AIRDROP_RADIO = ITEMS.register(
            "airdrop_radio",
            () -> new AirdropRadioItem(new Item.Properties().m_41487_(1))
    );

    public static final RegistryObject<Item> SBW_INFINITE_AMMO_BOX = ITEMS.register(
            "sbw_infinite_ammo_box",
            () -> new SbwInfiniteAmmoBoxItem(new Item.Properties().m_41487_(16))
    );

    public static final RegistryObject<Item> KUANGBIAO_CRADLE = ITEMS.register(
            "kuangbiao_cradle",
            () -> new KuangbiaoCradleItem(new Item.Properties().m_41487_(16))
    );

    public static final RegistryObject<Item> KUANGBIAO_BOMB = ITEMS.register(
            "kuangbiao_bomb",
            () -> new KuangbiaoBombItem(new Item.Properties().m_41487_(16))
    );

    public static final RegistryObject<Item> KUANGBIAO_DETONATOR = ITEMS.register(
            "kuangbiao_detonator",
            () -> new KuangbiaoDetonatorItem(new Item.Properties().m_41487_(1))
    );

    public static final RegistryObject<Item> AIRPORT_SURVEYOR = ITEMS.register(
            "airport_surveyor",
            () -> new AirportSurveyorItem(new Item.Properties().m_41487_(1))
    );

    public static final RegistryObject<Item> AIRPORT_PLANNER = ITEMS.register(
            "airport_planner",
            () -> new AirportPlannerItem(new Item.Properties().m_41487_(1))
    );

    public static final RegistryObject<Item> IFF_IDENTIFIER = ITEMS.register(
            "iff_identifier",
            () -> new IffIdentifierItem(new Item.Properties().m_41487_(1))
    );

    public static final RegistryObject<CreativeModeTab> SBW_AUTOLAND_TAB = CREATIVE_MODE_TABS.register(
            "sbw_autoland_tab",
            () -> CreativeModeTab.builder()
                    .m_257941_(Component.m_237115_("itemGroup.sbw_autoland"))
                    .m_257737_(() -> new ItemStack(TACTICAL_STRIKE_MAP.get()))
                    .m_257501_((params, output) -> {
                        output.m_246326_(LASER_DESIGNATOR.get());
                output.m_246326_(TACTICAL_STRIKE_MAP.get());
                output.m_246326_(C2Display.MAP.get());
                output.m_246326_(C2Display.BOARD.get());
                        output.m_246326_(AIRDROP_RADIO.get());
                        output.m_246326_(SBW_INFINITE_AMMO_BOX.get());
                        output.m_246326_(KUANGBIAO_CRADLE.get());
                        output.m_246326_(KUANGBIAO_BOMB.get());
                        output.m_246326_(KUANGBIAO_DETONATOR.get());
                        output.m_246326_(AIRPORT_SURVEYOR.get());
                        output.m_246326_(AIRPORT_PLANNER.get());
                        output.m_246326_(IFF_IDENTIFIER.get());
                    })
                    .m_257652_()
    );

    public static void register(IEventBus modBus) {
        ITEMS.register(modBus);
        CREATIVE_MODE_TABS.register(modBus);
    }
}
