package com.dafeiyu.puzzlebackpack.network;

import com.dafeiyu.puzzlebackpack.PuzzleBackpackMod;
import com.dafeiyu.puzzlebackpack.client.ClientData;
import com.dafeiyu.puzzlebackpack.client.OrbitClient;
import com.dafeiyu.puzzlebackpack.core.Core.BackpackData;
import com.dafeiyu.puzzlebackpack.core.Core.Piece;
import com.dafeiyu.puzzlebackpack.server.ServerActions;
import com.dafeiyu.puzzlebackpack.storage.DataNbt;
import com.dafeiyu.puzzlebackpack.storage.PlayerData;
import com.dafeiyu.puzzlebackpack.util.PieceItems;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

public final class ModNetwork {
    private static final String PROTOCOL = "4"; // pouch-to-grid drag action
    // Created in register() (common setup), not at class-init: loading
    // this class for its packet codecs must not touch the network
    // registry before FML is ready for it.
    public static SimpleChannel CHANNEL;

    private ModNetwork() {}

    /** Decode-side limits (readUtf): an over-long string throws on decode
     *  and disconnects the client, so degrade to "" at encode time. */
    private static String safeTag(String tag) {
        return tag == null || tag.length() > 8192 ? "" : tag;
    }
    private static String safeItemId(String itemId) {
        return itemId == null || itemId.length() > 256 ? "" : itemId;
    }

    public enum Action {
        MOVE_PIECE, PIECE_TO_TRAY, PIECE_TO_POUCH, SPLIT_PUZZLE, TOGGLE_TARGET,
        CHOOSE_UPGRADE, REROLL, POUCH_CLICK, BUILDING_CLICK, TOGGLE_BUILDING_MODE,
        REQUEST_SYNC, OPEN_BACKPACK,
        PLACE_PUZZLE, CYCLE_MODE, SWAP_OFFHAND, SWAP_PIECES, POUCH_TO_GRID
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
            // Never readEnum(): an illegal ordinal would throw and drop
            // the connection. Consume the packet, mark action null, and
            // let handle() discard it with a log line.
            int ordinal = buf.readVarInt();
            int a = buf.readInt(), b = buf.readInt(), c = buf.readInt(), d = buf.readInt();
            Action[] actions = Action.values();
            if (ordinal < 0 || ordinal >= actions.length) {
                PuzzleBackpackMod.LOGGER.warn(
                        "Discarding puzzle backpack action with illegal ordinal {}", ordinal);
                return new ActionPacket(null, a, b, c, d);
            }
            return new ActionPacket(actions[ordinal], a, b, c, d);
        }
        static void handle(ActionPacket p, Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context c = ctx.get();
            c.enqueueWork(() -> {
                ServerPlayer player = c.getSender();
                if (player != null && p.action != null) ServerActions.handle(player, p);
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

    /** A player's AUTO orbit tool list, broadcast to tracking players. */
    public static final class OrbitPacket {
        public final UUID player;
        public final List<OrbitEntry> entries;
        public OrbitPacket(UUID player, List<OrbitEntry> entries) {
            this.player = player; this.entries = entries;
        }
        static void encode(OrbitPacket p, FriendlyByteBuf buf) {
            buf.writeUUID(p.player);
            // Decode caps at 64 entries; encoding more would leave unread
            // bytes / desync, so truncate here to match.
            int n = Math.min(64, p.entries.size());
            buf.writeVarInt(n);
            for (int i = 0; i < n; i++) {
                OrbitEntry e = p.entries.get(i);
                buf.writeVarInt(e.pieceId);
                buf.writeUtf(safeItemId(e.itemId));
                buf.writeBoolean(e.broken);
                buf.writeUtf(safeTag(e.tag));
            }
        }
        static OrbitPacket decode(FriendlyByteBuf buf) {
            UUID player = buf.readUUID();
            int n = Math.max(0, Math.min(64, buf.readVarInt()));
            List<OrbitEntry> entries = new ArrayList<>(n);
            for (int i = 0; i < n; i++)
                entries.add(new OrbitEntry(buf.readVarInt(),
                        buf.readUtf(256), buf.readBoolean(), buf.readUtf(8192)));
            return new OrbitPacket(player, entries);
        }
        static void handle(OrbitPacket p, Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context c = ctx.get();
            c.enqueueWork(() -> net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                    net.minecraftforge.api.distmarker.Dist.CLIENT,
                    () -> () -> OrbitClient.update(p.player, p.entries)));
            c.setPacketHandled(true);
        }
    }

    /** Tool lunge animation trigger (entity target or block target). */
    public static final class StrikePacket {
        public final UUID player;
        public final int pieceId;
        public final int entityId;   // >=0 entity, -1 block
        public final BlockPos block; // null for entity strikes
        public final String itemId;  // for manual tools that do not orbit
        public final String tag;
        public StrikePacket(UUID player, int pieceId, int entityId, BlockPos block) {
            this(player, pieceId, entityId, block, "", "");
        }
        public StrikePacket(UUID player, int pieceId, int entityId, BlockPos block,
                            String itemId, String tag) {
            this.player = player; this.pieceId = pieceId;
            this.entityId = entityId; this.block = block;
            this.itemId = itemId == null ? "" : itemId;
            this.tag = tag == null ? "" : tag;
        }
        static void encode(StrikePacket p, FriendlyByteBuf buf) {
            buf.writeUUID(p.player);
            buf.writeVarInt(p.pieceId);
            buf.writeVarInt(p.entityId);
            buf.writeBoolean(p.block != null);
            if (p.block != null) buf.writeBlockPos(p.block);
            buf.writeUtf(safeItemId(p.itemId));
            buf.writeUtf(safeTag(p.tag));
        }
        static StrikePacket decode(FriendlyByteBuf buf) {
            UUID player = buf.readUUID();
            int pieceId = buf.readVarInt();
            int entityId = buf.readVarInt();
            BlockPos block = buf.readBoolean() ? buf.readBlockPos() : null;
            return new StrikePacket(player, pieceId, entityId, block,
                    buf.readUtf(256), buf.readUtf(8192));
        }
        static void handle(StrikePacket p, Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context c = ctx.get();
            c.enqueueWork(() -> net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                    net.minecraftforge.api.distmarker.Dist.CLIENT,
                    () -> () -> OrbitClient.strike(p.player, p.pieceId, p.entityId, p.block,
                            p.itemId, p.tag)));
            c.setPacketHandled(true);
        }
    }

    public static void register() {
        if (CHANNEL != null) return; // common setup runs once; be idempotent
        CHANNEL = NetworkRegistry.newSimpleChannel(
                new ResourceLocation(PuzzleBackpackMod.MODID, "main"),
                () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);
        int id = 0;
        CHANNEL.registerMessage(id++, ActionPacket.class, ActionPacket::encode, ActionPacket::decode,
                ActionPacket::handle, java.util.Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(id++, SyncPacket.class, SyncPacket::encode, SyncPacket::decode,
                SyncPacket::handle, java.util.Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(id++, OrbitPacket.class, OrbitPacket::encode, OrbitPacket::decode,
                OrbitPacket::handle, java.util.Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(id++, StrikePacket.class, StrikePacket::encode, StrikePacket::decode,
                StrikePacket::handle, java.util.Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static void sync(ServerPlayer player) {
        // writeForSync strips the offer seed and degrades oversized
        // item NBT so one sync always fits a single payload packet.
        CompoundTag tag = DataNbt.writeForSync(PlayerData.get(player));
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new SyncPacket(tag));
        broadcastOrbitIfChanged(player);
    }

    // ---- orbit sync: only when the AUTO tool list actually changes ----
    private static final Map<UUID, String> ORBIT_SIGNATURES = new ConcurrentHashMap<>();

    private static OrbitPacket orbitPacketOf(ServerPlayer player) {
        BackpackData d = PlayerData.get(player);
        List<OrbitEntry> entries = new ArrayList<>();
        for (Piece p : d.orbitTools()) {
            String itemId = p.itemId;
            if (itemId == null || itemId.isEmpty())
                itemId = PieceItems.idOf(PieceItems.iconStack(p));
            entries.add(new OrbitEntry(p.id, itemId, p.broken(), p.tag));
        }
        return new OrbitPacket(player.getUUID(), entries);
    }

    public static void broadcastOrbitIfChanged(ServerPlayer player) {
        String sig = PlayerData.get(player).orbitSignature();
        if (sig.equals(ORBIT_SIGNATURES.put(player.getUUID(), sig))) return;
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player),
                orbitPacketOf(player));
    }

    /** Forget the orbit signature (respawn / dimension change) so the
     *  next sync rebroadcasts to the new tracking set. */
    public static void forgetOrbitSignature(ServerPlayer player) {
        ORBIT_SIGNATURES.remove(player.getUUID());
    }

    /** Send one player's orbit list to a watcher who just started tracking. */
    public static void sendOrbitTo(ServerPlayer watcher, ServerPlayer target) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> watcher), orbitPacketOf(target));
    }

    /** Clear a leaving player's orbit on all nearby clients. */
    public static void clearOrbit(ServerPlayer player) {
        ORBIT_SIGNATURES.remove(player.getUUID());
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player),
                new OrbitPacket(player.getUUID(), List.of()));
    }

    /** Clear one target's orbit on one watcher who stopped tracking it. */
    public static void clearOrbitFor(ServerPlayer watcher, UUID target) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> watcher),
                new OrbitPacket(target, List.of()));
    }

    public static void strikeEntity(ServerPlayer player, Piece piece, int entityId) {
        String itemId = piece.itemId;
        if (itemId == null || itemId.isEmpty())
            itemId = PieceItems.idOf(PieceItems.iconStack(piece));
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player),
                new StrikePacket(player.getUUID(), piece.id, entityId, null,
                        itemId, piece.tag));
    }

    public static void strikeBlock(ServerPlayer player, int pieceId, BlockPos pos) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player),
                new StrikePacket(player.getUUID(), pieceId, -1, pos));
    }

    public static void sendAction(ActionPacket packet) {
        CHANNEL.sendToServer(packet);
    }
}
