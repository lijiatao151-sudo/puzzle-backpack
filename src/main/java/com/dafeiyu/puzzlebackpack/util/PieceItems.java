package com.dafeiyu.puzzlebackpack.util;

import com.dafeiyu.puzzlebackpack.PuzzleBackpackMod;
import com.dafeiyu.puzzlebackpack.core.Core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.*;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraftforge.registries.ForgeRegistries;

/** Mapping between vanilla items and puzzle pieces. */
public final class PieceItems {
    private PieceItems() {}

    // 0.12.1 perf: registry lookups cached both ways. Registries are
    // frozen after mod loading, so id<->Item never changes; idOf ran
    // per pouch sweep slot and itemOf per icon stack per frame.
    private static final java.util.Map<String, Item> ITEM_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<Item, String> ID_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static String idOf(ItemStack stack) {
        Item item = stack.getItem();
        String hit = ID_CACHE.get(item);
        if (hit != null) return hit;
        ResourceLocation rl = ForgeRegistries.ITEMS.getKey(item);
        String id = rl == null ? "" : rl.toString();
        if (!id.isEmpty()) ID_CACHE.put(item, id);
        return id;
    }

    public static Item itemOf(String id) {
        if (id == null || id.isEmpty()) return Items.AIR;
        Item hit = ITEM_CACHE.get(id);
        if (hit != null) return hit;
        // Corrupt saves may hold invalid ids; never throw on render/route.
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null) return Items.AIR;
        Item item = ForgeRegistries.ITEMS.getValue(rl);
        if (item == null) return Items.AIR;
        ITEM_CACHE.put(id, item);
        return item;
    }

    public static ItemStack stackOf(String id, int count) {
        Item item = itemOf(id);
        return item == Items.AIR || count <= 0 ? ItemStack.EMPTY
                : new ItemStack(item, count);
    }

    /**
     * Parsed-SNBT cache. stackOf/iconStack run per frame (HUD, backpack
     * screen, orbit fallback) and per tick (mining efficiency, sword
     * enchantments); re-parsing the same tag string every call is pure
     * waste. Bounded access-order map; callers always get a copy, so
     * mutating a stack's tag can never poison the cache. Oversized tags
     * are parsed but never cached (one huge string must not pin memory).
     */
    private static final int TAG_CACHE_MAX = 128;
    private static final java.util.Map<String, CompoundTag> TAG_CACHE =
            java.util.Collections.synchronizedMap(
                    new java.util.LinkedHashMap<>(64, 0.75f, true) {
                        @Override protected boolean removeEldestEntry(
                                java.util.Map.Entry<String, CompoundTag> e) {
                            return size() > TAG_CACHE_MAX;
                        }
                    });

    private static CompoundTag parseTagCached(String tag) throws Exception {
        if (tag.length() <= 8192) {
            CompoundTag hit = TAG_CACHE.get(tag);
            if (hit != null) return hit.copy();
            CompoundTag parsed = TagParser.parseTag(tag);
            TAG_CACHE.put(tag, parsed.copy());
            return parsed;
        }
        return TagParser.parseTag(tag);
    }

    /** Serialized item NBT (enchantments, name, contents); "" when none. */
    public static String tagOf(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.hasTag()) return "";
        CompoundTag tag = stack.getTag().copy();
        // Durability is tracked separately (Piece/PouchSlot.durability);
        // a stale Damage in the tag must never roll it back.
        tag.remove("Damage");
        return tag.isEmpty() ? "" : tag.toString();
    }

    /** Stack with serialized NBT re-applied; corrupt tags are dropped. */
    public static ItemStack stackOf(String id, int count, String tag) {
        ItemStack stack = stackOf(id, count);
        if (!stack.isEmpty() && tag != null && !tag.isEmpty()) {
            try { stack.setTag(parseTagCached(tag)); }
            catch (Exception | StackOverflowError e) {
                /* corrupt / absurdly nested tag: keep plain stack */
            }
        }
        return stack;
    }

    /**
     * Enchantment levels by stored tag string. enchantLevel runs on
     * hot paths (mining score per break-speed check, six lookups per
     * sword hit, HUD cooldowns); building an icon stack and scanning
     * its enchantment list per lookup was pure waste. Levels depend
     * only on the tag's Enchantments list, not on the item type.
     * Bounded access-order map like TAG_CACHE; oversized tags are
     * read directly and never cached (自迭代第9批).
     */
    private static final java.util.Map<String, java.util.Map<Enchantment, Integer>>
            ENCHANT_CACHE = java.util.Collections.synchronizedMap(
                    new java.util.LinkedHashMap<>(64, 0.75f, true) {
                        @Override protected boolean removeEldestEntry(
                                java.util.Map.Entry<String,
                                        java.util.Map<Enchantment, Integer>> e) {
                            return size() > TAG_CACHE_MAX;
                        }
                    });

    /** Enchantment level on a piece's stored item NBT (0 when absent). */
    public static int enchantLevel(Piece p, Enchantment enchantment) {
        if (p == null || enchantment == null || p.tag == null || p.tag.isEmpty())
            return 0;
        if (p.tag.length() > 8192)
            return EnchantmentHelper.getItemEnchantmentLevel(enchantment, iconStack(p));
        java.util.Map<Enchantment, Integer> levels = ENCHANT_CACHE.get(p.tag);
        if (levels == null) {
            levels = EnchantmentHelper.getEnchantments(iconStack(p));
            ENCHANT_CACHE.put(p.tag, levels);
        }
        return levels.getOrDefault(enchantment, 0);
    }

    public static boolean isBlockItem(String id) {
        return itemOf(id) instanceof BlockItem;
    }

    private static ToolTier tierOf(Item item, String id) {
        if (item instanceof TieredItem t) {
            if (t.getTier() == Tiers.NETHERITE) return ToolTier.NETHERITE;
            if (t.getTier() == Tiers.DIAMOND) return ToolTier.DIAMOND;
            if (t.getTier() == Tiers.IRON) return ToolTier.IRON;
            if (t.getTier() == Tiers.STONE) return ToolTier.STONE;
            if (t.getTier() == Tiers.GOLD) return ToolTier.GOLD;
            if (t.getTier() == Tiers.WOOD) return ToolTier.WOOD;
        }
        if (id.contains("golden") || id.contains("gold_")) return ToolTier.GOLD;
        if (id.contains("netherite")) return ToolTier.NETHERITE;
        if (id.contains("diamond")) return ToolTier.DIAMOND;
        if (id.contains("iron")) return ToolTier.IRON;
        if (id.contains("stone")) return ToolTier.STONE;
        return ToolTier.WOOD;
    }

    /**
     * Convert one pouch item into a tray piece, or null if it cannot become
     * a piece (gold ingots stay currency, blocks go to the building slot).
     * Tool durability is restored by the caller from the pouch slot.
     */
    public static Piece toPiece(String itemId, int newId) {
        Item item = itemOf(itemId);
        if (item == Items.AIR) return null;
        Piece p = null;
        if (item instanceof SwordItem) p = new Piece(newId, PieceKind.SWORD);
        // Hoes join the axe division (supplement mapping, 0.12.1):
        // video shows no hoe, but a hoe that cannot enter the grid
        // at all was a dead item; leaves/bamboo are its fast blocks.
        else if (item instanceof AxeItem || item instanceof HoeItem)
            p = new Piece(newId, PieceKind.AXE);
        else if (item instanceof PickaxeItem) p = new Piece(newId, PieceKind.PICKAXE);
        else if (item instanceof ShovelItem) p = new Piece(newId, PieceKind.SHOVEL);
        else if (item == PuzzleBackpackMod.GEAR.get()) p = new Piece(newId, PieceKind.GEAR);
        else if (item == PuzzleBackpackMod.MIRROR_SHARD.get()) p = new Piece(newId, PieceKind.MIRROR);
        else if (item == PuzzleBackpackMod.HOURGLASS.get()) p = new Piece(newId, PieceKind.HOURGLASS);
        else if (item == PuzzleBackpackMod.PUZZLE_PIECE.get()) { p = new Piece(newId, PieceKind.PUZZLE); p.puzzleSize = 2; }
        else if (item == Items.COAL || item == Items.CHARCOAL) { p = new Piece(newId, PieceKind.MATERIAL); p.material = Material.COAL; }
        else if (item == Items.REDSTONE) { p = new Piece(newId, PieceKind.MATERIAL); p.material = Material.REDSTONE; }
        else if (item == Items.IRON_INGOT) { p = new Piece(newId, PieceKind.MATERIAL); p.material = Material.IRON; }
        else if (item == Items.BONE) { p = new Piece(newId, PieceKind.MATERIAL); p.material = Material.BONE; }
        else if (item.isEdible() && item.getFoodProperties() != null) {
            // Any edible counts, spider eye included (no food pickiness).
            p = new Piece(newId, PieceKind.FOOD);
            p.nutrition = item.getFoodProperties().getNutrition();
            p.saturation = item.getFoodProperties().getSaturationModifier() * p.nutrition * 2.0f;
        }
        if (p == null) return null;
        p.tier = tierOf(item, itemId);
        if (p.isTool()) {
            // Real item durability (gold/modded tools differ from tier table).
            int maxDamage = new ItemStack(item).getMaxDamage();
            p.maxDurability = maxDamage > 0 ? maxDamage : p.tier.durability;
            p.durability = p.maxDurability;
        }
        p.itemId = itemId;
        return p;
    }

    public static boolean convertible(String itemId) {
        return toPiece(itemId, -1) != null;
    }

    /**
     * Shared read-only icon stack for rendering (0.12.1 perf): the
     * backpack screen rebuilt every piece's stack (registry lookup +
     * tag copy) every frame. Keyed by itemId+tag, bounded. Callers
     * must NOT mutate the result -- renderItem/tooltip/food reads
     * only; anything that writes (toolStack damage) uses iconStack.
     */
    private static final java.util.Map<String, ItemStack> ICON_CACHE =
            java.util.Collections.synchronizedMap(
                    new java.util.LinkedHashMap<>(64, 0.75f, true) {
                        @Override protected boolean removeEldestEntry(
                                java.util.Map.Entry<String, ItemStack> e) {
                            return size() > 256;
                        }
                    });
    public static ItemStack iconStackShared(Piece p) {
        if (p == null) return ItemStack.EMPTY;
        String key = (p.itemId == null ? "" : p.itemId) + "\n"
                + (p.tag == null ? "" : p.tag) + "\n"
                + (p.kind == null ? "?" : p.kind.name()) + "\n"
                + (p.material == null ? "?" : p.material.name());
        if (key.length() > 8192) return iconStack(p);
        ItemStack hit = ICON_CACHE.get(key);
        if (hit != null) return hit;
        ItemStack built = iconStack(p);
        ICON_CACHE.put(key, built);
        return built;
    }

    public static ItemStack iconStack(Piece p) {
        if (p == null) return ItemStack.EMPTY;
        if (p.itemId != null && !p.itemId.isEmpty()) {
            ItemStack s = stackOf(p.itemId, 1, p.tag);
            if (!s.isEmpty()) return s;
        }
        if (p.kind == null) return new ItemStack(Items.STONE); // corrupt piece
        Item item = switch (p.kind) {
            case SWORD -> Items.WOODEN_SWORD;
            case AXE -> Items.WOODEN_AXE;
            case PICKAXE -> Items.WOODEN_PICKAXE;
            case SHOVEL -> Items.WOODEN_SHOVEL;
            case FOOD -> Items.BREAD;
            case GEAR -> PuzzleBackpackMod.GEAR.get();
            case MIRROR -> PuzzleBackpackMod.MIRROR_SHARD.get();
            case HOURGLASS -> PuzzleBackpackMod.HOURGLASS.get();
            case PUZZLE -> PuzzleBackpackMod.PUZZLE_PIECE.get();
            case MATERIAL -> switch (p.material == null ? Material.NONE : p.material) {
                case COAL -> Items.COAL;
                case REDSTONE -> Items.REDSTONE;
                case IRON -> Items.IRON_INGOT;
                case BONE -> Items.BONE;
                case NONE -> Items.STONE;
            };
        };
        return new ItemStack(item);
    }
}
