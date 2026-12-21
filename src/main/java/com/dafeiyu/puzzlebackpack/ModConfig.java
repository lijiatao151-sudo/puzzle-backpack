package com.dafeiyu.puzzlebackpack;

import net.minecraftforge.common.ForgeConfigSpec;

/**
 * Server/common config (100条#63/#64/#100): balance knobs that used
 * to be hard-coded. Defaults match the video / user hard rules
 * (reroll 2 gold). Edit config/puzzlebackpack-common.toml on the
 * server; both sides should agree for display values.
 */
public final class ModConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.IntValue REROLL_GOLD_COST;
    public static final ForgeConfigSpec.IntValue PITY_THRESHOLD;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        b.push("balance");
        REROLL_GOLD_COST = b.comment("Gold ingots (from pouch) per upgrade reroll")
                .defineInRange("rerollGoldCost", 2, 0, 64);
        PITY_THRESHOLD = b.comment(
                        "Offers without expansion before it is guaranteed")
                .defineInRange("pityThreshold", 2, 1, 20);
        b.pop();
        SPEC = b.build();
    }

    private ModConfig() {}

    public static int rerollGoldCost() {
        try { return REROLL_GOLD_COST.get(); } catch (Exception e) { return 2; }
    }

    public static int pityThreshold() {
        try { return PITY_THRESHOLD.get(); } catch (Exception e) { return 2; }
    }
}
