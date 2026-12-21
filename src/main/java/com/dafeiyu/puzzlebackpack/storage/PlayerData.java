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
    /** Debounced saves (0.12.1 perf): uuid -> game tick to flush at.
     *  syncAndSave used to rewrite the whole NBT compound on every
     *  swing hit / pickup / XP orb tick; now writes coalesce over a
     *  2-second window. Logout / death clone / server stop still save
     *  immediately via save(), which clears the pending entry. */
    private static final Map<UUID, Long> PENDING_SAVE = new ConcurrentHashMap<>();
    public static final long SAVE_DEBOUNCE_TICKS = 40;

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

    /** Schedule a coalesced save; first dirty tick wins the deadline
     *  so continuous activity cannot postpone the flush forever. */
    public static void saveDelayed(ServerPlayer player) {
        PENDING_SAVE.putIfAbsent(player.getUUID(),
                player.level().getGameTime() + SAVE_DEBOUNCE_TICKS);
    }
    /** Called from the player tick; flushes when the deadline passes. */
    public static void tickDelayedSave(ServerPlayer player) {
        Long due = PENDING_SAVE.get(player.getUUID());
        if (due != null && player.level().getGameTime() >= due) save(player);
    }

    public static void save(ServerPlayer player, BackpackData d) {
        PENDING_SAVE.remove(player.getUUID());
        CompoundTag root = player.getPersistentData();
        CompoundTag persisted = root.getCompound(Player.PERSISTED_NBT_TAG);
        // Pre-migration backup (100条#9): overwriting an older-format
        // save keeps the previous compound under KEY+"Backup" so a
        // bad migration can be rolled back by hand / migrate command.
        CompoundTag old = persisted.getCompound(KEY);
        if (!old.isEmpty()
                && old.getInt("Version") != DataNbt.VERSION
                && !persisted.contains(KEY + "Backup"))
            persisted.put(KEY + "Backup", old.copy());
        persisted.put(KEY, DataNbt.write(d));
        root.put(Player.PERSISTED_NBT_TAG, persisted);
    }

    /** Flush every cached player (server stopping, 100条#15). */
    public static void flushAll(java.util.Collection<ServerPlayer> players) {
        for (ServerPlayer p : players) save(p);
    }

    /** Command support: drop cache + persisted data (reset/cleanup). */
    public static void clear(ServerPlayer player, boolean keepBackup) {
        CACHE.remove(player.getUUID());
        PENDING_SAVE.remove(player.getUUID());
        CompoundTag root = player.getPersistentData();
        CompoundTag persisted = root.getCompound(Player.PERSISTED_NBT_TAG);
        persisted.remove(KEY);
        if (!keepBackup) persisted.remove(KEY + "Backup");
        root.put(Player.PERSISTED_NBT_TAG, persisted);
    }

    /** Command support: restore the pre-migration backup if present. */
    public static boolean restoreBackup(ServerPlayer player) {
        CompoundTag root = player.getPersistentData();
        CompoundTag persisted = root.getCompound(Player.PERSISTED_NBT_TAG);
        if (!persisted.contains(KEY + "Backup")) return false;
        persisted.put(KEY, persisted.getCompound(KEY + "Backup").copy());
        root.put(Player.PERSISTED_NBT_TAG, persisted);
        CACHE.remove(player.getUUID());
        return true;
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
