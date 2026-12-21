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
 * title "背包升级 Lv.X→Y / 选择一项奖励", three light cards with a rarity
 * colour bar + rarity text on top, big icon, name and one-line
 * description, click a card directly (no select button). Bottom gold
 * ingot x2 reroll button and the Esc/G hint. The subtitle shows the
 * expansion pity progress (supplement design: two offers without
 * expansion guarantee it in the next).
 */
public class UpgradeScreen extends Screen {
    private static final int W = 372, H = 232;
    private static final int CARD_W = 116, CARD_H = 146, CARD_Y = 44;
    /** One choice per sync: blocks double-clicks eating two upgrades. */
    private boolean choiceSent = false;
    private int pendingWhenSent = -1;
    private int offerWhenSent = -1;
    private long choiceSentAtMs = 0;
    /** Offer snapshot: cards never swap mid-screen; refresh on new offer. */
    private List<UpgradeCard> snapshot = null;
    private int snapshotOffer = -1;

    private List<UpgradeCard> choices(BackpackData d) {
        if (snapshot == null || d.offerCount != snapshotOffer) {
            snapshot = d.upgradeChoices();
            snapshotOffer = d.offerCount;
        }
        return snapshot;
    }

    public UpgradeScreen() {
        super(Component.translatable("screen.puzzlebackpack.upgrade"));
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
                || System.currentTimeMillis() - choiceSentAtMs > 2000))
            choiceSent = false;
        // Scale the whole layout down on small windows / high GUI scale
        // so cards never slide off-screen.
        float fit = Math.min(1.0f, Math.min((float) width / (W + 8), (float) height / (H + 8)));
        if (fit < 1.0f) {
            g.pose().pushPose();
            g.pose().translate(width / 2.0f, height / 2.0f, 0);
            g.pose().scale(fit, fit, 1.0f);
            g.pose().translate(-width / 2.0f, -height / 2.0f, 0);
            int imx = (int) (width / 2.0 + (mouseX - width / 2.0) / fit);
            int imy = (int) (height / 2.0 + (mouseY - height / 2.0) / fit);
            renderCards(g, imx, imy, d);
            g.pose().popPose();
            super.render(g, mouseX, mouseY, partial);
            return;
        }
        renderCards(g, mouseX, mouseY, d);
        super.render(g, mouseX, mouseY, partial);
    }

    private void renderCards(GuiGraphics g, int mouseX, int mouseY, BackpackData d) {
        int x = (width - W) / 2, y = (height - H) / 2;

        int from = Math.max(1, d.level - Math.max(1, d.pendingUpgrades));
        Component title = Component.translatable("screen.puzzlebackpack.upgrade_title", from, from + 1);
        drawFitCentered(g, title, width / 2, y + 8, W - 8, 0xFFFFFFFF);
        boolean expansionAvailable = d.unlockedCount() + d.trayPuzzleCells()
                < com.dafeiyu.puzzlebackpack.core.Core.GRID_CELLS;
        boolean pityReady = d.choicesSinceExpansion >= 2 && expansionAvailable;
        // Pending count and a triggered pity must both show; neither
        // may overwrite the other.
        Component subtitle = pityReady && d.pendingUpgrades > 1
                ? Component.translatable("screen.puzzlebackpack.pity_ready_pending",
                        d.pendingUpgrades)
                : pityReady
                ? Component.translatable("screen.puzzlebackpack.pity_ready")
                : d.pendingUpgrades > 1
                ? Component.translatable("screen.puzzlebackpack.pity_pending",
                        d.pendingUpgrades, d.choicesSinceExpansion)
                : Component.translatable("screen.puzzlebackpack.pity", d.choicesSinceExpansion);
        drawFitCentered(g, subtitle, width / 2, y + 22, W - 8, 0xFFCCCCCC);

        List<UpgradeCard> choices = choices(d);
        for (int i = 0; i < choices.size(); i++) {
            UpgradeCard card = choices.get(i);
            int cx = x + 6 + i * (CARD_W + 6), cy = y + CARD_Y;
            boolean hover = mouseX >= cx && mouseX < cx + CARD_W && mouseY >= cy && mouseY < cy + CARD_H;
            // light card
            g.fill(cx, cy, cx + CARD_W, cy + CARD_H, hover ? 0xFFF2EFE6 : 0xFFE6E1D3);
            g.fill(cx, cy, cx + CARD_W, cy + 1, UiLayout.PANEL_LIGHT);
            g.fill(cx, cy + CARD_H - 1, cx + CARD_W, cy + CARD_H, UiLayout.PANEL_DARK);
            g.fill(cx, cy, cx + 1, cy + CARD_H, UiLayout.PANEL_LIGHT);
            g.fill(cx + CARD_W - 1, cy, cx + CARD_W, cy + CARD_H, UiLayout.PANEL_DARK);
            // rarity colour bar + rarity text
            g.fill(cx + 1, cy + 1, cx + CARD_W - 1, cy + 7, card.rarity.color);
            Component rarity = Component.translatable(
                    "rarity.puzzlebackpack." + card.rarity.name().toLowerCase());
            drawFitCentered(g, rarity, cx + CARD_W / 2, cy + 10, CARD_W - 4,
                    card.rarity.color);
            // big icon (2x)
            g.pose().pushPose();
            g.pose().translate(cx + CARD_W / 2 - 16, cy + 24, 0);
            g.pose().scale(2.0f, 2.0f, 1.0f);
            g.renderItem(new ItemStack(icon(card)), 0, 0);
            g.pose().popPose();

            Component name = Component.translatable("card.puzzlebackpack." + card.name().toLowerCase());
            drawFitCentered(g, name, cx + CARD_W / 2, cy + 64, CARD_W - 4, UiLayout.TEXT);
            Component desc = Component.translatable("card.puzzlebackpack." + card.name().toLowerCase() + ".desc");
            String current = switch (card) {
                case LOOP_SPEED, LOOP_SPEED_8 -> "+" + d.speedBonusPercent + "%";
                case VITALITY -> d.maxHealth() + " HP";
                case BLADE -> "+" + d.bladeBonus;
                case MINER -> "+" + d.minerBonus;
                case HARVEST -> "+" + d.harvestBonus;
                case FRUGAL -> "-" + d.frugalPercent + "%";
                case KILLING -> d.killingStacks + "/5";
                default -> null;
            };
            if (current != null)
                desc = desc.copy().append(" ")
                        .append(Component.translatable("card.puzzlebackpack.current", current));
            drawDesc(g, desc, cx, cy);
        }

        // reroll button: gold ingot x2
        int gold = d.pouchCount("minecraft:gold_ingot");
        int rw = 150, rx = width / 2 - rw / 2, ry = y + CARD_Y + CARD_H + 10;
        boolean canReroll = gold >= 2 && d.pendingUpgrades > 0;
        boolean hoverReroll = mouseX >= rx && mouseX < rx + rw && mouseY >= ry && mouseY < ry + 22;
        g.fill(rx, ry, rx + rw, ry + 22, canReroll ? (hoverReroll ? 0xFFF2EFE6 : 0xFFE6E1D3) : 0xFF8A8A8A);
        g.fill(rx, ry, rx + rw, ry + 1, UiLayout.PANEL_LIGHT);
        g.fill(rx, ry + 21, rx + rw, ry + 22, UiLayout.PANEL_DARK);
        g.renderItem(new ItemStack(Items.GOLD_INGOT), rx + 10, ry + 3);
        Component reroll = Component.translatable("screen.puzzlebackpack.reroll", gold);
        drawFit(g, reroll, rx + 32, ry + 7, rw - 36,
                canReroll ? UiLayout.TEXT : 0xFF555555);

        Component hint = Component.translatable("screen.puzzlebackpack.upgrade_hint",
                ClientSetup.KEY_UPGRADE.getTranslatedKeyMessage().getString());
        drawFitCentered(g, hint, width / 2, ry + 28, W - 8, 0xFFAAAAAA);
    }

    /**
     * Card description: never silently truncate. Long locales (English
     * gear/backpack run 7-9 lines at full size) shrink until every
     * line fits the 58px description area.
     */
    private void drawDesc(GuiGraphics g, Component desc, int cx, int cy) {
        float scale = 1.0f;
        java.util.List<net.minecraft.util.FormattedCharSequence> lines;
        while (true) {
            lines = font.split(desc, (int) ((CARD_W - 14) / scale));
            if (lines.size() * 10 * scale <= 58 || scale <= 0.5f) break;
            scale -= 0.05f;
        }
        g.pose().pushPose();
        g.pose().translate(cx + CARD_W / 2.0f, cy + 80, 0);
        g.pose().scale(scale, scale, 1.0f);
        int ly = 0;
        for (var line : lines) {
            g.drawString(font, line, -font.width(line) / 2, ly, 0xFF555555, false);
            ly += 10;
        }
        g.pose().popPose();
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
        float fit = Math.min(1.0f, Math.min((float) width / (W + 8), (float) height / (H + 8)));
        if (fit < 1.0f) {
            mx = width / 2.0 + (mx - width / 2.0) / fit;
            my = height / 2.0 + (my - height / 2.0) / fit;
        }
        BackpackData d = ClientData.get();
        int x = (width - W) / 2, y = (height - H) / 2;
        if (d.pendingUpgrades <= 0) { onClose(); return true; }
        List<UpgradeCard> choices = choices(d);
        for (int i = 0; i < choices.size(); i++) {
            int cx = x + 6 + i * (CARD_W + 6), cy = y + CARD_Y;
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
        int rw = 150, rx = width / 2 - rw / 2, ry = y + CARD_Y + CARD_H + 10;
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
