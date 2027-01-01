package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.ai.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.CaseFiles;
import de.tum.cit.aet.hephaestus.reviews.review.CaseAccess.Access;
import de.tum.cit.aet.hephaestus.reviews.review.CaseAccess.Capture;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.work.evidence.CaseEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceCopies;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/** Saves a case: it copies the work and the practice of a trial as they are now. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class CaseSaving {
    private final StandingWorkspaceAccess admins;
    private final EvidenceCopies copies;
    private final PersonDataCopyRecorder recorder;
    private final CaseCaptures captures;
    private final CaseHold hold;
    private final ReviewRequestTransactions transactions;
    private final CaseFiles files;
    private final CaseRows rows;
    private final CaseAccess access;
    private final Optional<RuntimeClient> runtime;
    private final CaseEvidence evidence;
    private final CaseEvidence.Removal removal;
    private final AvailableCases cases;

    /** Pin and capture outside the write transaction, as for a review. */
    SavedCaseDTO save(PersonAct act, ReviewRequest request, @Nullable String note) {
        long ws = request.workspaceId();
        long owner = act.requireSelf();
        if (request.kind() != ReviewKind.TRIAL
                || !Objects.equals(request.requestedById(), owner)
                || !admins.mayAdminister(ws, owner)) throw CaseHold.unknown();
        try (var _ = copies.capture(ws);
                var copied = recorder.begin()) {
            var taken = captures.take(request, owner, copied);
            var capture = taken.capture();
            var material =
                    runtime.map(ignored -> new CaseRows.Material(taken.pinned(), taken.sources(), evidenceOf(capture)));
            return keep(capture, material.isPresent(), () -> {
                hold.hold(act, ws);
                if (access.check(capture, true) != Access.AVAILABLE
                        || !captures.sources(request, taken.pinned()).equals(taken.sources()))
                    throw new ReviewRequestRejected(
                            ReviewRequestRejected.Reason.VERSION_CHANGED,
                            "The work or the practice changed. Save the case again.");
                rows.insert(capture, note);
                if (material.isPresent()) rows.attach(capture, material.orElseThrow());
                else files.store(ws, owner, capture.id(), taken.frozen());
                return cases.saved(capture).orElseThrow(CaseHold::unknown);
            });
        }
    }

    /** The copy is stored before the case, so a case that is not stored takes its copy with it. */
    private SavedCaseDTO keep(Capture capture, boolean copied, Supplier<SavedCaseDTO> save) {
        try {
            return transactions.write(save);
        } catch (RuntimeException failure) {
            if (copied) {
                try {
                    removal.removeCase(capture.workspace(), capture.id(), capture.item());
                } catch (RuntimeException left) {
                    failure.addSuppressed(left);
                }
            }
            throw failure;
        }
    }

    private JsonNode evidenceOf(Capture capture) {
        try {
            return evidence.saveCase(
                    new PinnedSources.Access(
                            capture.workspace(),
                            capture.account(),
                            "case",
                            capture.id().toString(),
                            1,
                            "OPERATIONAL"),
                    capture.id(),
                    capture.item(),
                    capture.version());
        } catch (SecurityException refused) {
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.CASE_WORK_UNREADABLE, null, refused);
        }
    }
}
