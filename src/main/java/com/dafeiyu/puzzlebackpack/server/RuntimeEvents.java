package com.dafeiyu.puzzlebackpack.server;

import com.dafeiyu.puzzlebackpack.core.Core;
import com.dafeiyu.puzzlebackpack.core.Core.*;
import com.dafeiyu.puzzlebackpack.network.ModNetwork;
import com.dafeiyu.puzzlebackpack.storage.PlayerData;
import com.dafeiyu.puzzlebackpack.util.PieceItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.entity.player.PlayerXpEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.*;

/**
 * Server runtime: auto sword (AUTO mode only, manual sword on player
 * attack), strict sword/axe/pickaxe/shovel division, auto-eat from the
 * grid only (any edible), drops into the pouch, XP-orb levelling,
 * building-slot placement, offhand bucket manual use, death persistence.
 * Auto-attack hits cap the target's invulnerable time at 10 ticks (~0.5s).
 *
 * Attack/mining timing (0.9.0): nothing settles instantly any more.
 * A sword swing STARTS with the strike packet + tool cooldown and
 * registers a pending hit; damage/durability/kill rewards settle
 * Core.ATTACK_HIT_TICK ticks later, when the client animation's
 * blade reaches the target (full swing Core.ATTACK_ANIM_TICKS).
 * Mining likewise runs for Core.miningTotalTicks ticks (floored, so
 * even soft blocks show a dig) with the tool knocking at the block
 * for the whole duration. The server stays authoritative: pending
 * hits and mining re-validate tool/mode/target/distance at settle
 * time, and a target that died or ran off mid-swing is a clean whiff
 * (cooldown spent, no durability).
 */
public class RuntimeEvents {
    private final Random rng = new Random();
    private static final class LastBreak {
        final UUID player; final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension;
        final BlockPos pos; final PieceKind kind;
        final long tick; final BlockState state;
        boolean bonusDone;
        boolean toolUsed;
        LastBreak(UUID player, net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension,
                  BlockPos pos, PieceKind kind, long tick, BlockState state) {
            this.player = player; this.dimension = dimension; this.pos = pos; this.kind = kind;
            this.tick = tick; this.state = state;
        }
    }
    /** Recent breaks as a list: the same coordinates in another dimension,
     *  another player in the same spot, or fast multi-block mining must
     *  never overwrite each other's drop routing / bonus binding. Entries
     *  carry player + dimension + pos + tool kind and are pruned by age. */
    private final List<LastBreak> lastBreak = new ArrayList<>();
    /** Next game tick a target may be sword-hit again by the same attacker
     *  (~0.5s window), keyed per attacker so players don't share cooldowns
     *  and one player's entries can be dropped on respawn/dimension change. */
    private record SwordKey(UUID attacker, int targetId) {}
    private final Map<SwordKey, Long> nextSwordHitTick = new HashMap<>();
    /** A sword swing in flight: started (packet sent, cooldown spent)
     *  at hitTick - Core.ATTACK_HIT_TICK, settles at hitTick in the
     *  player tick after re-validation. One per sword at a time (the
     *  cooldown mostly guarantees it; beginStrike also checks), and
     *  one per player+target so several swords cannot all land on the
     *  same tick and bypass the 10-tick invulnerable window. Cleared
     *  on logout / death / clone / dimension change. */
    private record PendingHit(UUID player, int pieceId, int targetId,
                              long hitTick, boolean manual) {}
    private final List<PendingHit> pendingHits = new ArrayList<>();
    /** Manual break: the grid tool temporarily held so vanilla's
     *  hasCorrectToolForDrops / Fortune / Silk Touch / XP-after-break
     *  see it (empty hand = no drops at all from stone/ores). Restored
     *  on the next player tick, before the inventory sweep can eat it. */
    private record HeldSwap(ItemStack toolStack, ItemStack original) {}
    private final Map<UUID, HeldSwap> pendingHeldRestore = new HashMap<>();
    /** True while finishMining's destroyBlock runs (held already swapped
     *  synchronously there; onBlockBreak must not swap again). */
    private boolean autoBreakInProgress = false;
    private final Set<UUID> pendingSave = new HashSet<>();
    private final Set<UUID> pendingSync = new HashSet<>();

    /** Other mods' fake players never enter the backpack system. */
    private static boolean fake(ServerPlayer sp) {
        return sp instanceof net.minecraftforge.common.util.FakePlayer;
    }

    // ---------- lifecycle ----------
    @SubscribeEvent
    public void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer sp && !fake(sp)) {
            PlayerData.get(sp);
            ServerActions.applyVitality(sp);
            ServerActions.syncAndSave(sp);
        }
    }

    /** Flush all cached backpacks on server stop (100条#15): the
     *  last seconds of state must not depend on a clean logout. */
    @SubscribeEvent
    public void onServerStopping(
            net.minecraftforge.event.server.ServerStoppingEvent e) {
        PlayerData.flushAll(e.getServer().getPlayerList().getPlayers());
    }

    @SubscribeEvent
    public void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer sp) {
            restoreHeld(sp);
            cancelMining(sp);
            pendingMine.remove(sp.getUUID());
            pendingSave.remove(sp.getUUID());
            pendingSync.remove(sp.getUUID());
            ModNetwork.clearOrbit(sp);
            PlayerData.onLogout(sp);
            ServerActions.onLogout(sp);
            clearPlayerTransient(sp);
            miningCursor.keySet().removeIf(k -> k.startsWith(sp.getUUID() + ":"));
        }
    }

    /** A watcher who just came into range needs the orbit list once.
     *  Fake players never enter the system: sendOrbitTo would create
     *  and persist a starter board inside the fake player's NBT. */
    @SubscribeEvent
    public void onStartTracking(PlayerEvent.StartTracking e) {
        if (e.getEntity() instanceof ServerPlayer watcher && !fake(watcher)
                && e.getTarget() instanceof ServerPlayer target && !fake(target)) {
            ModNetwork.sendOrbitTo(watcher, target);
            // A watcher who arrives mid-dig must see the tool knocking
            // at the block, not orbiting: resend the sustained mining
            // strike with the remaining duration (the finish/cancel
            // packet reaches tracking players, so it still ends
            // cleanly). Attack swings are 16 ticks and not resent.
            Mining m = activeMining.get(target.getUUID());
            if (m != null) {
                Piece tool = PlayerData.get(target).byId(m.pieceId);
                if (tool != null) {
                    String itemId = tool.itemId;
                    if (itemId == null || itemId.isEmpty())
                        itemId = PieceItems.idOf(PieceItems.iconStack(tool));
                    int remainingMs = Math.max(300, (m.totalTicks - m.elapsed) * 50);
                    ModNetwork.strikeMiningTo(watcher, target, m.pieceId, m.pos,
                            remainingMs, itemId, tool.tag);
                }
            }
        }
    }

    /** A watcher who lost sight of a player drops its orbit list, so
     *  stale tools never linger on the client until logout. */
    @SubscribeEvent
    public void onStopTracking(PlayerEvent.StopTracking e) {
        if (e.getEntity() instanceof ServerPlayer watcher && !fake(watcher)
                && e.getTarget() instanceof ServerPlayer target && !fake(target)
                && !watcher.getUUID().equals(target.getUUID())) {
            ModNetwork.clearOrbitFor(watcher, target.getUUID());
        }
    }

    /** Gamemode flips change what renders (creative/spectator hide the
     *  HUD and orbit) and the orbit signature would otherwise suppress
     *  the rebroadcast when the player returns to survival. */
    @SubscribeEvent
    public void onChangeGameMode(PlayerEvent.PlayerChangeGameModeEvent e) {
        if (e.getEntity() instanceof ServerPlayer sp && !fake(sp)) {
            restoreHeld(sp);
            ModNetwork.forgetOrbitSignature(sp);
            ServerActions.applyVitality(sp);
            ServerActions.syncAndSave(sp);
        }
    }

    @SubscribeEvent
    public void onClone(PlayerEvent.Clone e) {
        if (e.getOriginal() instanceof ServerPlayer orig && !fake(orig)
                && e.getEntity() instanceof ServerPlayer clone) {
            // Same UUID, new body: mining/drop-routing/sword transients
            // keyed to the old body must not carry over.
            restoreHeld(orig);
            cancelMining(orig);
            clearPlayerTransient(clone);
            PlayerData.onClone(orig, clone);
        }
    }

    @SubscribeEvent
    public void onRespawn(PlayerEvent.PlayerRespawnEvent e) {
        if (e.getEntity() instanceof ServerPlayer sp && !fake(sp)) {
            restoreHeld(sp);
            cancelMining(sp);
            clearPlayerTransient(sp);
            ModNetwork.forgetOrbitSignature(sp);
            ServerActions.applyVitality(sp);
            // Vanilla respawn sets health to the clone's max BEFORE this
            // event, but attribute modifiers are not copied to the clone,
            // so that max was the bare 20: with vitality stacks the
            // player respawned at 20/40. Death respawn is full health;
            // the End-credits return keeps whatever health it had
            // (自迭代第5批).
            if (!e.isEndConquered()) sp.setHealth(sp.getMaxHealth());
            ServerActions.syncAndSave(sp);
        }
    }

    @SubscribeEvent
    public void onDimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer sp && !fake(sp)) {
            restoreHeld(sp);
            cancelMining(sp); // crack stage / target was in the old dimension
            clearPlayerTransient(sp);
            ModNetwork.forgetOrbitSignature(sp);
            ServerActions.syncAndSave(sp);
        }
    }

    /** Put back whatever a manual break displaced from the main hand.
     *  If the temporary tool stack is no longer held (moved/broken in
     *  the sub-tick window), the original goes to the pouch instead of
     *  being overwritten or deleted. */
    private void restoreHeld(ServerPlayer sp) {
        HeldSwap swap = pendingHeldRestore.remove(sp.getUUID());
        if (swap == null) return;
        if (sp.getMainHandItem() == swap.toolStack()) {
            sp.setItemInHand(InteractionHand.MAIN_HAND, swap.original());
        } else if (!swap.original().isEmpty()) {
            ServerActions.routeStack(sp, swap.original().copy());
        }
    }

    /** Vanilla destroy-speed modifiers for the grid tool (see Core). */
    private float miningMultiplier(ServerPlayer sp) {
        var haste = sp.getEffect(MobEffects.DIG_SPEED);
        var fatigue = sp.getEffect(MobEffects.DIG_SLOWDOWN);
        return Core.miningSpeedMultiplier(
                haste == null ? -1 : haste.getAmplifier(),
                fatigue == null ? -1 : fatigue.getAmplifier(),
                sp.isInWater() && !EnchantmentHelper.hasAquaAffinity(sp),
                !sp.onGround());
    }

    /** Drop every per-player transient keyed to the old body/dimension:
     *  queued mining clicks, recent-break drop routing, sword
     *  cooldowns and in-flight pending hits (logout / clone / respawn /
     *  dimension change all funnel through here). */
    private void clearPlayerTransient(ServerPlayer sp) {
        takenStarts.clear(sp.getUUID());
        pendingMine.remove(sp.getUUID());
        lastBreak.removeIf(lb -> lb.player.equals(sp.getUUID()));
        nextSwordHitTick.keySet().removeIf(k -> k.attacker().equals(sp.getUUID()));
        clearPendingHits(sp);
        // Notice throttles and the mining round-robin cursor are keyed
        // by UUID + dimension game time: left behind they leaked one
        // entry per player forever and a stale stamp from an older
        // dimension suppressed notices after respawn/dimension change
        // (自迭代第5批).
        lastPouchFullNotice.remove(sp.getUUID());
        lastDigNotice.remove(sp.getUUID());
        miningCursor.keySet().removeIf(k -> k.startsWith(sp.getUUID() + ":"));
    }

    private void clearPendingHits(ServerPlayer sp) {
        pendingHits.removeIf(h -> h.player().equals(sp.getUUID()));
    }

    // ---------- XP orbs only ----------
    @SubscribeEvent
    public void onXpPickup(PlayerXpEvent.PickupXp e) {
        if (e.getEntity() instanceof ServerPlayer sp && !fake(sp)
                && !sp.isCreative() && !sp.isSpectator()) {
            BackpackData d = PlayerData.get(sp);
            int orbValue = e.getOrb().value;
            int gained = d.addExperienceFromOrb(orbValue);
            // XP bar must move immediately; persist only on level-up
            // (logout/clone saves cover the rest).
            if (gained > 0) {
                sp.level().playSound(null, sp.getX(), sp.getY(), sp.getZ(),
                        SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.7f, 1.0f);
                ServerActions.syncAndSave(sp);
            }
            else if (orbValue > 0) { pendingSync.add(sp.getUUID()); pendingSave.add(sp.getUUID()); }
        }
    }

    // ---------- drops into the pouch ----------
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onPickup(EntityItemPickupEvent e) {
        if (e.isCanceled()) return;
        if (!(e.getEntity() instanceof ServerPlayer sp) || fake(sp) || sp.isCreative()
                || sp.isSpectator() || !sp.isAlive()) return;
        ItemEntity entity = e.getItem();
        ItemStack stack = entity.getItem();
        // Unroutable (unregistered) items can never enter the pouch:
        // cancelling here soft-locked them on the ground forever with
        // a misleading "pouch full" notice. Vanilla pickup + the sweep
        // leaving them put lets the player at least carry/drop them
        // (自迭代第5批).
        if (PieceItems.idOf(stack).isEmpty()) return;
        int before = stack.getCount();
        int remainder = ServerActions.routeStackNoDrop(sp, stack);
        e.setCanceled(true); // never into the vanilla inventory
        if (remainder <= 0) {
            entity.discard();
        } else {
            stack.setCount(remainder);
            entity.setItem(stack);
            // No pickup delay: it is global to the entity, so a
            // full-pouch player standing on a drop starved every
            // other player for 20 ticks at a time, and freeing a
            // pouch slot still waited out the delay. Vanilla sets
            // no delay when the inventory is full either; the retry
            // next tick is an 8-slot scan and the notice is throttled
            // separately (自迭代第5批).
        }
        // Coalesce like block drops: walking over a pile of item
        // entities fired one full-NBT sync+save per entity in the
        // same tick. The player tick flushes once (自迭代第9批).
        if (remainder < before) {
            pendingSync.add(sp.getUUID());
            pendingSave.add(sp.getUUID());
        }
        else if (remainder > 0) pouchFullNotice(sp);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onLivingDrops(LivingDropsEvent e) {
        if (e.isCanceled()) return;
        Entity killer = e.getSource().getEntity();
        if (!(killer instanceof ServerPlayer sp) || fake(sp) || sp.isCreative() || sp.isSpectator()) return;
        // A player victim's death drops stay on the ground (suicide
        // included): routing them teleported PvP loot into the
        // killer's pouch. A killer dead in the same tick loots
        // nothing either (自迭代第5批).
        if (!Core.routeLivingDrops(e.getEntity() instanceof Player, sp.isAlive())) return;
        Iterator<ItemEntity> it = e.getDrops().iterator();
        boolean changed = false;
        while (it.hasNext()) {
            ItemEntity drop = it.next();
            int before = drop.getItem().getCount();
            int remainder = ServerActions.routeStackNoDrop(sp, drop.getItem());
            if (remainder < before) changed = true;
            if (remainder <= 0) it.remove();
            else drop.getItem().setCount(remainder);
        }
        if (changed) ServerActions.syncAndSave(sp);
    }

    // Forge 1.20.1 has no BlockDropsEvent: route block drops to the pouch
    // when the drop entity spawns near a just-broken block (see onJoin).
    /** @return true when the whole drop entered the pouch: the caller
     *  must cancel EntityJoinLevelEvent so the entity never joins.
     *  discard() here left a ghost: the join event fires before the
     *  entity is added, discard only set the removal flag with a null
     *  level callback, then the entity joined anyway, synced to
     *  clients, but pickup scans skip removed entities -- visible
     *  for minutes, never pickable (user-reported ghost drop). */
    private boolean routeBlockDrop(ServerPlayer sp, LastBreak lb, ItemEntity drop) {
        BackpackData d = PlayerData.get(sp);
        ItemStack mainDrop = drop.getItem().copy();
        int beforeCount = drop.getItem().getCount();
        int remainder = ServerActions.routeStackNoDrop(sp, drop.getItem());
        boolean routed = remainder < beforeCount;
        boolean bonusPaid = false;
        if (remainder > 0) drop.getItem().setCount(remainder);
        // New cards: MINER +1 ore drop, HARVEST +1 log drop (supplement).
        // The bonus is bound to this player's own break: same dimension,
        // the drop spawned inside the exact broken block, and the tool
        // kind that broke it -- a neighbour's nearby drop never pays out.
        boolean ownBlockDrop = lb.player.equals(sp.getUUID())
                && lb.dimension.equals(sp.level().dimension())
                && drop.blockPosition().equals(lb.pos);
        if (ownBlockDrop && !lb.bonusDone && lb.toolUsed && !mainDrop.isEmpty()) {
            lb.bonusDone = true;
            int bonus = 0;
            if (lb.kind == PieceKind.PICKAXE && isOre(lb.state)) bonus = d.minerBonus;
            if (lb.kind == PieceKind.AXE && lb.state.is(BlockTags.LOGS)) bonus = d.harvestBonus;
            if (bonus > 0) {
                bonusPaid = true;
                int left = bonus;
                while (left > 0) {
                    ItemStack extra = mainDrop.copy();
                    int put = Math.min(64, left);
                    extra.setCount(put);
                    ServerActions.routeStack(sp, extra);
                    left -= put;
                }
            }
        }
        // Several drop entities can spawn for one block; merge sync and
        // save into the player tick instead of per drop entity. Only
        // when something actually entered the pouch (or a bonus paid).
        if (routed || bonusPaid) {
            pendingSync.add(sp.getUUID());
            pendingSave.add(sp.getUUID());
        }
        if (remainder > 0 && !routed) pouchFullNotice(sp);
        return remainder <= 0;
    }

    private final Map<UUID, Long> lastPouchFullNotice = new HashMap<>();
    /** Action-bar hint when a drop cannot enter a full pouch, so a
     *  real ground drop is not mistaken for a ghost (throttled 2s). */
    private void pouchFullNotice(ServerPlayer sp) {
        long now = sp.level().getGameTime();
        if (!Core.noticeDue(lastPouchFullNotice.get(sp.getUUID()), now, 40)) return;
        lastPouchFullNotice.put(sp.getUUID(), now);
        sp.displayClientMessage(net.minecraft.network.chat.Component
                .translatable("message.puzzlebackpack.pouch_full"), true);
    }

    private boolean isOre(BlockState state) {
        if (state.is(net.minecraftforge.common.Tags.Blocks.ORES)) return true;
        var key = ForgeRegistries.BLOCKS.getKey(state.getBlock());
        if (key == null) return false;
        String path = key.getPath();
        return path.endsWith("_ore") || path.equals("ancient_debris");
    }

    // ---------- strict tool division ----------
    /** Multi-tag blocks: use whichever division tool is actually ready. */
    // Hoe blocks join the axe division (hoe items are axe pieces):
    // wart/hay/sponge/sculk/moss etc. were a bare-hand bypass.
    private static final PieceKind[] DIVISION_KINDS =
            {PieceKind.AXE, PieceKind.PICKAXE, PieceKind.SHOVEL, PieceKind.AXE};
    @SuppressWarnings("unchecked")
    private static final net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block>[]
            DIVISION_TAGS = new net.minecraft.tags.TagKey[]{
                    BlockTags.MINEABLE_WITH_AXE, BlockTags.MINEABLE_WITH_PICKAXE,
                    BlockTags.MINEABLE_WITH_SHOVEL, BlockTags.MINEABLE_WITH_HOE};

    private PieceKind requiredKind(BlockState state, BackpackData d) {
        // Strict division for blocks vanilla leaves tagless (video
        // 02:30 division; supplement mapping): leaves/bamboo are axe
        // work, cobweb is sword work -- no more bare-hand bypass.
        if (state.is(BlockTags.LEAVES)
                || state.is(net.minecraft.world.level.block.Blocks.BAMBOO)
                || state.is(net.minecraft.world.level.block.Blocks.BAMBOO_SAPLING))
            return PieceKind.AXE;
        if (state.is(net.minecraft.world.level.block.Blocks.COBWEB))
            return PieceKind.SWORD;
        PieceKind first = null;
        for (int i = 0; i < DIVISION_KINDS.length; i++) {
            if (!state.is(DIVISION_TAGS[i])) continue;
            if (first == null) first = DIVISION_KINDS[i];
            if (readyAutoToolKind(d, DIVISION_KINDS[i])
                    || readyTool(d, DIVISION_KINDS[i], 0) != null)
                return DIVISION_KINDS[i];
        }
        return first;
    }
    // Direct piece scans: gridPieces() allocates a list per call and
    // these run on every break-speed / harvest check while mining.
    private boolean readyAutoToolKind(BackpackData d, PieceKind kind) {
        for (Piece p : d.pieces)
            if (p.inGrid && p.kind == kind && p.mode == ToolMode.AUTO && !p.broken()
                    && p.cooldown <= 0) return true;
        return false;
    }

    /** Effective mining speed incl. Efficiency, the selection score. */
    private static double miningScore(Piece p) {
        int eff = PieceItems.enchantLevel(p, Enchantments.BLOCK_EFFICIENCY);
        return p.tier.mineSpeed + (eff > 0 ? eff * eff + 1 : 0);
    }

    private Piece readyTool(BackpackData d, PieceKind kind, int neededTier) {
        return d.bestTool(kind, neededTier, false, true, RuntimeEvents::miningScore);
    }

    private Piece anyTool(BackpackData d, PieceKind kind, int neededTier) {
        return d.bestTool(kind, neededTier, false, false, RuntimeEvents::miningScore);
    }

    @SubscribeEvent
    public void onBreakSpeed(PlayerEvent.BreakSpeed e) {
        if (!(e.getEntity() instanceof ServerPlayer sp) || fake(sp) || sp.isCreative()
                || sp.isSpectator()) return;
        BackpackData d = PlayerData.get(sp);
        // Multi-tag blocks follow whichever division tool is ready,
        // exactly like the break itself will.
        PieceKind kind = requiredKind(e.getState(), d);
        if (kind == null) return;
        Piece tool = readyTool(d, kind, neededTier(e.getState()));
        if (tool != null) {
            int eff = PieceItems.enchantLevel(tool, Enchantments.BLOCK_EFFICIENCY);
            e.setNewSpeed((Core.baseMineSpeed(kind, tool.tier,
                            e.getState().is(net.minecraft.world.level.block.Blocks.COBWEB))
                            + (eff > 0 ? eff * eff + 1 : 0))
                    * miningMultiplier(sp));
        }
        else e.setNewSpeed(Math.max(0.2f, e.getOriginalSpeed() * 0.25f));
    }

    @SubscribeEvent
    public void onHarvestCheck(PlayerEvent.HarvestCheck e) {
        if (!(e.getEntity() instanceof ServerPlayer sp) || fake(sp) || sp.isCreative()
                || sp.isSpectator()) return;
        BlockState state = e.getTargetBlock();
        BackpackData d = PlayerData.get(sp);
        PieceKind kind = requiredKind(state, d);
        if (kind == null) return;
        int needed = state.is(BlockTags.NEEDS_DIAMOND_TOOL) ? 3
                : state.is(BlockTags.NEEDS_IRON_TOOL) ? 2
                : state.is(BlockTags.NEEDS_STONE_TOOL) ? 1 : 0;
        Piece tool = anyTool(d, kind, needed);
        e.setCanHarvest(tool != null && tool.tier.harvestLevel() >= needed);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onBlockBreak(BlockEvent.BreakEvent e) {
        if (e.isCanceled()) return; // protection mods win, no tool spent
        if (!(e.getPlayer() instanceof ServerPlayer sp) || fake(sp) || sp.isCreative()
                || sp.isSpectator()) return;
        BackpackData d = PlayerData.get(sp);
        PieceKind kind = requiredKind(e.getState(), d);
        if (kind == null) return;
        // The AUTO tool that flew over and dug this block pays for it.
        Piece tool = null;
        Mining mining = activeMining.get(sp.getUUID());
        if (mining != null && mining.pos.equals(e.getPos())) {
            Piece flying = d.byId(mining.pieceId);
            if (flying != null && flying.kind == kind && !flying.broken()) tool = flying;
            activeMining.remove(sp.getUUID());
            // Hand-broke the block the tool was digging: send it home.
            // (finishMining already sent the cancel on the auto path.)
            if (!autoBreakInProgress) ModNetwork.cancelStrike(sp, mining.pieceId);
        }
        // Even on cooldown the tool is consumed/triggered, otherwise slow
        // hand-mining would bypass cooldown and durability entirely.
        if (tool == null) tool = readyTool(d, kind, neededTier(e.getState()));
        if (tool == null) tool = anyTool(d, kind, neededTier(e.getState()));
        // Strict division: without a usable tool of the right kind
        // (or with too low a tier) the block does not break at all.
        if (tool == null || tool.tier.harvestLevel() < neededTier(e.getState())) {
            e.setCanceled(true);
            return;
        }
        LastBreak lb = new LastBreak(sp.getUUID(), sp.level().dimension(), e.getPos(), kind,
                sp.level().getGameTime(), e.getState());
        lb.toolUsed = tool != null;
        long nowTick = sp.level().getGameTime();
        lastBreak.removeIf(old -> old.dimension.equals(lb.dimension)
                && nowTick - old.tick > 100);
        lastBreak.add(lb);
        // Hard cap: onJoin scans this list for every item entity that
        // spawns anywhere; stale entries from other dimensions must not
        // let it grow (and slow that scan) without bound.
        while (lastBreak.size() > 512) lastBreak.remove(0);
        if (tool != null) {
            if (!autoBreakInProgress) {
                // Vanilla decides drops/XP from the HELD stack after this
                // event: empty hand fails hasCorrectToolForDrops on
                // stone/ores (no drops, no XP) and Fortune/Silk Touch on
                // the grid tool never apply. Hold the tool until the
                // next tick restores the original hand contents.
                restoreHeld(sp); // a second break in the same tick
                ItemStack heldTool = toolStack(tool);
                pendingHeldRestore.put(sp.getUUID(),
                        new HeldSwap(heldTool, sp.getMainHandItem()));
                sp.setItemInHand(InteractionHand.MAIN_HAND, heldTool);
            }
            // Trigger before spending durability (sword path does the
            // same: cooldown at swing start, durability at landing):
            // spending first made the final point of durability skip
            // the cooldown and the gear cut entirely, so a repaired
            // tool was instantly ready (自迭代第3批).
            d.onToolTriggered(tool);
            spendDurability(d, tool);
            d.totalBlocks++;
            ServerActions.syncAndSave(sp);
        }
    }

    // ---------- AUTO tool flies over and digs (left-click a block) ----------
    /**
     * Video: chopping/mining needs a left click, then the tool does it.
     * Left-clicking a block whose strict-division tool is AUTO and ready
     * sends that tool flying at the block; the server runs the dig for
     * Core.miningTotalTicks ticks (vanilla speed/hardness math with a
     * floor, so soft blocks no longer pop in a couple of ticks), shows
     * crack stages while the tool knocks at the block for the whole
     * duration (one sustained strike packet, not repeated lunges), and
     * destroys the block through the normal path (BreakEvent ->
     * cooldown/durability/drops into pouch). Cooldown/durability are
     * only spent by that BreakEvent at completion, never up front.
     * MANUAL tools never fly: the player mines by hand as before.
     * Wrong type / unbreakable / tier too low: no trigger at all.
     */
    private static final class Mining {
        final BlockPos pos; final PieceKind kind; final int pieceId;
        final BlockState state;
        /** Total dig length fixed at start (haste/fatigue changes
         *  mid-dig do not retime it; the client knock animation was
         *  already told this duration). elapsed counts up to it and
         *  progress = Core.miningProgress(elapsed, totalTicks). */
        final int totalTicks;
        int elapsed = 0;
        long lastKnockTick;
        int lastCrackStage = -1; // 0.12.1: crack packet only on change
        Mining(BlockPos pos, PieceKind kind, int pieceId, BlockState state,
               int totalTicks, long startTick) {
            this.pos = pos; this.kind = kind; this.pieceId = pieceId; this.state = state;
            this.totalTicks = totalTicks;
            // First knock sound/particles once the tool has flown over
            // (~250ms), then every 6 ticks while it knocks.
            this.lastKnockTick = startTick;
        }
    }
    private final Map<UUID, Mining> activeMining = new HashMap<>();
    private final Map<UUID, Long> nextTargetScanTick = new HashMap<>();
    /** STARTs we cancelled, by player+pos, so the matching client
     *  ABORT can be cancelled instead of spamming vanilla's
     *  "Mismatch in destroy block pos" warning (0.10.1). Deliberately
     *  separate from activeMining: finished digs and the queued path
     *  leave no mining entry when the ABORT arrives. */
    private final Core.TakenStarts takenStarts = new Core.TakenStarts();
    /** Clicked while the AUTO tool was on cooldown: dig when ready. */
    private record PendingMine(BlockPos pos, PieceKind kind, long expireTick) {}
    private final Map<UUID, PendingMine> pendingMine = new HashMap<>();
    /** Round-robin cursor per player+kind so same-kind tools take turns. */
    private final Map<String, Integer> miningCursor = new HashMap<>();

    private int neededTier(BlockState state) {
        return state.is(BlockTags.NEEDS_DIAMOND_TOOL) ? 3
                : state.is(BlockTags.NEEDS_IRON_TOOL) ? 2
                : state.is(BlockTags.NEEDS_STONE_TOOL) ? 1 : 0;
    }

    /** Ready AUTO tool of a kind, rotating among equals; null if none. */
    private Piece readyAutoTool(ServerPlayer sp, BackpackData d, PieceKind kind,
            int neededTier) {
        // Harvest-capable first, then fastest (gold beats stone on
        // speed where it can harvest; see Core.bestTools).
        java.util.List<Piece> ready = d.bestTools(kind, neededTier, true, true,
                RuntimeEvents::miningScore);
        // bestTools falls back to the highest-harvest group when none
        // can harvest; a too-weak AUTO tool must not block queueing a
        // cooling-down capable tool or hand-mining with a manual one.
        ready.removeIf(p -> p.tier.harvestLevel() < neededTier);
        if (ready.isEmpty()) return null;
        String key = sp.getUUID() + ":" + kind;
        int last = miningCursor.getOrDefault(key, -1);
        Piece pick = ready.get(0);
        for (Piece p : ready) if (p.id > last) { pick = p; break; }
        miningCursor.put(key, pick.id);
        return pick;
    }

    @SubscribeEvent
    public void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock e) {
        if (!(e.getEntity() instanceof ServerPlayer sp) || fake(sp) || sp.isCreative()
                || sp.isSpectator() || !sp.isAlive()) return;
        // The client still sends ABORT_DESTROY_BLOCK on mouse release
        // for a START we cancelled; vanilla never recorded that pos
        // (destroyPos stays 0,0,0) and logs "Mismatch in destroy
        // block pos" every time. Cancel only ABORT/STOPs that match
        // a START we actually took over (player+pos table, not
        // activeMining -- finished/queued digs have no mining entry
        // left by then). Everything else stays vanilla's.
        if (e.getAction() != PlayerInteractEvent.LeftClickBlock.Action.START) {
            if (takenStarts.consumeAbort(sp.getUUID(), e.getPos().asLong(),
                    sp.level().getGameTime()))
                e.setCanceled(true);
            return;
        }
        // Click once to send the tool; it keeps digging until done,
        // out of reach, or a new click retargets it (video style).
        BlockPos pos = e.getPos();
        BlockState state = sp.level().getBlockState(pos);
        PieceKind kind = requiredKind(state, PlayerData.get(sp));
        if (kind == null) return;                    // wrong type: no trigger
        if (state.getDestroySpeed(sp.level(), pos) < 0) return; // unbreakable
        if (!withinDigReach(sp, pos, 5.5))
            return;                                   // out of reach
        // One server-side line-of-sight check at click time: the client
        // cannot queue/send a tool at a block it is not actually looking
        // at (through walls). Digging then continues without re-checks.
        if (!lookingAt(sp, pos)) return;
        // Re-clicking the block already being dug keeps its progress.
        Mining current = activeMining.get(sp.getUUID());
        if (current != null && current.pos.equals(pos)) {
            takenStarts.take(sp.getUUID(), pos.asLong(), sp.level().getGameTime());
            e.setCanceled(true); return;
        }
        BackpackData d = PlayerData.get(sp);
        Piece tool = readyAutoTool(sp, d, kind, neededTier(state));
        if (tool == null) {
            // A ready MANUAL tool means the player hand-mines now; never
            // queue an AUTO dig behind their back.
            Piece manual = readyTool(d, kind, neededTier(state));
            if (manual != null && manual.mode == ToolMode.MANUAL) {
                pendingMine.remove(sp.getUUID());
                return;
            }
            // AUTO tool exists but is cooling down: queue the click and
            // fly over as soon as it is ready (no re-click needed).
            boolean hasAuto = false;
            for (Piece p : d.pieces)
                if (p.inGrid && p.kind == kind && p.mode == ToolMode.AUTO
                        && !p.broken()
                        && p.tier.harvestLevel() >= neededTier(state)) {
                    hasAuto = true; break;
                }
            if (hasAuto) {
                pendingMine.put(sp.getUUID(), new PendingMine(pos, kind,
                        sp.level().getGameTime() + 100));
                digNotice(sp, "message.puzzlebackpack.tool_cooling");
                takenStarts.take(sp.getUUID(), pos.asLong(),
                        sp.level().getGameTime());
                e.setCanceled(true);
            } else {
                pendingMine.remove(sp.getUUID());
                // No usable AUTO tool (manual/disabled/broken/absent):
                // say so instead of silently falling back to hand mining.
                boolean anyOfKind = false, brokenOfKind = false;
                for (Piece p : d.pieces)
                    if (p.inGrid && p.kind == kind) {
                        anyOfKind = true;
                        if (p.broken()) brokenOfKind = true;
                    }
                if (brokenOfKind)
                    digNotice(sp, "message.puzzlebackpack.tool_broken");
                else if (!anyOfKind)
                    digNotice(sp, "message.puzzlebackpack.tool_missing");
            }
            return; // MANUAL/DISABLED only: player hand-mines
        }
        if (tool.tier.harvestLevel() < neededTier(state)) {
            pendingMine.remove(sp.getUUID());
            return; // cannot harvest: no trigger
        }
        pendingMine.remove(sp.getUUID()); // new target replaces any queued dig
        cancelMining(sp); // clear any previous target's crack stage
        startMining(sp, pos, kind, tool, state);
        takenStarts.take(sp.getUUID(), pos.asLong(), sp.level().getGameTime());
        e.setCanceled(true); // the flying tool digs, not the hand
    }

    /** Begin a dig (fresh click or queued click turning real): fix the
     *  total length from hardness / effective speed (incl. Efficiency)
     *  / vanilla modifiers, and send ONE sustained mining strike for
     *  the whole duration -- the tool flies over, knocks at the block,
     *  and returns over the last 250ms. Instant-break blocks
     *  (hardness <= 0) still finish on the next tick as before, but
     *  get one short strike so the tool visibly darts over and back
     *  (finishMining's cancel brings it home). */
    private Mining startMining(ServerPlayer sp, BlockPos pos, PieceKind kind,
                               Piece tool, BlockState state) {
        float hardness = state.getDestroySpeed(sp.level(), pos);
        int eff = PieceItems.enchantLevel(tool, Enchantments.BLOCK_EFFICIENCY);
        float speed = (Core.baseMineSpeed(kind, tool.tier,
                        state.is(net.minecraft.world.level.block.Blocks.COBWEB))
                        + (eff > 0 ? eff * eff + 1 : 0))
                * (1.0f + 0.10f * PlayerData.get(sp).swiftStacks); // SWIFT card
        int totalTicks = hardness <= 0 ? 1
                : Core.miningTotalTicks(hardness, speed, miningMultiplier(sp));
        Mining m = new Mining(pos, kind, tool.id, state, totalTicks,
                sp.level().getGameTime());
        activeMining.put(sp.getUUID(), m);
        String itemId = tool.itemId;
        if (itemId == null || itemId.isEmpty())
            itemId = PieceItems.idOf(PieceItems.iconStack(tool));
        ModNetwork.strikeMining(sp, tool.id, pos,
                hardness <= 0 ? 300 : totalTicks * 50, itemId, tool.tag);
        return m;
    }

    private void cancelMining(ServerPlayer sp) {
        Mining m = activeMining.remove(sp.getUUID());
        pendingMine.remove(sp.getUUID());
        if (m != null) {
            sp.level().destroyBlockProgress(sp.getId(), m.pos, -1);
            // Fly home from the block instead of snapping back. Guard
            // the removed-body cases (clone original / logging out):
            // there is no tracking set left to animate for.
            if (!sp.isRemoved()) ModNetwork.cancelStrike(sp, m.pieceId);
        }
    }

    /** Advance AUTO mining one tick; called from the player tick. */
    private void tickMining(ServerPlayer sp, BackpackData d, long time) {
        if ((time & 0xFF) == 0) takenStarts.purge(time); // lost-ABORT sweep
        Mining m = activeMining.get(sp.getUUID());
        if (m == null) {
            PendingMine pending = pendingMine.get(sp.getUUID());
            if (pending == null) return;
            BlockState state = sp.level().getBlockState(pending.pos());
            Piece tool = time <= pending.expireTick()
                    && requiredKind(state, d) == pending.kind()
                    && state.getDestroySpeed(sp.level(), pending.pos()) >= 0
                    && withinDigReach(sp, pending.pos(), 6.5)
                    ? readyAutoTool(sp, d, pending.kind(), neededTier(state)) : null;
            // The queued tool may have been swapped for a lower tier
            // while waiting: never dig what it cannot harvest.
            if (tool != null && tool.tier.harvestLevel() < neededTier(state)) tool = null;
            if (tool == null) {
                if (time > pending.expireTick()) pendingMine.remove(sp.getUUID());
                return;
            }
            pendingMine.remove(sp.getUUID());
            startMining(sp, pending.pos(), pending.kind(), tool, state);
            // Do not also advance the dig this tick: a fresh click
            // starts in the interact event and first advances on the
            // next player tick, so advancing here finished queued
            // digs one tick before their knock animation and made
            // queued instant-break blocks send strike+cancel in the
            // same tick (the tool never visibly darted over).
            return;
        }
        Piece tool = d.byId(m.pieceId);
        BlockState state = sp.level().getBlockState(m.pos);
        // Re-validate every tick (server authoritative): tool still AUTO
        // and unbroken, block unchanged, still in reach. (Line of sight
        // was checked once at click time; looking away does not cancel.)
        boolean valid = tool != null && Core.miningStillValid(
                tool.inGrid, tool.kind == m.kind, tool.mode == ToolMode.AUTO,
                tool.broken(), state.is(m.state.getBlock()),
                withinDigReach(sp, m.pos, 7.0));
        if (!valid) { cancelMining(sp); return; }

        float hardness = state.getDestroySpeed(sp.level(), m.pos);
        if (hardness <= 0) { finishMining(sp, m); return; }
        // Advance the fixed-length dig; crack stage follows progress.
        // The tool itself is already knocking at the block under the
        // sustained strike packet -- no per-knock packet any more,
        // just the sound/particles every 6 ticks. No sp.swing():
        // the flying tool does the work, the player's arm must stay
        // still for themselves and for onlookers (0.11.1).
        m.elapsed++;
        if (m.elapsed >= m.totalTicks) { finishMining(sp, m); return; }
        // Crack stages are only 0-9: broadcasting the same stage
        // every tick was 20 packets/s/player for nothing.
        int stage = Core.crackStage(m.elapsed, m.totalTicks);
        if (stage != m.lastCrackStage) {
            m.lastCrackStage = stage;
            sp.level().destroyBlockProgress(sp.getId(), m.pos, stage);
        }
        if (Core.miningKnockDue(time, m.lastKnockTick)) {
            m.lastKnockTick = time;
            sp.level().playSound(null, m.pos, state.getSoundType().getHitSound(),
                    SoundSource.BLOCKS, 0.6f, 1.0f);
            if (sp.level() instanceof ServerLevel sl) {
                // Spawn on the face toward the player, not the block
                // centre: centre-spawned particles are mostly hidden
                // inside the block (自迭代第3批).
                Vec3 centre = Vec3.atCenterOf(m.pos);
                Vec3 toEye = sp.getEyePosition().subtract(centre);
                double len = toEye.length();
                Vec3 at = len > 1.0e-4 ? centre.add(toEye.scale(0.55 / len)) : centre;
                sl.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, state),
                        at.x, at.y, at.z, 3, 0.25, 0.25, 0.25, 0.05);
            }
        }
    }

    /** Eye to nearest point of the block box. Feet-to-centre rejected
     *  ceiling stone whose face is in vanilla reach (centre ~6.5 from
     *  feet when the face is 4.4 from the eyes) -- "stone will not
     *  auto-mine" in caves. */
    private boolean withinDigReach(ServerPlayer sp, BlockPos pos, double maxDist) {
        Vec3 eye = sp.getEyePosition();
        return Core.blockReachOk(eye.x, eye.y, eye.z,
                pos.getX(), pos.getY(), pos.getZ(), maxDist);
    }

    private boolean lookingAt(ServerPlayer sp, BlockPos pos) {
        var hit = sp.pick(6.5, 0.0f, false);
        if (hit instanceof BlockHitResult bhr && bhr.getBlockPos().equals(pos))
            return true;
        // Edge clicks / one-tick look lag: accept when the look ray
        // still passes through the (slightly inflated) target box.
        Vec3 eye = sp.getEyePosition();
        Vec3 end = eye.add(sp.getLookAngle().scale(6.5));
        return new AABB(pos).inflate(0.3).clip(eye, end).isPresent();
    }

    private final Map<UUID, Long> lastDigNotice = new HashMap<>();
    /** Why the tool did not fly, instead of silent failure (throttled). */
    private void digNotice(ServerPlayer sp, String key) {
        long now = sp.level().getGameTime();
        if (!Core.noticeDue(lastDigNotice.get(sp.getUUID()), now, 40)) return;
        lastDigNotice.put(sp.getUUID(), now);
        sp.displayClientMessage(net.minecraft.network.chat.Component
                .translatable(key), true);
    }

    private void finishMining(ServerPlayer sp, Mining m) {
        sp.level().destroyBlockProgress(sp.getId(), m.pos, -1);
        // Dig done (or the break is about to be refused): the tool
        // flies home from the block. Sent before destroyBlock so the
        // return starts as the block pops; onBlockBreak's own cancel
        // is suppressed on this path via autoBreakInProgress.
        if (!sp.isRemoved()) ModNetwork.cancelStrike(sp, m.pieceId);
        // Normal destroy path: BreakEvent consumes the flying tool
        // (cooldown/durability) and routes drops into the pouch.
        // activeMining entry is cleared by onBlockBreak on success;
        // clear here too in case a protection mod cancels the break.
        // Hold the flying tool for the break so Fortune / correct-tool
        // drops roll as if it dug the block itself.
        Piece tool = PlayerData.get(sp).byId(m.pieceId);
        ItemStack heldBefore = sp.getMainHandItem();
        if (tool != null) sp.setItemInHand(InteractionHand.MAIN_HAND, toolStack(tool));
        boolean destroyed;
        autoBreakInProgress = true;
        try {
            destroyed = sp.gameMode.destroyBlock(m.pos);
        } finally {
            autoBreakInProgress = false;
            sp.setItemInHand(InteractionHand.MAIN_HAND, heldBefore);
        }
        if (!destroyed) activeMining.remove(sp.getUUID());
    }

    // ---------- building slot placement (B toggle, right-click like main hand) ----------
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onRightClickBlock(PlayerInteractEvent.RightClickBlock e) {
        if (e.isCanceled()) return;
        // Main hand only: the offhand event would double-place.
        if (e.getHand() != InteractionHand.MAIN_HAND) return;
        if (!(e.getEntity() instanceof ServerPlayer sp) || fake(sp) || sp.isCreative()
                || sp.isSpectator() || !sp.isAlive()) return;
        // Adventure mode may not place blocks: the RightClickBlock
        // event fires before vanilla's mayBuild check in useItemOn,
        // so placing from the building slot here bypassed adventure
        // restrictions entirely (自迭代第9批).
        if (!sp.getAbilities().mayBuild) return;
        // A real item in the main hand uses first, like vanilla.
        if (!sp.getMainHandItem().isEmpty()) return;
        // Like a vanilla main-hand block: right-clicking an interactive
        // block (chest/door/button...) uses it; sneak to place against it.
        if (!sp.isShiftKeyDown() && isInteractive(sp.level().getBlockState(e.getPos()))) return;
        BackpackData d = PlayerData.get(sp);
        // A bucket in the offhand is manual-use: let vanilla handle it.
        if (sp.getOffhandItem().getItem() instanceof BucketItem) return;
        if (!d.buildingMode || d.buildingCount <= 0) return;
        ItemStack probe = PieceItems.stackOf(d.buildingItemId, 1, d.buildingTag);
        if (!(probe.getItem() instanceof BlockItem)) return; // bucket can never be here
        BlockHitResult hit = e.getHitVec();
        UseOnContext ctx = new UseOnContext(sp, InteractionHand.MAIN_HAND, hit);
        BlockPlaceContext placeCtx = new BlockPlaceContext(ctx);
        BlockPos placePos = placeCtx.getClickedPos();
        BlockState beforeState = sp.level().getBlockState(placePos);
        InteractionResult result = probe.useOn(placeCtx);
        if (result.consumesAction()) {
            // Spend one only if something was actually placed or the
            // probe was consumed: a BlockItem whose useOn merely
            // interacts (other-mod GUI/toggle blocks) used to delete
            // a block from the slot per right-click (自迭代第9批).
            boolean placed = Core.placementConsumes(probe.isEmpty(),
                    sp.level().getBlockState(placePos) != beforeState);
            if (placed) {
                d.totalBlocks++;
                d.buildingTakeOne();
                ServerActions.syncAndSave(sp);
            }
            e.setCanceled(true);
            e.setCancellationResult(InteractionResult.SUCCESS);
        }
    }

    /** Blocks a vanilla right-click would use instead of placing against. */
    private boolean isInteractive(BlockState state) {
        net.minecraft.world.level.block.Block b = state.getBlock();
        return state.hasBlockEntity()
                || b instanceof net.minecraft.world.level.block.DoorBlock
                || b instanceof net.minecraft.world.level.block.TrapDoorBlock
                || b instanceof net.minecraft.world.level.block.FenceGateBlock
                || b instanceof net.minecraft.world.level.block.ButtonBlock
                || b instanceof net.minecraft.world.level.block.LeverBlock
                || b instanceof net.minecraft.world.level.block.BedBlock
                || b instanceof net.minecraft.world.level.block.NoteBlock
                || b instanceof net.minecraft.world.level.block.CraftingTableBlock
                || b instanceof net.minecraft.world.level.block.AnvilBlock
                || b instanceof net.minecraft.world.level.block.GrindstoneBlock
                || b instanceof net.minecraft.world.level.block.StonecutterBlock
                || b instanceof net.minecraft.world.level.block.LoomBlock
                || b instanceof net.minecraft.world.level.block.CartographyTableBlock
                || b instanceof net.minecraft.world.level.block.SmithingTableBlock
                || b instanceof net.minecraft.world.level.block.DiodeBlock
                || b instanceof net.minecraft.world.level.block.DaylightDetectorBlock
                || b instanceof net.minecraft.world.level.block.CakeBlock
                || b instanceof net.minecraft.world.level.block.SweetBerryBushBlock
                || b instanceof net.minecraft.world.level.block.RespawnAnchorBlock
                || b instanceof net.minecraft.world.level.block.CaveVinesBlock
                || b instanceof net.minecraft.world.level.block.CaveVinesPlantBlock
                || b instanceof net.minecraft.world.level.block.ComposterBlock
                || b instanceof net.minecraft.world.level.block.RedStoneWireBlock
                // Non-block-entity blocks whose empty-hand use() still
                // does something: dragon egg teleports away, a filled
                // flower pot hands its flower back. Building placement
                // used to pre-empt both (自迭代第9批). (Bell and other
                // GUI blocks carry a block entity, covered above.)
                || b instanceof net.minecraft.world.level.block.DragonEggBlock
                || b instanceof net.minecraft.world.level.block.FlowerPotBlock;
    }

    /** Vanilla chorus-fruit teleport: random spot within 8 blocks. */
    private void chorusTeleport(ServerPlayer sp) {
        for (int i = 0; i < 16; i++) {
            double x = sp.getX() + (rng.nextDouble() - 0.5) * 16.0;
            double y = Mth.clamp(sp.getY() + (rng.nextInt(16) - 8),
                    sp.level().getMinBuildHeight(),
                    sp.level().getMinBuildHeight()
                            + ((ServerLevel) sp.level()).getLogicalHeight() - 1);
            double z = sp.getZ() + (rng.nextDouble() - 0.5) * 16.0;
            if (sp.isPassenger()) sp.stopRiding();
            if (sp.randomTeleport(x, y, z, true)) {
                sp.level().playSound(null, sp.getX(), sp.getY(), sp.getZ(),
                        SoundEvents.CHORUS_FRUIT_TELEPORT, SoundSource.PLAYERS, 1.0f, 1.0f);
                return;
            }
        }
    }

    /** Route every vanilla-inventory stack into the pouch. @return changed */
    private boolean sweepVanillaInventory(ServerPlayer sp) {
        restoreHeld(sp); // never sweep the temporary held tool into the pouch
        boolean changed = false;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = sp.getInventory().getItem(i);
            // Unroutable (unregistered) stacks stay put: never delete.
            if (!stack.isEmpty() && !PieceItems.idOf(stack).isEmpty()) {
                ServerActions.routeStack(sp, stack.copy());
                sp.getInventory().setItem(i, ItemStack.EMPTY);
                changed = true;
            }
        }
        // Blocks never belong in the offhand (F-swap refuses them,
        // pouch clicks route them to the building slot), but the
        // vanilla container screen's F key swaps a hovered chest
        // stack straight into the offhand, where the 36-slot sweep
        // never saw it: a free second building slot that placed
        // blocks vanilla-style. Sweep block items out of the
        // offhand; bucket/totem/shield/food/armor stay for manual
        // use (自迭代第9批).
        ItemStack offhand = sp.getOffhandItem();
        if (!offhand.isEmpty() && offhand.getItem() instanceof BlockItem
                && !PieceItems.idOf(offhand).isEmpty()) {
            ServerActions.routeStack(sp, offhand.copy());
            sp.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,
                    ItemStack.EMPTY);
            changed = true;
        }
        return changed;
    }

    /** Opening any container: sweep immediately, no usable window. */
    @SubscribeEvent
    public void onContainerOpen(net.minecraftforge.event.entity.player.PlayerContainerEvent.Open e) {
        if (e.getEntity() instanceof ServerPlayer sp && !fake(sp) && sp.isAlive()
                && !sp.isCreative() && !sp.isSpectator()
                && sweepVanillaInventory(sp)) {
            ServerActions.syncAndSave(sp);
        }
    }

    /** Closing any container: sweep what was just taken out of it
     *  immediately instead of leaving up to 5 ticks (the periodic
     *  sweep) where a hotbar sword/block was usable vanilla-style.
     *  isAlive guard: death closes the container too, and sweeping
     *  then could route not-yet-dropped inventory into the pouch
     *  (keep-inventory through the back door) (自迭代第9批). */
    @SubscribeEvent
    public void onContainerClose(net.minecraftforge.event.entity.player.PlayerContainerEvent.Close e) {
        if (e.getEntity() instanceof ServerPlayer sp && !fake(sp) && sp.isAlive()
                && !sp.isCreative() && !sp.isSpectator()
                && sweepVanillaInventory(sp)) {
            ServerActions.syncAndSave(sp);
        }
    }

    // ---------- per-tick runtime ----------
    @SubscribeEvent
    public void onPlayerTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer sp)) return;
        if (sp instanceof net.minecraftforge.common.util.FakePlayer) return;
        restoreHeld(sp); // before sweep: the temp tool must not be pouched
        BackpackData d = PlayerData.get(sp);
        // Hourglass actually cleared a cooldown: sync once so the
        // client mirror (own phase) converges. Replaces the old
        // once-a-second correction sync (0.12.1 perf).
        if (d.tickCooldowns()) ModNetwork.sync(sp);
        PlayerData.tickDelayedSave(sp);
        ModNetwork.flushPendingSync(sp); // coalesced same-tick syncs
        if (pendingSave.remove(sp.getUUID())) PlayerData.saveDelayed(sp); // debounce, not full write/tick
        if (pendingSync.remove(sp.getUUID())) ModNetwork.sync(sp);
        ServerActions.flushCorrectionSync(sp); // rate-limit drops, coalesced
        if (sp.isCreative() || sp.isSpectator() || !sp.isAlive()) {
            cancelMining(sp);
            pendingMine.remove(sp.getUUID());
            clearPendingHits(sp); // death/gamemode: swings in flight die too
            return;
        }
        long time = sp.level().getGameTime();
        // Age out stale break bindings so item-join events stop
        // scanning a permanent list (0.12.1 round2).
        if (time % 20 == 0 && !lastBreak.isEmpty())
            lastBreak.removeIf(lb -> lb.dimension.equals(sp.level().dimension())
                    && time - lb.tick > 10);
        boolean dirty = false;
        // Sleeping pauses digging, eating and the sword -- including
        // swings already in flight, which whiff instead of landing
        // from bed (mining was already cancelled the same way).
        if (sp.isSleeping()) {
            cancelMining(sp);
            clearPendingHits(sp);
        } else {
            // Settle swings whose blade connects this tick, before
            // looking for new targets: a kill/whiff here frees the
            // invulnerable window logic for a fresh swing this tick.
            dirty |= tickPendingHits(sp, d, time);
            tickMining(sp, d, time); // AUTO tool digging (left-click)
        }

        // No gridPieces() list here: it allocated every tick for the
        // auto-eat / cooldown-sync scans below, which walk d.pieces
        // directly instead (自迭代第9批).
        // MAGNET card (100条#43): pull nearby item entities in.
        if (d.magnetStacks > 0 && time % 4 == 0 && !sp.isSleeping()) {
            double radius = 2.0 + d.magnetStacks;
            // Primitive math, no Vec3 chain per item (0.12.1 perf);
            // cap processed items so a drop farm cannot spike a tick.
            double tx = sp.getX(), ty = sp.getY() + 0.5, tz = sp.getZ();
            int pulled = 0;
            for (var item : sp.level().getEntitiesOfClass(
                    net.minecraft.world.entity.item.ItemEntity.class,
                    sp.getBoundingBox().inflate(radius),
                    it -> !it.hasPickUpDelay()
                            && (it.getOwner() == null
                                || it.getOwner().equals(sp.getUUID())))) {
                double dx = tx - item.getX(), dy = ty - item.getY(),
                        dz = tz - item.getZ();
                double lenSqr = dx * dx + dy * dy + dz * dz;
                if (lenSqr > radius * radius) continue; // box corners
                if (++pulled > 64) break;
                if (lenSqr > 0.25) {
                    double f = 0.35 / Math.sqrt(lenSqr);
                    item.setDeltaMovement(dx * f, dy * f, dz * f);
                }
            }
        }
        // Auto sword (video: sword fights by itself, AUTO mode only).
        // Sleeping pauses it: no fighting monsters from bed.
        if (time % 2 == 0 && !sp.isSleeping() && d.hasReadyAutoSword()
                && time >= nextTargetScanTick.getOrDefault(sp.getUUID(), 0L)) {
            // Strongest first: hits on one target share a 10-tick
            // window, a weak sword must not consume it first. When
            // the nearest target is window-blocked (or already has a
            // swing in flight), swords spread to the next visible
            // target instead of idling behind it -- with several
            // swords and several mobs only one mob was ever attacked
            // (自迭代第3批). A sword with its own swing in flight is
            // skipped outright so it does not block targets for the
            // other swords.
            java.util.List<LivingEntity> targets = null;
            boolean swung = false;
            java.util.Set<Integer> blockedTargets = new java.util.HashSet<>();
            for (Piece sword : d.readyAutoSwords()) {
                boolean swinging = false;
                for (PendingHit h : pendingHits)
                    if (h.player().equals(sp.getUUID()) && h.pieceId() == sword.id) {
                        swinging = true; break;
                    }
                if (swinging) continue;
                if (targets == null) {
                    targets = findTargets(sp, d);
                    // Empty-scan backoff: no targets -> rescan in 6
                    // ticks instead of every 2 (entity scan + LOS is
                    // the expensive part; a mob entering range is
                    // engaged at most 0.3s later).
                    if (targets.isEmpty())
                        nextTargetScanTick.put(sp.getUUID(), time + 6);
                }
                if (targets.isEmpty()) break;
                for (LivingEntity target : targets) {
                    if (!target.isAlive() || blockedTargets.contains(target.getId()))
                        continue;
                    // Starts the swing only; damage settles
                    // ATTACK_HIT_TICK ticks later in tickPendingHits.
                    // Swing start does not dirty: the strike packet
                    // animates and the client sets the cooldown
                    // locally; the hit landing syncs. Was a full
                    // sync+save per swing start (0.12.1 perf).
                    swung |= beginStrike(sp, d, sword, target, false);
                    blockedTargets.add(target.getId());
                    break;
                }
            }
            // Targets exist but every swing failed (invulnerable
            // window / already swinging): back off like the empty
            // scan instead of re-scanning + LOS every 2 ticks.
            if (!swung && targets != null && !targets.isEmpty())
                nextTargetScanTick.put(sp.getUUID(), time + 6);
        }

        // Auto-eat food placed in the grid only (pouch food is never eaten,
        // and no pickiness: any edible, spider eye included, effects apply)
        if (time % 20 == 0 && !sp.isSleeping()
                && Core.autoEatDue(sp.getFoodData().getFoodLevel())) {
            // A vanilla container (chest/furnace/...) open: chorus
            // fruit waits (its teleport would close the container by
            // distance and sweep the carried stack into the pouch);
            // the backpack menu and no menu are fine (自迭代第6批).
            boolean vanillaContainerOpen = sp.containerMenu != sp.inventoryMenu
                    && !(sp.containerMenu
                            instanceof com.dafeiyu.puzzlebackpack.menu.BackpackMenu);
            for (Piece p : d.pieces) {
                // No pickiness, chorus fruit included: it teleports
                // the player exactly like eating it by hand. Removing
                // p below then breaking never advances the iterator,
                // so no copy of the list is needed. Skipped pieces
                // (using another item / chorus in a container) do not
                // block later food in the grid.
                if (p.inGrid && p.kind == PieceKind.FOOD
                        && Core.autoEatPieceAllowed(p.itemId, sp.isUsingItem(),
                                vanillaContainerOpen)) {
                    // Tagged stack: suspicious stew carries its effect
                    // in item NBT, not FoodProperties, and the untagged
                    // stack built here used to eat it effect-free.
                    ItemStack foodStack = PieceItems.stackOf(p.itemId, 1, p.tag);
                    // Live stack FoodProperties win over the values
                    // stored on the piece: legacy pieces stored bread
                    // defaults for every food, and stack-aware food
                    // properties (other mods) were read off the item
                    // type, not the stack (自迭代第6批). Stored values
                    // remain the fallback when the item is gone.
                    FoodProperties food = foodStack.getFoodProperties(sp);
                    sp.getFoodData().eat(
                            Core.autoEatNutrition(p.nutrition,
                                    food == null ? 0 : food.getNutrition(),
                                    food != null),
                            Core.autoEatSaturationModifier(p.saturation,
                                    p.nutrition,
                                    food == null ? 0f : food.getSaturationModifier(),
                                    food != null));
                    if (food != null) {
                        for (var effect : food.getEffects()) {
                            if (rng.nextFloat() < effect.getSecond())
                                sp.addEffect(new net.minecraft.world.effect.MobEffectInstance(effect.getFirst()));
                        }
                    }
                    // Vanilla finishUsingItem specials auto-eat used
                    // to skip (自迭代第8批): honey bottle cures
                    // poison, suspicious stew applies its stored
                    // effect (EffectId byte + EffectDuration, 160
                    // default, exactly like SuspiciousStewItem).
                    if ("minecraft:honey_bottle".equals(p.itemId))
                        sp.removeEffect(MobEffects.POISON);
                    if (foodStack.hasTag()) {
                        var effects = foodStack.getTag()
                                .getList("Effects", net.minecraft.nbt.Tag.TAG_COMPOUND);
                        for (int i = 0; i < effects.size(); i++) {
                            var entry = effects.getCompound(i);
                            var effect = net.minecraft.world.effect.MobEffect
                                    .byId(entry.getByte("EffectId"));
                            if (effect != null) {
                                int duration = entry.contains("EffectDuration", 3)
                                        ? entry.getInt("EffectDuration") : 160;
                                sp.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                                        effect, duration));
                            }
                        }
                    }
                    if ("minecraft:chorus_fruit".equals(p.itemId)) chorusTeleport(sp);
                    sp.level().playSound(null, sp.getX(), sp.getY(), sp.getZ(),
                            SoundEvents.GENERIC_EAT, SoundSource.PLAYERS, 0.8f, 1.0f);
                    // Return the container (bowl/bottle) like vanilla eating.
                    if (foodStack.hasCraftingRemainingItem())
                        ServerActions.routeStack(sp, foodStack.getCraftingRemainingItem());
                    d.pieces.remove(p);
                    d.totalEaten++;
                    dirty = true;
                    break;
                }
            }
        }

        // Sweep anything that landed in the vanilla inventory into the
        // pouch (chest/other containers expose the 36 slots; keep the
        // window short).
        if (time % 5 == 0 && sweepVanillaInventory(sp)) dirty = true;

        if (dirty) ServerActions.syncAndSave(sp);
        // No periodic correction sync any more: cooldowns tick
        // locally on the client, gear cuts ride the hit sync, and
        // hourglass clears sync explicitly above (0.12.1 perf).
    }

    /** Real item stack for a tool piece (enchantments + remaining durability). */
    private ItemStack toolStack(Piece tool) {
        ItemStack stack = PieceItems.iconStack(tool);
        if (stack.isDamageableItem())
            stack.setDamageValue(Math.max(0, stack.getMaxDamage() - tool.durability));
        return stack;
    }

    /** Durability use honouring Unbreaking on the stored item NBT. */
    private void spendDurability(BackpackData d, Piece tool) {
        // Unbreakable tools never wear: vanilla isDamageableItem() is
        // false for them, but grid spending only checked Unbreaking,
        // so an unbreakable sword broke in the grid (自迭代第6批).
        if (Core.tagUnbreakable(tool.tag)) return;
        int unbreaking = PieceItems.enchantLevel(tool, Enchantments.UNBREAKING);
        if (unbreaking > 0 && rng.nextInt(unbreaking + 1) != 0) return;
        d.useDurability(tool, rng.nextInt(100));
    }

    /**
     * Start a sword swing (auto or manual): send the strike packet so
     * the client animation begins, spend the tool cooldown now (DPS
     * cadence unchanged), and register the pending hit that settles
     * Core.ATTACK_HIT_TICK ticks later -- the moment the animated
     * blade reaches the target. No damage/durability yet: if the
     * target dies or runs off mid-swing the hit whiffs cleanly.
     *
     * Invulnerable window: a swing whose hit would land inside the
     * target's 10-tick window does not start this tick at all (the
     * auto loop retries every 2 ticks, so the next swing begins as
     * soon as its hit tick clears the window). A pending hit already
     * in flight on the same target also blocks starting, since its
     * landing opens a fresh window -- several swords therefore still
     * cannot stack hits on one target faster than every 10 ticks.
     *
     * @return true when the swing started (cooldown state changed)
     */
    private boolean beginStrike(ServerPlayer sp, BackpackData d, Piece sword,
            LivingEntity target, boolean manual) {
        long now = sp.level().getGameTime();
        long hitTick = now + Core.ATTACK_HIT_TICK;
        SwordKey swordKey = new SwordKey(sp.getUUID(), target.getId());
        boolean pendingSameSword = false, pendingSameTarget = false;
        for (PendingHit h : pendingHits) {
            if (!h.player().equals(sp.getUUID())) continue;
            if (h.pieceId() == sword.id) pendingSameSword = true;
            if (h.targetId() == target.getId()) pendingSameTarget = true;
        }
        if (Core.swingStartBlocked(hitTick,
                nextSwordHitTick.getOrDefault(swordKey, 0L),
                pendingSameSword, pendingSameTarget)) return false;
        ModNetwork.strikeEntity(sp, sword, target.getId()); // animation starts
        d.onToolTriggered(sword); // cooldown from swing start, as before
        pendingHits.add(new PendingHit(sp.getUUID(), sword.id, target.getId(),
                hitTick, manual));
        return true;
    }

    /** Settle every pending hit of this player whose hit tick arrived.
     *  Re-validates at settle time (server authoritative): sword still
     *  in the grid, still the mode that swung (auto/manual), unbroken;
     *  target alive and within 7 blocks; auto targets still in an
     *  allowed category. Any failure is a whiff: no durability spent
     *  (the cooldown was already spent at swing start).
     *  @return true when a hit actually landed (state changed) */
    private boolean tickPendingHits(ServerPlayer sp, BackpackData d, long time) {
        if (pendingHits.isEmpty()) return false; // idle: no iterator alloc
        boolean dirty = false;
        Iterator<PendingHit> it = pendingHits.iterator();
        while (it.hasNext()) {
            PendingHit h = it.next();
            if (!h.player().equals(sp.getUUID()) || h.hitTick() > time) continue;
            it.remove();
            Piece sword = d.byId(h.pieceId());
            Entity entity = sp.level().getEntity(h.targetId());
            // Died / despawned / changed dimension: getEntity in the
            // attacker's level finds nothing (entity ids are a global
            // counter, so no other entity can alias the target).
            if (!(entity instanceof LivingEntity target)) continue;
            boolean valid = sword != null && Core.pendingHitValid(
                    sword.inGrid, sword.kind == PieceKind.SWORD, sword.broken(),
                    sword.mode == (h.manual() ? ToolMode.MANUAL : ToolMode.AUTO),
                    target.isAlive(), target == sp, sp.distanceToSqr(target),
                    h.manual() || autoTargetAllowed(sp, d, target));
            if (!valid) continue; // whiff: cooldown spent, no durability
            dirty |= landSwordHit(sp, d, sword, target, h.manual());
        }
        return dirty;
    }

    /** Settle one sword hit at its hit tick: damage, ~0.5s invulnerable
     *  cap, durability, kill rewards. Cooldown and the strike packet
     *  were already handled by beginStrike and are NOT repeated here.
     *  @return true when the hit actually landed (state changed) */
    private boolean landSwordHit(ServerPlayer sp, BackpackData d, Piece sword,
            LivingEntity target, boolean manual) {
        long now = sp.level().getGameTime();
        SwordKey swordKey = new SwordKey(sp.getUUID(), target.getId());
        boolean wasAlive = target.isAlive();
        // Vanilla enchantment/effect math: Sharpness, Smite/Bane vs mob
        // type, Strength/Weakness, falling critical on manual swings
        // (auto swords never crit -- the player is not swinging).
        var strength = sp.getEffect(MobEffects.DAMAGE_BOOST);
        var weakness = sp.getEffect(MobEffects.WEAKNESS);
        boolean critical = manual && sp.fallDistance > 0.0f && !sp.onGround()
                && !sp.onClimbable() && !sp.isInWater() && !sp.isPassenger()
                && !sp.hasEffect(MobEffects.BLINDNESS) && !sp.isSprinting();
        float damage = Core.swordHitDamage(d.swordDamage(sword),
                PieceItems.enchantLevel(sword, Enchantments.SHARPNESS),
                PieceItems.enchantLevel(sword, Enchantments.SMITE),
                PieceItems.enchantLevel(sword, Enchantments.BANE_OF_ARTHROPODS),
                target.getMobType() == net.minecraft.world.entity.MobType.UNDEAD,
                target.getMobType() == net.minecraft.world.entity.MobType.ARTHROPOD,
                strength == null ? -1 : strength.getAmplifier(),
                weakness == null ? -1 : weakness.getAmplifier(),
                critical);
        // Hold the sword for the hit so Looting applies to kill drops.
        ItemStack heldBefore = sp.getMainHandItem();
        sp.setItemInHand(InteractionHand.MAIN_HAND, toolStack(sword));
        boolean hurt;
        try {
            hurt = target.hurt(sp.damageSources().playerAttack(sp), damage);
        } finally {
            sp.setItemInHand(InteractionHand.MAIN_HAND, heldBefore);
        }
        if (!hurt)
            return false; // invulnerable/blocked: no durability spent
        // No strike packet / cooldown here: both happened at swing
        // start in beginStrike; this is the blade connecting.
        sp.level().playSound(null, target.getX(), target.getY(), target.getZ(),
                SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 0.8f, 1.0f);
        if (sp.level() instanceof ServerLevel sl)
            sl.sendParticles(ParticleTypes.SWEEP_ATTACK,
                    target.getX(), target.getY() + target.getBbHeight() * 0.6,
                    target.getZ(), 1, 0, 0, 0, 0);
        int fire = PieceItems.enchantLevel(sword, Enchantments.FIRE_ASPECT);
        if (fire > 0 && target.isAlive()) target.setSecondsOnFire(4 * fire);
        // Knockback enchantment (vanilla applies it in Player.attack,
        // which direct hurt() bypasses): 0.5 strength per level.
        int knockback = PieceItems.enchantLevel(sword, Enchantments.KNOCKBACK);
        if (knockback > 0 && target.isAlive()) {
            double yaw = Math.toRadians(sp.getYRot());
            target.knockback(0.5 * knockback, Math.sin(yaw), -Math.cos(yaw));
        }
        // Sweeping Edge (vanilla Player.attack, which direct hurt()
        // bypasses): nearby living entities take 1 + ratio * damage
        // and a 0.4 knockback. It never applied at all before
        // (自迭代第8批). Auto sweeps obey the same category toggles
        // and hard exclusions as the primary hit, so a sweep cannot
        // bypass a toggled-off category; manual sweeps follow the
        // vanilla filter. No extra durability, no kill-card heal
        // for sweep kills (primary target only).
        int sweeping = PieceItems.enchantLevel(sword, Enchantments.SWEEPING_EDGE);
        if (sweeping > 0) {
            // Vanilla ratio level/(level+1); the EnchantmentHelper
            // variant reads the main hand, which no longer holds the
            // sword stack at this point.
            float sweepDamage = 1.0f
                    + (float) sweeping / (sweeping + 1) * damage;
            double yaw = Math.toRadians(sp.getYRot());
            for (LivingEntity other : sp.level().getEntitiesOfClass(LivingEntity.class,
                    target.getBoundingBox().inflate(1.0, 0.25, 1.0))) {
                if (other == sp || other == target || !other.isAlive()
                        || other.isSpectator() || sp.isAlliedTo(other)
                        || other instanceof net.minecraft.world.entity.decoration.ArmorStand
                        || other instanceof net.minecraftforge.common.util.FakePlayer
                        || sp.distanceToSqr(other) >= 9.0) continue;
                if (!manual && !autoTargetAllowed(sp, d, other)) continue;
                if (other.hurt(sp.damageSources().playerAttack(sp), sweepDamage))
                    other.knockback(0.4, Math.sin(yaw), -Math.cos(yaw));
            }
        }
        // ~0.5s between sword hits on one target (video), enforced by
        // timestamp because vanilla invulnerableTime alone allows
        // full-damage hits every tick once capped at 10.
        nextSwordHitTick.put(swordKey, now + 10);
        if (nextSwordHitTick.size() > 256)
            nextSwordHitTick.values().removeIf(t -> t <= now);
        if (target.invulnerableTime > 10) target.invulnerableTime = 10;
        spendDurability(d, sword);
        // Armor stands are furniture, not kills: a manual sword could
        // place-and-break them to farm killing-card heals and the
        // kill counter (auto already excludes them) (自迭代第8批).
        if (wasAlive && !target.isAlive()
                && !(target instanceof net.minecraft.world.entity.decoration.ArmorStand)) {
            d.totalKills++;
            float heal = d.killHealAmount();   // killing card (supplement)
            if (heal > 0) sp.heal(heal);
        }
        return true;
    }

    /** MANUAL sword: swings when the player attacks, never by itself. */
    @SubscribeEvent
    public void onAttackEntity(AttackEntityEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer sp) || fake(sp) || sp.isCreative()
                || sp.isSpectator() || !sp.isAlive()) return;
        if (!(e.getTarget() instanceof LivingEntity target) || !target.isAlive()) return;
        BackpackData d = PlayerData.get(sp);
        boolean hasSword = false;
        Piece best = null;
        int bestDamage = -1;
        Piece[] occ = null; // shared by all damage checks
        for (Piece sword : d.pieces) {
            if (!sword.inGrid || sword.kind != PieceKind.SWORD
                    || sword.mode == ToolMode.DISABLED) continue;
            // A broken sword can never swing, so it must not block
            // bare fists forever (a disabled sword already did not).
            if (Core.swordBlocksFist(sword.mode, sword.broken()))
                hasSword = true;
            if (!sword.broken() && sword.cooldown <= 0
                    && sword.mode == ToolMode.MANUAL) {
                if (occ == null) occ = d.occupancyArray();
                int dmg = d.swordDamage(sword, occ);
                if (best == null || dmg > bestDamage) {
                    best = sword; bestDamage = dmg;
                }
            }
        }
        if (best != null) {
            // Same delayed settle as auto: the swing starts now (the
            // tool lunges from in front of the player), damage lands
            // ATTACK_HIT_TICK ticks later if the target is still in
            // reach. The vanilla fist hit is cancelled either way.
            boolean started = beginStrike(sp, d, best, target, true);
            e.setCanceled(true);   // no extra vanilla fist damage
            // Swing start: strike packet + client-local cooldown, no
            // full sync (same as auto, 0.12.1 round2); hit syncs.
            if (started) PlayerData.saveDelayed(sp);
            return;
        }
        // Strict division: with a sword in the grid, bare-fist clicks do
        // not bypass its cooldown/mode. Without any sword, fists work.
        if (hasSword) e.setCanceled(true);
    }

    /** May the auto sword hit this entity at all (category toggle +
     *  hard exclusions)? Shared by target search and by the pending-hit
     *  settle re-check, so a target tamed/leashed/mounted or toggled
     *  off mid-swing is not hit when the blade arrives. Distance and
     *  line-of-sight are the callers' concern (search: 6 blocks + LOS;
     *  settle: 7 blocks, no LOS re-check). */
    private boolean autoTargetAllowed(ServerPlayer sp, BackpackData d, LivingEntity e) {
        if (e == sp || !e.isAlive() || e.isSpectator()) return false;
        if (e instanceof net.minecraft.world.entity.decoration.ArmorStand) return false;
        // Other mods' fake players are machines, not PvP targets:
        // they classified as TARGET_PLAYER and could be auto-attacked
        // (and farmed for killing-card heals) with the player toggle
        // on (自迭代第8批).
        if (e instanceof net.minecraftforge.common.util.FakePlayer) return false;
        if (e instanceof Player other
                && (!sp.canHarmPlayer(other) || other.getAbilities().invulnerable))
            return false;
        // Never attack the mount under you or an animal you leashed.
        if (e == sp.getVehicle()) return false;
        if (e instanceof net.minecraft.world.entity.Mob mob
                && mob.getLeashHolder() == sp) return false;
        // Your own tamed horse is a pet, never a target.
        if (e instanceof net.minecraft.world.entity.animal.horse.AbstractHorse horse
                && horse.isTamed() && sp.getUUID().equals(horse.getOwnerUUID()))
            return false;
        // The pet toggle is about other pets; never attack your own.
        if (e instanceof TamableAnimal t && sp.getUUID().equals(t.getOwnerUUID()))
            return false;
        // Villagers / wandering traders are never auto targets: they
        // fell into the neutral bucket (default ON) and the sword
        // murdered villages (0.12.1, supplement classification fix).
        if (e instanceof net.minecraft.world.entity.npc.AbstractVillager)
            return false;
        // Same supplement classification: trader llamas, allays and
        // snow golems are companions, not neutral-toggle targets.
        if (e instanceof net.minecraft.world.entity.animal.horse.TraderLlama
                || e instanceof net.minecraft.world.entity.animal.allay.Allay
                || e instanceof net.minecraft.world.entity.animal.SnowGolem)
            return false;
        int cat = category(e, sp);
        return cat != 0 && (d.autoTargetMask & cat) != 0;
    }

    /** Visible auto-attack targets, nearest first (capped: more
     *  swords than this cannot all swing in one search tick anyway,
     *  and line-of-sight is the expensive check). */
    private List<LivingEntity> findTargets(ServerPlayer sp, BackpackData d) {
        AABB box = sp.getBoundingBox().inflate(6.0, 6.0, 6.0);
        // Predicate filters inside the section scan; distance squared
        // computed once per candidate and reused by the sort
        // (comparator used to recompute it O(n log n) times).
        List<LivingEntity> candidates = new ArrayList<>();
        java.util.Map<Integer, Double> dist = new java.util.HashMap<>();
        for (LivingEntity e : sp.level().getEntitiesOfClass(
                LivingEntity.class, box, e -> autoTargetAllowed(sp, d, e))) {
            double ds = sp.distanceToSqr(e);
            if (ds > 36.0) continue; // 6-block reach cap
            dist.put(e.getId(), ds);
            candidates.add(e);
        }
        // Retaliate first (100条#49): mobs currently targeting the
        // player outrank nearer bystanders; creepers sort last so
        // the sword does not walk into the blast first.
        candidates.sort(Comparator
                .comparingInt((LivingEntity e) ->
                        e instanceof net.minecraft.world.entity.Mob m
                                && m.getTarget() == sp ? 0
                        : e instanceof net.minecraft.world.entity.monster.Creeper
                                ? 2 : 1)
                .thenComparingDouble(e -> dist.getOrDefault(e.getId(), 36.0)));
        List<LivingEntity> visible = new ArrayList<>();
        // Cap line-of-sight raycasts: in a mob farm the 6-block box
        // can hold 100+ candidates, and when the nearest are all
        // behind walls the old loop raycast every one of them every
        // 2 ticks. The nearest 32 are plenty to fill 8 visible
        // slots (自迭代第9批).
        int losChecked = 0;
        for (LivingEntity e : candidates) {
            if (visible.size() >= 8 || losChecked >= 32) break;
            losChecked++;
            if (sp.hasLineOfSight(e)) visible.add(e);
        }
        return visible;
    }

    private int category(LivingEntity e, ServerPlayer sp) {
        if (e instanceof Player) return Core.TARGET_PLAYER;
        if (e instanceof TamableAnimal t && t.isTame()) return Core.TARGET_PET;
        // Camels report isTamed() always; only an owned horse is a pet.
        if (e instanceof net.minecraft.world.entity.animal.horse.AbstractHorse h
                && h.isTamed() && h.getOwnerUUID() != null) return Core.TARGET_PET;
        // Piglins are neutral unless provoked (the brute is not);
        // llamas spit back when hurt; fish/squid are animals.
        if (e instanceof net.minecraft.world.entity.monster.piglin.PiglinBrute)
            return Core.TARGET_HOSTILE;
        // Cave spiders are always hostile, but they inherit Spider's
        // NeutralMob marker (daylight-neutral) and fell into the
        // neutral bucket below: with neutral off / hostile on the
        // auto sword ignored them in mineshafts (自迭代第8批).
        if (e instanceof net.minecraft.world.entity.monster.CaveSpider)
            return Core.TARGET_HOSTILE;
        // Bats are ambient animals, not neutral mobs: the fallback
        // below filed them under neutral, so the animal toggle did
        // not govern them (自迭代第8批).
        if (e instanceof net.minecraft.world.entity.ambient.Bat)
            return Core.TARGET_ANIMAL;
        if (e instanceof net.minecraft.world.entity.monster.piglin.AbstractPiglin)
            return Core.TARGET_NEUTRAL;
        if (e instanceof net.minecraft.world.entity.animal.horse.Llama)
            return Core.TARGET_NEUTRAL;
        if (e instanceof net.minecraft.world.entity.animal.Dolphin)
            return Core.TARGET_NEUTRAL;
        // Vanilla neutral mobs (enderman, piglin, wolf, bee...) are
        // governed by the neutral toggle, not hostile/animal.
        if (e instanceof net.minecraft.world.entity.NeutralMob) return Core.TARGET_NEUTRAL;
        if (e instanceof Enemy) return Core.TARGET_HOSTILE;
        // Fish/squid (dolphins already returned neutral above).
        if (e instanceof net.minecraft.world.entity.animal.WaterAnimal)
            return Core.TARGET_ANIMAL;
        if (e instanceof Animal) return Core.TARGET_ANIMAL;
        return Core.TARGET_NEUTRAL;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onJoin(EntityJoinLevelEvent e) {
        if (e.isCanceled()) return; // another mod vetoed the join: no routing
        if (e.getLevel().isClientSide()) return;
        if (!(e.getEntity() instanceof ItemEntity drop)) return;
        // Every item entity anywhere fires this; with no recent
        // breaks (the overwhelmingly common case) there is nothing
        // to bind to (自迭代第9批).
        if (lastBreak.isEmpty()) return;
        if (!(e.getLevel() instanceof net.minecraft.server.level.ServerLevel sl)) return;
        long now = sl.getGameTime();
        if (lastBreak.size() > 64)
            lastBreak.removeIf(lb -> lb.dimension.equals(sl.dimension())
                    && now - lb.tick > 10);
        // A drop with an owner is never a block drop (block drops have
        // no owner; player.drop sets one). Allowing owner == breaker
        // re-pouched items the breaker had just thrown away next to
        // the block, and retried pouch-overflow drops that had
        // already failed to fit (自迭代第5批).
        Entity owner = drop.getOwner();
        if (owner != null) return;
        // Bind to one specific break: same dimension, within 3 ticks,
        // spawned inside/adjacent to that exact block; nearest wins,
        // ties go to the most recent break.
        LastBreak best = null;
        double bestDist = Double.MAX_VALUE;
        for (LastBreak lb : lastBreak) {
            if (!lb.dimension.equals(sl.dimension())) continue;
            if (now - lb.tick > 3 || now < lb.tick) continue;
            double dx = drop.getX() - (lb.pos.getX() + 0.5);
            double dy = drop.getY() - (lb.pos.getY() + 0.5);
            double dz = drop.getZ() - (lb.pos.getZ() + 0.5);
            double dist = dx * dx + dy * dy + dz * dz;
            if (dist > 2.25) continue; // beyond the block's immediate shell
            if (dist < bestDist - 1.0e-9
                    || (Math.abs(dist - bestDist) <= 1.0e-9
                        && best != null && lb.tick > best.tick)) {
                bestDist = dist; best = lb;
            }
        }
        if (best != null
                && sl.getPlayerByUUID(best.player) instanceof ServerPlayer sp
                && !fake(sp) && !sp.isCreative() && !sp.isSpectator() && sp.isAlive()) {
            // Fully pouched: cancel the join itself. discard() at this
            // point leaves a client-visible ghost (see routeBlockDrop).
            if (Core.cancelDropJoin(routeBlockDrop(sp, best, drop) ? 0 : 1)) e.setCanceled(true);
        }
    }
}
