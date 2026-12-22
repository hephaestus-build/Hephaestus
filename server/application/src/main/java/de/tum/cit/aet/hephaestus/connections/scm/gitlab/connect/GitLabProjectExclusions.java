package de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/**
 * Explicit stops identify projects by the provider ID and survive mirror deletion.
 * A fresh Stop replaces its receipt, and Add clears it. Removal of retained work must name that receipt,
 * so a request prepared for an earlier Stop cannot remove the work of a later one.
 * A stop recorded before receipts existed needs another Stop before its retained work can be removed.
 */
@NamedInterface(name = "api", propagate = false)
public record GitLabProjectExclusions(Set<Long> nativeIds, Map<Long, UUID> stopReceipts) {
    public GitLabProjectExclusions {
        nativeIds = Set.copyOf(Objects.requireNonNullElse(nativeIds, Set.of()));
        stopReceipts = Map.copyOf(Objects.requireNonNullElse(stopReceipts, Map.of()));
        if (nativeIds.stream().anyMatch(id -> id <= 0)) {
            throw new IllegalArgumentException("Project stops require positive provider IDs");
        }
        if (!nativeIds.containsAll(stopReceipts.keySet())) {
            throw new IllegalArgumentException("A stop receipt requires the excluded project ID");
        }
    }

    public static GitLabProjectExclusions empty() {
        return new GitLabProjectExclusions(Set.of(), Map.of());
    }

    public boolean excludes(long nativeId) {
        return nativeIds.contains(nativeId);
    }

    public Optional<UUID> stopReceipt(long nativeId) {
        return Optional.ofNullable(stopReceipts.get(nativeId));
    }

    /** A fresh Stop replaces the receipt, so an older Remove cannot release the newer Stop's work. */
    public GitLabProjectExclusions stop(long nativeId, UUID receipt) {
        Set<Long> ids = new HashSet<>(nativeIds);
        ids.add(nativeId);
        Map<Long, UUID> receipts = new HashMap<>(stopReceipts);
        receipts.put(nativeId, receipt);
        return new GitLabProjectExclusions(ids, receipts);
    }

    /** Keeps the project excluded with its receipt spent, as it is once the retained work is removed. */
    public GitLabProjectExclusions stopWithoutReceipt(long nativeId) {
        Set<Long> ids = new HashSet<>(nativeIds);
        ids.add(nativeId);
        Map<Long, UUID> receipts = new HashMap<>(stopReceipts);
        receipts.remove(nativeId);
        return new GitLabProjectExclusions(ids, receipts);
    }

    public GitLabProjectExclusions include(long nativeId) {
        Set<Long> ids = new HashSet<>(nativeIds);
        ids.remove(nativeId);
        Map<Long, UUID> receipts = new HashMap<>(stopReceipts);
        receipts.remove(nativeId);
        return new GitLabProjectExclusions(ids, receipts);
    }
}
