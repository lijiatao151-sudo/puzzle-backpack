package com.dafeiyu.puzzlebackpack.menu;

import com.dafeiyu.puzzlebackpack.PuzzleBackpackMod;
import com.dafeiyu.puzzlebackpack.core.Core.BackpackData;
import com.dafeiyu.puzzlebackpack.server.ServerActions;
import com.dafeiyu.puzzlebackpack.util.PieceItems;
import com.dafeiyu.puzzlebackpack.storage.PlayerData;
import com.mojang.datafixers.util.Pair;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ElytraItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;

import java.util.Optional;

/**
 * Container behind the puzzle backpack screen. Only armor, offhand and the
 * 2x2 crafting grid are real vanilla slots; the puzzle grid / pouch /
 * building slot / tray are custom data synced separately. There are no
 * main-inventory or hotbar slots, so the vanilla inventory cannot be used
 * to bypass the pouch.
 *
 * Slot layout (screen coords are in client.UiLayout, keep in sync):
 *   0..3 armor head/chest/legs/feet, 4 offhand, 5 result, 6..9 crafting.
 */
public class BackpackMenu extends AbstractContainerMenu {
    public static final int SLOT_ARMOR = 0, SLOT_OFFHAND = 4, SLOT_RESULT = 5, SLOT_CRAFT = 6;
    private final CraftingContainer craftSlots = new TransientCraftingContainer(this, 2, 2);
    private final ResultContainer resultSlots = new ResultContainer();
    private final Player player;

    public BackpackMenu(int id, Inventory inv) {
        super(PuzzleBackpackMod.BACKPACK_MENU.get(), id);
        this.player = inv.player;
        EquipmentSlot[] armor = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        ResourceLocation[] armorIcons = {InventoryMenu.EMPTY_ARMOR_SLOT_HELMET,
                InventoryMenu.EMPTY_ARMOR_SLOT_CHESTPLATE,
                InventoryMenu.EMPTY_ARMOR_SLOT_LEGGINGS,
                InventoryMenu.EMPTY_ARMOR_SLOT_BOOTS};
        for (int i = 0; i < 4; i++) {
            final EquipmentSlot slotType = armor[i];
            final ResourceLocation armorIcon = armorIcons[i];
            addSlot(new Slot(inv, 39 - i, 8, 10 + i * 18) {
                @Override public boolean mayPlace(ItemStack stack) {
                    if (stack.getItem() instanceof ArmorItem a) return a.getEquipmentSlot() == slotType;
                    if (slotType == EquipmentSlot.CHEST && stack.getItem() instanceof ElytraItem)
                        return true;
                    // Vanilla also equips carved pumpkins / mob heads in
                    // the helmet slot (Equipable, not ArmorItem).
                    return inv.player.getEquipmentSlotForItem(stack) == slotType;
                }
                @Override public int getMaxStackSize() { return 1; }
                /** Vanilla armour silhouette while the slot is empty. */
                @Override public Pair<ResourceLocation, ResourceLocation> getNoItemIcon() {
                    return Pair.of(InventoryMenu.BLOCK_ATLAS, armorIcon);
                }
            });
        }
        addSlot(new Slot(inv, 40, 96, 58)); // offhand
        addSlot(new ResultSlot(inv.player, craftSlots, resultSlots, 0, 152, 25));
        for (int r = 0; r < 2; r++)
            for (int c = 0; c < 2; c++)
                addSlot(new Slot(craftSlots, c + r * 2, 96 + c * 18, 16 + r * 18));
    }

    public CraftingContainer craftSlots() { return craftSlots; }

    @Override
    public void slotsChanged(Container container) {
        Level level = player.level();
        if (!level.isClientSide && player instanceof ServerPlayer sp) {
            Optional<CraftingRecipe> recipe = level.getRecipeManager()
                    .getRecipeFor(RecipeType.CRAFTING, craftSlots, level);
            resultSlots.setItem(0, recipe.map(r -> r.assemble(craftSlots, level.registryAccess()))
                    .orElse(ItemStack.EMPTY));
            sp.connection.send(new net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket(
                    containerId, incrementStateId(), SLOT_RESULT, resultSlots.getItem(0)));
        }
    }

    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player clicker) {
        // Taking the crafting result routes output into the pouch / tray
        // instead of the cursor, so nothing lands in the vanilla inventory.
        if (slotId == SLOT_RESULT && clicker instanceof ServerPlayer sp
                && !sp.level().isClientSide && !sp.isCreative()) {
            ItemStack result = resultSlots.getItem(0);
            if (!result.isEmpty() && PieceItems.idOf(result).isEmpty()) {
                // Unregistered (other-mod) result cannot route to the
                // pouch; vanilla cursor take instead of deleting it.
                super.clicked(slotId, button, clickType, clicker);
                return;
            }
            if (!result.isEmpty()) {
                ServerActions.routeStack(sp, result.copy());
                for (int i = 0; i < craftSlots.getContainerSize(); i++) {
                    ItemStack in = craftSlots.getItem(i);
                    if (!in.isEmpty()) {
                        ItemStack remaining = in.getItem().getCraftingRemainingItem(in);
                        in.shrink(1);
                        if (!remaining.isEmpty()) routeOrReturn(sp, remaining);
                    }
                }
                slotsChanged(craftSlots);
                ServerActions.syncAndSave(sp);
            }
            return;
        }
        super.clicked(slotId, button, clickType, clicker);
    }

    @Override
    public ItemStack quickMoveStack(Player p, int index) {
        if (index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        if (p instanceof ServerPlayer sp && !p.level().isClientSide) {
            if (PieceItems.idOf(stack).isEmpty()) return ItemStack.EMPTY;
            ServerActions.routeStack(sp, stack.copy());
            // routeStack drops any pouch overflow at the feet, so the
            // slot always clears (keeping a remainder would duplicate).
            slot.set(ItemStack.EMPTY);
            slot.setChanged();
            ServerActions.syncAndSave(sp);
        }
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player p) {
        // Menu dies with the player; it is not tied to a block position.
        return p.isAlive();
    }

    @Override
    public void removed(Player p) {
        super.removed(p);
        if (p instanceof ServerPlayer sp && !p.level().isClientSide) {
            // Crafting leftovers go to the pouch, never the vanilla inventory.
            for (int i = 0; i < craftSlots.getContainerSize(); i++) {
                ItemStack in = craftSlots.getItem(i);
                if (!in.isEmpty()) routeOrReturn(sp, in.copy());
            }
            craftSlots.clearContent();
            ItemStack carried = getCarried();
            if (!carried.isEmpty()) {
                routeOrReturn(sp, carried.copy());
                setCarried(ItemStack.EMPTY);
            }
            ServerActions.syncAndSave(sp);
        }
    }

    /** Route to the pouch; unroutable stacks return to the inventory. */
    private static void routeOrReturn(ServerPlayer sp, ItemStack stack) {
        if (PieceItems.idOf(stack).isEmpty()) {
            ItemStack copy = stack.copy();
            if (!sp.getInventory().add(copy)) sp.drop(copy, false);
        } else {
            ServerActions.routeStack(sp, stack);
        }
    }

    public BackpackData data() {
        return player instanceof ServerPlayer sp ? PlayerData.get(sp) : null;
    }
}
