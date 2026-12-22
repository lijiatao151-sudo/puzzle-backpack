package com.dafeiyu.puzzlebackpack.client;

import com.dafeiyu.puzzlebackpack.PuzzleBackpackMod;
import com.dafeiyu.puzzlebackpack.core.Core;
import com.dafeiyu.puzzlebackpack.core.Core.BackpackData;
import com.dafeiyu.puzzlebackpack.core.Core.PieceKind;
import com.dafeiyu.puzzlebackpack.core.Core.Piece;
import com.dafeiyu.puzzlebackpack.core.Core.ToolMode;
import com.dafeiyu.puzzlebackpack.network.ModNetwork;
import com.dafeiyu.puzzlebackpack.network.ModNetwork.Action;
import com.dafeiyu.puzzlebackpack.network.ModNetwork.ActionPacket;
import com.dafeiyu.puzzlebackpack.util.PieceItems;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.event.InputEvent;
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
 * health/hunger stay, vanilla XP bar hidden. HUD: puzzle XP bar plus a dark
 * bottom-right panel (loop speed, per-tool mode/cooldown/durability,
 * puzzle count, pending rewards). AUTO tools orbit the player as
 * rendered item models and lunge at targets (see OrbitClient).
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

    // 0.12.1 perf: HUD row cache keyed by ClientData identity. A sync
    // replaces the whole BackpackData object, so identity change is
    // exactly "state changed"; between syncs only cooldown numbers
    // tick locally, which the draw loop reads live off the pieces.
    // Icon stacks / effective cooldowns / tray count / tool list used
    // to be rebuilt every frame (iconStack = registry parse + NBT copy
    // per tool per frame).
    private static BackpackData hudCacheSource;
    private static List<Piece> hudTools = List.of();
    private static java.util.Map<Integer, ItemStack> hudIcons = java.util.Map.of();
    private static java.util.Map<Integer, Integer> hudTotals = java.util.Map.of();
    private static int hudTrayCells;
    private static ItemStack hudBuildingStack = ItemStack.EMPTY;

    private static void refreshHudCache(BackpackData d) {
        if (hudCacheSource == d) return;
        hudCacheSource = d;
        List<Piece> tools = new java.util.ArrayList<>();
        java.util.Map<Integer, ItemStack> icons = new java.util.HashMap<>();
        java.util.Map<Integer, Integer> totals = new java.util.HashMap<>();
        Piece[] occ = null;
        for (Piece p : d.pieces) {
            if (!p.inGrid || !p.isTool()) continue;
            tools.add(p);
            icons.put(p.id, PieceItems.iconStackShared(p));
            if (occ == null) occ = d.occupancyArray();
            totals.put(p.id, Math.max(1, d.effectiveCooldown(p, occ)));
        }
        hudTools = tools;
        hudIcons = icons;
        hudTotals = totals;
        hudTrayCells = d.trayPuzzleCells();
        hudBuildingStack = d.buildingCount > 0
                ? PieceItems.stackOf(d.buildingItemId, d.buildingCount, d.buildingTag)
                : ItemStack.EMPTY;
    }

    /** Last seen pending count; -1 until first sync after login. */
    private static int lastPendingUpgrades = -1;
    private static boolean pendingNoticeQueued = false;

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
                    // The HUD is drawn before screens: with the backpack or
                    // upgrade screen open, the bottom-right cooldown panel
                    // peeked out beside the window. Hide the puzzle HUD
                    // while any screen is open.
                    if (mc.screen != null) return;
                    BackpackData d = ClientData.get();
                    if (!d.initialized) return;

                    // puzzle XP bar above the vanilla experience bar
                    int barW = 182;
                    int x = screenW / 2 - barW / 2;
                    // Above hearts/armour rows; extra heart rows from
                    // the vitality card (up to 3) push armour up, so
                    // the bar follows instead of covering it.
                    int heartRows = Math.max(1, (int) Math.ceil(
                            mc.player.getMaxHealth() / 20.0));
                    int y = screenH - 54 - (heartRows - 1) * 10;
                    g.fill(x, y, x + barW, y + 3, 0xAA373737);
                    int need = Math.max(1, d.xpForNextLevel());
                    float xpFrac = Math.max(0f, Math.min(1f, (float) d.xp / need));
                    g.fill(x, y, x + (int) (barW * xpFrac), y + 3, 0xFF35B6D9);
                    String label = "Lv." + d.level;
                    int labelX = x - mc.font.width(label) - 4;
                    if (labelX >= 2) {
                        g.drawString(mc.font, label, labelX, y - 3, 0xFF35B6D9, true);
                    } else {
                        // Narrow window: label above the bar, not off-screen.
                        g.drawString(mc.font, label, Math.max(2, x), y - 11,
                                0xFF35B6D9, true);
                    }

                    refreshHudCache(d);
                    // bottom-left building slot icon while placement is on
                    if (d.buildingMode && d.buildingCount > 0) {
                        ItemStack stack = hudBuildingStack;
                        g.renderItem(stack, 6, screenH - 24);
                        g.renderItemDecorations(mc.font, stack, 6, screenH - 24);
                        // Cap width so the label never runs under the
                        // bottom-right panel on narrow scaled windows.
                        drawFit(mc, g, Component.translatable("hud.puzzlebackpack.building_short",
                                        KEY_BUILDING.getTranslatedKeyMessage().getString()),
                                26, screenH - 19,
                                Math.max(24, Math.min(120, screenW - 188)), 0xFFFFFFFF);
                    }

                    // Shrink the panel into very narrow scaled windows
                    // instead of clipping its right edge off-screen.
                    float hudFit = UiLayout.fitScale(screenW, screenH, 168, 1);
                    if (hudFit < 1.0f) {
                        g.pose().pushPose();
                        g.pose().translate(screenW, screenH, 0);
                        g.pose().scale(hudFit, hudFit, 1.0f);
                        g.pose().translate(-screenW, -screenH, 0);
                        drawCooldownPanel(mc, g, d, screenW, screenH);
                        g.pose().popPose();
                    } else {
                        drawCooldownPanel(mc, g, d, screenW, screenH);
                    }
                });
    }

    /** HUD text scaled down when it would overflow its box (long locales). */
    private static void drawFit(Minecraft mc, net.minecraft.client.gui.GuiGraphics g,
                                Component text, int x, int y, int maxW, int color) {
        int tw = mc.font.width(text);
        if (tw <= maxW) { g.drawString(mc.font, text, x, y, color, true); return; }
        float scale = (float) maxW / tw;
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1.0f);
        g.drawString(mc.font, text, 0, 0, color, true);
        g.pose().popPose();
    }

    /** Dark translucent bottom-right panel (video HUD). */
    private static void drawCooldownPanel(Minecraft mc, net.minecraft.client.gui.GuiGraphics g,
                                          BackpackData d, int screenW, int screenH) {
        refreshHudCache(d);
        List<Piece> allTools = hudTools;
        // Late game can hold 27 swords; cap rows so the panel stays on screen.
        int maxRows = Math.max(1, (screenH - 90) / 14);
        List<Piece> tools = allTools.size() > maxRows ? allTools.subList(0, maxRows) : allTools;
        int w = 156;
        int headerH = d.pendingUpgrades > 0 ? 26 : 14;
        int h = headerH + Math.max(1, tools.size()) * 14
                + (allTools.size() > tools.size() ? 12 : 0) + 14;
        int x = Math.max(0, screenW - w - 6), y = screenH - h - 6;
        g.fill(x, y, x + w, y + h, 0xB0101010);
        g.fill(x, y, x + w, y + 1, 0xFF555555);

        int cy = y + 3;
        if (d.pendingUpgrades > 0) {
            drawFit(mc, g, Component.translatable("hud.puzzlebackpack.pending_short",
                    KEY_UPGRADE.getTranslatedKeyMessage().getString(),
                    d.pendingUpgrades), x + 6, cy, w - 12, 0xFFFFD54F);
            cy += 12;
        }
        drawFit(mc, g, Component.translatable("hud.puzzlebackpack.loop_speed",
                d.speedBonusPercent), x + 6, cy, w - 12, 0xFFFFFFFF);
        cy += 12;

        if (tools.isEmpty()) {
            drawFit(mc, g, Component.translatable("hud.puzzlebackpack.no_tools"),
                    x + 6, cy + 2, w - 12, 0xFFAAAAAA);
            cy += 14;
        }
        for (Piece tool : tools) {
            // small icon (cached stack, rebuilt only on sync)
            g.pose().pushPose();
            g.pose().translate(x + 4, cy, 0);
            g.pose().scale(0.75f, 0.75f, 1.0f);
            ItemStack icon = hudIcons.get(tool.id);
            if (icon != null) g.renderItem(icon, 0, 0);
            g.pose().popPose();
            // mode letter
            int modeColor = tool.mode == ToolMode.AUTO ? 0xFF7CFC00
                    : tool.mode == ToolMode.MANUAL ? 0xFFFFD54F : 0xFF888888;
            g.drawString(mc.font, tool.mode.letter, x + 19, cy + 2, modeColor, true);
            // segmented cooldown bar (filled = ready fraction)
            int total = hudTotals.getOrDefault(tool.id, 1);
            float ready = tool.cooldown <= 0 ? 1.0f
                    : 1.0f - Math.min(1.0f, (float) tool.cooldown / total);
            int segments = 8, segW = 5;
            for (int i = 0; i < segments; i++) {
                int sx = x + 30 + i * (segW + 1);
                boolean filled = ready >= (i + 1) / (float) segments;
                // Disabled tools never read as "ready green".
                int segColor = !filled ? 0xFF444444
                        : tool.mode == ToolMode.DISABLED ? 0xFF777777 : 0xFF4CAF50;
                g.fill(sx, cy + 3, sx + segW, cy + 9, segColor);
            }
            // durability %
            int durPct = UiLayout.durabilityPercent(tool.durability, tool.maxDurability);
            int durColor = durPct <= 10 ? 0xFFFF5555
                    : durPct <= 25 ? 0xFFFFD54F : 0xFFCCCCCC;
            g.drawString(mc.font, durPct + "%", x + 82, cy + 2, durColor, true);
            // ready / remaining seconds
            if (tool.broken()) {
                drawFit(mc, g, Component.translatable("hud.puzzlebackpack.broken"),
                        x + 112, cy + 2, w - 116, 0xFFFF5555);
            } else if (tool.mode == ToolMode.DISABLED) {
                drawFit(mc, g, Component.translatable("hud.puzzlebackpack.disabled"),
                        x + 112, cy + 2, w - 116, 0xFF888888);
            } else if (tool.cooldown <= 0) {
                drawFit(mc, g, Component.translatable("hud.puzzlebackpack.ready"),
                        x + 112, cy + 2, w - 116, 0xFF7CFC00);
            } else {
                // Integer tenths instead of String.format (Formatter
                // is heavy at 60-144 fps x every cooling tool).
                int tenths = (tool.cooldown * 10 + 10) / 20;
                String secs = (tenths / 10) + "." + (tenths % 10) + "s";
                g.drawString(mc.font, secs, x + 112, cy + 2, 0xFFFFD54F, true);
            }
            cy += 14;
        }

        if (allTools.size() > tools.size()) {
            g.drawString(mc.font, "+" + (allTools.size() - tools.size()),
                    x + 6, cy + 1, 0xFFAAAAAA, true);
            cy += 12;
        }
        // Count puzzle CELLS (a 2-cell piece is 2), and never claim
        // "B paused/placing" while the building slot is empty.
        int trayCells = hudTrayCells; // cached per sync
        Component footer = d.buildingCount <= 0
                ? Component.translatable("hud.puzzlebackpack.footer", trayCells)
                : Component.translatable(d.buildingMode
                        ? "hud.puzzlebackpack.footer_placing" : "hud.puzzlebackpack.footer_paused",
                        trayCells,
                        KEY_BUILDING.getTranslatedKeyMessage().getString());
        drawFit(mc, g, footer, x + 6, cy + 2, w - 12, 0xFFAAAAAA);
    }

    /**
     * No vanilla hotbar and no vanilla XP bar (video 06:21: the XP
     * bar to watch is the backpack's; the puzzle bar above replaces
     * it). Health/hunger/armour overlays stay. Overlay id is checked
     * before touching the player: this event fires for every vanilla
     * overlay every frame (0.12.1 perf).
     */
    @SubscribeEvent
    public void onRenderOverlay(RenderGuiOverlayEvent.Pre e) {
        ResourceLocation id = e.getOverlay().id();
        boolean hotbar = id.equals(VanillaGuiOverlay.HOTBAR.id());
        if (!hotbar && !id.equals(VanillaGuiOverlay.EXPERIENCE_BAR.id())) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.isCreative() || mc.player.isSpectator()) return;
        e.setCanceled(true);
    }

    /** AUTO tools orbit the player and lunge on strikes (OrbitClient). */
    @SubscribeEvent
    public void onRenderLevel(RenderLevelStageEvent e) {
        OrbitClient.render(e);
    }

    /** Vanilla E inventory must never appear; open the puzzle backpack instead. */
    @SubscribeEvent
    public void onScreenOpening(ScreenEvent.Opening e) {
        Minecraft mc = Minecraft.getInstance();
        // Creative/spectator players keep the vanilla inventory.
        if (mc.player != null && (mc.player.isCreative() || mc.player.isSpectator())) return;
        if (e.getScreen() instanceof InventoryScreen) {
            e.setCanceled(true);
            ModNetwork.sendAction(new ActionPacket(Action.OPEN_BACKPACK));
        }
    }

    // ---------- hand stays still while tools work (0.11.1) ----------
    // Vanilla swings the arm (and sends the swing packet other
    // players see) on attack click AND on every held-attack tick.
    // When a grid tool handles the click -- AUTO fly-dig / queued
    // dig, MANUAL or AUTO sword, fist blocked by a sword -- the
    // flying tool does the work and the player's hand must not
    // move. setSwingHand(false) skips both the local swing and
    // the packet; genuine hand mining / bare fists keep vanilla.
    @SubscribeEvent
    public void onInteractionKey(InputEvent.InteractionKeyMappingTriggered e) {
        if (!e.isAttack()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.isCreative()
                || mc.player.isSpectator()) return;
        if (Core.suppressHandSwing(
                OrbitClient.hasActiveStrike(mc.player.getUUID()),
                toolHandlesAttack(mc)))
            e.setSwingHand(false);
    }

    /** Would a grid tool handle this attack click/hold instead of
     *  the hand? Mirrors the server: block -> AUTO tool flies or
     *  queues (ready MANUAL tool = hand-mines, swing kept);
     *  living entity -> sword takes it or blocks the fist. */
    private static boolean toolHandlesAttack(Minecraft mc) {
        BackpackData d = ClientData.get();
        if (!d.initialized || mc.level == null || mc.hitResult == null)
            return false;
        if (mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult ehr) {
            if (!(ehr.getEntity() instanceof net.minecraft.world.entity.LivingEntity))
                return false;
            boolean hasSword = false;
            for (Piece pc : d.pieces)
                if (pc.inGrid && pc.kind == PieceKind.SWORD
                        && Core.swordBlocksFist(pc.mode, pc.broken())) {
                    hasSword = true; break;
                }
            return Core.toolHandlesEntityClick(hasSword);
        }
        if (mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult bhr) {
            var state = mc.level.getBlockState(bhr.getBlockPos());
            PieceKind kind = requiredKind(d, state);
            if (kind == null) return false;
            int needed = neededTier(state);
            boolean hasAuto = false;
            for (Piece pc : d.pieces)
                if (pc.inGrid && pc.kind == kind && pc.mode == ToolMode.AUTO
                        && !pc.broken() && pc.tier != null
                        && pc.tier.harvestLevel() >= needed) {
                    hasAuto = true; break;
                }
            return Core.toolHandlesBlockClick(true,
                    state.getDestroySpeed(mc.level, bhr.getBlockPos()) >= 0,
                    hasAuto, handTool(d, kind, needed) != null);
        }
        return false;
    }

    /**
     * Vanilla tutorial toasts ("Move with W, A, S and D") are drawn after
     * screens, on the top-right, right over the backpack's tray. While a
     * mod screen is open they are parked out of the toast lists and put
     * back when the screen closes, so the tutorial itself is not skipped.
     * Toast lists are private; fields are found by type so both official
     * (dev) and SRG (production) names work.
     */
    private static final List<Object> parkedToastInstances = new java.util.ArrayList<>();
    private static final List<net.minecraft.client.gui.components.toasts.Toast> parkedQueuedToasts =
            new java.util.ArrayList<>();

    private static boolean modScreenOpen(Minecraft mc) {
        return mc.screen instanceof BackpackScreen || mc.screen instanceof UpgradeScreen;
    }

    @SuppressWarnings("unchecked")
    private static void parkTutorialToasts(Minecraft mc) {
        try {
            Object toasts = mc.getToasts();
            for (java.lang.reflect.Field f : toasts.getClass().getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object v = f.get(toasts);
                if (v instanceof List<?> list) {
                    for (int i = list.size() - 1; i >= 0; i--) {
                        Object inst = list.get(i);
                        if (inst == null) continue;
                        if (wrappedToast(inst) instanceof net.minecraft.client.gui.components.toasts.TutorialToast) {
                            parkedToastInstances.add(inst);
                            ((List<Object>) list).remove(i);
                        }
                    }
                } else if (v instanceof java.util.Deque<?> q) {
                    java.util.Iterator<?> it = q.iterator();
                    while (it.hasNext()) {
                        Object t = it.next();
                        if (t instanceof net.minecraft.client.gui.components.toasts.TutorialToast tt) {
                            parkedQueuedToasts.add(tt);
                            it.remove();
                        }
                    }
                }
            }
        } catch (Throwable t) {
            // Cosmetic only: never break rendering over a toast.
        }
    }

    private static Object wrappedToast(Object instance) throws IllegalAccessException {
        for (java.lang.reflect.Field f : instance.getClass().getDeclaredFields()) {
            if (net.minecraft.client.gui.components.toasts.Toast.class.isAssignableFrom(f.getType())) {
                f.setAccessible(true);
                return f.get(instance);
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static void restoreTutorialToasts(Minecraft mc) {
        if (parkedToastInstances.isEmpty() && parkedQueuedToasts.isEmpty()) return;
        try {
            Object toasts = mc.getToasts();
            for (java.lang.reflect.Field f : toasts.getClass().getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object v = f.get(toasts);
                if (v instanceof List<?> list) {
                    for (Object inst : parkedToastInstances)
                        if (!list.contains(inst)) ((List<Object>) list).add(inst);
                    parkedToastInstances.clear();
                } else if (v instanceof java.util.Deque<?> q) {
                    for (var t : parkedQueuedToasts)
                        if (!q.contains(t)) ((java.util.Deque<Object>) q).addLast(t);
                    parkedQueuedToasts.clear();
                }
            }
        } catch (Throwable t) {
            parkedToastInstances.clear();
            parkedQueuedToasts.clear();
        }
    }

    /** Runs after the screen is drawn and before toasts are drawn. */
    @SubscribeEvent
    public void onScreenRenderPost(ScreenEvent.Render.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (modScreenOpen(mc)) parkTutorialToasts(mc);
    }

    /** New tutorial toasts added while a mod screen is open wait too. */
    @SubscribeEvent
    public void onToastAdd(net.minecraftforge.client.event.ToastAddEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (modScreenOpen(mc)
                && e.getToast() instanceof net.minecraft.client.gui.components.toasts.TutorialToast) {
            parkedQueuedToasts.add(e.getToast());
            e.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (e.phase == TickEvent.Phase.START && !modScreenOpen(mc)) restoreTutorialToasts(mc);
        if (mc.player == null) return;
        if (e.phase == TickEvent.Phase.START) {
            // F: pre-empt the vanilla main/offhand swap (no usable hotbar);
            // swap offhand with the pouch on the server instead.
            if (mc.screen == null) {
                while (mc.options.keySwapOffhand.consumeClick()) {
                    ModNetwork.sendAction(new ActionPacket(Action.SWAP_OFFHAND));
                }
            } else {
                drainSwapClicks(mc);
            }
            return;
        }
        // Belt and braces: clear any swing state that still got in
        // (stray animate packet, swing started the tick before the
        // strike packet arrived) while a tool is working or the
        // held attack is tool-handled, so neither first person nor
        // the player model arm moves.
        if (!mc.player.isCreative() && !mc.player.isSpectator()
                && Core.suppressHandSwing(
                        OrbitClient.hasActiveStrike(mc.player.getUUID()),
                        mc.options.keyAttack.isDown() && toolHandlesAttack(mc))) {
            mc.player.swinging = false;
            mc.player.swingTime = 0;
            mc.player.attackAnim = 0.0f;
            mc.player.oAttackAnim = 0.0f;
        }
        if (!mc.isPaused()) ClientData.tickLocal();
        // Action-bar nudge when a new upgrade becomes pending; queued
        // while a screen is open so it is not hidden behind it.
        if (!mc.player.isCreative() && !mc.player.isSpectator()) {
            int pending = ClientData.get().pendingUpgrades;
            if (lastPendingUpgrades >= 0 && pending > lastPendingUpgrades)
                pendingNoticeQueued = true;
            lastPendingUpgrades = pending;
            if (pendingNoticeQueued && mc.screen == null) {
                pendingNoticeQueued = false;
                if (pending > 0)
                    mc.player.displayClientMessage(Component.translatable(
                            "hud.puzzlebackpack.pending_action", pending,
                            KEY_UPGRADE.getTranslatedKeyMessage().getString()), true);
            }
        }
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

    /** Discard F clicks queued while a screen handled F itself. */
    private static void drainSwapClicks(Minecraft mc) {
        while (mc.options.keySwapOffhand.consumeClick()) { /* discard */ }
    }

    /** Drop the mirrored state when leaving a world/server. */
    @SubscribeEvent
    public void onLoggingOut(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) {
        ClientData.reset();
        OrbitClient.reset();
        lastPendingUpgrades = -1;
        pendingNoticeQueued = false;
    }

    // ---------- hand-mining prediction mirror ----------
    // RuntimeEvents BreakSpeed/HarvestCheck only run server-side, so
    // the client predicted hand-mining as bare fist: stone needs a
    // correct tool, divisor 100, 150 ticks (7.5s) before the client
    // even sends STOP -- hand-mining stone felt broken. Mirror the
    // server logic from ClientData, but ONLY when the player will
    // actually hand-mine (ready MANUAL tool, no ready AUTO tool):
    // giving the client speed during AUTO fly-digging would let its
    // prediction finish first and flicker the block back.
    /** Effective mining speed incl. Efficiency, the server's
     *  selection score (RuntimeEvents.miningScore). */
    private static double miningScore(Piece pc) {
        int eff = PieceItems.enchantLevel(pc,
                net.minecraft.world.item.enchantment.Enchantments.BLOCK_EFFICIENCY);
        return pc.tier.mineSpeed + (eff > 0 ? eff * eff + 1 : 0);
    }
    /** Mirror of the server's requiredKind: multi-tag blocks use
     *  whichever division tool is actually ready, not always the
     *  first tag's kind (自迭代第3批). */
    // Static division tables: requiredKind runs per break-speed check
    // (client prediction) and used to allocate both arrays per call.
    private static final PieceKind[] DIVISION_KINDS =
            {PieceKind.AXE, PieceKind.PICKAXE, PieceKind.SHOVEL, PieceKind.AXE};
    @SuppressWarnings("unchecked")
    private static final net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block>[]
            DIVISION_TAGS = new net.minecraft.tags.TagKey[]{
                    net.minecraft.tags.BlockTags.MINEABLE_WITH_AXE,
                    net.minecraft.tags.BlockTags.MINEABLE_WITH_PICKAXE,
                    net.minecraft.tags.BlockTags.MINEABLE_WITH_SHOVEL,
                    net.minecraft.tags.BlockTags.MINEABLE_WITH_HOE};
    private static PieceKind requiredKind(BackpackData d,
            net.minecraft.world.level.block.state.BlockState state) {
        // Mirror of server strict division for tagless blocks.
        if (state.is(net.minecraft.tags.BlockTags.LEAVES)
                || state.is(net.minecraft.world.level.block.Blocks.BAMBOO)
                || state.is(net.minecraft.world.level.block.Blocks.BAMBOO_SAPLING))
            return PieceKind.AXE;
        if (state.is(net.minecraft.world.level.block.Blocks.COBWEB))
            return PieceKind.SWORD;
        PieceKind[] kinds = DIVISION_KINDS;
        var tags = DIVISION_TAGS;
        PieceKind first = null;
        for (int i = 0; i < kinds.length; i++) {
            if (!state.is(tags[i])) continue;
            if (first == null) first = kinds[i];
            boolean readyAuto = false;
            for (Piece pc : d.pieces)
                if (pc.inGrid && pc.kind == kinds[i] && pc.mode == ToolMode.AUTO
                        && !pc.broken() && pc.cooldown <= 0) { readyAuto = true; break; }
            if (readyAuto || d.bestTool(kinds[i], 0, false, true,
                    ClientSetup::miningScore) != null)
                return kinds[i];
        }
        return first;
    }
    private static int neededTier(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(net.minecraft.tags.BlockTags.NEEDS_DIAMOND_TOOL) ? 3
                : state.is(net.minecraft.tags.BlockTags.NEEDS_IRON_TOOL) ? 2
                : state.is(net.minecraft.tags.BlockTags.NEEDS_STONE_TOOL) ? 1 : 0;
    }
    private static Piece handTool(BackpackData d, PieceKind kind, int needed) {
        Piece best = null;
        for (Piece pc : d.pieces) {
            if (!pc.inGrid || pc.kind != kind || pc.broken() || pc.tier == null) continue;
            if (pc.mode == ToolMode.AUTO && pc.cooldown <= 0
                    && pc.tier.harvestLevel() >= needed)
                return null; // AUTO tool will fly: no client prediction speed
            if (pc.mode != ToolMode.MANUAL || pc.cooldown > 0
                    || pc.tier.harvestLevel() < needed) continue;
            // Same choice the server makes (bestTools): effective
            // speed incl. Efficiency first -- a stone pick with
            // Efficiency V out-mines a plain iron pick, and picking
            // by bare tier speed made client prediction lag the
            // server break (自迭代第3批) -- then tier, then id.
            if (best == null || miningScore(pc) > miningScore(best) + 1e-9
                    || (Math.abs(miningScore(pc) - miningScore(best)) <= 1e-9
                        && (pc.tier.ordinal() > best.tier.ordinal()
                            || (pc.tier.ordinal() == best.tier.ordinal()
                                && pc.id < best.id))))
                best = pc;
        }
        return best;
    }

    @SubscribeEvent
    public void onBreakSpeed(net.minecraftforge.event.entity.player.PlayerEvent.BreakSpeed e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || e.getEntity() != mc.player
                || mc.player.isCreative() || mc.player.isSpectator()) return;
        BackpackData d = ClientData.get();
        if (!d.initialized) return;
        PieceKind kind = requiredKind(d, e.getState());
        if (kind == null) return;
        Piece tool = handTool(d, kind, neededTier(e.getState()));
        if (tool == null) return;
        int eff = PieceItems.enchantLevel(tool,
                net.minecraft.world.item.enchantment.Enchantments.BLOCK_EFFICIENCY);
        var haste = mc.player.getEffect(net.minecraft.world.effect.MobEffects.DIG_SPEED);
        var fatigue = mc.player.getEffect(net.minecraft.world.effect.MobEffects.DIG_SLOWDOWN);
        float mult = Core.miningSpeedMultiplier(
                haste == null ? -1 : haste.getAmplifier(),
                fatigue == null ? -1 : fatigue.getAmplifier(),
                mc.player.isInWater() && !net.minecraft.world.item.enchantment.EnchantmentHelper
                        .hasAquaAffinity(mc.player),
                !mc.player.onGround());
        e.setNewSpeed((Core.baseMineSpeed(kind, tool.tier,
                        e.getState().is(net.minecraft.world.level.block.Blocks.COBWEB))
                        + (eff > 0 ? eff * eff + 1 : 0)) * mult);
    }

    @SubscribeEvent
    public void onHarvestCheck(net.minecraftforge.event.entity.player.PlayerEvent.HarvestCheck e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || e.getEntity() != mc.player
                || mc.player.isCreative() || mc.player.isSpectator()) return;
        BackpackData d = ClientData.get();
        if (!d.initialized) return;
        PieceKind kind = requiredKind(d, e.getTargetBlock());
        if (kind == null) return;
        if (handTool(d, kind, neededTier(e.getTargetBlock())) != null)
            e.setCanHarvest(true);
    }
}
