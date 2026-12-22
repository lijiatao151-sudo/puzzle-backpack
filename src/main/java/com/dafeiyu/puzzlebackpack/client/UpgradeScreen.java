package com.dafeiyu.puzzlebackpack.client;

import com.dafeiyu.puzzlebackpack.PuzzleBackpackMod;
import com.dafeiyu.puzzlebackpack.core.Core.BackpackData;
import com.dafeiyu.puzzlebackpack.core.Core.Rarity;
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
 * Upgrade three-choice screen (G), styled after the video frame the
 * user supplied: dimmed background, green "Lv.X -> Y" line, big white
 * title with sparkle ornaments, gold "choose a reward" line, three
 * vertical DARK cards tinted by rarity (epic = deep purple) with a
 * glowing border, corner ornaments, rarity text between rules, a big
 * haloed pixel icon, name, one-line summary and a select button at
 * the card foot. Clicking the card or its button (or pressing 1/2/3)
 * chooses; hover lifts the card and brightens its border. The full
 * description and current value live in the hover tooltip. Bottom:
 * gold ingot x2 reroll bar and the Esc/G hint.
 */
public class UpgradeScreen extends Screen {
    private static final int W = UiLayout.UP_W, H = UiLayout.UP_H;
    private static final int CARD_W = UiLayout.UP_CARD_W, CARD_H = UiLayout.UP_CARD_H;
    private static final int CARD_Y = UiLayout.UP_CARD_Y;
    /** One choice per sync: blocks double-clicks eating two upgrades. */
    private boolean choiceSent = false;
    private int pendingWhenSent = -1;
    private int offerWhenSent = -1;
    private long choiceSentAtMs = 0;
    /** Offer snapshot: cards never swap mid-screen; refresh on new offer. */
    private List<UpgradeCard> snapshot = null;
    private int snapshotOffer = -1;

    private List<UpgradeCard> choices(BackpackData d) {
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

    private static int cardX(int x, int i, int count) {
        return x + UiLayout.upgradeCardX(i, count);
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
            case MAGNET -> Items.IRON_INGOT;
            case SWIFT -> Items.FEATHER;
        };
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        g.fill(0, 0, width, height, 0xC0000000);
        BackpackData d = ClientData.get();
        if (d.pendingUpgrades <= 0) { onClose(); return; }
        if (choiceSent && (d.pendingUpgrades != pendingWhenSent
                || d.offerCount != offerWhenSent
                || (d.issuedOffer != null && snapshot != null
                        && !d.issuedOffer.equals(snapshot))
                || System.currentTimeMillis() - choiceSentAtMs > 2000))
            choiceSent = false;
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
        if (tooltip != null && !tooltip.isEmpty())
            g.renderComponentTooltip(font, wrapTooltip(tooltip), mouseX, mouseY);
    }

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

    private List<Component> renderCards(GuiGraphics g, int mouseX, int mouseY, BackpackData d) {
        List<Component> tooltip = null;
        int x = (width - W) / 2, y = (height - H) / 2;
        int cxMid = width / 2;

        // Header (video frame): green Lv line, big white title with
        // sparkles, gold pick line.
        int from = Math.max(1, d.level - Math.max(1, d.pendingUpgrades));
        drawFitCentered(g, Component.translatable(
                        "screen.puzzlebackpack.upgrade_level", from, from + 1),
                cxMid, y + 2, W - 8, 0xFF6FEF8B);
        Component title = Component.translatable("screen.puzzlebackpack.upgrade");
        drawScaledCentered(g, title, cxMid, y + 13, 1.9f, W - 60, 0xFFFFFFFF);
        int titleHalf = (int) (font.width(title) * 1.9f / 2);
        drawSparkle(g, cxMid - titleHalf - 18, y + 24, 0xFFFFD75E);
        drawSparkle(g, cxMid + titleHalf + 18, y + 24, 0xFFFFD75E);
        drawSparkle(g, cxMid - titleHalf - 30, y + 32, 0xFFB8A86A);
        drawSparkle(g, cxMid + titleHalf + 30, y + 32, 0xFFB8A86A);
        drawFitCentered(g, Component.translatable("screen.puzzlebackpack.upgrade_pick"),
                cxMid, y + 36, W - 8, 0xFFFFD75E);
        // Pity / pending note stays a small line above the cards.
        boolean expansionAvailable = d.unlockedCount() + d.trayPuzzleCells()
                < com.dafeiyu.puzzlebackpack.core.Core.GRID_CELLS;
        boolean pityReady = d.choicesSinceExpansion >= d.pityThreshold && expansionAvailable;
        Component subtitle = pityReady && d.pendingUpgrades > 1
                ? Component.translatable("screen.puzzlebackpack.pity_ready_pending", d.pendingUpgrades)
                : pityReady ? Component.translatable("screen.puzzlebackpack.pity_ready")
                : d.pendingUpgrades > 1
                ? Component.translatable("screen.puzzlebackpack.pity_pending", d.pendingUpgrades)
                : null;
        if (subtitle != null)
            drawFitCentered(g, subtitle, cxMid, y + 47, W - 8, 0xFF9AD1FF);

        List<UpgradeCard> choices = choices(d);
        for (int i = 0; i < choices.size(); i++) {
            UpgradeCard card = choices.get(i);
            int cx = cardX(x, i, choices.size()), cy = y + CARD_Y;
            boolean hover = mouseX >= cx && mouseX < cx + CARD_W
                    && mouseY >= cy && mouseY < cy + CARD_H;
            if (hover) cy -= 3; // lift on hover
            drawCard(g, card, cx, cy, hover, mouseX, mouseY);

            if (hover) {
                String key = "card.puzzlebackpack." + card.name().toLowerCase();
                tooltip = new java.util.ArrayList<>();
                tooltip.add(Component.translatable(key));
                tooltip.add(Component.translatable(key + ".desc"));
                String current = switch (card) {
                    case LOOP_SPEED, LOOP_SPEED_8 -> "+" + d.speedBonusPercent + "%";
                    case VITALITY -> d.maxHealth() + " HP";
                    case BLADE -> "+" + d.bladeBonus;
                    case MINER -> "+" + d.minerBonus;
                    case HARVEST -> "+" + d.harvestBonus;
                    case FRUGAL -> d.frugalPercent + "%";
                    case KILLING -> d.killingStacks + "/5";
                    case MAGNET -> d.magnetStacks + "/5";
                    case SWIFT -> d.swiftStacks + "/5";
                    default -> null;
                };
                if (current != null)
                    tooltip.add(Component.translatable("card.puzzlebackpack.current", current));
                if (card == UpgradeCard.BACKPACK)
                    tooltip.add(Component.translatable(
                            "card.puzzlebackpack.current_cells", d.nextStageGain()));
            }
        }

        // Reroll bar: gold ingot x2 + label, dark like the frame.
        int gold = d.pouchCount("minecraft:gold_ingot");
        int rw = UiLayout.UP_REROLL_W, rx = cxMid - rw / 2, ry = y + UiLayout.UP_REROLL_Y;
        boolean canReroll = gold >= d.rerollGoldCost && d.pendingUpgrades > 0;
        boolean hoverReroll = mouseX >= rx && mouseX < rx + rw
                && mouseY >= ry && mouseY < ry + UiLayout.UP_REROLL_H;
        g.fillGradient(rx, ry, rx + rw, ry + UiLayout.UP_REROLL_H,
                canReroll ? 0xFF4A4A52 : 0xFF333338, 0xFF232328);
        border(g, rx, ry, rw, UiLayout.UP_REROLL_H,
                hoverReroll && canReroll ? 0xFFFFD75E : 0xFF8A8A96);
        // Shortage shown on the bar itself, not only in the tooltip
        // (100条#42): how much gold is missing and where it lives.
        Component reroll = gold >= d.rerollGoldCost
                ? Component.literal("\u00d7" + d.rerollGoldCost + " ").append(
                        Component.translatable("screen.puzzlebackpack.reroll"))
                : Component.translatable(
                        "screen.puzzlebackpack.reroll_need", d.rerollGoldCost - gold);
        int textW = Math.min(font.width(reroll), rw - 44);
        int iconX = cxMid - (textW + 22) / 2;
        g.renderItem(new ItemStack(Items.GOLD_INGOT), iconX, ry + 3);
        drawFit(g, reroll, iconX + 22, ry + 7, rw - 44,
                canReroll ? 0xFFFFFFFF : 0xFF9A9AA2);
        if (hoverReroll)
            tooltip = List.of(Component.translatable(
                    "screen.puzzlebackpack.reroll_tooltip", gold));

        Component hint = Component.translatable("screen.puzzlebackpack.upgrade_hint",
                ClientSetup.KEY_UPGRADE.getTranslatedKeyMessage().getString());
        drawFitCentered(g, hint, cxMid, y + UiLayout.UP_HINT_Y, W - 8, 0xFFAAAAAA);
        return tooltip;
    }

    /** One dark rarity-tinted card with glowing border and select button. */
    private void drawCard(GuiGraphics g, UpgradeCard card, int cx, int cy,
                          boolean hover, int mouseX, int mouseY) {
        Rarity r = card.rarity;
        int border = UiLayout.upgradeCardBorder(r);
        int glow = UiLayout.upgradeCardGlow(r);
        if (hover) { // outer glow halo
            for (int i = 3; i >= 1; i--)
                border(g, cx - i, cy - i, CARD_W + 2 * i, CARD_H + 2 * i,
                        (0x22 << 24) | (glow & 0xFFFFFF));
        }
        g.fillGradient(cx, cy, cx + CARD_W, cy + CARD_H,
                UiLayout.upgradeCardBgTop(r), UiLayout.upgradeCardBgBottom(r));
        border(g, cx, cy, CARD_W, CARD_H, hover ? glow : border);
        border(g, cx + 3, cy + 3, CARD_W - 6, CARD_H - 6,
                (0x55 << 24) | (border & 0xFFFFFF));
        // corner ornaments: small diamonds
        for (int[] c : new int[][]{{cx + 5, cy + 5}, {cx + CARD_W - 6, cy + 5},
                {cx + 5, cy + CARD_H - 6}, {cx + CARD_W - 6, cy + CARD_H - 6}})
            drawDiamond(g, c[0], c[1], hover ? glow : border);

        // rarity text between two rules
        Component rarity = Component.translatable(
                "rarity.puzzlebackpack." + r.name().toLowerCase());
        int rw2 = font.width(rarity);
        int midX = cx + CARD_W / 2;
        g.fill(cx + 14, cy + 14, midX - rw2 / 2 - 6, cy + 15,
                (0xAA << 24) | (border & 0xFFFFFF));
        g.fill(midX + rw2 / 2 + 6, cy + 14, cx + CARD_W - 14, cy + 15,
                (0xAA << 24) | (border & 0xFFFFFF));
        drawFitCentered(g, rarity, midX, cy + 10, CARD_W - 8,
                UiLayout.upgradeRarityText(r));

        // halo + sparkles behind the big icon
        int iconCy = cy + UiLayout.UP_ICON_CY;
        for (int rad = 34; rad >= 18; rad -= 8)
            fillDisc(g, midX, iconCy, rad, ((0x14 + (34 - rad)) << 24) | (glow & 0xFFFFFF));
        int[][] sparks = {{-44, -22}, {42, -28}, {-50, 8}, {48, 14}, {-36, 30}, {38, 32}};
        for (int i = 0; i < sparks.length; i++)
            drawSparkle(g, midX + sparks[i][0], iconCy + sparks[i][1],
                    i % 2 == 0 ? 0xFFFFFFFF : glow);
        drawCardIcon(g, card, midX, iconCy);

        String key = "card.puzzlebackpack." + card.name().toLowerCase();
        drawFitCentered(g, Component.translatable(key), midX,
                cy + UiLayout.UP_NAME_Y, CARD_W - 8, 0xFFFFFFFF);
        drawFitCentered(g, Component.translatable(key + ".short"), midX,
                cy + UiLayout.UP_SHORT_Y, CARD_W - 10, 0xFFD8D8E2);

        // select button at the card foot
        int bx = cx + UiLayout.UP_BTN_INSET, bw = CARD_W - 2 * UiLayout.UP_BTN_INSET;
        int by = cy + UiLayout.UP_BTN_Y;
        boolean hoverBtn = hover && mouseY >= by && mouseY < by + UiLayout.UP_BTN_H;
        g.fillGradient(bx, by, bx + bw, by + UiLayout.UP_BTN_H,
                hoverBtn ? UiLayout.upgradeCardBgTop(r) : 0xFF5A5A62,
                hoverBtn ? UiLayout.upgradeCardBgBottom(r) : 0xFF3A3A40);
        border(g, bx, by, bw, UiLayout.UP_BTN_H, hoverBtn ? glow : 0xFF9A9AA6);
        drawFitCentered(g, Component.translatable("screen.puzzlebackpack.select"),
                midX, by + 6, bw - 6, 0xFFFFFFFF);
    }

    private void border(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x, y, x + w, y + 1, color);
        g.fill(x, y + h - 1, x + w, y + h, color);
        g.fill(x, y, x + 1, y + h, color);
        g.fill(x + w - 1, y, x + w, y + h, color);
    }

    private void drawDiamond(GuiGraphics g, int cx, int cy, int color) {
        g.fill(cx, cy - 2, cx + 1, cy + 3, color);
        g.fill(cx - 2, cy, cx + 3, cy + 1, color);
        g.fill(cx - 1, cy - 1, cx + 2, cy + 2, color);
    }

    private void drawSparkle(GuiGraphics g, int cx, int cy, int color) {
        g.fill(cx, cy - 3, cx + 1, cy + 4, color);
        g.fill(cx - 3, cy, cx + 4, cy + 1, color);
    }

    /** Big icon centred at (cx, cy); frame icons drawn by hand. */
    private void drawCardIcon(GuiGraphics g, UpgradeCard card, int cx, int cy) {
        switch (card) {
            case BACKPACK -> drawPuzzlePieces(g, cx - 24, cy - 24);
            case GEAR -> drawGear(g, cx, cy, 24, 0xFFFFC93C, 0xFFB97A12, 0xFFFFE08A);
            case HOURGLASS -> drawHourglass(g, cx, cy);
            case MIRROR -> drawMirrorShard(g, cx, cy);
            case LOOP_SPEED, LOOP_SPEED_8 -> {
                boolean mastery = card == UpgradeCard.LOOP_SPEED_8;
                int line = mastery ? 0xFFF2A03D : 0xFF35C4D9;
                int rows = mastery ? 4 : 3;
                for (int i = 0; i < rows; i++) {
                    int ly = cy - (rows - 1) * 6 + i * 12;
                    int len = 14 + (i % 2) * 6;
                    g.fill(cx - 26, ly - 2, cx - 26 + len, ly + 2, line);
                    g.fill(cx - 26 + len, ly - 1, cx - 22 + len, ly + 1, line);
                }
                drawGear(g, cx + 9, cy, 16, 0xFFC7CCD1, 0xFF6A7076, 0xFFFFFFFF);
            }
            default -> {
                g.pose().pushPose();
                g.pose().translate(cx - 24, cy - 24, 0);
                g.pose().scale(3.0f, 3.0f, 1.0f);
                g.renderItem(new ItemStack(icon(card)), 0, 0);
                g.pose().popPose();
            }
        }
    }

    private void drawPuzzlePieces(GuiGraphics g, int x, int y) {
        int cell = 12, outline = 0xFF0B3D44;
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

    /** Gear: 8 teeth + disc + centre hole, caller picks the metal. */
    private void drawGear(GuiGraphics g, int cx, int cy, int radius,
                          int main, int dark, int light) {
        int tooth = Math.max(6, radius / 2);
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            int tx = cx + (int) Math.round(Math.cos(a) * (radius - tooth / 4.0));
            int ty = cy + (int) Math.round(Math.sin(a) * (radius - tooth / 4.0));
            g.fill(tx - tooth / 2, ty - tooth / 2, tx + tooth / 2, ty + tooth / 2, dark);
            g.fill(tx - tooth / 2 + 2, ty - tooth / 2 + 2,
                    tx + tooth / 2 - 2, ty + tooth / 2 - 2, main);
        }
        fillDisc(g, cx, cy, radius - 3, dark);
        fillDisc(g, cx, cy, radius - 5, main);
        fillDisc(g, cx, cy, radius / 2, light);
        fillDisc(g, cx, cy, Math.max(4, radius / 4), 0xFF2A1A3E);
        g.fill(cx - 1, cy - radius + 8, cx + 1, cy - radius / 2 - 2, dark);
    }

    /** Gold-framed hourglass with blue sand, like the frame. */
    private void drawHourglass(GuiGraphics g, int cx, int cy) {
        int gold = 0xFFF2A03D, dark = 0xFF8A5410, sand = 0xFF35C4D9, deep = 0xFF7B2CBF;
        g.fill(cx - 18, cy - 26, cx + 18, cy - 20, dark);
        g.fill(cx - 18, cy - 26, cx + 18, cy - 23, gold);
        g.fill(cx - 18, cy + 20, cx + 18, cy + 26, dark);
        g.fill(cx - 18, cy + 20, cx + 18, cy + 23, gold);
        g.fill(cx - 16, cy - 20, cx - 12, cy + 20, gold);
        g.fill(cx + 12, cy - 20, cx + 16, cy + 20, gold);
        // glass bulbs: wide at the caps, pinched in the middle
        for (int dy = -18; dy < 18; dy++) {
            int half = 3 + (int) (9 * Math.abs(dy) / 18.0);
            g.fill(cx - half, cy + dy, cx + half, cy + dy + 1, 0xFF1A2438);
        }
        for (int dy = -16; dy < -4; dy++) { // top sand
            int half = Math.max(1, 2 + (int) (8 * Math.abs(dy) / 18.0) - 2);
            g.fill(cx - half, cy + dy, cx + half, cy + dy + 1, sand);
        }
        g.fill(cx - 1, cy - 4, cx + 1, cy + 8, sand); // falling stream
        for (int dy = 8; dy < 18; dy++) { // bottom pile, purple tint
            int half = Math.max(1, (dy - 6) / 2);
            g.fill(cx - half, cy + dy, cx + half, cy + dy + 1, dy > 14 ? deep : sand);
        }
    }

    /** Colourful feather-like mirror shard, diagonal like the frame. */
    private void drawMirrorShard(GuiGraphics g, int cx, int cy) {
        // diagonal blade from bottom-left tip to top-right, rainbow bands
        int[] bands = {0xFFFFD75E, 0xFF7BE382, 0xFF35C4D9, 0xFF6FB1FF, 0xFFC99AFF};
        for (int i = 0; i < 40; i++) {
            int px = cx - 20 + i;
            int py = cy + 20 - i;
            int half = i < 6 ? i : i > 32 ? 40 - i : 7;
            int color = bands[Math.min(bands.length - 1, i * bands.length / 40)];
            g.fill(px, py - half, px + 2, py + half / 2, color);
            g.fill(px, py - half, px + 2, py - half + 2, 0xFFFFFFFF);
        }
        g.fill(cx - 24, cy + 22, cx - 14, cy + 25, 0xFFB97A12); // quill tip
    }

    private void fillDisc(GuiGraphics g, int cx, int cy, int r, int color) {
        for (int dy = -r; dy <= r; dy++) {
            int dx = (int) Math.floor(Math.sqrt((double) r * r - dy * dy));
            g.fill(cx - dx, cy + dy, cx + dx + 1, cy + dy + 1, color);
        }
    }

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

    private void drawScaledCentered(GuiGraphics g, Component text, int cx, int y,
                                    float scale, int maxW, int color) {
        float s = Math.min(scale, (float) maxW / Math.max(1, font.width(text)));
        g.pose().pushPose();
        g.pose().translate(cx, y, 0);
        g.pose().scale(s, s, 1.0f);
        g.drawString(font, text, -font.width(text) / 2, 0, color, false);
        g.pose().popPose();
    }

    private boolean sendChoice(int index, BackpackData d) {
        List<UpgradeCard> choices = choices(d);
        if (choiceSent || index < 0 || index >= choices.size()) return false;
        ModNetwork.sendAction(new ActionPacket(
                Action.CHOOSE_UPGRADE, choices.get(index).ordinal(), 0, 0, 0));
        choiceSent = true;
        choiceSentAtMs = System.currentTimeMillis();
        pendingWhenSent = d.pendingUpgrades;
        offerWhenSent = d.offerCount;
        return true;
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
            // card body and its select button both choose
            if (mx >= cx && mx < cx + CARD_W && my >= cy - 3 && my < cy + CARD_H)
                return sendChoice(i, d);
        }
        int rw = UiLayout.UP_REROLL_W, rx = width / 2 - rw / 2, ry = y + UiLayout.UP_REROLL_Y;
        if (mx >= rx && mx < rx + rw && my >= ry && my < ry + UiLayout.UP_REROLL_H) {
            if (d.pouchCount("minecraft:gold_ingot") < d.rerollGoldCost) return true;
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
        if (ClientSetup.KEY_UPGRADE.matches(key, scan)) {
            onClose();
            return true;
        }
        // 1/2/3 (and numpad) pick a card, same guards as clicking.
        int index = switch (key) {
            case 49, 321 -> 0;
            case 50, 322 -> 1;
            case 51, 323 -> 2;
            default -> -1;
        };
        if (index >= 0 && !choiceSent) {
            BackpackData d = ClientData.get();
            if (d.pendingUpgrades > 0 && sendChoice(index, d)) return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
