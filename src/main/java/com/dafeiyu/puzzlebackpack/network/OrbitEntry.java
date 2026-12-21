package com.dafeiyu.puzzlebackpack.network;

import net.minecraft.world.item.ItemStack;

/** One orbiting tool as synced to clients (common DTO, no client classes). */
public final class OrbitEntry {
    public final int pieceId;
    public final String itemId;
    public final boolean broken;
    public final String tag; // item NBT (enchant glint)
    public ItemStack stack;  // lazily built render stack (client only)
    public OrbitEntry(int pieceId, String itemId, boolean broken, String tag) {
        this.pieceId = pieceId; this.itemId = itemId; this.broken = broken;
        this.tag = tag == null ? "" : tag;
    }
}
