package com.dafeiyu.puzzlebackpack.client;

import com.dafeiyu.puzzlebackpack.PuzzleBackpackMod;
import com.dafeiyu.puzzlebackpack.core.Core.BackpackData;
import com.dafeiyu.puzzlebackpack.core.Core.Piece;
import com.dafeiyu.puzzlebackpack.core.Core.PieceKind;
import com.dafeiyu.puzzlebackpack.core.Core.ToolMode;
import com.dafeiyu.puzzlebackpack.network.ModNetwork;
import com.dafeiyu.puzzlebackpack.network.ModNetwork.Action;
import com.dafeiyu.puzzlebackpack.network.ModNetwork.ActionPacket;
import com.dafeiyu.puzzlebackpack.util.PieceItems;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * Client wiring: E opens the puzzle backpack (vanilla inventory screen is
 * intercepted), G opens upgrade choices, B toggles building placement,
 * F swaps offhand with the pouch (vanilla main/offhand swap is pre-empted
 * because there is no usable hotbar). The vanilla hotbar is hidden while
 * health/hunger/experience stay. HUD: puzzle XP bar plus a dark
 * bottom-right panel (loop speed, per-tool mode/cooldown/durability,
 * puzzle count, pending rewards). AUTO swords orbit the player as a
 * rendered item model (approximation of the video's flying tools; other
 * tools have no orbit model).
 */
public final class ClientSetup {
    public static final KeyMapping KEY_BACKPACK = new KeyMapping(
            "key.puzzlebackpack.backpack", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_E,
            "key.categories.puzzlebackpack");
    public static final KeyMapping KEY_UPGRADE = new KeyMapping(
            "key.puzzlebackpack.upgrade", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G,
            "key.categories.puzzlebackpack");
    public static final KeyMapping KEY_BUILDING = new KeyMapping(
            "key.puzzlebackpack.building", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_B,
            "key.categories.puzzlebackpack");
    public static final KeyMapping KEY_ROTATE = new KeyMapping(
            "key.puzzlebackpack.rotate", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R,
            "key.categories.puzzlebackpack");

    private ClientSetup() {}

    public static void init() {
        var modBus = FMLJavaModLoadingContext.get().getModEventBus();
        modBus.addListener(ClientSetup::clientSetup);
        modBus.addListener(ClientSetup::registerKeys);
        modBus.addListener(ClientSetup::registerOverlays);
        MinecraftForge.EVENT_BUS.register(new ClientSetup());
    }

    private static void clientSetup(FMLClientSetupEvent e) {
        e.enqueueWork(() -> net.minecraft.client.gui.screens.MenuScreens.register(
                PuzzleBackpackMod.BACKPACK_MENU.get(), BackpackScreen::new));
    }

    private static void registerKeys(RegisterKeyMappingsEvent e) {
        e.register(KEY_BACKPACK);
        e.register(KEY_UPGRADE);
        e.register(KEY_BUILDING);
        e.register(KEY_ROTATE);
    }

    private static void registerOverlays(RegisterGuiOverlaysEvent e) {
        e.registerAbove(VanillaGuiOverlay.EXPERIENCE_BAR.id(),
                "puzzle_hud",
                (gui, g, partial, screenW, screenH) -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.player == null || mc.player.isCreative() || mc.player.isSpectator()) return;
                    BackpackData d = ClientData.get();
                    if (!d.initialized) return;

                    // puzzle XP bar above the vanilla experience bar
                    int barW = 182;
                    int x = screenW / 2 - barW / 2;
                    int y = screenH - 29 - 8;
                    g.fill(x, y, x + barW, y + 3, 0xAA373737);
                    int need = Math.max(1, d.xpForNextLevel());
                    g.fill(x, y, x + Math.min(barW, barW * d.xp / need), y + 3, 0xFF35B6D9);
                    String label = "Lv." + d.level;
                    g.drawString(mc.font, label, x - mc.font.width(label) - 4, y - 3,
                            0xFF35B6D9, true);

                    // bottom-left building slot icon while placement is on
                    if (d.buildingMode && d.buildingCount > 0) {
                        ItemStack stack = PieceItems.stackOf(d.buildingItemId, d.buildingCount);
                        g.renderItem(stack, 6, screenH - 24);
                        g.renderItemDecorations(mc.font, stack, 6, screenH - 24);
                        g.drawString(mc.font, Component.translatable("hud.puzzlebackpack.building_short"),
                                26, screenH - 19, 0xFFFFFFFF, true);
                    }

                    drawCooldownPanel(mc, g, d, screenW, screenH);
                });
    }

    /** Dark translucent bottom-right panel (video HUD). */
    private static void drawCooldownPanel(Minecraft mc, net.minecraft.client.gui.GuiGraphics g,
                                          BackpackData d, int screenW, int screenH) {
        List<Piece> allTools = new java.util.ArrayList<>();
        for (Piece p : d.gridPieces()) if (p.isTool()) allTools.add(p);
        // Late game can hold 27 swords; cap rows so the panel stays on screen.
        int maxRows = Math.max(4, (screenH - 90) / 14);
        List<Piece> tools = allTools.size() > maxRows ? allTools.subList(0, maxRows) : allTools;
        int w = 156;
        int headerH = d.pendingUpgrades > 0 ? 26 : 14;
        int h = headerH + Math.max(1, tools.size()) * 14
                + (allTools.size() > tools.size() ? 12 : 0) + 14;
        int x = screenW - w - 6, y = screenH - h - 6;
        g.fill(x, y, x + w, y + h, 0xB0101010);
        g.fill(x, y, x + w, y + 1, 0xFF555555);

        int cy = y + 3;
        if (d.pendingUpgrades > 0) {
            g.drawString(mc.font, Component.translatable("hud.puzzlebackpack.pending_short",
                    d.pendingUpgrades), x + 6, cy, 0xFFFFD54F, true);
            cy += 12;
        }
        g.drawString(mc.font, Component.translatable("hud.puzzlebackpack.loop_speed",
                d.speedBonusPercent), x + 6, cy, 0xFFFFFFFF, true);
        cy += 12;

        if (tools.isEmpty()) {
            g.drawString(mc.font, Component.translatable("hud.puzzlebackpack.no_tools"),
                    x + 6, cy + 2, 0xFFAAAAAA, true);
            cy += 14;
        }
        for (Piece tool : tools) {
            // small icon
            g.pose().pushPose();
            g.pose().translate(x + 4, cy, 0);
            g.pose().scale(0.75f, 0.75f, 1.0f);
            g.renderItem(PieceItems.iconStack(tool), 0, 0);
            g.pose().popPose();
            // mode letter
            int modeColor = tool.mode == ToolMode.AUTO ? 0xFF7CFC00
                    : tool.mode == ToolMode.MANUAL ? 0xFFFFD54F : 0xFF888888;
            g.drawString(mc.font, tool.mode.letter, x + 19, cy + 2, modeColor, true);
            // segmented cooldown bar (filled = ready fraction)
            int total = Math.max(1, d.effectiveCooldown(tool));
            float ready = tool.cooldown <= 0 ? 1.0f
                    : 1.0f - Math.min(1.0f, (float) tool.cooldown / total);
            int segments = 8, segW = 5;
            for (int i = 0; i < segments; i++) {
                int sx = x + 30 + i * (segW + 1);
                boolean filled = ready >= (i + 1) / (float) segments;
                g.fill(sx, cy + 3, sx + segW, cy + 9, filled ? 0xFF4CAF50 : 0xFF444444);
            }
            // durability %
            int durPct = tool.maxDurability > 0
                    ? Math.round(100f * tool.durability / tool.maxDurability) : 0;
            g.drawString(mc.font, durPct + "%", x + 82, cy + 2, 0xFFCCCCCC, true);
            // ready / remaining seconds
            if (tool.mode == ToolMode.DISABLED) {
                g.drawString(mc.font, Component.translatable("hud.puzzlebackpack.disabled"),
                        x + 112, cy + 2, 0xFF888888, true);
            } else if (tool.cooldown <= 0) {
                g.drawString(mc.font, Component.translatable("hud.puzzlebackpack.ready"),
                        x + 112, cy + 2, 0xFF7CFC00, true);
            } else {
                String secs = String.format("%.1fs", tool.cooldown / 20.0f);
                g.drawString(mc.font, secs, x + 112, cy + 2, 0xFFFFD54F, true);
            }
            cy += 14;
        }

        if (allTools.size() > tools.size()) {
            g.drawString(mc.font, "+" + (allTools.size() - tools.size()),
                    x + 6, cy + 1, 0xFFAAAAAA, true);
            cy += 12;
        }
        Component footer = Component.translatable(d.buildingMode
                        ? "hud.puzzlebackpack.footer_placing" : "hud.puzzlebackpack.footer_paused",
                d.trayPuzzlePieces().size());
        g.drawString(mc.font, footer, x + 6, cy + 2, 0xFFAAAAAA, true);
    }

    /** No vanilla hotbar; health/hunger/experience overlays stay. */
    @SubscribeEvent
    public void onRenderOverlay(RenderGuiOverlayEvent.Pre e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.isCreative() || mc.player.isSpectator()) return;
        if (e.getOverlay().id().equals(VanillaGuiOverlay.HOTBAR.id())) {
            e.setCanceled(true);
        }
    }

    /** AUTO swords orbit the player as a rendered item model. */
    @SubscribeEvent
    public void onRenderLevel(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        BackpackData d = ClientData.get();
        if (!d.initialized) return;
        List<Piece> swords = new java.util.ArrayList<>();
        for (Piece p : d.gridPieces())
            if (p.kind == PieceKind.SWORD && p.mode == ToolMode.AUTO && !p.broken())
                swords.add(p);
        if (swords.isEmpty()) return;

        float partial = e.getPartialTick();
        double px = Mth.lerp(partial, mc.player.xo, mc.player.getX());
        double py = Mth.lerp(partial, mc.player.yo, mc.player.getY());
        double pz = Mth.lerp(partial, mc.player.zo, mc.player.getZ());
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        double time = System.currentTimeMillis() / 1000.0;
        PoseStack pose = e.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        for (int i = 0; i < swords.size(); i++) {
            double angle = time * 2.4 + i * (Math.PI * 2 / swords.size());
            double radius = 1.15;
            double ox = Math.cos(angle) * radius;
            double oz = Math.sin(angle) * radius;
            double oy = 1.0 + Math.sin(time * 3.0 + i) * 0.12;
            pose.pushPose();
            pose.translate(px - cam.x + ox, py - cam.y + oy, pz - cam.z + oz);
            pose.mulPose(Axis.YP.rotationDegrees((float) -Math.toDegrees(angle)));
            pose.mulPose(Axis.ZP.rotationDegrees(45.0f));
            pose.scale(0.7f, 0.7f, 0.7f);
            mc.getItemRenderer().renderStatic(PieceItems.iconStack(swords.get(i)),
                    ItemDisplayContext.GROUND, LightTexture.FULL_BRIGHT,
                    OverlayTexture.NO_OVERLAY, pose, buffers, mc.level, 0);
            pose.popPose();
        }
        buffers.endBatch();
    }

    /** Vanilla E inventory must never appear; open the puzzle backpack instead. */
    @SubscribeEvent
    public void onScreenOpening(ScreenEvent.Opening e) {
        Minecraft mc = Minecraft.getInstance();
        // Creative players keep the vanilla creative inventory.
        if (mc.player != null && mc.player.isCreative()) return;
        if (e.getScreen() instanceof InventoryScreen) {
            e.setCanceled(true);
            ModNetwork.sendAction(new ActionPacket(Action.OPEN_BACKPACK));
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (e.phase == TickEvent.Phase.START) {
            // F: pre-empt the vanilla main/offhand swap (no usable hotbar);
            // swap offhand with the pouch on the server instead.
            if (mc.screen == null) {
                while (mc.options.keySwapOffhand.consumeClick()) {
                    ModNetwork.sendAction(new ActionPacket(Action.SWAP_OFFHAND));
                }
            }
            return;
        }
        if (!mc.isPaused()) ClientData.tickLocal();
        while (KEY_BACKPACK.consumeClick()) {
            // If bound to the same key as vanilla inventory, the
            // ScreenEvent.Opening intercept already opens our screen.
            boolean sameAsVanilla = mc.options.keyInventory.getKey().equals(KEY_BACKPACK.getKey());
            if (mc.screen == null && !sameAsVanilla) {
                ModNetwork.sendAction(new ActionPacket(Action.OPEN_BACKPACK));
            }
        }
        while (KEY_UPGRADE.consumeClick()) {
            if (mc.screen == null && ClientData.get().pendingUpgrades > 0) {
                mc.setScreen(new UpgradeScreen());
            }
        }
        while (KEY_BUILDING.consumeClick()) {
            if (mc.screen == null) {
                boolean turningOn = !ClientData.get().buildingMode;
                ModNetwork.sendAction(new ActionPacket(Action.TOGGLE_BUILDING_MODE));
                mc.player.displayClientMessage(Component.translatable(
                        turningOn ? "hud.puzzlebackpack.building_on" : "hud.puzzlebackpack.building_off"), true);
            }
        }
    }

    /** Drop the mirrored state when leaving a world/server. */
    @SubscribeEvent
    public void onLoggingOut(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) {
        ClientData.reset();
    }
}
