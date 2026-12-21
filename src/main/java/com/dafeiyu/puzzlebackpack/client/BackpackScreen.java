package com.dafeiyu.puzzlebackpack.client;

import com.dafeiyu.puzzlebackpack.core.Core;
import com.dafeiyu.puzzlebackpack.core.Core.*;
import com.dafeiyu.puzzlebackpack.menu.BackpackMenu;
import com.dafeiyu.puzzlebackpack.network.ModNetwork;
import com.dafeiyu.puzzlebackpack.network.ModNetwork.Action;
import com.dafeiyu.puzzlebackpack.network.ModNetwork.ActionPacket;
import com.dafeiyu.puzzlebackpack.util.PieceItems;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Puzzle backpack main screen (video layout): two separate light-gray
 * panels. Left: armour column, player model on black, 2x2 crafting,
 * offhand slot, title row above the always-9x6 grid (locked cells dark
 * with "+"). Right: pouch, building slot, puzzle tray (3 per page,
 * scroll), auto-attack targets 3+2.
 * Interactions: hold-drag pieces (click-to-pick/click-to-place also
 * works), drag tray puzzle pieces
 * onto locked cells to unlock them, R rotate, right-click tool cycles
 * auto/manual/disabled, right-click tray puzzle splits it, Alt/Shift
 * click moves a piece to the tray / back to the pouch, F swaps offhand.
 */
public class BackpackScreen extends AbstractContainerScreen<BackpackMenu> {
    private int heldPieceId = -1;
    private int heldRotation = 0;
    private int trayPage = 0;
    // Hold-drag state: press picks the piece up, moving past a small
    // threshold starts a real drag, releasing drops it (video style).
    // A plain click without dragging keeps click-to-pick/click-to-place.
    private double dragStartX, dragStartY;
    private boolean dragging = false;
    /** Grab offset inside the held piece so it does not jump on pickup. */
    private int heldOffsetX = 0, heldOffsetY = 0;
    /** init() also fires on window resize; sync only on first open. */
    private boolean syncRequested = false;

    private void rotateHeld() {
        Piece p = data().byId(heldPieceId);
        if (p == null || p.cellCount() <= 1) return; // 1-cell: nothing to rotate
        // 2-cell pieces only have two orientations: toggle directly.
        heldRotation = p.cellCount() == 2 ? (heldRotation + 1) & 1
                : (heldRotation + 1) & 3;
    }

    public BackpackScreen(BackpackMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageWidth = UiLayout.PANEL_W;
        imageHeight = UiLayout.PANEL_H;
    }

    private BackpackData data() { return ClientData.get(); }

    @Override
    protected void init() {
        super.init();
        if (!syncRequested) {
            syncRequested = true;
            ModNetwork.sendAction(new ActionPacket(Action.REQUEST_SYNC));
        }
    }

    // ---------- rendering ----------
    @Override
    protected void renderBg(GuiGraphics g, float partial, int mouseX, int mouseY) {
        int x = leftPos, y = topPos;
        BackpackData d = data();
        drawPanel(g, x, y, UiLayout.LEFT_W, UiLayout.PANEL_H);
        drawPanel(g, x + UiLayout.RIGHT_X, y, UiLayout.RIGHT_W, UiLayout.PANEL_H);

        // armour column
        for (int i = 0; i < 4; i++)
            drawSlot(g, x + UiLayout.ARMOR_X - 1, y + UiLayout.ARMOR_Y - 1 + i * 18);
        // player model on black
        int mx = x + UiLayout.MODEL_X, my = y + UiLayout.MODEL_Y;
        g.fill(mx, my, mx + UiLayout.MODEL_W, my + UiLayout.MODEL_H, 0xFF000000);
        if (minecraft != null && minecraft.player != null) {
            InventoryScreen.renderEntityInInventoryFollowsMouse(g,
                    mx + UiLayout.MODEL_W / 2, my + UiLayout.MODEL_H - 4, 30,
                    (float) (mx + UiLayout.MODEL_W / 2 - mouseX),
                    (float) (my + UiLayout.MODEL_H / 2 - mouseY), minecraft.player);
        }
        // crafting 2x2 + arrow + output
        for (int r = 0; r < 2; r++)
            for (int c = 0; c < 2; c++)
                drawSlot(g, x + UiLayout.CRAFT_X - 1 + c * 18, y + UiLayout.CRAFT_Y - 1 + r * 18);
        g.drawString(font, "→", x + UiLayout.CRAFT_X + 40, y + UiLayout.RESULT_Y + 4, UiLayout.TEXT, false);
        drawSlot(g, x + UiLayout.RESULT_X - 1, y + UiLayout.RESULT_Y - 1);
        drawFit(g, Component.translatable("screen.puzzlebackpack.craft_hint"),
                x + UiLayout.CRAFT_X, y + 5, UiLayout.LEFT_W - UiLayout.CRAFT_X - 4, UiLayout.TEXT);
        // offhand slot + label
        drawSlot(g, x + UiLayout.OFFHAND_X - 1, y + UiLayout.OFFHAND_Y - 1);
        drawFit(g, Component.translatable("screen.puzzlebackpack.offhand"),
                x + UiLayout.OFFHAND_X + 20, y + UiLayout.OFFHAND_Y,
                UiLayout.LEFT_W - UiLayout.OFFHAND_X - 24, UiLayout.TEXT);
        drawFit(g, Component.translatable("screen.puzzlebackpack.offhand_f",
                        minecraft.options.keySwapOffhand.getTranslatedKeyMessage().getString()),
                x + UiLayout.OFFHAND_X + 20, y + UiLayout.OFFHAND_Y + 10,
                UiLayout.LEFT_W - UiLayout.OFFHAND_X - 24, UiLayout.TEXT);

        // title row directly above the grid: name, unlocked/54, XP bar, Lv.
        int ty = y + UiLayout.TITLE_Y;
        Component gridTitle = Component.translatable("screen.puzzlebackpack.grid_title",
                d.unlockedCount(), Core.GRID_CELLS);
        drawFit(g, gridTitle, x + 8, ty, 104, UiLayout.TEXT);
        int barX = x + 116, barW = 32;
        g.fill(barX, ty + 2, barX + barW, ty + 7, 0xFF373737);
        int need = Math.max(1, d.xpForNextLevel());
        float xpFrac = Math.max(0f, Math.min(1f, (float) d.xp / need));
        g.fill(barX, ty + 2, barX + (int) (barW * xpFrac), ty + 7, 0xFF35B6D9); // cyan, video
        // Fit inside the left panel even at high level / wide thresholds.
        drawFit(g, Component.literal("Lv." + d.level + " " + d.xp + "/" + need),
                barX + barW + 4, ty,
                UiLayout.LEFT_W - (barX - x) - barW - 8, UiLayout.TEXT);

        drawGrid(g, x, y, d);
        drawRightPanel(g, x, y, d);

        Component hint = Component.translatable("screen.puzzlebackpack.hint",
                ClientSetup.KEY_ROTATE.getTranslatedKeyMessage().getString());
        drawFitCentered(g, hint, x + UiLayout.LEFT_W / 2, y + UiLayout.HINT_Y,
                UiLayout.LEFT_W - 8, UiLayout.TEXT);
        if (d.pendingUpgrades > 0) {
            Component pending = Component.translatable("screen.puzzlebackpack.pending", d.pendingUpgrades,
                        ClientSetup.KEY_UPGRADE.getTranslatedKeyMessage().getString());
            drawFitCentered(g, pending, x + UiLayout.LEFT_W / 2,
                    y + UiLayout.PENDING_Y, UiLayout.LEFT_W - 8, 0xFFB03A2E);
        }
    }

    /** Client-side rejection notice on the action bar (no packet sent). */
    private void notice(String key) {
        if (minecraft != null && minecraft.player != null)
            minecraft.player.displayClientMessage(Component.translatable(key), true);
    }

    /** Draw text scaled down when it would overflow its box (long locales). */
    private void drawFit(GuiGraphics g, Component text, int x, int y, int maxW, int color) {
        int w = font.width(text);
        if (w <= maxW) { g.drawString(font, text, x, y, color, false); return; }
        float scale = (float) maxW / w;
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1.0f);
        g.drawString(font, text, 0, 0, color, false);
        g.pose().popPose();
    }

    private void drawFitCentered(GuiGraphics g, Component text, int cx, int y, int maxW, int color) {
        int w = Math.min(font.width(text), maxW);
        drawFit(g, text, cx - w / 2, y, maxW, color);
    }

    private void drawPanel(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, UiLayout.PANEL);
        g.fill(x, y, x + w, y + 1, UiLayout.PANEL_LIGHT);
        g.fill(x, y, x + 1, y + h, UiLayout.PANEL_LIGHT);
        g.fill(x, y + h - 1, x + w, y + h, UiLayout.PANEL_DARK);
        g.fill(x + w - 1, y, x + w, y + h, UiLayout.PANEL_DARK);
    }

    private void drawSlot(GuiGraphics g, int x, int y) {
        g.fill(x, y, x + 18, y + 18, UiLayout.SLOT_DARK);
        g.fill(x + 1, y + 1, x + 18, y + 18, UiLayout.PANEL_LIGHT);
        g.fill(x + 1, y + 1, x + 17, y + 17, UiLayout.SLOT_BG);
    }

    private void drawGrid(GuiGraphics g, int x, int y, BackpackData d) {
        int gx = x + UiLayout.GRID_X, gy = y + UiLayout.GRID_Y;
        for (int r = 0; r < UiLayout.GRID_ROWS; r++) {
            for (int c = 0; c < UiLayout.GRID_COLS; c++) {
                int cx = gx + c * UiLayout.CELL, cy = gy + r * UiLayout.CELL;
                if (d.isUnlocked(c, r)) {
                    g.fill(cx, cy, cx + UiLayout.CELL, cy + UiLayout.CELL, UiLayout.SLOT_BG);
                } else {
                    g.fill(cx, cy, cx + UiLayout.CELL, cy + UiLayout.CELL, UiLayout.LOCKED_BG);
                    g.drawString(font, "+", cx + (UiLayout.CELL - font.width("+")) / 2,
                            cy + 5, 0xFF8A8A8A, false);
                }
                g.fill(cx, cy, cx + UiLayout.CELL, cy + 1, UiLayout.SLOT_DARK);
                g.fill(cx, cy, cx + 1, cy + UiLayout.CELL, UiLayout.SLOT_DARK);
            }
        }
        // outer border (cell loop only draws top/left edges)
        int gw = UiLayout.GRID_COLS * UiLayout.CELL, gh = UiLayout.GRID_ROWS * UiLayout.CELL;
        g.fill(gx, gy + gh, gx + gw, gy + gh + 1, UiLayout.SLOT_DARK);
        g.fill(gx + gw, gy, gx + gw + 1, gy + gh, UiLayout.SLOT_DARK);
        for (Piece p : d.gridPieces()) {
            if (p.id == heldPieceId) continue;
            drawPiece(g, gx, gy, p, p.x, p.y, p.rotation);
        }
    }

    /**
     * Translucent coloured shape over every occupied cell, icon centred
     * across the shape, worn durability blackens the shape from the
     * bottom, small green marker top-left. No cooldown shown in the grid.
     */
    private void drawPiece(GuiGraphics g, int gx, int gy, Piece p, int px, int py, int rot) {
        List<int[]> cells = Core.rotatedCells(p.kind, p.puzzleSize, rot);
        int color = UiLayout.pieceColor(p.kind);
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = 0, maxY = 0;
        for (int[] c : cells) {
            minX = Math.min(minX, c[0]); minY = Math.min(minY, c[1]);
            maxX = Math.max(maxX, c[0]); maxY = Math.max(maxY, c[1]);
            int cx = gx + (px + c[0]) * UiLayout.CELL;
            int cy = gy + (py + c[1]) * UiLayout.CELL;
            g.fill(cx + 1, cy + 1, cx + UiLayout.CELL - 1, cy + UiLayout.CELL - 1, color);
        }
        int bx = gx + (px + minX) * UiLayout.CELL;
        int by = gy + (py + minY) * UiLayout.CELL;
        int bw = (maxX - minX + 1) * UiLayout.CELL;
        int bh = (maxY - minY + 1) * UiLayout.CELL;
        if (p.isTool() && p.maxDurability > 0) {
            float worn = 1.0f - Math.max(0f, Math.min(1f, (float) p.durability / p.maxDurability));
            int blackH = (int) (bh * worn);
            if (blackH > 0) {
                for (int[] c : cells) {
                    int cx = gx + (px + c[0]) * UiLayout.CELL;
                    int cy = gy + (py + c[1]) * UiLayout.CELL;
                    int top = Math.max(cy + 1, by + bh - blackH);
                    if (top < cy + UiLayout.CELL - 1)
                        g.fill(cx + 1, top, cx + UiLayout.CELL - 1, cy + UiLayout.CELL - 1, 0x99000000);
                }
            }
        }
        // icon centred across the whole shape
        g.renderItem(PieceItems.iconStack(p), bx + bw / 2 - 8, by + bh / 2 - 8);
        if (p.broken()) {
            // No durability: the tool picture itself goes black,
            // per occupied cell only (L/T shapes keep their silhouette).
            for (int[] c : cells) {
                int cx = gx + (px + c[0]) * UiLayout.CELL;
                int cy = gy + (py + c[1]) * UiLayout.CELL;
                g.fill(cx + 1, cy + 1, cx + UiLayout.CELL - 1, cy + UiLayout.CELL - 1, 0xAA000000);
            }
        }
        if (p.isTool() && !cells.isEmpty()) {
            // Anchor to the first occupied cell: L/T shapes have an empty
            // bounding-box corner, where the marker would float off-piece.
            int ax = gx + (px + cells.get(0)[0]) * UiLayout.CELL;
            int ay = gy + (py + cells.get(0)[1]) * UiLayout.CELL;
            int marker = p.mode == ToolMode.AUTO ? 0xFF3FA33F
                    : p.mode == ToolMode.MANUAL ? 0xFFE0B33C : 0xFF777777;
            g.fill(ax + 1, ay + 1, ax + 5, ay + 5, marker);
            g.drawString(font, p.mode.letter, ax + 6, ay + 1, 0xFFFFFFFF, true);
        }
        if (p.kind == PieceKind.MATERIAL && p.count > 1) {
            String n = "x" + p.count;
            g.drawString(font, n, bx + bw - font.width(n) - 1, by + bh - 9, 0xFFFFFFFF, true);
        }
    }

    private void drawRightPanel(GuiGraphics g, int x, int y, BackpackData d) {
        int rx = x + UiLayout.RIGHT_X;
        // pouch 3x2
        drawFit(g, Component.translatable("screen.puzzlebackpack.pouch"),
                rx + 8, y + 6, UiLayout.RIGHT_W - 16, UiLayout.TEXT);
        for (int i = 0; i < Core.POUCH_SLOTS; i++) {
            int sx = x + UiLayout.POUCH_X + (i % 3) * 18;
            int sy = y + UiLayout.POUCH_Y + (i / 3) * 18;
            drawSlot(g, sx - 1, sy - 1);
            PouchSlot s = d.pouch[i];
            if (!s.empty()) {
                ItemStack stack = PieceItems.stackOf(s.itemId, s.count, s.tag);
                g.renderItem(stack, sx, sy);
                g.renderItemDecorations(font, stack, sx, sy);
            }
        }
        // building slot [B]
        drawFit(g, Component.translatable("screen.puzzlebackpack.building",
                        ClientSetup.KEY_BUILDING.getTranslatedKeyMessage().getString()),
                rx + 8, y + UiLayout.BUILDING_Y - 12, UiLayout.RIGHT_W - 16, UiLayout.TEXT);
        int bx = x + UiLayout.BUILDING_X, by = y + UiLayout.BUILDING_Y;
        drawSlot(g, bx - 1, by - 1);
        if (d.buildingCount > 0) {
            ItemStack stack = PieceItems.stackOf(d.buildingItemId, d.buildingCount, d.buildingTag);
            g.renderItem(stack, bx, by);
            g.renderItemDecorations(font, stack, bx, by);
        }
        drawFit(g, d.buildingMode
                        ? Component.translatable("screen.puzzlebackpack.building_on")
                        : Component.translatable("screen.puzzlebackpack.building_off_short"),
                bx + 22, by + 4, UiLayout.RIGHT_W - 30,
                d.buildingMode ? 0xFF2E7D32 : UiLayout.TEXT);

        // puzzle tray: title counts puzzle pieces, 3 entries per page
        List<Piece> tray = d.trayPieces();
        int pages = Math.max(1, (tray.size() + UiLayout.TRAY_PER_PAGE - 1) / UiLayout.TRAY_PER_PAGE);
        trayPage = Math.max(0, Math.min(pages - 1, trayPage));
        int trayPuzzle = 0;
        for (Piece tp : tray) if (tp.kind == PieceKind.PUZZLE) trayPuzzle++;
        drawFit(g, Component.translatable("screen.puzzlebackpack.tray",
                        tray.size(), trayPuzzle),
                rx + 8, y + UiLayout.TRAY_Y - 12, UiLayout.RIGHT_W - 32, UiLayout.TEXT);
        String pageText = (trayPage + 1) + "/" + pages;
        drawFit(g, Component.literal(pageText),
                rx + UiLayout.RIGHT_W - 8 - Math.min(28, font.width(pageText)),
                y + UiLayout.TRAY_Y - 12, 28, UiLayout.TEXT);
        for (int i = 0; i < UiLayout.TRAY_PER_PAGE; i++) {
            int idx = trayPage * UiLayout.TRAY_PER_PAGE + i;
            int ex = x + UiLayout.TRAY_X;
            int ey = y + UiLayout.TRAY_Y + i * UiLayout.TRAY_STEP;
            g.fill(ex, ey, ex + UiLayout.TRAY_ENTRY_W, ey + UiLayout.TRAY_ENTRY_H, UiLayout.TRAY_BASE);
            g.fill(ex, ey, ex + UiLayout.TRAY_ENTRY_W, ey + 1, UiLayout.SLOT_DARK);
            g.fill(ex, ey, ex + 1, ey + UiLayout.TRAY_ENTRY_H, UiLayout.SLOT_DARK);
            if (idx >= tray.size()) continue;
            Piece p = tray.get(idx);
            if (p.id == heldPieceId) continue;
            if (p.kind == PieceKind.PUZZLE) {
                for (int[] c : Core.rotatedCells(p.kind, p.puzzleSize, p.rotation)) {
                    g.fill(ex + 6 + c[0] * 12, ey + 3 + c[1] * 11,
                            ex + 6 + c[0] * 12 + 11, ey + 3 + c[1] * 11 + 10,
                            UiLayout.pieceColor(p.kind));
                }
                drawFit(g, Component.translatable("screen.puzzlebackpack.puzzle_cells", p.puzzleSize),
                        ex + 34, ey + 9, UiLayout.TRAY_ENTRY_W - 36, UiLayout.TEXT_LIGHT);
            } else {
                ItemStack icon = PieceItems.iconStack(p);
                g.renderItem(icon, ex + 5, ey + 5);
                if (p.broken()) // durability 0: icon itself goes black
                    g.fill(ex + 5, ey + 5, ex + 21, ey + 21, 0xAA000000);
                String name = icon.getHoverName().getString();
                if (p.kind == PieceKind.MATERIAL && p.count > 1) name += " x" + p.count;
                if (p.isTool()) name += " " + p.mode.letter;
                g.drawString(font, font.plainSubstrByWidth(name, 44), ex + 24, ey + 9, UiLayout.TEXT_LIGHT, false);
            }
        }
        Component trayHint = Component.translatable("screen.puzzlebackpack.tray_hint");
        drawFitCentered(g, trayHint, rx + UiLayout.RIGHT_W / 2,
                y + UiLayout.TRAY_HINT_Y, UiLayout.RIGHT_W - 4, UiLayout.TEXT);

        drawTargets(g, x, y, d);
    }

    private static final int[] TARGET_BITS = {Core.TARGET_HOSTILE, Core.TARGET_NEUTRAL,
            Core.TARGET_ANIMAL, Core.TARGET_PLAYER, Core.TARGET_PET};
    private static final String[] TARGET_KEYS = {"hostile", "neutral", "animal", "player", "pet"};

    /** Five free-toggle buttons in 3+2 rows. */
    private void drawTargets(GuiGraphics g, int x, int y, BackpackData d) {
        for (int i = 0; i < 5; i++) {
            int[] pos = targetButtonPos(i);
            int bx = x + pos[0], by = y + pos[1];
            boolean on = (d.autoTargetMask & TARGET_BITS[i]) != 0;
            g.fill(bx, by, bx + UiLayout.TARGET_BTN_W, by + UiLayout.TARGET_BTN_H,
                    on ? 0xFF5E9C4F : 0xFF9A9A9A);
            g.fill(bx, by, bx + UiLayout.TARGET_BTN_W, by + 1, UiLayout.PANEL_LIGHT);
            g.fill(bx, by + UiLayout.TARGET_BTN_H - 1, bx + UiLayout.TARGET_BTN_W,
                    by + UiLayout.TARGET_BTN_H, UiLayout.PANEL_DARK);
            Component label = Component.translatable("screen.puzzlebackpack.target." + TARGET_KEYS[i]);
            drawFitCentered(g, label, bx + UiLayout.TARGET_BTN_W / 2, by + 3,
                    UiLayout.TARGET_BTN_W - 2, UiLayout.TEXT_LIGHT);
        }
    }

    private int[] targetButtonPos(int i) {
        int row = i < 3 ? 0 : 1;
        int col = i < 3 ? i : i - 3;
        return new int[]{UiLayout.RIGHT_X + 6 + col * (UiLayout.TARGET_BTN_W + 2),
                UiLayout.TARGET_Y + row * UiLayout.TARGET_STEP_Y};
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) { /* drawn in renderBg */ }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        renderBackground(g);
        super.render(g, mouseX, mouseY, partial);
        Piece hovered = pieceAtMouse(mouseX, mouseY);
        if (hovered != null && heldPieceId < 0) {
            g.renderComponentTooltip(font, wrapTooltip(tooltipFor(hovered)), mouseX, mouseY);
        } else if (heldPieceId < 0 && pouchTooltip(g, mouseX, mouseY)) {
            // pouch / building / target hover handled inside
        } else if (heldPieceId < 0) {
            renderTooltip(g, mouseX, mouseY);
        }
        // While holding a piece no tooltip may cover the held shape.
        if (heldPieceId >= 0 && data().byId(heldPieceId) == null) heldPieceId = -1;
        if (heldPieceId >= 0) {
            Piece p = data().byId(heldPieceId);
            if (p != null) {
                // validity preview on the hovered grid cells
                int[] cell = gridCellAt(mouseX, mouseY);
                if (cell != null) {
                    cell = new int[]{cell[0] - heldOffsetX, cell[1] - heldOffsetY};
                    boolean ok = p.kind == PieceKind.PUZZLE
                            ? data().canPlacePuzzle(p, cell[0], cell[1], heldRotation)
                            : data().canPlace(p, cell[0], cell[1], heldRotation);
                    int gx0 = leftPos + UiLayout.GRID_X, gy0 = topPos + UiLayout.GRID_Y;
                    for (int[] c : Core.rotatedCells(p.kind, p.puzzleSize, heldRotation)) {
                        int gc = cell[0] + c[0], gr = cell[1] + c[1];
                        if (gc < 0 || gr < 0 || gc >= UiLayout.GRID_COLS || gr >= UiLayout.GRID_ROWS)
                            continue; // preview never paints outside the grid
                        int cx = gx0 + gc * UiLayout.CELL;
                        int cy = gy0 + gr * UiLayout.CELL;
                        g.fill(cx + 1, cy + 1, cx + UiLayout.CELL - 1, cy + UiLayout.CELL - 1,
                                ok ? 0x6600FF00 : 0x66FF0000);
                    }
                }
                int gx = mouseX - UiLayout.CELL / 2 - heldOffsetX * UiLayout.CELL;
                int gy = mouseY - UiLayout.CELL / 2 - heldOffsetY * UiLayout.CELL;
                drawPiece(g, gx, gy, p, 0, 0, heldRotation);
            }
        }
    }

    /**
     * Vanilla tooltips do not wrap: long lines (gear/food, especially
     * English) would run off-screen. Wrap every line to 220px.
     */
    private List<Component> wrapTooltip(List<Component> lines) {
        List<Component> out = new ArrayList<>();
        for (Component line : lines) {
            if (font.width(line) <= 220) { out.add(line); continue; }
            for (var seq : font.split(line, 220)) {
                StringBuilder sb = new StringBuilder();
                seq.accept((idx, style, cp) -> { sb.appendCodePoint(cp); return true; });
                out.add(Component.literal(sb.toString()));
            }
        }
        return out;
    }

    /** Hover tooltips for the non-slot right-panel areas. */
    private boolean pouchTooltip(GuiGraphics g, int mouseX, int mouseY) {
        BackpackData d = data();
        for (int i = 0; i < Core.POUCH_SLOTS; i++) {
            int sx = leftPos + UiLayout.POUCH_X + (i % 3) * 18;
            int sy = topPos + UiLayout.POUCH_Y + (i / 3) * 18;
            if (mouseX >= sx && mouseX < sx + 18 && mouseY >= sy && mouseY < sy + 18) {
                PouchSlot s = d.pouch[i];
                if (!s.empty())
                    g.renderTooltip(font, PieceItems.stackOf(s.itemId, s.count, s.tag), mouseX, mouseY);
                return true;
            }
        }
        int bx = leftPos + UiLayout.BUILDING_X, by = topPos + UiLayout.BUILDING_Y;
        if (mouseX >= bx && mouseX < bx + 18 && mouseY >= by && mouseY < by + 18) {
            if (d.buildingCount > 0)
                g.renderTooltip(font, PieceItems.stackOf(d.buildingItemId, d.buildingCount, d.buildingTag),
                        mouseX, mouseY);
            return true;
        }
        for (int i = 0; i < 5; i++) {
            int[] pos = targetButtonPos(i);
            int tx = leftPos + pos[0], ty = topPos + pos[1];
            if (mouseX >= tx && mouseX < tx + UiLayout.TARGET_BTN_W
                    && mouseY >= ty && mouseY < ty + UiLayout.TARGET_BTN_H) {
                boolean on = (d.autoTargetMask & TARGET_BITS[i]) != 0;
                g.renderComponentTooltip(font, List.of(
                        Component.translatable("screen.puzzlebackpack.targets"),
                        Component.translatable("screen.puzzlebackpack.target." + TARGET_KEYS[i]),
                        Component.translatable(on
                                ? "screen.puzzlebackpack.target_on"
                                : "screen.puzzlebackpack.target_off")), mouseX, mouseY);
                return true;
            }
        }
        return false;
    }

    private List<Component> tooltipFor(Piece p) {
        List<Component> lines = new ArrayList<>();
        lines.add(PieceItems.iconStack(p).getHoverName());
        switch (p.kind) {
            case MATERIAL -> {
                lines.add(Component.translatable("tooltip.puzzlebackpack.material."
                        + p.material.name().toLowerCase(), p.count));
            }
            case SWORD, AXE, PICKAXE, SHOVEL -> {
                lines.add(Component.translatable("tooltip.puzzlebackpack.tool."
                        + p.kind.name().toLowerCase()));
                lines.add(Component.translatable("tooltip.puzzlebackpack.mode."
                        + p.mode.name().toLowerCase()));
                lines.add(Component.literal(p.durability + " / " + p.maxDurability));
                lines.add(Component.translatable("tooltip.puzzlebackpack.cooldown",
                        String.format(java.util.Locale.ROOT, "%.1f", data().effectiveCooldown(p) / 20.0f)));
            }
            case GEAR -> lines.add(Component.translatable("tooltip.puzzlebackpack.gear"));
            case HOURGLASS -> lines.add(Component.translatable("tooltip.puzzlebackpack.hourglass"));
            case MIRROR -> lines.add(Component.translatable("tooltip.puzzlebackpack.mirror"));
            case PUZZLE -> {
                lines.add(Component.translatable("tooltip.puzzlebackpack.puzzle", p.puzzleSize));
                if (p.puzzleSize < 2)
                    lines.add(Component.translatable("screen.puzzlebackpack.hint_split_single"));
            }
            case FOOD -> lines.add(Component.translatable("tooltip.puzzlebackpack.food"));
        }
        return lines;
    }

    // ---------- input ----------
    private int[] gridCellAt(double mx, double my) {
        int gx = leftPos + UiLayout.GRID_X, gy = topPos + UiLayout.GRID_Y;
        int c = (int) ((mx - gx) / UiLayout.CELL);
        int r = (int) ((my - gy) / UiLayout.CELL);
        if (mx < gx || my < gy || c >= UiLayout.GRID_COLS || r >= UiLayout.GRID_ROWS) return null;
        return new int[]{c, r};
    }

    private Piece gridPieceAt(int c, int r) {
        for (Piece p : data().gridPieces()) {
            for (int[] cell : p.cells())
                if (p.x + cell[0] == c && p.y + cell[1] == r) return p;
        }
        return null;
    }

    private Piece trayPieceAt(double mx, double my) {
        int tx = leftPos + UiLayout.TRAY_X, ty = topPos + UiLayout.TRAY_Y;
        if (mx < tx || mx >= tx + UiLayout.TRAY_ENTRY_W || my < ty) return null;
        int row = (int) ((my - ty) / UiLayout.TRAY_STEP);
        if (row >= UiLayout.TRAY_PER_PAGE) return null;
        if (my - ty - row * UiLayout.TRAY_STEP >= UiLayout.TRAY_ENTRY_H) return null;
        List<Piece> tray = data().trayPieces();
        int idx = trayPage * UiLayout.TRAY_PER_PAGE + row;
        return idx < tray.size() ? tray.get(idx) : null;
    }

    private Piece pieceAtMouse(double mx, double my) {
        Piece tray = trayPieceAt(mx, my);
        if (tray != null) return tray;
        int[] cell = gridCellAt(mx, my);
        return cell == null ? null : gridPieceAt(cell[0], cell[1]);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        BackpackData d = data();
        if (heldPieceId >= 0 && d.byId(heldPieceId) == null) heldPieceId = -1;
        boolean altOrShift = hasAltDown(); // bottom hint says Alt; Shift is crafting
        // Carrying a vanilla stack (armour/offhand/crafting): custom
        // areas must not fire actions underneath it.
        if (!menu.getCarried().isEmpty()
                && (mx >= leftPos + UiLayout.RIGHT_X || gridCellAt(mx, my) != null)) {
            return true;
        }
        // Alt-click is reserved for moving pieces; never pouch actions.
        if (hasAltDown() && mx >= leftPos + UiLayout.RIGHT_X
                && my < topPos + UiLayout.TRAY_Y - 12) {
            return true;
        }
        // Right-click while holding a piece rotates it (same as R).
        if (button == 1 && heldPieceId >= 0) {
            rotateHeld();
            return true;
        }
        // target buttons
        for (int i = 0; i < 5; i++) {
            int[] pos = targetButtonPos(i);
            int bx = leftPos + pos[0], by = topPos + pos[1];
            if (button == 0 && mx >= bx && mx < bx + UiLayout.TARGET_BTN_W
                    && my >= by && my < by + UiLayout.TARGET_BTN_H) {
                ModNetwork.sendAction(new ActionPacket(Action.TOGGLE_TARGET, TARGET_BITS[i], 0, 0, 0));
                return true;
            }
        }
        // While holding a piece, pouch/building clicks do nothing
        // (place it or put it back first) instead of firing actions.
        if (heldPieceId >= 0 && button == 0 && mx >= leftPos + UiLayout.RIGHT_X
                && my < topPos + UiLayout.TRAY_Y - 12) {
            return true;
        }
        // pouch
        for (int i = 0; i < Core.POUCH_SLOTS; i++) {
            int sx = leftPos + UiLayout.POUCH_X + (i % 3) * 18;
            int sy = topPos + UiLayout.POUCH_Y + (i / 3) * 18;
            if (button == 0 && mx >= sx && mx < sx + 18 && my >= sy && my < sy + 18) {
                ModNetwork.sendAction(new ActionPacket(Action.POUCH_CLICK, i, hasShiftDown() ? 1 : 0, 0, 0));
                return true;
            }
        }
        // building slot
        int bx = leftPos + UiLayout.BUILDING_X, by = topPos + UiLayout.BUILDING_Y;
        if (button == 0 && mx >= bx && mx < bx + 18 && my >= by && my < by + 18) {
            ModNetwork.sendAction(new ActionPacket(Action.BUILDING_CLICK));
            return true;
        }
        // tray entries: right-click puzzle splits, right-click tool cycles mode
        Piece trayPiece = trayPieceAt(mx, my);
        if (trayPiece != null) {
            if (button == 1 && trayPiece.kind == PieceKind.PUZZLE) {
                if (trayPiece.puzzleSize >= 2)
                    ModNetwork.sendAction(new ActionPacket(Action.SPLIT_PUZZLE, trayPiece.id, 0, 0, 0));
                else
                    notice("screen.puzzlebackpack.hint_split_single");
            } else if (button == 1 && trayPiece.isTool()) {
                ModNetwork.sendAction(new ActionPacket(Action.CYCLE_MODE, trayPiece.id, 0, 0, 0));
            } else if (altOrShift && button == 0 && heldPieceId < 0) {
                // Puzzle pieces only recycle on a full 54/54 board;
                // intercept here instead of a silent server rejection.
                if (trayPiece.kind == PieceKind.PUZZLE
                        && d.unlockedCount() < Core.GRID_CELLS)
                    notice("screen.puzzlebackpack.hint_alt_puzzle");
                else
                    ModNetwork.sendAction(new ActionPacket(Action.PIECE_TO_POUCH, trayPiece.id, 0, 0, 0));
            } else if (heldPieceId < 0 && button == 0) {
                heldPieceId = trayPiece.id;
                heldRotation = trayPiece.rotation;
                heldOffsetX = 0; heldOffsetY = 0;
                dragStartX = mx; dragStartY = my; dragging = false;
            } else {
                returnHeldToTray();
            }
            return true;
        }
        // clicking empty tray area puts the held piece back
        if (heldPieceId >= 0 && mx >= leftPos + UiLayout.RIGHT_X
                && my >= topPos + UiLayout.TRAY_Y - 12 && my < topPos + UiLayout.TRAY_HINT_Y) {
            returnHeldToTray();
            return true;
        }
        // grid
        int[] cell = gridCellAt(mx, my);
        if (cell != null) {
            if (heldPieceId >= 0 && button == 0) {
                Piece p = d.byId(heldPieceId);
                int tx = cell[0] - heldOffsetX, ty = cell[1] - heldOffsetY;
                if (p != null && p.kind == PieceKind.PUZZLE) {
                    // drag onto locked cells to unlock them
                    if (d.canPlacePuzzle(p, tx, ty, heldRotation)) {
                        ModNetwork.sendAction(new ActionPacket(Action.PLACE_PUZZLE,
                                heldPieceId, tx, ty, heldRotation));
                        heldPieceId = -1;
                    }
                } else if (p != null && d.canPlace(p, tx, ty, heldRotation)) {
                    ModNetwork.sendAction(new ActionPacket(Action.MOVE_PIECE,
                            heldPieceId, tx, ty, heldRotation));
                    heldPieceId = -1;
                } else if (p != null) {
                    // Occupied: try swapping with the piece under the cursor.
                    Piece other = gridPieceAt(cell[0], cell[1]);
                    if (other != null && other.id != heldPieceId && !p.inGrid) {
                        // Tray pieces cannot swap (core swaps grid pieces
                        // only); keep holding instead of silently dropping.
                        notice("screen.puzzlebackpack.hint_swap_tray");
                    } else if (other != null && other.id != heldPieceId) {
                        ModNetwork.sendAction(new ActionPacket(Action.SWAP_PIECES,
                                heldPieceId, heldRotation, other.id, 0));
                        heldPieceId = -1;
                    }
                }
                return true;
            }
            Piece p = gridPieceAt(cell[0], cell[1]);
            if (p != null) {
                if (button == 1 && p.isTool()) {
                    // right-click tool: cycle auto/manual/disabled (never splits)
                    ModNetwork.sendAction(new ActionPacket(Action.CYCLE_MODE, p.id, 0, 0, 0));
                } else if (p.kind == PieceKind.PUZZLE && (button == 1 || (altOrShift && button == 0))) {
                    notice(p.puzzleSize < 2
                            ? "screen.puzzlebackpack.hint_split_single"
                            : "screen.puzzlebackpack.hint_alt_puzzle");
                } else if (altOrShift && button == 0) {
                    ModNetwork.sendAction(new ActionPacket(Action.PIECE_TO_TRAY, p.id, 0, 0, 0));
                } else if (button == 0) {
                    heldPieceId = p.id;
                    heldRotation = p.rotation;
                    heldOffsetX = cell[0] - p.x;
                    heldOffsetY = cell[1] - p.y;
                    dragStartX = mx; dragStartY = my; dragging = false;
                }
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button == 0 && heldPieceId >= 0
                && Math.hypot(mx - dragStartX, my - dragStartY) > 4) {
            dragging = true;
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (button == 0 && dragging && heldPieceId >= 0) {
            dragging = false;
            BackpackData d = data();
            Piece p = d.byId(heldPieceId);
            int[] cell = gridCellAt(mx, my);
            if (p != null && cell != null) {
                int tx = cell[0] - heldOffsetX, ty = cell[1] - heldOffsetY;
                if (p.kind == PieceKind.PUZZLE
                        && d.canPlacePuzzle(p, tx, ty, heldRotation)) {
                    ModNetwork.sendAction(new ActionPacket(Action.PLACE_PUZZLE,
                            heldPieceId, tx, ty, heldRotation));
                    heldPieceId = -1;
                    return true;
                }
                if (p.kind != PieceKind.PUZZLE
                        && d.canPlace(p, tx, ty, heldRotation)) {
                    ModNetwork.sendAction(new ActionPacket(Action.MOVE_PIECE,
                            heldPieceId, tx, ty, heldRotation));
                    heldPieceId = -1;
                    return true;
                }
            }
            // Released over the tray: put it back. Anywhere else the
            // piece stays held so a missed drop never loses it.
            if (mx >= leftPos + UiLayout.RIGHT_X
                    && my >= topPos + UiLayout.TRAY_Y - 12
                    && my < topPos + UiLayout.TRAY_HINT_Y) {
                returnHeldToTray();
            }
            return true;
        }
        dragging = false;
        return super.mouseReleased(mx, my, button);
    }

    private void returnHeldToTray() {
        Piece p = data().byId(heldPieceId);
        if (p != null && p.kind != PieceKind.PUZZLE && p.inGrid)
            ModNetwork.sendAction(new ActionPacket(Action.PIECE_TO_TRAY, heldPieceId, 0, 0, 0));
        heldPieceId = -1;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        if (delta == 0) return super.mouseScrolled(mx, my, delta);
        int tx = leftPos + UiLayout.RIGHT_X, ty = topPos + UiLayout.TRAY_Y;
        if (mx >= tx && mx < tx + UiLayout.RIGHT_W && my >= ty - 12 && my < ty + UiLayout.TRAY_PER_PAGE * UiLayout.TRAY_STEP) {
            List<Piece> tray = data().trayPieces();
            int pages = Math.max(1, (tray.size() + UiLayout.TRAY_PER_PAGE - 1) / UiLayout.TRAY_PER_PAGE);
            trayPage = Math.max(0, Math.min(pages - 1, trayPage + (delta < 0 ? 1 : -1)));
            return true;
        }
        return super.mouseScrolled(mx, my, delta);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        // Respect the player's own key bindings instead of hardcoding.
        if (ClientSetup.KEY_ROTATE.matches(key, scan) && heldPieceId >= 0) {
            rotateHeld();
            return true;
        }
        if (minecraft != null && minecraft.options.keySwapOffhand.matches(key, scan)) {
            ModNetwork.sendAction(new ActionPacket(Action.SWAP_OFFHAND));
            return true;
        }
        if (ClientSetup.KEY_BUILDING.matches(key, scan)) {
            ModNetwork.sendAction(new ActionPacket(Action.TOGGLE_BUILDING_MODE));
            return true;
        }
        if (ClientSetup.KEY_UPGRADE.matches(key, scan) && data().pendingUpgrades > 0) {
            // Close the container properly first, or the server keeps
            // BackpackMenu open and E can never reopen the backpack.
            if (minecraft != null) {
                if (minecraft.player != null) minecraft.player.closeContainer();
                minecraft.setScreen(new UpgradeScreen());
            }
            return true;
        }
        if (ClientSetup.KEY_BACKPACK.matches(key, scan)) {
            // Rebound backpack key closes too (vanilla only closes on
            // the vanilla inventory key).
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }
}
