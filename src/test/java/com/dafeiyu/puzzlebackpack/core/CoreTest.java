package com.dafeiyu.puzzlebackpack.core;

import com.dafeiyu.puzzlebackpack.core.Core.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.function.Predicate;

class CoreTest {

    /** Force-pick a card by advancing the offer counter until it appears. */
    private static boolean pick(BackpackData d, UpgradeCard card) {
        for (int i = 0; i < 500; i++) {
            d.pendingUpgrades = 1;
            if (d.upgradeChoices().contains(card)) return d.chooseUpgrade(card);
            d.offerCount++;
        }
        return false;
    }

    private static java.util.Set<String> cellSet(List<int[]> cells) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (int[] c : cells) out.add(c[0] + "," + c[1]);
        return out;
    }

    @Test void starterBoardIs9x6With9UnlockedLikeVideo() {
        BackpackData d = BackpackData.createStarter(42);
        assertEquals(9, d.width()); assertEquals(6, d.height());
        assertEquals(9, Core.START_UNLOCKED);
        assertEquals(9, d.unlockedCount());
        assertEquals(9, d.capacity());
        // video opening board: centred 3x3 block, x 3..5, y 1..3
        for (int y = 0; y < 6; y++)
            for (int x = 0; x < 9; x++)
                assertEquals(x >= 3 && x <= 5 && y >= 1 && y <= 3, d.isUnlocked(x, y),
                        "cell " + x + "," + y);
        assertEquals(9, d.occupiedCells(), "pickaxe T4 + axe L3 + sword 2 fill the 3x3");
        assertTrue(d.gridPieces().stream().anyMatch(p -> p.kind == PieceKind.SWORD));
        assertTrue(d.gridPieces().stream().anyMatch(p -> p.kind == PieceKind.AXE));
        assertTrue(d.gridPieces().stream().anyMatch(p -> p.kind == PieceKind.PICKAXE));
        // tray is puzzle-only and starts empty; shovel waits in the pouch
        assertTrue(d.trayPieces().isEmpty(), "tray puzzle-only, starts x0");
        assertTrue(java.util.Arrays.stream(d.pouch)
                .anyMatch(s2 -> s2.itemId.equals("minecraft:wooden_shovel")));
        assertTrue(java.util.Arrays.stream(d.pouch)
                .anyMatch(s2 -> s2.itemId.equals("minecraft:coal")));
        int toolCells = d.gridPieces().stream().filter(Piece::isTool)
                .mapToInt(Piece::cellCount).sum();
        assertTrue(toolCells <= 12, "toolCells=" + toolCells);
        // every grid piece sits on unlocked cells
        for (Piece p : d.gridPieces())
            for (int[] c : p.cells()) assertTrue(d.isUnlocked(p.x + c[0], p.y + c[1]));
    }

    @Test void defaultTargetsPetOnPlayerOff() {
        BackpackData d = BackpackData.createStarter(1);
        assertTrue((d.autoTargetMask & Core.TARGET_HOSTILE) != 0);
        assertTrue((d.autoTargetMask & Core.TARGET_NEUTRAL) != 0);
        assertTrue((d.autoTargetMask & Core.TARGET_ANIMAL) != 0);
        assertTrue((d.autoTargetMask & Core.TARGET_PET) != 0, "pet defaults on");
        assertEquals(0, d.autoTargetMask & Core.TARGET_PLAYER, "player defaults off");
    }

    @Test void expansionCardGivesTrayPiecesThenDragUnlocks() {
        BackpackData d = BackpackData.createStarter(1);
        int unlockedBefore = d.unlockedCount();
        assertEquals(4, d.nextStageGain(), "level 1 expansion grants 4 cells");
        assertTrue(pick(d, UpgradeCard.BACKPACK));
        assertEquals(unlockedBefore, d.unlockedCount(), "card alone unlocks nothing");
        assertEquals(4, d.trayPuzzleCells(), "granted shapes total the grant");
        assertFalse(d.trayPuzzlePieces().isEmpty());
        for (Piece p : d.trayPuzzlePieces()) {
            assertEquals(p.puzzleShape.cellCount, p.puzzleSize, "shape/size in sync");
            assertEquals(p.puzzleSize, p.cellCount());
            assertEquals("puzzlebackpack:puzzle_piece", p.itemId);
        }
        Piece piece = d.trayPuzzlePieces().get(0);
        // cannot drop onto already-unlocked cells (every shape covers its origin)
        assertFalse(d.canPlacePuzzle(piece, 2, 1, 0));
        assertFalse(d.placePuzzlePiece(piece.id, 2, 1, 0));
        // drag onto locked cells unlocks exactly the shape's cells
        boolean placed = false;
        for (int rot = 0; rot < 4 && !placed; rot++)
            for (int y = 0; y < 6 && !placed; y++)
                for (int x = 0; x < 9 && !placed; x++)
                    if (d.canPlacePuzzle(piece, x, y, rot)) {
                        int cells = piece.cellCount();
                        assertTrue(d.placePuzzlePiece(piece.id, x, y, rot));
                        assertEquals(unlockedBefore + cells, d.unlockedCount());
                        placed = true;
                    }
        assertTrue(placed, "granted shape fits somewhere on the locked board");
        assertNull(d.byId(piece.id), "piece is consumed");
    }

    @Test void splitPuzzleThenPlaceSingles() {
        BackpackData d = BackpackData.createStarter(1);
        assertTrue(d.trayPuzzlePieces().isEmpty(), "video: puzzle tray starts at x0");
        Piece puzzle = new Piece(d.allocPieceId(), PieceKind.PUZZLE);
        puzzle.setPuzzleShape(PuzzleShape.DOMINO);
        puzzle.itemId = "puzzlebackpack:puzzle_piece";
        d.pieces.add(puzzle);
        assertTrue(d.splitPuzzle(puzzle.id));
        assertEquals(2, d.trayPuzzlePieces().size());
        for (Piece p : List.copyOf(d.trayPuzzlePieces())) {
            assertEquals(PuzzleShape.SINGLE, p.puzzleShape);
            assertEquals(1, p.puzzleSize);
            assertEquals("puzzlebackpack:puzzle_piece", p.itemId, "itemId retained");
        }
        int before = d.unlockedCount();
        Piece single = d.trayPuzzlePieces().get(0);
        assertTrue(d.placePuzzlePiece(single.id, 0, 0, 0));
        assertEquals(before + 1, d.unlockedCount());
        // tools can never be split; 1-cell piece cannot split again
        Piece sword = d.gridPieces().stream().filter(p -> p.kind == PieceKind.SWORD).findFirst().orElseThrow();
        assertFalse(d.splitPuzzle(sword.id));
        assertFalse(d.splitPuzzle(d.trayPuzzlePieces().get(0).id));
    }

    @Test void piecesCannotSitOnLockedCells() {
        BackpackData d = BackpackData.createStarter(1);
        Piece shovel = new Piece(999, PieceKind.SHOVEL); // dragged from pouch
        assertFalse(d.canPlace(shovel, 0, 0, 0), "top-left is locked");
        assertFalse(d.movePiece(shovel.id, 7, 4, 0), "bottom-right is locked");
        // 0.12.4: the video's 3x3 starter block is filled by the three
        // tools, so the pouch shovel needs unlocked cells first.
        boolean fits = false;
        for (int r = 0; r < 4 && !fits; r++)
            for (int y = 0; y < 6 && !fits; y++)
                for (int x = 0; x < 9 && !fits; x++) fits = d.canPlace(shovel, x, y, r);
        assertFalse(fits, "no free cell in the full 3x3 starter block");
        // right-hand 2-wide strip beside the block: room for the small-T shovel
        for (int y = 1; y <= 3; y++)
            for (int x = 6; x <= 7; x++) d.unlocked[y * 9 + x] = true;
        for (int r = 0; r < 4 && !fits; r++)
            for (int y = 0; y < 6 && !fits; y++)
                for (int x = 0; x < 9 && !fits; x++) fits = d.canPlace(shovel, x, y, r);
        assertTrue(fits, "shovel fits once neighbouring cells are unlocked");
    }

    @Test void loopSpeedPlus5AndPlus8Stack() {
        BackpackData d = BackpackData.createStarter(3);
        Piece sword = d.gridPieces().stream().filter(p -> p.kind == PieceKind.SWORD).findFirst().orElseThrow();
        int cd0 = d.effectiveCooldown(sword);
        assertTrue(pick(d, UpgradeCard.LOOP_SPEED));
        assertEquals(5, d.speedBonusPercent, "+5% not +50%");
        assertTrue(pick(d, UpgradeCard.LOOP_SPEED));
        assertEquals(10, d.speedBonusPercent, "stacks additively");
        assertTrue(pick(d, UpgradeCard.LOOP_SPEED_8));
        assertEquals(18, d.speedBonusPercent, "+8% version stacks too");
        assertTrue(d.effectiveCooldown(sword) < cd0);
        // exact formula: round(40 * 100/118) = 34
        assertEquals(34, d.effectiveCooldown(sword));
    }

    @Test void vitalityCapsAt60AndLeavesPool() {
        BackpackData d = BackpackData.createStarter(1);
        assertEquals(20, d.maxHealth());
        d.vitality = 19;
        assertEquals(58, d.maxHealth());
        assertTrue(pick(d, UpgradeCard.VITALITY));
        assertEquals(60, d.maxHealth(), "three rows of hearts cap");
        assertTrue(d.vitalityAtCap());
        for (int i = 0; i < 50; i++) {
            d.offerCount = i;
            assertFalse(d.upgradeChoices().contains(UpgradeCard.VITALITY),
                    "capped vitality must leave the pool");
        }
        d.vitality = 99; // legacy over-stack still caps
        assertEquals(60, d.maxHealth());
    }

    @Test void expansionPityAfterTwoMisses() {
        // Direct: pity counter at 2 guarantees expansion in the offer.
        BackpackData d = BackpackData.createStarter(1);
        d.choicesSinceExpansion = 2;
        assertTrue(d.upgradeChoices().contains(UpgradeCard.BACKPACK));
        // End-to-end: find a seed whose first two offers miss expansion,
        // choose from both, third offer must contain it.
        boolean verified = false;
        for (long seed = 0; seed < 20000 && !verified; seed++) {
            BackpackData t = BackpackData.createStarter(seed);
            if (t.upgradeChoices().contains(UpgradeCard.BACKPACK)) continue;
            BackpackData probe = BackpackData.createStarter(seed);
            probe.offerCount = 1;
            if (probe.upgradeChoices().contains(UpgradeCard.BACKPACK)) continue;
            t.pendingUpgrades = 1;
            UpgradeCard first = t.upgradeChoices().get(0);
            assertTrue(t.chooseUpgrade(first));
            assertEquals(1, t.choicesSinceExpansion);
            t.pendingUpgrades = 1;
            assertFalse(t.upgradeChoices().contains(UpgradeCard.BACKPACK));
            assertTrue(t.chooseUpgrade(t.upgradeChoices().get(0)));
            assertEquals(2, t.choicesSinceExpansion);
            assertTrue(t.upgradeChoices().contains(UpgradeCard.BACKPACK),
                    "third offer is pity-guaranteed");
            verified = true;
        }
        assertTrue(verified, "expected a seed with two expansion misses");
    }

    @Test void expansionLeavesPoolWhenBoardFull() {
        BackpackData d = BackpackData.createStarter(1);
        d.unlockFirstCells(54);
        assertEquals(54, d.unlockedCount());
        assertFalse(d.upgradeChoices().contains(UpgradeCard.BACKPACK));
        // tray puzzle cells also count towards full
        BackpackData e = BackpackData.createStarter(1);
        assertTrue(pick(e, UpgradeCard.BACKPACK)); // 4 tray cells at level 1
        e.unlockFirstCells(52);
        assertEquals(4, e.trayPuzzleCells());
        assertFalse(e.upgradeChoices().contains(UpgradeCard.BACKPACK));
    }

    @Test void shovelIsToolWithSmallTShapeAndModeCycle() {
        Piece shovel = new Piece(1, PieceKind.SHOVEL);
        assertTrue(shovel.isTool());
        assertEquals(3, shovel.cellCount(), "small T = 3 cells");
        assertEquals(ToolTier.WOOD.shovelCd, ToolTier.WOOD.baseCooldown(PieceKind.SHOVEL));
        BackpackData d = BackpackData.createStarter(1);
        Piece s = new Piece(999, PieceKind.SHOVEL); d.pieces.add(s);
        assertEquals(ToolMode.AUTO, s.mode);
        assertTrue(d.cycleToolMode(s.id)); assertEquals(ToolMode.MANUAL, s.mode);
        assertTrue(d.cycleToolMode(s.id)); assertEquals(ToolMode.DISABLED, s.mode);
        assertEquals("X", s.mode.letter);
        assertTrue(d.cycleToolMode(s.id)); assertEquals(ToolMode.AUTO, s.mode);
        // non-tools have no mode cycle (right-click puzzle splits instead)
        assertTrue(pick(d, UpgradeCard.BACKPACK));
        Piece puzzle = d.trayPuzzlePieces().get(0);
        assertFalse(d.cycleToolMode(puzzle.id));
    }

    @Test void materialStacksInOneCellWithCount() {
        BackpackData d = BackpackData.createStarter(1);
        // No grid material yet: stays in the pouch, never the tray.
        assertNull(d.addMaterialCount(Material.COAL, "minecraft:coal", 45));
        Piece coal = new Piece(998, PieceKind.MATERIAL);
        coal.material = Material.COAL; coal.itemId = "minecraft:coal";
        coal.inGrid = true; coal.x = 6; coal.y = 2; coal.count = 1;
        d.pieces.add(coal);
        assertSame(coal, d.addMaterialCount(Material.COAL, "minecraft:coal", 45));
        assertEquals(46, coal.count, "grid coal 1 + 45 merges to x46");
        long coalPieces = d.pieces.stream()
                .filter(p -> p.kind == PieceKind.MATERIAL && p.material == Material.COAL).count();
        assertEquals(1, coalPieces, "one cell only");
        assertNull(d.addMaterialCount(Material.IRON, "minecraft:iron_ingot", 3),
                "iron not in grid: pouch drag creates the piece");
    }

    @Test void trayHoldsPuzzlePiecesOnly() {
        BackpackData d = BackpackData.createStarter(1);
        Piece legacy = new Piece(997, PieceKind.GEAR); // old-save tray gear
        d.pieces.add(legacy);
        assertTrue(d.trayPieces().stream().allMatch(p -> p.kind == PieceKind.PUZZLE));
        assertEquals(java.util.List.of(legacy), d.strandedPieces(),
                "server migrates stranded pieces to the pouch");
        assertFalse(d.pieceToTray(d.gridPieces().get(0).id),
                "pieces no longer park in the tray");
    }

    @Test void hourglassRefreshesNeighboursEvery10Seconds() {
        BackpackData d = new BackpackData();
        d.initialized = true;
        d.unlockStarterShape();
        Piece sword = new Piece(1, PieceKind.SWORD); sword.inGrid = true; sword.x = 2; sword.y = 1;
        Piece glass = new Piece(2, PieceKind.HOURGLASS); glass.inGrid = true; glass.x = 3; glass.y = 1;
        Piece axe = new Piece(3, PieceKind.AXE); axe.inGrid = true; axe.x = 5; axe.y = 1;
        d.pieces.addAll(List.of(sword, glass, axe));
        sword.cooldown = 100; axe.cooldown = 100;
        for (int i = 0; i < 199; i++) d.tickCooldowns();
        assertEquals(0, sword.cooldown, "199 ticks of decay already zeroed 100");
        sword.cooldown = 50; axe.cooldown = 50;
        d.tickCooldowns(); // tick 200: hourglass fires
        assertEquals(0, sword.cooldown, "neighbour refreshed");
        assertEquals(49, axe.cooldown, "non-neighbour only decays");
        // hourglass card delivers the piece
        BackpackData e = BackpackData.createStarter(5);
        assertTrue(pick(e, UpgradeCard.HOURGLASS));
        assertTrue(java.util.Arrays.stream(e.pouch)
                .anyMatch(s2 -> s2.itemId.equals("puzzlebackpack:hourglass")),
                "hourglass reward goes to the pouch, not the tray");
    }

    @Test void gearMakesNeighbouringToolsCutEachOther() {
        BackpackData d = BackpackData.createStarter(1);
        d.pieces.clear();
        Piece s = new Piece(1, PieceKind.SWORD); s.inGrid = true; s.x = 2; s.y = 1;
        Piece g = new Piece(2, PieceKind.GEAR); g.inGrid = true; g.x = 3; g.y = 1;
        Piece a = new Piece(3, PieceKind.AXE); a.inGrid = true; a.x = 4; a.y = 1; a.cooldown = 100;
        Piece far = new Piece(4, PieceKind.PICKAXE); far.inGrid = true; far.x = 2; far.y = 3;
        far.cooldown = 100;
        d.pieces.addAll(List.of(s, g, a, far));
        d.onToolTriggered(s);
        assertEquals(60, a.cooldown, "100 - 40 ticks (2s) via shared gear");
        assertEquals(100, far.cooldown, "tool not touching the gear is untouched");
        assertTrue(s.cooldown > 0);
    }

    @Test void killingCardLateAndSupplementEffect() {
        BackpackData d = BackpackData.createStarter(9);
        assertEquals(0, d.killHealAmount());
        for (int i = 0; i < 100; i++) {
            d.offerCount = i;
            assertFalse(d.upgradeChoices().contains(UpgradeCard.KILLING),
                    "killing is a late card, gated by level");
        }
        d.level = Core.KILLING_MIN_LEVEL;
        assertTrue(pick(d, UpgradeCard.KILLING));
        assertEquals(1, d.killingStacks);
        assertEquals(1.0f, d.killHealAmount());
        // killing/bone never grant XP: orbs only (user hard requirement)
        assertEquals(0, d.xp);
    }

    @Test void xpOnlyFromOrbsRisingThresholds() {
        BackpackData d = BackpackData.createStarter(1);
        assertEquals(20, d.xpForNextLevel());
        assertEquals(0, d.addExperienceFromOrb(19));
        assertEquals(1, d.level); assertEquals(0, d.pendingUpgrades);
        assertEquals(1, d.addExperienceFromOrb(1));
        assertEquals(2, d.level); assertEquals(1, d.pendingUpgrades);
        assertEquals(30, d.xpForNextLevel());
        assertEquals(2, d.addExperienceFromOrb(70)); // 30 + 40
        assertEquals(4, d.level); assertEquals(50, d.xpForNextLevel());
    }

    @Test void pouchIsRealEightSlotsAndFullLeavesRemainder() {
        BackpackData d = BackpackData.createStarter(1);
        assertEquals(8, Core.POUCH_SLOTS);
        // starter uses 5 slots (gear/bread + shovel/coal/iron); 3 more fill all 8
        assertEquals(0, d.pouchAdd("minecraft:cobblestone", 64, 64));
        assertEquals(0, d.pouchAdd("minecraft:stone", 64, 64));
        assertEquals(0, d.pouchAdd("minecraft:sand", 64, 64));
        assertEquals(10, d.pouchAdd("minecraft:apple", 10, 64));
        assertEquals(5, d.pouchAdd("minecraft:cobblestone", 5, 64));
        assertFalse(d.pouchCanFit("minecraft:apple", 1, 64));
        assertTrue(d.pouchConsume("minecraft:stone", 64));
        assertTrue(d.pouchCanFit("minecraft:apple", 10, 64));
        assertEquals(0, d.pouchAdd("minecraft:apple", 10, 64));
    }

    @Test void repairCardOnlyWhenSomethingDamaged() {
        BackpackData d = BackpackData.createStarter(5);
        for (int i = 0; i < 200; i++) {
            d.offerCount = i;
            assertFalse(d.upgradeChoices().contains(UpgradeCard.REPAIR),
                    "no dead repair card at full durability");
        }
        Piece sword = d.gridPieces().stream().filter(p -> p.kind == PieceKind.SWORD)
                .findFirst().orElseThrow();
        sword.durability -= 10;
        assertTrue(pick(d, UpgradeCard.REPAIR));
        assertEquals(sword.maxDurability, sword.durability);
    }

    @Test void pouchPreservesToolDurability() {
        BackpackData d = BackpackData.createStarter(1);
        assertEquals(0, d.pouchAdd("minecraft:iron_sword", 1, 1, 37));
        PouchSlot slot = null;
        for (PouchSlot s : d.pouch) if (!s.empty()) slot = s;
        assertNotNull(slot);
        assertEquals(37, slot.durability, "worn tool does not come back full");
        assertTrue(d.pouchConsume("minecraft:iron_sword", 1));
        assertTrue(slot.empty());
        assertEquals(-1, slot.durability);
    }

    @Test void rerollCostsTwoGoldFromPouch() {
        BackpackData d = BackpackData.createStarter(7);
        d.pendingUpgrades = 1;
        assertFalse(d.reroll());
        d.pouchAdd("minecraft:gold_ingot", 2, 64);
        assertTrue(d.reroll());
        assertEquals(0, d.pouchCount("minecraft:gold_ingot"));
        assertEquals(3, d.upgradeChoices().size());
    }

    @Test void placementCollisionAndBounds() {
        BackpackData d = BackpackData.createStarter(1);
        Piece sword = d.gridPieces().stream().filter(p -> p.kind == PieceKind.SWORD).findFirst().orElseThrow();
        assertFalse(d.canPlace(sword, 3, 1, 0), "gear/axe occupy there");
        assertTrue(d.canPlace(sword, 5, 2, 0), "its own cells");
        assertFalse(d.canPlace(sword, 5, 3, 1), "horizontal needs cells that start locked");
        d.unlocked[3 * 9 + 6] = true;
        assertTrue(d.canPlace(sword, 5, 3, 1), "horizontal once (6,3) is unlocked");
    }

    @Test void materialAndMirrorBonuses() {
        BackpackData d = new BackpackData();
        d.initialized = true;
        d.unlockStarterShape();
        Piece iron = new Piece(1, PieceKind.MATERIAL); iron.material = Material.IRON;
        iron.inGrid = true; iron.x = 2; iron.y = 1;
        Piece mirror = new Piece(2, PieceKind.MIRROR); mirror.inGrid = true; mirror.x = 3; mirror.y = 1;
        Piece sword = new Piece(3, PieceKind.SWORD); sword.inGrid = true; sword.x = 4; sword.y = 1;
        d.pieces.addAll(List.of(iron, mirror, sword));
        // iron -> mirror -> sword: +2 damage copied through mirror
        assertEquals(ToolTier.WOOD.swordDamage + 2, d.swordDamage(sword));
        mirror.x = 6;
        iron.x = 3;
        assertEquals(ToolTier.WOOD.swordDamage + 2, d.swordDamage(sword), "direct adjacency");
        iron.x = 4; iron.y = 3;
        assertEquals(ToolTier.WOOD.swordDamage, d.swordDamage(sword),
                "vertical adjacency must not count for materials");
    }

    @Test void cardsReallyApply() {
        BackpackData d = BackpackData.createStarter(3);
        Predicate<UpgradeCard> pickCard = card -> pick(d, card);
        assertTrue(pickCard.test(UpgradeCard.VITALITY)); assertEquals(1, d.vitality);
        assertTrue(pickCard.test(UpgradeCard.BLADE)); assertEquals(2, d.bladeBonus);
        assertTrue(pickCard.test(UpgradeCard.MINER)); assertEquals(1, d.minerBonus);
        assertTrue(pickCard.test(UpgradeCard.HARVEST)); assertEquals(1, d.harvestBonus);
        assertTrue(pickCard.test(UpgradeCard.FRUGAL)); assertEquals(20, d.frugalPercent);
        Piece sword = d.gridPieces().stream().filter(p -> p.kind == PieceKind.SWORD).findFirst().orElseThrow();
        sword.durability = 1;
        assertTrue(pickCard.test(UpgradeCard.REPAIR));
        assertEquals(sword.maxDurability, sword.durability);
        int tray = d.trayPieces().size();
        assertTrue(pickCard.test(UpgradeCard.GEAR));
        assertEquals(tray, d.trayPieces().size(), "gear reward not in tray");
        assertTrue(java.util.Arrays.stream(d.pouch)
                .anyMatch(s2 -> s2.itemId.equals("puzzlebackpack:gear")));
        assertTrue(pickCard.test(UpgradeCard.MIRROR));
        assertEquals(tray, d.trayPieces().size(), "mirror reward not in tray");
        // Bonus materials from the earlier cards fill the pouch, so the
        // mirror may land as a stranded piece (server migrates/drops
        // it) instead of a pouch slot — either way it is not lost.
        assertTrue(java.util.Arrays.stream(d.pouch)
                        .anyMatch(s2 -> s2.itemId.equals("puzzlebackpack:mirror_shard"))
                || d.strandedPieces().stream()
                        .anyMatch(p -> p.itemId.equals("puzzlebackpack:mirror_shard")));
    }

    @Test void buildingSlotCapAndTake() {
        BackpackData d = BackpackData.createStarter(1);
        assertEquals(36, d.buildingAdd("minecraft:cobblestone", 100));
        assertEquals(64, d.buildingCount);
        assertEquals(5, d.buildingAdd("minecraft:dirt", 5), "different block rejected while occupied");
        assertTrue(d.buildingTakeOne());
        assertEquals(63, d.buildingCount);
    }

    @Test void legacyCapacityFoldsIntoUnlockedCount() {
        assertEquals(0, Core.stageFromLegacyCapacity(15));
        assertEquals(2, Core.stageFromLegacyCapacity(30));
        assertEquals(5, Core.stageFromLegacyCapacity(54));
        BackpackData d = new BackpackData();
        d.unlockFirstCells(20);
        assertEquals(20, d.unlockedCount(), "capacity folds to exact unlocked count");
        d.unlockFirstCells(15);
        assertEquals(15, d.unlockedCount());
        assertTrue(d.isUnlocked(2, 1) && d.isUnlocked(6, 3), "starter shape first");
        d.unlockRectangle(5, 3);
        assertEquals(15, d.unlockedCount());
        assertTrue(d.isUnlocked(0, 0) && d.isUnlocked(4, 2), "legacy rectangle anchored at origin");
        // bitmask round-trip (network/save sync of unlocked cells)
        long mask = d.unlockedMask();
        BackpackData e = new BackpackData();
        e.setUnlockedMask(mask);
        assertEquals(15, e.unlockedCount());
        assertEquals(mask, e.unlockedMask());
    }

    @Test void frugalSavesDurability() {
        BackpackData d = BackpackData.createStarter(1);
        d.frugalPercent = 20;
        Piece sword = d.gridPieces().stream().filter(p -> p.kind == PieceKind.SWORD).findFirst().orElseThrow();
        int before = sword.durability;
        assertFalse(d.useDurability(sword, 10));
        assertEquals(before, sword.durability);
        assertTrue(d.useDurability(sword, 50));
        assertEquals(before - 1, sword.durability);
    }

    @Test void hugeOrbValueDoesNotOverflow() {
        BackpackData d = BackpackData.createStarter(1);
        int gained = d.addExperienceFromOrb(Integer.MAX_VALUE);
        assertTrue(gained > 0);
        assertTrue(d.level <= 10000);
        assertTrue(d.xp >= 0);
        assertTrue(d.pendingUpgrades <= 10000);
        assertEquals(0, d.addExperienceFromOrb(-5));
        assertEquals(0, d.addExperienceFromOrb(0));
    }

    @Test void rotationPreservesCellCountForAllKinds() {
        for (PieceKind kind : PieceKind.values())
            for (int size = 1; size <= 2; size++) {
                int base = Core.baseCells(kind, size).size();
                for (int r = 0; r < 4; r++)
                    assertEquals(base, Core.rotatedCells(kind, size, r).size(),
                            kind + " rot " + r);
                // rotation values outside 0..3 wrap
                assertEquals(base, Core.rotatedCells(kind, size, 7).size());
                assertEquals(base, Core.rotatedCells(kind, size, -1).size());
            }
    }

    @Test void mirrorCopyStacksWithDirectGain() {
        BackpackData d = new BackpackData();
        d.initialized = true;
        d.unlockFirstCells(54);
        // iron - mirror - sword - iron : direct +2 and mirrored +2
        Piece ironL = new Piece(1, PieceKind.MATERIAL); ironL.material = Material.IRON;
        ironL.inGrid = true; ironL.x = 1; ironL.y = 1;
        Piece mirror = new Piece(2, PieceKind.MIRROR); mirror.inGrid = true; mirror.x = 2; mirror.y = 1;
        Piece sword = new Piece(3, PieceKind.SWORD); sword.inGrid = true; sword.x = 3; sword.y = 1;
        Piece ironR = new Piece(4, PieceKind.MATERIAL); ironR.material = Material.IRON;
        ironR.inGrid = true; ironR.x = 4; ironR.y = 1;
        d.pieces.addAll(List.of(ironL, mirror, sword, ironR));
        assertEquals(ToolTier.WOOD.swordDamage + 4, d.swordDamage(sword));
    }

    @Test void invalidCountsAndIdsAreRejected() {
        BackpackData d = BackpackData.createStarter(1);
        assertNull(d.addMaterialCount(Material.COAL, "minecraft:coal", 0));
        assertNull(d.addMaterialCount(Material.COAL, "minecraft:coal", -10));
        assertNull(d.addMaterialCount(Material.NONE, "minecraft:stone", 5));
        assertEquals(5, d.pouchAdd("", 5, 64));
        assertEquals(5, d.pouchAdd("minecraft:stone", 5, 0));
        assertEquals(0, d.pouchAdd("minecraft:stone", -3, 64));
        assertFalse(d.pouchCanFit("", 1, 64));
        assertFalse(d.pouchConsume("minecraft:stone", 0));
        assertEquals(5, d.buildingAdd("", 5));
        assertEquals(0, d.buildingAdd("minecraft:stone", -1));
        assertEquals(0, d.buildingCount);
        assertFalse(d.canPlace(null, 2, 1, 0));
    }

    @Test void targetMaskSanitizerStripsGarbage() {
        assertEquals(Core.DEFAULT_TARGET_MASK, Core.sanitizeTargetMask(Core.DEFAULT_TARGET_MASK));
        assertEquals(Core.ALL_TARGET_BITS, Core.sanitizeTargetMask(-1));
        assertEquals(0, Core.sanitizeTargetMask(0));
        assertEquals(Core.TARGET_PET, Core.sanitizeTargetMask(Core.TARGET_PET | 0x4000));
    }

    @Test void killingCardCapsAndLeavesPool() {
        BackpackData d = BackpackData.createStarter(9);
        d.level = Core.KILLING_MIN_LEVEL;
        d.killingStacks = 99;
        assertEquals(5.0f, d.killHealAmount());
        for (int i = 0; i < 50; i++) {
            d.offerCount = i;
            assertFalse(d.upgradeChoices().contains(UpgradeCard.KILLING));
        }
    }

    @Test void pityCounterCappedAtConfigMax() {
        BackpackData d = BackpackData.createStarter(1);
        d.unlockFirstCells(54); // expansion unavailable: offers never contain it
        for (int i = 0; i < 5; i++) {
            d.pendingUpgrades = 1;
            assertTrue(d.chooseUpgrade(d.upgradeChoices().get(0)));
            assertTrue(d.choicesSinceExpansion <= 20); // config pity max (0.12.3)
        }
    }

    @Test void cooldownFloorAndMaterialCap() {
        BackpackData d = BackpackData.createStarter(1);
        Piece sword = d.gridPieces().stream().filter(p -> p.kind == PieceKind.SWORD)
                .findFirst().orElseThrow();
        d.speedBonusPercent = 100000;
        assertEquals(4, d.effectiveCooldown(sword), "cooldown never below 4 ticks");
        assertTrue(d.cooldownReductionPercent(sword) <= 80);
    }

    @Test void pouchDoesNotMergeDifferentDurability() {
        BackpackData d = BackpackData.createStarter(1);
        assertEquals(0, d.pouchAdd("minecraft:iron_sword", 1, 64, 10));
        assertEquals(0, d.pouchAdd("minecraft:iron_sword", 1, 64, 20));
        int slots = 0;
        for (PouchSlot s : d.pouch) if (s.itemId.equals("minecraft:iron_sword")) slots++;
        assertEquals(2, slots, "different remaining durability stays separate");
    }

    @Test void offerPoolAlwaysHasThreeChoices() {
        BackpackData d = BackpackData.createStarter(1);
        d.unlockFirstCells(54);
        d.vitality = 20;
        d.frugalPercent = 80;
        d.killingStacks = 5;
        d.level = 99;
        for (int i = 0; i < 100; i++) {
            d.offerCount = i;
            assertEquals(3, d.upgradeChoices().size());
            assertEquals(3, new java.util.HashSet<>(d.upgradeChoices()).size(),
                    "no duplicate cards in one offer");
        }
    }

    @Test void hourglassInTrayDoesNothing() {
        BackpackData d = BackpackData.createStarter(1);
        Piece glass = new Piece(99, PieceKind.HOURGLASS);
        glass.inGrid = false;
        d.pieces.add(glass);
        Piece sword = d.gridPieces().stream().filter(p -> p.kind == PieceKind.SWORD)
                .findFirst().orElseThrow();
        sword.cooldown = 50;
        d.tickCounter = 199;
        d.tickCooldowns();
        assertEquals(49, sword.cooldown, "tray hourglass must not refresh");
    }

    @Test void gearCutAppliesOncePerTrigger() {
        BackpackData d = new BackpackData();
        d.initialized = true;
        d.unlockFirstCells(54);
        Piece s = new Piece(1, PieceKind.SWORD); s.inGrid = true; s.x = 3; s.y = 2;
        Piece g1 = new Piece(2, PieceKind.GEAR); g1.inGrid = true; g1.x = 2; g1.y = 2;
        Piece g2 = new Piece(3, PieceKind.GEAR); g2.inGrid = true; g2.x = 4; g2.y = 2;
        Piece a = new Piece(4, PieceKind.AXE); a.inGrid = true; a.x = 1; a.y = 2;
        a.cooldown = 100;
        Piece above = new Piece(5, PieceKind.SHOVEL); above.inGrid = true;
        above.x = 2; above.y = 0; above.cooldown = 100;
        d.pieces.addAll(List.of(s, g1, g2, a, above));
        d.onToolTriggered(s);
        assertEquals(60, a.cooldown, "one 2s cut per trigger, not per gear");
        assertEquals(100, above.cooldown, "gear only works left/right (video)");
    }

    @Test void mirrorOnlyCopiesLeftMaterial() {
        BackpackData d = new BackpackData();
        d.initialized = true;
        d.unlockFirstCells(54);
        // sword - mirror - iron (material on the RIGHT): no copy
        Piece sword = new Piece(1, PieceKind.SWORD); sword.inGrid = true; sword.x = 2; sword.y = 1;
        Piece mirror = new Piece(2, PieceKind.MIRROR); mirror.inGrid = true; mirror.x = 3; mirror.y = 1;
        Piece iron = new Piece(3, PieceKind.MATERIAL); iron.material = Material.IRON;
        iron.inGrid = true; iron.x = 4; iron.y = 1;
        d.pieces.addAll(List.of(sword, mirror, iron));
        assertEquals(ToolTier.WOOD.swordDamage, d.swordDamage(sword),
                "mirror copies LEFT material only (card text)");
    }

    @Test void pouchKeepsTagAndDurabilitySeparate() {
        BackpackData d = new BackpackData();
        String tag = "{Enchantments:[{id:\"minecraft:sharpness\",lvl:5s}]}";
        assertEquals(0, d.pouchAdd("minecraft:diamond_sword", 1, 1, 100, tag));
        assertEquals(0, d.pouchAdd("minecraft:diamond_sword", 1, 1, 100, ""));
        assertEquals(tag, d.pouch[0].tag);
        assertEquals("", d.pouch[1].tag);
        assertEquals(1, d.pouch[0].count);
        assertEquals(1, d.pouch[1].count, "tagged/untagged never merge");
    }

    @Test void orbitToolsOnlyAutoGridToolsSorted() {
        BackpackData d = BackpackData.createStarter(1);
        // starter: sword/axe/pickaxe AUTO in grid, shovel in tray
        List<Piece> orbit = d.orbitTools();
        assertEquals(3, orbit.size());
        assertTrue(orbit.stream().allMatch(p -> p.isTool() && p.mode == ToolMode.AUTO));
        for (int i = 1; i < orbit.size(); i++)
            assertTrue(orbit.get(i - 1).id < orbit.get(i).id);
        // MANUAL / DISABLED never orbit
        orbit.get(0).mode = ToolMode.MANUAL;
        orbit.get(1).mode = ToolMode.DISABLED;
        assertEquals(1, d.orbitTools().size());
        // broken AUTO tools still listed (client renders them drooping)
        Piece last = d.orbitTools().get(0);
        last.durability = 0;
        assertEquals(1, d.orbitTools().size());
        assertTrue(d.orbitSignature().contains(":1:"));
    }

    @Test void orbitLayoutRings() {
        assertEquals(0, Core.orbitRing(0));
        assertEquals(0, Core.orbitRing(7));
        assertEquals(1, Core.orbitRing(8));
        assertEquals(3, Core.orbitRing(27 - 1)); // 27 swords -> 4 rings
        assertEquals(8, Core.orbitRingCount(27, 0));
        assertEquals(3, Core.orbitRingCount(27, 3));
        assertEquals(0, Core.orbitRingCount(3, 1));
        assertTrue(Core.orbitRadius(1) > Core.orbitRadius(0));
        assertTrue(Core.orbitHeight(1) > Core.orbitHeight(0));
        assertTrue(Core.orbitScale(27, 3) >= 0.4f);
        assertTrue(Core.orbitScale(27, 0) < Core.orbitScale(3, 0));
    }

    @Test void starterLayoutNoOverlapGearBetweenTools() {
        BackpackData d = BackpackData.createStarter(42);
        // no two grid pieces share a cell
        java.util.Set<Long> cells = new java.util.HashSet<>();
        for (Piece p : d.gridPieces())
            for (int[] c : p.cells())
                assertTrue(cells.add(((long) (p.x + c[0]) << 32) | (p.y + c[1] & 0xffffffffL)),
                        "overlap at " + (p.x + c[0]) + "," + (p.y + c[1]));
        assertEquals(cells.size(), d.occupiedCells());
        assertEquals(9, d.occupiedCells(), "occupied=" + d.occupiedCells());
        // 0.12.4: the starter gear waits in the pouch (3x3 block is full).
        assertTrue(d.gridPieces().stream().noneMatch(p -> p.kind == PieceKind.GEAR));
        assertTrue(java.util.Arrays.stream(d.pouch)
                .anyMatch(s2 -> s2.itemId.equals("puzzlebackpack:gear")));
        assertTrue(java.util.Arrays.stream(d.pouch)
                .anyMatch(s2 -> s2.itemId.equals("minecraft:bread") && s2.count == 2));
        // Gear sandwiched between two tools still cuts the other tool.
        d.pieces.clear();
        java.util.Arrays.fill(d.unlocked, true);
        Piece lt = new Piece(801, PieceKind.SWORD); lt.inGrid = true; lt.x = 2; lt.y = 1;
        Piece gear = new Piece(802, PieceKind.GEAR); gear.inGrid = true; gear.x = 3; gear.y = 1;
        Piece rt = new Piece(803, PieceKind.PICKAXE); rt.inGrid = true; rt.x = 4; rt.y = 1;
        d.pieces.addAll(List.of(lt, gear, rt));
        var occ = d.occupancyMap();
        Piece left = occ.get(((long) (gear.x - 1) << 32) | (gear.y & 0xffffffffL));
        Piece right = occ.get(((long) (gear.x + 1) << 32) | (gear.y & 0xffffffffL));
        assertNotNull(left); assertTrue(left.isTool(), "tool left of gear");
        assertNotNull(right); assertTrue(right.isTool(), "tool right of gear");
        assertEquals(2, d.sideTools(gear).size());
        right.cooldown = 100;
        d.onToolTriggered(left);
        assertEquals(60, right.cooldown, "gear cuts the other tool by 2s");
        // shovel in pouch, tray puzzle-only with no free puzzle pieces
        assertTrue(java.util.Arrays.stream(d.pouch)
                .anyMatch(s2 -> s2.itemId.equals("minecraft:wooden_shovel")));
        assertTrue(d.trayPuzzlePieces().isEmpty(), "tray puzzle x0");
    }

    @Test void chooseAndRerollPreIssueNextOffer() {
        BackpackData d = BackpackData.createStarter(7);
        d.pendingUpgrades = 2;
        List<UpgradeCard> first = d.upgradeChoices();
        assertTrue(d.chooseUpgrade(first.get(0)));
        assertEquals(1, d.pendingUpgrades);
        // next group already issued: snapshot == what choices() returns,
        // stable across calls (client display == server honoured offer)
        assertNotNull(d.issuedOffer, "next offer pre-issued after choose");
        assertEquals(d.offerCount, d.issuedOfferCount);
        assertEquals(d.issuedOffer, d.upgradeChoices());
        assertEquals(d.upgradeChoices(), d.upgradeChoices());
        // reroll also pre-issues, with none of the previous three cards
        List<UpgradeCard> before = d.upgradeChoices();
        d.pouchAdd("minecraft:gold_ingot", 2, 64);
        assertTrue(d.reroll());
        assertNotNull(d.issuedOffer, "rerolled offer pre-issued");
        assertEquals(d.offerCount, d.issuedOfferCount);
        assertEquals(d.issuedOffer, d.upgradeChoices());
        for (UpgradeCard c : d.issuedOffer)
            assertFalse(before.contains(c), "reroll replaces all three cards");
        assertNull(d.rerollExcluded, "exclusion consumed by pre-issue");
    }

    @Test void materialMergeRequiresEqualTag() {
        BackpackData d = BackpackData.createStarter(1);
        String tagA = "{display:{Name:'a'}}", tagB = "{display:{Name:'b'}}";
        // Grid coal pieces (dragged in from the pouch) with distinct tags.
        Piece a = new Piece(990, PieceKind.MATERIAL);
        a.material = Material.COAL; a.inGrid = true; a.x = 6; a.y = 2;
        a.count = 5; a.tag = tagA; d.pieces.add(a);
        Piece plain = new Piece(991, PieceKind.MATERIAL);
        plain.material = Material.COAL; plain.inGrid = true; plain.x = 5; plain.y = 3;
        plain.count = 1; d.pieces.add(plain);
        assertSame(a, d.addMaterialCount(Material.COAL, "minecraft:coal", 3, tagA));
        assertEquals(8, a.count, "equal tags merge");
        assertNull(d.addMaterialCount(Material.COAL, "minecraft:coal", 2, tagB),
                "different tag does not merge, stays in pouch");
        assertSame(plain, d.addMaterialCount(Material.COAL, "minecraft:charcoal", 4));
        assertEquals(5, plain.count, "untagged merges with untagged grid coal");
    }

    @Test void xpCappedAtMaxLevel() {
        BackpackData d = BackpackData.createStarter(1);
        d.addExperienceFromOrb(Integer.MAX_VALUE);
        assertEquals(10000, d.level);
        assertTrue(d.xp < d.xpForNextLevel(), "xp below next threshold, xp=" + d.xp);
        assertTrue(d.xp <= 1000000, "xp within DataNbt ceiling");
        int xpAtCap = d.xp;
        d.addExperienceFromOrb(Integer.MAX_VALUE);
        assertEquals(xpAtCap, d.xp, "max level does not bank more xp");
    }

    @Test void hourglassSkipsDisabledAndBrokenTools() {
        BackpackData d = new BackpackData();
        d.initialized = true;
        d.unlockStarterShape();
        Piece glass = new Piece(1, PieceKind.HOURGLASS); glass.inGrid = true; glass.x = 4; glass.y = 2;
        Piece disabled = new Piece(2, PieceKind.SWORD); disabled.inGrid = true;
        disabled.x = 3; disabled.y = 1; disabled.mode = ToolMode.DISABLED;
        Piece broken = new Piece(3, PieceKind.AXE); broken.inGrid = true;
        broken.x = 5; broken.y = 1; broken.durability = 0;
        Piece auto = new Piece(4, PieceKind.PICKAXE); auto.inGrid = true;
        auto.x = 3; auto.y = 3; // stem cell (4,4), bar cell (4,3) touches the glass
        d.pieces.addAll(List.of(glass, disabled, broken, auto));
        disabled.cooldown = 50; broken.cooldown = 50; auto.cooldown = 50;
        d.tickCounter = 199;
        d.tickCooldowns(); // tick 200: hourglass fires
        assertEquals(49, disabled.cooldown, "disabled tool not refreshed");
        assertEquals(49, broken.cooldown, "broken tool not refreshed");
        assertEquals(0, auto.cooldown, "healthy neighbour refreshed");
    }

    @Test void buildingAddRespectsItemMaxStack() {
        BackpackData d = BackpackData.createStarter(1);
        assertEquals(4, d.buildingAdd("minecraft:white_banner", 20, "", 16));
        assertEquals(16, d.buildingCount, "16-stack item caps the slot at 16");
    }

    @Test void xpThresholdsExact() {
        BackpackData d = BackpackData.createStarter(1);
        for (int lvl = 1; lvl <= 10; lvl++) {
            assertEquals(20 + 10 * (lvl - 1), d.xpForNextLevel());
            assertEquals(1, d.addExperienceFromOrb(d.xpForNextLevel()));
        }
        assertEquals(11, d.level);
        assertEquals(10, d.pendingUpgrades);
        assertEquals(0, d.xp);
    }

    // --- 10000轮第1批审计修复锁定 ---
    @Test void expansionSizeAccountsTrayPuzzleCells() {
        BackpackData d = new BackpackData();
        d.initialized = true;
        d.setUnlockedMask((1L << 52) - 1); // 52 unlocked
        Piece tray = new Piece(d.nextPieceId++, PieceKind.PUZZLE);
        tray.puzzleSize = 1; d.pieces.add(tray);
        assertTrue(pick(d, UpgradeCard.BACKPACK));
        Piece granted = d.pieces.get(d.pieces.size() - 1);
        assertEquals(PuzzleShape.SINGLE, granted.puzzleShape);
        assertEquals(1, granted.puzzleSize, "52 unlocked + 1 tray cell: only 1 cell truly remains");
        assertEquals(2, d.trayPuzzleCells());
    }

    @Test void materialCreateCountClamped() {
        BackpackData d = new BackpackData();
        Piece coal = new Piece(1, PieceKind.MATERIAL);
        coal.material = Material.COAL; coal.inGrid = true; coal.count = 1;
        d.pieces.add(coal);
        assertEquals(999999, d.addMaterialCount(Material.COAL, "minecraft:coal", 2000000).count);
    }

    @Test void pouchCanFitMatchesAddDurability() {
        BackpackData d = new BackpackData();
        for (int i = 0; i < Core.POUCH_SLOTS; i++) {
            d.pouch[i].itemId = "minecraft:iron_sword";
            d.pouch[i].count = 1; d.pouch[i].durability = 100 + i;
        }
        assertFalse(d.pouchCanFit("minecraft:iron_sword", 1, 64),
                "pre-check must not promise merge room pouchAdd refuses");
        assertEquals(1, d.pouchAdd("minecraft:iron_sword", 1, 64, 999));
        assertTrue(d.pouchCanFit("minecraft:iron_sword", 1, 64, 100, ""));
    }

    @Test void pouchAddDoesNotInheritStaleMode() {
        BackpackData d = new BackpackData();
        d.pouch[0].mode = "DISABLED"; // stale on empty slot
        d.pouchAdd("minecraft:stone", 1, 64);
        assertEquals("", d.pouch[0].mode);
    }

    @Test void corruptNegativeValuesClamped() {
        BackpackData d = new BackpackData();
        d.killingStacks = -3;
        assertEquals(0f, d.killHealAmount());
        d.vitality = -5;
        assertEquals(20, d.maxHealth());
        assertEquals(0, Core.orbitRing(-1));
        assertEquals(0, Core.orbitSlotInRing(-1));
        assertEquals(0, Core.orbitRingCount(10, -1));
    }

    @Test void cardGrantedPiecesRecordSourceItem() {
        // Alt back-to-pouch refuses pieces with no itemId, so every
        // card-granted piece (and the starter gear) must record one.
        BackpackData d = BackpackData.createStarter(3);
        d.level = 10;
        assertTrue(d.pieces.stream().filter(p -> p.kind == PieceKind.GEAR)
                .allMatch(p -> p.itemId.equals("puzzlebackpack:gear")));
        assertTrue(pick(d, UpgradeCard.GEAR));
        assertTrue(pick(d, UpgradeCard.HOURGLASS));
        assertTrue(pick(d, UpgradeCard.MIRROR));
        assertTrue(pick(d, UpgradeCard.BACKPACK));
        assertTrue(d.pieces.stream().filter(p -> p.kind == PieceKind.HOURGLASS)
                .allMatch(p -> p.itemId.equals("puzzlebackpack:hourglass")));
        assertTrue(d.pieces.stream().filter(p -> p.kind == PieceKind.MIRROR)
                .allMatch(p -> p.itemId.equals("puzzlebackpack:mirror_shard")));
        assertTrue(d.trayPuzzlePieces().stream()
                .allMatch(p -> p.itemId.equals("puzzlebackpack:puzzle_piece")));
    }

    @Test void killingStacksClampAtFiveOnStaleOffer() {
        BackpackData d = new BackpackData();
        d.level = 10; d.killingStacks = 5; d.pendingUpgrades = 1;
        d.issuedOffer = new java.util.ArrayList<>(List.of(UpgradeCard.KILLING));
        d.issuedOfferCount = d.offerCount;
        assertTrue(d.chooseUpgrade(UpgradeCard.KILLING));
        assertEquals(5, d.killingStacks, "stale offer must not pass the stated 5-stack cap");
    }

    @Test void gearCutSkipsDisabledBrokenAndBadTriggers() {
        BackpackData d = new BackpackData();
        d.setUnlockedMask((1L << 54) - 1);
        Piece sword = new Piece(1, PieceKind.SWORD); sword.inGrid = true; sword.x = 2; sword.y = 2;
        Piece gear = new Piece(2, PieceKind.GEAR); gear.inGrid = true; gear.x = 3; gear.y = 2;
        Piece pick = new Piece(3, PieceKind.PICKAXE); pick.inGrid = true; pick.x = 4; pick.y = 2;
        pick.maxDurability = pick.durability = 59;
        d.pieces.addAll(List.of(sword, gear, pick));
        pick.mode = ToolMode.DISABLED; pick.cooldown = 100;
        d.onToolTriggered(sword);
        assertEquals(100, pick.cooldown, "gear must not cut a disabled tool");
        pick.mode = ToolMode.AUTO; pick.durability = 0; pick.cooldown = 100;
        d.onToolTriggered(sword);
        assertEquals(100, pick.cooldown, "gear must not cut a broken tool");
        pick.durability = 59; pick.cooldown = 100;
        sword.mode = ToolMode.DISABLED; sword.cooldown = 7;
        d.onToolTriggered(sword);
        assertEquals(100, pick.cooldown, "disabled trigger cuts nobody");
        assertEquals(7, sword.cooldown, "disabled trigger does not reset own cooldown");
        sword.mode = ToolMode.AUTO;
        d.onToolTriggered(sword);
        assertEquals(60, pick.cooldown, "working trigger still cuts -40");
    }

    @Test void cardWeightsAndRaritiesMatchDesignTable() {
        assertEquals(15, UpgradeCard.values().length); // +MAGNET/SWIFT (100条#43)
        assertEquals(720, java.util.Arrays.stream(UpgradeCard.values())
                .mapToInt(c -> c.weight).sum());
        assertEquals(Rarity.EPIC, UpgradeCard.HOURGLASS.rarity);
        assertEquals(15, UpgradeCard.HOURGLASS.weight);
        assertEquals(Rarity.EPIC, UpgradeCard.LOOP_SPEED.rarity); // video: 熟能生巧 史诗
        // 背包扩展 rarity varies in the video (优良 / 神话 by cells); with a
        // fixed per-card rarity it keeps 0.12.3's 优良. 神话 stays defined.
        assertEquals(Rarity.UNCOMMON, UpgradeCard.BACKPACK.rarity);
        assertTrue(java.util.Arrays.asList(Rarity.values()).contains(Rarity.MYTHIC));
        assertEquals(70, UpgradeCard.BACKPACK.weight);           // rarity is display only
        assertEquals(100, UpgradeCard.LOOP_SPEED.weight);
        assertEquals(Rarity.RARE, UpgradeCard.LOOP_SPEED_8.rarity);
        assertEquals(25, UpgradeCard.LOOP_SPEED_8.weight);
    }

    @Test void corruptNumericExtremesDoNotOverflowOrHang() {
        BackpackData d = BackpackData.createStarter(3);
        Piece sword = d.pieces.get(0);
        d.level = -100000;
        assertEquals(0, d.addExperienceFromOrb(5), "no mega level loop");
        assertEquals(1, d.level);
        d.level = Integer.MAX_VALUE;
        assertEquals(100010, d.xpForNextLevel(), "threshold clamps at level cap");
        d.speedBonusPercent = -100;
        assertTrue(d.effectiveCooldown(sword) < 1000,
                "corrupt -100% speed must not divide by zero into MAX cooldown");
        d.bladeBonus = Integer.MAX_VALUE;
        assertTrue(d.swordDamage(sword) > 0, "blade overflow must not go negative");
        d.vitality = Integer.MAX_VALUE;
        assertEquals(60, d.maxHealth());
        assertTrue(d.pouchCanFit("minecraft:stone", 64, Integer.MAX_VALUE),
                "space sum must not overflow negative");
        assertTrue(Core.orbitRadius(-1000000) >= 1.15);
        assertTrue(Core.orbitHeight(-1000000) >= 1.05);
        assertTrue(Core.orbitScale(8, -1000000) <= 0.7f);
    }

    @Test void allocPieceIdNeverWrapsNegative() {
        BackpackData d = new BackpackData();
        d.pieces.add(new Piece(Integer.MAX_VALUE, PieceKind.FOOD));
        d.nextPieceId = Integer.MAX_VALUE;
        int id = d.allocPieceId();
        assertTrue(id > 0 && id != Integer.MAX_VALUE);
        assertTrue(d.allocPieceId() > 0);
    }

    @Test void nullAndCorruptInputsAreSafe() {
        BackpackData d = BackpackData.createStarter(3);
        assertTrue(d.materialsFor(null).isEmpty());
        assertTrue(d.neighbouringTools(null).isEmpty());
        assertTrue(d.sideGears(null).isEmpty());
        assertTrue(d.sideTools(null).isEmpty());
        assertEquals(0, d.swordDamage(null));
        assertEquals(20, d.effectiveCooldown(null));
        assertFalse(d.useDurability(null, 50));
        assertTrue(Core.rotatedCells(null, 1, 0).isEmpty());
        assertFalse(d.chooseUpgrade(null));
        Piece sword = d.pieces.get(0);
        sword.mode = null;
        assertTrue(d.cycleToolMode(sword.id));
        assertEquals(ToolMode.AUTO, sword.mode);
        PouchSlot slot = new PouchSlot();
        slot.itemId = null; slot.count = 5;
        assertTrue(slot.empty());
    }

    @Test void loopSpeedFirstPickNeverQuantizedToNoOp() {
        // Regression: ceil() made +5% a no-op for every base cooldown
        // <= 20 ticks (9/24 tier/kind combos) and +8% a no-op at 12.
        for (ToolTier tier : ToolTier.values())
            for (PieceKind kind : new PieceKind[]{PieceKind.SWORD, PieceKind.AXE,
                    PieceKind.PICKAXE, PieceKind.SHOVEL}) {
                BackpackData d = new BackpackData();
                Piece tool = new Piece(1, kind);
                tool.tier = tier; tool.inGrid = true;
                d.pieces.add(tool);
                int base = d.effectiveCooldown(tool);
                d.speedBonusPercent = 5;
                assertTrue(d.effectiveCooldown(tool) < base,
                        "+5% must shorten " + tier + " " + kind);
                d.speedBonusPercent = 8;
                assertTrue(d.effectiveCooldown(tool) < base,
                        "+8% must shorten " + tier + " " + kind);
            }
        // Material percents round to nearest too: redstone -15% on a
        // 20-tick sword is exactly 17, coal -20% exactly 16.
        BackpackData d = BackpackData.createStarter(1);
        d.unlockFirstCells(54);
        Piece sword = new Piece(90, PieceKind.SWORD);
        sword.tier = ToolTier.NETHERITE; sword.inGrid = true; sword.x = 4; sword.y = 2;
        Piece coal = new Piece(91, PieceKind.MATERIAL);
        coal.material = Material.COAL; coal.inGrid = true; coal.x = 3; coal.y = 2;
        d.pieces.clear(); d.pieces.add(sword); d.pieces.add(coal);
        assertEquals(16, d.effectiveCooldown(sword));
    }

    @Test void bestMiningToolGoldSpeedVsHarvestGate() {
        BackpackData d = new BackpackData();
        Piece gold = new Piece(1, PieceKind.PICKAXE);
        gold.tier = ToolTier.GOLD; gold.inGrid = true;
        Piece stone = new Piece(2, PieceKind.PICKAXE);
        stone.tier = ToolTier.STONE; stone.inGrid = true;
        Piece diamond = new Piece(3, PieceKind.PICKAXE);
        diamond.tier = ToolTier.DIAMOND; diamond.inGrid = true;
        d.pieces.addAll(List.of(gold, stone, diamond));
        java.util.function.ToDoubleFunction<Piece> speed = p -> p.tier.mineSpeed;
        // Gold (speed 12) wins where it can harvest (needed tier 0)...
        assertEquals(gold, d.bestTool(PieceKind.PICKAXE, 0, true, true, speed));
        // ...but never blocks a capable tool: iron ore (1) -> stone is
        // capable but slower than diamond (8 > 4), diamond ore (3)
        // only diamond qualifies despite gold being fastest.
        assertEquals(diamond, d.bestTool(PieceKind.PICKAXE, 1, true, true, speed));
        assertEquals(diamond, d.bestTool(PieceKind.PICKAXE, 3, true, true, speed));
        // Efficiency score can outrank gold: stone eff5 = 4+26=30 > 12.
        assertEquals(stone, d.bestTool(PieceKind.PICKAXE, 0, true, true,
                p -> p == stone ? 30 : p.tier.mineSpeed));
        // Cooling-down / disabled / broken tools are skipped when asked.
        gold.cooldown = 5;
        assertEquals(diamond, d.bestTool(PieceKind.PICKAXE, 0, true, true, speed));
        gold.cooldown = 0; gold.mode = ToolMode.MANUAL;
        assertEquals(diamond, d.bestTool(PieceKind.PICKAXE, 0, true, true, speed));
        assertEquals(gold, d.bestTool(PieceKind.PICKAXE, 0, false, true, speed));
        // Nothing capable: highest harvest level returned for cancel path.
        d.pieces.remove(diamond); d.pieces.remove(stone);
        assertEquals(gold, d.bestTool(PieceKind.PICKAXE, 3, false, false, speed));
    }

    @Test void readyAutoSwordsStrongestFirst() {
        BackpackData d = BackpackData.createStarter(1);
        d.unlockFirstCells(54);
        d.pieces.clear();
        Piece wood = new Piece(1, PieceKind.SWORD);
        wood.tier = ToolTier.WOOD; wood.inGrid = true; wood.x = 0; wood.y = 0;
        Piece netherite = new Piece(2, PieceKind.SWORD);
        netherite.tier = ToolTier.NETHERITE; netherite.inGrid = true;
        netherite.x = 2; netherite.y = 0;
        Piece manual = new Piece(3, PieceKind.SWORD);
        manual.tier = ToolTier.DIAMOND; manual.inGrid = true;
        manual.x = 4; manual.y = 0; manual.mode = ToolMode.MANUAL;
        Piece cooling = new Piece(4, PieceKind.SWORD);
        cooling.tier = ToolTier.DIAMOND; cooling.inGrid = true;
        cooling.x = 6; cooling.y = 0; cooling.cooldown = 9;
        d.pieces.addAll(List.of(wood, netherite, manual, cooling));
        assertEquals(List.of(netherite, wood), d.readyAutoSwords(),
                "weak sword must not consume the shared 10-tick hit window");
    }

    @Test void miningSpeedMultiplierMatchesVanilla() {
        assertEquals(1.0f, Core.miningSpeedMultiplier(-1, -1, false, false), 1e-6);
        assertEquals(1.2f, Core.miningSpeedMultiplier(0, -1, false, false), 1e-6); // Haste I
        assertEquals(1.4f, Core.miningSpeedMultiplier(1, -1, false, false), 1e-6); // beacon Haste II
        assertEquals(0.3f, Core.miningSpeedMultiplier(-1, 0, false, false), 1e-6);
        assertEquals(0.09f, Core.miningSpeedMultiplier(-1, 1, false, false), 1e-6);
        assertEquals(0.0027f, Core.miningSpeedMultiplier(-1, 2, false, false), 1e-6); // elder guardian
        assertEquals(0.00081f, Core.miningSpeedMultiplier(-1, 9, false, false), 1e-6);
        assertEquals(0.2f, Core.miningSpeedMultiplier(-1, -1, true, false), 1e-6); // water, no Aqua
        assertEquals(0.2f, Core.miningSpeedMultiplier(-1, -1, false, true), 1e-6); // airborne
        assertEquals(1.4f / 25.0f, Core.miningSpeedMultiplier(1, -1, true, true), 1e-6);
    }

    @Test void swordHitDamageMatchesVanillaMath() {
        // base, sharp, smite, bane, undead, arthropod, strengthAmp, weaknessAmp, crit
        assertEquals(7.0f, Core.swordHitDamage(7, 0, 0, 0, false, false, -1, -1, false), 1e-6);
        assertEquals(10.0f, Core.swordHitDamage(7, 5, 0, 0, false, false, -1, -1, false), 1e-6); // Sharp V +3
        assertEquals(19.5f, Core.swordHitDamage(7, 0, 5, 0, true, false, -1, -1, false), 1e-6); // Smite V
        assertEquals(7.0f, Core.swordHitDamage(7, 0, 5, 0, false, false, -1, -1, false), 1e-6); // smite vs living
        assertEquals(14.5f, Core.swordHitDamage(7, 0, 0, 3, false, true, -1, -1, false), 1e-6); // Bane III
        assertEquals(13.0f, Core.swordHitDamage(7, 0, 0, 0, false, false, 1, -1, false), 1e-6); // Strength II +6
        assertEquals(3.0f, Core.swordHitDamage(7, 0, 0, 0, false, false, -1, 0, false), 1e-6); // Weakness -4
        assertEquals(0.0f, Core.swordHitDamage(4, 0, 0, 0, false, false, -1, 1, false), 1e-6); // floored
        assertEquals(15.0f, Core.swordHitDamage(7, 5, 0, 0, false, false, -1, -1, true), 1e-6); // crit x1.5 total
    }

    @Test void swapAndTrayFailureBranchesRestoreState() {
        BackpackData d = BackpackData.createStarter(3);
        Piece sword = d.pieces.stream().filter(p -> p.kind == PieceKind.SWORD).findFirst().orElseThrow();
        Piece gear = new Piece(950, PieceKind.GEAR); // starter gear is in the pouch now
        gear.inGrid = true; gear.x = 0; gear.y = 0;
        d.pieces.add(gear);
        int sx = sword.x, sy = sword.y, gx = gear.x, gy = gear.y;
        assertFalse(d.swapPieces(sword.id, 0, sword.id)); // same piece
        assertFalse(d.swapPieces(sword.id, 0, 99999)); // missing target
        Piece tray = new Piece(901, PieceKind.SHOVEL); d.pieces.add(tray);
        assertFalse(d.swapPieces(tray.id, 0, gear.id)); // non-grid piece cannot swap in
        assertEquals(sx, sword.x); assertEquals(sy, sword.y);
        assertEquals(gx, gear.x); assertEquals(gy, gear.y);
        assertTrue(sword.inGrid && gear.inGrid);
        // Puzzle pieces never go to tray via pieceToTray / split below size 2.
        Piece puzzle = new Piece(900, PieceKind.PUZZLE); puzzle.puzzleSize = 1;
        d.pieces.add(puzzle);
        assertFalse(d.pieceToTray(puzzle.id));
        assertFalse(d.splitPuzzle(puzzle.id));
        assertFalse(d.cycleToolMode(gear.id)); // non-tool mode cycle refused
        assertFalse(d.cycleToolMode(99999));
    }

    @Test void pouchConsumeAndBuildingTakeBranches() {
        BackpackData d = new BackpackData();
        assertEquals(0, d.pouchAdd("minecraft:gold_ingot", 100, 64));
        assertFalse(d.pouchConsume("minecraft:gold_ingot", 101)); // insufficient: untouched
        assertEquals(100, d.pouchCount("minecraft:gold_ingot"));
        assertFalse(d.pouchConsume("minecraft:gold_ingot", 0));
        assertTrue(d.pouchConsume("minecraft:gold_ingot", 64)); // drains first slot, clears it
        assertEquals(36, d.pouchCount("minecraft:gold_ingot"));
        assertTrue(d.pouchConsume("minecraft:gold_ingot", 36));
        assertEquals(0, d.pouchCount("minecraft:gold_ingot"));
        d.buildingAdd("minecraft:stone", 3);
        assertTrue(d.buildingTakeOne()); assertEquals(2, d.buildingCount);
        assertTrue(d.buildingTakeOne()); assertTrue(d.buildingTakeOne());
        assertEquals(0, d.buildingCount);
        assertFalse(d.buildingTakeOne()); // empty: no negative count
        assertEquals(0, d.buildingCount);
    }

    @Test void maskStageAndLegacyUnlockBranches() {
        BackpackData d = new BackpackData();
        d.setUnlockedMask(-1L); // excess bits beyond 54 ignored
        assertEquals(54, d.unlockedCount());
        d.setUnlockedMask(0L);
        assertEquals(0, d.unlockedCount());
        assertEquals(0, Core.stageFromLegacyCapacity(0));
        assertEquals(0, Core.stageFromLegacyCapacity(14));
        assertEquals(5, Core.stageFromLegacyCapacity(54));
        assertEquals(5, Core.stageFromLegacyCapacity(9999));
        d.unlockFirstCells(-5); assertEquals(0, d.unlockedCount());
        d.unlockFirstCells(9999); assertEquals(54, d.unlockedCount());
        d.unlockRectangle(99, 99); assertEquals(54, d.unlockedCount());
        d.unlockRectangle(0, 0); assertEquals(0, d.unlockedCount());
        assertEquals(4, d.nextStageGain(), "level 1 grant is 4 cells");
        d.unlockFirstCells(49); assertEquals(5, d.nextStageGain(),
                "remaining 5: grant takes the tail, no stranded 1 cell");
        d.unlockFirstCells(53); assertEquals(1, d.nextStageGain());
        d.unlockFirstCells(54); assertEquals(0, d.nextStageGain());
    }

    @Test void trayOrderKillHealAndDurabilityBranches() {
        BackpackData d = BackpackData.createStarter(5);
        Piece puzzle = new Piece(901, PieceKind.PUZZLE); puzzle.puzzleSize = 2;
        d.pieces.add(puzzle); // added last, still listed first in tray
        assertEquals(puzzle, d.trayPieces().get(0));
        assertEquals(2, d.trayPuzzleCells());
        d.killingStacks = 99; assertEquals(5.0f, d.killHealAmount(), 1e-6);
        d.killingStacks = -3; assertEquals(0.0f, d.killHealAmount(), 1e-6);
        Piece tool = d.pieces.stream().filter(Piece::isTool).findFirst().orElseThrow();
        tool.durability = 10; tool.maxDurability = 59;
        d.frugalPercent = 80;
        assertFalse(d.useDurability(tool, 79)); // frugal saves
        assertEquals(10, tool.durability);
        assertTrue(d.useDurability(tool, 80)); // boundary: consumed
        assertEquals(9, tool.durability);
        tool.durability = 0;
        assertFalse(d.useDurability(tool, 99)); // broken: no negative
        assertFalse(d.useDurability(null, 99));
        Piece gearPiece = new Piece(951, PieceKind.GEAR); d.pieces.add(gearPiece);
        assertFalse(d.useDurability(gearPiece, 99)); // gear is not a tool
    }

    // --- 0.9.0: puzzle shapes, bigger expansion, bonus materials ---
    @Test void puzzleShapeCellsAndRotation() {
        assertEquals(1, PuzzleShape.SINGLE.cellCount);
        assertEquals(2, PuzzleShape.DOMINO.cellCount);
        assertEquals(3, PuzzleShape.L3.cellCount);
        assertEquals(3, PuzzleShape.I3.cellCount);
        assertEquals(4, PuzzleShape.T4.cellCount);
        assertEquals(4, PuzzleShape.O4.cellCount);
        assertEquals(4, PuzzleShape.L4.cellCount);
        for (PuzzleShape s : PuzzleShape.values()) {
            assertEquals(s.cellCount, Core.shapeCells(s).size(), s.name());
            for (int rot = 0; rot < 4; rot++) {
                List<int[]> cells = Core.puzzleCells(s, rot);
                assertEquals(s.cellCount, cells.size(), s + " rot " + rot);
                assertEquals(s.cellCount, cellSet(cells).size(), "no duplicate cells");
                assertEquals(0, cells.stream().mapToInt(c -> c[0]).min().orElseThrow());
                assertEquals(0, cells.stream().mapToInt(c -> c[1]).min().orElseThrow());
            }
        }
        // exact offsets (rotation 0) and a rotated L
        assertEquals(java.util.Set.of("0,0", "1,0", "2,0", "1,1"),
                cellSet(Core.shapeCells(PuzzleShape.T4)));
        assertEquals(java.util.Set.of("0,0", "0,1", "0,2", "1,2"),
                cellSet(Core.shapeCells(PuzzleShape.L4)));
        assertEquals(java.util.Set.of("0,0", "1,0", "0,1"),
                cellSet(Core.puzzleCells(PuzzleShape.L3, 1)));
        assertEquals(java.util.Set.of("0,0", "1,0"),
                cellSet(Core.puzzleCells(PuzzleShape.DOMINO, 1)));
        assertEquals(1, Core.puzzleCells(null, 0).size(), "null shape is a safe SINGLE");
        // Piece.cellsAt uses the real shape, size stays in sync
        Piece t = new Piece(1, PieceKind.PUZZLE);
        t.setPuzzleShape(PuzzleShape.T4);
        assertEquals(4, t.puzzleSize);
        assertEquals(cellSet(Core.shapeCells(PuzzleShape.T4)), cellSet(t.cellsAt(0)));
        // legacy size-only write derives the default shape
        Piece legacy = new Piece(2, PieceKind.PUZZLE);
        legacy.puzzleSize = 2;
        assertEquals(2, legacy.cellCount());
        assertEquals(PuzzleShape.DOMINO, legacy.puzzleShape);
        // shape-only write pulls the size along
        Piece shapeOnly = new Piece(3, PieceKind.PUZZLE);
        shapeOnly.puzzleShape = PuzzleShape.L4;
        assertEquals(4, shapeOnly.cellCount());
        assertEquals(4, shapeOnly.puzzleSize);
        // copy keeps the shape
        assertEquals(PuzzleShape.T4, t.copy().puzzleShape);
    }

    @Test void splitPuzzleAllShapes() {
        // 4 -> DOMINO+DOMINO, 3 -> DOMINO+SINGLE, 2 -> SINGLE+SINGLE
        Object[][] cases = {
                {PuzzleShape.T4, List.of(PuzzleShape.DOMINO, PuzzleShape.DOMINO)},
                {PuzzleShape.O4, List.of(PuzzleShape.DOMINO, PuzzleShape.DOMINO)},
                {PuzzleShape.L4, List.of(PuzzleShape.DOMINO, PuzzleShape.DOMINO)},
                {PuzzleShape.L3, List.of(PuzzleShape.DOMINO, PuzzleShape.SINGLE)},
                {PuzzleShape.I3, List.of(PuzzleShape.DOMINO, PuzzleShape.SINGLE)},
                {PuzzleShape.DOMINO, List.of(PuzzleShape.SINGLE, PuzzleShape.SINGLE)},
        };
        for (Object[] c : cases) {
            PuzzleShape shape = (PuzzleShape) c[0];
            @SuppressWarnings("unchecked")
            List<PuzzleShape> want = (List<PuzzleShape>) c[1];
            BackpackData d = new BackpackData();
            Piece p = new Piece(d.allocPieceId(), PieceKind.PUZZLE);
            p.setPuzzleShape(shape);
            p.itemId = "puzzlebackpack:puzzle_piece";
            Piece sentinel = new Piece(d.allocPieceId(), PieceKind.PUZZLE);
            d.pieces.add(p); d.pieces.add(sentinel);
            assertTrue(d.splitPuzzle(p.id), shape.name());
            List<Piece> tray = d.trayPuzzlePieces();
            assertEquals(want.size() + 1, tray.size());
            for (int i = 0; i < want.size(); i++) {
                assertEquals(want.get(i), tray.get(i).puzzleShape, shape + " part " + i);
                assertEquals(want.get(i).cellCount, tray.get(i).puzzleSize);
                assertEquals("puzzlebackpack:puzzle_piece", tray.get(i).itemId);
            }
            assertSame(sentinel, tray.get(tray.size() - 1),
                    "new parts inserted right after the original");
            assertEquals(shape.cellCount + 1, d.trayPuzzleCells(),
                    "split conserves cells (+ sentinel)");
        }
        BackpackData d = new BackpackData();
        Piece single = new Piece(d.allocPieceId(), PieceKind.PUZZLE);
        d.pieces.add(single);
        assertFalse(d.splitPuzzle(single.id), "SINGLE cannot split");
    }

    @Test void expansionGrantCellsTable() {
        assertEquals(0, Core.expansionGrantCells(1, 0));
        assertEquals(0, Core.expansionGrantCells(30, -3));
        assertEquals(1, Core.expansionGrantCells(1, 1));
        assertEquals(2, Core.expansionGrantCells(1, 2));
        assertEquals(3, Core.expansionGrantCells(1, 3));
        assertEquals(4, Core.expansionGrantCells(1, 4));
        assertEquals(5, Core.expansionGrantCells(1, 5), "no 1-cell tail");
        assertEquals(4, Core.expansionGrantCells(1, 6));
        assertEquals(4, Core.expansionGrantCells(14, 39));
        assertEquals(5, Core.expansionGrantCells(15, 39), "+1 from level 15");
        assertEquals(6, Core.expansionGrantCells(15, 6), "tail at level 15");
        assertEquals(5, Core.expansionGrantCells(29, 39));
        assertEquals(6, Core.expansionGrantCells(30, 39), "+1 from level 30");
        assertEquals(7, Core.expansionGrantCells(30, 7), "tail at level 30");
        assertEquals(6, Core.expansionGrantCells(30, 8));
    }

    @Test void grantExpansionPiecesTotalVarietyAndReproducibility() {
        java.util.Set<PuzzleShape> seen = new java.util.HashSet<>();
        for (long seed = 0; seed < 200; seed++) {
            BackpackData d = BackpackData.createStarter(seed);
            List<Piece> granted = d.grantExpansionPieces();
            int sum = granted.stream().mapToInt(Piece::cellCount).sum();
            assertEquals(4, sum, "level 1 grant totals 4, seed " + seed);
            assertEquals(4, d.trayPuzzleCells());
            assertEquals(granted, d.trayPuzzlePieces(), "granted pieces are in the tray");
            for (Piece p : granted) seen.add(p.puzzleShape);
        }
        assertTrue(seen.size() >= 3, "shape variety across seeds: " + seen);
        // same seed/count/level -> same decomposition
        List<PuzzleShape> a = BackpackData.createStarter(42).grantExpansionPieces()
                .stream().map(p -> p.puzzleShape).toList();
        List<PuzzleShape> b = BackpackData.createStarter(42).grantExpansionPieces()
                .stream().map(p -> p.puzzleShape).toList();
        assertEquals(a, b);
        // level scaling and remaining tail
        BackpackData mid = BackpackData.createStarter(1);
        mid.level = 15;
        assertEquals(5, mid.grantExpansionPieces().stream().mapToInt(Piece::cellCount).sum());
        BackpackData late = BackpackData.createStarter(1);
        late.level = 30;
        assertEquals(6, late.grantExpansionPieces().stream().mapToInt(Piece::cellCount).sum());
        BackpackData tail = BackpackData.createStarter(1);
        tail.unlockFirstCells(49); // remaining 5 at level 1
        assertEquals(5, tail.grantExpansionPieces().stream().mapToInt(Piece::cellCount).sum());
        BackpackData last = BackpackData.createStarter(1);
        last.unlockFirstCells(53);
        List<Piece> one = last.grantExpansionPieces();
        assertEquals(1, one.size());
        assertEquals(PuzzleShape.SINGLE, one.get(0).puzzleShape);
        BackpackData full = BackpackData.createStarter(1);
        full.unlockFirstCells(54);
        assertTrue(full.grantExpansionPieces().isEmpty(), "full board grants nothing");
    }

    @Test void chooseUpgradeBackpackTrayTotalEqualsGrant() {
        for (int level : new int[]{1, 15, 30}) {
            BackpackData d = BackpackData.createStarter(7);
            d.level = level;
            int grant = d.nextStageGain();
            int unlocked = d.unlockedCount();
            assertTrue(pick(d, UpgradeCard.BACKPACK));
            assertEquals(grant, d.trayPuzzleCells(), "level " + level);
            assertEquals(unlocked, d.unlockedCount(), "unlock happens on drag only");
        }
    }

    @Test void bonusMaterialsPerCard() {
        // card -> bonus item/count (supplement design)
        Object[][] cases = {
                {UpgradeCard.GEAR, "minecraft:redstone", 8},
                {UpgradeCard.MIRROR, "minecraft:iron_ingot", 4},
                {UpgradeCard.HOURGLASS, "minecraft:redstone", 8},
                {UpgradeCard.BLADE, "minecraft:iron_ingot", 4},
                {UpgradeCard.MINER, "minecraft:coal", 16},
                {UpgradeCard.HARVEST, "minecraft:bone", 8},
                {UpgradeCard.FRUGAL, "minecraft:bone", 8},
                {UpgradeCard.LOOP_SPEED, "minecraft:redstone", 4},
                {UpgradeCard.LOOP_SPEED_8, "minecraft:redstone", 4},
                {UpgradeCard.VITALITY, "minecraft:bone", 4},
                {UpgradeCard.KILLING, "minecraft:bone", 8},
                {UpgradeCard.REPAIR, "minecraft:iron_ingot", 2},
        };
        for (Object[] c : cases) {
            UpgradeCard card = (UpgradeCard) c[0];
            BackpackData d = BackpackData.createStarter(3);
            d.level = 10; // KILLING gate
            for (PouchSlot s : d.pouch) s.clear();
            Piece sword = d.gridPieces().stream().filter(p -> p.kind == PieceKind.SWORD)
                    .findFirst().orElseThrow();
            sword.durability -= 5; // REPAIR availability
            assertTrue(pick(d, card), card.name());
            assertEquals(c[2], d.pouchCount((String) c[1]),
                    card + " bonus " + c[1] + " x" + c[2]);
        }
    }

    @Test void bonusMergesGridPieceAndStrandsWhenPouchFull() {
        // grid material piece absorbs the bonus, pouch untouched
        BackpackData d = BackpackData.createStarter(3);
        Piece red = new Piece(990, PieceKind.MATERIAL);
        red.material = Material.REDSTONE; red.itemId = "minecraft:redstone";
        red.inGrid = true; red.x = 6; red.y = 2; red.count = 1;
        d.pieces.add(red);
        assertTrue(pick(d, UpgradeCard.GEAR)); // + redstone x8
        assertEquals(9, red.count);
        assertEquals(0, d.pouchCount("minecraft:redstone"));
        // pouch full and no grid piece: bonus strands, never vanishes
        BackpackData e = BackpackData.createStarter(3);
        for (PouchSlot s : e.pouch) s.clear();
        for (String item : new String[]{"minecraft:stone", "minecraft:dirt",
                "minecraft:sand", "minecraft:gravel", "minecraft:oak_log",
                "minecraft:apple", "minecraft:birch_log", "minecraft:glass"})
            assertEquals(0, e.pouchAdd(item, 64, 64));
        assertTrue(pick(e, UpgradeCard.BLADE)); // + iron x4
        assertEquals(0, e.pouchCount("minecraft:iron_ingot"));
        assertTrue(e.strandedPieces().stream().anyMatch(p ->
                        p.kind == PieceKind.MATERIAL && p.material == Material.IRON
                                && p.count == 4 && p.itemId.equals("minecraft:iron_ingot")),
                "overflow bonus kept as stranded MATERIAL piece");
    }

    @Test void miningTotalTicksFloorCapAndProgress() {
        assertEquals(16, Core.ATTACK_ANIM_TICKS);
        assertEquals(7, Core.ATTACK_HIT_TICK);
        assertEquals(1, Core.miningTotalTicks(0f, 2f, 1f), "instant break");
        assertEquals(1, Core.miningTotalTicks(-1f, 2f, 1f));
        // stone hardness 1.5, wooden pick speed 2: vanilla 22.5, x1.25 -> 29
        assertEquals(29, Core.miningTotalTicks(1.5f, 2f, 1f));
        // very fast tool still floors at the animation length
        assertEquals(16, Core.miningTotalTicks(0.5f, 12f, 1f));
        // speed <= 0 counts as 1: hardness 1 -> ceil(30 x1.25) = 38
        assertEquals(38, Core.miningTotalTicks(1f, 0f, 1f));
        assertEquals(38, Core.miningTotalTicks(1f, 1f, 0f), "multiplier <= 0 counts as 1");
        assertEquals(3600, Core.miningTotalTicks(10000f, 1f, 1f), "cap");
        assertEquals(0f, Core.miningProgress(0, 16), 1e-6);
        assertEquals(0.5f, Core.miningProgress(8, 16), 1e-6);
        assertEquals(1f, Core.miningProgress(20, 16), 1e-6);
        assertEquals(0f, Core.miningProgress(-5, 16), 1e-6);
    }

    @Test void rotatedGrabOffsetKeepsGrabbedCellUnderCursor() {
        // Every piece kind / puzzle shape, every rotation step, every
        // grabbed cell: the offset maps to the same cell index in the
        // new orientation (自迭代第1批: rotate-while-dragging jump).
        java.util.List<Piece> pieces = new java.util.ArrayList<>();
        for (PieceKind k : PieceKind.values()) {
            if (k == PieceKind.PUZZLE) continue;
            pieces.add(new Piece(1, k));
        }
        for (PuzzleShape shape : PuzzleShape.values()) {
            Piece pz = new Piece(1, PieceKind.PUZZLE);
            pz.setPuzzleShape(shape);
            pieces.add(pz);
        }
        for (Piece piece : pieces)
            for (int oldRot = 0; oldRot < 4; oldRot++)
                for (int step = 1; step < 4; step++) {
                    int newRot = (oldRot + step) & 3;
                    List<int[]> before = piece.cellsAt(oldRot);
                    List<int[]> after = piece.cellsAt(newRot);
                    for (int i = 0; i < before.size(); i++) {
                        int[] off = Core.rotatedGrabOffset(piece, oldRot, newRot,
                                before.get(i)[0], before.get(i)[1]);
                        assertEquals(after.get(i)[0], off[0],
                                piece.kind + " rot " + oldRot + "->" + newRot + " cell " + i);
                        assertEquals(after.get(i)[1], off[1]);
                    }
                }
        assertArrayEquals(new int[]{0, 0},
                Core.rotatedGrabOffset(null, 0, 1, 3, 3));
    }

    @Test void mergeMaterialCountPartialAtCapKeepsRemainder() {
        BackpackData d = BackpackData.createStarter(1);
        Piece coal = new Piece(d.allocPieceId(), PieceKind.MATERIAL);
        coal.material = Material.COAL; coal.count = 999990;
        coal.inGrid = true; coal.x = 6; coal.y = 2; coal.itemId = "minecraft:coal";
        d.pieces.add(coal);
        assertEquals(9, d.mergeMaterialCount(Material.COAL, "minecraft:coal", 64, ""),
                "only what fits under the cap merges");
        assertEquals(999999, coal.count);
        assertEquals(0, d.mergeMaterialCount(Material.COAL, "minecraft:coal", 64, ""));
        assertEquals(0, d.mergeMaterialCount(Material.IRON, "minecraft:iron_ingot", 4, ""),
                "no grid piece: nothing merges");
        // Bonus material past the cap falls through to the pouch.
        BackpackData e = BackpackData.createStarter(1);
        Piece iron = new Piece(e.allocPieceId(), PieceKind.MATERIAL);
        iron.material = Material.IRON; iron.count = 999999;
        iron.inGrid = true; iron.x = 6; iron.y = 2; iron.itemId = "minecraft:iron_ingot";
        e.pieces.add(iron);
        int pouchIronBefore = e.pouchCount("minecraft:iron_ingot");
        assertTrue(pick(e, UpgradeCard.BLADE)); // + iron x4 bonus
        assertEquals(999999, iron.count);
        assertEquals(pouchIronBefore + 4, e.pouchCount("minecraft:iron_ingot"),
                "capped bonus goes to the pouch, not silently lost");
    }

    @Test void splitPuzzleRefusedOnFullBoard() {
        BackpackData d = BackpackData.createStarter(1);
        d.unlockFirstCells(54);
        Piece domino = new Piece(d.allocPieceId(), PieceKind.PUZZLE);
        domino.setPuzzleShape(PuzzleShape.DOMINO);
        d.pieces.add(domino);
        assertFalse(d.splitPuzzle(domino.id),
                "full board: splitting would strand unrecyclable singles");
        assertEquals(PuzzleShape.DOMINO, domino.puzzleShape);
        assertEquals(1, d.trayPuzzlePieces().size());
    }

    @Test void expansionDecompositionsIncludeL4AtFiveAndSix() {
        java.util.Set<PuzzleShape> atFive = new java.util.HashSet<>();
        java.util.Set<PuzzleShape> atSix = new java.util.HashSet<>();
        for (long seed = 0; seed < 400; seed++) {
            BackpackData d = BackpackData.createStarter(seed);
            d.level = 15;
            for (Piece p : d.grantExpansionPieces()) atFive.add(p.puzzleShape);
            BackpackData e = BackpackData.createStarter(seed);
            e.level = 30;
            for (Piece p : e.grantExpansionPieces()) atSix.add(p.puzzleShape);
        }
        assertTrue(atFive.contains(PuzzleShape.L4), "L4 appears at 5 cells: " + atFive);
        assertTrue(atSix.contains(PuzzleShape.L4), "L4 appears at 6 cells: " + atSix);
    }

    @Test void levelUpPreIssuesOfferForClientSync() {
        // 自迭代第2批: sync strips offerSeed, so the group must be
        // issued server-side at level-up or the client invents its own.
        BackpackData d = BackpackData.createStarter(424242);
        assertNull(d.issuedOffer);
        assertEquals(1, d.addExperienceFromOrb(20));
        assertEquals(1, d.pendingUpgrades);
        assertNotNull(d.issuedOffer, "offer pre-issued on level-up");
        assertEquals(3, d.issuedOffer.size());
        assertEquals(d.offerCount, d.issuedOfferCount);
        assertEquals(d.issuedOffer, d.upgradeChoices());
        // A seedless client mirror with the issued snapshot honours it.
        BackpackData client = BackpackData.createStarter(0);
        client.level = d.level; client.pendingUpgrades = 1;
        client.offerCount = d.offerCount;
        client.issuedOffer = new java.util.ArrayList<>(d.issuedOffer);
        client.issuedOfferCount = d.issuedOfferCount;
        assertEquals(d.issuedOffer, client.upgradeChoices());
    }

    @Test void staleExpansionOfferRefusedWhenTrayFillsBoard() {
        BackpackData d = BackpackData.createStarter(7);
        d.pendingUpgrades = 1;
        d.issuedOffer = new java.util.ArrayList<>(List.of(
                UpgradeCard.BACKPACK, UpgradeCard.BLADE, UpgradeCard.MINER));
        d.issuedOfferCount = d.offerCount;
        // Tray puzzle pieces claim every remaining cell after issue.
        d.unlockFirstCells(50);
        Piece tray = new Piece(d.allocPieceId(), PieceKind.PUZZLE);
        tray.setPuzzleShape(PuzzleShape.T4);
        d.pieces.add(tray);
        assertEquals(0, d.nextStageGain());
        assertFalse(d.chooseUpgrade(UpgradeCard.BACKPACK),
                "0-cell expansion must not eat the pending upgrade");
        assertEquals(1, d.pendingUpgrades);
        assertTrue(d.chooseUpgrade(UpgradeCard.BLADE),
                "other cards in the same offer still work");
        assertEquals(0, d.pendingUpgrades);
    }

    @Test void rerollExclusionCountsOnlyCardsStillInPool() {
        // Excluded group contains cards that have left the pool
        // (expansion full, vitality capped): the remaining excluded
        // card must still be excluded from the next offer.
        for (long seed = 0; seed < 200; seed++) {
            BackpackData d = BackpackData.createStarter(seed);
            d.unlockFirstCells(54);
            d.vitality = 20;
            d.pendingUpgrades = 1;
            d.rerollExcluded = new java.util.ArrayList<>(List.of(
                    UpgradeCard.BACKPACK, UpgradeCard.VITALITY, UpgradeCard.BLADE));
            assertFalse(d.upgradeChoices().contains(UpgradeCard.BLADE),
                    "seed " + seed + ": BLADE stays excluded");
        }
    }

    @Test void repairCardGridToolsOnly() {
        BackpackData d = BackpackData.createStarter(3);
        Piece stranded = new Piece(990, PieceKind.SWORD);
        stranded.inGrid = false;
        stranded.durability = 1;
        d.pieces.add(stranded);
        for (int i = 0; i < 100; i++) {
            d.offerCount = i;
            d.issuedOffer = null;
            assertFalse(d.upgradeChoices().contains(UpgradeCard.REPAIR),
                    "stranded-only damage does not offer REPAIR");
        }
        Piece grid = d.gridPieces().stream().filter(Piece::isTool)
                .findFirst().orElseThrow();
        grid.durability = 1;
        d.pendingUpgrades = 1;
        d.issuedOffer = new java.util.ArrayList<>(List.of(UpgradeCard.REPAIR));
        d.issuedOfferCount = d.offerCount;
        assertTrue(d.chooseUpgrade(UpgradeCard.REPAIR));
        assertEquals(grid.maxDurability, grid.durability);
        assertEquals(1, stranded.durability,
                "stranded tool not repaired, as card text states");
    }

    // ---- 自迭代第3批: attack/mining timing ----
    @Test void strikeDurationCapCoversCappedMining() {
        assertEquals(3600, Core.MINING_MAX_TICKS);
        assertEquals(Core.MINING_MAX_TICKS * 50, Core.MAX_STRIKE_DURATION_MS);
        assertTrue(Core.MAX_STRIKE_DURATION_MS > 60_000,
                "long digs must not truncate at the old 60s clamp");
        assertEquals(Core.MINING_MAX_TICKS,
                Core.miningTotalTicks(50f, 8f, Core.miningSpeedMultiplier(-1, 2, false, false)));
    }

    @Test void swingStartBlockedWindowAndPending() {
        assertFalse(Core.swingStartBlocked(107, 107, false, false), "hit at window edge");
        assertTrue(Core.swingStartBlocked(106, 107, false, false), "inside 10-tick window");
        assertTrue(Core.swingStartBlocked(200, 107, true, false), "same sword swinging");
        assertTrue(Core.swingStartBlocked(200, 107, false, true), "same target in flight");
        assertFalse(Core.swingStartBlocked(200, 107, false, false));
    }

    @Test void pendingHitAndMiningRevalidation() {
        assertTrue(Core.pendingHitValid(true, true, false, true, true, false, 49.0, true));
        assertFalse(Core.pendingHitValid(true, true, false, true, true, false, 49.01, true),
                "ran beyond 7 blocks");
        assertFalse(Core.pendingHitValid(true, true, true, true, true, false, 9, true), "broken");
        assertFalse(Core.pendingHitValid(true, true, false, false, true, false, 9, true),
                "mode cycled mid-swing");
        assertFalse(Core.pendingHitValid(true, true, false, true, false, false, 9, true), "died");
        assertFalse(Core.pendingHitValid(true, true, false, true, true, false, 9, false),
                "auto category toggled off");
        assertTrue(Core.miningStillValid(true, true, true, false, true, true));
        assertFalse(Core.miningStillValid(true, true, false, false, true, true), "mode cycled");
        assertFalse(Core.miningStillValid(true, true, true, false, false, true), "block changed");
        assertFalse(Core.miningStillValid(true, true, true, false, true, false), "out of reach");
    }

    @Test void knockPeaksAlignWithServerKnockGrid() {
        // Server knock sound/particles at 300/600/900ms; lunge peaks there.
        for (long t : new long[]{300, 600, 900, 3000})
            assertEquals(0.16, Core.miningKnockOffset(t), 1e-9, "contact at " + t + "ms");
        for (long t : new long[]{450, 750})
            assertEquals(-0.16, Core.miningKnockOffset(t), 1e-9, "recoil at " + t + "ms");
        assertTrue(Core.miningKnockDue(106, 100));
        assertFalse(Core.miningKnockDue(105, 100));
        assertEquals(75.0f, Core.miningKnockTilt(300), 1e-4);
    }

    @Test void crackStageMonotonicAndCapped() {
        assertEquals(0, Core.crackStage(0, 16));
        assertEquals(0, Core.crackStage(1, 16));
        assertEquals(5, Core.crackStage(8, 16));
        assertEquals(9, Core.crackStage(15, 16));
        assertEquals(9, Core.crackStage(16, 16), "never stage 10");
        assertEquals(9, Core.crackStage(9999, 16));
        int prev = -1;
        for (int e = 0; e <= 3600; e += 37) {
            int stage = Core.crackStage(e, 3600);
            assertTrue(stage >= prev && stage <= 9);
            prev = stage;
        }
    }

    @Test void orbitDroopAndAngleHelpers() {
        assertEquals(105.0f, Core.orbitTilt(true), 1e-6);
        assertEquals(45.0f, Core.orbitTilt(false), 1e-6);
        assertEquals(Core.orbitRadius(0) * 0.8, Core.orbitToolRadius(0, true, false), 1e-9);
        assertEquals(Core.orbitRadius(0) * 0.85, Core.orbitToolRadius(0, false, true), 1e-9);
        double bob0 = Core.orbitToolHeight(0, 0, 0.0, false);
        assertEquals(bob0 - 0.55, Core.orbitToolHeight(0, 0, 0.0, true), 1e-9);
        // Broken tools orbit slower; outer rings counter-rotate.
        double a = Core.orbitAngle(1.0, 0, 0, 8, false);
        double b = Core.orbitAngle(1.0, 0, 0, 8, true);
        assertTrue(b > 0 && b < a, "broken slower: " + b + " < " + a);
        assertTrue(Core.orbitAngle(1.0, 1, 0, 8, false) < 0.6, "ring1 counter-rotates");
        // Slot spacing is even within a ring.
        double s0 = Core.orbitAngle(0.0, 0, 0, 4, false);
        double s1 = Core.orbitAngle(0.0, 0, 1, 4, false);
        assertEquals(Math.PI / 2, s1 - s0, 1e-9);
    }

    private static int testPieceSeq = 5000;
    private static Piece gridPiece(BackpackData d, PieceKind kind, int x, int y) {
        Piece p = new Piece(testPieceSeq++, kind);
        p.inGrid = true; p.x = x; p.y = y;
        d.pieces.add(p);
        return p;
    }

    // ---- 自迭代第8批: target categories / buff system ----
    @Test void nonGridToolTriggerDoesNotResetCooldownOrCutGear() {
        BackpackData d = new BackpackData();
        Piece trig = gridPiece(d, PieceKind.SWORD, 4, 2);
        gridPiece(d, PieceKind.GEAR, 3, 2);
        Piece other = gridPiece(d, PieceKind.SWORD, 2, 2);
        trig.cooldown = 77; other.cooldown = 100;
        trig.inGrid = false; // stranded tray tool
        d.onToolTriggered(trig);
        assertEquals(77, trig.cooldown, "non-grid trigger must not reset its cooldown");
        assertEquals(100, other.cooldown, "non-grid trigger must not cut through the gear");
    }

    @Test void emptyMaterialStackGrantsNoBonusDirectOrMirrored() {
        BackpackData d = new BackpackData();
        Piece sword = gridPiece(d, PieceKind.SWORD, 4, 2);
        int base = d.swordDamage(sword);
        Piece iron = gridPiece(d, PieceKind.MATERIAL, 3, 2);
        iron.material = Material.IRON; iron.count = 0;
        assertEquals(base, d.swordDamage(sword), "count-0 material grants nothing");
        iron.count = 1;
        assertEquals(base + 2, d.swordDamage(sword), "count-1 material grants +2");

        BackpackData d2 = new BackpackData();
        Piece sword2 = gridPiece(d2, PieceKind.SWORD, 4, 2);
        int base2 = d2.swordDamage(sword2);
        Piece far = gridPiece(d2, PieceKind.MATERIAL, 2, 2);
        far.material = Material.IRON; far.count = 0;
        gridPiece(d2, PieceKind.MIRROR, 3, 2);
        assertEquals(base2, d2.swordDamage(sword2), "mirror copies nothing from an empty stack");
        far.count = 5;
        assertEquals(base2 + 2, d2.swordDamage(sword2), "mirror copies the iron gain");
    }

    @Test void mirrorCopyStacksWithDirectSameMaterial() {
        BackpackData d = new BackpackData();
        Piece sword = gridPiece(d, PieceKind.SWORD, 4, 2);
        int base = d.swordDamage(sword);
        Piece far = gridPiece(d, PieceKind.MATERIAL, 2, 2);
        far.material = Material.IRON;
        gridPiece(d, PieceKind.MIRROR, 3, 2);
        Piece direct = gridPiece(d, PieceKind.MATERIAL, 5, 2);
        direct.material = Material.IRON;
        assertEquals(base + 4, d.swordDamage(sword),
                "direct iron +2 and mirror-copied iron +2 stack");
        // Two direct irons (both rows, same kind) still grant once.
        BackpackData d2 = new BackpackData();
        Piece sword2 = gridPiece(d2, PieceKind.SWORD, 4, 2);
        int base2 = d2.swordDamage(sword2);
        Piece a = gridPiece(d2, PieceKind.MATERIAL, 3, 2); a.material = Material.IRON;
        Piece b = gridPiece(d2, PieceKind.MATERIAL, 5, 3); b.material = Material.IRON;
        assertEquals(base2 + 2, d2.swordDamage(sword2),
                "same-kind direct materials grant once");
    }

    // ---- 自迭代第9批: performance / compatibility / building / offhand / crafting ----
    @Test void placementConsumesOnlyWhenPlacedOrShrank() {
        assertTrue(Core.placementConsumes(true, true));
        assertTrue(Core.placementConsumes(true, false),
                "probe shrank: vanilla placement or consuming interaction");
        assertTrue(Core.placementConsumes(false, true),
                "state changed: layer stacking / placement without shrink");
        assertFalse(Core.placementConsumes(false, false),
                "interaction-only BlockItem must not delete a building block");
    }

    @Test void buildingClickPreferredOnlyWhenModeOnAndBlock() {
        assertTrue(Core.buildingClickPreferred(true, true),
                "carrot/redstone click -> building slot while placing");
        assertFalse(Core.buildingClickPreferred(false, true),
                "mode off keeps drag-to-grid food/material routing");
        assertFalse(Core.buildingClickPreferred(true, false));
        assertFalse(Core.buildingClickPreferred(false, false));
    }

    @Test void bestToolsScoresEachCandidateOnce() {
        BackpackData d = new BackpackData();
        for (int i = 0; i < 4; i++) {
            Piece p = gridPiece(d, PieceKind.PICKAXE, i * 2, 0);
            p.tier = ToolTier.IRON;
            p.durability = p.maxDurability = 250;
        }
        int[] calls = {0};
        List<Piece> best = d.bestTools(PieceKind.PICKAXE, 0, false, true,
                p -> { calls[0]++; return p.tier.mineSpeed; });
        assertEquals(4, calls[0],
                "score reads enchantment NBT: exactly once per candidate");
        assertEquals(4, best.size(), "equal score/tier keeps all, id order");
        for (int i = 1; i < best.size(); i++)
            assertTrue(best.get(i - 1).id < best.get(i).id);
    }

    @Test void readyAutoSwordsStrongestFirstAndEmptyWhenNoneReady() {
        BackpackData d = new BackpackData();
        assertTrue(d.readyAutoSwords().isEmpty());
        Piece weak = gridPiece(d, PieceKind.SWORD, 0, 0);
        weak.tier = ToolTier.WOOD;
        weak.durability = weak.maxDurability = 59;
        Piece strong = gridPiece(d, PieceKind.SWORD, 2, 0);
        strong.tier = ToolTier.NETHERITE;
        strong.durability = strong.maxDurability = 2031;
        Piece cooling = gridPiece(d, PieceKind.SWORD, 4, 0);
        cooling.tier = ToolTier.DIAMOND;
        cooling.durability = cooling.maxDurability = 1561;
        cooling.cooldown = 5;
        List<Piece> ready = d.readyAutoSwords();
        assertEquals(2, ready.size(), "cooling sword excluded");
        assertEquals(strong.id, ready.get(0).id, "strongest first");
        assertEquals(weak.id, ready.get(1).id);
    }

    @Test void orbitSignatureStableAndChangesWithOrbitState() {
        BackpackData d = new BackpackData();
        Piece sword = gridPiece(d, PieceKind.SWORD, 0, 0);
        sword.itemId = "minecraft:iron_sword";
        sword.durability = sword.maxDurability = 250;
        String sig = d.orbitSignature();
        assertEquals(sig, d.orbitSignature(), "stable when nothing changed");
        sword.mode = ToolMode.MANUAL;
        assertNotEquals(sig, d.orbitSignature(), "manual tool leaves orbit");
        sword.mode = ToolMode.AUTO;
        assertEquals(sig, d.orbitSignature());
        sword.durability = 0;
        assertNotEquals(sig, d.orbitSignature(), "broken state is in the signature");
        sword.durability = 250;
        Piece food = gridPiece(d, PieceKind.FOOD, 2, 0);
        food.itemId = "minecraft:bread";
        assertEquals(sig, d.orbitSignature(), "non-tools never enter the signature");
    }

    // ---- 自迭代第6批: food / durability / materials / containers ----
    @Test void autoEatDueAndPieceAllowed() {
        assertTrue(Core.autoEatDue(0));
        assertTrue(Core.autoEatDue(14), "threshold is inclusive");
        assertFalse(Core.autoEatDue(15));
        assertFalse(Core.autoEatDue(20));
        assertTrue(Core.autoEatPieceAllowed("minecraft:bread", false, false));
        assertTrue(Core.autoEatPieceAllowed("minecraft:bread", false, true),
                "plain food still eats with a chest open");
        assertFalse(Core.autoEatPieceAllowed("minecraft:bread", true, false),
                "never while using another item (bow/shield/milk)");
        assertTrue(Core.autoEatPieceAllowed("minecraft:chorus_fruit", false, false));
        assertFalse(Core.autoEatPieceAllowed("minecraft:chorus_fruit", false, true),
                "chorus teleport must not close a vanilla container");
        assertFalse(Core.autoEatPieceAllowed(null, true, false));
    }

    @Test void autoEatLiveFoodPropertiesWinOverStored() {
        // Legacy piece stored bread defaults (5 / gain 6.0) but is steak.
        assertEquals(8, Core.autoEatNutrition(5, 8, true));
        assertEquals(0.8f, Core.autoEatSaturationModifier(6.0f, 5, 0.8f, true), 1e-6);
        // Item gone from the game: stored values are the fallback.
        assertEquals(5, Core.autoEatNutrition(5, 8, false));
        assertEquals(0.6f, Core.autoEatSaturationModifier(6.0f, 5, 0.8f, false), 1e-6,
                "stored gain divides back to the modifier");
        assertEquals(0, Core.autoEatNutrition(5, 0, true),
                "live zero-nutrition food is not upgraded to stored bread");
    }

    @Test void tagUnbreakableTopLevelOnly() {
        assertTrue(Core.tagUnbreakable("{Unbreakable:1b}"));
        assertTrue(Core.tagUnbreakable("{display:{Name:'x'},Unbreakable:1b,Enchantments:[]}"));
        assertTrue(Core.tagUnbreakable("{Unbreakable:true}"));
        assertFalse(Core.tagUnbreakable("{Unbreakable:0b}"));
        assertFalse(Core.tagUnbreakable("{BlockEntityTag:{Items:[{tag:{Unbreakable:1b}}]}}"),
                "nested contents do not make the carrier unbreakable");
        assertFalse(Core.tagUnbreakable("{display:{Name:'Unbreakable:1b'}}"),
                "a rename is not the flag");
        assertFalse(Core.tagUnbreakable(""));
        assertFalse(Core.tagUnbreakable(null));
    }

    @Test void brokenSwordDoesNotBlockFist() {
        assertTrue(Core.swordBlocksFist(ToolMode.AUTO, false));
        assertTrue(Core.swordBlocksFist(ToolMode.MANUAL, false));
        assertFalse(Core.swordBlocksFist(ToolMode.AUTO, true),
                "broken sword can never swing: fists work again");
        assertFalse(Core.swordBlocksFist(ToolMode.MANUAL, true));
        assertFalse(Core.swordBlocksFist(ToolMode.DISABLED, false));
        assertFalse(Core.swordBlocksFist(ToolMode.DISABLED, true));
    }

    @Test void handStaysStillWhileToolsWork() {
        // Tool strike/dig running: hand still whatever the click is.
        assertTrue(Core.suppressHandSwing(true, false));
        assertTrue(Core.suppressHandSwing(true, true));
        // Tool handles the click: hand still.
        assertTrue(Core.suppressHandSwing(false, true));
        // Genuine hand work: vanilla swing kept.
        assertFalse(Core.suppressHandSwing(false, false));
        // Block: AUTO flies/queues -> still; ready MANUAL hand-mines
        // -> swing; unbreakable/wrong kind/no AUTO -> vanilla.
        assertTrue(Core.toolHandlesBlockClick(true, true, true, false));
        assertFalse(Core.toolHandlesBlockClick(true, true, true, true),
                "ready MANUAL tool: player hand-mines, arm swings");
        assertFalse(Core.toolHandlesBlockClick(true, false, true, false),
                "unbreakable stays vanilla");
        assertFalse(Core.toolHandlesBlockClick(false, true, true, false));
        assertFalse(Core.toolHandlesBlockClick(true, true, false, false),
                "no AUTO tool: hand mines");
        // Entity: sword takes it / blocks fist -> still; no sword
        // -> bare fists swing.
        assertTrue(Core.toolHandlesEntityClick(true));
        assertFalse(Core.toolHandlesEntityClick(false));
    }

    @Test void sortPouchMergesAndSorts() {
        BackpackData d = BackpackData.createStarter(3);
        for (var s : d.pouch) s.clear();
        d.pouchAdd("minecraft:iron_ingot", 10, 64);
        d.pouchAdd("minecraft:coal", 5, 64);
        d.pouchAdd("minecraft:iron_ingot", 60, 64);
        assertTrue(d.sortPouch());
        assertEquals("minecraft:coal", d.pouch[0].itemId);
        assertEquals("minecraft:iron_ingot", d.pouch[1].itemId);
        assertEquals(64, d.pouch[1].count);
        assertEquals(6, d.pouch[2].count);
        assertFalse(d.sortPouch(), "already sorted: no change");
    }

    @Test void sortPouchRespectsMaxStack() {
        // 0.12.3: merging past maxStack (sword x2, egg x32) made
        // read-back clamp delete the overflow on relog.
        BackpackData d = BackpackData.createStarter(3);
        for (var s : d.pouch) s.clear();
        d.pouchAdd("minecraft:wooden_sword", 1, 1);
        d.pouchAdd("minecraft:wooden_sword", 1, 1);
        d.pouchAdd("minecraft:egg", 16, 16);
        d.pouchAdd("minecraft:egg", 16, 16);
        d.sortPouch(id -> id.endsWith("sword") ? 1 : 16);
        int swords = 0, eggs = 0;
        for (var s : d.pouch) {
            if (s.itemId.endsWith("sword")) { swords++; assertEquals(1, s.count); }
            if (s.itemId.endsWith("egg")) { eggs++; assertEquals(16, s.count); }
        }
        assertEquals(2, swords);
        assertEquals(2, eggs);
    }

    @Test void displayDamageForPouchStacks() {
        assertEquals(0, Core.displayDamage(250, -1), "full / not damageable");
        assertEquals(0, Core.displayDamage(250, 250));
        assertEquals(213, Core.displayDamage(250, 37));
        assertEquals(250, Core.displayDamage(250, 0), "broken renders fully worn");
        assertEquals(0, Core.displayDamage(250, 999), "over-full clamps, never negative");
        assertEquals(0, Core.displayDamage(0, 0));
    }
}
