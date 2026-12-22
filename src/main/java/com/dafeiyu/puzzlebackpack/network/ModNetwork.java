package com.dafeiyu.puzzlebackpack.network;

import com.dafeiyu.puzzlebackpack.PuzzleBackpackMod;
import com.dafeiyu.puzzlebackpack.client.ClientData;
import com.dafeiyu.puzzlebackpack.client.OrbitClient;
import com.dafeiyu.puzzlebackpack.core.Core;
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
    // "5": StrikePacket gained mode + durationMs (timed attack swing /
    // sustained mining knock / cancel-return), see StrikePacket.
    // "7": SyncPacket gained a per-player sequence number; the
    // client requests a full resync when it sees a gap (100条#16).
    private static final String PROTOCOL = "7";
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
        PLACE_PUZZLE, CYCLE_MODE, SWAP_OFFHAND, SWAP_PIECES, POUCH_TO_GRID, POUCH_DROP,
        SORT_POUCH, COLLECT_ALL
    }

    private static final Action[] ACTION_VALUES = Action.values(); // values() clones per packet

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
            Action[] actions = ACTION_VALUES;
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
        public final int seq;
        public final CompoundTag tag;
        public SyncPacket(int seq, CompoundTag tag) {
            this.seq = seq; this.tag = tag;
        }
        static void encode(SyncPacket p, FriendlyByteBuf buf) {
            buf.writeVarInt(p.seq);
            buf.writeNbt(p.tag);
        }
        static SyncPacket decode(FriendlyByteBuf buf) {
            return new SyncPacket(buf.readVarInt(), buf.readNbt());
        }
        static void handle(SyncPacket p, Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context c = ctx.get();
            c.enqueueWork(() -> net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                    net.minecraftforge.api.distmarker.Dist.CLIENT,
                    () -> () -> {
                        if (ClientData.update(p.seq, p.tag))
                            sendAction(new ActionPacket(Action.REQUEST_SYNC));
                    }));
            c.setPacketHandled(true);
        }
    }

    private static final Map<UUID, Integer> SYNC_SEQ = new ConcurrentHashMap<>();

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

    /**
     * Tool flight animation trigger. Timing is server-authoritative:
     * the packet is sent when the swing/dig STARTS and durationMs is
     * how long the client animates, so the visible hit lines up with
     * the server settling it part-way through (attack: damage lands
     * Core.ATTACK_HIT_TICK ticks into the Core.ATTACK_ANIM_TICKS swing;
     * mining: the block breaks when the knock duration elapses).
     * Modes: 0 = attack swing at an entity, 1 = sustained mining knock
     * at a block for durationMs, 2 = cancel: fly back to the orbit
     * slot / player front from wherever the tool currently is.
     */
    public static final class StrikePacket {
        public static final int MODE_ATTACK = 0;
        public static final int MODE_MINING = 1;
        public static final int MODE_CANCEL = 2;
        public final UUID player;
        public final int pieceId;
        public final int entityId;   // >=0 entity, -1 block / cancel
        public final BlockPos block; // null for entity strikes / cancel
        public final String itemId;  // for manual tools that do not orbit
        public final String tag;
        public final int mode;
        public final int durationMs;
        public StrikePacket(UUID player, int pieceId, int entityId, BlockPos block) {
            this(player, pieceId, entityId, block, "", "");
        }
        public StrikePacket(UUID player, int pieceId, int entityId, BlockPos block,
                            String itemId, String tag) {
            this(player, pieceId, entityId, block, itemId, tag,
                    MODE_ATTACK, Core.ATTACK_ANIM_TICKS * 50);
        }
        public StrikePacket(UUID player, int pieceId, int entityId, BlockPos block,
                            String itemId, String tag, int mode, int durationMs) {
            this.player = player; this.pieceId = pieceId;
            this.entityId = entityId; this.block = block;
            this.itemId = itemId == null ? "" : itemId;
            this.tag = tag == null ? "" : tag;
            this.mode = mode;
            this.durationMs = durationMs;
        }
        static void encode(StrikePacket p, FriendlyByteBuf buf) {
            buf.writeUUID(p.player);
            buf.writeVarInt(p.pieceId);
            buf.writeVarInt(p.entityId);
            buf.writeBoolean(p.block != null);
            if (p.block != null) buf.writeBlockPos(p.block);
            buf.writeUtf(safeItemId(p.itemId));
            buf.writeUtf(safeTag(p.tag));
            buf.writeVarInt(p.mode);
            buf.writeVarInt(p.durationMs);
        }
        static StrikePacket decode(FriendlyByteBuf buf) {
            UUID player = buf.readUUID();
            int pieceId = buf.readVarInt();
            int entityId = buf.readVarInt();
            BlockPos block = buf.readBoolean() ? buf.readBlockPos() : null;
            String itemId = buf.readUtf(256);
            String tag = buf.readUtf(8192);
            // Clamp hostile/corrupt values: an unknown mode degrades to
            // a plain attack swing, duration to a sane animation span.
            int mode = buf.readVarInt();
            if (mode < MODE_ATTACK || mode > MODE_CANCEL) mode = MODE_ATTACK;
            // Clamp must cover a capped mining knock (3600 ticks =
            // 180s); the old 60s clamp truncated long digs' animation
            // while the server kept digging (自迭代第3批).
            int durationMs = Math.max(1,
                    Math.min(Core.MAX_STRIKE_DURATION_MS, buf.readVarInt()));
            return new StrikePacket(player, pieceId, entityId, block,
                    itemId, tag, mode, durationMs);
        }
        static void handle(StrikePacket p, Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context c = ctx.get();
            c.enqueueWork(() -> net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                    net.minecraftforge.api.distmarker.Dist.CLIENT,
                    () -> () -> {
                        OrbitClient.strike(p.player, p.pieceId, p.entityId, p.block,
                                p.itemId, p.tag, p.mode, p.durationMs);
                        // Own swing: local cooldown, no full sync needed.
                        var mc = net.minecraft.client.Minecraft.getInstance();
                        if (mc.player != null && p.mode != StrikePacket.MODE_CANCEL
                                && mc.player.getUUID().equals(p.player))
                            com.dafeiyu.puzzlebackpack.client.ClientData
                                    .onOwnStrike(p.pieceId);
                    }));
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

    // 0.12.1 round2 sync coalescer: several runtime paths used to
    // full-sync in the same tick (kill drops + tick dirty, break +
    // pendingSync...). First sync in a tick goes out immediately;
    // later ones in the same tick collapse into one flush at the
    // next player tick, so no state change is lost, just batched.
    private static final Map<UUID, Long> LAST_SYNC_TICK = new ConcurrentHashMap<>();
    private static final java.util.Set<UUID> PENDING_SYNC =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    public static long lastSyncTick(ServerPlayer player) {
        return LAST_SYNC_TICK.getOrDefault(player.getUUID(), -1000L);
    }
    /** Flush a coalesced sync; called from the player tick. */
    public static void flushPendingSync(ServerPlayer player) {
        if (PENDING_SYNC.remove(player.getUUID())) doSync(player);
    }

    public static void sync(ServerPlayer player) {
        if (player instanceof net.minecraftforge.common.util.FakePlayer) return;
        long now = player.level().getGameTime();
        if (LAST_SYNC_TICK.getOrDefault(player.getUUID(), -1000L) == now) {
            PENDING_SYNC.add(player.getUUID());
            return;
        }
        doSync(player);
    }

    private static void doSync(ServerPlayer player) {
        // Fake players never enter the system: no starter board in
        // their NBT, no packet to a dummy connection (自迭代第9批).
        if (player instanceof net.minecraftforge.common.util.FakePlayer) return;
        LAST_SYNC_TICK.put(player.getUUID(), player.level().getGameTime());
        PENDING_SYNC.remove(player.getUUID());
        // Issue any pending offer server-side first: the sync strips
        // the offer seed, so a snapshot-less pending upgrade would make
        // the client mirror invent a different group (seed 0) whose
        // clicks the server then rejects forever.
        PlayerData.get(player).ensureOfferIssued();
        // writeForSync strips the offer seed and degrades oversized
        // item NBT so one sync always fits a single payload packet.
        CompoundTag tag = DataNbt.writeForSync(PlayerData.get(player));
        int seq = SYNC_SEQ.merge(player.getUUID(), 1, Integer::sum);
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new SyncPacket(seq, tag));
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
        // Per-player sync tables must not accumulate forever on a
        // long-running server (0.12.3 audit). Client resets its
        // lastSeq on disconnect, so seq restarting at 1 is safe.
        SYNC_SEQ.remove(player.getUUID());
        LAST_SYNC_TICK.remove(player.getUUID());
        PENDING_SYNC.remove(player.getUUID());
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player),
                new OrbitPacket(player.getUUID(), List.of()));
    }

    /** Clear one target's orbit on one watcher who stopped tracking it. */
    public static void clearOrbitFor(ServerPlayer watcher, UUID target) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> watcher),
                new OrbitPacket(target, List.of()));
    }

    private static String itemIdOf(Piece piece) {
        String itemId = piece.itemId;
        if (itemId == null || itemId.isEmpty())
            itemId = PieceItems.idOf(PieceItems.iconStack(piece));
        return itemId;
    }

    /** Attack swing START (mode 0): the full Core.ATTACK_ANIM_TICKS
     *  animation plays while the server settles the hit at
     *  Core.ATTACK_HIT_TICK, i.e. as the blade visually connects. */
    public static void strikeEntity(ServerPlayer player, Piece piece, int entityId) {
        // AUTO tools already orbit on every client with their icon
        // stack; sending itemId+tag (enchanted tag = hundreds of
        // chars) per swing was pure waste. MANUAL tools do not orbit,
        // so they still carry their identity (0.12.1 perf).
        boolean auto = piece.mode == Core.ToolMode.AUTO;
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player),
                new StrikePacket(player.getUUID(), piece.id, entityId, null,
                        auto ? "" : itemIdOf(piece), auto ? "" : piece.tag,
                        StrikePacket.MODE_ATTACK, Core.ATTACK_ANIM_TICKS * 50));
    }

    /** Mining START (mode 1): the tool flies to the block and keeps
     *  knocking there for durationMs (= total mining ticks * 50),
     *  returning over the last 250ms as the block breaks. */
    public static void strikeMining(ServerPlayer player, int pieceId, BlockPos pos,
                                    int durationMs, String itemId, String tag) {
        // Mining tools are AUTO (orbiting, icon known client-side):
        // identity fields omitted like AUTO attack strikes.
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player),
                new StrikePacket(player.getUUID(), pieceId, -1, pos,
                        "", "", StrikePacket.MODE_MINING, durationMs));
    }

    /** Mining knock resent to one watcher who started tracking the
     *  digger mid-dig (remaining duration; see RuntimeEvents). */
    public static void strikeMiningTo(ServerPlayer watcher, ServerPlayer player,
                                      int pieceId, BlockPos pos, int durationMs,
                                      String itemId, String tag) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> watcher),
                new StrikePacket(player.getUUID(), pieceId, -1, pos,
                        "", "", StrikePacket.MODE_MINING, durationMs));
    }

    /** Cancel/return (mode 2): mining finished or aborted early; the
     *  client flies the tool back from its current position (250ms)
     *  instead of snapping it to the orbit slot. */
    public static void cancelStrike(ServerPlayer player, int pieceId) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player),
                new StrikePacket(player.getUUID(), pieceId, -1, null,
                        "", "", StrikePacket.MODE_CANCEL, 250));
    }

    public static void sendAction(ActionPacket packet) {
        CHANNEL.sendToServer(packet);
    }
}
