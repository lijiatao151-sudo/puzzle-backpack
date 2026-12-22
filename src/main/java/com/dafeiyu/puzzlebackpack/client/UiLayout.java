package com.dafeiyu.puzzlebackpack.client;

/**
 * Main-screen layout (video frames): vanilla light-gray, two separate
 * floating panels. Left panel: armour column, black player-model box,
 * 2x2 crafting + arrow + output, offhand slot below crafting, one title
 * row (name + unlocked/54 + XP bar + Lv.) directly above the 9x6 grid,
 * hint line at the bottom. Right panel: pouch 4x2, building slot [B],
 * puzzle tray (3 pieces per page), auto-attack targets in 3+2 rows.
 */
public final class UiLayout {
    private UiLayout() {}

    public static final int LEFT_W = 196;
    public static final int RIGHT_X = 202;
    public static final int RIGHT_W = 88;
    public static final int PANEL_W = RIGHT_X + RIGHT_W;   // 290
    public static final int PANEL_H = 248;

    // left panel top section (must match menu.BackpackMenu slot coords)
    public static final int ARMOR_X = 8, ARMOR_Y = 10;
    public static final int MODEL_X = 32, MODEL_Y = 10, MODEL_W = 56, MODEL_H = 72;
    public static final int CRAFT_X = 96, CRAFT_Y = 16;
    public static final int RESULT_X = 152, RESULT_Y = 25;
    public static final int OFFHAND_X = 96, OFFHAND_Y = 58;

    // title row + grid
    public static final int TITLE_Y = 90;
    public static final int GRID_X = 17, GRID_Y = 104, CELL = 18;
    public static final int GRID_COLS = 9, GRID_ROWS = 6;
    public static final int HINT_Y = 218;
    public static final int PENDING_Y = 232;

    // right side: FOUR separate floating panels (video), 4px gaps:
    // pouch 0..58, building 62..102, tray 106..206, targets 210..248
    public static final int POUCH_PANEL_Y = 0, POUCH_PANEL_H = 58;
    public static final int BUILDING_PANEL_Y = 62, BUILDING_PANEL_H = 40;
    public static final int TRAY_PANEL_Y = 106, TRAY_PANEL_H = 100;
    public static final int TARGET_PANEL_Y = 210, TARGET_PANEL_H = 38;
    public static final int POUCH_X = RIGHT_X + 8, POUCH_Y = 18;      // 4x2, 8 slots
    public static final int BUILDING_X = RIGHT_X + 8, BUILDING_Y = 80;
    public static final int TRAY_X = RIGHT_X + 8, TRAY_Y = 124;
    public static final int TRAY_ENTRY_W = 72, TRAY_ENTRY_H = 22, TRAY_STEP = 24;
    public static final int TRAY_PER_PAGE = 3;
    public static final int TRAY_HINT_Y = TRAY_Y + TRAY_PER_PAGE * TRAY_STEP; // 196
    public static final int TARGET_Y = 216;                           // rows of 3 + 2
    public static final int TARGET_BTN_W = 24, TARGET_BTN_H = 14, TARGET_STEP_Y = 16;

    // vanilla-ish palette
    public static final int PANEL = 0xFFC6C6C6;
    public static final int PANEL_LIGHT = 0xFFFFFFFF;
    public static final int PANEL_DARK = 0xFF555555;
    public static final int SLOT_BG = 0xFF8B8B8B;
    public static final int SLOT_DARK = 0xFF373737;
    public static final int LOCKED_BG = 0xFF3A3A3A;
    public static final int TRAY_BASE = 0xFF2E2E2E;
    public static final int TEXT = 0xFF3F3F3F;
    public static final int TEXT_LIGHT = 0xFFFFFFFF;
    /** Muted-but-readable text on PANEL (contrast >= 4.5, batch 4). */
    public static final int TEXT_DIM = 0xFF4A4A4A;
    public static final int TEXT_ALERT = 0xFF8E2418;
    public static final int TEXT_OK = 0xFF1B5E20;
    /** Target toggle buttons: dark enough for white labels. */
    public static final int TARGET_ON = 0xFF3E7A34;
    public static final int TARGET_OFF = 0xFF6E6E6E;

    /**
     * Whole-screen fit scale for small windows / high GUI scale:
     * 1.0 when the layout fits, otherwise shrink so it never clips
     * off-screen (the upgrade screen already did this; the main
     * 290x248 screen did not and lost its right/bottom edges).
     */
    public static float fitScale(int screenW, int screenH, int needW, int needH) {
        return Math.min(1.0f, Math.min((float) screenW / needW, (float) screenH / needH));
    }

    /** Tray row under a y offset from TRAY_Y, or -1. The whole row
     *  pitch is clickable (entry + gap), not just the drawn base:
     *  right-click split used to miss in the 2px gaps. */
    public static int trayRowAt(int dy) {
        if (dy < 0) return -1;
        int row = dy / TRAY_STEP;
        return row < TRAY_PER_PAGE ? row : -1;
    }

    /** Square tray-shape cell size: shapes keep true proportions. */
    public static int trayCellSize(int maxCx, int maxCy) {
        return Math.max(1, Math.min(11, Math.min(
                (TRAY_ENTRY_W - 4) / (maxCx + 1),
                (TRAY_ENTRY_H - 2) / (maxCy + 1))));
    }

    /** Icon anchor (cell units) at the centroid of occupied cells,
     *  so L/T shapes do not centre the icon on an empty bbox corner. */
    public static double[] iconAnchor(java.util.List<int[]> cells) {
        double sx = 0, sy = 0;
        for (int[] c : cells) { sx += c[0] + 0.5; sy += c[1] + 0.5; }
        int n = Math.max(1, cells.size());
        return new double[]{sx / n, sy / n};
    }

    /** HUD durability %: a tool with durability left never reads 0%. */
    public static int durabilityPercent(int durability, int maxDurability) {
        if (maxDurability <= 0 || durability <= 0) return 0;
        return Math.max(1, Math.min(100,
                Math.round(100f * durability / maxDurability)));
    }

    // ---- upgrade three-choice screen (video frame, dark cards) ----
    // Header: green Lv line, big white title, gold pick line.
    // Three vertical dark cards tinted by rarity, glowing border,
    // corner ornaments, rarity text between rules, big icon with
    // halo, name, one-line summary, select button at the card foot.
    public static final int UP_W = 396, UP_H = 252;
    public static final int UP_CARD_W = 124, UP_CARD_H = 148;
    public static final int UP_CARD_GAP = 10, UP_CARD_Y = 58;
    public static final int UP_ICON_CY = 58;      // icon centre in card
    public static final int UP_NAME_Y = 92, UP_SHORT_Y = 106;
    public static final int UP_BTN_Y = 120, UP_BTN_H = 20, UP_BTN_INSET = 10;
    public static final int UP_REROLL_W = 168, UP_REROLL_Y = 214, UP_REROLL_H = 22;
    public static final int UP_HINT_Y = 240;

    /** Card x for choice i of count, row centred in UP_W. */
    public static int upgradeCardX(int i, int count) {
        int rowW = count * UP_CARD_W + Math.max(0, count - 1) * UP_CARD_GAP;
        return (UP_W - rowW) / 2 + i * (UP_CARD_W + UP_CARD_GAP);
    }

    /** Dark card gradient top, tinted by rarity (epic = deep purple). */
    public static int upgradeCardBgTop(com.dafeiyu.puzzlebackpack.core.Core.Rarity r) {
        return switch (r) {
            case COMMON -> 0xFF2A2A2E;
            case UNCOMMON -> 0xFF14301C;
            case RARE -> 0xFF12283F;
            case EPIC -> 0xFF2E1A47;
            case MYTHIC -> 0xFF45143A;
        };
    }

    /** Dark card gradient bottom. */
    public static int upgradeCardBgBottom(com.dafeiyu.puzzlebackpack.core.Core.Rarity r) {
        return switch (r) {
            case COMMON -> 0xFF17171A;
            case UNCOMMON -> 0xFF0A1A0F;
            case RARE -> 0xFF0A1626;
            case EPIC -> 0xFF170B2B;
            case MYTHIC -> 0xFF24081E;
        };
    }

    /** Glowing card border colour. */
    public static int upgradeCardBorder(com.dafeiyu.puzzlebackpack.core.Core.Rarity r) {
        return switch (r) {
            case COMMON -> 0xFF9A9A9A;
            case UNCOMMON -> 0xFF4CAF50;
            case RARE -> 0xFF3D7BD6;
            case EPIC -> 0xFFB07FE0;
            case MYTHIC -> 0xFFF08AD0;
        };
    }

    /** Icon halo / sparkle colour. */
    public static int upgradeCardGlow(com.dafeiyu.puzzlebackpack.core.Core.Rarity r) {
        return switch (r) {
            case COMMON -> 0xFFBFBFBF;
            case UNCOMMON -> 0xFF7BE382;
            case RARE -> 0xFF6FB1FF;
            case EPIC -> 0xFFC99AFF;
            case MYTHIC -> 0xFFFFA6E2;
        };
    }

    /** Rarity label colour, readable on the dark card. */
    public static int upgradeRarityText(com.dafeiyu.puzzlebackpack.core.Core.Rarity r) {
        return switch (r) {
            case COMMON -> 0xFFD0D0D0;
            case UNCOMMON -> 0xFF8FE388;
            case RARE -> 0xFF8FC1FF;
            case EPIC -> 0xFFD3A6FF;
            case MYTHIC -> 0xFFFFA6E2;
        };
    }

    /** Translucent shape colours (video): sword blue, axe orange, pickaxe green, shovel yellow. */
    public static int pieceColor(com.dafeiyu.puzzlebackpack.core.Core.PieceKind kind) {
        return switch (kind) {
            case SWORD -> 0xB03D7BD6;
            case AXE -> 0xB0E08A2E;
            case PICKAXE -> 0xB04CAF50;
            case SHOVEL -> 0xB0E3C93C;
            // Food was pickaxe-green and gear was slot-bg grey
            // (invisible shape); muted red / dark slate read apart.
            case FOOD -> 0xB09E3B38;
            case GEAR -> 0xB0444A52;
            case HOURGLASS -> 0xB09A6A33; // sand brown: was shovel-yellow
            case MATERIAL -> 0xB06C5B7B;
            case MIRROR -> 0xB09B59D0;
            case PUZZLE -> 0xFF35B6D9; // cyan like the video frame
        };
    }
}
