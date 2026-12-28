package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.CaseFiles;
import de.tum.cit.aet.hephaestus.reviews.context.ItemEvidenceCapture;
import de.tum.cit.aet.hephaestus.reviews.review.CaseAccess.Capture;
import de.tum.cit.aet.hephaestus.reviews.review.CaseAccess.Dependencies;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Reads the work of a case once and freezes it. It stores nothing and runs in no transaction. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CaseCaptures {
    private final ReviewRequestTransactions transactions;
    private final WorkspaceQueries workspaces;
    private final ReviewPlanner planner;
    private final ReviewSourceReads reads;
    private final ProductItemQuery items;
    private final ItemDescriptorRegistry descriptors;
    private final DiscussionEntries discussion;
    private final ItemEvidenceCapture evidence;
    private final EvidenceReceipts receipts;
    private final CaseFiles files;
    private final PracticeTrialProperties trials;
    private final Clock clock;

    record Taken(Capture capture, CaseFiles.Frozen frozen, ItemSnapshot pinned, Set<SourceKind> sources) {}

    /** The caller holds {@code admission} until it stored the case, so an erasure waits for the store. */
    Taken take(
            ReviewRequest request,
            long owner,
            PersonDataCopyFence.Lease admission,
            PersonDataCopyRecorder.Capture copied) {
        long ws = request.workspaceId();
        UUID id = UUID.randomUUID();
        var item = items.require(ws, request.itemId());
        var descriptor = descriptors.require(item.kind());
        if (!descriptor.reviewCapabilities().triable() || item.kind().isCapturedWork())
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.TRIAL_KIND_UNREADABLE);
        var pinned = items.pin(item, request.version());
        var kinds = transactions.read(() -> sources(request, pinned));
        items.hold(pinned, null).ifPresent(reason -> {
            throw ReviewRequestRejected.held(reason);
        });
        var captured = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var references = discussion.record();
        try (var prepared = references.during(() -> evidence.prepare(
                pinned,
                new CaptureRequest(
                        id,
                        id,
                        0,
                        kinds,
                        SandboxLayout.SOURCE_CONTRACT_VERSION,
                        SandboxLayout.PRACTICE_CONTRACT_VERSION)))) {
            var record = items.source(item).record(pinned, prepared.files());
            var frozen = files.freeze(pinned, record, prepared);
            if (!copied.copiedJobIds().isEmpty() || receipts.isSuppressed(copied.identities(), admission.jdbc()))
                throw CaseFiles.incomplete();
            var deps = new Dependencies(
                    request.practiceIds().getFirst(),
                    item.kind().value(),
                    CaseAccess.connection(pinned),
                    request.audienceTeamId(),
                    pinned.roles().stream().map(RoleHolder::identity).distinct().toList(),
                    copied.identities(),
                    copied.writers(),
                    copied.repositoryIds(),
                    references.entries(),
                    references.repositories(),
                    frozen.limitations());
            var capture = new Capture(
                    id,
                    ws,
                    owner,
                    item.itemId(),
                    pinned.version().value(),
                    captured,
                    captured.plus(trials.retention()),
                    frozen.digest(),
                    deps);
            return new Taken(capture, frozen, pinned, kinds);
        }
    }

    /** What the practice reads of the pinned work. The caller has a transaction. */
    Set<SourceKind> sources(ReviewRequest request, ItemSnapshot pinned) {
        var workspace = workspaces.findById(request.workspaceId()).orElseThrow();
        var plan = planner.plan(request, workspace, pinned.item(), pinned, Map.of());
        var kinds = new HashSet<>(reads.readKinds(pinned, plan.gatedDefinitions()));
        kinds.add(descriptors.require(pinned.item().kind()).evidence().recordSource());
        return kinds;
    }
}
