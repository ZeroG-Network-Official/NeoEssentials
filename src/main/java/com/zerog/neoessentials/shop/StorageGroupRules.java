package com.zerog.neoessentials.shop;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Storage made of several blocks that share one inventory, such as a Create item vault: every
 * block of it hands out the same items. A shop on one of those blocks must be protected on all of
 * them, or a hopper under another block of the vault would empty the shop.
 * No game code, so it can be tested on its own; {@link StorageGroups} looks at the world.
 */
final class StorageGroupRules {
    /** The most blocks one shop's storage may reach, so a huge build can't slow the server down. */
    static final int MAX_BLOCKS = 256;

    private StorageGroupRules() {}

    /**
     * The blocks reached from {@code start} through touching blocks that belong to its storage,
     * {@code start} itself left out. A block that does not belong stops the walk there, so two
     * vaults side by side stay apart.
     *
     * @param neighbours the blocks touching a block
     * @param belongs    whether a block is part of the same storage as {@code start}
     * @param max        the most blocks returned
     */
    static <P> Set<P> members(P start, Function<P, ? extends Iterable<P>> neighbours, Predicate<P> belongs, int max) {
        Set<P> seen = new LinkedHashSet<>();
        seen.add(start);
        Set<P> found = new LinkedHashSet<>();
        Deque<P> todo = new ArrayDeque<>();
        todo.add(start);
        while (!todo.isEmpty() && found.size() < max) {
            P at = todo.poll();
            for (P next : neighbours.apply(at)) {
                if (!seen.add(next) || !belongs.test(next)) continue;
                found.add(next);
                todo.add(next);
                if (found.size() >= max) break;
            }
        }
        return found;
    }

    /**
     * Whether two blocks hand out one and the same inventory: the very same item handler object,
     * or the very same item stack objects (a mod may wrap the shared inventory afresh each time it
     * is asked, but the stacks inside are still the shared ones). Two separate chests never share
     * a stack object, even when they hold the same items. Empty slots prove nothing.
     *
     * @param stacksA the stacks {@code a} hands out, slot by slot
     * @param stacksB the stacks {@code b} hands out, slot by slot
     * @param empty   whether a stack is empty
     */
    static boolean sameInventory(Object a, Object b, List<?> stacksA, List<?> stacksB, Predicate<Object> empty) {
        if (a == null || b == null) return false;
        if (a == b) return true;
        Set<Object> held = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Object s : stacksA) if (s != null && !empty.test(s)) held.add(s);
        if (held.isEmpty()) return false;
        for (Object s : stacksB) if (s != null && held.contains(s)) return true;
        return false;
    }
}
