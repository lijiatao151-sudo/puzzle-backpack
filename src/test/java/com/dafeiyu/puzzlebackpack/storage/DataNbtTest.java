package com.dafeiyu.puzzlebackpack.storage;

import com.dafeiyu.puzzlebackpack.core.Core;
import com.dafeiyu.puzzlebackpack.core.Core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DataNbtTest {

    @Test void roundTripPreservesState() {
        BackpackData d = BackpackData.createStarter(7);
        d.level = 5; d.xp = 12; d.pendingUpgrades = 2;
        d.speedBonusPercent = 18; d.vitality = 3;
        d.pouchAdd("minecraft:gold_ingot", 5, 64);
        d.buildingAdd("minecraft:cobblestone", 32);
        BackpackData e = DataNbt.read(DataNbt.write(d));
        assertEquals(5, e.level);
        assertEquals(12, e.xp);
        assertEquals(2, e.pendingUpgrades);
        assertEquals(18, e.speedBonusPercent);
        assertEquals(9, e.unlockedCount());
        assertEquals(5, e.pouchCount("minecraft:gold_ingot"));
        assertEquals(32, e.buildingCount);
        assertEquals(d.pieces.size(), e.pieces.size());
        assertEquals(d.autoTargetMask, e.autoTargetMask);
    }


    /** Split survives the sync/save round-trip for every shape, and
     *  split singles can still be placed to unlock (user report:
     *  right-click split did nothing in game). */
    @Test void splitAfterRoundTripAllShapes() {
        for (PuzzleShape shape : new PuzzleShape[]{PuzzleShape.DOMINO,
                PuzzleShape.L3, PuzzleShape.I3, PuzzleShape.T4,
                PuzzleShape.O4, PuzzleShape.L4}) {
            BackpackData d = BackpackData.createStarter(1);
            Piece p = new Piece(d.allocPieceId(), PieceKind.PUZZLE);
            p.setPuzzleShape(shape);
            p.itemId = "puzzlebackpack:puzzle_piece";
            d.pieces.add(p);
            BackpackData e = DataNbt.read(DataNbt.write(d));
            Piece q = e.trayPuzzlePieces().get(0);
            assertEquals(shape, q.effectivePuzzleShape(), shape.name());
            assertTrue(e.splitPuzzle(q.id), "split " + shape);
            int cells = e.trayPuzzlePieces().stream()
                    .mapToInt(x -> x.effectivePuzzleShape().cellCount).sum();
            assertEquals(shape.cellCount, cells, "cells conserved " + shape);
            // a split part places and unlocks
            Piece part = e.trayPuzzlePieces().get(0);
            int before = e.unlockedCount();
            boolean placed = false;
            outer:
            for (int y = 0; y < 6; y++) for (int x = 0; x < 9; x++)
                for (int rot = 0; rot < 4; rot++)
                    if (e.placePuzzlePiece(part.id, x, y, rot)) { placed = true; break outer; }
            assertTrue(placed, "part places " + shape);
            assertTrue(e.unlockedCount() > before);
        }
    }

    @Test void corruptValuesAreClamped() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3);
        t.putBoolean("Initialized", true);
        t.putInt("Level", -5);
        t.putInt("Xp", -100);
        t.putInt("Pending", 999999);
        t.putLong("UnlockedMask", 0L);
        t.putInt("SpeedBonus", -50);
        t.putInt("Vitality", 999);
        t.putInt("Frugal", 500);
        t.putInt("Killing", 99);
        t.putInt("TargetMask", -1);
        t.putInt("Pity", 99);
        t.putLong("TickCounter", -10);
        t.putLong("Kills", -3);
        BackpackData d = DataNbt.read(t);
        assertEquals(1, d.level);
        assertEquals(0, d.xp);
        assertTrue(d.pendingUpgrades <= 10000);
        assertEquals(Core.START_UNLOCKED, d.unlockedCount(),
                "initialized save never drops below starter cells");
        assertEquals(0, d.speedBonusPercent);
        assertEquals(60, d.maxHealth());
        assertEquals(80, d.frugalPercent);
        assertEquals(5, d.killingStacks);
        assertEquals(Core.DEFAULT_TARGET_MASK, d.autoTargetMask,
                "corrupt all-bits mask falls back to safe default (player off)");
        assertEquals(20, d.choicesSinceExpansion); // clamped to config pity max
        assertEquals(0, d.tickCounter);
        assertEquals(0, d.totalKills);
    }

    @Test void corruptPiecesAreSanitized() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3);
        t.putBoolean("Initialized", true);
        BackpackData starter = BackpackData.createStarter(1);
        t.putLong("UnlockedMask", starter.unlockedMask());
        ListTag pieces = new ListTag();
        CompoundTag p = new CompoundTag();
        p.putInt("Id", 1);
        p.putString("Kind", "SWORD");
        p.putString("Tier", "IRON");
        p.putBoolean("InGrid", true);
        p.putInt("X", 2); p.putInt("Y", 1);
        p.putInt("MaxDur", 0);
        p.putInt("Dur", 99999);
        p.putInt("Cd", -5);
        p.putInt("Count", -2);
        p.putInt("Nutrition", -1);
        p.putFloat("Saturation", Float.NaN);
        pieces.add(p);
        CompoundTag dup = p.copy();
        pieces.add(dup); // duplicate id + overlapping cell
        CompoundTag bad = new CompoundTag();
        bad.putString("Kind", "NOT_A_KIND");
        pieces.add(bad);
        t.put("Pieces", pieces);
        BackpackData d = DataNbt.read(t);
        assertEquals(2, d.pieces.size(), "unknown kind dropped");
        Piece sword = d.pieces.get(0);
        assertEquals(ToolTier.IRON.durability, sword.maxDurability,
                "missing max durability falls back to tier");
        assertTrue(sword.durability <= sword.maxDurability);
        assertEquals(0, sword.cooldown);
        assertEquals(1, sword.count);
        assertEquals(0, sword.nutrition);
        assertTrue(Float.isFinite(sword.saturation));
        assertNotEquals(d.pieces.get(0).id, d.pieces.get(1).id,
                "duplicate ids reassigned");
        assertFalse(d.pieces.get(1).inGrid, "overlapping piece returns to tray");
    }

    /** 100条#10: every migration path has a fixture (V1 here,
     *  V2 below, V3 round-trip above). */
    @Test void legacyV1Migration() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 1);
        t.putBoolean("Initialized", true);
        t.putInt("Capacity", 30); // old open-30-cells save
        t.putInt("Level", 4);
        BackpackData d = DataNbt.read(t);
        assertTrue(d.initialized);
        assertEquals(4, d.level);
        assertTrue(d.unlockedCount() >= 15,
                "legacy capacity never shrinks below the 15 starter cells");
        // Writing back upgrades the format version.
        assertEquals(DataNbt.VERSION,
                DataNbt.write(d).getInt("Version"));
    }

    @Test void legacyV2Migration() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 2);
        t.putBoolean("Initialized", true);
        t.putInt("Stage", 2); // 9x3 rectangle
        t.putInt("SpeedBonus", 100); // two old +50% stacks
        t.putInt("TargetMask", Core.TARGET_HOSTILE);
        BackpackData d = DataNbt.read(t);
        assertEquals(27, d.unlockedCount());
        assertEquals(10, d.speedBonusPercent, "old +50% stacks become +5% each");
        assertEquals(0, d.autoTargetMask & Core.TARGET_PET,
                "stored mask respected: pet off stays off in old saves");
        // only a save with no TargetMask at all gets the default (pet on)
        CompoundTag noMask = new CompoundTag();
        noMask.putInt("Version", 2);
        noMask.putBoolean("Initialized", true);
        noMask.putInt("Stage", 2);
        BackpackData e = DataNbt.read(noMask);
        assertEquals(Core.DEFAULT_TARGET_MASK, e.autoTargetMask);
        assertTrue((e.autoTargetMask & Core.TARGET_PET) != 0, "missing mask defaults pet on");
    }

    @Test void pityKeysAndCardNamesRoundTrip() {
        // 0.12.3: Pity key collision made pityThreshold read back as
        // choicesSinceExpansion; cards stored by name, not ordinal.
        BackpackData d = BackpackData.createStarter(7);
        d.pityThreshold = 5;
        d.choicesSinceExpansion = 3;
        d.pendingUpgrades = 1;
        d.issuedOffer = java.util.List.of(UpgradeCard.BLADE, UpgradeCard.MAGNET);
        d.issuedOfferCount = d.offerCount;
        CompoundTag t = DataNbt.write(d);
        assertTrue(t.contains("OfferCardNames"));
        BackpackData e = DataNbt.read(t);
        assertEquals(5, e.pityThreshold);
        assertEquals(3, e.choicesSinceExpansion);
        assertEquals(d.issuedOffer, e.issuedOffer);
        // Legacy ordinal array still readable.
        CompoundTag legacy = DataNbt.write(d);
        legacy.remove("OfferCardNames");
        legacy.putIntArray("OfferCards",
                new int[]{UpgradeCard.BLADE.ordinal()});
        assertEquals(java.util.List.of(UpgradeCard.BLADE),
                DataNbt.read(legacy).issuedOffer);
    }

    @Test void rerollExcludedRoundTripsAndOldSaveDefaultsEmpty() {
        BackpackData d = BackpackData.createStarter(7);
        d.pendingUpgrades = 1; // exclusion only exists mid-offer (第7批)
        d.issuedOffer = java.util.List.of(UpgradeCard.BLADE);
        d.issuedOfferCount = d.offerCount;
        d.rerollExcluded = java.util.List.of(
                UpgradeCard.BACKPACK, UpgradeCard.GEAR, UpgradeCard.MIRROR);
        BackpackData e = DataNbt.read(DataNbt.write(d));
        assertEquals(d.rerollExcluded, e.rerollExcluded);
        // old save without the key: no exclusion, not a crash
        CompoundTag old = DataNbt.write(BackpackData.createStarter(7));
        assertFalse(old.contains("RerollExcluded"));
        assertNull(DataNbt.read(old).rerollExcluded);
    }

    private static int swordIndex(CompoundTag t) {
        ListTag list = t.getList("Pieces", net.minecraft.nbt.Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++)
            if ("SWORD".equals(list.getCompound(i).getString("Kind"))) return i;
        throw new AssertionError("no sword");
    }

    @Test void longTagsSurviveUpToCap() {
        BackpackData d = BackpackData.createStarter(7);
        String bigTag = "{x:\"" + "a".repeat(20000) + "\"}"; // >8192, <32767
        Piece sword = d.gridPieces().stream().filter(p -> p.kind == PieceKind.SWORD)
                .findFirst().orElseThrow();
        sword.tag = bigTag;
        d.buildingAdd("minecraft:shulker_box", 1, bigTag);
        BackpackData e = DataNbt.read(DataNbt.write(d));
        Piece readSword = e.gridPieces().stream().filter(p -> p.kind == PieceKind.SWORD)
                .findFirst().orElseThrow();
        assertEquals(bigTag, readSword.tag, "20k tag no longer dropped at 8192");
        assertEquals(bigTag, e.buildingTag);
        // over the cap: write keeps the original string (not silently
        // dropped/truncated), read refuses it instead of applying it
        String hugeTag = "{x:\"" + "a".repeat(40000) + "\"}";
        sword.tag = hugeTag;
        CompoundTag written = DataNbt.write(d);
        String stored = written.getList("Pieces", net.minecraft.nbt.Tag.TAG_COMPOUND)
                .getCompound(swordIndex(written)).getString("Tag");
        assertEquals(hugeTag, stored, "write preserves over-cap tag verbatim");
        Piece readHuge = DataNbt.read(written).gridPieces().stream().filter(pc -> pc.kind == PieceKind.SWORD).findFirst().orElseThrow();
        assertEquals("", readHuge.tag, "over-cap tag refused on read");
    }

    @Test void xpReadClampedBelowThreshold() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3);
        t.putBoolean("Initialized", true);
        t.putInt("Level", 1);
        t.putInt("Xp", 1000000);
        BackpackData d = DataNbt.read(t);
        assertEquals(19, d.xp, "xp clamped below the 20 threshold, as Core enforces");
    }

    @Test void pieceOverflowAndUnknownKindAreLogged() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3);
        t.putBoolean("Initialized", true);
        t.putLong("UnlockedMask", BackpackData.createStarter(1).unlockedMask());
        ListTag pieces = new ListTag();
        for (int i = 0; i < 513; i++) {
            CompoundTag p = new CompoundTag();
            p.putInt("Id", i + 1);
            p.putString("Kind", i == 0 ? "NOT_A_KIND" : "GEAR");
            pieces.add(p);
        }
        t.put("Pieces", pieces);
        java.io.PrintStream origErr = System.err;
        java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
        BackpackData d;
        try {
            System.setErr(new java.io.PrintStream(captured));
            d = DataNbt.read(t);
        } finally { System.setErr(origErr); }
        assertEquals(511, d.pieces.size(), "512 cap minus the unknown-kind piece");
        String log = captured.toString();
        assertTrue(log.contains("512"), "overflow logged, not silent: " + log);
        assertTrue(log.contains("NOT_A_KIND"), "unknown kind logged, not silent: " + log);
    }

    @Test void buildingCountClampedAndEmptyItemCleared() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3);
        t.putBoolean("Initialized", true);
        t.putString("BuildingItem", "minecraft:cobblestone");
        t.putInt("BuildingCount", 999);
        BackpackData d = DataNbt.read(t);
        assertTrue(d.buildingCount <= Core.BUILDING_MAX);
        // count without an item is corrupt: cleared, not kept as phantom blocks
        t.putString("BuildingItem", "");
        t.putInt("BuildingCount", 10);
        BackpackData e = DataNbt.read(t);
        assertEquals(0, e.buildingCount);
        assertEquals("", e.buildingItemId);
    }

    // --- 10000轮第1批审计修复锁定 ---
    @Test void hugePieceIdDoesNotOverflowNextId() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3); t.putBoolean("Initialized", true);
        ListTag pieces = new ListTag();
        CompoundTag pt = new CompoundTag();
        pt.putInt("Id", Integer.MAX_VALUE); pt.putString("Kind", "SWORD");
        pieces.add(pt); t.put("Pieces", pieces);
        BackpackData d = DataNbt.read(t);
        assertEquals(1, d.pieces.size());
        assertTrue(d.pieces.get(0).id > 0 && d.pieces.get(0).id <= 1000000);
        assertTrue(d.nextPieceId > 0, "nextPieceId must not overflow negative");
    }

    @Test void corruptPouchModeNormalized() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3); t.putBoolean("Initialized", true);
        ListTag pouch = new ListTag();
        CompoundTag st = new CompoundTag();
        st.putString("Item", "minecraft:stone"); st.putInt("Count", 1);
        st.putString("Mode", "NOPE");
        pouch.add(st); t.put("Pouch", pouch);
        assertEquals("", DataNbt.read(t).pouch[0].mode);
    }

    @Test void writeNullItemIdsDoesNotThrow() {
        BackpackData d = BackpackData.createStarter(1);
        d.buildingItemId = null;
        d.pouch[0].itemId = null; d.pouch[0].count = 1;
        assertDoesNotThrow(() -> DataNbt.write(d));
    }

    @Test void legacyCardPiecesGetSourceItemOnRead() {
        // Older saves: card/starter gear/hourglass/mirror/puzzle pieces
        // have no Item, which made Alt back-to-pouch refuse them.
        BackpackData d = new BackpackData();
        d.initialized = true;
        String[][] kinds = {{"GEAR", "puzzlebackpack:gear"},
                {"HOURGLASS", "puzzlebackpack:hourglass"},
                {"MIRROR", "puzzlebackpack:mirror_shard"}};
        int id = 1;
        for (String[] k : kinds) {
            Piece p = new Piece(id++, PieceKind.valueOf(k[0]));
            p.itemId = "";
            d.pieces.add(p);
        }
        Piece puzzle2 = new Piece(id++, PieceKind.PUZZLE);
        puzzle2.puzzleSize = 2; puzzle2.itemId = "";
        d.pieces.add(puzzle2);
        Piece puzzle1 = new Piece(id, PieceKind.PUZZLE);
        puzzle1.puzzleSize = 1; puzzle1.itemId = "";
        d.pieces.add(puzzle1);
        BackpackData r = DataNbt.read(DataNbt.write(d));
        for (int i = 0; i < kinds.length; i++)
            assertEquals(kinds[i][1], r.pieces.get(i).itemId);
        assertEquals("puzzlebackpack:puzzle_piece", r.pieces.get(3).itemId);
        assertEquals("", r.pieces.get(4).itemId,
                "1-cell puzzle (possible split half) stays itemless anti-dupe");
    }

    @Test void syncTagStripsSeedAndDegradesOversizedStrings() {
        // Batch 5 (4001-5000): one sync must fit one payload packet.
        BackpackData d = BackpackData.createStarter(424242);
        d.pieces.get(0).tag = "x".repeat(20000);
        d.pieces.get(0).itemId = "y".repeat(300);
        d.buildingItemId = "minecraft:cobblestone";
        d.buildingTag = "z".repeat(20000);
        d.buildingCount = 1;
        d.pouch[0].itemId = "minecraft:gold_ingot";
        d.pouch[0].count = 3;
        d.pouch[0].tag = "w".repeat(20000);
        CompoundTag sync = DataNbt.writeForSync(d);
        assertFalse(sync.contains("OfferSeed"), "seed never ships");
        CompoundTag piece0 = sync.getList("Pieces", net.minecraft.nbt.Tag.TAG_COMPOUND).getCompound(0);
        assertEquals("", piece0.getString("Tag"));
        assertEquals("", piece0.getString("Item"));
        assertEquals("", sync.getString("BuildingTag"));
        assertEquals("minecraft:cobblestone", sync.getString("BuildingItem"));
        assertEquals("", sync.getList("Pouch", net.minecraft.nbt.Tag.TAG_COMPOUND)
                .getCompound(0).getString("Tag"));
        // Persisted tag keeps the originals untouched.
        CompoundTag saved = DataNbt.write(d);
        assertEquals(424242, saved.getLong("OfferSeed"));
        assertEquals(20000, saved.getList("Pieces", net.minecraft.nbt.Tag.TAG_COMPOUND)
                .getCompound(0).getString("Tag").length());
    }

    @Test void syncTagTrimsPiecesToReadCap() {
        BackpackData d = new BackpackData();
        d.initialized = true;
        for (int i = 1; i <= 600; i++) d.pieces.add(new Piece(i, PieceKind.MATERIAL));
        CompoundTag sync = DataNbt.writeForSync(d);
        assertEquals(512, sync.getList("Pieces", net.minecraft.nbt.Tag.TAG_COMPOUND).size());
        assertEquals(600, DataNbt.write(d)
                .getList("Pieces", net.minecraft.nbt.Tag.TAG_COMPOUND).size());
    }

    @Test void readCapsOfferCountTickAndTotalsBelowOverflow() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3);
        t.putBoolean("Initialized", true);
        t.putInt("OfferCount", Integer.MAX_VALUE);
        t.putLong("TickCounter", Long.MAX_VALUE);
        t.putLong("Kills", Long.MAX_VALUE);
        t.putLong("Blocks", Long.MAX_VALUE);
        t.putLong("Eaten", Long.MAX_VALUE);
        BackpackData d = DataNbt.read(t);
        assertEquals(1000000000, d.offerCount);
        assertEquals(1000000000000L, d.tickCounter);
        assertEquals(1000000000000L, d.totalKills);
        assertEquals(1000000000000L, d.totalBlocks);
        assertEquals(1000000000000L, d.totalEaten);
    }

    @Test void syncPacketStaysUnderPayloadLimitAtWorstCase() throws Exception {
        BackpackData d = BackpackData.createStarter(1);
        d.pieces.clear();
        String bigTag = "{x:\"" + "a".repeat(8180) + "\"}";
        for (int i = 0; i < 512; i++) {
            Piece p = new Piece(i + 1, PieceKind.SWORD);
            p.itemId = "minecraft:" + "i".repeat(240);
            p.tag = bigTag;
            d.pieces.add(p);
        }
        CompoundTag sync = DataNbt.writeForSync(d);
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        net.minecraft.nbt.NbtIo.write(sync, new java.io.DataOutputStream(bytes));
        assertTrue(bytes.size() < 1_000_000,
                "512 pieces x 8k tags must fit one payload, was " + bytes.size());
        // The persisted save keeps the original strings untouched.
        CompoundTag save = DataNbt.write(d);
        assertEquals(bigTag, save.getList("Pieces", net.minecraft.nbt.Tag.TAG_COMPOUND)
                .getCompound(0).getString("Tag"));
    }

    @Test void writeSurvivesNullPiecesCardsAndPouchSlots() {
        BackpackData d = BackpackData.createStarter(1);
        d.pieces.add(null);
        d.pouch[0] = null;
        d.issuedOffer = new java.util.ArrayList<>(
                java.util.Arrays.asList(UpgradeCard.BLADE, null));
        d.issuedOfferCount = d.offerCount;
        CompoundTag t = assertDoesNotThrow(() -> DataNbt.write(d));
        assertEquals(d.pieces.size() - 1,
                t.getList("Pieces", net.minecraft.nbt.Tag.TAG_COMPOUND).size());
        assertDoesNotThrow(() -> DataNbt.writeForSync(d));
    }

    @Test void readCapsHugeCardArrayAndItemIds() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3);
        t.putBoolean("Initialized", true);
        int[] huge = new int[1_000_000];
        java.util.Arrays.fill(huge, 999);
        huge[0] = UpgradeCard.BLADE.ordinal();
        t.putInt("Pending", 1); // snapshot only exists mid-offer (第7批)
        t.putIntArray("OfferCards", huge);
        t.putString("BuildingItem", "minecraft:" + "x".repeat(1000));
        t.putInt("BuildingCount", 5);
        BackpackData d = assertDoesNotThrow(() -> DataNbt.read(t));
        assertEquals(java.util.List.of(UpgradeCard.BLADE), d.issuedOffer);
        assertEquals("", d.buildingItemId, "over-long item id is corrupt");
        assertEquals(0, d.buildingCount);
    }

    // --- 0.9.0: puzzle shapes ---
    @Test void puzzleShapeRoundTripsThroughSaveAndSync() {
        BackpackData d = BackpackData.createStarter(7);
        for (PuzzleShape shape : PuzzleShape.values()) {
            Piece p = new Piece(d.allocPieceId(), PieceKind.PUZZLE);
            p.setPuzzleShape(shape);
            p.itemId = "puzzlebackpack:puzzle_piece";
            d.pieces.add(p);
        }
        // persisted save and client sync share the same serialization
        for (CompoundTag tag : new CompoundTag[]{DataNbt.write(d), DataNbt.writeForSync(d)}) {
            BackpackData e = DataNbt.read(tag);
            java.util.List<PuzzleShape> shapes = e.trayPuzzlePieces().stream()
                    .map(p -> p.puzzleShape).toList();
            assertEquals(java.util.List.of(PuzzleShape.values()), shapes);
            for (Piece p : e.trayPuzzlePieces())
                assertEquals(p.puzzleShape.cellCount, p.puzzleSize,
                        "size follows shape, not clamped to 2");
        }
    }

    @Test void oldSavePuzzleShapeDerivedFromSize() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3);
        t.putBoolean("Initialized", true);
        ListTag pieces = new ListTag();
        // {PuzzleSize, PuzzleShape or null} -> expected shape
        Object[][] cases = {
                {2, null, PuzzleShape.DOMINO},   // old 2-cell piece
                {1, null, PuzzleShape.SINGLE},   // old split half
                {4, null, PuzzleShape.DOMINO},   // no shape field: size >= 2 is DOMINO
                {2, "NOPE", PuzzleShape.DOMINO}, // corrupt shape name falls back
                {1, "T4", PuzzleShape.T4},       // stored shape wins over stale size
                {2, "L3", PuzzleShape.L3},
        };
        int id = 1;
        for (Object[] c : cases) {
            CompoundTag pt = new CompoundTag();
            pt.putInt("Id", id++);
            pt.putString("Kind", "PUZZLE");
            pt.putInt("PuzzleSize", (Integer) c[0]);
            if (c[1] != null) pt.putString("PuzzleShape", (String) c[1]);
            pieces.add(pt);
        }
        t.put("Pieces", pieces);
        BackpackData d = DataNbt.read(t);
        assertEquals(cases.length, d.pieces.size());
        for (int i = 0; i < cases.length; i++) {
            PuzzleShape want = (PuzzleShape) cases[i][2];
            assertEquals(want, d.pieces.get(i).puzzleShape, "case " + i);
            assertEquals(want.cellCount, d.pieces.get(i).puzzleSize, "case " + i);
        }
    }

    @Test void legacyPiecesWithoutItemIdGetCanonicalSource() {
        // Old saves: no Item key. Every kind must regain a source item
        // so Alt-to-pouch / tray migration never strand or delete it;
        // only a DOMINO puzzle maps back to the puzzle item.
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3);
        t.putBoolean("Initialized", true);
        t.putLong("UnlockedMask", (1L << 15) - 1);
        ListTag pieces = new ListTag();
        String[][] cases = {
                {"SWORD", "DIAMOND", "", "minecraft:diamond_sword"},
                {"AXE", "GOLD", "", "minecraft:golden_axe"},
                {"PICKAXE", "WOOD", "", "minecraft:wooden_pickaxe"},
                {"SHOVEL", "NETHERITE", "", "minecraft:netherite_shovel"},
                {"FOOD", "WOOD", "", "minecraft:bread"},
                {"MATERIAL", "WOOD", "IRON", "minecraft:iron_ingot"},
                {"MATERIAL", "WOOD", "NONE", ""},
                {"GEAR", "WOOD", "", "puzzlebackpack:gear"},
        };
        int id = 1;
        for (String[] c : cases) {
            CompoundTag pt = new CompoundTag();
            pt.putInt("Id", id++);
            pt.putString("Kind", c[0]);
            pt.putString("Tier", c[1]);
            if (!c[2].isEmpty()) pt.putString("Material", c[2]);
            pieces.add(pt);
        }
        for (PuzzleShape shape : new PuzzleShape[]{
                PuzzleShape.SINGLE, PuzzleShape.DOMINO, PuzzleShape.T4}) {
            CompoundTag pt = new CompoundTag();
            pt.putInt("Id", id++);
            pt.putString("Kind", "PUZZLE");
            pt.putString("PuzzleShape", shape.name());
            pieces.add(pt);
        }
        t.put("Pieces", pieces);
        BackpackData d = DataNbt.read(t);
        assertEquals(cases.length + 3, d.pieces.size());
        for (int i = 0; i < cases.length; i++)
            assertEquals(cases[i][3], d.pieces.get(i).itemId, cases[i][0]);
        assertEquals("", d.pieces.get(cases.length).itemId, "SINGLE: no recycle item");
        assertEquals("puzzlebackpack:puzzle_piece",
                d.pieces.get(cases.length + 1).itemId, "DOMINO maps to the item");
        assertEquals("", d.pieces.get(cases.length + 2).itemId,
                "T4 must not collapse into a 2-cell item");
    }

    @Test void readIssuesOfferWhenPendingButNoSnapshot() {
        // 自迭代第2批: legacy save with pending upgrades and no
        // OfferCards must issue server-side on load (client has no seed).
        BackpackData d = BackpackData.createStarter(987654);
        d.level = 3;
        d.pendingUpgrades = 1;
        d.issuedOffer = null;
        CompoundTag t = DataNbt.write(d);
        assertFalse(t.contains("OfferCards"));
        BackpackData e = DataNbt.read(t);
        assertNotNull(e.issuedOffer, "offer issued on load");
        assertEquals(3, e.issuedOffer.size());
        assertEquals(e.offerCount, e.issuedOfferCount);
        // And the sync packet now carries the issued group.
        assertTrue(DataNbt.writeForSync(e).contains("OfferCardNames"));
    }

    // --- 自迭代第7批: 同步/持久化/多人边界 ---
    @Test void renamedBuildingStackSurvivesButShulkerClamps() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3); t.putBoolean("Initialized", true);
        t.putString("BuildingItem", "minecraft:cobblestone");
        t.putInt("BuildingCount", 64);
        t.putString("BuildingTag", "{display:{Name:'{\"text\":\"x\"}'}}");
        assertEquals(64, DataNbt.read(t).buildingCount,
                "renamed stackable blocks must not clamp to 1");
        t.putString("BuildingItem", "minecraft:shulker_box");
        t.putString("BuildingTag", "{BlockEntityTag:{Items:[]}}");
        assertEquals(1, DataNbt.read(t).buildingCount,
                "block-entity contents must never stack-duplicate");
        t.putString("BuildingTag", "{not valid snbt");
        assertEquals(1, DataNbt.read(t).buildingCount,
                "unparseable tag clamps safe");
    }

    @Test void tagByteCapRejectsUnpersistableUnicodeTag() {
        // 30000 CJK chars < 32767 char cap but ~90000 modified-UTF-8
        // bytes > writeUTF's 65535 limit: persisting it would throw
        // while vanilla writes the whole player file.
        BackpackData d = BackpackData.createStarter(1);
        d.pieces.get(0).tag = "{x:\"" + "\u4e2d".repeat(30000) + "\"}";
        CompoundTag written = DataNbt.write(d);
        String stored = written.getList("Pieces", net.minecraft.nbt.Tag.TAG_COMPOUND)
                .getCompound(0).getString("Tag");
        assertEquals("", stored, "unpersistable tag dropped at write, logged");
        // And a hand-crafted save carrying one is refused on read.
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3); t.putBoolean("Initialized", true);
        ListTag pieces = new ListTag();
        CompoundTag pt = new CompoundTag();
        pt.putInt("Id", 1); pt.putString("Kind", "GEAR");
        pt.putString("Tag", "{x:\"" + "\u4e2d".repeat(30000) + "\"}");
        pieces.add(pt); t.put("Pieces", pieces);
        assertEquals("", DataNbt.read(t).pieces.get(0).tag);
        // A tag under both caps still round-trips.
        d.pieces.get(0).tag = "{x:\"" + "\u4e2d".repeat(10000) + "\"}";
        assertEquals(d.pieces.get(0).tag,
                DataNbt.read(DataNbt.write(d)).pieces.get(0).tag);
    }

    @Test void staleOfferDroppedWhenNothingPending() {
        CompoundTag t = DataNbt.write(BackpackData.createStarter(99));
        t.putInt("Pending", 0);
        t.putIntArray("OfferCards", new int[]{UpgradeCard.BLADE.ordinal()});
        t.putIntArray("RerollExcluded", new int[]{UpgradeCard.GEAR.ordinal()});
        BackpackData d = DataNbt.read(t);
        assertNull(d.issuedOffer, "stale snapshot must not resurrect at next level");
        assertNull(d.rerollExcluded);
        // Level-up then issues a fresh full group.
        d.addExperienceFromOrb(20);
        assertNotNull(d.issuedOffer);
        assertEquals(3, d.issuedOffer.size());
    }

    @Test void trayPieceCorruptCoordsNormalized() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3); t.putBoolean("Initialized", true);
        ListTag pieces = new ListTag();
        CompoundTag pt = new CompoundTag();
        pt.putInt("Id", 1); pt.putString("Kind", "PUZZLE");
        pt.putString("PuzzleShape", "DOMINO");
        pt.putBoolean("InGrid", false);
        pt.putInt("X", 999999); pt.putInt("Y", -999999);
        pieces.add(pt); t.put("Pieces", pieces);
        Piece p = DataNbt.read(t).pieces.get(0);
        assertEquals(-1, p.x); assertEquals(-1, p.y);
    }

    /** 100条#73: 500-piece save/load + tick stays fast and intact. */
    @Test void stressFiveHundredPieces() {
        BackpackData d = BackpackData.createStarter(9);
        for (int i = 0; i < 500; i++) {
            Piece p = new Piece(d.allocPieceId(), PieceKind.MATERIAL);
            p.itemId = "minecraft:coal"; p.count = 64;
            d.pieces.add(p);
        }
        long t0 = System.nanoTime();
        BackpackData e = DataNbt.read(DataNbt.write(d));
        for (int i = 0; i < 100; i++) e.tickCooldowns();
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(e.pieces.size() >= 500, "pieces survive: " + e.pieces.size());
        assertTrue(ms < 5000, "500-piece round-trip+100 ticks took " + ms + "ms");
    }

    /** 100条#82: randomized round-trip keeps core fields. */
    @Test void randomizedRoundTrip() {
        java.util.Random r = new java.util.Random(42);
        for (int trial = 0; trial < 50; trial++) {
            BackpackData d = BackpackData.createStarter(r.nextLong());
            d.level = 1 + r.nextInt(50);
            d.xp = r.nextInt(200);
            d.speedBonusPercent = r.nextInt(200);
            d.magnetStacks = r.nextInt(6);
            d.swiftStacks = r.nextInt(6);
            d.pouchAdd("minecraft:gold_ingot", r.nextInt(64), 64);
            BackpackData e = DataNbt.read(DataNbt.write(d));
            assertEquals(d.level, e.level);
            assertEquals(d.speedBonusPercent, e.speedBonusPercent);
            assertEquals(d.magnetStacks, e.magnetStacks);
            assertEquals(d.swiftStacks, e.swiftStacks);
            assertEquals(d.pouchCount("minecraft:gold_ingot"),
                    e.pouchCount("minecraft:gold_ingot"));
        }
    }

    // --- 0.12.4: new backpacks start at 9/54; old saves keep their cells ---

    private static long legacy15Mask() {
        BackpackData old = new BackpackData();
        old.unlockLegacyStarterShape();
        return old.unlockedMask();
    }

    @Test void newBackpackStartsAt9AndSurvivesSaveLoad() {
        BackpackData d = BackpackData.createStarter(11);
        assertEquals(9, d.unlockedCount());
        BackpackData e = DataNbt.read(DataNbt.write(d));
        assertEquals(9, e.unlockedCount());
        assertEquals(d.unlockedMask(), e.unlockedMask());
        for (Piece pc : e.gridPieces())
            for (int[] c : pc.cells())
                assertTrue(e.isUnlocked(pc.x + c[0], pc.y + c[1]));
    }

    @Test void oldSaveWith15StarterCellsKeepsAll15() {
        CompoundTag t = DataNbt.write(BackpackData.createStarter(12));
        t.putLong("UnlockedMask", legacy15Mask());
        BackpackData e = DataNbt.read(t);
        assertEquals(15, e.unlockedCount(), "old 15-cell save is not cut back to 9");
        assertEquals(legacy15Mask(), e.unlockedMask());
        // and stays 15 after the next save
        assertEquals(15, DataNbt.read(DataNbt.write(e)).unlockedCount());
    }

    @Test void oldSaveExpandedBeyond15KeepsEveryCell() {
        CompoundTag t = DataNbt.write(BackpackData.createStarter(13));
        long mask = legacy15Mask() | (1L << 0) | (1L << 8) | (1L << 53) | (1L << (5 * 9 + 4));
        t.putLong("UnlockedMask", mask);
        BackpackData e = DataNbt.read(t);
        assertEquals(mask, e.unlockedMask());
        assertEquals(19, e.unlockedCount());
    }

    @Test void oldSaveBetween9And15IsNeitherRaisedNorCut() {
        CompoundTag t = DataNbt.write(BackpackData.createStarter(14));
        long mask = legacy15Mask() & ~(1L << (1 * 9 + 2)) & ~(1L << (3 * 9 + 2));
        t.putLong("UnlockedMask", mask);
        BackpackData e = DataNbt.read(t);
        assertEquals(13, e.unlockedCount());
        assertEquals(mask, e.unlockedMask());
    }

    @Test void oldInitializedSaveWithoutUnlockDataKeepsLegacy15() {
        CompoundTag t = new CompoundTag();
        t.putInt("Version", 3);
        t.putBoolean("Initialized", true);
        t.putInt("Level", 2);
        BackpackData e = DataNbt.read(t);
        assertEquals(Core.LEGACY_START_UNLOCKED, e.unlockedCount());
        assertEquals(legacy15Mask(), e.unlockedMask());
    }

    @Test void corruptMaskBelow9IsToppedUpTo9Only() {
        CompoundTag t = DataNbt.write(BackpackData.createStarter(15));
        t.putLong("UnlockedMask", 0L);
        BackpackData e = DataNbt.read(t);
        assertEquals(9, e.unlockedCount());
    }
}
