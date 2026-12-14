package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.core.action.ActionCheck;
import de.tum.cit.aet.hephaestus.core.action.CheckResult;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.core.action.RestoreFollowUp;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.WorkCopyGenerations;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Reads the target once for both the pending action's parts and every candidate lane's generation floor. */
@Component
@ConditionalOnServerRole
public class FeedbackRestoreCheck {
    private static final String OBLIGATION = "package";
    private final FeedbackRestoreLookup lookup;
    private final @Nullable DeliveryMarkers reader;
    private final Optional<WorkCopyGenerations> generations;
    private final FeedbackRestoreWrites writes;

    FeedbackRestoreCheck(
            FeedbackRestoreLookup lookup,
            List<DeliveryMarkers> readers,
            Optional<WorkCopyGenerations> generations,
            FeedbackRestoreWrites writes) {
        this.lookup = lookup;
        this.reader = DeliveryMarkers.readerOf(DeliveryMarkers.WorkItem.class, readers)
                .orElse(null);
        this.generations = generations;
        this.writes = writes;
    }

    record Floor(long accountId, String lane, int generation) {}

    /**
     * @param byOwnKey every recovered part carries the copy's own delivery key. A part recovered by its lane alone
     *     may be a later feedback's copy, so it never settles the write that the send reconciles.
     */
    record Evidence(
            UUID feedbackId,
            long accountId,
            String target,
            List<Floor> floors,
            Map<String, DeliveryMarkers.Marker> recovered,
            boolean byOwnKey,
            @Nullable Adoption adoption)
            implements RestoreFollowUp.Data {}

    record Adoption(String lane, int generation, List<WorkCopyGenerations.FoundPart> parts) {}

    private record KeyPart(String key, String part) {}

    public CheckResult check(ActionCheck check) {
        Long workspaceId = check.workspaceId();
        if (workspaceId == null) return new CheckResult.Unknown();
        var reader = this.reader;
        if (reader == null || generations.isEmpty()) return new CheckResult.Unknown();
        var snapshot = lookup.snapshot(
                        workspaceId, FeedbackSendQueue.feedbackOf(check.idempotencyKey()), check.deliveryKey())
                .orElse(null);
        if (snapshot == null) return new CheckResult.Unknown();
        var target = new DeliveryMarkers.WorkItem(snapshot.providerTarget());
        var read = reader.read(workspaceId, target);
        if (!(read instanceof DeliveryMarkers.Complete complete)) return new CheckResult.Unknown();
        return inspect(workspaceId, check.deliveryKey(), snapshot, complete.markers());
    }

    public void apply(ActionCheck check, RestoreFollowUp.Data data) {
        writes.apply(check, (Evidence) data, generations.orElseThrow());
    }

    private static CheckResult inspect(
            long workspaceId,
            String deliveryKey,
            FeedbackRestoreLookup.Snapshot snapshot,
            List<DeliveryMarkers.Marker> markers) {
        var accounts = new HashMap<String, Long>();
        for (long accountId : snapshot.candidateAccounts())
            accounts.put(
                    DeliveryKeys.copyLane(workspaceId, snapshot.providerTarget(), accountId, OBLIGATION), accountId);
        String ownLane =
                DeliveryKeys.copyLane(workspaceId, snapshot.providerTarget(), snapshot.accountId(), OBLIGATION);
        var maximums = new TreeMap<String, Integer>();
        var seen = new HashMap<KeyPart, String>();
        var exact = new HashMap<String, DeliveryMarkers.Marker>();
        var newest = new HashMap<String, DeliveryMarkers.Marker>();

        for (var marker : markers) {
            String lane = marker.lane();
            Integer generation = marker.gen();
            String part = marker.part();
            boolean ownKey = snapshot.ownKeys().contains(marker.key());
            if (lane != null) {
                if (!accounts.containsKey(lane) || generation == null || generation < 1) continue;
                maximums.merge(lane, generation, Math::max);
            } else if (!ownKey || !"reply".equals(part)) continue;

            // Another feedback's copy still raises the floor above, and is never taken as this copy's post.
            if (marker.draft() || part == null || snapshot.foreignKeys().contains(marker.key())) continue;
            String previous = seen.putIfAbsent(new KeyPart(marker.key(), part), marker.nativeRef());
            if (previous != null && !previous.equals(marker.nativeRef()))
                return new CheckResult.Unprovable("duplicate-key");
            if (ownKey && (ownLane.equals(lane) || lane == null)) exact.put(part, marker);
            // A package marker proves the review was submitted. It has no copy row to adopt. An earlier generation of
            // the
            // lane is an earlier feedback's copy: it is never this copy's lost post.
            // A copy with no stored generation cannot tell its own lost post from another's: it adopts nothing.
            if (ownLane.equals(lane)
                    && !"package".equals(part)
                    && snapshot.ownGeneration() > 0
                    && Objects.requireNonNull(generation) >= snapshot.ownGeneration())
                newest.merge(part, marker, FeedbackRestoreCheck::newer);
        }

        // Sorting the floor writes gives concurrent checks of the same target one lock order.
        var floors = new ArrayList<Floor>();
        maximums.forEach((lane, generation) ->
                floors.add(new Floor(Objects.requireNonNull(accounts.get(lane)), lane, generation)));
        return decide(deliveryKey, snapshot, ownLane, maximums.getOrDefault(ownLane, 0), floors, exact, newest);
    }

    private static DeliveryMarkers.Marker newer(DeliveryMarkers.Marker left, DeliveryMarkers.Marker right) {
        return Objects.requireNonNull(left.gen()) >= Objects.requireNonNull(right.gen()) ? left : right;
    }

    private static CheckResult decide(
            String deliveryKey,
            FeedbackRestoreLookup.Snapshot snapshot,
            String lane,
            int maximum,
            List<Floor> floors,
            Map<String, DeliveryMarkers.Marker> exact,
            Map<String, DeliveryMarkers.Marker> newest) {
        var reply = exact.get("reply");
        if (reply != null && reply.lane() == null)
            return result(new CheckResult.Found(reply.nativeRef()), snapshot, floors, Map.of(), true, null);
        if (deliveryKey.startsWith("reply:v1:"))
            return result(new CheckResult.Absent(), snapshot, floors, Map.of(), true, null);

        var recovered = new HashMap<String, DeliveryMarkers.Marker>();
        boolean byOwnKey = true;
        for (String part : snapshot.expectedParts()) {
            var marker = exact.get(part);
            if (marker == null && !exact.isEmpty()) {
                marker = newest.get(part);
                if (marker != null) byOwnKey = false;
            }
            if (marker != null) recovered.put(part, marker);
        }
        if (!exact.isEmpty() && exact.keySet().containsAll(snapshot.expectedParts())) {
            var summary = exact.get("summary");
            var review = summary == null ? exact.get("package") : summary;
            return result(
                    new CheckResult.Found(review == null ? null : review.nativeRef()),
                    snapshot,
                    floors,
                    recovered,
                    byOwnKey,
                    null);
        }
        if (exact.isEmpty() && !newest.isEmpty()) {
            boolean missingThread = newest.entrySet().stream()
                    .anyMatch(entry -> entry.getValue().threadRef() == null
                            && (entry.getKey().startsWith("line-")
                                    || entry.getKey().startsWith("file-")));
            if (missingThread) return new CheckResult.Unknown();
            var parts = newest.entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .map(entry -> new WorkCopyGenerations.FoundPart(
                            entry.getKey(),
                            entry.getValue().nativeRef(),
                            entry.getValue().threadRef(),
                            entry.getValue().key()))
                    .toList();
            return result(
                    new CheckResult.Located(), snapshot, floors, Map.of(), true, new Adoption(lane, maximum, parts));
        }
        return result(new CheckResult.Absent(), snapshot, floors, recovered, byOwnKey, null);
    }

    private static CheckResult.WithFollowUp result(
            CheckResult.Decision decision,
            FeedbackRestoreLookup.Snapshot snapshot,
            List<Floor> floors,
            Map<String, DeliveryMarkers.Marker> recovered,
            boolean byOwnKey,
            @Nullable Adoption adoption) {
        return new CheckResult.WithFollowUp(
                decision,
                new Evidence(
                        snapshot.feedbackId(),
                        snapshot.accountId(),
                        snapshot.providerTarget(),
                        List.copyOf(floors),
                        Map.copyOf(recovered),
                        byOwnKey,
                        adoption));
    }
}
