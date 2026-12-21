package com.dafeiyu.puzzlebackpack.client;

import com.dafeiyu.puzzlebackpack.PuzzleBackpackMod;
import com.dafeiyu.puzzlebackpack.core.Core.BackpackData;
import com.dafeiyu.puzzlebackpack.core.Core.UpgradeCard;
import com.dafeiyu.puzzlebackpack.network.ModNetwork;
import com.dafeiyu.puzzlebackpack.network.ModNetwork.Action;
import com.dafeiyu.puzzlebackpack.network.ModNetwork.ActionPacket;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

/**
 * Upgrade three-choice screen (G, video layout): dimmed background,
 * title "背包升级 Lv.X→Y", three light cards with a rarity colour bar +
 * rarity text on top, a big (48px) icon, name and a one-line short
 * summary; the full description and current value live in the hover
 * tooltip so the card face stays uncluttered. Click a card directly
 * (no select button). Bottom gold ingot x2 reroll button (pouch gold
 * count in its tooltip) and the Esc/G hint. The subtitle only shows
 * when the expansion pity has triggered or several upgrades are
 * pending; ordinary pity progress is not displayed.
 */
public class UpgradeScreen extends Screen {
    private static final int W = 372, H = 208;
    private static final int CARD_W = 116, CARD_H = 112, CARD_Y = 44;
    private static final int REROLL_W = 140;
    /** One choice per sync: blocks double-clicks eating two upgrades. */
    private boolean choiceSent = false;
    private int pendingWhenSent = -1;
    private int offerWhenSent = -1;
    private long choiceSentAtMs = 0;
    /** Offer snapshot: cards never swap mid-screen; refresh on new offer. */
    private List<UpgradeCard> snapshot = null;
    private int snapshotOffer = -1;

    private List<UpgradeCard> choices(BackpackData d) {
        // Refresh on a new offerCount AND when the server-issued
        // snapshot differs from what is on screen (e.g. the first
        // group was generated client-side before the server issued
        // its own): keying on offerCount alone kept showing the
        // wrong cards after a rejected click (自迭代第2批).
        if (snapshot == null || d.offerCount != snapshotOffer
                || (d.issuedOffer != null && !d.issuedOffer.equals(snapshot))) {
            snapshot = d.upgradeChoices();
            snapshotOffer = d.offerCount;
        }
        return snapshot;
    }

    public UpgradeScreen() {
        super(Component.translatable("screen.puzzlebackpack.upgrade"));
    }

    /** Card row centred as a group (render + click share this). */
    private static int cardX(int x, int i, int count) {
        int rowW = count * CARD_W + Math.max(0, count - 1) * 6;
        return x + (W - rowW) / 2 + i * (CARD_W + 6);
    }

    private Item icon(UpgradeCard card) {
        return switch (card) {
            case BACKPACK -> PuzzleBackpackMod.PUZZLE_PIECE.get();
            case VITALITY -> Items.GOLDEN_APPLE;
            case LOOP_SPEED, LOOP_SPEED_8 -> Items.CLOCK;
            case MIRROR -> PuzzleBackpackMod.MIRROR_SHARD.get();
            case REPAIR -> Items.ANVIL;
            case GEAR -> PuzzleBackpackMod.GEAR.get();
            case HOURGLASS -> PuzzleBackpackMod.HOURGLASS.get();
            case KILLING -> Items.WITHER_SKELETON_SKULL;
            case BLADE -> Items.IRON_SWORD;
            case MINER -> Items.IRON_PICKAXE;
            case HARVEST -> Items.IRON_AXE;
            case FRUGAL -> Items.LEATHER;
        };
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        // dimmed background, no panel behind the cards
        g.fill(0, 0, width, height, 0xB0000000);
        BackpackData d = ClientData.get();
        if (d.pendingUpgrades <= 0) { onClose(); return; }
        if (choiceSent && (d.pendingUpgrades != pendingWhenSent
                || d.offerCount != offerWhenSent
                || (d.issuedOffer != null && snapshot != null
                        && !d.issuedOffer.equals(snapshot))
                || System.currentTimeMillis() - choiceSentAtMs > 2000))
            choiceSent = false;
        // Scale the whole layout down on small windows / high GUI scale
        // so cards never slide off-screen.
        float fit = UiLayout.fitScale(width, height, W + 8, H + 8);
        List<Component> tooltip;
        if (fit < 1.0f) {
            g.pose().pushPose();
            g.pose().translate(width / 2.0f, height / 2.0f, 0);
            g.pose().scale(fit, fit, 1.0f);
            g.pose().translate(-width / 2.0f, -height / 2.0f, 0);
            int imx = (int) (width / 2.0 + (mouseX - width / 2.0) / fit);
            int imy = (int) (height / 2.0 + (mouseY - height / 2.0) / fit);
            tooltip = renderCards(g, imx, imy, d);
            g.pose().popPose();
        } else {
            tooltip = renderCards(g, mouseX, mouseY, d);
        }
        super.render(g, mouseX, mouseY, partial);
        // Tooltip last and OUTSIDE the fit-scaled pose, at the real
        // mouse position, so it stays full-size and flips on-screen
        // correctly instead of inheriting the card scaling.
        if (tooltip != null && !tooltip.isEmpty())
            g.renderComponentTooltip(font, wrapTooltip(tooltip), mouseX, mouseY);
    }

    /** Vanilla tooltips do not wrap; wrap every line to 220px. */
    private List<Component> wrapTooltip(List<Component> lines) {
        List<Component> out = new java.util.ArrayList<>();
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

    /** Draws the screen; returns the hover tooltip lines, if any. */
    private List<Component> renderCards(GuiGraphics g, int mouseX, int mouseY, BackpackData d) {
        List<Component> tooltip = null;
        int x = (width - W) / 2, y = (height - H) / 2;

        int from = Math.max(1, d.level - Math.max(1, d.pendingUpgrades));
        Component title = Component.translatable("screen.puzzlebackpack.upgrade_title", from, from + 1);
        drawFitCentered(g, title, width / 2, y + 8, W - 8, 0xFFFFFFFF);
        boolean expansionAvailable = d.unlockedCount() + d.trayPuzzleCells()
                < com.dafeiyu.puzzlebackpack.core.Core.GRID_CELLS;
        boolean pityReady = d.choicesSinceExpansion >= 2 && expansionAvailable;
        // Subtitle only when there is something to say: a triggered
        // pity and/or several pending upgrades. Ordinary pity
        // progress stays hidden to keep the header clean.
        Component subtitle = pityReady && d.pendingUpgrades > 1
                ? Component.translatable("screen.puzzlebackpack.pity_ready_pending",
                        d.pendingUpgrades)
                : pityReady
                ? Component.translatable("screen.puzzlebackpack.pity_ready")
                : d.pendingUpgrades > 1
                ? Component.translatable("screen.puzzlebackpack.pity_pending",
                        d.pendingUpgrades)
                : null;
        if (subtitle != null)
            drawFitCentered(g, subtitle, width / 2, y + 22, W - 8, 0xFFCCCCCC);

        List<UpgradeCard> choices = choices(d);
        for (int i = 0; i < choices.size(); i++) {
            UpgradeCard card = choices.get(i);
            int cx = cardX(x, i, choices.size()), cy = y + CARD_Y;
            boolean hover = mouseX >= cx && mouseX < cx + CARD_W && mouseY >= cy && mouseY < cy + CARD_H;
            // light card
            int cardBg = hover ? 0xFFF2EFE6 : 0xFFE6E1D3;
            g.fill(cx, cy, cx + CARD_W, cy + CARD_H, cardBg);
            g.fill(cx, cy, cx + CARD_W, cy + 1, UiLayout.PANEL_LIGHT);
            g.fill(cx, cy + CARD_H - 1, cx + CARD_W, cy + CARD_H, UiLayout.PANEL_DARK);
            g.fill(cx, cy, cx + 1, cy + CARD_H, UiLayout.PANEL_LIGHT);
            g.fill(cx + CARD_W - 1, cy, cx + CARD_W, cy + CARD_H, UiLayout.PANEL_DARK);
            // rarity colour bar + rarity text
            g.fill(cx + 1, cy + 1, cx + CARD_W - 1, cy + 7, card.rarity.color);
            Component rarity = Component.translatable(
                    "rarity.puzzlebackpack." + card.rarity.name().toLowerCase());
            drawFitCentered(g, rarity, cx + CARD_W / 2, cy + 10, CARD_W - 4,
                    card.rarity.textColor);
            if (hover) { // rarity outline on hover
                g.fill(cx, cy, cx + CARD_W, cy + 2, card.rarity.color);
                g.fill(cx, cy + CARD_H - 2, cx + CARD_W, cy + CARD_H, card.rarity.color);
                g.fill(cx, cy, cx + 2, cy + CARD_H, card.rarity.color);
                g.fill(cx + CARD_W - 2, cy, cx + CARD_W, cy + CARD_H, card.rarity.color);
            }
            // big icon: 48px box, cy+22 .. cy+70
            drawCardIcon(g, card, cx + CARD_W / 2, cy + 22, cardBg);

            String key = "card.puzzlebackpack." + card.name().toLowerCase();
            Component name = Component.translatable(key);
            drawFitCentered(g, name, cx + CARD_W / 2, cy + 76, CARD_W - 4, UiLayout.TEXT);
            // one short line only; detail + current value in tooltip
            drawFitCentered(g, Component.translatable(key + ".short"),
                    cx + CARD_W / 2, cy + 92, CARD_W - 8, 0xFF555555);

            if (hover) {
                tooltip = new java.util.ArrayList<>();
                tooltip.add(name);
                tooltip.add(Component.translatable(key + ".desc"));
                String current = switch (card) {
                    case LOOP_SPEED, LOOP_SPEED_8 -> "+" + d.speedBonusPercent + "%";
                    case VITALITY -> d.maxHealth() + " HP";
                    case BLADE -> "+" + d.bladeBonus;
                    case MINER -> "+" + d.minerBonus;
                    case HARVEST -> "+" + d.harvestBonus;
                    case FRUGAL -> d.frugalPercent + "%"; // save chance, as desc/short state
                    case KILLING -> d.killingStacks + "/5";
                    default -> null;
                };
                if (current != null)
                    tooltip.add(Component.translatable("card.puzzlebackpack.current", current));
                if (card == UpgradeCard.BACKPACK)
                    // Exact cells this pick grants right now (level /
                    // remaining / tail rule), not just the 4-6 range.
                    tooltip.add(Component.translatable(
                            "card.puzzlebackpack.current_cells", d.nextStageGain()));
            }
        }

        // reroll button: gold ingot icon + "x2 reroll"; the pouch
        // gold count lives in the hover tooltip, not on the button.
        int gold = d.pouchCount("minecraft:gold_ingot");
        int rw = REROLL_W, rx = width / 2 - rw / 2, ry = y + CARD_Y + CARD_H + 10;
        boolean canReroll = gold >= 2 && d.pendingUpgrades > 0;
        boolean hoverReroll = mouseX >= rx && mouseX < rx + rw && mouseY >= ry && mouseY < ry + 22;
        g.fill(rx, ry, rx + rw, ry + 22, canReroll ? (hoverReroll ? 0xFFF2EFE6 : 0xFFE6E1D3) : 0xFFA8A8A8);
        g.fill(rx, ry, rx + rw, ry + 1, UiLayout.PANEL_LIGHT);
        g.fill(rx, ry + 21, rx + rw, ry + 22, UiLayout.PANEL_DARK);
        g.renderItem(new ItemStack(Items.GOLD_INGOT), rx + 12, ry + 3);
        Component reroll = Component.literal("\u00d72 ")
                .append(Component.translatable("screen.puzzlebackpack.reroll"));
        drawFit(g, reroll, rx + 34, ry + 7, rw - 40,
                canReroll ? UiLayout.TEXT : 0xFF444444);
        if (hoverReroll)
            tooltip = List.of(Component.translatable(
                    "screen.puzzlebackpack.reroll_tooltip", gold));

        Component hint = Component.translatable("screen.puzzlebackpack.upgrade_hint",
                ClientSetup.KEY_UPGRADE.getTranslatedKeyMessage().getString());
        drawFitCentered(g, hint, width / 2, ry + 28, W - 8, 0xFFAAAAAA);
        return tooltip;
    }

    /**
     * Big 48px card icon centred at cx, top at iconY. Expansion, gear
     * and practice are drawn by hand: their borrowed vanilla item
     * textures read as lapis / a tiny iron nugget / a small clock.
     * Every other card renders its item at 3x (48px).
     */
    private void drawCardIcon(GuiGraphics g, UpgradeCard card, int cx, int iconY, int cardBg) {
        switch (card) {
            case BACKPACK -> drawPuzzlePieces(g, cx - 24, iconY);
            case GEAR -> drawGear(g, cx, iconY + 24, 22, cardBg);
            case LOOP_SPEED, LOOP_SPEED_8 -> {
                // speed lines rushing into a gear; mastery is gold
                // with one extra line so the two tiers read apart.
                boolean mastery = card == UpgradeCard.LOOP_SPEED_8;
                int line = mastery ? 0xFFF2A03D : 0xFF1A9EAD;
                int cy = iconY + 24;
                int rows = mastery ? 4 : 3;
                for (int i = 0; i < rows; i++) {
                    int ly = cy - (rows - 1) * 6 + i * 12;
                    int len = 14 + (i % 2) * 6;
                    g.fill(cx - 24, ly - 2, cx - 24 + len, ly + 2, line);
                    g.fill(cx - 24 + len, ly - 1, cx - 20 + len, ly + 1, line);
                }
                drawGear(g, cx + 8, cy, 15, cardBg);
            }
            default -> {
                g.pose().pushPose();
                g.pose().translate(cx - 24, iconY, 0);
                g.pose().scale(3.0f, 3.0f, 1.0f);
                g.renderItem(new ItemStack(icon(card)), 0, 0);
                g.pose().popPose();
            }
        }
    }

    /**
     * Several differently-shaped cyan puzzle pieces (L, corner,
     * domino-ish, single) as outlined cells filling a 48px box.
     */
    private void drawPuzzlePieces(GuiGraphics g, int x, int y) {
        int cell = 12, outline = 0xFF0B3D44;
        // {col, row, colour} per cell, grouped by piece shade
        int[][] cells = {
                {0, 0, 0xFF2EC4C6}, {0, 1, 0xFF2EC4C6}, {1, 1, 0xFF2EC4C6},
                {2, 0, 0xFF1A9EAD}, {3, 0, 0xFF1A9EAD}, {3, 1, 0xFF1A9EAD},
                {1, 2, 0xFF57D8D2}, {2, 2, 0xFF57D8D2}, {2, 3, 0xFF57D8D2},
                {0, 3, 0xFF148A9C}, {3, 3, 0xFF148A9C},
        };
        for (int[] c : cells) {
            int px = x + c[0] * cell, py = y + c[1] * cell;
            g.fill(px, py, px + cell, py + cell, outline);
            g.fill(px + 2, py + 2, px + cell - 2, py + cell - 2, c[2]);
            g.fill(px + 2, py + 2, px + cell - 2, py + 4, 0x66FFFFFF);
        }
    }

    /** Grey gear: 8 teeth + disc + centre hole, all fill-drawn. */
    private void drawGear(GuiGraphics g, int cx, int cy, int radius, int holeColor) {
        int dark = 0xFF4A4F55, grey = 0xFF9AA0A6, light = 0xFFC7CCD1;
        int tooth = Math.max(6, radius / 2);
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            int tx = cx + (int) Math.round(Math.cos(a) * (radius - tooth / 4.0));
            int ty = cy + (int) Math.round(Math.sin(a) * (radius - tooth / 4.0));
            g.fill(tx - tooth / 2, ty - tooth / 2, tx + tooth / 2, ty + tooth / 2, dark);
            g.fill(tx - tooth / 2 + 2, ty - tooth / 2 + 2,
                    tx + tooth / 2 - 2, ty + tooth / 2 - 2, grey);
        }
        fillDisc(g, cx, cy, radius - 3, dark);
        fillDisc(g, cx, cy, radius - 5, grey);
        fillDisc(g, cx, cy, radius / 2, light);
        fillDisc(g, cx, cy, Math.max(4, radius / 4), holeColor);
        g.fill(cx - 1, cy - radius + 8, cx + 1, cy - radius / 2 - 2, dark);
    }

    private void fillDisc(GuiGraphics g, int cx, int cy, int r, int color) {
        for (int dy = -r; dy <= r; dy++) {
            int dx = (int) Math.floor(Math.sqrt((double) r * r - dy * dy));
            g.fill(cx - dx, cy + dy, cx + dx + 1, cy + dy + 1, color);
        }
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
        drawFit(g, text, cx - Math.min(font.width(text), maxW) / 2, y, maxW, color);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0 || choiceSent) return super.mouseClicked(mx, my, button);
        float fit = UiLayout.fitScale(width, height, W + 8, H + 8);
        if (fit < 1.0f) {
            mx = width / 2.0 + (mx - width / 2.0) / fit;
            my = height / 2.0 + (my - height / 2.0) / fit;
        }
        BackpackData d = ClientData.get();
        int x = (width - W) / 2, y = (height - H) / 2;
        if (d.pendingUpgrades <= 0) { onClose(); return true; }
        List<UpgradeCard> choices = choices(d);
        for (int i = 0; i < choices.size(); i++) {
            int cx = cardX(x, i, choices.size()), cy = y + CARD_Y;
            if (mx >= cx && mx < cx + CARD_W && my >= cy && my < cy + CARD_H) {
                ModNetwork.sendAction(new ActionPacket(Action.CHOOSE_UPGRADE, choices.get(i).ordinal(), 0, 0, 0));
                choiceSent = true;
                choiceSentAtMs = System.currentTimeMillis();
                pendingWhenSent = d.pendingUpgrades;
                offerWhenSent = d.offerCount;
                // Stay open until the server confirms (pending hits 0
                // in render); a rejected choice must not eat the screen.
                return true;
            }
        }
        int rw = REROLL_W, rx = width / 2 - rw / 2, ry = y + CARD_Y + CARD_H + 10;
        if (mx >= rx && mx < rx + rw && my >= ry && my < ry + 22) {
            if (d.pouchCount("minecraft:gold_ingot") < 2) return true; // grey: no packet
            ModNetwork.sendAction(new ActionPacket(Action.REROLL));
            choiceSent = true;
            choiceSentAtMs = System.currentTimeMillis();
            pendingWhenSent = d.pendingUpgrades;
            offerWhenSent = d.offerCount;
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        // Hint says Esc/G: G defers the choice just like Esc.
        if (ClientSetup.KEY_UPGRADE.matches(key, scan)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
