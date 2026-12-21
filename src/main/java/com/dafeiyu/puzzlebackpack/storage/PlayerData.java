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

    /**
     * Fresh offer seed. Never derive it from the player UUID: UUIDs are
     * public in multiplayer (and known to the owner), so a UUID-derived
     * seed makes every future upgrade offer predictable even though
     * the seed itself is stripped from sync packets.
     */
    public static long newOfferSeed() {
        return new java.security.SecureRandom().nextLong();
    }

    /** Pre-fix saves seeded offers with the UUID's low bits. */
    public static boolean isPredictableSeed(long seed, UUID playerId) {
        return playerId != null && seed == playerId.getLeastSignificantBits();
    }

    public static BackpackData get(ServerPlayer player) {
        return CACHE.computeIfAbsent(player.getUUID(), id -> {
            CompoundTag persisted = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
            CompoundTag saved = persisted.getCompound(KEY);
            // Substantive saved data with a lost Initialized flag is
            // repaired, never overwritten by a starter board. Any of
            // our own keys counts (a level-1 player whose only progress
            // is pouch/building/pending state is still substantive);
            // re-read with the flag set so the starter-cell top-up and
            // offer issuing inside DataNbt.read also run.
            if (!saved.getBoolean("Initialized") && !saved.isEmpty()
                    && (saved.contains("Pieces") || saved.contains("Pouch")
                        || saved.contains("Version")
                        || saved.getInt("Level") > 1
                        || saved.getInt("Pending") > 0
                        || saved.getInt("BuildingCount") > 0
                        || saved.getLong("UnlockedMask") != 0)) {
                saved.putBoolean("Initialized", true);
            }
            BackpackData d = DataNbt.read(saved);
            if (!d.initialized) {
                d = BackpackData.createStarter(newOfferSeed());
                save(player, d);
            } else if (isPredictableSeed(d.offerSeed, player.getUUID())) {
                // Rotate a legacy UUID-derived seed. The issued offer
                // snapshot is untouched, so the cards on screen stay;
                // only future offers become unpredictable.
                d.offerSeed = newOfferSeed();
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

    /** Death clone: copy only our key (never clobber other mods' data). */
    public static void onClone(ServerPlayer original, ServerPlayer clone) {
        get(original); // ensure cache/data exists before copying
        save(original);
        CompoundTag origPersisted = original.getPersistentData()
                .getCompound(Player.PERSISTED_NBT_TAG);
        CompoundTag cloneRoot = clone.getPersistentData();
        CompoundTag clonePersisted = cloneRoot.getCompound(Player.PERSISTED_NBT_TAG);
        if (origPersisted.contains(KEY))
            clonePersisted.put(KEY, origPersisted.getCompound(KEY).copy());
        cloneRoot.put(Player.PERSISTED_NBT_TAG, clonePersisted);
        CACHE.remove(clone.getUUID());
    }

    public static void onLogout(ServerPlayer player) {
        save(player);
        CACHE.remove(player.getUUID());
    }
}
