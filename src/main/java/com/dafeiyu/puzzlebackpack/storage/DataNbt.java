package com.dafeiyu.puzzlebackpack.storage;

import com.dafeiyu.puzzlebackpack.core.Core;
import com.dafeiyu.puzzlebackpack.core.Core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import java.util.ArrayList;
import java.util.List;

/**
 * NBT (de)serialization of BackpackData, incl. legacy migration.
 * v3: unlocked-cell bitmask on the 9x6 board, tray puzzle pieces, tool
 * modes, material counts, expansion pity, killing stacks. Puzzle
 * shapes (0.9.0) ride along as an additive PuzzleShape name; saves
 * without it derive DOMINO/SINGLE from the old PuzzleSize.
 * v2 (rectangle stage) and v1 (capacity number) saves are folded into an
 * unlocked-cell count; old +50% loop-speed stacks become +5% stacks. A
 * stored target mask is respected as-is; only a missing one defaults
 * (pet on, player off).
 */
public final class DataNbt {
    public static final int VERSION = 3;
    /**
     * Max serialized item-NBT length accepted on read. Write keeps the
     * original string even past this cap (never silently dropped or
     * truncated into unparseable SNBT); read refuses over-cap tags with
     * a log line instead of applying a corrupt/oversized one.
     */
    public static final int TAG_MAX_LENGTH = 32767;
    private DataNbt() {}

    /**
     * NBT strings are modified UTF-8 with a hard 65535-BYTE limit
     * (DataOutput.writeUTF): a 32767-char tag of 3-byte characters is
     * ~98KB encoded and would throw while vanilla writes the whole
     * player file, not just this key. Char caps alone do not bound it.
     */
    public static final int TAG_MAX_BYTES = 65535;

    /** Modified-UTF-8 encoded length, as writeUTF measures it. */
    static long modifiedUtfBytes(String s) {
        long n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            n += (c >= 0x0001 && c <= 0x007F) ? 1 : c > 0x07FF ? 3 : 2;
        }
        return n;
    }

    private static void putTag(CompoundTag t, String key, String tag) {
        if (tag == null || tag.isEmpty()) return;
        if (modifiedUtfBytes(tag) > TAG_MAX_BYTES) {
            // Cannot be persisted at all; dropping this one item tag
            // beats failing the entire player save. Logged, not silent.
            System.err.println("[puzzlebackpack] dropping unpersistable tag ("
                    + modifiedUtfBytes(tag) + " bytes > " + TAG_MAX_BYTES + ")");
            return;
        }
        t.putString(key, tag); //原文保留,见 TAG_MAX_LENGTH
    }

    private static String readTag(String tag, String what) {
        if (tag == null || tag.isEmpty()) return "";
        if (tag.length() > TAG_MAX_LENGTH || modifiedUtfBytes(tag) > TAG_MAX_BYTES) {
            System.err.println("[puzzlebackpack] dropping oversized " + what
                    + " tag (" + tag.length() + " chars / "
                    + modifiedUtfBytes(tag) + " bytes)");
            return "";
        }
        return tag;
    }

    /**
     * True when the item tag carries block-entity contents (shulker
     * box etc.): such a stack must never hold more than one in the
     * building slot, or placing one and keeping the tag duplicates
     * the contents. A merely renamed stackable block (display name
     * tag) legitimately stacks to 64. Unparseable tags clamp safe.
     */
    static boolean tagHasBlockEntity(String tag) {
        if (tag == null || tag.isEmpty()) return false;
        try {
            return net.minecraft.nbt.TagParser.parseTag(tag)
                    .contains("BlockEntityTag");
        } catch (Exception | StackOverflowError e) { return true; }
    }

    /** A real item id is far below 256 chars; longer is corrupt and
     *  would bloat every sync/save and registry parse. */
    private static String capItemId(String id) {
        return id == null || id.length() > SYNC_ITEM_MAX_LENGTH ? "" : id;
    }

    /** Item max stack via the registry; 64 when unavailable (tests/corrupt id). */
    public static int maxStackOf(String itemId) {
        try {
            int max = com.dafeiyu.puzzlebackpack.util.PieceItems
                    .stackOf(itemId, 1).getMaxStackSize();
            return max > 0 ? max : 64;
        } catch (Throwable e) { return 64; } // registries not bootstrapped (tests)
    }

    /** Card names, not ordinals: inserting/reordering enum values
     *  must not silently turn a saved offer into other cards. */
    private static ListTag cardNames(List<UpgradeCard> cards) {
        ListTag list = new ListTag();
        for (UpgradeCard c : cards)
            if (c != null) list.add(net.minecraft.nbt.StringTag.valueOf(c.name()));
        return list;
    }

    private static List<UpgradeCard> readCards(CompoundTag t, String key) {
        List<UpgradeCard> cards = new ArrayList<>();
        String nameKey = key.equals("OfferCards")
                ? "OfferCardNames" : "RerollExcludedNames";
        if (t.contains(nameKey)) {
            ListTag names = t.getList(nameKey, net.minecraft.nbt.Tag.TAG_STRING);
            for (int i = 0; i < Math.min(names.size(), 256); i++) {
                try {
                    UpgradeCard c = UpgradeCard.valueOf(names.getString(i));
                    if (!cards.contains(c) && cards.size() < 3) cards.add(c);
                } catch (IllegalArgumentException ignored) { }
            }
            return cards;
        }
        if (!t.contains(key)) return cards;
        int[] raw = t.getIntArray(key);
        // Corrupt saves can carry millions of ordinals; only the first
        // few can ever matter (max 3 distinct valid cards).
        for (int i = 0; i < Math.min(raw.length, 256); i++) {
            int ord = raw[i];
            if (ord >= 0 && ord < UpgradeCard.values().length
                    && !cards.contains(UpgradeCard.values()[ord])
                    && cards.size() < 3)
                cards.add(UpgradeCard.values()[ord]);
        }
        return cards;
    }

    public static CompoundTag write(BackpackData d) {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", VERSION);
        t.putBoolean("Initialized", d.initialized);
        t.putInt("Level", d.level);
        t.putInt("Xp", d.xp);
        t.putInt("Pending", d.pendingUpgrades);
        t.putLong("UnlockedMask", d.unlockedMask());
        t.putInt("Capacity", d.unlockedCount());   // downgrade/legacy readers
        t.putInt("Stage", Core.stageFromLegacyCapacity(d.unlockedCount()));
        t.putInt("SpeedBonus", d.speedBonusPercent);
        t.putInt("Vitality", d.vitality);
        t.putInt("Blade", d.bladeBonus);
        t.putInt("Miner", d.minerBonus);
        t.putInt("Harvest", d.harvestBonus);
        t.putInt("Frugal", d.frugalPercent);
        t.putInt("Killing", d.killingStacks);
        t.putInt("Magnet", d.magnetStacks);
        t.putInt("RerollCost", d.rerollGoldCost);
        t.putInt("PityThreshold", d.pityThreshold);
        t.putInt("Swift", d.swiftStacks);
        t.putInt("TargetMask", d.autoTargetMask);
        t.putBoolean("BuildingMode", d.buildingMode);
        t.putInt("NextPieceId", d.nextPieceId);
        t.putLong("OfferSeed", d.offerSeed);
        t.putInt("OfferCount", d.offerCount);
        t.putInt("ChoicesSinceExpansion", d.choicesSinceExpansion);
        t.putInt("Pity", d.choicesSinceExpansion); // legacy readers
        if (d.issuedOffer != null && d.issuedOfferCount == d.offerCount) {
            t.put("OfferCardNames", cardNames(d.issuedOffer));
        }
        // Persist the reroll exclusion too: if the save/sync happens
        // before the next offer is issued, the excluded group must not
        // come straight back after relog. Old saves lack the key and
        // read back as no exclusion.
        if (d.rerollExcluded != null && !d.rerollExcluded.isEmpty()) {
            t.put("RerollExcludedNames", cardNames(d.rerollExcluded));
        }
        t.putLong("TickCounter", d.tickCounter);
        t.putString("BuildingItem", d.buildingItemId == null ? "" : d.buildingItemId);
        putTag(t, "BuildingTag", d.buildingTag);
        t.putInt("BuildingCount", d.buildingCount);
        t.putLong("Kills", d.totalKills);
        t.putLong("Blocks", d.totalBlocks);
        t.putLong("Eaten", d.totalEaten);

        ListTag pieces = new ListTag();
        for (Piece p : d.pieces) {
            if (p == null) continue; // corrupt in-memory state must not kill saving
            CompoundTag pt = new CompoundTag();
            pt.putInt("Id", p.id);
            pt.putString("Kind", p.kind == null ? "" : p.kind.name());
            pt.putString("Tier", p.tier == null ? "" : p.tier.name());
            pt.putString("Material", p.material == null ? "" : p.material.name());
            pt.putString("Mode", p.mode == null ? "" : p.mode.name());
            pt.putInt("X", p.x); pt.putInt("Y", p.y); pt.putInt("Rot", p.rotation);
            pt.putBoolean("InGrid", p.inGrid);
            pt.putInt("Dur", p.durability); pt.putInt("MaxDur", p.maxDurability);
            pt.putInt("Cd", p.cooldown);
            p.syncPuzzleShape(); // shape/size written in sync, never stale
            pt.putInt("PuzzleSize", p.puzzleSize);
            pt.putString("PuzzleShape",
                    (p.puzzleShape == null ? PuzzleShape.SINGLE : p.puzzleShape).name());
            pt.putInt("Count", p.count);
            pt.putInt("Nutrition", p.nutrition);
            pt.putFloat("Saturation", p.saturation);
            pt.putString("Item", p.itemId == null ? "" : p.itemId);
            putTag(pt, "Tag", p.tag);
            pieces.add(pt);
        }
        t.put("Pieces", pieces);

        ListTag pouch = new ListTag();
        for (PouchSlot s : d.pouch) {
            if (s == null) { pouch.add(new CompoundTag()); continue; }
            CompoundTag st = new CompoundTag();
            st.putString("Item", s.itemId == null ? "" : s.itemId);
            st.putInt("Count", s.count);
            st.putInt("Dur", s.durability);
            putTag(st, "Tag", s.tag);
            if (s.mode != null && !s.mode.isEmpty()) st.putString("Mode", s.mode);
            pouch.add(st);
        }
        t.put("Pouch", pouch);
        return t;
    }

    /** Per-string cap in a sync packet, matching the orbit/strike caps. */
    public static final int SYNC_TAG_MAX_LENGTH = 8192;
    public static final int SYNC_ITEM_MAX_LENGTH = 256;

    /**
     * Tag shipped to the owning client. Unlike the persisted tag this
     * must stay small enough for one custom-payload packet: 512 pieces
     * each carrying a near-cap item NBT string would exceed the packet
     * limit and disconnect the client on every sync. Oversized item
     * NBT degrades to "no tag" in the client mirror only (enchant
     * glint lost); the persisted tag keeps the original string.
     * The offer seed never ships: with it a client could predict
     * future upgrade offers / rerolls.
     */
    /**
     * Global budget for all strings in one sync packet (approx UTF-8
     * bytes). Per-string caps alone do not bound the packet: 512 pieces
     * x 8192-char tags serialize to ~4.4MB, far past the ~1MiB custom
     * payload limit, and the client would disconnect on every sync.
     * Strings past the budget degrade to "" in the client mirror only
     * (enchant glint / icon lost); the persisted save keeps originals.
     */
    public static final int SYNC_STRING_BUDGET = 650_000;

    public static CompoundTag writeForSync(BackpackData d) {
        CompoundTag t = write(d);
        t.remove("OfferSeed");
        for (String key : new String[] {"OfferCardNames", "RerollExcludedNames"}) {
            ListTag cards = t.getList(key, Tag.TAG_STRING);
            while (cards.size() > 3) cards.remove(cards.size() - 1);
        }
        trimSyncList(t, "Pieces", 512);
        trimSyncList(t, "Pouch", Core.POUCH_SLOTS);
        long[] budget = { SYNC_STRING_BUDGET };
        degradeSyncString(t, "BuildingItem", SYNC_ITEM_MAX_LENGTH, budget);
        degradeSyncString(t, "BuildingTag", SYNC_TAG_MAX_LENGTH, budget);
        for (String key : new String[] {"Pieces", "Pouch"}) {
            ListTag list = t.getList(key, Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag entry = list.getCompound(i);
                degradeSyncString(entry, "Item", SYNC_ITEM_MAX_LENGTH, budget);
                degradeSyncString(entry, "Tag", SYNC_TAG_MAX_LENGTH, budget);
            }
        }
        return t;
    }

    /** Approx UTF-8 byte length (NBT strings are modified UTF-8). */
    private static long utfBytes(String s) {
        long n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            n += c < 0x80 ? 1 : c < 0x800 ? 2 : 3;
        }
        return n;
    }

    private static void degradeSyncString(CompoundTag t, String key, int max,
                                          long[] budget) {
        String v = t.getString(key);
        if (v.length() > max) { t.putString(key, ""); return; }
        long bytes = utfBytes(v);
        if (bytes > budget[0]) { t.putString(key, ""); return; }
        budget[0] -= bytes;
    }

    private static void trimSyncList(CompoundTag t, String key, int max) {
        ListTag list = t.getList(key, Tag.TAG_COMPOUND);
        while (list.size() > max) list.remove(list.size() - 1);
    }

    public static BackpackData read(CompoundTag t) {
        BackpackData d = new BackpackData();
        if (t == null || t.isEmpty()) return d;
        int version = t.getInt("Version");
        d.initialized = t.getBoolean("Initialized");
        d.level = Math.max(1, Math.min(10000, t.getInt("Level")));
        // Same ceiling Core.addExperienceFromOrb enforces: below the
        // next threshold and at most 1,000,000, even at max level.
        d.xp = Math.max(0, Math.min(
                Math.min(1000000, d.xpForNextLevel() - 1), t.getInt("Xp")));
        d.pendingUpgrades = Math.max(0, Math.min(10000, t.getInt("Pending")));
        // Unlocked cells: v3 bitmask, v2 rectangle stage, v1 capacity count.
        if (version >= 3 && t.contains("UnlockedMask")) {
            d.setUnlockedMask(t.getLong("UnlockedMask"));
        } else if (t.contains("Stage")) {
            int stage = Math.max(0, Math.min(Core.STAGES.length - 1, t.getInt("Stage")));
            d.unlockRectangle(Core.STAGES[stage][0], Core.STAGES[stage][1]);
        } else if (t.contains("Capacity")) {
            d.unlockFirstCells(t.getInt("Capacity"));
        } else if (d.initialized) {
            // Initialized save without any unlock data: written by an
            // older version, so restore the old 15-cell starter block.
            d.unlockLegacyStarterShape();
        }
        if (d.initialized && d.unlockedCount() < Core.START_UNLOCKED) {
            // Corrupt/legacy mask: top up to exactly the starter count
            // from the starter shape, never union past it.
            BackpackData starter = new BackpackData();
            starter.unlockStarterShape();
            for (int i = 0; i < Core.GRID_CELLS
                    && d.unlockedCount() < Core.START_UNLOCKED; i++)
                if (starter.unlocked[i]) d.unlocked[i] = true;
            for (int i = 0; i < Core.GRID_CELLS
                    && d.unlockedCount() < Core.START_UNLOCKED; i++)
                d.unlocked[i] = true;
        }
        d.speedBonusPercent = Math.max(0, Math.min(100000, t.getInt("SpeedBonus")));
        if (version < 3 && d.speedBonusPercent >= 50) {
            // Old card was +50% per stack; keep the stack count at +5% each.
            d.speedBonusPercent = (d.speedBonusPercent / 50) * 5
                    + (d.speedBonusPercent % 50);
        }
        d.vitality = Math.max(0, Math.min(20, t.getInt("Vitality"))); // 60 hp cap
        d.bladeBonus = Math.max(0, Math.min(100000, t.getInt("Blade")));
        d.minerBonus = Math.max(0, Math.min(1000, t.getInt("Miner")));
        d.harvestBonus = Math.max(0, Math.min(1000, t.getInt("Harvest")));
        d.frugalPercent = Math.max(0, Math.min(80, t.getInt("Frugal")));
        d.killingStacks = Math.max(0, Math.min(5, t.getInt("Killing")));
        d.magnetStacks = Math.max(0, Math.min(5, t.getInt("Magnet")));
        d.rerollGoldCost = t.contains("RerollCost")
                ? Math.max(0, Math.min(64, t.getInt("RerollCost"))) : 2;
        d.pityThreshold = t.contains("PityThreshold")
                ? Math.max(1, Math.min(20, t.getInt("PityThreshold"))) : 2;
        d.swiftStacks = Math.max(0, Math.min(5, t.getInt("Swift")));
        int rawMask = t.contains("TargetMask") ? t.getInt("TargetMask") : Core.DEFAULT_TARGET_MASK;
        // Corrupt all-bits mask must not enable attacking players.
        // A stored mask is respected as-is (incl. pre-v3 saves where the
        // player turned pets off); only a missing TargetMask gets the
        // default (pet on, player off) via rawMask above.
        d.autoTargetMask = rawMask == -1 || rawMask == Core.ALL_TARGET_BITS
                && t.getInt("Version") < 3
                ? Core.DEFAULT_TARGET_MASK : Core.sanitizeTargetMask(rawMask);
        d.buildingMode = t.getBoolean("BuildingMode");
        d.nextPieceId = Math.max(1, Math.min(1000000, t.getInt("NextPieceId")));
        d.offerSeed = t.getLong("OfferSeed");
        // Cap well below Integer.MAX_VALUE: choose/reroll increment it,
        // and an overflow to negative would reshuffle every future offer.
        d.offerCount = Math.max(0, Math.min(1000000000, t.getInt("OfferCount")));
        // Cap 20 (config max), not 2: pityThreshold > 2 could never
        // trigger when choices clamped at 2 (0.12.3 audit).
        d.choicesSinceExpansion = Math.max(0, Math.min(20,
                t.contains("ChoicesSinceExpansion")
                        ? t.getInt("ChoicesSinceExpansion")
                        : t.getInt("Pity")));
        List<UpgradeCard> issued = readCards(t, "OfferCards");
        if (!issued.isEmpty()) {
            d.issuedOffer = issued;
            d.issuedOfferCount = d.offerCount;
        }
        // Missing in old saves: stays null (no exclusion), as before.
        List<UpgradeCard> excluded = readCards(t, "RerollExcluded");
        d.rerollExcluded = excluded.isEmpty() ? null : excluded;
        if (d.pendingUpgrades <= 0) {
            // A snapshot/exclusion with nothing pending is stale (the
            // last choose clears both in memory): keeping it would
            // resurrect that old group at the next level-up instead of
            // issuing a fresh offer for the then-current pool.
            d.issuedOffer = null;
            d.issuedOfferCount = -1;
            d.rerollExcluded = null;
        }
        // Only an hourglass phase (% period): cap so tick++ can never
        // overflow into negative and stall the refresh forever.
        d.tickCounter = Math.max(0, Math.min(1000000000000L, t.getLong("TickCounter")));
        d.buildingItemId = capItemId(t.getString("BuildingItem"));
        // Cap by the item's own max stack too (e.g. 16-stack blocks),
        // not just the slot size, matching Core.buildingAdd.
        int buildingCap = Math.min(Core.BUILDING_MAX, maxStackOf(d.buildingItemId));
        d.buildingCount = Math.max(0, Math.min(buildingCap, t.getInt("BuildingCount")));
        d.buildingTag = readTag(t.getString("BuildingTag"), "building");
        // Block-entity (e.g. shulker) building items must never
        // stack-duplicate their contents; a renamed stackable block
        // keeps its full stack (clamping it to 1 deleted 63 blocks).
        if (d.buildingCount > 1 && tagHasBlockEntity(d.buildingTag))
            d.buildingCount = 1;
        if (d.buildingCount == 0 || d.buildingItemId.isEmpty()) {
            d.buildingCount = 0; d.buildingItemId = ""; d.buildingTag = "";
        }
        d.totalKills = Math.max(0, Math.min(1000000000000L, t.getLong("Kills")));
        d.totalBlocks = Math.max(0, Math.min(1000000000000L, t.getLong("Blocks")));
        d.totalEaten = Math.max(0, Math.min(1000000000000L, t.getLong("Eaten")));

        // A Pieces/Pouch key of the wrong NBT type reads back as an
        // empty list; never let that loss pass silently, because the
        // next save overwrites whatever was there.
        if (t.contains("Pieces") && !(t.get("Pieces") instanceof ListTag))
            System.err.println("[puzzlebackpack] Pieces key has wrong NBT type "
                    + t.get("Pieces").getType().getName() + ", pieces unreadable");
        if (t.contains("Pouch") && !(t.get("Pouch") instanceof ListTag))
            System.err.println("[puzzlebackpack] Pouch key has wrong NBT type "
                    + t.get("Pouch").getType().getName() + ", pouch unreadable");
        ListTag pieces = t.getList("Pieces", Tag.TAG_COMPOUND);
        if (pieces.size() > 512)
            System.err.println("[puzzlebackpack] Pieces list has " + pieces.size()
                    + " entries, dropping " + (pieces.size() - 512) + " past the 512 cap");
        java.util.Set<Integer> seenIds = new java.util.HashSet<>();
        for (int i = 0; i < Math.min(pieces.size(), 512); i++) {
            CompoundTag pt = pieces.getCompound(i);
            Piece p = new Piece();
            p.id = pt.getInt("Id");
            try { p.kind = PieceKind.valueOf(pt.getString("Kind")); }
            catch (Exception e) {
                String kind = pt.getString("Kind");
                System.err.println("[puzzlebackpack] dropping piece #" + i
                        + " with unknown Kind '"
                        + kind.substring(0, Math.min(64, kind.length())) + "'");
                continue;
            }
            try { p.tier = ToolTier.valueOf(pt.getString("Tier")); } catch (Exception e) { p.tier = ToolTier.WOOD; }
            try { p.material = Material.valueOf(pt.getString("Material")); } catch (Exception e) { p.material = Material.NONE; }
            try { p.mode = ToolMode.valueOf(pt.getString("Mode")); } catch (Exception e) { p.mode = ToolMode.MANUAL; } // corrupt mode: safe default
            p.x = pt.getInt("X"); p.y = pt.getInt("Y"); p.rotation = pt.getInt("Rot") & 3;
            p.inGrid = pt.getBoolean("InGrid");
            p.maxDurability = Math.max(0, Math.min(1000000, pt.getInt("MaxDur")));
            if (p.isTool() && p.maxDurability <= 0) p.maxDurability = p.tier.durability;
            p.durability = pt.contains("Dur")
                    ? Math.max(0, Math.min(p.maxDurability, pt.getInt("Dur")))
                    : p.maxDurability; // missing Dur = undamaged
            p.cooldown = Math.max(0, Math.min(72000, pt.getInt("Cd")));
            // Puzzle shape (0.9.0): the stored shape wins and puzzleSize
            // follows its cell count (no longer clamped to 2). Old saves
            // have no PuzzleShape: derive DOMINO for size >= 2, else
            // SINGLE. An unknown/corrupt shape name falls back the same.
            PuzzleShape shape = null;
            if (pt.contains("PuzzleShape")) {
                try { shape = PuzzleShape.valueOf(pt.getString("PuzzleShape")); }
                catch (Exception e) { shape = null; }
            }
            if (shape == null)
                shape = pt.getInt("PuzzleSize") >= 2 ? PuzzleShape.DOMINO : PuzzleShape.SINGLE;
            p.setPuzzleShape(shape);
            p.count = p.kind == PieceKind.MATERIAL
                    ? Math.max(1, Math.min(999999, pt.getInt("Count"))) : 1;
            p.nutrition = Math.max(0, Math.min(100,
                    pt.contains("Nutrition") ? pt.getInt("Nutrition") : 5));
            float sat = pt.contains("Saturation") ? pt.getFloat("Saturation") : 6.0f;
            p.saturation = Float.isFinite(sat) ? Math.max(0f, Math.min(100f, sat)) : 6.0f;
            p.itemId = capItemId(pt.getString("Item"));
            // Card/starter pieces from older saves have no source item,
            // which made Alt back-to-pouch refuse them forever. Fill
            // the canonical item for the mod's own piece kinds (a
            // 1-cell puzzle piece stays empty: it may be a split half,
            // and recycling it would duplicate puzzle pieces).
            if (p.itemId.isEmpty()) {
                // Canonical source item for every kind that has one:
                // without it Alt-to-pouch refuses forever and tray
                // migration used to delete stranded legacy pieces.
                // Tools rebuild from tier+kind (durability is kept on
                // the piece); only a DOMINO puzzle maps to the item.
                p.itemId = switch (p.kind) {
                    case GEAR -> "puzzlebackpack:gear";
                    case HOURGLASS -> "puzzlebackpack:hourglass";
                    case MIRROR -> "puzzlebackpack:mirror_shard";
                    case PUZZLE -> p.puzzleSize == 2 ? "puzzlebackpack:puzzle_piece" : "";
                    case FOOD -> "minecraft:bread";
                    case MATERIAL -> switch (p.material) {
                        case COAL -> "minecraft:coal";
                        case REDSTONE -> "minecraft:redstone";
                        case IRON -> "minecraft:iron_ingot";
                        case BONE -> "minecraft:bone";
                        case NONE -> "";
                    };
                    case SWORD, AXE, PICKAXE, SHOVEL -> "minecraft:"
                            + switch (p.tier) {
                                case WOOD -> "wooden"; case GOLD -> "golden";
                                case STONE -> "stone"; case IRON -> "iron";
                                case DIAMOND -> "diamond"; case NETHERITE -> "netherite";
                            } + "_" + p.kind.name().toLowerCase(java.util.Locale.ROOT);
                };
            }
            p.tag = readTag(pt.getString("Tag"), "piece");
            // Duplicate / out-of-range ids (corrupt saves) get fresh ids
            // so byId stays unambiguous and nextPieceId can never
            // overflow past Integer.MAX_VALUE into negative ids.
            if (p.id <= 0 || p.id > 1000000 || seenIds.contains(p.id)) p.id = d.nextPieceId;
            seenIds.add(p.id);
            // Pieces that no longer fit after migration go back to the tray.
            if (p.inGrid && !d.canPlace(p, p.x, p.y, p.rotation)) { p.inGrid = false; p.x = -1; p.y = -1; }
            // Tray/stranded pieces have no board position; corrupt
            // coordinates must not persist/sync forever.
            if (!p.inGrid) { p.x = -1; p.y = -1; }
            d.pieces.add(p);
            if (p.id >= d.nextPieceId) d.nextPieceId = p.id + 1;
        }

        ListTag pouch = t.getList("Pouch", Tag.TAG_COMPOUND);
        if (pouch.size() > Core.POUCH_SLOTS)
            System.err.println("[puzzlebackpack] Pouch list has " + pouch.size()
                    + " entries, dropping " + (pouch.size() - Core.POUCH_SLOTS)
                    + " past the " + Core.POUCH_SLOTS + "-slot cap");
        for (int i = 0; i < Math.min(pouch.size(), Core.POUCH_SLOTS); i++) {
            CompoundTag st = pouch.getCompound(i);
            d.pouch[i].itemId = capItemId(st.getString("Item"));
            d.pouch[i].count = Math.max(0, Math.min(
                    maxStackOf(d.pouch[i].itemId), st.getInt("Count")));
            int dur = st.contains("Dur") ? st.getInt("Dur") : -1;
            d.pouch[i].durability = dur < 0 ? -1 : Math.min(1000000, dur);
            // A durability on a known non-damageable item is corrupt:
            // pouchAdd merges only on equal durability, so it would
            // block stacking with fresh copies of the same item.
            try {
                var stack = com.dafeiyu.puzzlebackpack.util.PieceItems
                        .stackOf(d.pouch[i].itemId, 1);
                if (!stack.isEmpty() && !stack.isDamageableItem())
                    d.pouch[i].durability = -1;
            } catch (Throwable ignored) { } // registries not bootstrapped
            String pouchMode = st.getString("Mode");
            try { ToolMode.valueOf(pouchMode); d.pouch[i].mode = pouchMode; }
            catch (Exception e) { d.pouch[i].mode = ""; } // corrupt mode: default, never crash valueOf later
            d.pouch[i].tag = readTag(st.getString("Tag"), "pouch");
            // No tagged-count clamp here: renamed stackables legitimately
            // hold a full stack, and unstackables (shulkers) are already
            // capped to 1 by maxStackOf above.
            if (d.pouch[i].count <= 0 || d.pouch[i].itemId.isEmpty()) d.pouch[i].clear();
        }
        // A save with pending upgrades but no issued offer (levelled
        // before pre-issue existed, or the snapshot was lost) must
        // issue server-side now: the client mirror never sees
        // offerSeed and would otherwise invent a different group.
        d.ensureOfferIssued();
        return d;
    }
}
