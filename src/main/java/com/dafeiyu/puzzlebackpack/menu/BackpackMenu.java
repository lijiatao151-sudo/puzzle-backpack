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
                /** Vanilla InventoryMenu armour slots refuse to release
                 *  binding-cursed armour (creative excepted); ours did
                 *  not, so the backpack menu was a curse-removal
                 *  service (自迭代第9批). */
                @Override public boolean mayPickup(Player p) {
                    ItemStack stack = getItem();
                    if (!stack.isEmpty() && !p.isCreative()
                            && net.minecraft.world.item.enchantment.EnchantmentHelper
                                    .hasBindingCurse(stack))
                        return false;
                    return super.mayPickup(p);
                }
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

    /** Vanilla menus exclude the result slot from double-click
     *  PICKUP_ALL collection; without this the result could be
     *  collected onto the cursor without consuming ingredients
     *  (dupe, 0.12.3 audit). */
    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return slot.container != resultSlots
                && super.canTakeItemForPickAll(stack, slot);
    }

    @Override
    public void slotsChanged(Container container) {
        Level level = player.level();
        if (!level.isClientSide && player instanceof ServerPlayer sp
                && !(sp instanceof net.minecraftforge.common.util.FakePlayer)) {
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
                && !(sp instanceof net.minecraftforge.common.util.FakePlayer)
                && !sp.level().isClientSide && !sp.isCreative()) {
            ItemStack result = resultSlots.getItem(0);
            if (!result.isEmpty() && PieceItems.idOf(result).isEmpty()) {
                // Unregistered (other-mod) result cannot route to the
                // pouch; vanilla cursor take instead of deleting it.
                super.clicked(slotId, button, clickType, clicker);
                return;
            }
            // Shift-click crafts repeatedly like vanilla (one click
            // used to craft exactly once, so a stack of planks took
            // 16 shift-clicks). Capped, and stops if a craft round
            // consumed nothing -- an other-mod recipe whose remaining
            // item replaces its ingredient must not loop forever
            // routing results into the pouch / onto the ground
            // (自迭代第9批).
            int rounds = clickType == ClickType.QUICK_MOVE ? 64 : 1;
            boolean crafted = false;
            for (int round = 0; round < rounds; round++) {
                result = resultSlots.getItem(0);
                if (result.isEmpty()
                        || PieceItems.idOf(result).isEmpty()) break;
                int ingredientsBefore = 0;
                for (int i = 0; i < craftSlots.getContainerSize(); i++)
                    ingredientsBefore += craftSlots.getItem(i).getCount();
                ServerActions.routeStack(sp, result.copy());
                for (int i = 0; i < craftSlots.getContainerSize(); i++) {
                    ItemStack in = craftSlots.getItem(i);
                    if (!in.isEmpty()) {
                        ItemStack remaining = in.getItem().getCraftingRemainingItem(in);
                        in.shrink(1);
                        if (!remaining.isEmpty()) routeOrReturn(sp, remaining);
                    }
                }
                crafted = true;
                slotsChanged(craftSlots);
                int ingredientsAfter = 0;
                for (int i = 0; i < craftSlots.getContainerSize(); i++)
                    ingredientsAfter += craftSlots.getItem(i).getCount();
                if (ingredientsAfter >= ingredientsBefore) break;
            }
            if (crafted) ServerActions.syncAndSave(sp);
            return;
        }
        super.clicked(slotId, button, clickType, clicker);
    }

    @Override
    public ItemStack quickMoveStack(Player p, int index) {
        if (index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        // The result slot is handled in clicked() (ingredients are
        // consumed there); quick-moving it here would route the
        // result to the pouch without consuming anything -- a dupe
        // for any caller that reaches quickMoveStack directly
        // (自迭代第9批).
        if (index == SLOT_RESULT) return ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        if (p instanceof ServerPlayer sp && !p.level().isClientSide
                && !(sp instanceof net.minecraftforge.common.util.FakePlayer)) {
            if (PieceItems.idOf(stack).isEmpty()) return ItemStack.EMPTY;
            // Binding curse: shift-click must not bypass mayPickup.
            if (index < SLOT_OFFHAND && !p.isCreative()
                    && net.minecraft.world.item.enchantment.EnchantmentHelper
                            .hasBindingCurse(stack))
                return ItemStack.EMPTY;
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
        if (p instanceof ServerPlayer sp && !p.level().isClientSide
                && !(sp instanceof net.minecraftforge.common.util.FakePlayer)) {
            // Crafting leftovers go to the pouch, never the vanilla
            // inventory -- except on death, which also closes the
            // menu: routing then rescued craft-grid/carried items
            // from the death drop (keepInventory excepted, where
            // vanilla would have kept them anyway). Dead players
            // drop them at the death spot like everything else
            // (自迭代第5批).
            boolean toPouch = com.dafeiyu.puzzlebackpack.core.Core
                    .craftLeftoversToPouch(sp.isAlive(), sp.level().getGameRules()
                            .getBoolean(net.minecraft.world.level.GameRules
                                    .RULE_KEEPINVENTORY));
            for (int i = 0; i < craftSlots.getContainerSize(); i++) {
                ItemStack in = craftSlots.getItem(i);
                if (!in.isEmpty()) {
                    if (toPouch) routeOrReturn(sp, in.copy());
                    else sp.drop(in.copy(), false);
                }
            }
            craftSlots.clearContent();
            ItemStack carried = getCarried();
            if (!carried.isEmpty()) {
                if (toPouch) routeOrReturn(sp, carried.copy());
                else sp.drop(carried.copy(), false);
                setCarried(ItemStack.EMPTY);
            }
            if (toPouch) ServerActions.syncAndSave(sp);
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
