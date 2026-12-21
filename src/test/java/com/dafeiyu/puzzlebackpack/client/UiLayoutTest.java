package com.dafeiyu.puzzlebackpack.client;

import com.dafeiyu.puzzlebackpack.core.Core.PieceKind;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Layout invariants locked by the round-2001-3000 audit (batch 3). */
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
        int[] pouch = rect(UiLayout.POUCH_X - 1, UiLayout.POUCH_Y - 1, 54, 36);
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
