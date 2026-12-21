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
 * low and slow (supplement design). On a strike packet the tool lunges
 * from its orbit slot to the target/block and back over ~0.36s
 * (client-side interpolation only; server logic is untouched).
 *
 * State comes from OrbitPacket broadcasts (sent only when a player's
 * AUTO tool list changes); the local player falls back to ClientData
 * before the first packet arrives.
 */
public final class OrbitClient {
    private OrbitClient() {}

    private static final class Strike {
        final long startMs;
        final int entityId;      // >=0: lunge at entity
        final BlockPos block;    // non-null: lunge at block
        final String itemId;     // manual tools do not orbit; render one-off
        final String tag;
        ItemStack stack;         // built once, not re-parsed every frame
        Strike(int entityId, BlockPos block, String itemId, String tag) {
            this.startMs = System.currentTimeMillis();
            this.entityId = entityId; this.block = block;
            this.itemId = itemId; this.tag = tag;
        }
    }

    private static final long STRIKE_MS = 360;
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
                              String itemId, String tag) {
        STRIKES.put(new StrikeKey(player, pieceId),
                new Strike(entityId, block, itemId, tag));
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
        // Game time, not wall clock: pausing freezes the orbit.
        double time = (mc.level.getGameTime() + partial) / 20.0;
        PoseStack pose = e.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        boolean drew = false;

        // Bound client state to players still in this level: entries
        // for players who left the dimension/server must not pile up
        // until logout (the server resends on start-tracking/respawn).
        PRESENT.clear(); // reused: no per-frame set allocation
        for (Player player : mc.level.players()) PRESENT.add(player.getUUID());
        ORBITS.keySet().retainAll(PRESENT);
        KNOWN.retainAll(PRESENT);

        for (Player player : mc.level.players()) {
            if (player.isSpectator() || player.isCreative() || !player.isAlive()) continue;
            if (player.distanceToSqr(mc.player) > 64 * 64) continue; // distance cull
            List<OrbitEntry> tools = entriesFor(mc, player);
            drew |= renderManualStrikes(mc, player, tools, partial, cam, pose, buffers);
            if (tools.isEmpty()) continue;
            double px = Mth.lerp(partial, player.xo, player.getX());
            double py = Mth.lerp(partial, player.yo, player.getY());
            double pz = Mth.lerp(partial, player.zo, player.getZ());
            int total = tools.size();

            for (int i = 0; i < total; i++) {
                OrbitEntry entry = tools.get(i);
                int ring = Core.orbitRing(i);
                int slot = Core.orbitSlotInRing(i);
                int ringCount = Math.max(1, Core.orbitRingCount(total, ring));
                // Outer rings counter-rotate slowly for a layered look.
                double speed = (ring % 2 == 0 ? 2.2 : -1.7) / (1.0 + ring * 0.25);
                if (entry.broken) speed *= 0.35;
                double angle = time * speed + slot * (Math.PI * 2 / ringCount)
                        + ring * 0.6;
                double radius = Core.orbitRadius(ring) * (entry.broken ? 0.8 : 1.0);
                if (player == mc.player && mc.options.getCameraType().isFirstPerson())
                    radius *= 0.85; // keep tools out of the crosshair
                double height = Core.orbitHeight(ring)
                        + Math.sin(time * 3.0 + i * 1.3) * 0.1
                        - (entry.broken ? 0.55 : 0.0);
                Vec3 pos = new Vec3(px + Math.cos(angle) * radius,
                        py + height, pz + Math.sin(angle) * radius);
                float yaw = (float) -Math.toDegrees(angle);
                float tilt = entry.broken ? 105.0f : 45.0f;

                // Strike lunge: out to the target and back, eased.
                StrikeKey strikeKey = new StrikeKey(player.getUUID(), entry.pieceId);
                Strike strike = STRIKES.get(strikeKey);
                if (strike != null && !entry.broken) {
                    double t = (System.currentTimeMillis() - strike.startMs)
                            / (double) STRIKE_MS;
                    if (t >= 1.0) {
                        STRIKES.remove(strikeKey);
                    } else {
                        Vec3 target = strikeTarget(mc, strike, partial);
                        if (target != null) {
                            double f = Math.sin(Math.PI * t);
                            f = f * f * (3 - 2 * f); // smoothstep
                            pos = pos.lerp(target, f * 0.92);
                            double dx = target.x - pos.x, dz = target.z - pos.z;
                            if (dx * dx + dz * dz > 1.0e-4)
                                yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                            tilt = 45.0f + (float) (f * 55.0);
                        }
                    }
                }

                if (entry.stack == null)
                    entry.stack = com.dafeiyu.puzzlebackpack.util.PieceItems
                            .stackOf(entry.itemId, 1, entry.tag);
                if (entry.stack.isEmpty()) continue;
                int light = LevelRenderer.getLightColor(mc.level,
                        BlockPos.containing(pos));
                float scale = Core.orbitScale(total, ring);
                pose.pushPose();
                pose.translate(pos.x - cam.x, pos.y - cam.y, pos.z - cam.z);
                pose.mulPose(Axis.YP.rotationDegrees(yaw));
                pose.mulPose(Axis.ZP.rotationDegrees(tilt));
                pose.scale(scale, scale, scale);
                mc.getItemRenderer().renderStatic(entry.stack,
                        ItemDisplayContext.GROUND, light,
                        OverlayTexture.NO_OVERLAY, pose, buffers, mc.level, 0);
                pose.popPose();
                drew = true;
            }
        }
        if (drew) buffers.endBatch();
        // Prune expired strikes every frame (manual strikes and strikes
        // of players who left are not removed by the orbit loop).
        long now = System.currentTimeMillis();
        STRIKES.values().removeIf(s -> now - s.startMs > STRIKE_MS);
    }

    /** Manual tools do not orbit, but their hit still lunges once. */
    private static boolean renderManualStrikes(Minecraft mc, Player player,
                                               List<OrbitEntry> orbiting, float partial,
                                               Vec3 cam, PoseStack pose,
                                               MultiBufferSource.BufferSource buffers) {
        boolean drew = false;
        for (Map.Entry<StrikeKey, Strike> en : STRIKES.entrySet()) {
            if (!en.getKey().player().equals(player.getUUID())) continue;
            int pieceId = en.getKey().pieceId();
            boolean isOrbiting = false;
            for (OrbitEntry e : orbiting) if (e.pieceId == pieceId) { isOrbiting = true; break; }
            if (isOrbiting) continue; // orbit loop already animates it
            Strike strike = en.getValue();
            if (strike.itemId == null || strike.itemId.isEmpty()) continue;
            double t = (System.currentTimeMillis() - strike.startMs) / (double) STRIKE_MS;
            if (t >= 1.0) continue;
            Vec3 target = strikeTarget(mc, strike, partial);
            if (target == null) continue;
            Vec3 from = new Vec3(
                    Mth.lerp(partial, player.xo, player.getX()),
                    Mth.lerp(partial, player.yo, player.getY()) + 1.2,
                    Mth.lerp(partial, player.zo, player.getZ()));
            double f = Math.sin(Math.PI * t);
            f = f * f * (3 - 2 * f);
            Vec3 pos = from.lerp(target, f * 0.92);
            if (strike.stack == null)
                strike.stack = com.dafeiyu.puzzlebackpack.util.PieceItems
                        .stackOf(strike.itemId, 1, strike.tag);
            ItemStack stack = strike.stack;
            if (stack.isEmpty()) continue;
            int light = LevelRenderer.getLightColor(mc.level, BlockPos.containing(pos));
            pose.pushPose();
            pose.translate(pos.x - cam.x, pos.y - cam.y, pos.z - cam.z);
            double dx = target.x - pos.x, dz = target.z - pos.z;
            if (dx * dx + dz * dz > 1.0e-4)
                pose.mulPose(Axis.YP.rotationDegrees(
                        (float) Math.toDegrees(Math.atan2(-dx, dz))));
            pose.mulPose(Axis.ZP.rotationDegrees(45.0f + (float) (f * 55.0)));
            pose.scale(0.7f, 0.7f, 0.7f);
            mc.getItemRenderer().renderStatic(stack, ItemDisplayContext.GROUND,
                    light, OverlayTexture.NO_OVERLAY, pose, buffers, mc.level, 0);
            pose.popPose();
            drew = true;
        }
        return drew;
    }

    private static Vec3 strikeTarget(Minecraft mc, Strike strike, float partial) {
        if (strike.block != null) return Vec3.atCenterOf(strike.block);
        Entity target = mc.level.getEntity(strike.entityId);
        if (target == null || !target.isAlive()) return null;
        double x = Mth.lerp(partial, target.xo, target.getX());
        double y = Mth.lerp(partial, target.yo, target.getY())
                + target.getBbHeight() * 0.6;
        double z = Mth.lerp(partial, target.zo, target.getZ());
        return new Vec3(x, y, z);
    }
}
