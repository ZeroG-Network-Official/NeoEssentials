package com.zerog.neoessentials.shop;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Storage made of several blocks that share one inventory (a Create item vault): which blocks
 * count as part of a shop's storage (#184). Blocks are points on a line or grid here.
 */
class StorageGroupRulesTest {
    record P(int x, int y) {}

    static final Function<P, List<P>> GRID = p -> List.of(new P(p.x() + 1, p.y()), new P(p.x() - 1, p.y()),
        new P(p.x(), p.y() + 1), new P(p.x(), p.y() - 1));

    /** Which inventory each block hands out; blocks not in the map hold nothing. */
    static Set<P> group(Map<P, String> inventoryOf, P start, int max) {
        String own = inventoryOf.get(start);
        return StorageGroupRules.members(start, GRID, p -> own.equals(inventoryOf.get(p)), max);
    }

    @Test void aVaultIsEveryTouchingBlockOfTheSameInventory() {
        Map<P, String> world = Map.of(new P(0, 0), "vault", new P(1, 0), "vault", new P(0, 1), "vault", new P(1, 1), "vault");
        assertEquals(Set.of(new P(1, 0), new P(0, 1), new P(1, 1)), group(world, new P(0, 0), 256));
    }

    @Test void aSeparateStorageBesideItStaysOut() {
        Map<P, String> world = Map.of(new P(0, 0), "vault", new P(1, 0), "vault", new P(2, 0), "neighbours barrel", new P(3, 0), "vault");
        // The barrel in between stops the walk, so the far block, even with the same inventory name, is not reached.
        assertEquals(Set.of(new P(1, 0)), group(world, new P(0, 0), 256));
    }

    @Test void aSingleBlockHasNoOtherBlocks() {
        assertEquals(Set.of(), group(Map.of(new P(0, 0), "barrel", new P(1, 0), "other barrel"), new P(0, 0), 256));
    }

    @Test void theWalkStopsAtTheLimit() {
        Map<P, String> line = new java.util.HashMap<>();
        for (int x = 0; x < 1000; x++) line.put(new P(x, 0), "long vault");
        assertEquals(10, group(line, new P(0, 0), 10).size());
    }

    @Test void theSameHandlerIsOneInventory() {
        Object handler = new Object();
        assertTrue(StorageGroupRules.sameInventory(handler, handler, List.of(), List.of(), s -> false));
    }

    @Test void theSameStackObjectsAreOneInventoryEvenThroughFreshWrappers() {
        Object diamonds = new StringBuilder("10 diamonds");
        List<Object> shared = new ArrayList<>(List.of("", diamonds));
        assertTrue(StorageGroupRules.sameInventory(new Object(), new Object(), shared, List.copyOf(shared), s -> s.toString().isEmpty()));
    }

    @Test void equalItemsInTwoChestsAreNotOneInventory() {
        List<Object> a = List.of(new StringBuilder("10 diamonds"));
        List<Object> b = List.of(new StringBuilder("10 diamonds"));
        assertFalse(StorageGroupRules.sameInventory(new Object(), new Object(), a, b, s -> s.toString().isEmpty()));
    }

    @Test void emptySlotsProveNothing() {
        Object empty = "";
        assertFalse(StorageGroupRules.sameInventory(new Object(), new Object(), List.of(empty, empty), List.of(empty), s -> s.toString().isEmpty()));
        assertFalse(StorageGroupRules.sameInventory(null, new Object(), List.of(), List.of(), s -> false));
    }
}
