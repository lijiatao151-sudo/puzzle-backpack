package com.dafeiyu.puzzlebackpack.client;

/**
 * Main-screen layout (video frames): vanilla light-gray, two separate
 * floating panels. Left panel: armour column, black player-model box,
 * 2x2 crafting + arrow + output, offhand slot below crafting, one title
 * row (name + unlocked/54 + XP bar + Lv.) directly above the 9x6 grid,
 * hint line at the bottom. Right panel: pouch 3x2, building slot [B],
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
    public static final int POUCH_X = RIGHT_X + 8, POUCH_Y = 18;      // 3x2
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
