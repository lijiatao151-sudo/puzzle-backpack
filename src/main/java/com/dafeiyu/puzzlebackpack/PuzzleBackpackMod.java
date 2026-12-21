package com.dafeiyu.puzzlebackpack;

import com.dafeiyu.puzzlebackpack.client.ClientSetup;
import com.dafeiyu.puzzlebackpack.menu.BackpackMenu;
import com.dafeiyu.puzzlebackpack.network.ModNetwork;
import com.mojang.logging.LogUtils;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.network.IContainerFactory;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.slf4j.Logger;

@Mod(PuzzleBackpackMod.MODID)
public class PuzzleBackpackMod {
    public static final String MODID = "puzzlebackpack";
    public static final Logger LOGGER = LogUtils.getLogger();

    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, MODID);
    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(ForgeRegistries.MENU_TYPES, MODID);

    public static final RegistryObject<Item> GEAR = ITEMS.register("gear",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> MIRROR_SHARD = ITEMS.register("mirror_shard",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> PUZZLE_PIECE = ITEMS.register("puzzle_piece",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> HOURGLASS = ITEMS.register("hourglass",
            () -> new Item(new Item.Properties()));

    public static final RegistryObject<MenuType<BackpackMenu>> BACKPACK_MENU = MENUS.register("backpack",
            () -> new MenuType<>((IContainerFactory<BackpackMenu>) (id, inv, data) -> new BackpackMenu(id, inv),
                    net.minecraft.world.flag.FeatureFlags.DEFAULT_FLAGS));

    public PuzzleBackpackMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        ITEMS.register(modBus);
        MENUS.register(modBus);
        modBus.addListener(this::commonSetup);
        modBus.addListener(this::creativeTab);
        net.minecraftforge.fml.ModLoadingContext.get().registerConfig(
                net.minecraftforge.fml.config.ModConfig.Type.COMMON, ModConfig.SPEC);
        MinecraftForge.EVENT_BUS.register(new com.dafeiyu.puzzlebackpack.server.RuntimeEvents());
        MinecraftForge.EVENT_BUS.register(new com.dafeiyu.puzzlebackpack.server.ModCommands());
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> ClientSetup::init);
    }

    private void commonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(ModNetwork::register);
    }

    private void creativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.INGREDIENTS) {
            event.accept(GEAR);
            event.accept(MIRROR_SHARD);
            event.accept(PUZZLE_PIECE);
            event.accept(HOURGLASS);
        }
    }
}
