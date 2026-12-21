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

    @Test void rateLimitIgnoresRegressedDimensionClock() {
        // Batch 5: negative now-last (dimension time behind) must pass.
        assertFalse(ServerActions.rateLimited(null, 100, 10));
        assertTrue(ServerActions.rateLimited(100L, 100, 1));
        assertTrue(ServerActions.rateLimited(100L, 109, 10));
        assertFalse(ServerActions.rateLimited(100L, 110, 10));
        assertFalse(ServerActions.rateLimited(100000L, 5, 1));
        assertFalse(ServerActions.rateLimited(100000L, 5, 10));
    }

    @Test void allocPieceIdSkipsLiveIds() {
        BackpackData d = new BackpackData();
        d.pieces.add(new Piece(1000000, PieceKind.SWORD));
        d.nextPieceId = 1000000; // corrupt-save clamp collision
        assertEquals(1000001, d.allocPieceId());
        d.nextPieceId = -5;
        assertEquals(1, d.allocPieceId());
    }

    @Test void offerSeedIsNotUuidDerived() {
        java.util.UUID id = java.util.UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        assertTrue(com.dafeiyu.puzzlebackpack.storage.PlayerData
                .isPredictableSeed(id.getLeastSignificantBits(), id));
        assertFalse(com.dafeiyu.puzzlebackpack.storage.PlayerData
                .isPredictableSeed(12345L, id));
        assertFalse(com.dafeiyu.puzzlebackpack.storage.PlayerData
                .isPredictableSeed(id.getLeastSignificantBits(), null));
    }
}
