package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackRestoreLookup {
    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;
    private final FeedbackBasisRepository basis;
    private final Evidence evidence;
    private final ItemIndexService items;
    private final GitProviderRegistry actors;
    private final PersonIdentityResolver identities;

    /**
     * @param work what the marker reader needs to find the work at its provider
     * @param withheldParts the parts that a mark or a removal request holds back. Either can be newer than their post, so a
     *     found one is recorded, but the check does not wait for one.
     * @param problemIds the problems of the feedback. The key of each of its posts contains their digest.
     * @param ownLane the lane of the action under check, else the lane in the stored markers of started copies. A claim
     *     of the developer's account keeps it, although a new copy of the claimed account gets another one.
     * @param ownKeys the action's key and the stored keys of copies the check needs to verify
     * @param ownGeneration the lowest generation in those markers; 0 when no copy has one. An earlier generation of the
     *     same lane is an earlier feedback's copy, never this one's lost post.
     * @param foreignKeys the keys in the stored write markers of other feedback's copies on the same work: a marker with
     *     one of them is that feedback's copy, never this one's lost post
     * @param startedParts the stored marker and any existing receipt of each started part the check needs to verify
     */
    record Snapshot(
            DeliveryMarkers.WorkItem work,
            UUID feedbackId,
            long accountId,
            List<Long> candidateAccounts,
            List<String> expectedParts,
            List<String> withheldParts,
            List<UUID> problemIds,
            String ownLane,
            Set<String> ownKeys,
            int ownGeneration,
            Set<String> foreignKeys,
            Map<String, StartedPart> startedParts) {
        String providerTarget() {
            return work.providerTarget();
        }
    }

    record StartedPart(
            DeliveryKeys.@Nullable WorkMarker marker,
            @Nullable String externalRef) {
        static StartedPart of(FeedbackCopy copy) {
            return new StartedPart(FeedbackRestoreLookup.marker(copy).orElse(null), copy.getExternalRef());
        }

        boolean matches(DeliveryMarkers.Marker found) {
            var stored = marker;
            return stored != null
                    && stored.key().equals(found.key())
                    && stored.part().equals(found.part())
                    && Objects.equals(stored.lane(), found.lane())
                    && Objects.equals(stored.gen(), found.gen())
                    && (externalRef == null || externalRef.equals(found.nativeRef()));
        }
    }

    /** Reads only local rows. The caller reads the provider after this transaction ends. */
    @Transactional(readOnly = true)
    public Optional<Snapshot> snapshot(
            long workspaceId, UUID feedbackId, String deliveryKey, boolean reconciling, @Nullable String actionLane) {
        var row = feedback.findByIdAndWorkspaceId(feedbackId, workspaceId).orElse(null);
        if (row == null || row.getDestination() != FeedbackDestination.ON_WORK) return Optional.empty();
        Long itemId = row.getItemId();
        if (itemId == null) return Optional.empty();
        var work = evidence.work(workspaceId, itemId).orElse(null);
        if (work == null) return Optional.empty();

        var children = new ArrayList<>(items.childIds(workspaceId, work.itemId()));
        children.add(work.itemId());
        var accounts = new LinkedHashSet<>(feedback.restoreCandidateAccounts(workspaceId, children));
        accounts.add(row.getDeveloperId());
        Long author = work.authorActorId();
        if (author != null)
            Optional.ofNullable(actors.actors(List.of(author)).get(author))
                    .flatMap(actor ->
                            identities.accountFor(new PersonIdentity(actor.serverId(), actor.providerUserKey(), null)))
                    .ifPresent(accounts::add);

        var workCopies = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, feedbackId);
        var checked = workCopies.stream()
                .filter(copy -> needsCheck(copy, reconciling))
                .toList();
        var storedMarkers = checked.stream()
                .map(FeedbackRestoreLookup::marker)
                .flatMap(Optional::stream)
                .toList();
        var ownKeys = new LinkedHashSet<String>();
        ownKeys.add(deliveryKey);
        storedMarkers.forEach(marker -> ownKeys.add(marker.key()));
        // The lane of the action under check is the lane of its copies, also after a claim changed the account that
        // owns the feedback. A started copy stores the lane of its write, which an action without a lane lacks. Only
        // when both are missing, the lane is that of the account that owns the feedback now.
        String ownLane = Optional.ofNullable(actionLane)
                .or(() -> checked.stream()
                        .filter(copy -> copy.getWriteStartedAt() != null)
                        .map(FeedbackRestoreLookup::marker)
                        .flatMap(Optional::stream)
                        .map(DeliveryKeys.WorkMarker::lane)
                        .filter(Objects::nonNull)
                        .findFirst())
                .orElseGet(() -> new WorkCopyDelivery(workspaceId, work.target(), row.getDeveloperId()).lane());
        int ownGeneration = storedMarkers.stream()
                .map(DeliveryKeys.WorkMarker::gen)
                .filter(Objects::nonNull)
                .mapToInt(Integer::intValue)
                .min()
                .orElse(0);
        var startedParts = new HashMap<String, StartedPart>();
        for (var copy : checked)
            if (copy.getWriteStartedAt() != null) startedParts.put(part(copy), StartedPart.of(copy));
        return Optional.of(new Snapshot(
                new DeliveryMarkers.WorkItem(work.connectionId(), work.target(), work.serverUrl(), work.path()),
                feedbackId,
                row.getDeveloperId(),
                List.copyOf(accounts),
                expectedParts(work.target(), workCopies, deliveryKey, reconciling),
                workCopies.stream()
                        .filter(FeedbackRestoreLookup::heldBack)
                        .map(FeedbackRestoreLookup::part)
                        .toList(),
                basis.findProblemIds(workspaceId, feedbackId),
                ownLane,
                Set.copyOf(ownKeys),
                ownGeneration,
                foreignKeys(workspaceId, children, feedbackId, ownKeys),
                Map.copyOf(startedParts)));
    }

    private Set<String> foreignKeys(long workspaceId, List<Long> itemIds, UUID feedbackId, Set<String> ownKeys) {
        var keys = new LinkedHashSet<String>();
        for (String stored : copies.otherWriteMarkers(workspaceId, itemIds, feedbackId))
            DeliveryKeys.workMarkerOf(stored).map(DeliveryKeys.WorkMarker::key).ifPresent(keys::add);
        keys.removeAll(ownKeys);
        return Set.copyOf(keys);
    }

    static List<String> expectedParts(
            String target, List<FeedbackCopy> copies, String deliveryKey, boolean reconciling) {
        var parts = new LinkedHashSet<String>();
        for (var copy : copies) {
            if (needsCheck(copy, reconciling)) parts.add(part(copy));
        }
        // A GitHub review of notes alone has a marker on its body and one on each note.
        if (target.startsWith("github:")
                && !parts.isEmpty()
                && !parts.contains("summary")
                && copies.stream().noneMatch(copy -> hasSummaryMarker(copy, deliveryKey))) parts.add("package");
        return List.copyOf(parts);
    }

    private static boolean needsCheck(FeedbackCopy copy, boolean reconciling) {
        // A recheck reads only the earlier write. A started copy blocks every new write of its feedback, so each one
        // is the earlier write's. A stored receipt already proves its own write.
        if (reconciling) return copy.getState() == FeedbackCopyState.WRITE_STARTED;
        return awaitsReceipt(copy);
    }

    private static boolean hasSummaryMarker(FeedbackCopy copy, String deliveryKey) {
        return copy.getKind() == FeedbackCopyKind.SUMMARY
                && marker(copy)
                        .filter(marker -> marker.key().equals(deliveryKey))
                        .isPresent();
    }

    private static Optional<DeliveryKeys.WorkMarker> marker(FeedbackCopy copy) {
        String value = copy.getWriteMarker();
        return value == null ? Optional.empty() : DeliveryKeys.workMarkerOf(value);
    }

    static boolean awaitsReceipt(FeedbackCopy copy) {
        return copy.getState() == FeedbackCopyState.PLANNED || copy.getState() == FeedbackCopyState.WRITE_STARTED;
    }

    /**
     * Whether a mark or the developer's removal request holds back a copy that has no write. A post after the recovery
     * point can still have put it there.
     */
    static boolean heldBack(FeedbackCopy copy) {
        return copy.getState() == FeedbackCopyState.WITHHELD
                && (copy.getStopReason() == FeedbackStopReason.CHECK_MARKED_INCORRECT
                        || (copy.getStopReason() == FeedbackStopReason.REACTED_DISAGREE
                                && copy.getRemovalAskedAt() != null))
                && copy.getWriteStartedAt() == null;
    }

    static String part(FeedbackCopy copy) {
        // A published line can fall back to a file note without changing its original marker.
        return marker(copy).map(DeliveryKeys.WorkMarker::part).orElseGet(() -> WorkCopyDelivery.part(copy));
    }
}
