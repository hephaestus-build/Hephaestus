package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.context.evidence.CaseEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.evaluation.cases.CaseAccess.Access;
import de.tum.cit.aet.hephaestus.evaluation.cases.CaseAccess.Dependencies;
import de.tum.cit.aet.hephaestus.evaluation.cases.CaseAccess.SavedCase;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.RoleHolder;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.CaseHold;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCaseDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialCapture;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialCases;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** Saves a case: it copies the work and the practice of a trial as they are now. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class CaseSaving {
    private final TrialCapture capture;
    private final Clock clock;
    private final Retention retention;
    private final CaseHold hold;
    private final ReviewRequestTransactions transactions;
    private final CaseRows rows;
    private final CaseAccess access;
    private final CaseEvidence evidence;
    private final CaseEvidence.Removal removal;
    private final AvailableCases cases;

    /** Pin and capture outside the write transaction, as for a review. */
    SavedCaseDTO save(PersonAct act, ReviewRequest request, @Nullable String note) {
        long ws = request.workspaceId();
        long owner = act.requireSelf();
        var id = UUID.randomUUID();
        return capture.capture(act, request, (selected, copied) -> {
            var item = selected.item();
            var pinned = selected.snapshot();
            var at = clock.instant().truncatedTo(ChronoUnit.MICROS);
            var references = new CapturedReferences();
            var authority = new PinnedSources.Access(ws, owner, "case", id.toString(), 1, "OPERATIONAL");
            try {
                var pin = references.during(() -> evidence.saveCase(
                        authority, id, item.itemId(), pinned.version().value()));
                if (!copied.copiedJobIds().isEmpty()) throw new SecurityException();
                var deps = new Dependencies(
                        request.practiceIds().getFirst(),
                        item.kind().value(),
                        CaseAccess.connection(pinned),
                        pinned.roles().stream()
                                .map(RoleHolder::identity)
                                .distinct()
                                .toList(),
                        references.writers(),
                        copied.identities(),
                        copied.writers(),
                        copied.repositoryIds(),
                        references.entries(),
                        references.repositories(),
                        List.of());
                var savedCase = new SavedCase(
                        id, ws, owner, item.itemId(), pinned.version().value(), at, retention.historyEnd(at), deps);
                return transactions.write(() -> {
                    hold.hold(act, ws);
                    if (access.check(savedCase, true) != Access.AVAILABLE || !capture.unchanged(selected))
                        throw new ReviewRequestRejected(
                                ReviewRequestRejected.Reason.VERSION_CHANGED,
                                "The work or the practice changed. Save the case again.");
                    rows.insert(savedCase, note);
                    rows.attach(savedCase, new TrialCases.Material(pinned, pin));
                    evidence.commitCase(ws, id);
                    return cases.saved(savedCase).orElseThrow(CaseHold::unknown);
                });
            } catch (RuntimeException failure) {
                try {
                    removal.removeCase(ws, id, item.itemId());
                } catch (RuntimeException left) {
                    failure.addSuppressed(left);
                }
                if (failure instanceof SecurityException)
                    throw new ReviewRequestRejected(
                            ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                            ReviewRefusal.CASE_WORK_UNREADABLE,
                            null,
                            failure);
                throw failure;
            }
        });
    }
}
