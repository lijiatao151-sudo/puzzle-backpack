package com.dafeiyu.puzzlebackpack.server;

import com.dafeiyu.puzzlebackpack.core.Core.BackpackData;
import com.dafeiyu.puzzlebackpack.storage.PlayerData;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * /puzzlebackpack admin/debug commands (100条#12/#13): info for
 * anyone about themselves; reset/give/migrate/cleanup need op (2).
 * reset = fresh starter board; cleanup = remove all mod data from
 * the player (uninstall residue); migrate = restore the
 * pre-migration NBT backup kept by PlayerData.save.
 */
public final class ModCommands {
    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("puzzlebackpack")
                .then(Commands.literal("info").executes(ctx -> {
                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                    BackpackData d = PlayerData.get(sp);
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "PuzzleBackpack Lv." + d.level + " xp " + d.xp
                                    + "/" + d.xpForNextLevel()
                                    + " unlocked " + d.unlockedCount() + "/54"
                                    + " pending " + d.pendingUpgrades
                                    + " pieces " + d.pieces.size()
                                    + " kills " + d.totalKills
                                    + " blocks " + d.totalBlocks
                                    + " eaten " + d.totalEaten), false);
                    return 1;
                }))
                .then(Commands.literal("reset").requires(s -> s.hasPermission(2))
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            PlayerData.clear(sp, true);
                            PlayerData.get(sp); // fresh starter board
                            ServerActions.applyVitality(sp);
                            ServerActions.syncAndSave(sp);
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    "PuzzleBackpack reset to starter board"), false);
                            return 1;
                        }))
                .then(Commands.literal("cleanup").requires(s -> s.hasPermission(2))
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            PlayerData.clear(sp, false);
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    "PuzzleBackpack data removed (relog to start fresh)"),
                                    false);
                            return 1;
                        }))
                .then(Commands.literal("migrate").requires(s -> s.hasPermission(2))
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            boolean ok = PlayerData.restoreBackup(sp);
                            if (ok) {
                                PlayerData.get(sp);
                                ServerActions.applyVitality(sp);
                                ServerActions.syncAndSave(sp);
                            }
                            ctx.getSource().sendSuccess(() -> Component.literal(ok
                                    ? "Restored pre-migration backup"
                                    : "No pre-migration backup found"), false);
                            return ok ? 1 : 0;
                        }))
                .then(Commands.literal("give").requires(s -> s.hasPermission(2))
                        .then(Commands.argument("item", StringArgumentType.string())
                                .then(Commands.argument("count",
                                                IntegerArgumentType.integer(1, 9999))
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource()
                                                    .getPlayerOrException();
                                            String id = StringArgumentType
                                                    .getString(ctx, "item");
                                            int count = IntegerArgumentType
                                                    .getInteger(ctx, "count");
                                            ItemStack stack = com.dafeiyu
                                                    .puzzlebackpack.util.PieceItems
                                                    .stackOf(id, count, null);
                                            if (stack.isEmpty()) {
                                                ctx.getSource().sendFailure(
                                                        Component.literal(
                                                                "Unknown item: " + id));
                                                return 0;
                                            }
                                            ServerActions.routeStack(sp, stack);
                                            ServerActions.syncAndSave(sp);
                                            ctx.getSource().sendSuccess(
                                                    () -> Component.literal(
                                                            "Gave " + count + "x " + id
                                                                    + " into pouch"),
                                                    false);
                                            return 1;
                                        })))));
    }
}
