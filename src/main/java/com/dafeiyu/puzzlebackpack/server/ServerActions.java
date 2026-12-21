package com.dafeiyu.puzzlebackpack.server;

import com.dafeiyu.puzzlebackpack.core.Core;
import com.dafeiyu.puzzlebackpack.core.Core.*;
import com.dafeiyu.puzzlebackpack.menu.BackpackMenu;
import com.dafeiyu.puzzlebackpack.network.ModNetwork;
import com.dafeiyu.puzzlebackpack.network.ModNetwork.ActionPacket;
import com.dafeiyu.puzzlebackpack.storage.PlayerData;
import com.dafeiyu.puzzlebackpack.util.PieceItems;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkHooks;

import java.util.UUID;

/** Server-authoritative handling of every client action. */
public final class ServerActions {
    private static final UUID VITALITY_UUID = UUID.fromString("7d3f1c2a-9b4e-4f6a-8c1d-2e5a6b7c8d9e");

    private ServerActions() {}

    public static void syncAndSave(ServerPlayer player) {
        PlayerData.save(player);
        ModNetwork.sync(player);
    }

    /** Max-health card: +2 per stack, hard cap 60 (three rows of hearts). */
    public static void applyVitality(ServerPlayer player) {
        BackpackData d = PlayerData.get(player);
        AttributeInstance attr = player.getAttribute(Attributes.MAX_HEALTH);
        if (attr == null) return;
        attr.removeModifier(VITALITY_UUID);
        double bonus = d.maxHealth() - Core.BASE_MAX_HEALTH;
        if (bonus > 0) {
            attr.addPermanentModifier(new AttributeModifier(VITALITY_UUID,
                    "puzzlebackpack vitality", bonus, AttributeModifier.Operation.ADDITION));
        }
        if (player.getHealth() > player.getMaxHealth()) player.setHealth(player.getMaxHealth());
    }

    /**
     * Route a stack into the pouch; overflow drops at the player's feet.
     * @return remainder count that could not enter the pouch
     */
    private static int remainingDurability(ItemStack stack) {
        return stack.isDamageableItem() ? stack.getMaxDamage() - stack.getDamageValue() : -1;
    }

    public static int routeStack(ServerPlayer player, ItemStack stack) {
        if (stack.isEmpty() || PieceItems.idOf(stack).isEmpty()) return 0;
        BackpackData d = PlayerData.get(player);
        int remainder = d.pouchAdd(PieceItems.idOf(stack), stack.getCount(),
                stack.getMaxStackSize(), remainingDurability(stack));
        if (remainder > 0 && !player.isCreative()) {
            ItemStack drop = stack.copy();
            drop.setCount(remainder);
            player.drop(drop, false);
        }
        return remainder;
    }

    /** Route without dropping overflow (pickup / world drops stay in world). */
    public static int routeStackNoDrop(ServerPlayer player, ItemStack stack) {
        if (stack.isEmpty() || PieceItems.idOf(stack).isEmpty()) return 0;
        BackpackData d = PlayerData.get(player);
        return d.pouchAdd(PieceItems.idOf(stack), stack.getCount(),
                stack.getMaxStackSize(), remainingDurability(stack));
    }

    public static void openBackpack(ServerPlayer player) {
        if (!player.isAlive()) return;
        NetworkHooks.openScreen(player, new MenuProvider() {
            @Override public Component getDisplayName() {
                return Component.translatable("screen.puzzlebackpack.backpack");
            }
            @Override public AbstractContainerMenu createMenu(int id, Inventory inv, Player p) {
                return new BackpackMenu(id, inv);
            }
        });
        ModNetwork.sync(player);
    }

    private static final java.util.Map<UUID, Long> LAST_SYNC_REQUEST =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<UUID, Long> LAST_ACTION =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Forget per-player rate-limit state on logout. */
    public static void onLogout(ServerPlayer player) {
        LAST_SYNC_REQUEST.remove(player.getUUID());
        LAST_ACTION.remove(player.getUUID());
    }

    public static void handle(ServerPlayer player, ActionPacket p) {
        BackpackData d = PlayerData.get(player);
        // Grid/pouch/tray edits are only legitimate with the menu open;
        // a hacked client must not rearrange state from anywhere.
        boolean menuAction = switch (p.action) {
            case MOVE_PIECE, PIECE_TO_TRAY, PIECE_TO_POUCH, SPLIT_PUZZLE,
                 PLACE_PUZZLE, CYCLE_MODE, TOGGLE_TARGET, POUCH_CLICK,
                 BUILDING_CLICK -> true;
            default -> false;
        };
        if (menuAction && !(player.containerMenu instanceof BackpackMenu)) {
            ModNetwork.sync(player);
            return;
        }
        // Light rate limit on state-changing actions (legit clicks are
        // far slower than this; it only stops packet floods).
        if (p.action != ModNetwork.Action.REQUEST_SYNC
                && p.action != ModNetwork.Action.OPEN_BACKPACK) {
            long now = player.level().getGameTime();
            Long last = LAST_ACTION.get(player.getUUID());
            if (last != null && now - last < 1) return;
            LAST_ACTION.put(player.getUUID(), now);
        }
        boolean changed = false;
        switch (p.action) {
            case OPEN_BACKPACK -> {
                if (!(player.containerMenu instanceof BackpackMenu)) openBackpack(player);
                return;
            }
            case REQUEST_SYNC -> {
                // Rate-limit sync requests (screen init asks once).
                long now = player.level().getGameTime();
                Long last = LAST_SYNC_REQUEST.get(player.getUUID());
                if (last == null || now - last >= 10) {
                    LAST_SYNC_REQUEST.put(player.getUUID(), now);
                    ModNetwork.sync(player);
                }
                return;
            }
            case MOVE_PIECE -> changed = d.movePiece(p.a, p.b, p.c, p.d);
            case PIECE_TO_TRAY -> changed = d.pieceToTray(p.a);
            case PIECE_TO_POUCH -> changed = pieceToPouch(player, d, p.a);
            case SPLIT_PUZZLE -> changed = d.splitPuzzle(p.a);
            case PLACE_PUZZLE -> changed = d.placePuzzlePiece(p.a, p.b, p.c, p.d);
            case CYCLE_MODE -> changed = d.cycleToolMode(p.a);
            case SWAP_OFFHAND -> changed = swapOffhand(player, d);
            case TOGGLE_TARGET -> {
                // Only the five real target bits may be toggled.
                int valid = Core.TARGET_HOSTILE | Core.TARGET_NEUTRAL | Core.TARGET_ANIMAL
                        | Core.TARGET_PLAYER | Core.TARGET_PET;
                if (p.a != 0 && (p.a & ~valid) == 0 && Integer.bitCount(p.a) == 1) {
                    d.autoTargetMask ^= p.a;
                    changed = true;
                }
            }
            case CHOOSE_UPGRADE -> {
                UpgradeCard[] cards = UpgradeCard.values();
                if (p.a >= 0 && p.a < cards.length) {
                    int maxBefore = d.maxHealth();
                    changed = d.chooseUpgrade(cards[p.a]);
                    if (changed && cards[p.a] == UpgradeCard.VITALITY) {
                        applyVitality(player);
                        if (d.maxHealth() > maxBefore) player.heal(2.0f);
                    }
                }
            }
            case REROLL -> changed = d.reroll();
            case POUCH_CLICK -> changed = pouchClick(player, d, p.a, p.b != 0);
            case BUILDING_CLICK -> changed = buildingClick(player, d);
            case TOGGLE_BUILDING_MODE -> { d.buildingMode = !d.buildingMode; changed = true; }
        }
        // Always sync (client correction), only persist real changes.
        if (changed) syncAndSave(player);
        else ModNetwork.sync(player);
    }

    /**
     * F swap: offhand <-> pouch. Offhand item goes back into the pouch
     * (only if it fully fits); empty offhand pulls a usable pouch item
     * (bucket first, gold stays as reroll currency).
     */
    private static boolean swapOffhand(ServerPlayer player, BackpackData d) {
        ItemStack offhand = player.getOffhandItem();
        if (!offhand.isEmpty()) {
            String itemId = PieceItems.idOf(offhand);
            if (d.pouchCanFit(itemId, offhand.getCount(), offhand.getMaxStackSize())) {
                d.pouchAdd(itemId, offhand.getCount(), offhand.getMaxStackSize(),
                        remainingDurability(offhand));
                player.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
                return true;
            }
            return false;
        }
        int pick = -1, fallback = -1;
        for (int i = 0; i < d.pouch.length; i++) {
            PouchSlot s = d.pouch[i];
            if (s.empty() || s.itemId.equals("minecraft:gold_ingot")) continue;
            if (PieceItems.itemOf(s.itemId) instanceof BucketItem) { pick = i; break; }
            // Prefer usable non-block items; blocks belong in the building slot.
            if (pick < 0 && !PieceItems.isBlockItem(s.itemId)) pick = i;
            if (fallback < 0) fallback = i;
        }
        if (pick < 0) pick = fallback;
        if (pick < 0) return false;
        PouchSlot slot = d.pouch[pick];
        ItemStack out = PieceItems.stackOf(slot.itemId, slot.count);
        if (slot.durability >= 0 && out.isDamageableItem())
            out.setDamageValue(Math.max(0, out.getMaxDamage() - slot.durability));
        player.setItemSlot(EquipmentSlot.OFFHAND, out);
        slot.clear();
        return true;
    }

    private static boolean pieceToPouch(ServerPlayer player, BackpackData d, int pieceId) {
        Piece piece = d.byId(pieceId);
        // Puzzle pieces never return to the pouch (would dupe split singles).
        if (piece == null || piece.inGrid || piece.kind == PieceKind.PUZZLE) return false;
        String itemId = piece.itemId;
        if (itemId == null || itemId.isEmpty()) {
            itemId = PieceItems.idOf(PieceItems.iconStack(piece));
        }
        ItemStack stack = PieceItems.stackOf(itemId, 1);
        if (stack.isEmpty()) return false;
        int count = piece.kind == PieceKind.MATERIAL ? Math.max(1, piece.count) : 1;
        int remainder = d.pouchAdd(itemId, count, stack.getMaxStackSize(),
                piece.isTool() ? piece.durability : -1);
        if (remainder <= 0) {
            d.pieces.remove(piece);
            return true;
        } else if (piece.kind == PieceKind.MATERIAL && remainder < count) {
            piece.count = remainder;
            return true;
        }
        return false;
    }

    /**
     * Pouch slot click:
     *  - shift: move 1 into the 2x2 crafting grid (if menu open)
     *  - material: whole stack merges into one stacked material piece
     *  - convertible item (tool/food/gear/mirror/hourglass): tray piece
     *  - block item: move into the building slot (bucket never enters)
     *  - bucket / other usable item: into the offhand for manual use
     *  - armor: equip directly; gold ingots stay (reroll currency)
     */
    private static boolean pouchClick(ServerPlayer player, BackpackData d, int index, boolean shift) {
        if (index < 0 || index >= d.pouch.length) return false;
        PouchSlot slot = d.pouch[index];
        if (slot.empty()) return false;
        String itemId = slot.itemId;

        if (shift) {
            if (player.containerMenu instanceof BackpackMenu menu) {
                for (int i = 0; i < menu.craftSlots().getContainerSize(); i++) {
                    if (menu.craftSlots().getItem(i).isEmpty()) {
                        menu.craftSlots().setItem(i, PieceItems.stackOf(itemId, 1));
                        if (--slot.count <= 0) slot.clear();
                        menu.slotsChanged(menu.craftSlots());
                        return true;
                    }
                }
            }
            return false;
        }

        ItemStack stack = PieceItems.stackOf(itemId, 1);
        EquipmentSlot equip = player.getEquipmentSlotForItem(stack);
        if (equip.getType() == EquipmentSlot.Type.ARMOR && player.getItemBySlot(equip).isEmpty()) {
            player.setItemSlot(equip, stack);
            if (--slot.count <= 0) slot.clear();
            return true;
        }

        Piece piece = PieceItems.toPiece(itemId, d.nextPieceId);
        if (piece != null) {
            if (piece.kind == PieceKind.MATERIAL) {
                // One cell, stacked count (e.g. coal x46).
                d.addMaterialCount(piece.material, itemId, slot.count);
                slot.clear();
            } else {
                if (slot.durability >= 0 && piece.isTool())
                    piece.durability = Math.min(piece.maxDurability, slot.durability);
                d.nextPieceId++;
                d.pieces.add(piece);
                if (--slot.count <= 0) slot.clear();
            }
            return true;
        }

        if (PieceItems.isBlockItem(itemId)) {
            int before = slot.count;
            int remainder = d.buildingAdd(itemId, slot.count);
            slot.count = remainder;
            if (slot.count <= 0) slot.clear();
            return remainder < before;
        }

        // Bucket and other non-convertible usable items: manual offhand use.
        if (!itemId.equals("minecraft:gold_ingot") && player.getOffhandItem().isEmpty()) {
            ItemStack out = PieceItems.stackOf(itemId, slot.count);
            if (slot.durability >= 0 && out.isDamageableItem())
                out.setDamageValue(Math.max(0, out.getMaxDamage() - slot.durability));
            player.setItemSlot(EquipmentSlot.OFFHAND, out);
            slot.clear();
            return true;
        }
        return false;
    }

    private static boolean buildingClick(ServerPlayer player, BackpackData d) {
        if (d.buildingCount <= 0) return false;
        if (!PieceItems.isBlockItem(d.buildingItemId)) {
            d.buildingCount = 0; d.buildingItemId = "";
            return true;
        }
        ItemStack stack = PieceItems.stackOf(d.buildingItemId, d.buildingCount);
        int remainder = d.pouchAdd(d.buildingItemId, d.buildingCount,
                stack.isEmpty() ? 64 : stack.getMaxStackSize());
        boolean moved = remainder < d.buildingCount;
        d.buildingCount = remainder;
        if (d.buildingCount <= 0) { d.buildingCount = 0; d.buildingItemId = ""; }
        return moved;
    }
}
