package io.github.rakshitsharma0402.dataorbit.quality.domain;

import java.nio.charset.StandardCharsets;

/**
 * A set of 64-bit value hashes with open addressing, used by {@code UNIQUE} rules so that memory is
 * bounded by the number of distinct values, never by their length. Two different values share a hash
 * with a probability of about n&sup2; / 2<sup>65</sup> (below one in a million for 4 million distinct
 * values), which would report a duplicate that does not exist; it never misses a real duplicate.
 */
public final class DistinctHashes {

    /** The most distinct values one rule tracks: 262,144 entries in at most 4 MiB. */
    public static final int MAX_DISTINCT = 1 << 18;

    private static final long EMPTY = 0L;

    private long[] slots = new long[1024];
    private int size;
    private boolean hasZero;

    /**
     * Adds a value's hash.
     *
     * @return {@code true} if it was new, {@code false} for a duplicate
     * @throws CapacityExceeded once more than {@link #MAX_DISTINCT} distinct values were added
     */
    public boolean add(String value) {
        long hash = hash(value);
        if (hash == EMPTY) {
            if (hasZero) {
                return false;
            }
            hasZero = true;
            return grow();
        }
        int mask = slots.length - 1;
        int index = (int) (hash ^ (hash >>> 32)) & mask;
        while (true) {
            long slot = slots[index];
            if (slot == EMPTY) {
                slots[index] = hash;
                return grow();
            }
            if (slot == hash) {
                return false;
            }
            index = (index + 1) & mask;
        }
    }

    /** How many distinct values were added. */
    public int size() {
        return size;
    }

    private boolean grow() {
        size++;
        if (size > MAX_DISTINCT) {
            throw new CapacityExceeded();
        }
        if (size * 2 > slots.length) {
            long[] old = slots;
            slots = new long[old.length * 2];
            int mask = slots.length - 1;
            for (long hash : old) {
                if (hash != EMPTY) {
                    int index = (int) (hash ^ (hash >>> 32)) & mask;
                    while (slots[index] != EMPTY) {
                        index = (index + 1) & mask;
                    }
                    slots[index] = hash;
                }
            }
        }
        return true;
    }

    /** FNV-1a over the UTF-8 bytes, then the MurmurHash3 finalizer to spread the bits. */
    static long hash(String value) {
        long h = 0xcbf29ce484222325L;
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            h ^= b & 0xff;
            h *= 0x100000001b3L;
        }
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        h *= 0xc4ceb9fe1a85ec53L;
        h ^= h >>> 33;
        return h;
    }

    /** Thrown when a rule would track more distinct values than the memory budget allows. */
    public static final class CapacityExceeded extends RuntimeException {
        private static final long serialVersionUID = 1L;

        CapacityExceeded() {
            super("too many distinct values", null, false, false);
        }
    }
}
