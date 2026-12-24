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
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, SbwAutoLandMod.MODID);

    public static final RegistryObject<Item> LASER_DESIGNATOR = ITEMS.register(
            "laser_designator",
            () -> new LaserDesignatorItem(new Item.Properties().stacksTo(1))
    );

    public static final RegistryObject<Item> TACTICAL_STRIKE_MAP = ITEMS.register(
            "tactical_strike_map",
            () -> new TacticalStrikeMapItem(new Item.Properties().stacksTo(1))
    );

    public static final RegistryObject<Item> AIRDROP_RADIO = ITEMS.register(
            "airdrop_radio",
            () -> new AirdropRadioItem(new Item.Properties().stacksTo(1))
    );

    public static final RegistryObject<Item> SBW_INFINITE_AMMO_BOX = ITEMS.register(
            "sbw_infinite_ammo_box",
            () -> new SbwInfiniteAmmoBoxItem(new Item.Properties().stacksTo(16))
    );

    public static final RegistryObject<Item> KUANGBIAO_CRADLE = ITEMS.register(
            "kuangbiao_cradle",
            () -> new KuangbiaoCradleItem(new Item.Properties().stacksTo(16))
    );

    public static final RegistryObject<Item> KUANGBIAO_BOMB = ITEMS.register(
            "kuangbiao_bomb",
            () -> new KuangbiaoBombItem(new Item.Properties().stacksTo(16))
    );

    public static final RegistryObject<Item> KUANGBIAO_DETONATOR = ITEMS.register(
            "kuangbiao_detonator",
            () -> new KuangbiaoDetonatorItem(new Item.Properties().stacksTo(1))
    );

    public static final RegistryObject<Item> AIRPORT_SURVEYOR = ITEMS.register(
            "airport_surveyor",
            () -> new AirportSurveyorItem(new Item.Properties().stacksTo(1))
    );

    public static final RegistryObject<Item> AIRPORT_PLANNER = ITEMS.register(
            "airport_planner",
            () -> new AirportPlannerItem(new Item.Properties().stacksTo(1))
    );

    public static final RegistryObject<Item> IFF_IDENTIFIER = ITEMS.register(
            "iff_identifier",
            () -> new IffIdentifierItem(new Item.Properties().stacksTo(1))
    );

    public static final RegistryObject<CreativeModeTab> SBW_AUTOLAND_TAB = CREATIVE_MODE_TABS.register(
            "sbw_autoland_tab",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.sbw_autoland"))
                    .icon(() -> new ItemStack(TACTICAL_STRIKE_MAP.get()))
                    .displayItems((params, output) -> {
                        output.accept(LASER_DESIGNATOR.get());
                output.accept(TACTICAL_STRIKE_MAP.get());
                output.accept(C2Display.MAP.get());
                output.accept(C2Display.BOARD.get());
                        output.accept(AIRDROP_RADIO.get());
                        output.accept(SBW_INFINITE_AMMO_BOX.get());
                        output.accept(KUANGBIAO_CRADLE.get());
                        output.accept(KUANGBIAO_BOMB.get());
                        output.accept(KUANGBIAO_DETONATOR.get());
                        output.accept(AIRPORT_SURVEYOR.get());
                        output.accept(AIRPORT_PLANNER.get());
                        output.accept(IFF_IDENTIFIER.get());
                    })
                    .build()
    );

    public static void register(IEventBus modBus) {
        ITEMS.register(modBus);
        CREATIVE_MODE_TABS.register(modBus);
    }
}
