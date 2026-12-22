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
 * auto/manual/disabled, right-click tray puzzle splits it, Alt click / drag back
 * moves a grid piece to the pouch, F swaps offhand. Tray = puzzle only;
 * tools/materials/food drag pouch -> grid directly.
 */
public class BackpackScreen extends AbstractContainerScreen<BackpackMenu> {
    private int heldPieceId = -1;
    /** Dragging straight from the pouch (tray is puzzle-only): slot
     *  index + locally-built preview piece for shape/validity. */
    private int heldPouchSlot = -1;
    private Piece heldPreview = null;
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
    /** Last layout-space mouse pos, for Q-drop hover targeting. */
    private double lastMouseX = -1, lastMouseY = -1;

    // 0.12.1 round2: pouch/building render stacks cached per sync
    // (ClientData identity). Rebuilding 9 stacks with NBT copies
    // every frame was the open-screen frame cost. Read-only render.
    private BackpackData stackCacheSource;
    private final ItemStack[] pouchStacks = new ItemStack[Core.POUCH_SLOTS];
    private ItemStack buildingStack = ItemStack.EMPTY;
    private ItemStack pouchStackCached(BackpackData d, int i) {
        refreshStackCache(d);
        return pouchStacks[i];
    }
    private ItemStack buildingStackCached(BackpackData d) {
        refreshStackCache(d);
        return buildingStack;
    }
    private void refreshStackCache(BackpackData d) {
        if (stackCacheSource == d) return;
        stackCacheSource = d;
        for (int i = 0; i < Core.POUCH_SLOTS; i++)
            pouchStacks[i] = d.pouch[i].empty() ? ItemStack.EMPTY : pouchStack(d.pouch[i]);
        buildingStack = d.buildingCount > 0
                ? PieceItems.stackOf(d.buildingItemId, d.buildingCount, d.buildingTag)
                : ItemStack.EMPTY;
    }

    /** Pouch stack as it should render: remaining durability lives on
     *  the slot, not in the tag, so a plain stack showed every pouch
     *  tool/armour as brand new (no wear bar, no tooltip line). */
    static ItemStack pouchStack(PouchSlot s) { // package-visible for tests (100条#2)
        ItemStack stack = PieceItems.stackOf(s.itemId, s.count, s.tag);
        if (!stack.isEmpty() && stack.isDamageableItem())
            stack.setDamageValue(Core.displayDamage(
                    stack.getMaxDamage(), s.durability));
        return stack;
    }

    /** Seconds with one decimal, no String.format (per-frame tooltip). */
    private static String tenths(int ticks) {
        int t = (ticks * 10 + 10) / 20;
        return (t / 10) + "." + (t % 10);
    }

    private Piece heldPiece() {
        return heldPouchSlot >= 0 ? heldPreview : data().byId(heldPieceId);
    }
    private boolean holding() { return heldPieceId >= 0 || heldPouchSlot >= 0; }
    private void clearHeld() { heldPieceId = -1; heldPouchSlot = -1; heldPreview = null; }

    private void rotateHeld() {
        Piece p = heldPiece();
        if (p == null || p.cellCount() <= 1) return; // 1-cell: nothing to rotate
        // 2-cell pieces only have two orientations: toggle directly.
        int next = p.cellCount() == 2 ? (heldRotation + 1) & 1
                : (heldRotation + 1) & 3;
        // Keep the grabbed cell under the cursor across the rotation.
        int[] off = Core.rotatedGrabOffset(p, heldRotation, next,
                heldOffsetX, heldOffsetY);
        heldOffsetX = off[0]; heldOffsetY = off[1];
        heldRotation = next;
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
        // Right side: four separate floating panels (video), not one slab.
        drawPanel(g, x + UiLayout.RIGHT_X, y + UiLayout.POUCH_PANEL_Y,
                UiLayout.RIGHT_W, UiLayout.POUCH_PANEL_H);
        drawPanel(g, x + UiLayout.RIGHT_X, y + UiLayout.BUILDING_PANEL_Y,
                UiLayout.RIGHT_W, UiLayout.BUILDING_PANEL_H);
        drawPanel(g, x + UiLayout.RIGHT_X, y + UiLayout.TRAY_PANEL_Y,
                UiLayout.RIGHT_W, UiLayout.TRAY_PANEL_H);
        drawPanel(g, x + UiLayout.RIGHT_X, y + UiLayout.TARGET_PANEL_Y,
                UiLayout.RIGHT_W, UiLayout.TARGET_PANEL_H);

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

        drawFit(g, Component.translatable("screen.puzzlebackpack.drag_hint"),
                x + UiLayout.OFFHAND_X, y + UiLayout.OFFHAND_Y + 20,
                UiLayout.LEFT_W - UiLayout.OFFHAND_X - 4, UiLayout.TEXT_DIM);

        // title row directly above the grid: name, unlocked/54, XP bar, Lv.
        int ty = y + UiLayout.TITLE_Y;
        Component gridTitle = Component.translatable("screen.puzzlebackpack.grid_title",
                d.unlockedCount(), Core.GRID_CELLS);
        drawFit(g, gridTitle, x + 8, ty, 96, UiLayout.TEXT);
        int barX = x + 108, barW = 36;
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

        Component hint = lockedCellUnderMouse((int) lastMouseX, (int) lastMouseY)
                ? Component.translatable("screen.puzzlebackpack.hint_locked")
                : Component.translatable("screen.puzzlebackpack.hint",
                        ClientSetup.KEY_ROTATE.getTranslatedKeyMessage().getString());
        drawFitCentered(g, hint, x + UiLayout.LEFT_W / 2, y + UiLayout.HINT_Y,
                UiLayout.LEFT_W - 8, UiLayout.TEXT);
        if (d.pendingUpgrades > 0) {
            Component pending = Component.translatable("screen.puzzlebackpack.pending", d.pendingUpgrades,
                        ClientSetup.KEY_UPGRADE.getTranslatedKeyMessage().getString());
            drawFitCentered(g, pending, x + UiLayout.LEFT_W / 2,
                    y + UiLayout.PENDING_Y, UiLayout.LEFT_W - 8, UiLayout.TEXT_ALERT);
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

    /** Draw text at a fixed scale, shrinking only to fit maxW. */
    private void drawScaled(GuiGraphics g, Component text, int x, int y,
                            float scale, int maxW, int color) {
        float sc = Math.min(scale, (float) maxW / Math.max(1, font.width(text)));
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(sc, sc, 1.0f);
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
                            cy + 5, 0xFFA8A8A8, false);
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
        List<int[]> cells = p.cellsAt(rot); // PUZZLE: real shape, not just size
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
        // Icon at the occupied-cell centroid (bbox centre floats
        // over the empty corner of L/T shapes).
        double[] anchor = UiLayout.iconAnchor(cells);
        g.renderItem(PieceItems.iconStackShared(p),
                gx + (int) Math.round((px + anchor[0]) * UiLayout.CELL) - 8,
                gy + (int) Math.round((py + anchor[1]) * UiLayout.CELL) - 8);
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
            // Durability bar along the shape bottom, red under 20%
            // (100条#29); cooldown sweep + seconds (100条#30).
            if (p.maxDurability > 0) {
                float frac = Math.max(0f, Math.min(1f,
                        (float) p.durability / p.maxDurability));
                int barY = by + bh - 3;
                g.fill(bx + 1, barY, bx + bw - 1, barY + 2, 0xFF222222);
                g.fill(bx + 1, barY, bx + 1 + (int) ((bw - 2) * frac),
                        barY + 2, frac < 0.2f ? 0xFFFF4444 : 0xFF44CC44);
            }
            if (p.cooldown > 0) {
                g.fill(bx + 1, by + 1, bx + bw - 1, by + bh - 1, 0x55000000);
                String secs = tenths(p.cooldown);
                g.drawString(font, secs, bx + bw - font.width(secs) - 1,
                        by + bh - 12, 0xFFFFD54F, true);
            }
        }
        if (p.kind == PieceKind.MATERIAL && p.count > 1) {
            // Counts run to 999999: shrink into the cell instead of
            // painting over neighbouring pieces.
            String n = p.count >= 1000000 ? "x" + (p.count / 100000) / 10.0 + "M"
                    : p.count >= 10000 ? "x" + (p.count / 1000) + "k"
                    : "x" + p.count;
            int tw = font.width(n), maxW = UiLayout.CELL - 2;
            if (tw <= maxW) {
                g.drawString(font, n, bx + bw - tw - 1, by + bh - 9, 0xFFFFFFFF, true);
            } else {
                float scale = (float) maxW / tw;
                g.pose().pushPose();
                g.pose().translate(bx + bw - 1, by + bh - 1, 0);
                g.pose().scale(scale, scale, 1.0f);
                g.drawString(font, n, -tw, -9, 0xFFFFFFFF, true);
                g.pose().popPose();
            }
        }
    }

    private void drawRightPanel(GuiGraphics g, int x, int y, BackpackData d) {
        int rx = x + UiLayout.RIGHT_X;
        g.drawString(font, "x", x + UiLayout.PANEL_W - 8, y + 2,
                UiLayout.TEXT_DIM, false); // close button (100条#33)
        // pouch 4x2 (8 slots)
        drawFit(g, Component.translatable("screen.puzzlebackpack.pouch"),
                rx + 8, y + 6, 28, UiLayout.TEXT);
        // Sort / collect-all mini buttons (100条#24/#26).
        drawMiniButton(g, rx + 38, y + 4,
                Component.translatable("screen.puzzlebackpack.sort"));
        drawMiniButton(g, rx + 60, y + 4,
                Component.translatable("screen.puzzlebackpack.collect"));
        for (int i = 0; i < Core.POUCH_SLOTS; i++) {
            int sx = x + UiLayout.POUCH_X + (i % 4) * 18;
            int sy = y + UiLayout.POUCH_Y + (i / 4) * 18;
            drawSlot(g, sx - 1, sy - 1);
            PouchSlot s = d.pouch[i];
            if (!s.empty()) {
                ItemStack stack = pouchStackCached(d, i);
                g.renderItem(stack, sx, sy);
                g.renderItemDecorations(font, stack, sx, sy);
            }
        }
        // building slot [B]
        drawFit(g, Component.translatable("screen.puzzlebackpack.building",
                        ClientSetup.KEY_BUILDING.getTranslatedKeyMessage().getString()),
                rx + 8, y + UiLayout.BUILDING_PANEL_Y + 4, UiLayout.RIGHT_W - 16, UiLayout.TEXT);
        int bx = x + UiLayout.BUILDING_X, by = y + UiLayout.BUILDING_Y;
        drawSlot(g, bx - 1, by - 1);
        if (d.buildingCount > 0) {
            ItemStack stack = buildingStackCached(d);
            g.renderItem(stack, bx, by);
            g.renderItemDecorations(font, stack, bx, by);
        }
        // Empty slot must not claim placing/paused (HUD footer rule).
        drawFit(g, d.buildingCount <= 0
                        ? Component.translatable("screen.puzzlebackpack.building_empty")
                        : d.buildingMode
                        ? Component.translatable("screen.puzzlebackpack.building_on")
                        : Component.translatable("screen.puzzlebackpack.building_off_short"),
                bx + 22, by + 4, UiLayout.RIGHT_W - 30,
                d.buildingCount > 0 && d.buildingMode ? UiLayout.TEXT_OK : UiLayout.TEXT);

        // puzzle tray: PUZZLE PIECES ONLY, title "puzzle xN" (video),
        // 3 entries per page, page counter clear of the title.
        List<Piece> tray = d.trayPieces();
        int pages = Math.max(1, (tray.size() + UiLayout.TRAY_PER_PAGE - 1) / UiLayout.TRAY_PER_PAGE);
        trayPage = Math.max(0, Math.min(pages - 1, trayPage));
        // Tray title big like the frame ("puzzle x1"), page at right.
        drawScaled(g, Component.translatable("screen.puzzlebackpack.tray", tray.size()),
                rx + 8, y + UiLayout.TRAY_PANEL_Y + 3, 1.3f, 40, UiLayout.TEXT);
        String pageText = (trayPage + 1) + "/" + pages;
        drawFit(g, Component.literal(pageText),
                rx + UiLayout.RIGHT_W - 8 - Math.min(24, font.width(pageText)),
                y + UiLayout.TRAY_PANEL_Y + 4, 24, UiLayout.TEXT);
        // Page arrows + dots (100条#22), not just the wheel.
        if (pages > 1) {
            g.drawString(font, "<", rx + 50, y + UiLayout.TRAY_PANEL_Y + 4,
                    trayPage > 0 ? UiLayout.TEXT : UiLayout.TEXT_DIM, false);
            g.drawString(font, ">", rx + 57, y + UiLayout.TRAY_PANEL_Y + 4,
                    trayPage < pages - 1 ? UiLayout.TEXT : UiLayout.TEXT_DIM, false);
            // Page dots removed: 8 dots ran past the 88px panel and
            // over the page counter; arrows + counter suffice.
        }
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
            // Cyan puzzle shape centred on the dark base, no item rows:
            // tools/materials never enter the tray any more. Drawn from
            // the piece's real shape (T4/O4/L4/L3/I3/...), shrunk to
            // fit the entry when the shape is 3 cells tall.
            List<int[]> cells = p.cellsAt(p.rotation);
            int maxCx = 0, maxCy = 0;
            for (int[] c : cells) { maxCx = Math.max(maxCx, c[0]); maxCy = Math.max(maxCy, c[1]); }
            // Square cells: a 3-tall shape must not squash flat.
            int cell = Math.min(UiLayout.trayCellSize(maxCx, maxCy),
                    (UiLayout.TRAY_ENTRY_H - 6) / (maxCy + 1));
            // Frame style: cyan squares pinned to the dark base's
            // top-left with a small gap, not centred.
            int ox = ex + 4, oy = ey + 3;
            for (int[] c : cells)
                g.fill(ox + c[0] * (cell + 1), oy + c[1] * (cell + 1),
                        ox + c[0] * (cell + 1) + cell - 1,
                        oy + c[1] * (cell + 1) + cell - 1,
                        UiLayout.pieceColor(p.kind));
        }
        Component trayHint = Component.translatable("screen.puzzlebackpack.tray_hint");
        drawFit(g, trayHint, rx + 8, y + UiLayout.TRAY_HINT_Y,
                UiLayout.RIGHT_W - 12, UiLayout.TEXT);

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
                    on ? UiLayout.TARGET_ON : UiLayout.TARGET_OFF);
            g.fill(bx, by, bx + UiLayout.TARGET_BTN_W, by + 1, UiLayout.PANEL_LIGHT);
            g.fill(bx, by + UiLayout.TARGET_BTN_H - 1, bx + UiLayout.TARGET_BTN_W,
                    by + UiLayout.TARGET_BTN_H, UiLayout.PANEL_DARK);
            Component label = Component.translatable("screen.puzzlebackpack.target." + TARGET_KEYS[i]);
            drawFitCentered(g, label, bx + UiLayout.TARGET_BTN_W / 2, by + 3,
                    UiLayout.TARGET_BTN_W - 2, UiLayout.TEXT_LIGHT);
            // On/off must not be colour-only: filled vs hollow box.
            int mx2 = bx + UiLayout.TARGET_BTN_W - 6;
            if (on) g.fill(mx2, by + 2, mx2 + 4, by + 6, 0xFFB6FFB6);
            else {
                g.fill(mx2, by + 2, mx2 + 4, by + 3, 0xFFAAAAAA);
                g.fill(mx2, by + 5, mx2 + 4, by + 6, 0xFFAAAAAA);
                g.fill(mx2, by + 2, mx2 + 1, by + 6, 0xFFAAAAAA);
                g.fill(mx2 + 3, by + 2, mx2 + 4, by + 6, 0xFFAAAAAA);
            }
        }
        // All / none in the empty third slot of row 2 (100条#36).
        int[] pos = targetButtonPos(5);
        int bx = x + pos[0], by = y + pos[1];
        g.fill(bx, by, bx + UiLayout.TARGET_BTN_W, by + UiLayout.TARGET_BTN_H,
                UiLayout.TARGET_OFF);
        g.fill(bx + 12, by + 1, bx + 13, by + UiLayout.TARGET_BTN_H - 1,
                UiLayout.PANEL_DARK);
        drawFitCentered(g, Component.translatable("screen.puzzlebackpack.target.all"),
                bx + 6, by + 3, 12, UiLayout.TEXT_LIGHT);
        drawFitCentered(g, Component.translatable("screen.puzzlebackpack.target.none"),
                bx + 18, by + 3, 12, UiLayout.TEXT_LIGHT);
    }

    private void drawMiniButton(GuiGraphics g, int bx, int by, Component label) {
        g.fill(bx, by, bx + 20, by + 11, UiLayout.TARGET_OFF);
        g.fill(bx, by, bx + 20, by + 1, UiLayout.PANEL_LIGHT);
        drawFitCentered(g, label, bx + 10, by + 2, 19, UiLayout.TEXT_LIGHT);
    }

    private int[] targetButtonPos(int i) {
        int row = i < 3 ? 0 : 1;
        int col = i < 3 ? i : i - 3;
        return new int[]{UiLayout.RIGHT_X + 6 + col * (UiLayout.TARGET_BTN_W + 2),
                UiLayout.TARGET_Y + row * UiLayout.TARGET_STEP_Y};
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) { /* drawn in renderBg */ }

    /** Fit scale on small windows / high GUI scale (batch 4). */
    private float fit() {
        return UiLayout.fitScale(width, height,
                UiLayout.PANEL_W + 8, UiLayout.PANEL_H + 8);
    }
    private double layoutX(double mx) {
        float f = fit();
        return f < 1.0f ? width / 2.0 + (mx - width / 2.0) / f : mx;
    }
    private double layoutY(double my) {
        float f = fit();
        return f < 1.0f ? height / 2.0 + (my - height / 2.0) / f : my;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        renderBackground(g);
        // Scale the whole 290x248 layout down when the scaled window
        // is smaller, so panels never clip off-screen (the upgrade
        // screen already did this). Hit-testing uses layout coords;
        // tooltips draw outside the pose at the real mouse, full-size.
        float fit = fit();
        int mx = (int) Math.round(layoutX(mouseX));
        int my = (int) Math.round(layoutY(mouseY));
        lastMouseX = mx; lastMouseY = my;
        if (fit < 1.0f) {
            g.pose().pushPose();
            g.pose().translate(width / 2.0f, height / 2.0f, 0);
            g.pose().scale(fit, fit, 1.0f);
            g.pose().translate(-width / 2.0f, -height / 2.0f, 0);
        }
        super.render(g, mx, my, partial);
        // While holding a piece no tooltip may cover the held shape.
        if (heldPieceId >= 0 && data().byId(heldPieceId) == null) clearHeld();
        if (holding()) {
            Piece p = heldPiece();
            if (p != null) {
                // validity preview on the hovered grid cells
                int[] cell = gridCellAt(mx, my);
                if (cell != null) {
                    cell = new int[]{cell[0] - heldOffsetX, cell[1] - heldOffsetY};
                    boolean ok = p.kind == PieceKind.PUZZLE
                            ? data().canPlacePuzzle(p, cell[0], cell[1], heldRotation)
                            : data().canPlace(p, cell[0], cell[1], heldRotation)
                                    || materialMergeAt(p, cell[0], cell[1]);
                    int gx0 = leftPos + UiLayout.GRID_X, gy0 = topPos + UiLayout.GRID_Y;
                    for (int[] c : p.cellsAt(heldRotation)) {
                        int gc = cell[0] + c[0], gr = cell[1] + c[1];
                        if (gc < 0 || gr < 0 || gc >= UiLayout.GRID_COLS || gr >= UiLayout.GRID_ROWS)
                            continue; // preview never paints outside the grid
                        int cx = gx0 + gc * UiLayout.CELL;
                        int cy = gy0 + gr * UiLayout.CELL;
                        g.fill(cx + 1, cy + 1, cx + UiLayout.CELL - 1, cy + UiLayout.CELL - 1,
                                ok ? 0x6600FF00 : 0x66FF0000);
                        // Non-colour cue too: white border = fits, X = blocked.
                        if (ok) {
                            g.fill(cx + 1, cy + 1, cx + UiLayout.CELL - 1, cy + 2, 0xCCFFFFFF);
                            g.fill(cx + 1, cy + UiLayout.CELL - 2, cx + UiLayout.CELL - 1,
                                    cy + UiLayout.CELL - 1, 0xCCFFFFFF);
                            g.fill(cx + 1, cy + 1, cx + 2, cy + UiLayout.CELL - 1, 0xCCFFFFFF);
                            g.fill(cx + UiLayout.CELL - 2, cy + 1, cx + UiLayout.CELL - 1,
                                    cy + UiLayout.CELL - 1, 0xCCFFFFFF);
                        } else {
                            for (int i = 3; i < UiLayout.CELL - 3; i += 2) {
                                g.fill(cx + i, cy + i, cx + i + 2, cy + i + 2, 0xCC000000);
                                g.fill(cx + UiLayout.CELL - 2 - i, cy + i,
                                        cx + UiLayout.CELL - i, cy + i + 2, 0xCC000000);
                            }
                        }
                    }
                }
                int gx = mx - UiLayout.CELL / 2 - heldOffsetX * UiLayout.CELL;
                int gy = my - UiLayout.CELL / 2 - heldOffsetY * UiLayout.CELL;
                drawPiece(g, gx, gy, p, 0, 0, heldRotation);
            }
        }
        if (fit < 1.0f) g.pose().popPose();
        if (!holding()) {
            Piece hovered = pieceAtMouse(mx, my);
            if (hovered != null) {
                g.renderComponentTooltip(font, wrapTooltip(tooltipFor(hovered)),
                        mouseX, mouseY);
            } else if (pouchTooltip(g, mx, my, mouseX, mouseY)) {
                // pouch / building / target hover handled inside
            } else if (lockedCellUnderMouse(mx, my)) {
                // locked grid cell: explained in the bottom hint line
                // instead of a tooltip that covered the grid
            } else {
                renderTooltip(g, mouseX, mouseY);
            }
        }
    }

    /** Hovering a locked cell says how it unlocks (bottom hint line). */
    private boolean lockedCellUnderMouse(int mx, int my) {
        int[] cell = gridCellAt(mx, my);
        return cell != null && !data().isUnlocked(cell[0], cell[1]);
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
    private boolean pouchTooltip(GuiGraphics g, int mouseX, int mouseY, int dx, int dy) {
        BackpackData d = data();
        for (int i = 0; i < Core.POUCH_SLOTS; i++) {
            int sx = leftPos + UiLayout.POUCH_X + (i % 4) * 18;
            int sy = topPos + UiLayout.POUCH_Y + (i / 4) * 18;
            // Hit rect = drawn slot rect (drawSlot at sx-1, 18px).
            if (mouseX >= sx - 1 && mouseX < sx + 17 && mouseY >= sy - 1 && mouseY < sy + 17) {
                PouchSlot s = d.pouch[i];
                if (!s.empty()) {
                    ItemStack stack = pouchStack(s);
                    // Building mode ON reroutes block clicks to the
                    // building slot (incl. edible plantables and
                    // redstone dust); say so on hover (自迭代第9批).
                    if (Core.buildingClickPreferred(d.buildingMode,
                            PieceItems.isBlockItem(s.itemId))) {
                        List<Component> lines = new ArrayList<>(
                                getTooltipFromItem(
                                        net.minecraft.client.Minecraft.getInstance(),
                                        stack));
                        lines.add(Component.translatable(
                                "screen.puzzlebackpack.hint_building_click"));
                        g.renderComponentTooltip(font, lines, dx, dy);
                    } else {
                        g.renderTooltip(font, stack, dx, dy);
                    }
                }
                return true;
            }
        }
        int bx = leftPos + UiLayout.BUILDING_X, by = topPos + UiLayout.BUILDING_Y;
        if (mouseX >= bx - 1 && mouseX < bx + 17 && mouseY >= by - 1 && mouseY < by + 17) {
            if (d.buildingCount > 0)
                g.renderTooltip(font, PieceItems.stackOf(d.buildingItemId, d.buildingCount, d.buildingTag),
                        dx, dy);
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
                                : "screen.puzzlebackpack.target_off")), dx, dy);
                return true;
            }
        }
        return false;
    }

    private List<Component> tooltipFor(Piece p) {
        List<Component> lines = new ArrayList<>();
        lines.add(PieceItems.iconStackShared(p).getHoverName());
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
                        tenths(data().effectiveCooldown(p))));
            }
            case GEAR -> lines.add(Component.translatable("tooltip.puzzlebackpack.gear"));
            case HOURGLASS -> lines.add(Component.translatable("tooltip.puzzlebackpack.hourglass"));
            case MIRROR -> lines.add(Component.translatable("tooltip.puzzlebackpack.mirror"));
            case PUZZLE -> {
                lines.add(Component.translatable(
                        "screen.puzzlebackpack.puzzle_cells", p.puzzleSize));
                if (p.puzzleSize < 2)
                    lines.add(Component.translatable("screen.puzzlebackpack.hint_split_single"));
                else if (data().unlockedCount() >= Core.GRID_CELLS)
                    // Full board: drag-to-unlock no longer applies.
                    lines.add(Component.translatable(
                            p.effectivePuzzleShape() == PuzzleShape.DOMINO
                                    ? "screen.puzzlebackpack.hint_split_full"
                                    : "screen.puzzlebackpack.hint_alt_puzzle"));
                else
                    lines.add(Component.translatable("tooltip.puzzlebackpack.puzzle"));
            }
            case FOOD -> {
                lines.add(Component.translatable("tooltip.puzzlebackpack.food"));
                // Exact values, live item properties first (the same
                // values auto-eat will actually apply, 自迭代第6批).
                var food = PieceItems.iconStackShared(p).getFoodProperties(
                        net.minecraft.client.Minecraft.getInstance().player);
                int nutrition = Core.autoEatNutrition(p.nutrition,
                        food == null ? 0 : food.getNutrition(), food != null);
                float satGain = food != null
                        ? food.getSaturationModifier() * nutrition * 2.0f
                        : p.saturation;
                lines.add(Component.translatable(
                        "tooltip.puzzlebackpack.food_values", nutrition,
                        String.format(java.util.Locale.ROOT, "%.1f", satGain)));
            }
        }
        return lines;
    }

    /** Pouch material dropped on a same-material grid piece merges. */
    private boolean materialMergeAt(Piece p, int x, int y) {
        if (p == null || p.kind != PieceKind.MATERIAL || heldPouchSlot < 0) return false;
        Piece gp = gridPieceAt(x, y);
        return gp != null && gp.kind == PieceKind.MATERIAL && gp.material == p.material
                && gp.x == x && gp.y == y
                && (p.tag == null ? "" : p.tag).equals(gp.tag == null ? "" : gp.tag);
    }

    private int pouchSlotAt(double mx, double my) {
        for (int i = 0; i < Core.POUCH_SLOTS; i++) {
            int sx = leftPos + UiLayout.POUCH_X + (i % 4) * 18;
            int sy = topPos + UiLayout.POUCH_Y + (i / 4) * 18;
            if (mx >= sx - 1 && mx < sx + 17 && my >= sy - 1 && my < sy + 17) return i;
        }
        return -1;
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

    private void clampTrayPage() {
        int pages = Math.max(1, (data().trayPieces().size()
                + UiLayout.TRAY_PER_PAGE - 1) / UiLayout.TRAY_PER_PAGE);
        trayPage = Math.max(0, Math.min(pages - 1, trayPage));
    }

    private Piece trayPieceAt(double mx, double my) {
        clampTrayPage(); // tray may have shrunk since the last frame
        int tx = leftPos + UiLayout.TRAY_X, ty = topPos + UiLayout.TRAY_Y;
        // Whole panel width + full row pitch: the drawn base is
        // narrower than the panel and gaps between entries must
        // still hit (right-click split missed there).
        if (mx < leftPos + UiLayout.RIGHT_X || mx >= leftPos + UiLayout.PANEL_W) return null;
        int row = UiLayout.trayRowAt((int) (my - ty));
        if (row < 0) return null;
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
        mx = layoutX(mx); my = layoutY(my);
        BackpackData d = data();
        if (heldPieceId >= 0 && d.byId(heldPieceId) == null) clearHeld();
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
        // Right-click on a tray puzzle piece splits it (video) --
        // checked BEFORE rotate-held: picking the piece up first and
        // then right-clicking it in the tray used to rotate forever
        // and split never fired (user report).
        if (button == 1) {
            Piece trayHit = trayPieceAt(mx, my);
            if (trayHit != null && trayHit.kind == PieceKind.PUZZLE) {
                if (trayHit.effectivePuzzleShape().cellCount < 2)
                    notice("screen.puzzlebackpack.hint_split_single");
                else if (d.unlockedCount() >= Core.GRID_CELLS)
                    notice("screen.puzzlebackpack.hint_split_full");
                else {
                    if (heldPieceId == trayHit.id) clearHeld();
                    ModNetwork.sendAction(new ActionPacket(
                            Action.SPLIT_PUZZLE, trayHit.id, 0, 0, 0));
                }
                return true;
            }
        }
        // Right-click while holding a piece rotates it (same as R).
        if (button == 1 && holding()) {
            rotateHeld();
            return true;
        }
        // close X (top-right of the right panel, 100条#33)
        if (button == 0 && mx >= leftPos + UiLayout.PANEL_W - 12
                && mx < leftPos + UiLayout.PANEL_W
                && my >= topPos && my < topPos + 12) {
            onClose();
            return true;
        }
        // sort / collect mini buttons in the pouch header
        if (button == 0 && my >= topPos + 4 && my < topPos + 15) {
            int rx = leftPos + UiLayout.RIGHT_X;
            if (mx >= rx + 38 && mx < rx + 58) {
                ModNetwork.sendAction(new ActionPacket(Action.SORT_POUCH));
                return true;
            }
            if (mx >= rx + 60 && mx < rx + 80) {
                ModNetwork.sendAction(new ActionPacket(Action.COLLECT_ALL));
                return true;
            }
        }
        // tray page arrows
        if (button == 0 && my >= topPos + UiLayout.TRAY_PANEL_Y + 2
                && my < topPos + UiLayout.TRAY_PANEL_Y + 14) {
            int rx = leftPos + UiLayout.RIGHT_X;
            int pages = Math.max(1, (d.trayPieces().size()
                    + UiLayout.TRAY_PER_PAGE - 1) / UiLayout.TRAY_PER_PAGE);
            if (mx >= rx + 50 && mx < rx + 57 && trayPage > 0) {
                trayPage--; return true;
            }
            if (mx >= rx + 57 && mx < rx + 64 && trayPage < pages - 1) {
                trayPage++; return true;
            }
        }
        // target all / none (empty third slot, row 2)
        if (button == 0) {
            int[] pos = targetButtonPos(5);
            int bx = leftPos + pos[0], by = topPos + pos[1];
            if (mx >= bx && mx < bx + UiLayout.TARGET_BTN_W
                    && my >= by && my < by + UiLayout.TARGET_BTN_H) {
                ModNetwork.sendAction(new ActionPacket(Action.TOGGLE_TARGET,
                        mx < bx + 12 ? -1 : -2, 0, 0, 0));
                return true;
            }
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
        // pouch: convertible items drag straight into the grid;
        // Shift sends one to the crafting grid; blocks/armour/bucket
        // keep their click actions. Holding a grid piece and clicking
        // the pouch puts it back into the pouch.
        int pouchIdx = pouchSlotAt(mx, my);
        if (button == 0 && pouchIdx >= 0) {
            if (heldPouchSlot == pouchIdx) { clearHeld(); return true; }
            if (heldPieceId >= 0) { returnHeld(); return true; }
            PouchSlot slot = d.pouch[pouchIdx];
            // Building mode ON: block items (incl. edible plantables
            // and redstone dust) click straight into the building
            // slot instead of starting a grid drag, mirroring the
            // server routing (自迭代第9批).
            Piece preview = slot.empty() || hasShiftDown()
                    || Core.buildingClickPreferred(d.buildingMode,
                            PieceItems.isBlockItem(slot.itemId))
                    ? null : PieceItems.toPiece(slot.itemId, -1);
            if (heldPouchSlot >= 0
                    && (preview == null || preview.kind == PieceKind.PUZZLE))
                return true; // keep holding; only switch to a draggable slot
            if (preview != null && preview.kind != PieceKind.PUZZLE) {
                preview.tag = slot.tag == null ? "" : slot.tag;
                if (preview.kind == PieceKind.MATERIAL) preview.count = slot.count;
                if (slot.durability >= 0 && preview.isTool())
                    preview.durability = Math.min(preview.maxDurability, slot.durability);
                // Preview must show the mode the server will restore.
                try {
                    if (slot.mode != null && !slot.mode.isEmpty())
                        preview.mode = ToolMode.valueOf(slot.mode);
                } catch (Exception ignored) { }
                heldPouchSlot = pouchIdx;
                heldPreview = preview;
                heldRotation = 0; heldOffsetX = 0; heldOffsetY = 0;
                dragStartX = mx; dragStartY = my; dragging = false;
            } else if (hasShiftDown() && !slot.empty()
                    && !menu.craftSlots().getItem(0).isEmpty()
                    && !menu.craftSlots().getItem(1).isEmpty()
                    && !menu.craftSlots().getItem(2).isEmpty()
                    && !menu.craftSlots().getItem(3).isEmpty()) {
                notice("screen.puzzlebackpack.hint_craft_full");
            } else {
                ModNetwork.sendAction(new ActionPacket(Action.POUCH_CLICK,
                        pouchIdx, hasShiftDown() ? 1 : 0, 0, 0));
            }
            return true;
        }
        // While holding, building clicks do nothing.
        if (holding() && button == 0 && mx >= leftPos + UiLayout.RIGHT_X
                && my < topPos + UiLayout.TRAY_PANEL_Y) {
            return true;
        }
        // building slot
        int bx = leftPos + UiLayout.BUILDING_X, by = topPos + UiLayout.BUILDING_Y;
        if (button == 0 && mx >= bx - 1 && mx < bx + 17 && my >= by - 1 && my < by + 17) {
            ModNetwork.sendAction(new ActionPacket(Action.BUILDING_CLICK));
            return true;
        }
        // tray entries: right-click puzzle splits, right-click tool cycles mode
        Piece trayPiece = trayPieceAt(mx, my);
        if (trayPiece != null) {
            if (button == 1 && trayPiece.kind == PieceKind.PUZZLE) {
                if (trayPiece.effectivePuzzleShape().cellCount < 2)
                    notice("screen.puzzlebackpack.hint_split_single");
                else if (d.unlockedCount() >= Core.GRID_CELLS)
                    notice("screen.puzzlebackpack.hint_split_full");
                else
                    ModNetwork.sendAction(new ActionPacket(Action.SPLIT_PUZZLE, trayPiece.id, 0, 0, 0));
            } else if (button == 1 && trayPiece.isTool()) {
                ModNetwork.sendAction(new ActionPacket(Action.CYCLE_MODE, trayPiece.id, 0, 0, 0));
            } else if (altOrShift && button == 0 && !holding()) {
                // Puzzle pieces only recycle on a full 54/54 board;
                // intercept here instead of a silent server rejection.
                if (trayPiece.kind == PieceKind.PUZZLE
                        && (d.unlockedCount() < Core.GRID_CELLS
                                || trayPiece.effectivePuzzleShape() != PuzzleShape.DOMINO))
                    notice("screen.puzzlebackpack.hint_alt_puzzle");
                else
                    ModNetwork.sendAction(new ActionPacket(Action.PIECE_TO_POUCH, trayPiece.id, 0, 0, 0));
            } else if (button == 0 && (!holding()
                    || (heldPieceId >= 0 && heldPieceId != trayPiece.id
                            && data().byId(heldPieceId) != null
                            && data().byId(heldPieceId).kind == PieceKind.PUZZLE))) {
                // Pick up (or switch to) this tray puzzle piece.
                heldPieceId = trayPiece.id;
                heldPouchSlot = -1; heldPreview = null;
                heldRotation = trayPiece.rotation;
                heldOffsetX = 0; heldOffsetY = 0;
                dragStartX = mx; dragStartY = my; dragging = false;
            } else {
                returnHeld();
            }
            return true;
        }
        // clicking empty tray area puts the held piece back
        if (holding() && mx >= leftPos + UiLayout.RIGHT_X
                && my >= topPos + UiLayout.TRAY_PANEL_Y && my < topPos + UiLayout.TRAY_HINT_Y + 8) {
            returnHeld();
            return true;
        }
        // grid
        int[] cell = gridCellAt(mx, my);
        if (cell != null) {
            if (holding() && button == 0) {
                attemptDrop(cell);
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
                    ModNetwork.sendAction(new ActionPacket(Action.PIECE_TO_POUCH, p.id, 0, 0, 0));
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

    /**
     * Drop the held thing on a grid cell (click-to-place and
     * hold-drag release share this). Returns true when an action was
     * sent and the hand is empty; false keeps holding (a missed drop
     * never loses the piece).
     */
    private boolean attemptDrop(int[] cell) {
        BackpackData d = data();
        Piece p = heldPiece();
        if (p == null) return false;
        int tx = cell[0] - heldOffsetX, ty = cell[1] - heldOffsetY;
        if (heldPouchSlot >= 0) {
            if (d.canPlace(p, tx, ty, heldRotation) || materialMergeAt(p, tx, ty)) {
                ModNetwork.sendAction(new ActionPacket(Action.POUCH_TO_GRID,
                        heldPouchSlot, tx, ty, heldRotation));
                clearHeld();
                return true;
            }
            notice(placeFailKey(d, p, tx, ty));
            return false;
        }
        if (p.kind == PieceKind.PUZZLE) {
            // drag onto locked cells to unlock them
            if (d.canPlacePuzzle(p, tx, ty, heldRotation)) {
                ModNetwork.sendAction(new ActionPacket(Action.PLACE_PUZZLE,
                        heldPieceId, tx, ty, heldRotation));
                clearHeld();
                return true;
            }
            notice("screen.puzzlebackpack.hint_place_shape");
            return false;
        }
        if (d.canPlace(p, tx, ty, heldRotation)) {
            ModNetwork.sendAction(new ActionPacket(Action.MOVE_PIECE,
                    heldPieceId, tx, ty, heldRotation));
            clearHeld();
            return true;
        }
        // Occupied: try swapping with the piece under the cursor.
        Piece other = gridPieceAt(cell[0], cell[1]);
        if (other != null && other.id != heldPieceId && !p.inGrid) {
            // Tray/stranded pieces cannot swap (core swaps grid pieces
            // only); keep holding instead of silently dropping.
            notice("screen.puzzlebackpack.hint_swap_pouch");
        } else if (other != null && other.id != heldPieceId) {
            ModNetwork.sendAction(new ActionPacket(Action.SWAP_PIECES,
                    heldPieceId, heldRotation, other.id, 0));
            clearHeld();
            return true;
        }
        notice(placeFailKey(d, p, tx, ty));
        return false;
    }

    /** Why a drop failed, for the action-bar notice (100条#21). */
    private String placeFailKey(BackpackData d, Piece p, int tx, int ty) {
        for (int[] c : p.cellsAt(heldRotation)) {
            int gx = tx + c[0], gy = ty + c[1];
            if (gx < 0 || gy < 0 || gx >= UiLayout.GRID_COLS
                    || gy >= UiLayout.GRID_ROWS)
                return "screen.puzzlebackpack.hint_place_out";
            if (!d.isUnlocked(gx, gy))
                return "screen.puzzlebackpack.hint_place_locked";
            Piece occ = gridPieceAt(gx, gy);
            if (occ != null && occ.id != p.id)
                return "screen.puzzlebackpack.hint_place_overlap";
        }
        return "screen.puzzlebackpack.hint_swap_pouch";
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        mx = layoutX(mx); my = layoutY(my);
        if (button == 0 && holding()
                && Math.hypot(mx - dragStartX, my - dragStartY) > 4) {
            dragging = true;
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        mx = layoutX(mx); my = layoutY(my);
        if (button == 0 && dragging && holding()) {
            dragging = false;
            Piece p = heldPiece();
            int[] cell = gridCellAt(mx, my);
            // Same drop logic as click-to-place: pouch drags must send
            // POUCH_TO_GRID (this path used to send MOVE_PIECE with
            // heldPieceId -1, so hold-dragging from the pouch never
            // placed anything), material merges and swaps included.
            if (p != null && cell != null && attemptDrop(cell)) return true;
            // Released over the pouch: grid piece goes back into the
            // pouch, pouch drag cancels. Over the tray: puzzle unholds.
            // Anywhere else it stays held so a missed drop never loses it.
            if (pouchSlotAt(mx, my) >= 0
                    || (mx >= leftPos + UiLayout.RIGHT_X
                            && my >= topPos + UiLayout.TRAY_PANEL_Y
                            && my < topPos + UiLayout.TRAY_HINT_Y + 8)) {
                returnHeld();
            }
            return true;
        }
        dragging = false;
        return super.mouseReleased(mx, my, button);
    }

    /** Put the held thing back: grid piece -> pouch (tray is
     *  puzzle-only), tray puzzle / pouch drag just unholds. */
    private void returnHeld() {
        Piece p = data().byId(heldPieceId);
        if (p != null && p.kind != PieceKind.PUZZLE && p.inGrid)
            ModNetwork.sendAction(new ActionPacket(Action.PIECE_TO_POUCH, heldPieceId, 0, 0, 0));
        clearHeld();
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        mx = layoutX(mx); my = layoutY(my);
        if (delta == 0) return super.mouseScrolled(mx, my, delta);
        int tx = leftPos + UiLayout.RIGHT_X, ty = topPos + UiLayout.TRAY_Y;
        if (mx >= tx && mx < tx + UiLayout.RIGHT_W && my >= topPos + UiLayout.TRAY_PANEL_Y && my < topPos + UiLayout.TRAY_HINT_Y + 8) {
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
        if (ClientSetup.KEY_ROTATE.matches(key, scan) && holding()) {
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
        // Q drops the hovered (or held) pouch stack at the feet,
        // Shift+Q the whole stack, like vanilla inventory Q.
        if (minecraft != null && minecraft.options.keyDrop.matches(key, scan)) {
            int idx = pouchSlotAt(lastMouseX, lastMouseY);
            if (idx < 0) idx = heldPouchSlot;
            if (idx >= 0 && !data().pouch[idx].empty()) {
                ModNetwork.sendAction(new ActionPacket(
                        Action.POUCH_DROP, idx, hasShiftDown() ? 1 : 0, 0, 0));
                if (heldPouchSlot == idx) clearHeld();
                return true;
            }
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
