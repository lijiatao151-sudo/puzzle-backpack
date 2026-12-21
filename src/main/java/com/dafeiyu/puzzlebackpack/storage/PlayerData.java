package com.dafeiyu.puzzlebackpack.storage;

import com.dafeiyu.puzzlebackpack.core.Core.BackpackData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-player backpack state, cached server-side and persisted into the
 * player's persisted NBT so death / rejoin keep level and expansion.
 */
public final class PlayerData {
    public static final String KEY = "PuzzleBackpack";
    private static final Map<UUID, BackpackData> CACHE = new ConcurrentHashMap<>();

    private PlayerData() {}

    public static BackpackData get(ServerPlayer player) {
        return CACHE.computeIfAbsent(player.getUUID(), id -> {
            CompoundTag persisted = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
            BackpackData d = DataNbt.read(persisted.getCompound(KEY));
            if (!d.initialized) {
                d = BackpackData.createStarter(player.getUUID().getLeastSignificantBits());
                save(player, d);
            }
            return d;
        });
    }

    public static void save(ServerPlayer player, BackpackData d) {
        CompoundTag root = player.getPersistentData();
        CompoundTag persisted = root.getCompound(Player.PERSISTED_NBT_TAG);
        persisted.put(KEY, DataNbt.write(d));
        root.put(Player.PERSISTED_NBT_TAG, persisted);
    }

    public static void save(ServerPlayer player) {
        BackpackData d = CACHE.get(player.getUUID());
        if (d != null) save(player, d);
    }

    /** Death clone: copy persisted tag from the old body, drop stale cache. */
    public static void onClone(ServerPlayer original, ServerPlayer clone) {
        save(original);
        CompoundTag persisted = original.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        clone.getPersistentData().put(Player.PERSISTED_NBT_TAG, persisted.copy());
        CACHE.remove(clone.getUUID());
    }

    public static void onLogout(ServerPlayer player) {
        save(player);
        CACHE.remove(player.getUUID());
    }
}
