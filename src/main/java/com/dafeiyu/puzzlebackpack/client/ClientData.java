package com.dafeiyu.puzzlebackpack.client;

import com.dafeiyu.puzzlebackpack.core.Core.BackpackData;
import com.dafeiyu.puzzlebackpack.storage.DataNbt;
import net.minecraft.nbt.CompoundTag;

/** Client-side mirror of the server backpack state (for rendering). */
public final class ClientData {
    private static BackpackData data = new BackpackData();
    private static int lastSeq = -1;
    private static long lastResyncRequestMs = 0;
    private ClientData() {}
    public static BackpackData get() { return data; }
    public static void update(CompoundTag tag) {
        if (tag != null) data = DataNbt.read(tag);
    }
    /** Sequenced sync (100条#16): returns true when a gap was seen
     *  and a full resync should be requested (throttled to 1/s).
     *  The packet itself is always applied -- it is full state. */
    public static boolean update(int seq, CompoundTag tag) {
        boolean gap = lastSeq >= 0 && seq != lastSeq + 1;
        lastSeq = seq;
        update(tag);
        if (!gap) return false;
        long now = System.currentTimeMillis();
        if (now - lastResyncRequestMs < 1000) return false;
        lastResyncRequestMs = now;
        return true;
    }
    /** Forget everything on logout so a new server never shows stale HUD. */
    public static void reset() {
        data = new BackpackData();
        lastSeq = -1;
    }
    /**
     * Tick cooldowns locally between server syncs so HUD bars stay smooth
     * without a sync packet every few ticks; the server copy overwrites
     * this mirror on every sync and stays authoritative.
     */
    public static void tickLocal() {
        if (data.initialized) data.tickCooldowns();
    }
    /**
     * Own tool started a swing/dig: set its cooldown locally so the
     * HUD bar starts immediately without a full sync packet per
     * swing (0.12.1 perf). Server remains authoritative; the hit /
     * break sync overwrites this mirror.
     */
    public static void onOwnStrike(int pieceId) {
        if (!data.initialized) return;
        for (var p : data.pieces)
            if (p.id == pieceId && p.inGrid && p.isTool()) {
                p.cooldown = data.effectiveCooldown(p);
                return;
            }
    }
}
