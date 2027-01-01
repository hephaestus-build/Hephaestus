package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionCheck;
import de.tum.cit.aet.hephaestus.context.commands.action.CheckResult;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreFollowUp;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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

    record Evidence(
            UUID feedbackId,
            long accountId,
            String target,
            List<Floor> floors,
            Map<String, DeliveryMarkers.Marker> recovered,
            @Nullable Adoption adoption)
            implements RestoreFollowUp.Data {}

    record Adoption(String lane, int generation, List<WorkCopyGenerations.FoundPart> parts) {}

    private record KeyPart(String key, String part) {}

    public CheckResult check(ActionCheck check) {
        // This send only reads. It runs after the restore check and writes nothing that the check could find.
        if (check.payload().path(FeedbackSendQueue.CHECK_EARLIER_COMMENT).asBoolean(false))
            return new CheckResult.Absent();
        Long workspaceId = check.workspaceId();
        if (workspaceId == null) return new CheckResult.Unknown();
        var reader = this.reader;
        if (reader == null || generations.isEmpty()) return new CheckResult.Unknown();
        boolean reconciling = check.payload().hasNonNull("reconciles");
        var snapshot = lookup.snapshot(
                        workspaceId,
                        FeedbackSendQueue.feedbackOf(check.idempotencyKey()),
                        check.deliveryKey(),
                        reconciling,
                        check.payload().path("copyLane").asString(null))
                .orElse(null);
        if (snapshot == null) return new CheckResult.Unknown();
        var read = reader.read(workspaceId, snapshot.work());
        if (!(read instanceof DeliveryMarkers.Complete complete)) return new CheckResult.Unknown();
        return inspect(workspaceId, check.deliveryKey(), snapshot, reconciling, complete.markers());
    }

    public void apply(ActionCheck check, RestoreFollowUp.Data data) {
        writes.apply(check, (Evidence) data, generations.orElseThrow());
    }

    private static CheckResult inspect(
            long workspaceId,
            String deliveryKey,
            FeedbackRestoreLookup.Snapshot snapshot,
            boolean reconciling,
            List<DeliveryMarkers.Marker> markers) {
        var accounts = new HashMap<String, Long>();
        for (long accountId : snapshot.candidateAccounts())
            accounts.put(
                    DeliveryKeys.copyLane(workspaceId, snapshot.providerTarget(), accountId, OBLIGATION), accountId);
        String ownLane = snapshot.ownLane();
        accounts.put(ownLane, snapshot.accountId());
        var maximums = new TreeMap<String, Integer>();
        var seen = new HashMap<KeyPart, String>();
        var exact = new HashMap<String, DeliveryMarkers.Marker>();
        var newest = new HashMap<String, DeliveryMarkers.Marker>();
        var withheld = new HashMap<String, DeliveryMarkers.Marker>();
        var work = new WorkCopyDelivery(workspaceId, snapshot.providerTarget(), snapshot.accountId());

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
            var started = snapshot.startedParts().get(part);
            if (ownKey && (ownLane.equals(lane) || lane == null) && (started == null || started.matches(marker)))
                exact.put(part, marker);
            // A package marker proves submission but has no copy row. Lane recovery uses the stored generation as
            // its lower bound. Parts of a started write can only be recovered through their own marker. An edit takes
            // only a part that the action still plans.
            if (ownLane.equals(lane)
                    && !"package".equals(part)
                    && snapshot.expectedParts().contains(part)
                    && started == null
                    && snapshot.ownGeneration() > 0
                    && Objects.requireNonNull(generation) >= snapshot.ownGeneration())
                newest.merge(part, marker, FeedbackRestoreCheck::newer);
            // A later marker of the lane can be the copy of newer feedback whose rows the restore lost. The end of the
            // check can take a withheld copy off the work, so its key must name this feedback.
            if (ownLane.equals(lane) && snapshot.withheldParts().contains(part)) {
                String ownPost =
                        work.key(FeedbackSendAction.POST, snapshot.problemIds(), Objects.requireNonNull(generation));
                if (ownKey || ownPost.equals(marker.key())) withheld.merge(part, marker, FeedbackRestoreCheck::newer);
            }
        }

        // Sorting the floor writes gives concurrent checks of the same target one lock order.
        var floors = new ArrayList<Floor>();
        maximums.forEach((lane, generation) ->
                floors.add(new Floor(Objects.requireNonNull(accounts.get(lane)), lane, generation)));
        return decide(
                deliveryKey,
                snapshot,
                reconciling,
                ownLane,
                maximums.getOrDefault(ownLane, 0),
                floors,
                exact,
                newest,
                withheld);
    }

    private static DeliveryMarkers.Marker newer(DeliveryMarkers.Marker left, DeliveryMarkers.Marker right) {
        return Objects.requireNonNull(left.gen()) >= Objects.requireNonNull(right.gen()) ? left : right;
    }

    private static CheckResult decide(
            String deliveryKey,
            FeedbackRestoreLookup.Snapshot snapshot,
            boolean reconciling,
            String lane,
            int maximum,
            List<Floor> floors,
            Map<String, DeliveryMarkers.Marker> exact,
            Map<String, DeliveryMarkers.Marker> newest,
            Map<String, DeliveryMarkers.Marker> withheld) {
        var reply = exact.get("reply");
        if (reply != null && reply.lane() == null)
            return result(new CheckResult.Found(reply.nativeRef()), snapshot, floors, Map.of(), null);
        if (deliveryKey.startsWith("reply:v1:"))
            return result(new CheckResult.Absent(), snapshot, floors, Map.of(), null);

        var recovered = new HashMap<>(withheld);
        for (String part : snapshot.expectedParts()) {
            var marker = exact.get(part);
            if (marker != null) recovered.put(part, marker);
        }
        if (!exact.isEmpty() && exact.keySet().containsAll(snapshot.expectedParts())) {
            var summary = exact.get("summary");
            var review = summary == null ? exact.get("package") : summary;
            // A reconciling send expects only the started copies: they prove the earlier write. Its planned copies were
            // not read, so they still need their own send.
            return result(
                    new CheckResult.Found(review == null ? null : review.nativeRef(), !reconciling),
                    snapshot,
                    floors,
                    recovered,
                    null);
        }
        newest.keySet().removeAll(exact.keySet());
        if (!newest.isEmpty() && snapshot.startedParts().isEmpty()) {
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
                            entry.getValue().key(),
                            // The part's own generation: a newer draft or pending review can raise the lane above it.
                            Objects.requireNonNull(entry.getValue().gen()),
                            // No marker reader returns a provider link yet.
                            null))
                    .toList();
            return result(new CheckResult.Located(), snapshot, floors, recovered, new Adoption(lane, maximum, parts));
        }
        return result(new CheckResult.Absent(), snapshot, floors, recovered, null);
    }

    private static CheckResult.WithFollowUp result(
            CheckResult.Decision decision,
            FeedbackRestoreLookup.Snapshot snapshot,
            List<Floor> floors,
            Map<String, DeliveryMarkers.Marker> recovered,
            @Nullable Adoption adoption) {
        return new CheckResult.WithFollowUp(
                decision,
                new Evidence(
                        snapshot.feedbackId(),
                        snapshot.accountId(),
                        snapshot.providerTarget(),
                        List.copyOf(floors),
                        Map.copyOf(recovered),
                        adoption));
    }
}
