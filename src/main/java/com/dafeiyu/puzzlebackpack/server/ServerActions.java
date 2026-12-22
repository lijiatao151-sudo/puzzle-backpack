package com.dafeiyu.puzzlebackpack.server;

import com.dafeiyu.puzzlebackpack.PuzzleBackpackMod;
import com.dafeiyu.puzzlebackpack.core.Core;
import com.dafeiyu.puzzlebackpack.core.Core.*;
import com.dafeiyu.puzzlebackpack.menu.BackpackMenu;
import com.dafeiyu.puzzlebackpack.network.ModNetwork;
import com.dafeiyu.puzzlebackpack.network.ModNetwork.ActionPacket;
import com.dafeiyu.puzzlebackpack.storage.DataNbt;
import com.dafeiyu.puzzlebackpack.storage.PlayerData;
import com.dafeiyu.puzzlebackpack.util.PieceItems;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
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

    /** Sync now, persist coalesced within 2s (0.12.1 perf: the NBT
     *  rewrite per swing/pickup was a main frame-spike source).
     *  Logout/death/stop flush immediately. */
    public static void syncAndSave(ServerPlayer player) {
        PlayerData.saveDelayed(player);
        ModNetwork.sync(player);
    }
    /** Immediate persist + sync for irreversible moments. */
    public static void syncAndSaveNow(ServerPlayer player) {
        PlayerData.save(player);
        ModNetwork.sync(player);
    }

    /** Max-health card: +2 per stack, hard cap 60 (three rows of hearts). */
    public static void applyVitality(ServerPlayer player) {
        BackpackData d = PlayerData.get(player);
        AttributeInstance attr = player.getAttribute(Attributes.MAX_HEALTH);
        if (attr == null) return;
        attr.removeModifier(VITALITY_UUID);
        // Cap total at three rows even if another mod changed the base.
        double base = attr.getBaseValue();
        double bonus = Math.max(0, Math.min(Core.MAX_HEALTH_CAP,
                base + d.vitality * 2.0) - base);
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
        if (stack.isEmpty()) return 0;
        String id = PieceItems.idOf(stack);
        if (id.isEmpty()) return stack.getCount(); // unroutable: stays
        BackpackData d = PlayerData.get(player);
        int remainder = d.pouchAdd(id, stack.getCount(),
                stack.getMaxStackSize(), remainingDurability(stack), PieceItems.tagOf(stack));
        // Overflow always drops at the feet, creative included: callers
        // clear the source slot, so suppressing the drop deletes items.
        if (remainder > 0) {
            ItemStack drop = stack.copy();
            drop.setCount(remainder);
            player.drop(drop, false);
        }
        return remainder;
    }

    /** Route without dropping overflow (pickup / world drops stay in world). */
    public static int routeStackNoDrop(ServerPlayer player, ItemStack stack) {
        if (stack.isEmpty()) return 0;
        String id = PieceItems.idOf(stack);
        if (id.isEmpty()) return stack.getCount(); // stays on ground
        BackpackData d = PlayerData.get(player);
        return d.pouchAdd(id, stack.getCount(),
                stack.getMaxStackSize(), remainingDurability(stack), PieceItems.tagOf(stack));
    }

    public static void openBackpack(ServerPlayer player) {
        // Other mods' fake players never enter the backpack system:
        // opening would create/persist a starter board in their NBT
        // and try to sync to a dummy connection (自迭代第9批).
        if (player instanceof net.minecraftforge.common.util.FakePlayer) return;
        if (!player.isAlive()) return;
        migrateTrayItems(player, PlayerData.get(player));
        // Never stomp another open container (chest/crafting/...): the
        // backpack only opens from no menu (or refreshes its own).
        if (player.containerMenu != player.inventoryMenu
                && !(player.containerMenu instanceof BackpackMenu)) return;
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
    /** Tick (player.tickCount) of the last rate-limit-dropped action:
     *  the client still needs a correction sync for the dropped action,
     *  but coalesced -- flushed from the player tick once drops stop,
     *  so a flood cannot force a full-NBT sync per packet. */
    private static final java.util.Map<UUID, Integer> PENDING_CORRECTION =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** Last refusal sync (creative/spectator/dead edits): throttled like
     *  REQUEST_SYNC so packet floods cannot force full-NBT syncs. */
    private static final java.util.Map<UUID, Long> LAST_REFUSAL_SYNC =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** Tick of the last immediate correction sync (unchanged/rejected
     *  action): repeats inside the window coalesce into
     *  PENDING_CORRECTION instead of a full-NBT sync per packet. The
     *  1-tick action rate limit alone allowed 20 full syncs/second
     *  from a client spamming rejected actions (menu closed, bad ids). */
    private static final java.util.Map<UUID, Integer> LAST_CORRECTION =
            new java.util.concurrent.ConcurrentHashMap<>();
    public static final int CORRECTION_WINDOW_TICKS = 5;

    /** Pure decision: send a correction now, or coalesce it. A
     *  regressed tickCount (respawn) always sends now. */
    public static boolean correctionDue(Integer lastTick, int nowTick) {
        return lastTick == null || nowTick < lastTick
                || nowTick - lastTick >= CORRECTION_WINDOW_TICKS;
    }

    private static void correctionSync(ServerPlayer player) {
        Integer last = LAST_CORRECTION.get(player.getUUID());
        if (correctionDue(last, player.tickCount)) {
            LAST_CORRECTION.put(player.getUUID(), player.tickCount);
            ModNetwork.sync(player);
        } else {
            PENDING_CORRECTION.put(player.getUUID(), player.tickCount);
        }
    }

    /**
     * True when {@code now} is inside the rate-limit window after
     * {@code last}. A regressed clock (dimension whose game time runs
     * behind the previous one) is never "inside the window": treating
     * a negative difference as limited would drop every action until
     * the new dimension's time catches up with the old stamp.
     */
    public static boolean rateLimited(Long last, long now, long window) {
        return last != null && now >= last && now - last < window;
    }

    /** Forget per-player rate-limit state on logout. */
    public static void onLogout(ServerPlayer player) {
        LAST_SYNC_REQUEST.remove(player.getUUID());
        LAST_ACTION.remove(player.getUUID());
        PENDING_CORRECTION.remove(player.getUUID());
        LAST_REFUSAL_SYNC.remove(player.getUUID());
        LAST_CORRECTION.remove(player.getUUID());
    }

    /** Send the coalesced correction sync for rate-limit-dropped actions. */
    public static void flushCorrectionSync(ServerPlayer player) {
        Integer droppedAt = PENDING_CORRECTION.get(player.getUUID());
        if (droppedAt == null) return;
        int age = player.tickCount - droppedAt;
        // age < 0: tickCount reset by respawn -- flush instead of waiting.
        if (age >= 0 && age < 5) return; // still flooding/recent
        PENDING_CORRECTION.remove(player.getUUID());
        LAST_CORRECTION.put(player.getUUID(), player.tickCount);
        ModNetwork.sync(player);
    }

    public static void handle(ServerPlayer player, ActionPacket p) {
        try {
            handleInner(player, p);
        } catch (Throwable t) {
            // A malformed/hostile packet must never kill the handler or
            // leave the client desynced: log it and push a correction.
            PuzzleBackpackMod.LOGGER.error(
                    "Puzzle backpack action {} from {} failed",
                    p == null ? null : p.action, player.getGameProfile().getName(), t);
            try { correctionSync(player); } catch (Throwable ignored) { }
        }
    }

    private static void handleInner(ServerPlayer player, ActionPacket p) {
        // Fake players have no real connection and must never create
        // backpack state (another mod calling handle() directly, or
        // a machine player with a forged sender) (自迭代第9批).
        if (player instanceof net.minecraftforge.common.util.FakePlayer) return;
        // Survival-only mod: creative/spectator clients cannot edit state
        // (sync requests still answered so HUD state stays consistent).
        if ((player.isCreative() || player.isSpectator() || !player.isAlive())
                && p.action != ModNetwork.Action.REQUEST_SYNC) {
            long nowR = player.level().getGameTime();
            Long lastR = LAST_REFUSAL_SYNC.get(player.getUUID());
            if (!rateLimited(lastR, nowR, 10)) {
                LAST_REFUSAL_SYNC.put(player.getUUID(), nowR);
                ModNetwork.sync(player);
            }
            return;
        }
        BackpackData d = PlayerData.get(player);
        d.rerollGoldCost = com.dafeiyu.puzzlebackpack.ModConfig.rerollGoldCost();
        d.pityThreshold = com.dafeiyu.puzzlebackpack.ModConfig.pityThreshold();
        // Rate-limit first, including rejected packets, so floods cannot
        // force full-NBT sync replies.
        if (p.action != ModNetwork.Action.REQUEST_SYNC) {
            long now0 = player.level().getGameTime();
            Long last0 = LAST_ACTION.get(player.getUUID());
            if (rateLimited(last0, now0, 1)) {
                // Dropped, but the client may have predicted it: mark a
                // correction sync (coalesced, flushed on the player tick).
                PENDING_CORRECTION.put(player.getUUID(), player.tickCount);
                return;
            }
            LAST_ACTION.put(player.getUUID(), now0);
        }
        // Grid/pouch/tray edits are only legitimate with the menu open;
        // a hacked client must not rearrange state from anywhere.
        boolean menuAction = switch (p.action) {
            case MOVE_PIECE, PIECE_TO_TRAY, PIECE_TO_POUCH, SPLIT_PUZZLE,
                 PLACE_PUZZLE, CYCLE_MODE, TOGGLE_TARGET, POUCH_CLICK, SWAP_PIECES,
                 BUILDING_CLICK, POUCH_TO_GRID, POUCH_DROP, SORT_POUCH,
                 COLLECT_ALL -> true;
            default -> false;
        };
        if (menuAction && (!(player.containerMenu instanceof BackpackMenu menu)
                || !menu.stillValid(player))) {
            correctionSync(player);
            return;
        }
        if (menuAction) migrateTrayItems(player, d);
        boolean changed = false;
        switch (p.action) {
            case OPEN_BACKPACK -> {
                if (player.containerMenu instanceof BackpackMenu) {
                    correctionSync(player);
                } else if (player.containerMenu != player.inventoryMenu) {
                    // Another container is open: refuse to stomp it.
                    correctionSync(player);
                } else {
                    openBackpack(player);
                }
                return;
            }
            case REQUEST_SYNC -> {
                // Rate-limit sync requests (screen init asks once).
                long now = player.level().getGameTime();
                Long last = LAST_SYNC_REQUEST.get(player.getUUID());
                // Screen init asks right after openBackpack already
                // synced: skip the duplicate full sync (seq-gap
                // resyncs arrive >10 ticks after the last sync in
                // practice and still go through).
                long sinceSync = now - ModNetwork.lastSyncTick(player);
                // sinceSync < 0: dimension gameTime went backwards;
                // that must not swallow resyncs forever.
                if (sinceSync >= 0 && sinceSync < 10) return;
                if (!rateLimited(last, now, 10)) {
                    LAST_SYNC_REQUEST.put(player.getUUID(), now);
                    ModNetwork.sync(player);
                }
                return;
            }
            case MOVE_PIECE -> changed = d.movePiece(p.a, p.b, p.c, p.d);
            case PIECE_TO_TRAY -> changed = pieceToPouch(player, d, p.a); // legacy: tray is puzzle-only
            case PIECE_TO_POUCH -> changed = pieceToPouch(player, d, p.a);
            case SPLIT_PUZZLE -> changed = d.splitPuzzle(p.a);
            case PLACE_PUZZLE -> changed = d.placePuzzlePiece(p.a, p.b, p.c, p.d);
            case CYCLE_MODE -> changed = d.cycleToolMode(p.a);
            case SWAP_PIECES -> changed = d.swapPieces(p.a, p.b, p.c);
            case SWAP_OFFHAND -> changed = swapOffhand(player, d);
            case TOGGLE_TARGET -> {
                // Only the five real target bits may be toggled.
                int valid = Core.TARGET_HOSTILE | Core.TARGET_NEUTRAL | Core.TARGET_ANIMAL
                        | Core.TARGET_PLAYER | Core.TARGET_PET;
                if (p.a == -1) { // select all (100条#36)
                    changed = d.autoTargetMask != valid;
                    d.autoTargetMask = valid;
                } else if (p.a == -2) { // select none
                    changed = d.autoTargetMask != 0;
                    d.autoTargetMask = 0;
                } else if (p.a != 0 && (p.a & ~valid) == 0
                        && Integer.bitCount(p.a) == 1) {
                    d.autoTargetMask ^= p.a;
                    changed = true;
                }
            }
            case CHOOSE_UPGRADE -> {
                UpgradeCard[] cards = UpgradeCard.values();
                if (p.a >= 0 && p.a < cards.length) {
                    float healthBefore = player.getMaxHealth();
                    changed = d.chooseUpgrade(cards[p.a]);
                    if (changed) // obtained toast (100条#47)
                        player.displayClientMessage(net.minecraft.network.chat
                                .Component.translatable(
                                        "message.puzzlebackpack.obtained",
                                        net.minecraft.network.chat.Component
                                                .translatable("card.puzzlebackpack."
                                                        + cards[p.a].name()
                                                                .toLowerCase())),
                                true);
                    if (changed && cards[p.a] == UpgradeCard.VITALITY) {
                        applyVitality(player);
                        float gained = player.getMaxHealth() - healthBefore;
                        if (gained > 0) player.heal(Math.min(2.0f, gained));
                    }
                }
            }
            case REROLL -> changed = d.reroll();
            case POUCH_CLICK -> changed = pouchClick(player, d, p.a, p.b != 0);
            case POUCH_TO_GRID -> changed = pouchToGrid(player, d, p.a, p.b, p.c, p.d);
            case POUCH_DROP -> changed = pouchDrop(player, d, p.a, p.b != 0);
            case SORT_POUCH -> changed = d.sortPouch(DataNbt::maxStackOf);
            case COLLECT_ALL -> {
                // Non-tool, non-puzzle grid pieces back to the pouch
                // (100条#26); tools and puzzle pieces stay put.
                for (Piece pc : new java.util.ArrayList<>(d.pieces))
                    if (pc.inGrid && !pc.isTool()
                            && pc.kind != PieceKind.PUZZLE)
                        changed |= pieceToPouch(player, d, pc.id);
            }
            case BUILDING_CLICK -> changed = buildingClick(player, d);
            case TOGGLE_BUILDING_MODE -> { d.buildingMode = !d.buildingMode; changed = true; }
        }
        if (changed && p.action == ModNetwork.Action.CHOOSE_UPGRADE)
            migrateTrayItems(player, d); // gear/mirror/hourglass -> pouch
        if (changed) {
            // Small feedback sounds (place / split / pick card / reroll).
            var sound = switch (p.action) {
                case PLACE_PUZZLE, MOVE_PIECE, POUCH_TO_GRID -> SoundEvents.STONE_PLACE;
                case SPLIT_PUZZLE -> SoundEvents.ITEM_BREAK;
                case CHOOSE_UPGRADE -> SoundEvents.EXPERIENCE_ORB_PICKUP;
                case REROLL -> SoundEvents.UI_BUTTON_CLICK.value();
                case CYCLE_MODE, TOGGLE_TARGET, TOGGLE_BUILDING_MODE ->
                        SoundEvents.UI_BUTTON_CLICK.value();
                default -> null;
            };
            if (sound != null)
                player.level().playSound(null, player.getX(), player.getY(),
                        player.getZ(), sound, SoundSource.PLAYERS, 0.6f, 1.0f);
        }
        // Always sync (client correction), only persist real changes.
        // Repeated rejections coalesce (correctionSync): a flood of
        // bad actions must not force a full-NBT sync per packet.
        if (changed) {
            // Irreversible actions (card chosen, gold spent, items
            // dropped into the world) persist immediately: with the
            // 2s debounce a crash could roll the backpack back while
            // the world side already saved (dupe/loss window).
            switch (p.action) {
                case CHOOSE_UPGRADE, REROLL, POUCH_DROP -> syncAndSaveNow(player);
                default -> syncAndSave(player);
            }
        }
        else correctionSync(player);
    }

    /**
     * Q / Shift+Q in the backpack screen: drop one (or the whole
     * stack) from a pouch slot at the player's feet as a real item
     * entity. Server validates the slot; pickup delay stops the
     * pouch from instantly re-absorbing it.
     */
    private static boolean pouchDrop(ServerPlayer player, BackpackData d,
                                     int index, boolean wholeStack) {
        if (index < 0 || index >= d.pouch.length) return false;
        PouchSlot slot = d.pouch[index];
        int n = Core.BackpackData.pouchDropCount(slot.count, wholeStack);
        if (slot.empty() || n <= 0) return false;
        ItemStack stack = PieceItems.stackOf(slot.itemId, n, slot.tag);
        if (stack.isEmpty()) return false;
        if (stack.isDamageableItem() && slot.durability >= 0)
            stack.setDamageValue(Core.displayDamage(
                    stack.getMaxDamage(), slot.durability));
        slot.count -= n;
        if (slot.count <= 0) slot.clear();
        var entity = player.drop(stack, false);
        if (entity != null) entity.setPickUpDelay(40);
        return true;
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
            int remainder = d.pouchAdd(itemId, offhand.getCount(),
                    offhand.getMaxStackSize(), remainingDurability(offhand),
                    PieceItems.tagOf(offhand));
            if (remainder <= 0) {
                player.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
                return true;
            }
            if (remainder == offhand.getCount()) return false; // nothing fit
            offhand.setCount(remainder); // only what fit left the hand
            return true;
        }
        int pick = -1;
        for (int i = 0; i < d.pouch.length; i++) {
            PouchSlot s = d.pouch[i];
            if (s.empty() || s.itemId.equals("minecraft:gold_ingot")) continue;
            // Corrupt ids are skipped, never block the whole swap.
            if (PieceItems.stackOf(s.itemId, 1, s.tag).isEmpty()) continue;
            if (PieceItems.itemOf(s.itemId) instanceof BucketItem) { pick = i; break; }
            // Usable non-block items only; blocks belong in the
            // building slot and are never pulled into the offhand.
            if (pick < 0 && !PieceItems.isBlockItem(s.itemId)) pick = i;
        }
        if (pick < 0) return false;
        PouchSlot slot = d.pouch[pick];
        ItemStack out = PieceItems.stackOf(slot.itemId, slot.count, slot.tag);
        if (out.isEmpty()) return false; // invalid id: keep the slot, lose nothing
        if (slot.durability >= 0 && out.isDamageableItem())
            out.setDamageValue(Math.max(0, out.getMaxDamage() - slot.durability));
        player.setItemSlot(EquipmentSlot.OFFHAND, out);
        slot.clear();
        return true;
    }

    private static boolean pieceToPouch(ServerPlayer player, BackpackData d, int pieceId) {
        Piece piece = d.byId(pieceId);
        // Puzzle pieces never return to the pouch (would dupe split
        // singles) -- except on a full 54/54 board, where leftovers
        // would otherwise strand in the tray forever.
        if (piece == null) return false; // grid pieces drag back too
        if (piece.kind == PieceKind.PUZZLE
                && (d.unlockedCount() < Core.GRID_CELLS
                        // The item re-enters the tray as a DOMINO, so
                        // recycling any other shape would dupe cells
                        // (SINGLE -> 2) or lose them (T4 -> 2).
                        || piece.effectivePuzzleShape() != PuzzleShape.DOMINO))
            return false;
        String itemId = piece.itemId;
        // No source item recorded (or it no longer exists): refuse.
        // Falling back to the kind's icon would conjure an item from
        // nothing (e.g. a split puzzle half becoming a puzzle piece item).
        if (itemId == null || itemId.isEmpty()) return false;
        ItemStack stack = PieceItems.stackOf(itemId, 1);
        if (stack.isEmpty()) return false;
        int count = piece.kind == PieceKind.MATERIAL ? Math.max(1, piece.count) : 1;
        // Snapshot pouch counts so the tool mode is written to the slot
        // the item actually landed in, not the first same-looking slot.
        int[] before = new int[d.pouch.length];
        for (int i = 0; i < d.pouch.length; i++)
            before[i] = d.pouch[i].empty() ? 0 : d.pouch[i].count;
        int remainder = d.pouchAdd(itemId, count, stack.getMaxStackSize(),
                piece.isTool() ? piece.durability : -1, piece.tag);
        if (remainder <= 0 && piece.isTool()) {
            for (int i = 0; i < d.pouch.length; i++) {
                PouchSlot s = d.pouch[i];
                if (!s.empty() && s.itemId.equals(itemId) && s.count > before[i]) {
                    s.mode = piece.mode.name();
                    break;
                }
            }
        }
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
     * Drag a pouch item straight into the grid (0.8.0): wooden sword
     * etc. never pass through the tray. Server validates shape,
     * unlocked cells and collision before consuming the pouch slot.
     * Materials land as one stacked cell (or merge onto a same-material
     * grid piece); everything else consumes exactly one item.
     */
    private static boolean pouchToGrid(ServerPlayer player, BackpackData d,
                                       int index, int x, int y, int rotation) {
        if (index < 0 || index >= d.pouch.length) return false;
        PouchSlot slot = d.pouch[index];
        if (slot.empty()) return false;
        Piece piece = PieceItems.toPiece(slot.itemId, -1);
        if (piece == null || piece.kind == PieceKind.PUZZLE) return false;
        piece.tag = slot.tag == null ? "" : slot.tag;
        if (piece.kind == PieceKind.MATERIAL) {
            // Drop onto a same-material grid piece merges the stack.
            for (Piece gp : d.gridPieces()) {
                if (gp.kind == PieceKind.MATERIAL && gp.material == piece.material
                        && gp.x == x && gp.y == y
                        && piece.tag.equals(gp.tag == null ? "" : gp.tag)) {
                    int put = (int) Math.min(slot.count,
                            Math.max(0L, 999999L - gp.count));
                    if (put <= 0) return false; // at cap: keep the slot
                    gp.count += put;
                    slot.count -= put; // remainder stays, never lost
                    if (slot.count <= 0) slot.clear();
                    return true;
                }
            }
            piece.count = Math.max(1, Math.min(999999, slot.count));
        }
        if (!d.canPlace(piece, x, y, rotation)) return false;
        try {
            if (slot.mode != null && !slot.mode.isEmpty())
                piece.mode = ToolMode.valueOf(slot.mode);
        } catch (Exception ignored) { }
        if (slot.durability >= 0 && piece.isTool())
            piece.durability = Math.min(piece.maxDurability, slot.durability);
        piece.id = d.allocPieceId();
        piece.inGrid = true; piece.x = x; piece.y = y; piece.rotation = rotation & 3;
        d.pieces.add(piece);
        if (piece.kind == PieceKind.MATERIAL) slot.clear();
        else if (--slot.count <= 0) slot.clear();
        return true;
    }

    /**
     * Tray is puzzle-only: legacy non-puzzle tray pieces (old saves,
     * card overflow) move into the pouch; overflow drops at the feet
     * instead of stranding invisibly.
     */
    public static void migrateTrayItems(ServerPlayer player, BackpackData d) {
        for (Piece piece : d.strandedPieces()) {
            if (pieceToPouch(player, d, piece.id)) continue;
            Piece left = d.byId(piece.id);
            if (left == null) continue;
            int count = left.kind == PieceKind.MATERIAL ? Math.max(1, left.count) : 1;
            ItemStack stack = PieceItems.stackOf(left.itemId, count, left.tag);
            // No source item / unknown id: keep the piece rather than
            // silently deleting it (invisible stranded, retried later).
            if (stack.isEmpty()) continue;
            // A stranded material stack can hold up to 999999: dropping
            // it as one oversized stack (pouch full) risks vanilla
            // clamping/splitting it on entity save, and chunking it
            // would spawn thousands of drop entities. Keep the piece
            // stranded until pouch space frees up instead.
            if (count > stack.getMaxStackSize()) continue;
            if (left.isTool() && stack.isDamageableItem())
                stack.setDamageValue(Math.max(0, stack.getMaxDamage() - left.durability));
            routeStack(player, stack); // pouch first, overflow at feet
            d.pieces.remove(left);
        }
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
                        ItemStack craftStack = PieceItems.stackOf(itemId, 1, slot.tag);
                        if (craftStack.isEmpty()) return false;
                        if (slot.durability >= 0 && craftStack.isDamageableItem())
                            craftStack.setDamageValue(Math.max(0,
                                    craftStack.getMaxDamage() - slot.durability));
                        menu.craftSlots().setItem(i, craftStack);
                        if (--slot.count <= 0) slot.clear();
                        menu.slotsChanged(menu.craftSlots());
                        return true;
                    }
                }
            }
            return false;
        }

        ItemStack stack = PieceItems.stackOf(itemId, 1, slot.tag);
        if (stack.isEmpty()) return false; // invalid id: keep slot contents
        if (slot.durability >= 0 && stack.isDamageableItem())
            stack.setDamageValue(Math.max(0, stack.getMaxDamage() - slot.durability));
        // Building mode ON: any block item goes to the building slot,
        // including convertible ones (edible plantables -- carrot /
        // potato / sweet berries / glow berries -- and redstone
        // dust) that conversion used to claim unconditionally, so
        // they could never be planted/placed at all. Mode OFF keeps
        // the old routing (drag to grid as food/material, click to
        // equip a pumpkin/head) (自迭代第9批).
        if (Core.buildingClickPreferred(d.buildingMode,
                PieceItems.isBlockItem(itemId)))
            return pouchToBuilding(d, slot, itemId, stack);
        EquipmentSlot equip = player.getEquipmentSlotForItem(stack);
        if (equip.getType() == EquipmentSlot.Type.ARMOR && player.getItemBySlot(equip).isEmpty()) {
            player.setItemSlot(equip, stack);
            if (--slot.count <= 0) slot.clear();
            return true;
        }

        Piece piece = PieceItems.toPiece(itemId, d.nextPieceId);
        if (piece != null) {
            if (piece.kind == PieceKind.PUZZLE) {
                // The one thing the tray holds.
                piece.id = d.allocPieceId();
                piece.tag = slot.tag == null ? "" : slot.tag;
                d.pieces.add(piece);
                if (--slot.count <= 0) slot.clear();
                return true;
            }
            if (piece.kind == PieceKind.MATERIAL) {
                // Click merges into an existing grid material piece;
                // otherwise drag it into the grid (POUCH_TO_GRID).
                // Only what fits under the cap leaves the slot.
                int merged = d.mergeMaterialCount(piece.material, itemId,
                        slot.count, slot.tag == null ? "" : slot.tag);
                if (merged <= 0) return false;
                slot.count -= merged;
                if (slot.count <= 0) slot.clear();
                return true;
            }
            // Tools/food/gear/mirror/hourglass: drag pouch -> grid.
            return false;
        }

        if (PieceItems.isBlockItem(itemId))
            return pouchToBuilding(d, slot, itemId, stack);

        // Bucket and other non-convertible usable items: manual offhand use.
        if (!itemId.equals("minecraft:gold_ingot") && player.getOffhandItem().isEmpty()) {
            ItemStack out = PieceItems.stackOf(itemId, slot.count, slot.tag);
            if (slot.durability >= 0 && out.isDamageableItem())
                out.setDamageValue(Math.max(0, out.getMaxDamage() - slot.durability));
            player.setItemSlot(EquipmentSlot.OFFHAND, out);
            slot.clear();
            return true;
        }
        return false;
    }

    /** Move a pouch block stack into the building slot (shared by the
     *  plain block route and the building-mode-preferred route). */
    private static boolean pouchToBuilding(BackpackData d, PouchSlot slot,
                                           String itemId, ItemStack stack) {
        // Corrupt building state must not NPE the click handler.
        if (d.buildingCount > 0 && d.buildingItemId == null) {
            d.buildingCount = 0; d.buildingItemId = ""; d.buildingTag = "";
        }
        int before = slot.count;
        // Clamp to the item's own stack size (signs/banners stack to
        // 16): the building slot must never hold more than one stack.
        int maxStack = Math.max(1, stack.getMaxStackSize());
        boolean sameBuilding = d.buildingCount > 0
                && d.buildingItemId != null && d.buildingItemId.equals(itemId)
                && (slot.tag == null ? "" : slot.tag)
                        .equals(d.buildingTag == null ? "" : d.buildingTag);
        int room = d.buildingCount <= 0 ? maxStack
                : sameBuilding ? Math.max(0, maxStack - d.buildingCount) : 0;
        int offer = Math.min(before, room);
        int remainder = offer <= 0 ? before
                : before - (offer - d.buildingAdd(itemId, offer, slot.tag, maxStack));
        slot.count = remainder;
        if (slot.count <= 0) slot.clear();
        return remainder < before;
    }

    private static boolean buildingClick(ServerPlayer player, BackpackData d) {
        if (d.buildingCount <= 0) return false;
        if (!PieceItems.isBlockItem(d.buildingItemId)) {
            // Corrupt/non-block data: hand it back, never silently delete.
            ItemStack back = PieceItems.stackOf(d.buildingItemId, d.buildingCount, d.buildingTag);
            if (!back.isEmpty()) routeStack(player, back);
            d.buildingCount = 0; d.buildingItemId = ""; d.buildingTag = "";
            return true;
        }
        ItemStack stack = PieceItems.stackOf(d.buildingItemId, d.buildingCount, d.buildingTag);
        int remainder = d.pouchAdd(d.buildingItemId, d.buildingCount,
                stack.isEmpty() ? 64 : stack.getMaxStackSize(), -1, d.buildingTag);
        boolean moved = remainder < d.buildingCount;
        d.buildingCount = remainder;
        if (d.buildingCount <= 0) { d.buildingCount = 0; d.buildingItemId = ""; d.buildingTag = ""; }
        return moved;
    }
}
