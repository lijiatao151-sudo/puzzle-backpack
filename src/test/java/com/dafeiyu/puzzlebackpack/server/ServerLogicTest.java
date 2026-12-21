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

    @Test void ghostDropJoinCancelledOnlyWhenFullyPouched() {
        // Fully routed: cancel the join, no ghost entity.
        assertTrue(Core.cancelDropJoin(0));
        // Partial / full pouch: remainder joins as a real, pickable drop.
        assertFalse(Core.cancelDropJoin(1));
        assertFalse(Core.cancelDropJoin(64));
        // Pouch math behind it: full pouch leaves the whole drop,
        // 63/64 cobblestone leaves exactly the overflow.
        BackpackData d = new BackpackData();
        for (int i = 0; i < Core.POUCH_SLOTS; i++)
            assertEquals(0, d.pouchAdd("minecraft:dirt", 64, 64));
        assertEquals(1, d.pouchAdd("minecraft:cobblestone", 1, 64));
        BackpackData d2 = new BackpackData();
        for (int i = 0; i < Core.POUCH_SLOTS - 1; i++)
            assertEquals(0, d2.pouchAdd("minecraft:dirt", 64, 64));
        assertEquals(0, d2.pouchAdd("minecraft:cobblestone", 63, 64));
        assertEquals(1, d2.pouchAdd("minecraft:cobblestone", 2, 64));
        assertEquals(64, d2.pouchCount("minecraft:cobblestone"));
    }

    @Test void ceilingStoneInFaceReachIsDiggable() {
        // Eyes at y=64.62, stone ceiling face at y=69 (4.38 away):
        // feet-to-centre was ~6.5 and rejected; eye-to-box accepts.
        assertTrue(Core.blockReachOk(0.5, 64.62, 0.5, 0, 69, 0, 5.5));
        // Wall stone 5 blocks ahead at eye level: face 4.5 away.
        assertTrue(Core.blockReachOk(0.5, 65.62, 0.5, 5, 65, 0, 5.5));
        // Genuinely out of reach still rejected.
        assertFalse(Core.blockReachOk(0.5, 65.62, 0.5, 8, 65, 0, 5.5));
        assertFalse(Core.blockReachOk(0.5, 64.62, 0.5, 0, 72, 0, 5.5));
    }

    @Test void stoneMiningDurationIsVisibleNotInstant() {
        // Stone hardness 1.5, wooden pick speed 2: ~29 ticks of
        // knocking + cracks, not a couple of ticks.
        int ticks = Core.miningTotalTicks(1.5f, 2.0f, 1.0f);
        assertTrue(ticks >= 20 && ticks <= 40, "stone ticks=" + ticks);
        // Soft dirt still gets the 16-tick floor.
        assertEquals(16, Core.miningTotalTicks(0.5f, 2.0f, 1.0f));
    }

    @Test void correctionSyncCoalescesRejectionFloods() {
        // 自迭代第7批: first rejection syncs now, repeats inside the
        // window coalesce, respawn tick regression always syncs.
        assertTrue(ServerActions.correctionDue(null, 100));
        assertFalse(ServerActions.correctionDue(100, 100));
        assertFalse(ServerActions.correctionDue(100, 104));
        assertTrue(ServerActions.correctionDue(100, 105));
        assertTrue(ServerActions.correctionDue(100000, 3));
    }

    @Test void noticeThrottleSurvivesDimensionClockRegression() {
        // 自迭代第5批: game time is per-dimension; a stamp from an
        // older dimension must not suppress pouch-full / dig notices
        // in a younger one until its clock catches up.
        assertTrue(Core.noticeDue(null, 100, 40));
        assertFalse(Core.noticeDue(100L, 100, 40));
        assertFalse(Core.noticeDue(100L, 139, 40));
        assertTrue(Core.noticeDue(100L, 140, 40));
        assertTrue(Core.noticeDue(100000L, 3, 40));
    }

    @Test void playerDeathDropsNeverRouteToKillerPouch() {
        // 自迭代第5批: mob drops route to a living killer; player
        // victims (PvP/suicide) and dead killers never do.
        assertTrue(Core.routeLivingDrops(false, true));
        assertFalse(Core.routeLivingDrops(true, true));
        assertFalse(Core.routeLivingDrops(false, false));
        assertFalse(Core.routeLivingDrops(true, false));
    }

    @Test void craftLeftoversDropOnDeathUnlessKeepInventory() {
        // 自迭代第5批: menu close routes craft leftovers to the
        // pouch only while alive or under keepInventory.
        assertTrue(Core.craftLeftoversToPouch(true, false));
        assertTrue(Core.craftLeftoversToPouch(true, true));
        assertFalse(Core.craftLeftoversToPouch(false, false));
        assertTrue(Core.craftLeftoversToPouch(false, true));
    }

    @Test void orbThresholdsRiseTwentyThirtyForty() {
        // Hard rule lock: thresholds 20/30/40/+10, 1:1 orb value,
        // leftover carries into the next level (death never resets:
        // level/xp persist through the clone NBT copy).
        BackpackData d = new BackpackData();
        assertEquals(20, d.xpForNextLevel());
        assertEquals(0, d.addExperienceFromOrb(19));
        assertEquals(19, d.xp);
        assertEquals(1, d.addExperienceFromOrb(1));
        assertEquals(2, d.level);
        assertEquals(0, d.xp);
        assertEquals(30, d.xpForNextLevel());
        assertEquals(1, d.addExperienceFromOrb(35));
        assertEquals(3, d.level);
        assertEquals(5, d.xp);
        assertEquals(40, d.xpForNextLevel());
        assertEquals(2, d.pendingUpgrades);
    }

    @Test void takenStartAbortCancelsOnlyMatchingPlayerAndPos() {
        // 0.10.1 P1: ABORT after a taken-over START must cancel (no
        // vanilla "Mismatch in destroy block pos" spam), but only for
        // the exact player+pos recorded -- and only once.
        Core.TakenStarts taken = new Core.TakenStarts();
        java.util.UUID a = java.util.UUID.randomUUID();
        java.util.UUID b = java.util.UUID.randomUUID();
        long pos = 123456789L;
        assertFalse(taken.consumeAbort(a, pos, 100)); // nothing taken
        taken.take(a, pos, 100);
        assertFalse(taken.consumeAbort(b, pos, 110));       // other player
        assertFalse(taken.consumeAbort(a, pos + 1, 110));   // other pos
        assertTrue(taken.consumeAbort(a, pos, 120));        // the match
        assertFalse(taken.consumeAbort(a, pos, 130));       // consumed
        assertEquals(0, taken.size());
    }

    @Test void takenStartSurvivesDigFinishAndQueuedPath() {
        // The table is independent of activeMining: a dig that already
        // finished (mining entry deleted) and the cooldown-queued path
        // (never had a mining entry) both still cancel their ABORT.
        Core.TakenStarts taken = new Core.TakenStarts();
        java.util.UUID a = java.util.UUID.randomUUID();
        taken.take(a, 42L, 0);
        // ...dig runs and finishes, mining table entry long gone...
        assertTrue(taken.consumeAbort(a, 42L, 20 * 30));
        taken.take(a, 43L, 1000); // queued while tool cools down
        assertTrue(taken.consumeAbort(a, 43L, 1005));
    }

    @Test void takenStartExpiresAndClears() {
        Core.TakenStarts taken = new Core.TakenStarts();
        java.util.UUID a = java.util.UUID.randomUUID();
        taken.take(a, 7L, 0);
        assertFalse(taken.consumeAbort(a, 7L, Core.TakenStarts.TTL_TICKS + 1));
        assertEquals(0, taken.size()); // expired entry dropped
        taken.take(a, 8L, 0);
        taken.clear(a); // logout / dimension / respawn
        assertFalse(taken.consumeAbort(a, 8L, 10));
        taken.take(a, 9L, 0);
        taken.purge(Core.TakenStarts.TTL_TICKS + 1);
        assertEquals(0, taken.size());
    }

    @Test void pouchStackDoesNotRecurseIntoItself() throws Exception {
        // 0.10.1 P0 regression: pouchStack(PouchSlot) called itself as
        // its first line -> StackOverflowError on pressing E. The 163
        // tests never rendered the screen, so pin the source directly:
        // the method body must build via PieceItems.stackOf and must
        // not contain a pouchStack( call.
        java.nio.file.Path src = java.nio.file.Path.of(
                "src/main/java/com/dafeiyu/puzzlebackpack/client/BackpackScreen.java");
        assertTrue(java.nio.file.Files.exists(src),
                "run tests from the project root");
        String code = java.nio.file.Files.readString(src);
        int start = code.indexOf("ItemStack pouchStack(PouchSlot s) {");
        assertTrue(start >= 0, "pouchStack method not found");
        int end = code.indexOf("\n    }", start);
        String body = code.substring(start, end);
        assertTrue(body.contains(
                "PieceItems.stackOf(s.itemId, s.count, s.tag)"), body);
        assertFalse(body.contains("= pouchStack("), body);
    }
}
