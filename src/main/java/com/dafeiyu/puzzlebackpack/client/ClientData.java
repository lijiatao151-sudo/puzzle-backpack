package com.dafeiyu.puzzlebackpack.client;

import com.dafeiyu.puzzlebackpack.core.Core.BackpackData;
import com.dafeiyu.puzzlebackpack.storage.DataNbt;
import net.minecraft.nbt.CompoundTag;

/** Client-side mirror of the server backpack state (for rendering). */
public final class ClientData {
    private static BackpackData data = new BackpackData();
    private ClientData() {}
    public static BackpackData get() { return data; }
    public static void update(CompoundTag tag) {
        if (tag != null) data = DataNbt.read(tag);
    }
    /** Forget everything on logout so a new server never shows stale HUD. */
    public static void reset() { data = new BackpackData(); }
    /**
     * Tick cooldowns locally between server syncs so HUD bars stay smooth
     * without a sync packet every few ticks; the server copy overwrites
     * this mirror on every sync and stays authoritative.
     */
    public static void tickLocal() {
        if (data.initialized) data.tickCooldowns();
    }
}
