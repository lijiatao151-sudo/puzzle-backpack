package com.dafeiyu.puzzlebackpack.network;

import com.dafeiyu.puzzlebackpack.PuzzleBackpackMod;
import com.dafeiyu.puzzlebackpack.client.ClientData;
import com.dafeiyu.puzzlebackpack.server.ServerActions;
import com.dafeiyu.puzzlebackpack.storage.DataNbt;
import com.dafeiyu.puzzlebackpack.storage.PlayerData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.Supplier;

public final class ModNetwork {
    private static final String PROTOCOL = "1";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(PuzzleBackpackMod.MODID, "main"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private ModNetwork() {}

    public enum Action {
        MOVE_PIECE, PIECE_TO_TRAY, PIECE_TO_POUCH, SPLIT_PUZZLE, TOGGLE_TARGET,
        CHOOSE_UPGRADE, REROLL, POUCH_CLICK, BUILDING_CLICK, TOGGLE_BUILDING_MODE,
        REQUEST_SYNC, OPEN_BACKPACK,
        PLACE_PUZZLE, CYCLE_MODE, SWAP_OFFHAND
    }

    public static final class ActionPacket {
        public final Action action;
        public final int a, b, c, d;
        public ActionPacket(Action action, int a, int b, int c, int d) {
            this.action = action; this.a = a; this.b = b; this.c = c; this.d = d;
        }
        public ActionPacket(Action action) { this(action, 0, 0, 0, 0); }
        static void encode(ActionPacket p, FriendlyByteBuf buf) {
            buf.writeEnum(p.action); buf.writeInt(p.a); buf.writeInt(p.b); buf.writeInt(p.c); buf.writeInt(p.d);
        }
        static ActionPacket decode(FriendlyByteBuf buf) {
            return new ActionPacket(buf.readEnum(Action.class), buf.readInt(), buf.readInt(), buf.readInt(), buf.readInt());
        }
        static void handle(ActionPacket p, Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context c = ctx.get();
            c.enqueueWork(() -> {
                ServerPlayer player = c.getSender();
                if (player != null) ServerActions.handle(player, p);
            });
            c.setPacketHandled(true);
        }
    }

    public static final class SyncPacket {
        public final CompoundTag tag;
        public SyncPacket(CompoundTag tag) { this.tag = tag; }
        static void encode(SyncPacket p, FriendlyByteBuf buf) { buf.writeNbt(p.tag); }
        static SyncPacket decode(FriendlyByteBuf buf) { return new SyncPacket(buf.readNbt()); }
        static void handle(SyncPacket p, Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context c = ctx.get();
            c.enqueueWork(() -> net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(net.minecraftforge.api.distmarker.Dist.CLIENT, () -> () -> ClientData.update(p.tag)));
            c.setPacketHandled(true);
        }
    }

    public static void register() {
        int id = 0;
        CHANNEL.registerMessage(id++, ActionPacket.class, ActionPacket::encode, ActionPacket::decode,
                ActionPacket::handle);
        CHANNEL.registerMessage(id++, SyncPacket.class, SyncPacket::encode, SyncPacket::decode,
                SyncPacket::handle);
    }

    public static void sync(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new SyncPacket(DataNbt.write(PlayerData.get(player))));
    }

    public static void sendAction(ActionPacket packet) {
        CHANNEL.sendToServer(packet);
    }
}
