package dev.fieldradio;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/** Server-thread only, ephemeral leases for in-game objective markers. */
final class ObjectiveMarkerReservations<K> {
    private static final Predicate<UUID> ASSUME_VALID = id -> true;
    private static final int CAPACITY = 256;
    private static final long DEFAULT_TTL = 80;
    private record Lease<K>(K marker, UUID owner, long expiresAt) {}

    private final int capacity;
    private final long ttl;
    // On the monotonic game clock all leases have the same lifetime; the oldest expiry comes first.
    private final LinkedHashMap<K, Lease<K>> byMarker = new LinkedHashMap<>();
    private final Map<UUID, Lease<K>> byOwner = new HashMap<>();

    ObjectiveMarkerReservations() {
        this(CAPACITY, DEFAULT_TTL);
    }

    ObjectiveMarkerReservations(int capacity, long ttl) {
        if (capacity <= 0 || ttl <= 0) throw new IllegalArgumentException("Positive marker capacity and lifetime required");
        this.capacity = capacity;
        this.ttl = ttl;
    }

    boolean tryReserve(K marker, UUID owner, long now) {
        return tryReserve(marker, owner, now, ASSUME_VALID);
    }

    boolean tryReserve(K marker, UUID owner, long now, Predicate<UUID> validOwner) {
        Objects.requireNonNull(marker);
        Objects.requireNonNull(owner);
        if (!validOwner.test(owner)) {
            release(owner);
            return false;
        }
        pruneExpired(now);
        var occupied = live(marker, now, validOwner);
        if (occupied != null && !occupied.owner().equals(owner)) return false;
        var previous = byOwner.get(owner);
        if (previous == null && byMarker.size() >= capacity) return false;
        // Don't release a previous slot until the replacement was found to be available.
        if (previous != null) remove(previous);
        var lease = new Lease<>(marker, owner, now + ttl);
        byMarker.put(marker, lease);
        byOwner.put(owner, lease);
        return true;
    }

    boolean isReservedByOther(K marker, UUID owner, long now) {
        return isReservedByOther(marker, owner, now, ASSUME_VALID);
    }

    boolean isReservedByOther(K marker, UUID owner, long now, Predicate<UUID> validOwner) {
        var occupied = live(marker, now, validOwner);
        return occupied != null && !occupied.owner().equals(owner);
    }

    boolean isHeldBy(K marker, UUID owner, long now) {
        var occupied = live(marker, now, ASSUME_VALID);
        return occupied != null && occupied.owner().equals(owner);
    }

    void release(UUID owner) {
        var lease = byOwner.get(owner);
        if (lease != null) remove(lease);
    }

    void release(K marker, UUID owner) {
        var lease = byMarker.get(marker);
        if (lease != null && lease.owner().equals(owner)) remove(lease);
    }

    private Lease<K> live(K marker, long now, Predicate<UUID> validOwner) {
        var lease = byMarker.get(marker);
        if (lease != null && (now >= lease.expiresAt() || !validOwner.test(lease.owner()))) {
            remove(lease);
            return null;
        }
        return lease;
    }

    private void pruneExpired(long now) {
        for (var entry = byMarker.firstEntry(); entry != null && now >= entry.getValue().expiresAt();
             entry = byMarker.firstEntry()) remove(entry.getValue());
    }

    private void remove(Lease<K> lease) {
        byMarker.remove(lease.marker());
        byOwner.remove(lease.owner());
    }
}
