package com.dafeiyu.puzzlebackpack.core;

import java.util.*;

/**
 * Pure game rules for Puzzle Backpack. No Minecraft dependencies so every
 * rule can be unit-tested headlessly.
 *
 * Evidence tiers (kept separate on purpose):
 *  - Video frame-by-frame correction (BV1V4UEz7ELS): board is always 9x6,
 *    expansion pieces only unlock cells when dragged onto locked cells
 *    (0.9.0 user feedback: expansion grants several varied puzzle
 *    shapes totalling 4-6 cells instead of one 2-cell piece), loop
 *    speed is +5% (plus a rarer +8% card), max-health card caps at
 *    three rows of hearts (60), gear is a puzzle piece that makes
 *    neighbouring tools cut each other's
 *    cooldown, epic hourglass refreshes neighbouring tools every 10s,
 *    mirror copies the material gain on its other side, auto-attack
 *    defaults are hostile/neutral/animal/pet on and player off, shovel is
 *    its own tool, tools right-click-cycle auto/manual/disabled, food only
 *    auto-eats from the grid (any edible, spider eye included), materials
 *    stack in one cell with a count, offhand bucket is manual-use.
 *  - User hard requirements: start with 15 unlocked cells, E opens only
 *    this backpack, drops into a real 8-slot pouch, XP only from absorbed
 *    XP orbs with rising thresholds and no death reset, right-click splits
 *    puzzle pieces not tools, cards must really work plus new cards.
 *  - Supplement design (video never showed it): expansion pity (two
 *    offers without expansion guarantee it in the next), killing-card
 *    effect (video did not show it clearly), material percentages, XP 1:1
 *    with 20/30/40 thresholds, card weights, new-card values, reroll paid
 *    from the pouch, pouch-full drops stay on the ground.
 */
public final class Core {
    private Core() {}

    public enum PieceKind { SWORD, AXE, PICKAXE, SHOVEL, FOOD, GEAR, HOURGLASS, MATERIAL, MIRROR, PUZZLE }

    public enum Material { NONE, COAL, REDSTONE, IRON, BONE }

    /**
     * Puzzle piece shapes (0.9.0, user feedback: expansion must give
     * different puzzles, not only 2-cell pieces). Cell offsets live in
     * {@link #shapeCells(PuzzleShape)}; {@code cellCount} always equals
     * the owning piece's {@code puzzleSize} (kept in sync by Piece).
     */
    public enum PuzzleShape {
        SINGLE(1), DOMINO(2), L3(3), I3(3), T4(4), O4(4), L4(4);
        public final int cellCount;
        PuzzleShape(int cellCount) { this.cellCount = cellCount; }
    }

    /** Tool mode, right-click in the grid cycles AUTO -> MANUAL -> DISABLED. */
    public enum ToolMode {
        AUTO("A"), MANUAL("M"), DISABLED("X");
        public final String letter;
        ToolMode(String letter) { this.letter = letter; }
        public ToolMode next() { return values()[(ordinal() + 1) % values().length]; }
    }

    public enum Rarity {
        // color = bright bar/outline; textColor = darker variant that
        // stays readable on the light upgrade card (batch 4 contrast).
        COMMON(0xFF9A9A9A, 0xFF555555), UNCOMMON(0xFF4CAF50, 0xFF1B5E20),
        RARE(0xFF3D7BD6, 0xFF1E5AA8), EPIC(0xFF9B59D0, 0xFF7B2CBF),
        MYTHIC(0xFFE060C0, 0xFFB0308F); // 神话: pink card in the video
        public final int color;
        public final int textColor;
        Rarity(int color, int textColor) { this.color = color; this.textColor = textColor; }
    }

    public enum ToolTier {
        WOOD(59, 4, 2.0f, 40, 36, 30, 28),
        GOLD(32, 4, 12.0f, 24, 22, 18, 16), // fast but fragile, harvest like wood
        STONE(131, 5, 4.0f, 35, 32, 26, 24),
        IRON(250, 6, 6.0f, 30, 28, 22, 20),
        DIAMOND(1561, 7, 8.0f, 25, 24, 18, 16),
        NETHERITE(2031, 8, 9.0f, 20, 20, 14, 12);
        public final int durability, swordDamage, swordCd, axeCd, pickCd, shovelCd;
        public final float mineSpeed;
        ToolTier(int d, int dmg, float speed, int scd, int acd, int pcd, int shcd) {
            durability = d; swordDamage = dmg; mineSpeed = speed;
            swordCd = scd; axeCd = acd; pickCd = pcd; shovelCd = shcd;
        }
        /** Vanilla harvest level (gold = wood despite speed). */
        public int harvestLevel() {
            return switch (this) {
                case WOOD, GOLD -> 0;
                case STONE -> 1;
                case IRON -> 2;
                case DIAMOND, NETHERITE -> 3;
            };
        }
        public int baseCooldown(PieceKind k) {
            return switch (k) {
                case SWORD -> swordCd; case AXE -> axeCd;
                case PICKAXE -> pickCd; case SHOVEL -> shovelCd;
                default -> 20;
            };
        }
    }

    /**
     * Upgrade card pool (video): expansion / loop +5% / loop +8% / max
     * health / perpetual gear / hourglass / mirror / killing, plus the
     * user-requested new cards blade/miner/harvest/frugal and repair.
     * Weight = relative draw weight (supplement design).
     */
    public enum UpgradeCard {
        // 背包扩展: varied puzzle shapes into tray (4-6 cells). 优良 as in
        // 0.12.3: the video shows this card as 优良 for 2 cells and 神话 for
        // 6 cells, and rarity here is fixed per card, so 神话 stays defined
        // but is not bound to 背包扩展.
        BACKPACK(Rarity.UNCOMMON, 70),
        LOOP_SPEED(Rarity.EPIC, 100),     // 熟能生巧 +5%
        LOOP_SPEED_8(Rarity.RARE, 25),      // 熟能生巧 +8% (rarer)
        VITALITY(Rarity.RARE, 40),          // 血上限 +2, cap 60, chance-based
        GEAR(Rarity.UNCOMMON, 60),          // 永动齿轮 piece
        HOURGLASS(Rarity.EPIC, 15),         // 时间沙漏 piece, refresh neighbours /10s
        MIRROR(Rarity.RARE, 50),            // 镜像碎片 piece
        KILLING(Rarity.EPIC, 20),           // 杀戮 late card (effect = supplement)
        BLADE(Rarity.UNCOMMON, 50),         // 利刃 (new card)
        MINER(Rarity.UNCOMMON, 50),         // 矿脉 (new card)
        HARVEST(Rarity.UNCOMMON, 50),       // 丰收 (new card)
        FRUGAL(Rarity.UNCOMMON, 50),        // 巧手 (new card)
        REPAIR(Rarity.COMMON, 60),          // 工具保养
        MAGNET(Rarity.UNCOMMON, 40),        // 磁铁: pickup radius +1, cap 5 (100条#43)
        SWIFT(Rarity.UNCOMMON, 40);         // 疾风: mining speed +10%, cap 5 (100条#43)
        public final Rarity rarity;
        public final int weight;
        UpgradeCard(Rarity rarity, int weight) { this.rarity = rarity; this.weight = weight; }
    }

    /** Auto-attack target categories, bit order matches the five UI buttons. */
    public static final int TARGET_HOSTILE = 1, TARGET_NEUTRAL = 2, TARGET_ANIMAL = 4,
            TARGET_PLAYER = 8, TARGET_PET = 16;
    /** Video default: hostile/neutral/animal/pet on, player off. */
    public static final int DEFAULT_TARGET_MASK =
            TARGET_HOSTILE | TARGET_NEUTRAL | TARGET_ANIMAL | TARGET_PET;
    public static final int ALL_TARGET_BITS =
            TARGET_HOSTILE | TARGET_NEUTRAL | TARGET_ANIMAL | TARGET_PLAYER | TARGET_PET;
    /** Strip garbage bits from a persisted / client-supplied target mask. */
    public static int sanitizeTargetMask(int mask) { return mask & ALL_TARGET_BITS; }

    // ---- attack / mining timing (pure, shared by server + client) ----
    /** Orbit sword swing animation length, in ticks. */
    public static final int ATTACK_ANIM_TICKS = 16;
    /** Tick within the swing animation at which the hit lands. */
    public static final int ATTACK_HIT_TICK = 7;
    /** Longest mining cycle, in ticks (3 minutes, extreme hardness). */
    public static final int MINING_MAX_TICKS = 3600;
    /** Longest strike animation the network layer may carry: a capped
     *  mining knock lasts MINING_MAX_TICKS * 50ms. The packet decode
     *  clamp must cover this or long digs (fatigue / underwater +
     *  airborne obsidian) lose their knocking tool after 60s while
     *  the server keeps digging for up to 180s (自迭代第3批). */
    public static final int MAX_STRIKE_DURATION_MS = MINING_MAX_TICKS * 50;

    /**
     * May a sword swing start? Blocked when its hit tick would land
     * inside the target's 10-tick invulnerable window, when the same
     * sword already has a swing in flight (cooldown can be cut to
     * zero mid-swing by gear/hourglass), or when another sword's hit
     * on the same target is already in flight (its landing opens a
     * fresh window, so several swords cannot stack hits faster than
     * every 10 ticks on one target).
     */
    public static boolean swingStartBlocked(long hitTick, long nextAllowedHitTick,
            boolean pendingSameSword, boolean pendingSameTarget) {
        return hitTick < nextAllowedHitTick || pendingSameSword || pendingSameTarget;
    }

    /**
     * Pending-hit settle re-validation (server authoritative): the
     * sword is still a grid sword in the mode that swung and
     * unbroken, the target is alive, is not the attacker, is within
     * 7 blocks (distSqr &lt;= 49), and auto targets are still in an
     * allowed category (manual swings pass autoAllowed=true). Any
     * failure is a clean whiff: cooldown spent, no durability.
     */
    public static boolean pendingHitValid(boolean swordInGrid, boolean swordKind,
            boolean swordBroken, boolean modeMatches, boolean targetAlive,
            boolean targetIsSelf, double distSqr, boolean autoAllowed) {
        return swordInGrid && swordKind && !swordBroken && modeMatches
                && targetAlive && !targetIsSelf && distSqr <= 49.0 && autoAllowed;
    }

    /**
     * Per-tick mining re-validation: the flying tool is still a grid
     * AUTO tool of the dig's kind and unbroken, the block is still
     * the same block, and it is still within dig reach.
     */
    public static boolean miningStillValid(boolean toolInGrid, boolean kindMatches,
            boolean modeAuto, boolean toolBroken, boolean blockSame, boolean reachOk) {
        return toolInGrid && kindMatches && modeAuto && !toolBroken && blockSame && reachOk;
    }

    /**
     * Total ticks for one orbit-tool mining cycle. Vanilla break time is
     * {@code hardness * 30 / speed} ticks for a suitable tool (the 30 is
     * vanilla's suitable-tool divisor); orbit mining runs 25% slower
     * than hand mining (supplement design) and never faster than
     * {@link #ATTACK_ANIM_TICKS} ticks so the swing/crack animation
     * always reads, capped at 3600 (3 minutes) for extreme hardness.
     * Instant-break blocks (hardness &lt;= 0) take 1 tick. A non-positive
     * or NaN speed/multiplier is treated as 1.
     */
    /** Base mining speed for a division tool on a block. Cobweb is
     *  sword work (supplement mapping) and vanilla swords cut it at
     *  speed 15 regardless of tier; the tier table made a wooden
     *  sword slower than bare hands (0.12.1 round2). */
    public static float baseMineSpeed(PieceKind kind, ToolTier tier, boolean cobweb) {
        if (cobweb && kind == PieceKind.SWORD) return 15.0f;
        return tier == null ? 1.0f : tier.mineSpeed;
    }

    public static int miningTotalTicks(float hardness, float speed, float multiplier) {
        if (!(hardness > 0.0f)) return 1; // <= 0 or NaN: instant break
        double s = speed > 0.0f ? speed : 1.0;
        double m = multiplier > 0.0f ? multiplier : 1.0;
        double vanilla = hardness * 30.0 / (s * m);
        double ticks = Math.ceil(vanilla * 1.25);
        if (!(ticks < MINING_MAX_TICKS)) return MINING_MAX_TICKS; // cap, incl. infinite
        return Math.max(ATTACK_ANIM_TICKS, (int) ticks);
    }

    /** Vanilla crack stage 0-9 for a dig in progress (never 10: the
     *  block breaks and the stage clears instead). */
    public static int crackStage(int elapsedTicks, int totalTicks) {
        return Math.min(9, (int) (miningProgress(elapsedTicks, totalTicks) * 10));
    }

    /** Server knock sound/particles cadence: first knock 6 ticks
     *  (300ms) after the dig starts, then every 6 ticks. */
    public static boolean miningKnockDue(long time, long lastKnockTick) {
        return time - lastKnockTick >= 6;
    }

    /**
     * Client knock oscillation phase. The server plays the knock
     * sound/particles at 300/600/900...ms into the dig, so the
     * tool's lunge into the block face (sin = 1) must peak on that
     * same 300ms grid; the old unshifted phase peaked at
     * 75/375/675...ms and every knock sound landed while the tool
     * was recoiling (自迭代第3批).
     */
    public static double miningKnockPhase(long elapsedMs) {
        return Math.PI * 2 * elapsedMs / 300.0 - Math.PI * 1.5;
    }
    /** Knock offset along the player->block axis, in blocks:
     *  +0.16 driven into the face at each server knock, -0.16 recoiled. */
    public static double miningKnockOffset(long elapsedMs) {
        return Math.sin(miningKnockPhase(elapsedMs)) * 0.16;
    }
    /** Knock tilt in degrees, swinging with the lunge. */
    public static float miningKnockTilt(long elapsedMs) {
        return (float) (75.0 + Math.cos(miningKnockPhase(elapsedMs)) * 30.0);
    }

    /** Mining crack progress in [0,1]; a non-positive total is done once started. */
    /**
     * Eye-to-block-box reach for fly-digging. Feet-to-centre rejected
     * ceiling stone in vanilla face reach ("stone will not auto-mine"
     * in caves); nearest-point distance matches how players judge it.
     */
    public static boolean blockReachOk(double eyeX, double eyeY, double eyeZ,
            int bx, int by, int bz, double maxDist) {
        double dx = Math.max(0, Math.max(bx - eyeX, eyeX - (bx + 1)));
        double dy = Math.max(0, Math.max(by - eyeY, eyeY - (by + 1)));
        double dz = Math.max(0, Math.max(bz - eyeZ, eyeZ - (bz + 1)));
        return dx * dx + dy * dy + dz * dz <= maxDist * maxDist;
    }

    /**
     * Ghost-drop lock: a block drop fully routed into the pouch must
     * have its EntityJoinLevelEvent cancelled (never join the world).
     * discard() during the join event left a client-visible,
     * unpickable ghost. Partial remainder joins with reduced count.
     */
    public static boolean cancelDropJoin(int remainder) { return remainder <= 0; }

    /**
     * Throttled action-bar notice (pouch full / tool cooling): due when
     * never shown, when the window elapsed, or when the clock regressed
     * -- game time is per-dimension, so entering a younger dimension
     * made {@code now - last} negative and suppressed the notice until
     * that dimension's time caught up with the old stamp (自迭代第5批).
     */
    public static boolean noticeDue(Long lastTick, long nowTick, long windowTicks) {
        return lastTick == null || nowTick < lastTick
                || nowTick - lastTick >= windowTicks;
    }

    /**
     * LivingDrops routing: a mob's drops go to the killer's pouch, but
     * a PLAYER victim's death drops stay on the ground -- routing them
     * teleported PvP loot (armor/offhand/vanilla inventory) straight
     * into the killer's pouch, and a killer who died in the same tick
     * still looted from beyond the grave (自迭代第5批).
     */
    public static boolean routeLivingDrops(boolean victimIsPlayer,
                                           boolean killerAlive) {
        return !victimIsPlayer && killerAlive;
    }

    /**
     * Backpack-menu close: crafting leftovers and the carried stack go
     * back to the pouch only while alive (or under keepInventory).
     * Death also closes the menu; routing then rescued craft-grid
     * items from the death drop every other inventory item suffers
     * (自迭代第5批).
     */
    public static boolean craftLeftoversToPouch(boolean alive,
                                                boolean keepInventory) {
        return alive || keepInventory;
    }

    /**
     * Building-slot placement spends one block only when the probe
     * stack actually shrank (vanilla BlockItem.place) or the clicked
     * position's block state changed (layer stacking, slab doubling,
     * other-mod placement that forgets to shrink). A BlockItem whose
     * useOn merely interacts (opens a GUI, toggles something) and
     * reports consumesAction used to delete one block from the
     * building slot without placing anything (自迭代第9批).
     */
    public static boolean placementConsumes(boolean probeShrank,
                                            boolean stateChanged) {
        return probeShrank || stateChanged;
    }

    /**
     * Pouch click routing for items that are both convertible pieces
     * and placeable blocks (carrot / potato / sweet berries / glow
     * berries are edible ItemNameBlockItems; redstone dust is a
     * material and a wire block): with building mode ON the click
     * sends them to the building slot so they can be planted/placed
     * at all -- conversion used to win unconditionally and they
     * could never enter the building slot. With building mode OFF
     * the click keeps its old meaning (drag into the grid as
     * food/material), and dragging works in either mode
     * (自迭代第9批).
     */
    public static boolean buildingClickPreferred(boolean buildingMode,
                                                 boolean isBlockItem) {
        return buildingMode && isBlockItem;
    }

    // ---- auto-eat / durability pure decisions (自迭代第6批) ----
    /** Grid food auto-eats at or below this hunger level. */
    public static final int AUTO_EAT_HUNGER_THRESHOLD = 14;
    public static boolean autoEatDue(int hunger) {
        return hunger <= AUTO_EAT_HUNGER_THRESHOLD;
    }

    /**
     * May this grid food auto-eat right now? Never while the player is
     * using another item (drawing a bow, blocking, drinking milk to
     * cure poison -- auto-eating a spider eye mid-drink re-poisoned
     * them), and chorus fruit never while a vanilla container
     * (chest/furnace/...) is open: its teleport closed the container
     * by distance and the carried stack was swept into the pouch
     * instead of returning to the chest. Other foods still eat with
     * a container open; chorus waits for the container to close.
     */
    public static boolean autoEatPieceAllowed(String itemId, boolean usingItem,
                                              boolean vanillaContainerOpen) {
        if (usingItem) return false;
        return !(vanillaContainerOpen && "minecraft:chorus_fruit".equals(itemId));
    }

    /**
     * Nutrition actually eaten: the live item's FoodProperties when
     * the item still exists (legacy pieces stored bread defaults for
     * every food, and other mods may rebalance theirs), else the
     * value stored on the piece (item removed from the game).
     */
    public static int autoEatNutrition(int storedNutrition, int itemNutrition,
                                       boolean hasItemProps) {
        return hasItemProps ? itemNutrition : storedNutrition;
    }

    /** Saturation modifier for FoodData.eat, same live-vs-stored rule.
     *  The stored field is the saturation GAIN (modifier x nutrition
     *  x 2), so the stored path divides it back out. */
    public static float autoEatSaturationModifier(float storedGain,
            int storedNutrition, float itemSatMod, boolean hasItemProps) {
        return hasItemProps ? itemSatMod
                : storedGain / Math.max(1, storedNutrition) / 2.0f;
    }

    /**
     * Top-level {@code Unbreakable} flag in a serialized item tag
     * (SNBT from CompoundTag.toString, e.g. {@code {Unbreakable:1b}}).
     * Grid-tool durability spending ignored it, so an unbreakable
     * sword (creative / other-mod) wore down and broke in the grid
     * even though vanilla isDamageableItem() is false for it.
     * Nested occurrences (a shulker's contents) do not count.
     */
    public static boolean tagUnbreakable(String tag) {
        if (tag == null || tag.isEmpty()) return false;
        int depth = 0;
        boolean inString = false;
        char quote = 0;
        for (int i = 0; i < tag.length(); i++) {
            char c = tag.charAt(i);
            if (inString) {
                if (c == '\\') i++;
                else if (c == quote) inString = false;
                continue;
            }
            if (c == '"' || c == '\'') { inString = true; quote = c; continue; }
            if (c == '{' || c == '[') { depth++; continue; }
            if (c == '}' || c == ']') { depth--; continue; }
            if (depth == 1 && tag.startsWith("Unbreakable:", i)
                    && (i == 1 || tag.charAt(i - 1) == ',' || tag.charAt(i - 1) == '{')) {
                String rest = tag.substring(i + "Unbreakable:".length());
                return rest.startsWith("1b") || rest.startsWith("1,")
                        || rest.startsWith("1}") || rest.startsWith("true");
            }
        }
        return false;
    }

    /**
     * Does a grid sword block bare-fist manual attacks (strict
     * division)? A DISABLED sword already let fists work; a BROKEN
     * sword blocked them forever even though it can never swing --
     * the player could not punch at all until removing/disabling it.
     */
    public static boolean swordBlocksFist(ToolMode mode, boolean broken) {
        return mode != ToolMode.DISABLED && !broken;
    }

    /**
     * Should the player's own arm stay still (0.11.1, user: the
     * tools do the work, my hand must not move)? True while a tool
     * strike/dig animation is running, or when the click/hold being
     * processed will be handled by a grid tool (AUTO fly-dig or its
     * cooldown queue, MANUAL/AUTO sword, fist blocked by a sword)
     * instead of the vanilla hand. Genuine hand mining / bare-fist
     * attacks (no usable grid tool) keep the vanilla swing.
     */
    public static boolean suppressHandSwing(boolean toolStrikeActive,
            boolean toolHandlesClick) {
        return toolStrikeActive || toolHandlesClick;
    }

    /** Block click: an AUTO tool of the required kind will fly (or
     *  queue while cooling down) unless a ready MANUAL tool means
     *  the player hand-mines. Unbreakable / wrong-kind blocks stay
     *  vanilla, hand swing included. */
    public static boolean toolHandlesBlockClick(boolean kindMatches,
            boolean breakable, boolean hasAutoCapable,
            boolean readyManualHandMines) {
        return kindMatches && breakable && hasAutoCapable
                && !readyManualHandMines;
    }

    /** Entity click: a grid sword takes the hit (MANUAL ready) or
     *  blocks the fist (strict division); either way the hand must
     *  not swing. No sword at all = bare fists, vanilla swing. */
    public static boolean toolHandlesEntityClick(boolean hasBlockingSword) {
        return hasBlockingSword;
    }

    /**
     * Damage value to render for a pouch stack whose remaining
     * durability is stored separately: -1 (not damageable / full)
     * renders undamaged, 0 remaining renders a fully worn bar.
     * Pouch icons/tooltips built a plain stack, so a nearly-broken
     * pouch tool/armour looked brand new (自迭代第6批).
     */
    public static int displayDamage(int maxDamage, int remainingDurability) {
        if (maxDamage <= 0 || remainingDurability < 0) return 0;
        return Math.max(0, maxDamage - remainingDurability);
    }

    public static float miningProgress(int elapsedTicks, int totalTicks) {
        if (totalTicks <= 0) return elapsedTicks > 0 ? 1.0f : 0.0f;
        float p = (float) elapsedTicks / (float) totalTicks;
        return Math.max(0.0f, Math.min(1.0f, p));
    }

    /**
     * Vanilla Player.getDestroySpeed modifiers (1.20.1), as a multiplier on
     * the grid tool's own speed: Haste +20% per level, Mining Fatigue
     * x0.3/0.09/0.0027/0.00081 by amplifier, underwater without Aqua
     * Affinity /5, airborne /5. Amplifiers are -1 when the effect is absent.
     * BreakSpeed replaces the vanilla speed wholesale, so without this a
     * beacon's Haste II (or an elder guardian's fatigue) did nothing.
     */
    public static float miningSpeedMultiplier(int hasteAmp, int fatigueAmp,
            boolean waterSlow, boolean airborne) {
        float m = 1.0f;
        if (hasteAmp >= 0) m *= 1.0f + 0.2f * (Math.min(hasteAmp, 255) + 1);
        if (fatigueAmp >= 0) {
            m *= switch (Math.min(fatigueAmp, 3)) {
                case 0 -> 0.3f;
                case 1 -> 0.09f;
                case 2 -> 0.0027f;
                default -> 0.00081f;
            };
        }
        if (waterSlow) m /= 5.0f;
        if (airborne) m /= 5.0f;
        return m;
    }

    /**
     * One sword hit with vanilla enchantment/effect math (1.20.1):
     * Sharpness 1+0.5/level past the first, Smite/Bane of Arthropods
     * +2.5/level against undead/arthropods, Strength +3/level, Weakness
     * -4/level, falling critical x1.5 on the total. Amplifiers -1 = absent.
     */
    public static float swordHitDamage(float base, int sharpness, int smite,
            int bane, boolean undead, boolean arthropod, int strengthAmp,
            int weaknessAmp, boolean critical) {
        float dmg = Math.max(0.0f, base);
        if (sharpness > 0) dmg += 1.0f + 0.5f * (Math.min(sharpness, 255) - 1);
        if (undead && smite > 0) dmg += 2.5f * Math.min(smite, 255);
        if (arthropod && bane > 0) dmg += 2.5f * Math.min(bane, 255);
        if (strengthAmp >= 0) dmg += 3.0f * (Math.min(strengthAmp, 255) + 1);
        if (weaknessAmp >= 0) dmg -= 4.0f * (Math.min(weaknessAmp, 255) + 1);
        if (critical) dmg *= 1.5f;
        return Math.max(0.0f, dmg);
    }

    public static final int GRID_W = 9, GRID_H = 6, GRID_CELLS = GRID_W * GRID_H; // 54
    /** New backpacks start with the video's centred 3x3 block (9/54). */
    public static final int START_UNLOCKED = 9;
    /**
     * Starter count of saves written before 0.12.4. Loading never takes
     * unlocked cells away, and an old save that stored no unlock data at
     * all still gets the old 15-cell starter block.
     */
    public static final int LEGACY_START_UNLOCKED = 15;
    public static final int POUCH_SLOTS = 8; // 4x2 (user-set, was 6)
    public static final int BUILDING_MAX = 64;
    public static final int BASE_MAX_HEALTH = 20;
    public static final int MAX_HEALTH_CAP = 60;   // three rows of hearts
    public static final int HOURGLASS_PERIOD_TICKS = 200; // 10 seconds
    public static final int KILLING_MIN_LEVEL = 5;  // late card (supplement gate)

    // ---- orbit layout (pure math, shared by client render + tests) ----
    /** Tools per orbit ring; extra tools go to outer, higher rings. */
    public static final int ORBIT_PER_RING = 8;
    public static int orbitRing(int index) { return Math.max(0, index) / ORBIT_PER_RING; }
    public static int orbitSlotInRing(int index) { return Math.max(0, index) % ORBIT_PER_RING; }
    public static int orbitRingCount(int total, int ring) {
        if (total <= 0 || ring < 0) return 0;
        return Math.max(0, Math.min(ORBIT_PER_RING, total - ring * ORBIT_PER_RING));
    }
    /** Ring radius in blocks; outer rings wider so tools never clump. */
    public static double orbitRadius(int ring) { return 1.15 + Math.max(0, Math.min(1024, ring)) * 0.5; }
    /** Ring height above feet; outer rings fly higher. */
    public static double orbitHeight(int ring) { return 1.05 + Math.max(0, Math.min(1024, ring)) * 0.45; }
    /** Item scale; shrinks a little when many tools orbit at once. */
    public static float orbitScale(int total, int ring) {
        float s = 0.7f - Math.max(0, Math.min(4096, total) - 12) * 0.012f
                - Math.max(0, Math.min(1024, ring)) * 0.05f;
        return Math.max(0.4f, s);
    }
    /**
     * Orbit angle for one tool. Outer rings counter-rotate slowly
     * for a layered look; broken tools droop around at 35% speed.
     * timeSeconds is game time (pausing freezes the orbit).
     */
    public static double orbitAngle(double timeSeconds, int ring, int slot,
            int ringCount, boolean broken) {
        double speed = (ring % 2 == 0 ? 2.2 : -1.7) / (1.0 + Math.max(0, ring) * 0.25);
        if (broken) speed *= 0.35;
        return timeSeconds * speed
                + Math.max(0, slot) * (Math.PI * 2 / Math.max(1, ringCount))
                + Math.max(0, ring) * 0.6;
    }
    /** Orbit radius incl. broken droop (pulled in to 80%) and the
     *  local player's first-person shrink (keeps tools out of the
     *  crosshair). */
    public static double orbitToolRadius(int ring, boolean broken,
            boolean localFirstPerson) {
        double radius = orbitRadius(ring) * (broken ? 0.8 : 1.0);
        if (localFirstPerson) radius *= 0.85;
        return radius;
    }
    /** Orbit height incl. bob and broken droop (-0.55, supplement). */
    public static double orbitToolHeight(int ring, int index,
            double timeSeconds, boolean broken) {
        return orbitHeight(ring)
                + Math.sin(timeSeconds * 3.0 + index * 1.3) * 0.1
                - (broken ? 0.55 : 0.0);
    }
    /** Orbit tilt in degrees: broken tools hang at 105, working at 45. */
    public static float orbitTilt(boolean broken) { return broken ? 105.0f : 45.0f; }

    /** Legacy rectangle stages, only for old-save migration. */
    public static final int[][] STAGES = {{5,3},{7,3},{9,3},{9,4},{9,5},{9,6}};

    public static int stageFromLegacyCapacity(int capacity) {
        int stage = 0;
        for (int i = 0; i < STAGES.length; i++)
            if (capacity >= STAGES[i][0] * STAGES[i][1]) stage = i;
        return stage;
    }

    // 0.12.1 perf: shape/kind cell offsets are precomputed once for
    // all 4 rotations and shared read-only. cells() used to allocate a
    // fresh List + int[] per cell + two streams on EVERY call, and it
    // sits under HUD rendering, occupancy, adjacency and canPlace --
    // hundreds of small allocations per frame/tick. Callers must not
    // mutate the returned arrays (verified: all call sites read-only).
    private static List<int[]> cellsOf(int... xy) {
        List<int[]> out = new ArrayList<>(xy.length / 2);
        for (int i = 0; i < xy.length; i += 2) out.add(new int[]{xy[i], xy[i + 1]});
        return java.util.Collections.unmodifiableList(out);
    }
    private static List<int[]> rotateOnce(List<int[]> base, int rotation) {
        List<int[]> cells = new ArrayList<>(base.size());
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
        for (int[] c : base) {
            int x = c[0], y = c[1];
            for (int i = 0; i < (rotation & 3); i++) { int t = x; x = -y; y = t; }
            cells.add(new int[]{x, y});
            if (x < minX) minX = x;
            if (y < minY) minY = y;
        }
        if (cells.isEmpty()) return List.of();
        for (int[] c : cells) { c[0] -= minX; c[1] -= minY; }
        return java.util.Collections.unmodifiableList(cells);
    }
    private static List<List<int[]>> allRotations(List<int[]> base) {
        List<List<int[]>> out = new ArrayList<>(4);
        for (int r = 0; r < 4; r++) out.add(rotateOnce(base, r));
        return java.util.Collections.unmodifiableList(out);
    }
    private static final java.util.EnumMap<PuzzleShape, List<List<int[]>>> SHAPE_CELLS =
            new java.util.EnumMap<>(PuzzleShape.class);
    private static final java.util.EnumMap<PieceKind, List<List<int[]>>> KIND_CELLS =
            new java.util.EnumMap<>(PieceKind.class);
    static {
        SHAPE_CELLS.put(PuzzleShape.SINGLE, allRotations(cellsOf(0,0)));
        SHAPE_CELLS.put(PuzzleShape.DOMINO, allRotations(cellsOf(0,0, 0,1)));
        SHAPE_CELLS.put(PuzzleShape.L3, allRotations(cellsOf(0,0, 0,1, 1,1)));
        SHAPE_CELLS.put(PuzzleShape.I3, allRotations(cellsOf(0,0, 0,1, 0,2)));
        SHAPE_CELLS.put(PuzzleShape.T4, allRotations(cellsOf(0,0, 1,0, 2,0, 1,1)));
        SHAPE_CELLS.put(PuzzleShape.O4, allRotations(cellsOf(0,0, 1,0, 0,1, 1,1)));
        SHAPE_CELLS.put(PuzzleShape.L4, allRotations(cellsOf(0,0, 0,1, 0,2, 1,2)));
        KIND_CELLS.put(PieceKind.SWORD, allRotations(cellsOf(0,0, 0,1)));
        KIND_CELLS.put(PieceKind.AXE, allRotations(cellsOf(0,0, 0,1, 1,1)));
        KIND_CELLS.put(PieceKind.PICKAXE, allRotations(cellsOf(0,0, 1,0, 2,0, 1,1)));
        // Small T (3 cells) so starter tools stay within 12 cells.
        KIND_CELLS.put(PieceKind.SHOVEL, allRotations(cellsOf(0,0, 1,0, 1,1)));
    }
    private static final List<int[]> SINGLE_CELL = SHAPE_CELLS.get(PuzzleShape.SINGLE).get(0);

    /** Base (rotation 0) cell offsets of a puzzle shape; null = SINGLE.
     *  Shared read-only list -- do not mutate. */
    public static List<int[]> shapeCells(PuzzleShape shape) {
        if (shape == null) shape = PuzzleShape.SINGLE; // corrupt piece: no crash
        return SHAPE_CELLS.get(shape).get(0);
    }

    /** Puzzle shape cells at a rotation, normalised to a (0,0) origin. */
    public static List<int[]> puzzleCells(PuzzleShape shape, int rotation) {
        if (shape == null) shape = PuzzleShape.SINGLE;
        return SHAPE_CELLS.get(shape).get(rotation & 3);
    }

    /** Default shape for a bare puzzle size (legacy size-only pieces). */
    public static PuzzleShape defaultShapeForSize(int puzzleSize) {
        return switch (puzzleSize) {
            case 2 -> PuzzleShape.DOMINO;
            case 3 -> PuzzleShape.L3;
            default -> puzzleSize >= 4 ? PuzzleShape.T4 : PuzzleShape.SINGLE;
        };
    }

    /**
     * Base (rotation 0) cell offsets for a piece kind. Legacy size-only
     * entry point kept for compatibility: PUZZLE resolves by size via
     * {@link #defaultShapeForSize(int)} (1/2 exactly as before); real
     * puzzle pieces should use {@link Piece#cellsAt(int)} so their
     * actual shape is honoured. Shared read-only -- do not mutate.
     */
    public static List<int[]> baseCells(PieceKind kind, int puzzleSize) {
        if (kind == null) return List.of(); // corrupt piece: no shape, no crash
        if (kind == PieceKind.PUZZLE) return shapeCells(defaultShapeForSize(puzzleSize));
        List<List<int[]>> byRot = KIND_CELLS.get(kind);
        return byRot != null ? byRot.get(0) : SINGLE_CELL;
    }

    public static List<int[]> rotatedCells(PieceKind kind, int puzzleSize, int rotation) {
        if (kind == null) return List.of();
        if (kind == PieceKind.PUZZLE)
            return puzzleCells(defaultShapeForSize(puzzleSize), rotation);
        List<List<int[]>> byRot = KIND_CELLS.get(kind);
        return byRot != null ? byRot.get(rotation & 3) : SINGLE_CELL;
    }

    /**
     * Grab offset after rotating a held piece: the cell under the
     * cursor must stay under the cursor. Cell order is preserved by
     * rotation, so the grabbed cell (matched by its old offset) maps
     * to the same index in the new orientation. An offset that is not
     * a real cell (corrupt / tray origin) falls back to the first cell.
     * Without this, rotating a piece grabbed by a non-origin cell made
     * it jump and dropped it offset from the cursor (自迭代第1批).
     */
    public static int[] rotatedGrabOffset(Piece piece, int oldRotation,
            int newRotation, int offsetX, int offsetY) {
        if (piece == null) return new int[]{0, 0};
        List<int[]> before = piece.cellsAt(oldRotation);
        List<int[]> after = piece.cellsAt(newRotation);
        if (before.isEmpty() || after.isEmpty()) return new int[]{0, 0};
        for (int i = 0; i < before.size() && i < after.size(); i++)
            if (before.get(i)[0] == offsetX && before.get(i)[1] == offsetY)
                return new int[]{after.get(i)[0], after.get(i)[1]};
        return new int[]{after.get(0)[0], after.get(0)[1]};
    }

    /**
     * Cells one expansion card grants (0.9.0 user feedback: upgrades
     * gave too little). Base 4 cells, +1 from level 15, +1 from level
     * 30, capped by the cells still truly unlockable
     * ({@code remaining = 54 - unlocked - trayPuzzleCells}); when the
     * grant would leave exactly one cell behind it takes that cell too,
     * so the board never ends with a stranded 1-cell tail. The tail
     * rule makes the maximum grant 7 (remaining 7 at level 30+).
     */
    public static int expansionGrantCells(int level, int remaining) {
        if (remaining <= 0) return 0;
        int base = 4 + (level >= 15 ? 1 : 0) + (level >= 30 ? 1 : 0);
        int total = Math.min(remaining, base);
        if (remaining - total == 1) total = remaining; // no 1-cell tail
        return total;
    }

    public static final class Piece {
        public int id;
        public PieceKind kind;
        public ToolTier tier = ToolTier.WOOD;
        public Material material = Material.NONE;
        public ToolMode mode = ToolMode.AUTO;   // tools only
        public int x = -1, y = -1, rotation = 0;
        public boolean inGrid = false;
        public int durability, maxDurability;
        public int cooldown = 0;
        public int puzzleSize = 1;          // PUZZLE only, == puzzleShape.cellCount
        public PuzzleShape puzzleShape = PuzzleShape.SINGLE; // PUZZLE only
        public int count = 1;               // MATERIAL stack count in one cell
        public int nutrition = 5;           // FOOD only (bread default)
        public float saturation = 6.0f;     // FOOD only
        public String itemId = "";          // source item, for icon/return
        public String tag = "";             // serialized item NBT (enchantments etc.)

        public Piece() {}
        public Piece(int id, PieceKind kind) {
            this.id = id; this.kind = kind;
            if (isTool()) { maxDurability = tier.durability; durability = maxDurability; }
        }
        public boolean isTool() {
            return kind == PieceKind.SWORD || kind == PieceKind.AXE
                    || kind == PieceKind.PICKAXE || kind == PieceKind.SHOVEL;
        }
        public boolean broken() { return isTool() && durability <= 0; }

        /** Set the puzzle shape, keeping puzzleSize in sync with it. */
        public void setPuzzleShape(PuzzleShape shape) {
            puzzleShape = shape == null ? PuzzleShape.SINGLE : shape;
            puzzleSize = puzzleShape.cellCount;
        }

        /**
         * Reconcile puzzleShape/puzzleSize after direct field writes
         * (legacy code sets only puzzleSize, e.g. a 2-cell puzzle item;
         * newer code may set only the shape). A bare size with the
         * default SINGLE shape derives the default shape for that size;
         * otherwise the shape wins and the size follows it. No-op for
         * non-puzzle pieces beyond repairing a null shape.
         */
        public void syncPuzzleShape() {
            if (kind != PieceKind.PUZZLE) {
                if (puzzleShape == null) puzzleShape = PuzzleShape.SINGLE;
                return;
            }
            if (puzzleShape == null) {
                setPuzzleShape(defaultShapeForSize(puzzleSize));
            } else if (puzzleShape == PuzzleShape.SINGLE && puzzleSize > 1) {
                setPuzzleShape(defaultShapeForSize(puzzleSize));
            } else {
                puzzleSize = puzzleShape.cellCount;
            }
        }

        /** The shape actually used for placement/rendering (synced). */
        public PuzzleShape effectivePuzzleShape() {
            syncPuzzleShape();
            return puzzleShape;
        }

        public List<int[]> cells() { return cellsAt(rotation); }

        /** Cells at an explicit rotation; PUZZLE uses its real shape. */
        public List<int[]> cellsAt(int rot) {
            if (kind == PieceKind.PUZZLE) return puzzleCells(effectivePuzzleShape(), rot);
            return rotatedCells(kind, puzzleSize, rot);
        }
        public int cellCount() {
            // Table lookup, no cells() walk (0.12.1 perf).
            if (kind == PieceKind.PUZZLE) return effectivePuzzleShape().cellCount;
            return switch (kind == null ? PieceKind.MATERIAL : kind) {
                case SWORD -> 2;
                case AXE, SHOVEL -> 3;
                case PICKAXE -> 4;
                default -> 1;
            };
        }
        public Piece copy() {
            syncPuzzleShape();
            Piece p = new Piece(); p.id = id; p.kind = kind; p.tier = tier; p.material = material;
            p.mode = mode; p.x = x; p.y = y; p.rotation = rotation; p.inGrid = inGrid;
            p.durability = durability; p.maxDurability = maxDurability; p.cooldown = cooldown;
            p.puzzleSize = puzzleSize; p.puzzleShape = puzzleShape; p.count = count;
            p.nutrition = nutrition; p.saturation = saturation; p.itemId = itemId; p.tag = tag;
            return p;
        }
    }

    /** One pouch slot: an item id + count. Pure data; MC layer maps ids. */
    public static final class PouchSlot {
        public String itemId = "";
        public int count = 0;
        /** Remaining tool durability, -1 = not a tool / full. */
        public int durability = -1;
        /** Serialized item NBT so enchantments survive the pouch. */
        public String tag = "";
        /** Tool mode name preserved through the pouch ("" = default). */
        public String mode = "";
        public boolean empty() { return count <= 0 || itemId == null || itemId.isEmpty(); }
        public void clear() { itemId = ""; count = 0; durability = -1; tag = ""; mode = ""; }
    }

    /**
     * Tracks left-click STARTs the mod took over (cancelled) so the
     * client's later ABORT_DESTROY_BLOCK for the same player+pos can be
     * cancelled too. Without this, vanilla's destroyPos stays (0,0,0)
     * and the server logs "Mismatch in destroy block pos" on every
     * mouse release after an AUTO dig (0.10.1 hotfix). This must NOT
     * key off the active-mining table: a finished dig and the
     * cooldown-queued path both leave no mining entry by the time the
     * ABORT arrives. One entry per player (a new taken START replaces
     * the old); entries expire so a lost ABORT cannot pin state.
     * Pure logic (packed pos key + tick) for headless tests.
     */
    public static final class TakenStarts {
        /** 10 minutes: far longer than any dig + mouse hold. */
        public static final long TTL_TICKS = 20L * 60 * 10;
        private record Entry(long posKey, long expireTick) {}
        private final Map<UUID, Entry> taken = new HashMap<>();

        /** Record a START we cancelled for this player at this pos. */
        public void take(UUID player, long posKey, long nowTick) {
            if (player != null)
                taken.put(player, new Entry(posKey, nowTick + TTL_TICKS));
        }

        /**
         * An ABORT/STOP arrived: true (and entry consumed) only when it
         * matches a taken START for the same player+pos and has not
         * expired. Anything else is vanilla's business, untouched.
         */
        public boolean consumeAbort(UUID player, long posKey, long nowTick) {
            if (player == null) return false;
            Entry e = taken.get(player);
            if (e == null) return false;
            if (nowTick > e.expireTick()) { taken.remove(player); return false; }
            if (e.posKey() != posKey) return false;
            taken.remove(player);
            return true;
        }

        public void clear(UUID player) {
            if (player != null) taken.remove(player);
        }

        /** Drop expired entries (called opportunistically). */
        public void purge(long nowTick) {
            taken.values().removeIf(e -> nowTick > e.expireTick());
        }

        public int size() { return taken.size(); }
    }

    public static final class BackpackData {
        public boolean initialized = false;
        public int level = 1;
        public int xp = 0;
        public int pendingUpgrades = 0;
        /** Unlocked cells on the always-9x6 board, index y*9+x. */
        public final boolean[] unlocked = new boolean[GRID_CELLS];
        public int stage = 0;                       // legacy mirror only
        public int speedBonusPercent = 0;           // loop speed stacks (+5/+8 each)
        public int vitality = 0;                    // max-health stacks (+2 each, cap 60)
        public int bladeBonus = 0;                  // BLADE stacks (+2 sword dmg)
        public int minerBonus = 0;                  // MINER stacks (+1 ore drop)
        public int harvestBonus = 0;                // HARVEST stacks (+1 log drop)
        public int frugalPercent = 0;               // FRUGAL stacks (-20% durability use)
        public int killingStacks = 0;               // KILLING stacks (supplement effect)
        public int magnetStacks = 0;                // MAGNET stacks (pickup radius)
        public int swiftStacks = 0;                 // SWIFT stacks (mining speed)
        public int autoTargetMask = DEFAULT_TARGET_MASK;
        public boolean buildingMode = false;
        public int nextPieceId = 1;
        public long offerSeed = 0;
        public int offerCount = 0;                  // rerolls/choices counter for offers
        /** Offers in a row without expansion; >=2 guarantees it (supplement pity). */
        public int choicesSinceExpansion = 0;
        /** Issued offer snapshot: Esc/G reopen shows the same cards even
         *  if pool availability changes meanwhile (no free reroll). */
        public List<UpgradeCard> issuedOffer = null;
        public int issuedOfferCount = -1;
        /** Previous offer excluded on reroll so all three cards change. */
        public List<UpgradeCard> rerollExcluded = null;
        public long tickCounter = 0;                // hourglass phase
        public final List<Piece> pieces = new ArrayList<>();   // grid + tray together
        public final PouchSlot[] pouch = new PouchSlot[POUCH_SLOTS];
        public String buildingItemId = "";
        public int buildingCount = 0;
        public String buildingTag = "";   // block item NBT (e.g. shulker contents)
        public long totalKills = 0, totalBlocks = 0, totalEaten = 0;

        public BackpackData() { for (int i = 0; i < POUCH_SLOTS; i++) pouch[i] = new PouchSlot(); }

        public int width() { return GRID_W; }
        public int height() { return GRID_H; }
        public boolean isUnlocked(int x, int y) {
            return x >= 0 && y >= 0 && x < GRID_W && y < GRID_H && unlocked[y * GRID_W + x];
        }
        public int unlockedCount() {
            int n = 0; for (boolean b : unlocked) if (b) n++; return n;
        }
        /** Unlocked cells (legacy name kept for callers). */
        public int capacity() { return unlockedCount(); }
        /**
         * Cells the next expansion card actually grants, counting tray
         * puzzle cells as already claimed (UI/card text). Mirrors
         * {@link #grantExpansionPieces()} exactly.
         */
        public int nextStageGain() {
            int remaining = GRID_CELLS - unlockedCount() - trayPuzzleCells();
            return expansionGrantCells(level, remaining);
        }

        private void syncStageMirror() { stage = stageFromLegacyCapacity(unlockedCount()); }

        /** Starter shape (0.12.4): centred 3x3 block, 9 cells (video 9/54). */
        public void unlockStarterShape() {
            Arrays.fill(unlocked, false);
            for (int y = 1; y <= 3; y++)
                for (int x = 3; x <= 5; x++) unlocked[y * GRID_W + x] = true;
            syncStageMirror();
        }

        /** Pre-0.12.4 starter shape: centred 5x3 block, 15 cells. */
        public void unlockLegacyStarterShape() {
            Arrays.fill(unlocked, false);
            for (int y = 1; y <= 3; y++)
                for (int x = 2; x <= 6; x++) unlocked[y * GRID_W + x] = true;
            syncStageMirror();
        }

        /** Legacy rectangle anchored at (0,0) so old piece coordinates stay valid. */
        public void unlockRectangle(int w, int h) {
            Arrays.fill(unlocked, false);
            for (int y = 0; y < Math.min(h, GRID_H); y++)
                for (int x = 0; x < Math.min(w, GRID_W); x++) unlocked[y * GRID_W + x] = true;
            syncStageMirror();
        }

        /**
         * Legacy capacity number -> that many unlocked cells, starter shape
         * first, then cells nearest the starter block.
         */
        public void unlockFirstCells(int count) {
            Arrays.fill(unlocked, false);
            List<int[]> order = new ArrayList<>();
            for (int y = 0; y < GRID_H; y++)
                for (int x = 0; x < GRID_W; x++) order.add(new int[]{x, y});
            order.sort(Comparator
                    .comparingInt((int[] c) -> starterDistance(c[0], c[1]))
                    .thenComparingInt(c -> c[1]).thenComparingInt(c -> c[0]));
            int n = Math.max(0, Math.min(GRID_CELLS, count));
            for (int i = 0; i < n; i++) {
                int[] c = order.get(i);
                unlocked[c[1] * GRID_W + c[0]] = true;
            }
            syncStageMirror();
        }

        private static int starterDistance(int x, int y) {
            int dx = x < 2 ? 2 - x : x > 6 ? x - 6 : 0;
            int dy = y < 1 ? 1 - y : y > 3 ? y - 3 : 0;
            return dx + dy;
        }

        public long unlockedMask() {
            long mask = 0;
            for (int i = 0; i < GRID_CELLS; i++) if (unlocked[i]) mask |= 1L << i;
            return mask;
        }
        public void setUnlockedMask(long mask) {
            for (int i = 0; i < GRID_CELLS; i++) unlocked[i] = (mask & (1L << i)) != 0;
            syncStageMirror();
        }

        public int maxHealth() {
            return Math.min(MAX_HEALTH_CAP,
                    BASE_MAX_HEALTH + Math.max(0, Math.min(20, vitality)) * 2);
        }
        public boolean vitalityAtCap() { return maxHealth() >= MAX_HEALTH_CAP; }

        public Piece byId(int id) {
            for (Piece p : pieces) if (p.id == id) return p;
            return null;
        }
        // Plain loops: these run per frame (HUD/render) and per tick.
        public List<Piece> gridPieces() {
            List<Piece> out = new ArrayList<>();
            for (Piece p : pieces) if (p.inGrid) out.add(p);
            return out;
        }
        /**
         * Tools shown orbiting the player (video: tools fly around the
         * player and attack by themselves). AUTO grid tools only, broken
         * ones included so the client can render them drooping; MANUAL /
         * DISABLED tools never orbit. Sorted by id for stable slots.
         */
        public List<Piece> orbitTools() {
            List<Piece> out = new ArrayList<>();
            for (Piece p : pieces)
                if (p.inGrid && p.isTool() && p.mode == ToolMode.AUTO) out.add(p);
            out.sort(java.util.Comparator.comparingInt(p -> p.id));
            return out;
        }
        /** Change-detection signature for orbit sync (send only on change).
         *  Runs on every sync (every swing/hit/action), so it must not
         *  allocate the sorted orbit list just to stringify it: walk
         *  pieces directly in list order. List order only changes when
         *  pieces are added/removed, which changes the signature
         *  anyway, so change detection is unaffected (自迭代第9批). */
        public String orbitSignature() {
            StringBuilder sb = new StringBuilder();
            for (Piece p : pieces) {
                if (!p.inGrid || !p.isTool() || p.mode != ToolMode.AUTO) continue;
                sb.append(p.id).append(':').append(p.kind.ordinal()).append(':')
                  .append(p.itemId).append(':').append(p.broken() ? 1 : 0)
                  .append(':').append(p.tag == null ? 0 : p.tag.hashCode()).append(';');
            }
            return sb.toString();
        }
        /** Tray holds puzzle pieces ONLY (user feedback 0.8.0): tools,
         *  materials, food, gear/mirror/hourglass live in the pouch and
         *  are dragged from the pouch straight into the grid. */
        public List<Piece> trayPieces() { return trayPuzzlePieces(); }
        /** Non-grid non-puzzle pieces (legacy saves / card overflow):
         *  the server migrates these into the pouch, never the tray. */
        public List<Piece> strandedPieces() {
            List<Piece> out = new ArrayList<>();
            for (Piece p : pieces) if (!p.inGrid && p.kind != PieceKind.PUZZLE) out.add(p);
            return out;
        }
        public List<Piece> trayPuzzlePieces() {
            List<Piece> out = new ArrayList<>();
            for (Piece p : pieces) if (!p.inGrid && p.kind == PieceKind.PUZZLE) out.add(p);
            return out;
        }
        public int trayPuzzleCells() {
            int n = 0;
            for (Piece p : pieces)
                if (!p.inGrid && p.kind == PieceKind.PUZZLE) n += p.cellCount();
            return n;
        }

        /**
         * Allocate a piece id that no live piece uses. A corrupt save can
         * leave nextPieceId pointing at an existing id (read clamps it to
         * 1,000,000 while a piece may already hold that id); handing the
         * same id out twice would make byId ambiguous until next reload.
         */
        public int allocPieceId() {
            if (nextPieceId < 1) nextPieceId = 1;
            while (byId(nextPieceId) != null) {
                nextPieceId++;
                if (nextPieceId < 1) nextPieceId = 1; // wrapped past MAX: rescan low ids
            }
            int id = nextPieceId++;
            if (nextPieceId < 1) nextPieceId = 1;
            return id;
        }

        private Piece add(PieceKind kind, boolean inGrid, int x, int y, int rot) {
            Piece p = new Piece(allocPieceId(), kind);
            p.inGrid = inGrid; p.x = x; p.y = y; p.rotation = rot;
            pieces.add(p);
            return p;
        }

        /**
         * Starter layout in the centred 3x3 unlocked block (x 3..5, y 1..3),
         * matching the video's opening 9/54 board. The starter gear and
         * bread x2 no longer fit in the grid, so they wait in the pouch
         * with the wooden shovel and starter materials (tray holds puzzle
         * pieces only); the puzzle tray starts empty (video).
         * <pre>
         *   y=1: pick  pick  pick
         *   y=2: axe   pick  sword
         *   y=3: axe   axe   sword
         * </pre>
         */
        public static BackpackData createStarter(long seed) {
            BackpackData d = new BackpackData();
            d.initialized = true;
            d.offerSeed = seed;
            d.unlockStarterShape();
            Piece pick = d.add(PieceKind.PICKAXE, true, 3, 1, 0); pick.itemId = "minecraft:wooden_pickaxe";
            Piece axe = d.add(PieceKind.AXE, true, 3, 2, 0); axe.itemId = "minecraft:wooden_axe";
            Piece sword = d.add(PieceKind.SWORD, true, 5, 2, 0); sword.itemId = "minecraft:wooden_sword";
            // Starter gifts (supplement design) moved to the pouch: the
            // 3x3 starter block is exactly filled by the three tools.
            d.pouchAdd("puzzlebackpack:gear", 1, 1);
            d.pouchAdd("minecraft:bread", 2, 64);
            // Shovel + starter materials wait in the POUCH (tray is
            // puzzle-only); drag them from the pouch into the grid.
            d.pouchAdd("minecraft:wooden_shovel", 1, 1, ToolTier.WOOD.durability);
            d.pouchAdd("minecraft:coal", 1, 64);
            d.pouchAdd("minecraft:iron_ingot", 1, 64);
            // No free puzzle piece: video tray starts at x0, expansion
            // cells only come from upgrade cards (user hard requirement).
            return d;
        }

        public int occupiedCells() {
            int n = 0;
            for (Piece p : pieces) if (p.inGrid) n += p.cellCount();
            return n;
        }

        private static long key(int x, int y) { return ((long) x << 32) | (y & 0xffffffffL); }

        public boolean canPlace(Piece piece, int x, int y, int rotation) {
            if (piece == null || piece.kind == PieceKind.PUZZLE) return false; // puzzle pieces unlock, not occupy
            // Array occupancy (0.12.1 round2): drag preview calls this
            // every frame and DataNbt.read per piece per sync; the old
            // HashSet<Long> rebuilt the whole board each call.
            Piece[] occ = occupancyArray();
            for (int[] c : piece.cellsAt(rotation)) {
                int cx = x + c[0], cy = y + c[1];
                if (!isUnlocked(cx, cy)) return false;
                Piece at = occ[cy * GRID_W + cx];
                if (at != null && at.id != piece.id) return false;
            }
            return true;
        }

        public boolean movePiece(int id, int x, int y, int rotation) {
            Piece p = byId(id);
            if (p == null || !canPlace(p, x, y, rotation)) return false;
            p.inGrid = true; p.x = x; p.y = y; p.rotation = rotation & 3;
            return true;
        }

        /** Swap two grid pieces' positions if both fit in each other's place. */
        public boolean swapPieces(int idA, int rotA, int idB) {
            Piece a = byId(idA), b = byId(idB);
            if (a == null || b == null || a == b || !b.inGrid) return false;
            if (a.kind == PieceKind.PUZZLE || b.kind == PieceKind.PUZZLE) return false;
            int ax = a.x, ay = a.y, arot = a.rotation;
            boolean aIn = a.inGrid;
            int bx = b.x, by = b.y;
            // Tentatively remove both, then test each in the other's spot.
            a.inGrid = false; b.inGrid = false;
            boolean ok = canPlace(a, bx, by, rotA) ;
            if (ok) {
                a.inGrid = true; a.x = bx; a.y = by; a.rotation = rotA & 3;
                ok = aIn && canPlace(b, ax, ay, b.rotation);
                if (ok) { b.inGrid = true; b.x = ax; b.y = ay; }
                else { a.inGrid = aIn; a.x = ax; a.y = ay; a.rotation = arot; b.inGrid = true; }
            } else {
                a.inGrid = aIn; b.inGrid = true;
            }
            return ok;
        }

        /** Legacy: pieces no longer park in the tray (puzzle-only).
         *  Kept so old callers fail safe; server routes to the pouch. */
        public boolean pieceToTray(int id) { return false; }

        /** A tray puzzle piece may only land on locked cells. */
        public boolean canPlacePuzzle(Piece piece, int x, int y, int rotation) {
            if (piece == null || piece.kind != PieceKind.PUZZLE || piece.inGrid) return false;
            Piece[] occ = occupancyArray();
            for (int[] c : piece.cellsAt(rotation)) {
                int cx = x + c[0], cy = y + c[1];
                if (cx < 0 || cy < 0 || cx >= GRID_W || cy >= GRID_H) return false;
                if (isUnlocked(cx, cy)) return false;      // must unlock new cells
                Piece at = occ[cy * GRID_W + cx];
                if (at != null && at.id != piece.id) return false;
            }
            return true;
        }

        /** Drag a tray puzzle piece onto locked cells: unlock them, consume it. */
        public boolean placePuzzlePiece(int id, int x, int y, int rotation) {
            Piece p = byId(id);
            if (!canPlacePuzzle(p, x, y, rotation)) return false;
            for (int[] c : p.cellsAt(rotation))
                unlocked[(y + c[1]) * GRID_W + (x + c[0])] = true;
            pieces.remove(p);
            syncStageMirror();
            return true;
        }

        /**
         * Right-click split (video): a tray puzzle piece breaks into
         * smaller pieces totalling the same cells — 4 cells become two
         * DOMINOes, 3 become DOMINO + SINGLE, 2 become two SINGLEs, a
         * SINGLE cannot split. Tools can never be split; right-clicking
         * a tool cycles its mode instead. New pieces are inserted right
         * after the original (halves stay adjacent) and keep its
         * source item id.
         */
        public boolean splitPuzzle(int id) {
            Piece p = byId(id);
            if (p == null || p.kind != PieceKind.PUZZLE || p.inGrid) return false;
            p.syncPuzzleShape(); // stale size/shape must not block split
            // Full board: no locked cell can ever take the parts, and
            // splitting a recyclable DOMINO into SINGLEs would strand
            // them forever (only a DOMINO maps back to the item).
            if (unlockedCount() >= GRID_CELLS) return false;
            List<PuzzleShape> parts = switch (p.effectivePuzzleShape().cellCount) {
                case 4 -> List.of(PuzzleShape.DOMINO, PuzzleShape.DOMINO);
                case 3 -> List.of(PuzzleShape.DOMINO, PuzzleShape.SINGLE);
                case 2 -> List.of(PuzzleShape.SINGLE, PuzzleShape.SINGLE);
                default -> List.of();
            };
            if (parts.isEmpty()) return false;
            p.setPuzzleShape(parts.get(0));
            p.rotation = 0;
            int at = pieces.indexOf(p) + 1;
            for (int i = 1; i < parts.size(); i++) {
                Piece extra = new Piece(allocPieceId(), PieceKind.PUZZLE);
                extra.setPuzzleShape(parts.get(i));
                extra.itemId = p.itemId; // source item retained on every part
                pieces.add(at++, extra);
            }
            return true;
        }

        /** Right-click a tool: AUTO -> MANUAL -> DISABLED -> AUTO. */
        public boolean cycleToolMode(int id) {
            Piece p = byId(id);
            if (p == null || !p.isTool()) return false;
            p.mode = p.mode == null ? ToolMode.AUTO : p.mode.next();
            return true;
        }

        /**
         * Materials stack in one cell with a count (e.g. coal x46): adding
         * more of the same material merges into the existing piece wherever
         * it sits, otherwise a new tray piece is created.
         */
        public Piece addMaterialCount(Material material, String itemId, int count) {
            return addMaterialCount(material, itemId, count, "");
        }

        /**
         * Tag-aware merge: only pieces whose item NBT is exactly equal
         * merge, so a tagged stack never silently loses its tag (or
         * contaminates an untagged stack). Different tags of the same
         * material sit as separate pieces.
         */
        /** Grid material piece a merge would land on, or null. */
        public Piece materialMergeTarget(Material material, String tag) {
            if (material == null || material == Material.NONE) return null;
            String wantTag = tag == null ? "" : tag;
            for (Piece p : pieces)
                if (p.inGrid && p.kind == PieceKind.MATERIAL && p.material == material
                        && wantTag.equals(p.tag == null ? "" : p.tag))
                    return p; // coal and charcoal are one material gain
            return null;
        }

        /**
         * Merge up to {@code count} into the grid material piece,
         * capped at 999999; returns how many actually merged so the
         * caller keeps the remainder instead of silently losing the
         * overflow past the cap (自迭代第1批).
         */
        public int mergeMaterialCount(Material material, String itemId, int count, String tag) {
            if (count <= 0) return 0;
            Piece p = materialMergeTarget(material, tag);
            if (p == null) return 0;
            int put = (int) Math.min(count, Math.max(0L, 999999L - p.count));
            p.count += put;
            return put;
        }

        public Piece addMaterialCount(Material material, String itemId, int count, String tag) {
            if (count <= 0 || material == null || material == Material.NONE) return null;
            Piece p = materialMergeTarget(material, tag);
            if (p == null) return null; // stays in pouch until dragged in
            mergeMaterialCount(material, itemId, count, tag);
            return p;
        }

        // ---------- XP: only absorbed XP orbs, 1:1, rising thresholds ----------
        public int xpForNextLevel() { // supplement design
            int lv = Math.max(1, Math.min(10000, level));
            return 20 + 10 * (lv - 1);
        }

        /** @return levels gained */
        public int addExperienceFromOrb(int orbValue) {
            if (orbValue <= 0) return 0;
            level = Math.max(1, Math.min(10000, level)); // corrupt level: no mega-loop
            // Long math: a hacked/huge orb value must not overflow xp or
            // spin the level loop forever; level is capped far beyond play.
            long total = (long) xp + orbValue;
            int gained = 0;
            while (level < 10000 && total >= xpForNextLevel()) {
                total -= xpForNextLevel();
                level++;
                if (pendingUpgrades < 10000) pendingUpgrades++;
                gained++;
            }
            // Cap leftover xp below the next threshold (and at the same
            // 1,000,000 ceiling DataNbt clamps to): at max level a huge
            // orb must not bank an astronomical xp balance.
            long cap = Math.min(1000000L, (long) xpForNextLevel() - 1);
            xp = (int) Math.max(0, Math.min(total, cap));
            // Issue the offer NOW, server-side: the sync packet strips
            // offerSeed, so a client that has to generate the group
            // itself (seed 0) shows different cards than the server
            // honours and its first clicks get rejected (自迭代第2批).
            if (gained > 0) ensureOfferIssued();
            return gained;
        }

        // ---------- Upgrade offers ----------
        private boolean cardAvailable(UpgradeCard card) {
            return switch (card) {
                // No point offering expansion when tray pieces already fill the board.
                case BACKPACK -> unlockedCount() + trayPuzzleCells() < GRID_CELLS;
                case VITALITY -> !vitalityAtCap();
                case KILLING -> level >= KILLING_MIN_LEVEL && killingStacks < 5;
                case FRUGAL -> frugalPercent < 80;
                // Stack caps so no card dilutes the pool forever
                // (100条#44/#48).
                case BLADE -> bladeBonus < 20;
                case MINER -> minerBonus < 10;
                case HARVEST -> harvestBonus < 10;
                case MAGNET -> magnetStacks < 5;
                case SWIFT -> swiftStacks < 5;
                // Design cap (supplement): at +300% even the slowest
                // 40-tick tool is at 10 ticks and each further +5% moves
                // it by <0.2 tick, so the card leaves the pool there
                // instead of diluting late-game offers forever.
                case LOOP_SPEED, LOOP_SPEED_8 -> speedBonusPercent < 300;
                // Repair is a dead card when nothing is damaged.
                case REPAIR -> {
                    // Card text says grid tools; a damaged stranded
                    // legacy piece alone must not put it in the pool.
                    boolean damaged = false;
                    for (Piece pc : pieces)
                        if (pc.inGrid && pc.isTool()
                                && pc.durability < pc.maxDurability) { damaged = true; break; }
                    yield damaged;
                }
                default -> true;
            };
        }

        /**
         * Pre-issue the pending offer if none is issued for the current
         * offerCount, so the snapshot synced to the client (which never
         * sees offerSeed) is exactly the group the server will honour.
         * Called on level-up and on save load; choose/reroll already
         * pre-issue the next group themselves.
         */
        public void ensureOfferIssued() {
            if (pendingUpgrades <= 0) return;
            if (issuedOffer != null && issuedOfferCount == offerCount
                    && !issuedOffer.isEmpty() && issuedOffer.size() <= 3
                    && !issuedOffer.contains(null))
                return;
            issuedOffer = null; // stale/corrupt snapshot: regenerate
            upgradeChoices();
        }

        public List<UpgradeCard> upgradeChoices() {
            if (issuedOffer != null && issuedOfferCount == offerCount
                    && !issuedOffer.isEmpty() && issuedOffer.size() <= 3
                    && !issuedOffer.contains(null))
                return new ArrayList<>(issuedOffer);
            List<UpgradeCard> pool = new ArrayList<>();
            for (UpgradeCard c : UpgradeCard.values()) if (cardAvailable(c)) pool.add(c);
            // Only excluded cards still in the pool shrink it; counting
            // the whole exclusion list dropped the exclusion entirely
            // when some excluded card had since left the pool, letting
            // a reroll repeat cards it promised to replace.
            if (rerollExcluded != null && rerollExcluded.size() <= UpgradeCard.values().length) {
                long inPool = rerollExcluded.stream().filter(pool::contains).count();
                if (pool.size() - inPool >= 3) pool.removeAll(rerollExcluded);
            }
            rerollExcluded = null;
            Random rng = new Random(offerSeed * 31L + offerCount * 1000003L + level);
            // Weighted sampling without replacement (Efraimidis-Spirakis keys).
            Map<UpgradeCard, Double> keys = new HashMap<>();
            for (UpgradeCard c : pool)
                keys.put(c, -Math.log(Math.max(1e-9, rng.nextDouble())) / c.weight);
            pool.sort(Comparator.comparingDouble(keys::get));
            List<UpgradeCard> out = new ArrayList<>();
            // Supplement pity: two offers without expansion guarantee it next.
            if (choicesSinceExpansion >= Math.max(1, pityThreshold) && cardAvailable(UpgradeCard.BACKPACK))
                out.add(UpgradeCard.BACKPACK);
            for (UpgradeCard c : pool) {
                if (out.size() >= 3) break;
                if (!out.contains(c)) out.add(c);
            }
            // +5% and +8% never share a screen (+5% would be dominated).
            if (out.contains(UpgradeCard.LOOP_SPEED)
                    && out.contains(UpgradeCard.LOOP_SPEED_8)) {
                out.remove(UpgradeCard.LOOP_SPEED);
                for (UpgradeCard c : pool) {
                    if (out.size() >= 3) break;
                    if (!out.contains(c) && c != UpgradeCard.LOOP_SPEED) out.add(c);
                }
            }
            issuedOffer = new ArrayList<>(out);
            issuedOfferCount = offerCount;
            return out;
        }

        /** Track the pity counter for the offer being left behind. */
        private void noteOfferLeft(List<UpgradeCard> offer) {
            if (offer != null && offer.contains(UpgradeCard.BACKPACK)) choicesSinceExpansion = 0;
            else choicesSinceExpansion = Math.min(20, choicesSinceExpansion + 1);
        }

        /**
         * Shape decompositions for an expansion grant of {@code total}
         * cells (0.9.0): one entry is picked at random so consecutive
         * expansions hand out different puzzles. Totals 1-6 per design;
         * 7 only occurs via the no-1-cell-tail rule at level 30+.
         */
        private static List<List<PuzzleShape>> expansionDecompositions(int total) {
            return switch (total) {
                case 1 -> List.of(List.of(PuzzleShape.SINGLE));
                case 2 -> List.of(List.of(PuzzleShape.DOMINO));
                case 3 -> List.of(
                        List.of(PuzzleShape.L3),
                        List.of(PuzzleShape.I3),
                        List.of(PuzzleShape.DOMINO, PuzzleShape.SINGLE));
                case 4 -> List.of(
                        List.of(PuzzleShape.T4),
                        List.of(PuzzleShape.O4),
                        List.of(PuzzleShape.L4),
                        List.of(PuzzleShape.L3, PuzzleShape.SINGLE),
                        List.of(PuzzleShape.I3, PuzzleShape.SINGLE),
                        List.of(PuzzleShape.DOMINO, PuzzleShape.DOMINO));
                case 5 -> List.of(
                        List.of(PuzzleShape.T4, PuzzleShape.SINGLE),
                        List.of(PuzzleShape.O4, PuzzleShape.SINGLE),
                        List.of(PuzzleShape.L4, PuzzleShape.SINGLE),
                        List.of(PuzzleShape.L3, PuzzleShape.DOMINO),
                        List.of(PuzzleShape.I3, PuzzleShape.DOMINO));
                case 6 -> List.of(
                        List.of(PuzzleShape.T4, PuzzleShape.DOMINO),
                        List.of(PuzzleShape.O4, PuzzleShape.DOMINO),
                        List.of(PuzzleShape.L4, PuzzleShape.DOMINO),
                        List.of(PuzzleShape.L3, PuzzleShape.L3),
                        List.of(PuzzleShape.L3, PuzzleShape.I3),
                        List.of(PuzzleShape.I3, PuzzleShape.I3));
                case 7 -> List.of(
                        List.of(PuzzleShape.T4, PuzzleShape.L3),
                        List.of(PuzzleShape.O4, PuzzleShape.L3),
                        List.of(PuzzleShape.T4, PuzzleShape.I3),
                        List.of(PuzzleShape.L4, PuzzleShape.L3),
                        List.of(PuzzleShape.L4, PuzzleShape.I3));
                default -> List.of();
            };
        }

        /**
         * Grant one expansion card's puzzle pieces into the tray and
         * return them (empty when nothing is left to unlock). Total
         * cells follow {@link #expansionGrantCells(int, int)}; the
         * shape decomposition is random but reproducible from
         * offerSeed/offerCount/level, so server and tests agree.
         * Cells unlock only when a piece is dragged onto locked cells.
         */
        public List<Piece> grantExpansionPieces() {
            int remaining = GRID_CELLS - unlockedCount() - trayPuzzleCells();
            int total = expansionGrantCells(level, remaining);
            if (total <= 0) return List.of();
            // SplitMix-style mix so nearby seeds/counts still scatter
            // across the decomposition table.
            long z = offerSeed + 0x9E3779B97F4A7C15L * (offerCount + 1L)
                    + 0xBF58476D1CE4E5B9L * level;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            Random rng = new Random(z ^ (z >>> 31));
            List<List<PuzzleShape>> options = expansionDecompositions(total);
            List<PuzzleShape> shapes = options.get(rng.nextInt(options.size()));
            List<Piece> granted = new ArrayList<>();
            for (PuzzleShape shape : shapes) {
                Piece p = add(PieceKind.PUZZLE, false, -1, -1, 0);
                p.setPuzzleShape(shape);
                // Source item so Alt-recycle works on a full board
                // (pieceToPouch refuses pieces with no itemId).
                p.itemId = "puzzlebackpack:puzzle_piece";
                granted.add(p);
            }
            return granted;
        }

        /**
         * Bonus material bundled with a non-expansion card
         * (supplement design, 0.9.0 user feedback: upgrades gave too
         * little). Merges into a same-material grid piece when one
         * exists; otherwise goes to the pouch; whatever fits neither
         * stays as a stranded MATERIAL piece, which the server
         * migrates into the pouch or drops — never silently lost.
         */
        private void grantBonus(Material material, String itemId, int count) {
            if (count <= 0) return;
            // Merge what fits under the 999999 cap; the rest still
            // goes to the pouch / stranded piece, never silently lost.
            int merged = mergeMaterialCount(material, itemId, count, "");
            if (merged >= count) return;
            int left = pouchAdd(itemId, count - merged, 64);
            if (left > 0) {
                Piece p = add(PieceKind.MATERIAL, false, -1, -1, 0);
                p.material = material;
                p.count = left;
                p.itemId = itemId;
            }
        }

        public boolean chooseUpgrade(UpgradeCard card) {
            if (card == null || pendingUpgrades <= 0) return false;
            List<UpgradeCard> offer = upgradeChoices();
            if (!offer.contains(card)) return false;
            // Stale expansion offer: the tray filled up with puzzle
            // pieces after the offer was issued, so the grant would be
            // 0 cells and the pending upgrade would be eaten for
            // literally nothing (every other dead card at least pays
            // its bonus material). Refuse without consuming; the
            // player picks another card or rerolls (自迭代第2批).
            if (card == UpgradeCard.BACKPACK && nextStageGain() <= 0)
                return false;
            pendingUpgrades--;
            noteOfferLeft(offer);
            issuedOffer = null;
            offerCount++;
            // Every non-expansion card also bundles bonus material
            // (supplement design, see grantBonus): GEAR/HOURGLASS
            // redstone x8, MIRROR/BLADE iron x4, MINER coal x16,
            // HARVEST/FRUGAL/KILLING bone x8, LOOP_SPEED(_8) redstone
            // x4, VITALITY bone x4, REPAIR iron x2.
            switch (card) {
                case BACKPACK -> grantExpansionPieces(); // shapes into tray; unlock on drag
                case VITALITY -> {
                    if (!vitalityAtCap()) vitality++;
                    grantBonus(Material.BONE, "minecraft:bone", 4);
                }
                case LOOP_SPEED -> {   // 熟能生巧 +5%, stacks
                    speedBonusPercent += 5;
                    grantBonus(Material.REDSTONE, "minecraft:redstone", 4);
                }
                case LOOP_SPEED_8 -> { // rarer +8% version
                    speedBonusPercent += 8;
                    grantBonus(Material.REDSTONE, "minecraft:redstone", 4);
                }
                case MIRROR -> {
                    // Reward item goes to the pouch, drag it into the
                    // grid; overflow piece is migrated/dropped server-side.
                    if (pouchAdd("puzzlebackpack:mirror_shard", 1, 64) > 0)
                        add(PieceKind.MIRROR, false, -1, -1, 0).itemId = "puzzlebackpack:mirror_shard";
                    grantBonus(Material.IRON, "minecraft:iron_ingot", 4);
                }
                case GEAR -> {
                    // Reward item goes to the pouch, drag it into the
                    // grid; overflow piece is migrated/dropped server-side.
                    if (pouchAdd("puzzlebackpack:gear", 1, 64) > 0)
                        add(PieceKind.GEAR, false, -1, -1, 0).itemId = "puzzlebackpack:gear";
                    grantBonus(Material.REDSTONE, "minecraft:redstone", 8);
                }
                case HOURGLASS -> {
                    // Reward item goes to the pouch, drag it into the
                    // grid; overflow piece is migrated/dropped server-side.
                    if (pouchAdd("puzzlebackpack:hourglass", 1, 64) > 0)
                        add(PieceKind.HOURGLASS, false, -1, -1, 0).itemId = "puzzlebackpack:hourglass";
                    grantBonus(Material.REDSTONE, "minecraft:redstone", 8);
                }
                // Clamp like FRUGAL/VITALITY: a stale issued offer at
                // 5 stacks must not push past the card's stated cap.
                case KILLING -> {
                    killingStacks = Math.min(5, killingStacks + 1);
                    grantBonus(Material.BONE, "minecraft:bone", 8);
                }
                case REPAIR -> {
                    // Grid tools only, as the card text states (pouch /
                    // stranded tools are not repaired).
                    for (Piece p : pieces)
                        if (p.inGrid && p.isTool()) p.durability = p.maxDurability;
                    grantBonus(Material.IRON, "minecraft:iron_ingot", 2);
                }
                case BLADE -> {
                    bladeBonus = Math.min(20, bladeBonus + 2);
                    grantBonus(Material.IRON, "minecraft:iron_ingot", 4);
                }
                case MINER -> {
                    minerBonus = Math.min(10, minerBonus + 1);
                    grantBonus(Material.COAL, "minecraft:coal", 16);
                }
                case HARVEST -> {
                    harvestBonus = Math.min(10, harvestBonus + 1);
                    grantBonus(Material.BONE, "minecraft:bone", 8);
                }
                case FRUGAL -> {
                    frugalPercent = Math.min(80, frugalPercent + 20);
                    grantBonus(Material.BONE, "minecraft:bone", 8);
                }
                case MAGNET -> {
                    magnetStacks = Math.min(5, magnetStacks + 1);
                    grantBonus(Material.IRON, "minecraft:iron_ingot", 4);
                }
                case SWIFT -> {
                    swiftStacks = Math.min(5, swiftStacks + 1);
                    grantBonus(Material.REDSTONE, "minecraft:redstone", 4);
                }
            }
            // Pre-issue the next offer now (after the card's effect, so
            // pool availability is current): the snapshot synced to the
            // client is then exactly what the server will honour, instead
            // of each side generating its own group on next open.
            if (pendingUpgrades > 0) upgradeChoices();
            return true;
        }

        /** Reroll cost in gold ingots; server layer syncs this from
         *  ModConfig before handling actions (default = video 2). */
        public transient int rerollGoldCost = 2;
        public transient int pityThreshold = 2;

        /** Reroll: gold ingots from the pouch, all three cards replaced. */
        public boolean reroll() {
            int cost = Math.max(0, rerollGoldCost);
            if (pendingUpgrades <= 0) return false;
            if (pouchCount("minecraft:gold_ingot") < cost) return false;
            List<UpgradeCard> previous = upgradeChoices();
            noteOfferLeft(previous);
            pouchConsume("minecraft:gold_ingot", cost);
            rerollExcluded = previous;
            issuedOffer = null;
            offerCount++;
            // Pre-issue the rerolled group immediately (consumes
            // rerollExcluded) so the synced snapshot and the server's
            // honoured offer are the same three cards.
            upgradeChoices();
            return true;
        }

        // ---------- Pouch (real independent 6 slots) ----------
        /** Q-drop amount: one item, or the whole stack with Shift+Q. */
        public static int pouchDropCount(int slotCount, boolean wholeStack) {
            if (slotCount <= 0) return 0;
            return wholeStack ? slotCount : 1;
        }

        public int pouchCount(String itemId) {
            long n = 0;
            for (PouchSlot s : pouch) if (!s.empty() && s.itemId.equals(itemId)) n += s.count;
            return (int) Math.min(Integer.MAX_VALUE, n);
        }

        public boolean pouchCanFit(String itemId, int count, int maxStack) {
            return pouchCanFit(itemId, count, maxStack, "");
        }
        public boolean pouchCanFit(String itemId, int count, int maxStack, String tag) {
            return pouchCanFit(itemId, count, maxStack, -1, tag);
        }
        /**
         * Durability-aware fit check: merge space only counts slots the
         * item could actually merge into (same id, tag AND durability,
         * matching pouchAdd), so the pre-check never promises room the
         * add then refuses.
         */
        public boolean pouchCanFit(String itemId, int count, int maxStack, int durability, String tag) {
            if (itemId == null || itemId.isEmpty() || count <= 0 || maxStack <= 0) return false;
            String want = tag == null ? "" : tag;
            long space = 0; // maxStack can be Integer.MAX_VALUE in corrupt calls
            for (PouchSlot s : pouch) {
                if (s.empty()) space += maxStack;
                else if (s.itemId.equals(itemId) && s.durability == durability
                        && want.equals(s.tag == null ? "" : s.tag))
                    space += Math.max(0, maxStack - s.count);
            }
            return space >= count;
        }

        /** @return remainder that did not fit (stays on the ground) */
        public int pouchAdd(String itemId, int count, int maxStack) {
            return pouchAdd(itemId, count, maxStack, -1);
        }

        /** Tool-aware add: remaining durability survives the pouch round-trip. */
        public int pouchAdd(String itemId, int count, int maxStack, int durability) {
            return pouchAdd(itemId, count, maxStack, durability, "");
        }
        /** Full add: durability + item NBT (enchantments) survive the pouch. */
        public int pouchAdd(String itemId, int count, int maxStack, int durability, String tag) {
            String wantTag = tag == null ? "" : tag;
            if (itemId == null || itemId.isEmpty() || count <= 0 || maxStack <= 0)
                return Math.max(0, count);
            int left = count;
            for (PouchSlot s : pouch) {
                if (left <= 0) break;
                if (!s.empty() && s.itemId.equals(itemId) && s.count < maxStack
                        && s.durability == durability
                        && wantTag.equals(s.tag == null ? "" : s.tag)) {
                    int put = Math.min(left, maxStack - s.count);
                    s.count += put; left -= put;
                }
            }
            for (PouchSlot s : pouch) {
                if (left <= 0) break;
                if (s.empty()) {
                    int put = Math.min(left, maxStack);
                    s.itemId = itemId; s.count = put; s.durability = durability;
                    s.tag = wantTag; s.mode = ""; left -= put; // no stale mode inheritance
                }
            }
            return left;
        }

        /** One-click pouch tidy (100条#24): merge identical stacks
         *  (same id/tag/durability/mode, cap 64) and sort by item id
         *  then count desc. Returns true when anything moved. */
        public boolean sortPouch() { return sortPouch(id -> 64); }

        /** maxStackOf: per-item stack cap from the registry layer;
         *  merging past it (swords to 2, eggs to 32) made read-back
         *  clamp delete the overflow on relog (0.12.3 audit). */
        public boolean sortPouch(java.util.function.Function<String, Integer> maxStackOf) {
            java.util.List<PouchSlot> items = new java.util.ArrayList<>();
            for (PouchSlot s : pouch) {
                if (s.empty()) continue;
                int cap = Math.max(1, Math.min(64,
                        maxStackOf.apply(s.itemId)));
                PouchSlot found = null;
                for (PouchSlot it : items)
                    if (it.itemId.equals(s.itemId) && it.durability == s.durability
                            && java.util.Objects.equals(it.tag, s.tag)
                            && java.util.Objects.equals(it.mode, s.mode)
                            && it.count < cap) { found = it; break; }
                if (found == null) {
                    PouchSlot copy = new PouchSlot();
                    copy.itemId = s.itemId; copy.count = s.count;
                    copy.durability = s.durability; copy.tag = s.tag;
                    copy.mode = s.mode;
                    items.add(copy);
                } else {
                    int put = Math.min(cap - found.count, s.count);
                    found.count += put;
                    if (put < s.count) {
                        PouchSlot copy = new PouchSlot();
                        copy.itemId = s.itemId; copy.count = s.count - put;
                        copy.durability = s.durability; copy.tag = s.tag;
                        copy.mode = s.mode;
                        items.add(copy);
                    }
                }
            }
            items.sort(java.util.Comparator
                    .comparing((PouchSlot s) -> s.itemId)
                    .thenComparingInt(s -> -s.count));
            boolean changed = false;
            for (int i = 0; i < pouch.length; i++) {
                PouchSlot want = i < items.size() ? items.get(i) : null;
                PouchSlot cur = pouch[i];
                if (want == null) {
                    if (!cur.empty()) { cur.clear(); changed = true; }
                } else if (cur.empty() || !cur.itemId.equals(want.itemId)
                        || cur.count != want.count
                        || cur.durability != want.durability
                        || !java.util.Objects.equals(cur.tag, want.tag)
                        || !java.util.Objects.equals(cur.mode, want.mode)) {
                    cur.itemId = want.itemId; cur.count = want.count;
                    cur.durability = want.durability; cur.tag = want.tag;
                    cur.mode = want.mode;
                    changed = true;
                }
            }
            return changed;
        }

        public boolean pouchConsume(String itemId, int count) {
            if (count <= 0 || pouchCount(itemId) < count) return false;
            int left = count;
            for (PouchSlot s : pouch) {
                if (left <= 0) break;
                if (!s.empty() && s.itemId.equals(itemId)) {
                    int take = Math.min(left, s.count);
                    s.count -= take; left -= take;
                    if (s.count <= 0) s.clear();
                }
            }
            return true;
        }

        // ---------- Building slot ----------
        /** Only block items are accepted by the MC layer (bucket rejected). */
        public int buildingAdd(String itemId, int count) {
            return buildingAdd(itemId, count, "");
        }
        public int buildingAdd(String itemId, int count, String tag) {
            return buildingAdd(itemId, count, tag, BUILDING_MAX);
        }
        /**
         * Max-stack-aware add: items stacking below 64 (e.g. banners)
         * must not fill the slot past their own stack size, or the
         * excess would be clamped away on next load (DataNbt enforces
         * the same cap). Callers with item info should pass maxStack.
         */
        public int buildingAdd(String itemId, int count, String tag, int maxStack) {
            if (itemId == null || itemId.isEmpty() || count <= 0) return Math.max(0, count);
            String want = tag == null ? "" : tag;
            if (buildingCount > 0 && (!(buildingItemId == null ? "" : buildingItemId).equals(itemId)
                    || !want.equals(buildingTag == null ? "" : buildingTag))) return count;
            int cap = Math.min(BUILDING_MAX, maxStack > 0 ? maxStack : BUILDING_MAX);
            int put = Math.min(count, Math.max(0, cap - buildingCount));
            if (put > 0) { buildingItemId = itemId; buildingCount += put; buildingTag = want; }
            return count - put;
        }
        public boolean buildingTakeOne() {
            if (buildingCount <= 0) return false;
            if (--buildingCount <= 0) { buildingCount = 0; buildingItemId = ""; buildingTag = ""; }
            return true;
        }

        /**
         * Best mining tools of a kind: harvest-capable first, then by
         * effective mining speed (score supplied by the MC layer so
         * Efficiency counts), ties by tier then id. Selecting by tier
         * ordinal alone made gold tools dead weight whenever a stone+
         * tool existed (gold mineSpeed 12 beats even netherite 9, but
         * its ordinal sits below stone), negating gold's fast/fragile
         * niche; selecting by speed alone would send a gold pick at
         * diamond ore it cannot harvest while a diamond pick waits.
         * Returns the equally-best group (for round-robin), sorted by
         * id; empty when no usable tool of the kind exists. When no
         * candidate can harvest, the highest-harvest group is returned
         * so callers keep their cancel / no-drop behaviour.
         */
        public List<Piece> bestTools(PieceKind kind, int neededTier,
                boolean autoOnly, boolean readyOnly,
                java.util.function.ToDoubleFunction<Piece> score) {
            // Single pass, no intermediate lists/streams (0.12.1 perf:
            // runs on every break-speed check, both sides, while
            // mining). Semantics unchanged: harvest-capable group
            // first (else highest-harvest group), then best score,
            // then best tier ordinal, ties by id. Score is computed
            // exactly once per candidate that survives the harvest
            // filter -- the MC-layer score reads enchantments.
            // First find the harvest bar: neededTier if anyone meets
            // it, else the best harvest level present.
            int bestHarvest = -1;
            boolean anyCapable = false;
            for (Piece p : pieces) {
                if (!p.inGrid || p.kind != kind || p.broken()
                        || p.mode == ToolMode.DISABLED || p.tier == null) continue;
                if (autoOnly && p.mode != ToolMode.AUTO) continue;
                if (readyOnly && p.cooldown > 0) continue;
                int h = p.tier.harvestLevel();
                if (h > bestHarvest) bestHarvest = h;
                if (h >= neededTier) anyCapable = true;
            }
            List<Piece> out = new ArrayList<>();
            if (bestHarvest < 0) return out;
            int harvestBar = anyCapable ? neededTier : bestHarvest;
            double bestScore = Double.NEGATIVE_INFINITY;
            int bestOrdinal = -1;
            for (Piece p : pieces) {
                if (!p.inGrid || p.kind != kind || p.broken()
                        || p.mode == ToolMode.DISABLED || p.tier == null) continue;
                if (autoOnly && p.mode != ToolMode.AUTO) continue;
                if (readyOnly && p.cooldown > 0) continue;
                if (p.tier.harvestLevel() < harvestBar) continue;
                double sc = score.applyAsDouble(p);
                int ord = p.tier.ordinal();
                if (sc > bestScore + 1e-9
                        || (Math.abs(sc - bestScore) <= 1e-9 && ord > bestOrdinal)) {
                    bestScore = sc; bestOrdinal = ord;
                    out.clear(); out.add(p);
                } else if (Math.abs(sc - bestScore) <= 1e-9 && ord == bestOrdinal) {
                    out.add(p);
                }
            }
            out.sort(Comparator.comparingInt(p -> p.id));
            return out;
        }

        /** Single best mining tool, or null (see bestTools). */
        public Piece bestTool(PieceKind kind, int neededTier,
                boolean autoOnly, boolean readyOnly,
                java.util.function.ToDoubleFunction<Piece> score) {
            List<Piece> group = bestTools(kind, neededTier, autoOnly, readyOnly, score);
            return group.isEmpty() ? null : group.get(0);
        }

        /**
         * Ready AUTO swords, strongest first. Sword hits on one target
         * share a 10-tick window, so grid order must not let a weak
         * sword consume the window ahead of a stronger ready one
         * (manual attacks already pick best damage).
         */
        /** Cheap readiness probe so the server can search for targets
         *  before paying the sort (0.12.1 round2). */
        public boolean hasReadyAutoSword() {
            for (Piece p : pieces)
                if (p.inGrid && p.kind == PieceKind.SWORD && !p.broken()
                        && p.cooldown <= 0 && p.mode == ToolMode.AUTO) return true;
            return false;
        }

        public List<Piece> readyAutoSwords() {
            List<Piece> out = new ArrayList<>();
            for (Piece p : pieces)
                if (p.inGrid && p.kind == PieceKind.SWORD && !p.broken()
                        && p.cooldown <= 0 && p.mode == ToolMode.AUTO) out.add(p);
            // Called every 2 ticks per player: with no ready sword
            // (the common idle case) the occupancy map was built and
            // thrown away every call (自迭代第9批).
            if (out.isEmpty()) return out;
            Piece[] occ = occupancyArray();
            // Precompute damage/cooldown once per sword into parallel
            // arrays and sort indices: no HashMap boxing, no comparator
            // recomputation (0.12.1 perf; runs every 2 ticks).
            int n = out.size();
            int[] damage = new int[n];
            int[] cooldown = new int[n];
            Integer[] order = new Integer[n];
            for (int i = 0; i < n; i++) {
                damage[i] = swordDamage(out.get(i), occ);
                cooldown[i] = effectiveCooldown(out.get(i), occ);
                order[i] = i;
            }
            java.util.Arrays.sort(order, (a, b) -> {
                if (damage[a] != damage[b]) return Integer.compare(damage[b], damage[a]);
                if (cooldown[a] != cooldown[b]) return Integer.compare(cooldown[a], cooldown[b]);
                return Integer.compare(out.get(a).id, out.get(b).id);
            });
            List<Piece> sorted = new ArrayList<>(n);
            for (int i : order) sorted.add(out.get(i));
            return sorted;
        }

        // ---------- Adjacency bonuses ----------
        /**
         * Occupancy as a flat Piece[54] (index y*9+x), built once per
         * adjacency query. 0.12.1 perf: replaces HashMap<Long,Piece>
         * (a boxed Long + hash per cell) on every hot path -- HUD
         * frame, auto-sword scan, sync rebuild, tool trigger.
         * Out-of-board cells (corrupt saves) are skipped: they cannot
         * grant adjacency bonuses from outside the board.
         */
        public Piece[] occupancyArray() {
            Piece[] occ = new Piece[GRID_CELLS];
            for (Piece p : pieces) {
                if (!p.inGrid) continue;
                for (int[] c : p.cells()) {
                    int cx = p.x + c[0], cy = p.y + c[1];
                    if (cx >= 0 && cy >= 0 && cx < GRID_W && cy < GRID_H)
                        occ[cy * GRID_W + cx] = p;
                }
            }
            return occ;
        }
        private static Piece occAt(Piece[] occ, int x, int y) {
            return (x >= 0 && y >= 0 && x < GRID_W && y < GRID_H)
                    ? occ[y * GRID_W + x] : null;
        }
        /** Legacy map view (tests/compat); hot paths use occupancyArray. */
        public Map<Long, Piece> occupancyMap() {
            Piece[] occ = occupancyArray();
            Map<Long, Piece> map = new HashMap<>();
            for (int y = 0; y < GRID_H; y++)
                for (int x = 0; x < GRID_W; x++) {
                    Piece p = occ[y * GRID_W + x];
                    if (p != null) map.put(key(x, y), p);
                }
            return map;
        }
        private Piece[] toArray(Map<Long, Piece> occ) {
            if (occ == null) return occupancyArray();
            Piece[] arr = new Piece[GRID_CELLS];
            for (var e : occ.entrySet()) {
                int x = (int) (e.getKey() >> 32), y = (int) (long) e.getKey();
                if (x >= 0 && y >= 0 && x < GRID_W && y < GRID_H)
                    arr[y * GRID_W + x] = e.getValue();
            }
            return arr;
        }

        /** Materials whose bonus applies to this tool, incl. mirror copies. */
        public List<Material> materialsFor(Piece tool) {
            return materialsFor(tool, occupancyArray());
        }
        public List<Material> materialsFor(Piece tool, Map<Long, Piece> occ) {
            return materialsFor(tool, toArray(occ));
        }
        public List<Material> materialsFor(Piece tool, Piece[] occ) {
            List<Material> out = new ArrayList<>(4);
            if (tool == null || !tool.inGrid) return out;
            if (occ == null) occ = occupancyArray();
            // Dedupe without HashSets (0.12.1 perf): a tool touches at
            // most 8 side cells, so linear scans of tiny int arrays win.
            int[] seenDirect = new int[8]; int nDirect = 0;
            int[] seenMirror = new int[8]; int nMirror = 0;
            // Direct kinds dedupe among themselves only: a mirror copy
            // of the same kind still stacks on top (video + tests).
            Material[] directKinds = new Material[4]; int nKinds = 0;
            for (int[] c : tool.cells()) {
                int cx = tool.x + c[0], cy = tool.y + c[1];
                for (int dir = -1; dir <= 1; dir += 2) {   // left/right only
                    Piece n = occAt(occ, cx + dir, cy);
                    if (n == null) continue;
                    if (n.kind == PieceKind.MATERIAL) {
                        // A multi-cell tool touching one material twice
                        // still only gains its bonus once; same material
                        // kind from two pieces also counts once. An
                        // empty (count <= 0, corrupt) stack grants nothing.
                        if (n.count <= 0) continue;
                        boolean dup = false;
                        for (int i = 0; i < nDirect; i++) if (seenDirect[i] == n.id) dup = true;
                        for (int i = 0; i < nKinds; i++) if (directKinds[i] == n.material) dup = true;
                        if (dup) continue;
                        if (nDirect < seenDirect.length) seenDirect[nDirect++] = n.id;
                        if (nKinds < directKinds.length) directKinds[nKinds++] = n.material;
                        out.add(n.material);
                    } else if (dir < 0 && n.kind == PieceKind.MIRROR) {
                        // Card text: copy the LEFT material gain. Only
                        // material - mirror - tool (left to right) counts;
                        // the copy stacks with direct gains and other mirrors.
                        boolean dup = false;
                        for (int i = 0; i < nMirror; i++) if (seenMirror[i] == n.id) dup = true;
                        if (dup) continue;
                        if (nMirror < seenMirror.length) seenMirror[nMirror++] = n.id;
                        Piece far = occAt(occ, cx - 2, cy);
                        if (far != null && far.kind == PieceKind.MATERIAL
                                && far.count > 0)
                            out.add(far.material);
                    }
                }
            }
            return out;
        }

        /** All tools touching any cell of this piece (4-direction, one scan). */
        public List<Piece> neighbouringTools(Piece piece) {
            return neighbouringTools(piece, occupancyArray());
        }
        public List<Piece> neighbouringTools(Piece piece, Map<Long, Piece> occ) {
            return neighbouringTools(piece, toArray(occ));
        }
        public List<Piece> neighbouringTools(Piece piece, Piece[] occ) {
            return scanNeighbours(piece, occ, true, p -> p.isTool());
        }

        /** Gears touching a piece on its left/right only (video). */
        public List<Piece> sideGears(Piece piece) { return sideGears(piece, occupancyArray()); }
        public List<Piece> sideGears(Piece piece, Map<Long, Piece> occ) {
            return sideGears(piece, toArray(occ));
        }
        public List<Piece> sideGears(Piece piece, Piece[] occ) {
            return scanNeighbours(piece, occ, false, p -> p.kind == PieceKind.GEAR);
        }
        /** Tools touching a piece on its left/right only. */
        public List<Piece> sideTools(Piece piece) { return sideTools(piece, occupancyArray()); }
        public List<Piece> sideTools(Piece piece, Map<Long, Piece> occ) {
            return sideTools(piece, toArray(occ));
        }
        public List<Piece> sideTools(Piece piece, Piece[] occ) {
            return scanNeighbours(piece, occ, false, p -> p.isTool());
        }
        private List<Piece> scanNeighbours(Piece piece, Piece[] occ,
                boolean fourDir, java.util.function.Predicate<Piece> accept) {
            List<Piece> out = new ArrayList<>(4);
            if (piece == null || !piece.inGrid) return out;
            if (occ == null) occ = occupancyArray();
            for (int[] c : piece.cells()) {
                int cx = piece.x + c[0], cy = piece.y + c[1];
                // left/right always; up/down only for 4-direction scans.
                for (int d = 0; d < (fourDir ? 4 : 2); d++) {
                    int nx = cx + (d == 0 ? -1 : d == 1 ? 1 : 0);
                    int ny = cy + (d == 2 ? -1 : d == 3 ? 1 : 0);
                    Piece n = occAt(occ, nx, ny);
                    if (n == null || n.id == piece.id || !accept.test(n)) continue;
                    boolean dup = false;
                    for (Piece q : out) if (q.id == n.id) { dup = true; break; }
                    if (!dup) out.add(n);
                }
            }
            return out;
        }
        public boolean gearAdjacent(Piece tool) {
            return !sideGears(tool).isEmpty();
        }

        public int cooldownReductionPercent(Piece tool) {
            return cooldownReductionPercent(tool, occupancyArray());
        }
        public int cooldownReductionPercent(Piece tool, Map<Long, Piece> occ) {
            return cooldownReductionPercent(tool, toArray(occ));
        }
        public int cooldownReductionPercent(Piece tool, Piece[] occ) {
            int pct = 0;
            for (Material m : materialsFor(tool, occ)) {
                if (m == Material.COAL) pct += 20;       // supplement values
                else if (m == Material.REDSTONE) pct += 15;
            }
            return Math.min(80, pct);
        }

        public int effectiveCooldown(Piece tool) {
            return effectiveCooldown(tool, occupancyArray());
        }
        public int effectiveCooldown(Piece tool, Map<Long, Piece> occ) {
            return effectiveCooldown(tool, toArray(occ));
        }
        public int effectiveCooldown(Piece tool, Piece[] occ) {
            if (tool == null || tool.tier == null) return 20;
            double cd = tool.tier.baseCooldown(tool.kind);
            cd *= (100 - cooldownReductionPercent(tool, occ)) / 100.0;
            // Clamp: a corrupt -100% would divide by zero (cooldown = MAX).
            int speed = Math.max(0, Math.min(100000, speedBonusPercent));
            cd *= 100.0 / (100 + speed);     // loop speed +5/+8 stacks
            // Round, not ceil: ceil made the first +5% card a no-op for
            // every tool with base cooldown <= 20 ticks (9 of 24
            // tier/kind combos, e.g. netherite sword 20 -> ceil(19.04)
            // = 20) and +8% a no-op for the 12-tick netherite shovel.
            // Rounding tracks the nominal percent at every base value.
            return Math.max(4, (int) Math.round(cd));
        }

        public int swordDamage(Piece sword) { return swordDamage(sword, occupancyArray()); }
        public int swordDamage(Piece sword, Map<Long, Piece> occ) {
            return swordDamage(sword, toArray(occ));
        }
        public int swordDamage(Piece sword, Piece[] occ) {
            if (sword == null || sword.tier == null) return 0;
            long dmg = (long) sword.tier.swordDamage
                    + Math.max(0, Math.min(100000, bladeBonus));
            for (Material m : materialsFor(sword, occ)) {
                if (m == Material.IRON) dmg += 2;
                // Bone: supplement value. It must not grant XP, because
                // XP only ever comes from absorbed XP orbs (hard rule).
                else if (m == Material.BONE) dmg += 1;
            }
            return (int) Math.min(Integer.MAX_VALUE, dmg);
        }

        /** Killing card heal per sword kill (supplement effect). */
        public float killHealAmount() { return Math.max(0, Math.min(5, killingStacks)) * 1.0f; }

        /**
         * A tool triggered: every gear touching it makes the OTHER tools
         * touching that gear cut their remaining cooldown by 2 seconds
         * (perpetual gear: neighbouring tools reduce each other).
         */
        public void onToolTriggered(Piece tool) {
            // Only a working grid tool triggers: disabled / broken /
            // non-tool / non-grid pieces never cut neighbours or reset
            // their own cooldown (same out-of-the-loop rule the
            // hourglass applies; a stranded tray tool triggering used
            // to reset its cooldown for free, 自迭代第8批).
            if (tool == null || !tool.isTool() || !tool.inGrid
                    || tool.mode == ToolMode.DISABLED
                    || tool.broken()) return;
            Piece[] occ = occupancyArray(); // one scan for the whole trigger
            tool.cooldown = effectiveCooldown(tool, occ);
            // Deduped: two gears touching the same other tool still
            // cut it only once per trigger (pre-0.12.1 semantics).
            int[] cutIds = new int[16]; int nCut = 0;
            for (Piece gear : sideGears(tool, occ))
                for (Piece other : sideTools(gear, occ)) {
                    if (other.id == tool.id
                            || other.mode == ToolMode.DISABLED || other.broken())
                        continue;
                    boolean dup = false;
                    for (int i = 0; i < nCut; i++) if (cutIds[i] == other.id) dup = true;
                    if (dup) continue;
                    if (nCut == cutIds.length)
                        cutIds = java.util.Arrays.copyOf(cutIds, nCut * 2);
                    cutIds[nCut++] = other.id;
                    other.cooldown = Math.max(0, other.cooldown - 40);
                }
        }

        /**
         * Advance cooldowns one tick.
         * @return true when an hourglass actually cleared a running
         *         cooldown -- the server syncs then, instead of the
         *         old once-a-second correction sync while anything
         *         was cooling (0.12.1 perf). Client mirror ignores it:
         *         its own hourglass phase may differ, the sync that
         *         follows the server's clear overwrites it.
         */
        public boolean tickCooldowns() {
            tickCounter++;
            for (Piece p : pieces) if (p.cooldown > 0) p.cooldown--;
            boolean cleared = false;
            // Hourglass: every 10s refresh cooldowns of neighbouring tools.
            if (tickCounter % HOURGLASS_PERIOD_TICKS == 0) {
                Piece[] occ = null; // shared by all hourglasses
                for (Piece h : pieces) {
                    if (h.kind != PieceKind.HOURGLASS || !h.inGrid) continue;
                    if (occ == null) occ = occupancyArray();
                    // Disabled / broken tools are out of the loop: the
                    // hourglass must not refresh (or revive) them.
                    for (Piece p : neighbouringTools(h, occ))
                        if (p.mode != ToolMode.DISABLED && !p.broken()
                                && p.cooldown > 0) {
                            p.cooldown = 0;
                            cleared = true;
                        }
                }
            }
            return cleared;
        }

        /** Durability use with FRUGAL card; rng in [0,100). @return true if consumed */
        public boolean useDurability(Piece tool, int rng) {
            if (tool == null || !tool.isTool() || tool.durability <= 0) return false;
            if (Math.max(0, Math.min(99, rng))
                    < Math.max(0, Math.min(100, frugalPercent))) return false;
            tool.durability--;
            return true;
        }
    }
}
