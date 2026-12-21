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
        assertEquals(15, e.unlockedCount());
        assertEquals(5, e.pouchCount("minecraft:gold_ingot"));
        assertEquals(32, e.buildingCount);
        assertEquals(d.pieces.size(), e.pieces.size());
        assertEquals(d.autoTargetMask, e.autoTargetMask);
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
        assertEquals(2, d.choicesSinceExpansion);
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
        assertTrue((d.autoTargetMask & Core.TARGET_PET) != 0,
                "corrected pet default applied to old saves");
    }
}
