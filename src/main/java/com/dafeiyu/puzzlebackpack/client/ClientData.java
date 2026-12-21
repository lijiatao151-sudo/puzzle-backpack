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
}
