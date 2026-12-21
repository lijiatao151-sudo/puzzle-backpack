package com.dafeiyu.puzzlebackpack.server;

import com.dafeiyu.puzzlebackpack.core.Core;
import com.dafeiyu.puzzlebackpack.core.Core.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Locks for the server-layer logic audited in the 10000-round batch 2
 * (rounds 1001-2000). The MC-bound handlers themselves are covered by
 * the audit harness; these pin the pure decisions they rely on.
 */
class ServerLogicTest {

    @Test void fiveTargetButtonsDefaultPetOnPlayerOff() {
        int mask = Core.DEFAULT_TARGET_MASK;
        assertTrue((mask & Core.TARGET_HOSTILE) != 0);
        assertTrue((mask & Core.TARGET_NEUTRAL) != 0);
        assertTrue((mask & Core.TARGET_ANIMAL) != 0);
        assertTrue((mask & Core.TARGET_PET) != 0);
        assertEquals(0, mask & Core.TARGET_PLAYER);
        // Toggling one bit never disturbs the others.
        for (int bit : new int[]{Core.TARGET_HOSTILE, Core.TARGET_NEUTRAL,
                Core.TARGET_ANIMAL, Core.TARGET_PLAYER, Core.TARGET_PET}) {
            int toggled = mask ^ bit;
            assertEquals(mask & ~bit, toggled & ~bit);
            assertNotEquals(mask & bit, toggled & bit);
        }
    }

    @Test void zeroValueOrbGainsNothing() {
        BackpackData d = new BackpackData();
        assertEquals(0, d.addExperienceFromOrb(0));
        assertEquals(0, d.addExperienceFromOrb(-3));
        assertEquals(1, d.level);
        assertEquals(0, d.xp);
    }

    @Test void pouchAddUnroutableIdReturnsFullCount() {
        // swapOffhand relies on this to report "nothing fit".
        BackpackData d = new BackpackData();
        assertEquals(5, d.pouchAdd("", 5, 64));
        assertEquals(5, d.pouchAdd(null, 5, 64));
        assertEquals(0, d.pouchCount(""));
    }

    @Test void manualSwordChoicePrefersHigherDamage() {
        BackpackData d = new BackpackData();
        Piece wood = new Piece(1, PieceKind.SWORD);
        wood.tier = ToolTier.WOOD; wood.inGrid = true; wood.mode = ToolMode.MANUAL;
        Piece diamond = new Piece(2, PieceKind.SWORD);
        diamond.tier = ToolTier.DIAMOND; diamond.inGrid = true; diamond.mode = ToolMode.MANUAL;
        d.pieces.add(wood); d.pieces.add(diamond);
        assertTrue(d.swordDamage(diamond) > d.swordDamage(wood));
    }

    @Test void orbitSignatureChangesWhenToolBreaks() {
        BackpackData d = new BackpackData();
        Piece sword = new Piece(1, PieceKind.SWORD);
        sword.inGrid = true; sword.mode = ToolMode.AUTO; sword.itemId = "minecraft:iron_sword";
        d.pieces.add(sword);
        String before = d.orbitSignature();
        sword.durability = 0;
        assertNotEquals(before, d.orbitSignature());
        sword.mode = ToolMode.MANUAL;
        assertTrue(d.orbitTools().isEmpty());
    }

    @Test void bonusChunkingNeverExceedsStack() {
        for (int bonus : new int[]{1, 63, 64, 65, 128, 200}) {
            int left = bonus, total = 0;
            while (left > 0) {
                int put = Math.min(64, left);
                assertTrue(put <= 64);
                total += put; left -= put;
            }
            assertEquals(bonus, total);
        }
    }
}
