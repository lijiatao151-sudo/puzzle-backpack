package com.dafeiyu.puzzlebackpack.client;

import com.dafeiyu.puzzlebackpack.core.Core;
import com.dafeiyu.puzzlebackpack.core.Core.Piece;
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

    public static final class Entry {
        public final int pieceId;
        public final String itemId;
        public final boolean broken;
        ItemStack stack; // lazily built render stack
        public Entry(int pieceId, String itemId, boolean broken) {
            this.pieceId = pieceId; this.itemId = itemId; this.broken = broken;
        }
    }

    private static final class Strike {
        final long startMs;
        final int entityId;      // >=0: lunge at entity
        final BlockPos block;    // non-null: lunge at block
        Strike(int entityId, BlockPos block) {
            this.startMs = System.currentTimeMillis();
            this.entityId = entityId; this.block = block;
        }
    }

    private static final long STRIKE_MS = 360;
    private static final Map<UUID, List<Entry>> ORBITS = new HashMap<>();
    private static final Map<String, Strike> STRIKES = new HashMap<>();

    public static void update(UUID player, List<Entry> entries) {
        if (entries == null || entries.isEmpty()) ORBITS.remove(player);
        else ORBITS.put(player, entries);
    }

    public static void strike(UUID player, int pieceId, int entityId, BlockPos block) {
        STRIKES.put(player + ":" + pieceId, new Strike(entityId, block));
    }

    public static void reset() {
        ORBITS.clear();
        STRIKES.clear();
    }

    private static List<Entry> entriesFor(Minecraft mc, Player player) {
        List<Entry> entries = ORBITS.get(player.getUUID());
        if (entries != null) return entries;
        if (player == mc.player && ClientData.get().initialized) {
            // Fallback before the first orbit packet (e.g. just logged in).
            List<Entry> local = new ArrayList<>();
            for (Piece p : ClientData.get().orbitTools())
                local.add(new Entry(p.id, p.itemId, p.broken()));
            return local;
        }
        return List.of();
    }

    public static void render(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        float partial = e.getPartialTick();
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        double time = System.currentTimeMillis() / 1000.0;
        PoseStack pose = e.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        boolean drew = false;

        for (Player player : mc.level.players()) {
            if (player.isSpectator() || !player.isAlive()) continue;
            if (player == mc.player && player.isCreative()) continue;
            List<Entry> tools = entriesFor(mc, player);
            if (tools.isEmpty()) continue;
            double px = Mth.lerp(partial, player.xo, player.getX());
            double py = Mth.lerp(partial, player.yo, player.getY());
            double pz = Mth.lerp(partial, player.zo, player.getZ());
            int total = tools.size();

            for (int i = 0; i < total; i++) {
                Entry entry = tools.get(i);
                int ring = Core.orbitRing(i);
                int slot = Core.orbitSlotInRing(i);
                int ringCount = Math.max(1, Core.orbitRingCount(total, ring));
                // Outer rings counter-rotate slowly for a layered look.
                double speed = (ring % 2 == 0 ? 2.2 : -1.7) / (1.0 + ring * 0.25);
                if (entry.broken) speed *= 0.35;
                double angle = time * speed + slot * (Math.PI * 2 / ringCount)
                        + ring * 0.6;
                double radius = Core.orbitRadius(ring) * (entry.broken ? 0.8 : 1.0);
                double height = Core.orbitHeight(ring)
                        + Math.sin(time * 3.0 + i * 1.3) * 0.1
                        - (entry.broken ? 0.55 : 0.0);
                Vec3 pos = new Vec3(px + Math.cos(angle) * radius,
                        py + height, pz + Math.sin(angle) * radius);
                float yaw = (float) -Math.toDegrees(angle);
                float tilt = entry.broken ? 105.0f : 45.0f;

                // Strike lunge: out to the target and back, eased.
                Strike strike = STRIKES.get(player.getUUID() + ":" + entry.pieceId);
                if (strike != null && !entry.broken) {
                    double t = (System.currentTimeMillis() - strike.startMs)
                            / (double) STRIKE_MS;
                    if (t >= 1.0) {
                        STRIKES.remove(player.getUUID() + ":" + entry.pieceId);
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
                            .stackOf(entry.itemId, 1);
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
        // Prune stale strikes occasionally.
        if (STRIKES.size() > 64) {
            long now = System.currentTimeMillis();
            STRIKES.values().removeIf(s -> now - s.startMs > STRIKE_MS * 4);
        }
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
