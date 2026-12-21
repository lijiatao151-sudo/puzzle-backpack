package com.dafeiyu.puzzlebackpack.core;

import com.dafeiyu.puzzlebackpack.core.Core.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 0.12.1: perf invariants (shared cells, array occupancy) must not
 *  change gameplay semantics; video-gap fixes at Core level. */
class PerfVideoTest {

    @Test void cellsAreSharedAndStableAcrossCalls() {
        Piece sword = new Piece(1, PieceKind.SWORD);
        assertSame(sword.cells(), sword.cells());
        assertSame(Core.shapeCells(PuzzleShape.T4), Core.shapeCells(PuzzleShape.T4));
        assertSame(Core.puzzleCells(PuzzleShape.L3, 5), Core.puzzleCells(PuzzleShape.L3, 1));
        assertThrows(UnsupportedOperationException.class,
                () -> sword.cells().add(new int[]{9, 9}));
    }

    @Test void cellCountMatchesCellsForEveryKindShapeRotation() {
        for (PieceKind kind : PieceKind.values()) {
            Piece p = new Piece(1, kind);
            for (int rot = 0; rot < 4; rot++) {
                p.rotation = rot;
                assertEquals(p.cells().size(), p.cellCount(), kind + " rot " + rot);
            }
        }
        for (PuzzleShape shape : PuzzleShape.values()) {
            Piece p = new Piece(1, PieceKind.PUZZLE);
            p.setPuzzleShape(shape);
            for (int rot = 0; rot < 4; rot++) {
                p.rotation = rot;
                assertEquals(shape.cellCount, p.cellCount());
                assertEquals(p.cells().size(), p.cellCount());
            }
        }
    }

    @Test void occupancyArrayMatchesMapAndAdjacency() {
        BackpackData d = BackpackData.createStarter(7);
        Piece[] arr = d.occupancyArray();
        assertEquals(Core.GRID_CELLS, arr.length);
        int filled = 0;
        for (Piece p : arr) if (p != null) filled++;
        assertEquals(d.occupancyMap().size(), filled);
        // Every grid piece occupies exactly cellCount array slots.
        for (Piece p : d.pieces) {
            if (!p.inGrid) continue;
            int n = 0;
            for (Piece q : arr) if (q == p) n++;
            assertEquals(p.cellCount(), n, "piece " + p.id);
        }
    }

    @Test void outOfBoardPieceGrantsNoAdjacency() {
        BackpackData d = new BackpackData();
        d.initialized = true;
        Piece sword = new Piece(1, PieceKind.SWORD);
        sword.inGrid = true; sword.x = 0; sword.y = 0;
        Piece iron = new Piece(2, PieceKind.MATERIAL);
        iron.material = Material.IRON; iron.count = 4;
        iron.inGrid = true; iron.x = -1; iron.y = 0; // corrupt: off-board
        d.pieces.add(sword); d.pieces.add(iron);
        assertEquals(sword.tier.swordDamage, d.swordDamage(sword));
    }

    @Test void hourglassClearReportsDirtyOnlyWhenItClears() {
        BackpackData d = new BackpackData();
        d.initialized = true;
        Piece sword = new Piece(1, PieceKind.SWORD);
        sword.inGrid = true; sword.x = 1; sword.y = 0; sword.cooldown = 500;
        Piece glass = new Piece(2, PieceKind.HOURGLASS);
        glass.inGrid = true; glass.x = 0; glass.y = 0;
        d.pieces.add(sword); d.pieces.add(glass);
        boolean cleared = false;
        for (int i = 0; i < Core.HOURGLASS_PERIOD_TICKS; i++)
            cleared |= d.tickCooldowns();
        assertTrue(cleared, "hourglass clear must report for sync");
        assertEquals(0, sword.cooldown);
        // Next period: nothing cooling, no dirty report.
        boolean clearedAgain = false;
        for (int i = 0; i < Core.HOURGLASS_PERIOD_TICKS; i++)
            clearedAgain |= d.tickCooldowns();
        assertFalse(clearedAgain);
    }

    @Test void readyAutoSwordsOrderUnchanged() {
        BackpackData d = new BackpackData();
        d.initialized = true;
        Piece wood = new Piece(1, PieceKind.SWORD);
        wood.inGrid = true; wood.x = 0; wood.y = 0;
        Piece diamond = new Piece(2, PieceKind.SWORD);
        diamond.tier = ToolTier.DIAMOND;
        diamond.inGrid = true; diamond.x = 2; diamond.y = 0;
        Piece cooling = new Piece(3, PieceKind.SWORD);
        cooling.tier = ToolTier.NETHERITE; cooling.cooldown = 10;
        cooling.inGrid = true; cooling.x = 4; cooling.y = 0;
        d.pieces.add(wood); d.pieces.add(diamond); d.pieces.add(cooling);
        var ready = d.readyAutoSwords();
        assertEquals(2, ready.size());
        assertEquals(diamond.id, ready.get(0).id);
        assertEquals(wood.id, ready.get(1).id);
    }

    @Test void bestToolsHarvestBarSemantics() {
        BackpackData d = new BackpackData();
        d.initialized = true;
        Piece gold = new Piece(1, PieceKind.PICKAXE);
        gold.tier = ToolTier.GOLD; gold.inGrid = true; gold.x = 0; gold.y = 0;
        Piece diamond = new Piece(2, PieceKind.PICKAXE);
        diamond.tier = ToolTier.DIAMOND; diamond.inGrid = true; diamond.x = 3; diamond.y = 0;
        d.pieces.add(gold); d.pieces.add(diamond);
        // Diamond ore (tier 3): only diamond qualifies despite gold speed.
        var group = d.bestTools(PieceKind.PICKAXE, 3, false, false,
                p -> p.tier.mineSpeed);
        assertEquals(1, group.size());
        assertEquals(diamond.id, group.get(0).id);
        // No harvest requirement: gold speed wins.
        group = d.bestTools(PieceKind.PICKAXE, 0, false, false,
                p -> p.tier.mineSpeed);
        assertEquals(gold.id, group.get(0).id);
        // Stone (tier 1): gold harvests like wood, diamond wins.
        group = d.bestTools(PieceKind.PICKAXE, 1, false, false,
                p -> p.tier.mineSpeed);
        assertEquals(diamond.id, group.get(0).id);
    }
}
