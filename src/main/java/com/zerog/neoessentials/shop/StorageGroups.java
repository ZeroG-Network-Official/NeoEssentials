package com.zerog.neoessentials.shop;

import com.zerog.neoessentials.util.Place;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The other blocks of a shop's storage, for storage made of several blocks that share one
 * inventory, such as a Create item vault. With this a hopper under any block of the vault gets the
 * stock-only view, and the vault is kept from strangers, explosions and pistons block by block,
 * just like the shop's own storage block. No mod is named: a block counts when it is the same kind
 * of block as the shop's storage, touches it (or another block that counts), and hands out the same
 * inventory ({@link StorageGroupRules#sameInventory}). Minecraft's own blocks are skipped: their only
 * shared storage is the double chest, handled by {@link ShopBlocks#chestHalves}.
 *
 * <p>Worked out on the server thread: when the shops change, a tick after a block is placed or
 * broken next to shop storage and again a second later (a mod may join new blocks into its storage
 * a little after they are placed), and every 5 seconds, for blocks changed by machines or commands,
 * which fire no event. Storage in unloaded chunks keeps what was last worked out. Read from any
 * thread: the guard may be asked off the server thread.
 */
@EventBusSubscriber(modid = "neoessentials")
public final class StorageGroups {
    private static final int EVERY_TICKS = 100;
    private static final int AGAIN_AFTER_TICKS = 20;

    /** What was worked out last. Replaced whole, never changed. */
    private record Index(LongSet spots, Map<String, Place> storageOf, Map<String, List<BlockPos>> membersOf) {
        static final Index EMPTY = new Index(LongSets.EMPTY_SET, Map.of(), Map.of());
    }

    private static volatile Index index = Index.EMPTY;
    private static long builtVersion = -1;
    private static int ticks;
    private static int soon = -1;
    private static int later = -1;

    private StorageGroups() {}

    /** The shop storage block that the block at {@code pos} shares its inventory with, if it is another block of it. */
    static Optional<Place> storageOf(ServerLevel level, BlockPos pos) {
        Index i = index;
        if (i.spots().isEmpty() || !i.spots().contains(Shops.spot(pos.getX(), pos.getY(), pos.getZ()))) return Optional.empty();
        return Optional.ofNullable(i.storageOf().get(ShopBlocks.place(level, pos).key()));
    }

    /** The other blocks of the storage whose shop storage block is at {@code storage}; empty for a single block. */
    static List<BlockPos> membersOf(Place storage) {
        if (storage == null) return List.of();
        return index.membersOf().getOrDefault(storage.key(), List.of());
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        ticks++;
        Shops shops = Shops.get();
        if (shops == null) {
            if (index != Index.EMPTY) index = Index.EMPTY;
            builtVersion = -1;
            return;
        }
        boolean due = shops.version() != builtVersion || ticks % EVERY_TICKS == 0 || ticks == soon || ticks == later;
        if (due) rebuild(event.getServer(), shops);
    }

    /** Last, so only a placement no other mod refused counts. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlaced(BlockEvent.EntityPlaceEvent event) {
        changedAt(event.getLevel(), event.getPos());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onBroken(BlockEvent.BreakEvent event) {
        changedAt(event.getLevel(), event.getPos());
    }

    /** A block changed: if it is shop storage or touches it, work the groups out again soon. */
    private static void changedAt(LevelAccessor level, BlockPos pos) {
        if (!(level instanceof ServerLevel)) return;
        Shops shops = Shops.get();
        if (shops == null || shops.signCount() == 0) return;
        LongSet members = index.spots();
        if (!near(shops, members, pos)) {
            boolean touching = false;
            for (Direction d : Direction.values()) {
                if (near(shops, members, pos.relative(d))) {
                    touching = true;
                    break;
                }
            }
            if (!touching) return;
        }
        soon = ticks + 1;
        later = ticks + AGAIN_AFTER_TICKS;
    }

    private static boolean near(Shops shops, LongSet members, BlockPos pos) {
        return shops.mayBeChestAt(pos.getX(), pos.getY(), pos.getZ()) || members.contains(Shops.spot(pos.getX(), pos.getY(), pos.getZ()));
    }

    /** Works every shop storage's group out again, and tells pipes about blocks that joined or left one. Server thread. */
    static void rebuild(MinecraftServer server, Shops shops) {
        builtVersion = shops.version();
        Index old = index;
        Set<Place> storages = shops.chests();
        Set<String> storageKeys = new HashSet<>();
        for (Place p : storages) storageKeys.add(p.key());
        LongSet spots = new LongOpenHashSet();
        Map<String, Place> storageOf = new HashMap<>();
        Map<String, List<BlockPos>> membersOf = new HashMap<>();
        for (Place storage : storages) {
            Optional<ServerLevel> level = ShopBlocks.level(server, storage.dimension());
            if (level.isEmpty()) continue;
            List<BlockPos> members = groupOf(level.get(), storage, old);
            List<BlockPos> kept = new ArrayList<>();
            for (BlockPos m : members) {
                Place place = ShopBlocks.place(level.get(), m);
                // A block that stocks a shop of its own is shop storage already.
                if (storageKeys.contains(place.key()) || storageOf.containsKey(place.key())) continue;
                storageOf.put(place.key(), storage);
                spots.add(Shops.spot(m.getX(), m.getY(), m.getZ()));
                kept.add(m);
            }
            if (!kept.isEmpty()) membersOf.put(storage.key(), List.copyOf(kept));
        }
        index = spots.isEmpty() ? Index.EMPTY : new Index(spots, Map.copyOf(storageOf), Map.copyOf(membersOf));
        tellPipes(server, old.storageOf(), storageOf);
    }

    /** The other blocks of one storage, or what was worked out last if its block is not loaded now. */
    private static List<BlockPos> groupOf(ServerLevel level, Place storage, Index old) {
        BlockPos start = ShopBlocks.pos(storage);
        if (!level.isLoaded(start)) return old.membersOf().getOrDefault(storage.key(), List.of());
        BlockState state = level.getBlockState(start);
        if (!state.hasBlockEntity() || "minecraft".equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace())) return List.of();
        IItemHandler own = ShopStorage.handlerAt(level, start);
        if (own == null) return List.of();
        List<ItemStack> ownStacks = stacks(own);
        Block kind = state.getBlock();
        return new ArrayList<>(StorageGroupRules.members(start, StorageGroups::touching, pos -> {
            if (!level.isLoaded(pos) || !level.getBlockState(pos).is(kind)) return false;
            IItemHandler other = ShopStorage.handlerAt(level, pos);
            return other != null && StorageGroupRules.sameInventory(own, other, ownStacks, stacks(other), s -> ((ItemStack) s).isEmpty());
        }, StorageGroupRules.MAX_BLOCKS));
    }

    private static List<BlockPos> touching(BlockPos pos) {
        List<BlockPos> list = new ArrayList<>(6);
        for (Direction d : Direction.values()) list.add(pos.relative(d));
        return list;
    }

    private static List<ItemStack> stacks(IItemHandler handler) {
        int n = Math.min(handler.getSlots(), StorageGroupRules.MAX_BLOCKS);
        List<ItemStack> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) list.add(handler.getStackInSlot(i));
        return list;
    }

    /** Pipes keep the item handler they found; blocks that joined or left a shop's storage must be asked afresh. */
    private static void tellPipes(MinecraftServer server, Map<String, Place> before, Map<String, Place> after) {
        Set<String> changed = new HashSet<>();
        for (String key : before.keySet()) if (!after.containsKey(key)) changed.add(key);
        for (String key : after.keySet()) if (!before.containsKey(key)) changed.add(key);
        for (String key : changed) {
            Place.parse(key).ifPresent(p -> ShopBlocks.level(server, p.dimension()).ifPresent(level -> {
                BlockPos pos = ShopBlocks.pos(p);
                if (level.isLoaded(pos)) level.invalidateCapabilities(pos);
            }));
        }
    }
}
