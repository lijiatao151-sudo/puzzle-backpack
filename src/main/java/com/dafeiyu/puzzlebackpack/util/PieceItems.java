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

    public static String idOf(ItemStack stack) {
        ResourceLocation rl = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return rl == null ? "" : rl.toString();
    }

    public static Item itemOf(String id) {
        if (id == null || id.isEmpty()) return Items.AIR;
        // Corrupt saves may hold invalid ids; never throw on render/route.
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null) return Items.AIR;
        Item item = ForgeRegistries.ITEMS.getValue(rl);
        return item == null ? Items.AIR : item;
    }

    public static ItemStack stackOf(String id, int count) {
        Item item = itemOf(id);
        return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item, count);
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
            try { stack.setTag(TagParser.parseTag(tag)); }
            catch (Exception e) { /* corrupt tag: keep plain stack */ }
        }
        return stack;
    }

    /** Enchantment level on a piece's stored item NBT (0 when absent). */
    public static int enchantLevel(Piece p, Enchantment enchantment) {
        if (p == null || p.tag == null || p.tag.isEmpty()) return 0;
        return EnchantmentHelper.getItemEnchantmentLevel(enchantment, iconStack(p));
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
        else if (item instanceof AxeItem) p = new Piece(newId, PieceKind.AXE);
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

    public static ItemStack iconStack(Piece p) {
        if (p.itemId != null && !p.itemId.isEmpty()) {
            ItemStack s = stackOf(p.itemId, 1, p.tag);
            if (!s.isEmpty()) return s;
        }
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
            case MATERIAL -> switch (p.material) {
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
