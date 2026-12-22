package com.dafeiyu.puzzlebackpack.client;

import com.dafeiyu.puzzlebackpack.core.Core;
import com.dafeiyu.puzzlebackpack.core.Core.PieceKind;
import com.dafeiyu.puzzlebackpack.core.Core.PuzzleShape;
import com.dafeiyu.puzzlebackpack.core.Core.Rarity;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Layout invariants locked by the batch 3/4 UI audits. */
class UiLayoutTest {

    private static boolean overlaps(int[] a, int[] b) {
        return a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3];
    }
    private static int[] rect(int x, int y, int w, int h) {
        return new int[]{x, y, x + w, y + h};
    }

    @Test void panelsAreSeparateAndSized() {
        assertEquals(290, UiLayout.PANEL_W);
        assertEquals(248, UiLayout.PANEL_H);
        assertEquals(6, UiLayout.RIGHT_X - UiLayout.LEFT_W);
        assertFalse(overlaps(rect(0, 0, UiLayout.LEFT_W, UiLayout.PANEL_H),
                rect(UiLayout.RIGHT_X, 0, UiLayout.RIGHT_W, UiLayout.PANEL_H)));
    }

    @Test void gridFitsLeftPanelWithTitleAbove() {
        int gw = UiLayout.GRID_COLS * UiLayout.CELL;
        int gh = UiLayout.GRID_ROWS * UiLayout.CELL;
        assertEquals(162, gw); assertEquals(108, gh);
        assertTrue(UiLayout.GRID_X + gw < UiLayout.LEFT_W);
        assertTrue(UiLayout.GRID_Y + gh < UiLayout.HINT_Y);
        assertTrue(UiLayout.TITLE_Y < UiLayout.GRID_Y);
        assertTrue(UiLayout.PENDING_Y + 9 <= UiLayout.PANEL_H);
        // symmetric side margins
        assertEquals(UiLayout.GRID_X, UiLayout.LEFT_W - (UiLayout.GRID_X + gw));
    }

    @Test void rightSideIsFourSeparatePanels() {
        int[][] panels = {
            {UiLayout.POUCH_PANEL_Y, UiLayout.POUCH_PANEL_H},
            {UiLayout.BUILDING_PANEL_Y, UiLayout.BUILDING_PANEL_H},
            {UiLayout.TRAY_PANEL_Y, UiLayout.TRAY_PANEL_H},
            {UiLayout.TARGET_PANEL_Y, UiLayout.TARGET_PANEL_H}};
        for (int i = 1; i < panels.length; i++)
            assertTrue(panels[i][0] > panels[i-1][0] + panels[i-1][1],
                    "gap between right panels " + i);
        assertEquals(UiLayout.PANEL_H,
                panels[3][0] + panels[3][1]);
        // tray entries + hint fit inside the tray panel
        assertTrue(UiLayout.TRAY_Y + 3 * UiLayout.TRAY_STEP <=
                UiLayout.TRAY_PANEL_Y + UiLayout.TRAY_PANEL_H);
        assertTrue(UiLayout.TRAY_HINT_Y + 9 <=
                UiLayout.TRAY_PANEL_Y + UiLayout.TRAY_PANEL_H);
    }

    @Test void rightPanelSectionsStackWithoutOverlap() {
        int[] pouch = rect(UiLayout.POUCH_X - 1, UiLayout.POUCH_Y - 1, 72, 36);
        int[] building = rect(UiLayout.BUILDING_X - 1, UiLayout.BUILDING_Y - 1, 18, 18);
        int[] tray = rect(UiLayout.TRAY_X, UiLayout.TRAY_Y,
                UiLayout.TRAY_ENTRY_W, UiLayout.TRAY_PER_PAGE * UiLayout.TRAY_STEP - 2);
        int[] targets = rect(UiLayout.RIGHT_X + 6, UiLayout.TARGET_Y, 78, 30);
        assertFalse(overlaps(pouch, building));
        assertFalse(overlaps(building, tray));
        assertFalse(overlaps(tray, targets));
        assertTrue(targets[3] <= UiLayout.PANEL_H);
        assertTrue(tray[2] <= UiLayout.PANEL_W);
        assertTrue(UiLayout.TRAY_ENTRY_H < UiLayout.TRAY_STEP);
    }

    @Test void menuSlotCoordsMatchLayout() {
        // BackpackMenu hardcodes these; keep both sides in sync.
        assertEquals(8, UiLayout.ARMOR_X); assertEquals(10, UiLayout.ARMOR_Y);
        assertEquals(96, UiLayout.CRAFT_X); assertEquals(16, UiLayout.CRAFT_Y);
        assertEquals(152, UiLayout.RESULT_X); assertEquals(25, UiLayout.RESULT_Y);
        assertEquals(96, UiLayout.OFFHAND_X); assertEquals(58, UiLayout.OFFHAND_Y);
    }

    @Test void pieceColorsMatchVideo() {
        // sword blue, axe orange, pickaxe green, shovel yellow
        assertEquals(0xB03D7BD6, UiLayout.pieceColor(PieceKind.SWORD));
        assertEquals(0xB0E08A2E, UiLayout.pieceColor(PieceKind.AXE));
        assertEquals(0xB04CAF50, UiLayout.pieceColor(PieceKind.PICKAXE));
        assertEquals(0xB0E3C93C, UiLayout.pieceColor(PieceKind.SHOVEL));
        assertEquals(0xFF35B6D9, UiLayout.pieceColor(PieceKind.PUZZLE));
        for (PieceKind k : PieceKind.values()) {
            int alpha = UiLayout.pieceColor(k) >>> 24;
            assertEquals(k == PieceKind.PUZZLE ? 0xFF : 0xB0, alpha, k.name());
        }
    }

    @Test void targetButtonsFitRightPanel() {
        for (int i = 0; i < 5; i++) {
            int row = i < 3 ? 0 : 1, col = i < 3 ? i : i - 3;
            int bx = UiLayout.RIGHT_X + 6 + col * (UiLayout.TARGET_BTN_W + 2);
            int by = UiLayout.TARGET_Y + row * UiLayout.TARGET_STEP_Y;
            assertTrue(bx + UiLayout.TARGET_BTN_W <= UiLayout.PANEL_W, "btn " + i);
            assertTrue(by + UiLayout.TARGET_BTN_H <= UiLayout.PANEL_H, "btn " + i);
        }
    }

    /**
     * Lang format safety (batch 7): vanilla TranslatableContents throws
     * an uncaught IllegalArgumentException on a bare '%' (only %s and %%
     * are legal), so every literal percent in both lang files must be
     * escaped. Also locks en/zh key parity and placeholder counts.
     */
    @Test void langFilesAreFormatSafe() throws Exception {
        var en = readLang("en_us");
        var zh = readLang("zh_cn");
        assertEquals(en.keySet(), zh.keySet());
        for (var e : en.entrySet()) {
            for (String v : new String[]{e.getValue(), zh.get(e.getKey())}) {
                String stripped = v.replace("%%", "").replace("%s", "");
                assertFalse(stripped.contains("%"),
                        () -> "bare % in " + e.getKey() + ": " + v);
                assertFalse(v.isBlank(), e.getKey());
            }
            assertEquals(count(e.getValue(), "%s"), count(zh.get(e.getKey()), "%s"),
                    e.getKey());
        }
    }

    /** Batch 4: small windows shrink the layout instead of clipping. */
    @Test void fitScaleShrinksOnlyWhenNeeded() {
        assertEquals(1.0f, UiLayout.fitScale(854, 480, 298, 256));
        assertEquals(1.0f, UiLayout.fitScale(298, 256, 298, 256));
        assertTrue(UiLayout.fitScale(341, 192, 298, 256) < 0.76f);
        assertTrue(UiLayout.fitScale(320, 240, 380, 216) < 0.85f);
        for (int[] w : new int[][]{{320,240},{341,192},{240,135},{480,270}}) {
            float f = UiLayout.fitScale(w[0], w[1], 298, 256);
            assertTrue(290 * f <= w[0] && 248 * f <= w[1]);
        }
    }

    /** Batch 4: tray shapes draw with square cells, centred, in-entry. */
    @Test void trayShapesUseSquareCells() {
        for (PuzzleShape shape : PuzzleShape.values())
            for (int rot = 0; rot < 4; rot++) {
                var piece = new Core.Piece(1, PieceKind.PUZZLE);
                piece.setPuzzleShape(shape);
                var cells = piece.cellsAt(rot);
                int maxCx = 0, maxCy = 0;
                for (int[] c : cells) {
                    maxCx = Math.max(maxCx, c[0]);
                    maxCy = Math.max(maxCy, c[1]);
                }
                int cell = UiLayout.trayCellSize(maxCx, maxCy);
                assertTrue((maxCx + 1) * cell <= UiLayout.TRAY_ENTRY_W - 2, shape + "/" + rot);
                assertTrue((maxCy + 1) * cell <= UiLayout.TRAY_ENTRY_H - 1, shape + "/" + rot);
                assertTrue(cell >= 6, shape + "/" + rot);
            }
    }

    /** Batch 4: icon anchor is the occupied-cell centroid. */
    @Test void iconAnchorIsCentroid() {
        double[] single = UiLayout.iconAnchor(java.util.List.of(new int[]{0, 0}));
        assertEquals(0.5, single[0], 1e-9); assertEquals(0.5, single[1], 1e-9);
        double[] l3 = UiLayout.iconAnchor(Core.shapeCells(PuzzleShape.L3));
        // L3 cells (0,0)(0,1)(1,1): centroid leans to the occupied corner
        assertTrue(l3[0] < 1.0 && l3[1] > 0.5);
    }

    /** Batch 4: HUD durability never reads 0% while usable. */
    @Test void durabilityPercentNeverZeroWhileUsable() {
        assertEquals(0, UiLayout.durabilityPercent(0, 2031));
        assertEquals(1, UiLayout.durabilityPercent(1, 2031));
        assertEquals(50, UiLayout.durabilityPercent(125, 250));
        assertEquals(100, UiLayout.durabilityPercent(250, 250));
        assertEquals(0, UiLayout.durabilityPercent(10, 0));
    }




    /** Split click area: gaps between tray entries still hit a row. */
    @Test void trayRowAtCoversGaps() {
        assertEquals(0, UiLayout.trayRowAt(0));
        assertEquals(0, UiLayout.trayRowAt(UiLayout.TRAY_ENTRY_H)); // gap
        assertEquals(1, UiLayout.trayRowAt(UiLayout.TRAY_STEP));
        assertEquals(2, UiLayout.trayRowAt(2 * UiLayout.TRAY_STEP + 5));
        assertEquals(-1, UiLayout.trayRowAt(3 * UiLayout.TRAY_STEP));
        assertEquals(-1, UiLayout.trayRowAt(-1));
    }

    /** 0.11.0: pouch is 8 slots in a 4x2 that fits the right panel. */
    @Test void pouchIsEightSlotsFourByTwo() {
        assertEquals(8, Core.POUCH_SLOTS);
        assertTrue(UiLayout.POUCH_X + 4 * 18 <= UiLayout.PANEL_W);
        assertTrue(UiLayout.POUCH_Y + 2 * 18 <= UiLayout.POUCH_PANEL_H);
        assertEquals(0, Core.BackpackData.pouchDropCount(0, false));
        assertEquals(1, Core.BackpackData.pouchDropCount(64, false));
        assertEquals(64, Core.BackpackData.pouchDropCount(64, true));
        assertEquals(1, Core.BackpackData.pouchDropCount(1, true));
    }

    /** 0.11.0: dark upgrade cards fit, rarity palette readable. */
    @Test void upgradeCardsFitAndPaletteReadable() {
        int rowW = 3 * UiLayout.UP_CARD_W + 2 * UiLayout.UP_CARD_GAP;
        assertTrue(rowW <= UiLayout.UP_W);
        assertEquals((UiLayout.UP_W - rowW) / 2, UiLayout.upgradeCardX(0, 3));
        assertEquals(UiLayout.UP_W - (UiLayout.upgradeCardX(2, 3) + UiLayout.UP_CARD_W),
                UiLayout.upgradeCardX(0, 3));
        assertTrue(UiLayout.UP_CARD_Y + UiLayout.UP_CARD_H < UiLayout.UP_REROLL_Y);
        assertTrue(UiLayout.UP_REROLL_Y + UiLayout.UP_REROLL_H < UiLayout.UP_HINT_Y);
        assertTrue(UiLayout.UP_HINT_Y + 9 <= UiLayout.UP_H);
        assertTrue(UiLayout.UP_BTN_Y + UiLayout.UP_BTN_H < UiLayout.UP_CARD_H);
        assertTrue(UiLayout.UP_SHORT_Y + 9 < UiLayout.UP_BTN_Y);
        for (Rarity r : Rarity.values()) {
            // dark card, white name + rarity label readable on it
            assertTrue(luminance(UiLayout.upgradeCardBgBottom(r)) < 0.05, r.name());
            assertTrue(contrast(0xFFFFFFFF, UiLayout.upgradeCardBgBottom(r)) >= 7.0, r.name());
            assertTrue(contrast(UiLayout.upgradeRarityText(r),
                    UiLayout.upgradeCardBgTop(r)) >= 4.5, r.name());
            assertNotEquals(UiLayout.upgradeCardBgTop(r), UiLayout.upgradeCardBorder(r));
        }
        // epic is the deep-purple frame card
        assertEquals(0xFF2E1A47, UiLayout.upgradeCardBgTop(Rarity.EPIC));
    }

    private static double luminance(int argb) {
        double[] lin = new double[3];
        for (int i = 0; i < 3; i++) {
            double c = ((argb >> (16 - 8 * i)) & 0xFF) / 255.0;
            lin[i] = c <= 0.03928 ? c / 12.4 : Math.pow((c + 0.055) / 1.055, 2.4);
        }
        return 0.2126 * lin[0] + 0.7152 * lin[1] + 0.0722 * lin[2];
    }
    private static double contrast(int fg, int bg) {
        double a = luminance(fg), b = luminance(bg);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    /** Batch 4: text colours readable on their backgrounds. */
    @Test void textContrastIsReadable() {
        int card = 0xFFE6E1D3;
        for (Rarity r : Rarity.values())
            // MYTHIC pink is only drawn on the dark upgrade card.
            if (r != Rarity.MYTHIC) assertTrue(contrast(r.textColor, card) >= 4.5, r.name());
        assertTrue(contrast(UiLayout.TEXT_LIGHT, UiLayout.TARGET_ON) >= 4.5);
        assertTrue(contrast(UiLayout.TEXT_LIGHT, UiLayout.TARGET_OFF) >= 4.5);
        assertTrue(contrast(UiLayout.TEXT_DIM, UiLayout.PANEL) >= 4.5);
        assertTrue(contrast(UiLayout.TEXT_ALERT, UiLayout.PANEL) >= 4.5);
        assertTrue(contrast(UiLayout.TEXT_OK, UiLayout.PANEL) >= 4.5);
        assertTrue(contrast(0xFFA8A8A8, UiLayout.LOCKED_BG) >= 4.5);
        // gear/food shape colours must read against the slot background
        assertTrue(contrast(UiLayout.pieceColor(PieceKind.GEAR), UiLayout.SLOT_BG) >= 2.0);
        assertTrue(contrast(UiLayout.pieceColor(PieceKind.FOOD), UiLayout.SLOT_BG) >= 1.8);
    }

    /** Batch 4: custom item textures exist (16x16) and models use them. */
    @Test void customItemTexturesExist() throws Exception {
        for (String name : new String[]{"gear", "hourglass", "mirror_shard", "puzzle_piece"}) {
            var model = java.nio.file.Files.readString(java.nio.file.Path.of(
                    "src/main/resources/assets/puzzlebackpack/models/item/" + name + ".json"));
            assertTrue(model.contains("puzzlebackpack:item/" + name), name);
            byte[] png = java.nio.file.Files.readAllBytes(java.nio.file.Path.of(
                    "src/main/resources/assets/puzzlebackpack/textures/item/" + name + ".png"));
            assertEquals((byte) 0x89, png[0], name);
            int w = java.nio.ByteBuffer.wrap(png, 16, 4).getInt();
            int h = java.nio.ByteBuffer.wrap(png, 20, 4).getInt();
            assertEquals(16, w, name); assertEquals(16, h, name);
        }
    }

    private static int count(String s, String sub) {
        int n = 0, i = 0;
        while ((i = s.indexOf(sub, i)) >= 0) { n++; i += sub.length(); }
        return n;
    }

    private static java.util.Map<String, String> readLang(String name) throws Exception {
        var path = java.nio.file.Path.of("src/main/resources/assets/puzzlebackpack/lang/"
                + name + ".json");
        var map = new java.util.LinkedHashMap<String, String>();
        var m = java.util.regex.Pattern.compile("\"([^\"]+)\": \"((?:[^\"\\\\]|\\\\.)*)\"")
                .matcher(java.nio.file.Files.readString(path));
        while (m.find()) map.put(m.group(1), m.group(2));
        assertFalse(map.isEmpty(), name);
        return map;
    }
}
