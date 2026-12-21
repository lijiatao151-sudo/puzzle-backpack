package com.dafeiyu.puzzlebackpack.client;

import com.dafeiyu.puzzlebackpack.core.Core;
import com.dafeiyu.puzzlebackpack.core.Core.Piece;
import com.dafeiyu.puzzlebackpack.network.OrbitEntry;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Orbiting tools (video: tools fly around the player and attack by
 * themselves). Every AUTO grid tool of every visible player orbits in
 * rings (8 per ring, outer rings wider/higher, slight bob, tangent
 * facing); MANUAL / DISABLED tools never orbit. Broken tools droop
 * low and slow (supplement design).
 *
 * Strike animation (0.9.0, purely client-side interpolation; the
 * server settles damage/breaks on its own ticks). Strikes run on
 * game time like the orbit itself, not the wall clock: pausing
 * (single player) or low TPS freezes/slows the swing together with
 * the server instead of the tool finishing and returning home while
 * the dig/hit is still pending (自迭代第3批):
 *  - mode 0 attack, duration Core.ATTACK_ANIM_TICKS*50 = 800ms in
 *    three phases: 0-45% accelerate out to the target (ease-out, the
 *    blade arrives as the server hit lands at ATTACK_HIT_TICK),
 *    45-60% hit pause with a fast tilt sweep and a small overshoot
 *    past the target, 60-100% return to the orbit slot (ease-in-out).
 *    Two afterimages trail the tool at t-70ms / t-140ms, drawn
 *    smaller from the same pose function.
 *  - mode 1 mining, duration = total dig ticks * 50: 250ms flight to
 *    a knock point on the player side of the block, then it stays
 *    there knocking (sin oscillation along the player->block axis,
 *    300ms period, 0.16 amplitude, tilt swinging with it) and returns
 *    over the last 250ms as the block breaks.
 *  - mode 2 cancel: fly back home over 250ms from the last rendered
 *    position (mining aborted/finished early), never snap.
 * Manual tools animate the same way from in front of the player
 * instead of an orbit slot. Strikes expire by their own duration.
 *
 * State comes from OrbitPacket broadcasts (sent only when a player's
 * AUTO tool list changes); the local player falls back to ClientData
 * before the first packet arrives.
 */
public final class OrbitClient {
    private OrbitClient() {}

    // Strike modes, mirroring ModNetwork.StrikePacket (kept as plain
    // ints here so the client never loads the network class).
    private static final int MODE_ATTACK = 0;
    private static final int MODE_MINING = 1;
    private static final int MODE_CANCEL = 2;
    private static final long CANCEL_MS = 250;
    private static final long[] AFTERIMAGE_LAGS = {70, 140};
    private static final float[] AFTERIMAGE_SCALES = {0.72f, 0.5f};
    private static long lastPruneTick = -1;
    private static final long MINING_FLIGHT_MS = 250;

    private static final class Strike {
        final double startTick;  // game tick (fractional at render) it began
        final int entityId;      // >=0: strike at entity
        final BlockPos block;    // non-null: knock at block
        final String itemId;     // manual tools do not orbit; render one-off
        final String tag;
        final int mode;
        final long durationMs;
        ItemStack stack;         // built once, not re-parsed every frame
        Vec3 lastPos;            // last rendered position (cancel origin)
        float lastTilt = 45.0f;
        Vec3 lastTarget;         // target point, kept if it dies mid-swing
        Vec3 fromPos;            // cancel only: where the return starts
        float fromTilt = 45.0f;
        Vec3 startPos;           // restart continuity: fly from here, not home
        Strike(double startTick, int entityId, BlockPos block, String itemId,
               String tag, int mode, long durationMs) {
            this.startTick = startTick;
            this.entityId = entityId; this.block = block;
            this.itemId = itemId; this.tag = tag;
            this.mode = mode;
            this.durationMs = Math.max(1, durationMs);
        }
        long elapsedMs(double tickFloat) {
            return Math.max(0, (long) ((tickFloat - startTick) * 50.0));
        }
        boolean expired(double tickFloat) { return elapsedMs(tickFloat) >= durationMs; }
    }

    /** Current game tick for strike starts (packet receipt); -1 when
     *  no level is loaded, which expires the strike at first render. */
    private static double currentTick() {
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.level != null ? mc.level.getGameTime() : -1;
    }

    /** One evaluated animation pose; focus is what the tool faces
     *  (null on the cancel return, keep the home facing). */
    private record Anim(Vec3 pos, float tilt, Vec3 focus) {}

    private static final Map<UUID, List<OrbitEntry>> ORBITS = new HashMap<>();
    /** Players whose orbit list is known (incl. known-empty). */
    private static final java.util.Set<UUID> KNOWN = new java.util.HashSet<>();
    private record StrikeKey(UUID player, int pieceId) {}
    private static final Map<StrikeKey, Strike> STRIKES = new HashMap<>();
    private static final java.util.Set<UUID> PRESENT = new java.util.HashSet<>();
    private static Object fallbackSource;
    private static List<OrbitEntry> fallbackEntries;

    public static void update(UUID player, List<OrbitEntry> entries) {
        KNOWN.add(player);
        if (entries == null || entries.isEmpty()) ORBITS.remove(player);
        else ORBITS.put(player, entries);
    }

    public static void strike(UUID player, int pieceId, int entityId, BlockPos block,
                              String itemId, String tag, int mode, int durationMs) {
        StrikeKey key = new StrikeKey(player, pieceId);
        double tick = currentTick();
        if (mode == MODE_CANCEL) {
            // Return from wherever the tool currently is. The cancel
            // packet carries no item, so keep the running strike's
            // identity (manual tools need it to render the return).
            Strike current = STRIKES.get(key);
            if (current == null || current.lastPos == null) {
                STRIKES.remove(key); // never left home: nothing to fly back
                return;
            }
            Strike back = new Strike(tick, -1, null, current.itemId, current.tag,
                    MODE_CANCEL, CANCEL_MS);
            back.fromPos = current.lastPos;
            back.fromTilt = current.lastTilt;
            back.lastPos = current.lastPos;
            back.stack = current.stack;
            STRIKES.put(key, back);
            return;
        }
        Strike next = new Strike(tick, entityId, block, itemId, tag, mode, durationMs);
        // Restart continuity: a fast-cooldown sword (effective
        // cooldown can be 4 ticks, swing animation 16) starts its
        // next swing mid-return, and a retargeted dig replaces the
        // knock -- fly out from where the tool currently is instead
        // of snapping back to the orbit slot first (自迭代第3批).
        Strike current = STRIKES.get(key);
        if (current != null && current.lastPos != null && !current.expired(tick)) {
            next.startPos = current.lastPos;
            next.lastPos = current.lastPos;
            next.lastTilt = current.lastTilt;
            next.stack = current.stack;
        }
        STRIKES.put(key, next);
    }

    /** Is any tool of this player mid-strike/dig/return right now?
     *  Drives hand-swing suppression (0.11.1): while a tool works,
     *  the player's own arm stays still. */
    public static boolean hasActiveStrike(UUID player) {
        double tick = currentTick();
        for (var e : STRIKES.entrySet())
            if (e.getKey().player().equals(player)
                    && !e.getValue().expired(tick))
                return true;
        return false;
    }

    public static void reset() {
        ORBITS.clear();
        KNOWN.clear();
        STRIKES.clear();
        fallbackSource = null;
        fallbackEntries = null;
    }

    private static List<OrbitEntry> entriesFor(Minecraft mc, Player player) {
        List<OrbitEntry> entries = ORBITS.get(player.getUUID());
        if (entries != null) return entries;
        if (player == mc.player && !KNOWN.contains(player.getUUID())
                && ClientData.get().initialized) {
            // Fallback before the first orbit packet (e.g. just logged
            // in). Cached by mirror identity: a sync replaces the whole
            // ClientData object, local ticks only move cooldowns.
            Object source = ClientData.get();
            if (fallbackSource != source) {
                List<OrbitEntry> local = new ArrayList<>();
                for (Piece p : ClientData.get().orbitTools())
                    local.add(new OrbitEntry(p.id, p.itemId, p.broken(), p.tag));
                fallbackSource = source;
                fallbackEntries = local;
            }
            return fallbackEntries;
        }
        return List.of();
    }

    public static void render(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        float partial = e.getPartialTick();
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        // Game time, not wall clock: pausing freezes orbit and strikes.
        double tickFloat = mc.level.getGameTime() + partial;
        double time = tickFloat / 20.0;
        PoseStack pose = e.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        boolean drew = false;

        // Bound client state to players still in this level: entries
        // for players who left the dimension/server must not pile up
        // until logout (the server resends on start-tracking/respawn).
        // 0.12.1 perf: membership pruning every 20 ticks, not every
        // frame (two retainAll + removeIf over hash sets at 144fps).
        long gameTick = mc.level.getGameTime();
        if (gameTick - lastPruneTick >= 20 || lastPruneTick < 0) {
            lastPruneTick = gameTick;
            PRESENT.clear(); // reused: no per-frame set allocation
            for (Player player : mc.level.players()) PRESENT.add(player.getUUID());
            ORBITS.keySet().retainAll(PRESENT);
            KNOWN.retainAll(PRESENT);
            // A long mining knock of a player who left must not resume
            // mid-air if they reappear inside its duration.
            STRIKES.keySet().removeIf(k -> !PRESENT.contains(k.player()));
        }

        for (Player player : mc.level.players()) {
            if (player.isSpectator() || player.isCreative() || !player.isAlive()) continue;
            if (player.distanceToSqr(mc.player) > 64 * 64) continue; // distance cull
            List<OrbitEntry> tools = entriesFor(mc, player);
            drew |= renderManualStrikes(mc, player, tools, partial, tickFloat, cam, pose, buffers);
            if (tools.isEmpty()) continue;
            double px = Mth.lerp(partial, player.xo, player.getX());
            double py = Mth.lerp(partial, player.yo, player.getY());
            double pz = Mth.lerp(partial, player.zo, player.getZ());
            int total = tools.size();
            // One light sample per player per frame shared by all their
            // orbiting tools (was: getLightColor + BlockPos per tool).
            int playerLight = LevelRenderer.getLightColor(mc.level,
                    BlockPos.containing(px, py + 1.0, pz));

            for (int i = 0; i < total; i++) {
                OrbitEntry entry = tools.get(i);
                int ring = Core.orbitRing(i);
                int slot = Core.orbitSlotInRing(i);
                int ringCount = Math.max(1, Core.orbitRingCount(total, ring));
                double angle = Core.orbitAngle(time, ring, slot, ringCount, entry.broken);
                double radius = Core.orbitToolRadius(ring, entry.broken,
                        player == mc.player
                                && mc.options.getCameraType().isFirstPerson());
                double height = Core.orbitToolHeight(ring, i, time, entry.broken);
                Vec3 home = new Vec3(px + Math.cos(angle) * radius,
                        py + height, pz + Math.sin(angle) * radius);
                float yaw = (float) -Math.toDegrees(angle);
                float tilt = Core.orbitTilt(entry.broken);
                Vec3 pos = home;

                // Strike animation overrides the orbit slot until it
                // expires. A tool that breaks mid-swing/dig (durability
                // is spent at the hit/break, before the return phase)
                // finishes its return first and only then droops --
                // snapping straight to the droop slot read as a
                // teleport (自迭代第3批). No new strike can start on a
                // broken tool, so this only completes in-flight ones.
                StrikeKey strikeKey = new StrikeKey(player.getUUID(), entry.pieceId);
                Strike strike = STRIKES.get(strikeKey);
                Anim anim = null;
                long elapsed = 0;
                if (strike != null) {
                    elapsed = strike.elapsedMs(tickFloat);
                    if (elapsed >= strike.durationMs) {
                        STRIKES.remove(strikeKey);
                        strike = null;
                    } else {
                        anim = strikeAnim(mc, player, strike, home, partial, elapsed);
                        if (anim != null) {
                            pos = anim.pos();
                            tilt = anim.tilt();
                            if (anim.focus() != null) yaw = yawToward(pos, anim.focus(), yaw);
                            strike.lastPos = pos;
                            strike.lastTilt = tilt;
                        }
                    }
                }

                if (entry.stack == null)
                    entry.stack = com.dafeiyu.puzzlebackpack.util.PieceItems
                            .stackOf(entry.itemId, 1, entry.tag);
                if (entry.stack.isEmpty()) continue;
                float scale = Core.orbitScale(total, ring);
                drew |= drawTool(mc, entry.stack, pos, yaw, tilt, scale, cam, pose, buffers, playerLight);
                // Attack afterimages: the same pose 70/140ms ago,
                // smaller, so the swing reads as a fast arc.
                if (anim != null && strike != null && strike.mode == MODE_ATTACK) {
                    drew |= drawAfterimages(mc, player, strike, entry.stack, home,
                            partial, elapsed, scale, cam, pose, buffers);
                }
            }
        }
        if (drew) buffers.endBatch();
        // Prune expired strikes every frame, each by its own duration
        // (manual strikes and strikes of culled players are not
        // removed by the orbit loop above).
        if (!STRIKES.isEmpty()) STRIKES.values().removeIf(s -> s.expired(tickFloat));
    }

    /** Manual tools do not orbit, but their strike still animates
     *  once, out from in front of the player and back. */
    private static boolean renderManualStrikes(Minecraft mc, Player player,
                                               List<OrbitEntry> orbiting, float partial,
                                               double tickFloat, Vec3 cam, PoseStack pose,
                                               MultiBufferSource.BufferSource buffers) {
        if (STRIKES.isEmpty()) return false; // no scan, no Vec3 (round2)
        boolean drew = false;
        Vec3 home = null; // lazy: only if a manual strike exists
        for (Map.Entry<StrikeKey, Strike> en : STRIKES.entrySet()) {
            if (!en.getKey().player().equals(player.getUUID())) continue;
            int pieceId = en.getKey().pieceId();
            boolean isOrbiting = false;
            for (OrbitEntry e : orbiting) if (e.pieceId == pieceId) { isOrbiting = true; break; }
            if (isOrbiting) continue; // orbit loop already animates it
            Strike strike = en.getValue();
            if (strike.itemId == null || strike.itemId.isEmpty()) continue;
            long elapsed = strike.elapsedMs(tickFloat);
            if (elapsed >= strike.durationMs) continue; // pruned after render
            if (home == null) home = manualHome(player, partial);
            Anim anim = strikeAnim(mc, player, strike, home, partial, elapsed);
            if (anim == null) continue;
            if (strike.stack == null)
                strike.stack = com.dafeiyu.puzzlebackpack.util.PieceItems
                        .stackOf(strike.itemId, 1, strike.tag);
            if (strike.stack.isEmpty()) continue;
            Vec3 pos = anim.pos();
            float yaw = anim.focus() != null
                    ? yawToward(pos, anim.focus(), player.getYRot())
                    : player.getYRot();
            strike.lastPos = pos;
            strike.lastTilt = anim.tilt();
            drew |= drawTool(mc, strike.stack, pos, yaw, anim.tilt(), 0.7f,
                    cam, pose, buffers);
            if (strike.mode == MODE_ATTACK)
                drew |= drawAfterimages(mc, player, strike, strike.stack, home,
                        partial, elapsed, 0.7f, cam, pose, buffers);
        }
        return drew;
    }

    /** Where a manual tool's strike starts/ends: just in front of the
     *  player's chest, along their facing. */
    private static Vec3 manualHome(Player player, float partial) {
        double x = Mth.lerp(partial, player.xo, player.getX());
        double y = Mth.lerp(partial, player.yo, player.getY()) + 1.2;
        double z = Mth.lerp(partial, player.zo, player.getZ());
        double yaw = Math.toRadians(player.getYRot());
        return new Vec3(x - Math.sin(yaw) * 0.7, y, z + Math.cos(yaw) * 0.7);
    }

    private static boolean drawAfterimages(Minecraft mc, Player player, Strike strike,
                                           ItemStack stack, Vec3 home, float partial,
                                           long elapsed, float scale, Vec3 cam,
                                           PoseStack pose,
                                           MultiBufferSource.BufferSource buffers) {
        boolean drew = false;
        // Older = smaller. Poses come from the same strikeAnim the
        // tool itself used, evaluated at t-70ms / t-140ms.
        // static constants: these arrays were allocated per strike
        // per frame (0.12.1 perf)
        long[] lags = AFTERIMAGE_LAGS;
        float[] scales = AFTERIMAGE_SCALES;
        for (int i = 0; i < lags.length; i++) {
            long ghostElapsed = elapsed - lags[i];
            if (ghostElapsed < 0) continue;
            Anim ghost = strikeAnim(mc, player, strike, home, partial, ghostElapsed);
            if (ghost == null) continue;
            float yaw = ghost.focus() != null
                    ? yawToward(ghost.pos(), ghost.focus(), player.getYRot())
                    : player.getYRot();
            drew |= drawTool(mc, stack, ghost.pos(), yaw, ghost.tilt(),
                    scale * scales[i], cam, pose, buffers);
        }
        return drew;
    }

    private static boolean drawTool(Minecraft mc, ItemStack stack, Vec3 pos,
                                    float yaw, float tilt, float scale, Vec3 cam,
                                    PoseStack pose,
                                    MultiBufferSource.BufferSource buffers) {
        return drawTool(mc, stack, pos, yaw, tilt, scale, cam, pose, buffers, -1);
    }
    private static boolean drawTool(Minecraft mc, ItemStack stack, Vec3 pos,
                                    float yaw, float tilt, float scale, Vec3 cam,
                                    PoseStack pose,
                                    MultiBufferSource.BufferSource buffers, int light) {
        if (light < 0)
            light = LevelRenderer.getLightColor(mc.level, BlockPos.containing(pos));
        pose.pushPose();
        pose.translate(pos.x - cam.x, pos.y - cam.y, pos.z - cam.z);
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        pose.mulPose(Axis.ZP.rotationDegrees(tilt));
        pose.scale(scale, scale, scale);
        mc.getItemRenderer().renderStatic(stack,
                ItemDisplayContext.GROUND, light,
                OverlayTexture.NO_OVERLAY, pose, buffers, mc.level, 0);
        pose.popPose();
        return true;
    }

    private static float yawToward(Vec3 from, Vec3 to, float fallback) {
        double dx = to.x - from.x, dz = to.z - from.z;
        if (dx * dx + dz * dz <= 1.0e-4) return fallback;
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : v > 1 ? 1 : v;
    }

    private static double easeOutCubic(double t) {
        double u = 1.0 - clamp01(t);
        return 1.0 - u * u * u;
    }

    private static double easeInOut(double t) {
        t = clamp01(t);
        return t * t * (3 - 2 * t); // smoothstep
    }

    /**
     * Evaluate a strike's pose elapsedMs into its animation. home is
     * the orbit slot (auto) or player-front point (manual) for this
     * frame, so returns track the moving player. Returns null when
     * there is nothing sensible to draw (target never seen).
     */
    private static Anim strikeAnim(Minecraft mc, Player player, Strike s, Vec3 home,
                                   float partial, long elapsedMs) {
        if (s.mode == MODE_CANCEL) {
            if (s.fromPos == null) return null;
            double f = easeInOut(elapsedMs / (double) s.durationMs);
            return new Anim(s.fromPos.lerp(home, f),
                    (float) (s.fromTilt + (45.0 - s.fromTilt) * f), null);
        }
        Vec3 target = strikeTarget(mc, s, partial);
        if (target == null) return null;
        if (s.mode == MODE_MINING) return miningAnim(player, s, home, partial, elapsedMs, target);
        return attackAnim(s, home, elapsedMs, target);
    }

    /** Attack: 0-45% fly out (ease-out, arrives as the server hit
     *  lands), 45-60% hit pause + tilt sweep + small overshoot,
     *  60-100% return home (ease-in-out). */
    private static Anim attackAnim(Strike s, Vec3 home, long elapsedMs, Vec3 target) {
        double t = clamp01(elapsedMs / (double) s.durationMs);
        // Fly out from the restart position when the previous swing
        // was still returning, else from the orbit slot.
        Vec3 from = s.startPos != null ? s.startPos : home;
        if (t < 0.45) {
            double f = easeOutCubic(t / 0.45);
            return new Anim(from.lerp(target, f),
                    (float) (45.0 + 55.0 * f), target);
        }
        if (t < 0.60) {
            double u = (t - 0.45) / 0.15;
            // Overshoot a little past the target and settle back,
            // tilt sweeping fast through the hit.
            Vec3 dir = target.subtract(from);
            double len = dir.length();
            Vec3 pos = len > 1.0e-4
                    ? target.add(dir.scale(Math.sin(Math.PI * u) * 0.35 / len))
                    : target;
            return new Anim(pos, (float) (100.0 - 90.0 * easeOutCubic(u)), target);
        }
        double f = easeInOut((t - 0.60) / 0.40);
        return new Anim(target.lerp(home, f),
                (float) (10.0 + 35.0 * f), target);
    }

    /** Mining: 250ms flight to the knock point (block centre shifted
     *  0.55 toward the player), sustained knocking there (300ms sin
     *  oscillation along the player->block axis, amplitude 0.16, tilt
     *  swinging), return over the final 250ms. The knock pose is
     *  evaluated for every elapsed value and the flight/return phases
     *  blend home<->knock pose, so there is no snap at the seams. */
    private static Anim miningAnim(Player player, Strike s, Vec3 home, float partial,
                                   long elapsedMs, Vec3 blockCenter) {
        Vec3 chest = new Vec3(
                Mth.lerp(partial, player.xo, player.getX()),
                Mth.lerp(partial, player.yo, player.getY()) + 1.2,
                Mth.lerp(partial, player.zo, player.getZ()));
        Vec3 toPlayer = chest.subtract(blockCenter);
        double len = toPlayer.length();
        Vec3 axis = len > 1.0e-4 ? toPlayer.scale(1.0 / len) : new Vec3(0, 0, 1);
        Vec3 knockPoint = blockCenter.add(axis.scale(0.55));
        // Knock oscillation along player->block (-axis): the tool
        // lunges into the block face and recoils, tilt with it. The
        // lunge peaks on the server's 300ms knock sound/particle
        // grid (Core.miningKnockPhase, 自迭代第3批).
        Vec3 knockPos = knockPoint.add(axis.scale(-Core.miningKnockOffset(elapsedMs)));
        float knockTilt = Core.miningKnockTilt(elapsedMs);

        if (elapsedMs < MINING_FLIGHT_MS) {
            double f = easeOutCubic(elapsedMs / (double) MINING_FLIGHT_MS);
            Vec3 from = s.startPos != null ? s.startPos : home;
            return new Anim(from.lerp(knockPos, f),
                    (float) (45.0 + (knockTilt - 45.0) * f), blockCenter);
        }
        long returnStart = s.durationMs - MINING_FLIGHT_MS;
        if (elapsedMs > returnStart && returnStart > MINING_FLIGHT_MS) {
            double f = easeInOut((elapsedMs - returnStart) / (double) MINING_FLIGHT_MS);
            return new Anim(knockPos.lerp(home, f),
                    (float) (knockTilt + (45.0 - knockTilt) * f), blockCenter);
        }
        return new Anim(knockPos, knockTilt, blockCenter);
    }

    private static Vec3 strikeTarget(Minecraft mc, Strike strike, float partial) {
        if (strike.block != null) return Vec3.atCenterOf(strike.block);
        Entity target = mc.level.getEntity(strike.entityId);
        if (target == null || !target.isAlive())
            return strike.lastTarget; // died mid-swing: finish the arc there
        double x = Mth.lerp(partial, target.xo, target.getX());
        double y = Mth.lerp(partial, target.yo, target.getY())
                + target.getBbHeight() * 0.6;
        double z = Mth.lerp(partial, target.zo, target.getZ());
        strike.lastTarget = new Vec3(x, y, z);
        return strike.lastTarget;
    }
}
